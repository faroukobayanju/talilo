package com.kilolo.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class ListeningState {
    OFF, STARTING, LISTENING, STOPPING, START_FAILED, MICROPHONE_UNAVAILABLE
}

class ListeningService : Service() {
    private var capture: MicrophoneCapture? = null
    private var voiceSession: VoiceSession? = null
    private var destroyed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START, ACTION_ENROLL -> startCapture(enrolling = intent.action == ACTION_ENROLL)
            ACTION_STOP -> stopCapture()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        destroyed = true
        voiceSession?.close()
        voiceSession = null
        capture?.let {
            currentState.value = ListeningState.STOPPING
            it.stop()
        }
        super.onDestroy()
    }

    private fun startCapture(enrolling: Boolean) {
        if (capture != null) return

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            finishSession(ListeningState.MICROPHONE_UNAVAILABLE)
            return
        }

        try {
            val sessionNotification = notification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    sessionNotification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, sessionNotification)
            }
        } catch (failure: SecurityException) {
            Log.w(TAG, "Microphone foreground service permission unavailable", failure)
            finishSession(ListeningState.START_FAILED)
            return
        } catch (failure: IllegalStateException) {
            Log.w(TAG, "Microphone foreground service could not start", failure)
            finishSession(ListeningState.START_FAILED)
            return
        }

        val voice = VoiceSession(this, enrolling, currentVoiceStatus, currentVoiceAnswer, ::stopCapture)
        voiceSession = voice
        val session = MicrophoneCapture(
            mainExecutor = mainExecutor,
            onSamples = voice::samples,
            onStarted = {
                if (capture != null && currentState.value == ListeningState.STARTING) {
                    currentState.value = ListeningState.LISTENING
                    voice.start()
                }
            },
            onFinished = { microphoneUnavailable ->
                val stoppedByUser = currentState.value == ListeningState.STOPPING
                val state = if (microphoneUnavailable && !stoppedByUser) {
                    ListeningState.MICROPHONE_UNAVAILABLE
                } else {
                    ListeningState.OFF
                }
                if (destroyed) {
                    capture = null
                    currentState.value = state
                } else {
                    finishSession(state)
                }
            }
        )
        capture = session
        session.start()
    }

    private fun stopCapture() {
        val session = capture
        if (session == null) {
            stopSelf()
            return
        }

        currentState.value = ListeningState.STOPPING
        voiceSession?.close()
        voiceSession = null
        session.stop()
    }

    private fun finishSession(state: ListeningState) {
        voiceSession?.close()
        voiceSession = null
        capture = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        currentState.value = state
    }

    private fun notification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            ),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopListening = PendingIntent.getService(
            this,
            0,
            Intent(this, ListeningService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_microphone)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.microphone_notification))
            .setContentIntent(openApp)
            .setDeleteIntent(stopListening)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_microphone, getString(R.string.stop_listening), stopListening)
            .build()
    }

    internal companion object {
        private const val TAG = "ListeningService"
        private const val ACTION_START = "com.kilolo.app.action.START_LISTENING"
        private const val ACTION_ENROLL = "com.kilolo.app.action.ENROLL_VOICE"
        private const val ACTION_STOP = "com.kilolo.app.action.STOP_LISTENING"
        private const val CHANNEL_ID = "microphone_sessions"
        private const val NOTIFICATION_ID = 1

        private val currentState = MutableStateFlow(ListeningState.OFF)
        val state = currentState.asStateFlow()
        private val currentVoiceStatus = MutableStateFlow(
            VoiceStatus(if (BuildConfig.DEBUG) VoicePhase.OFF else VoicePhase.DISABLED)
        )
        val voiceStatus = currentVoiceStatus.asStateFlow()
        private val currentVoiceAnswer = MutableStateFlow<VoiceAnswer?>(null)
        val voiceAnswer = currentVoiceAnswer.asStateFlow()

        fun notificationsEnabled(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.microphone_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
            val enabledChannel = manager.getNotificationChannel(CHANNEL_ID) ?: return false
            return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
                enabledChannel.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun start(context: Context, enrolling: Boolean) {
            if (currentState.value == ListeningState.STARTING ||
                currentState.value == ListeningState.LISTENING ||
                currentState.value == ListeningState.STOPPING
            ) return

            currentState.value = ListeningState.STARTING
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, ListeningService::class.java).setAction(
                        if (enrolling) ACTION_ENROLL else ACTION_START
                    )
                )
            } catch (failure: SecurityException) {
                Log.w(TAG, "Start rejected for the microphone foreground service", failure)
                currentState.value = ListeningState.START_FAILED
            } catch (failure: IllegalStateException) {
                Log.w(TAG, "Start rejected for the microphone foreground service", failure)
                currentState.value = ListeningState.START_FAILED
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ListeningService::class.java).setAction(ACTION_STOP))
        }
    }
}
