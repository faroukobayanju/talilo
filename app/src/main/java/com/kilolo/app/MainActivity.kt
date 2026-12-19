package com.kilolo.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private var permissionMessage by mutableStateOf<Int?>(null)
    private var pendingEnrollment = false

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startWithNotification()
        } else {
            permissionMessage = R.string.status_notification_permission
        }
    }

    private val microphonePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            requestNotificationOrStart()
        } else {
            permissionMessage = R.string.status_microphone_permission
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingEnrollment = savedInstanceState?.getBoolean("pending_enrollment") ?: false
        enableEdgeToEdge()
        setContent {
            val state by ListeningService.state.collectAsStateWithLifecycle()
            val voiceStatus by ListeningService.voiceStatus.collectAsStateWithLifecycle()
            val answer by ListeningService.voiceAnswer.collectAsStateWithLifecycle()
            MaterialTheme(colorScheme = TaliloColors) {
                ListeningScreen(
                    state = state,
                    voiceStatus = voiceStatus,
                    answer = answer,
                    permissionMessage = permissionMessage,
                    onStart = { requestMicrophoneOrStart(enrolling = false) },
                    onEnroll = { requestMicrophoneOrStart(enrolling = true) },
                    onStop = { ListeningService.stop(this) },
                    onOpenSettings = ::openSettings
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("pending_enrollment", pendingEnrollment)
        super.onSaveInstanceState(outState)
    }

    private fun requestMicrophoneOrStart(enrolling: Boolean) {
        pendingEnrollment = enrolling
        permissionMessage = null
        if (permissionGranted(Manifest.permission.RECORD_AUDIO)) {
            requestNotificationOrStart()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun requestNotificationOrStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !permissionGranted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startWithNotification()
        }
    }

    private fun startWithNotification() {
        if (ListeningService.notificationsEnabled(this)) {
            ListeningService.start(this, pendingEnrollment)
        } else {
            permissionMessage = R.string.status_notification_permission
        }
    }

    private fun permissionGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun openSettings() {
        val intent = if (permissionMessage == R.string.status_notification_permission) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        }
        startActivity(intent)
    }
}

private val TaliloColors = lightColorScheme(
    primary = Color(0xFF126A54),
    onPrimary = Color.White,
    background = Color(0xFFF5F3EC),
    onBackground = Color(0xFF142B28),
    surface = Color(0xFFF5F3EC),
    onSurface = Color(0xFF142B28),
    outlineVariant = Color(0xFFBAC9BC)
)

@Composable
private fun ListeningScreen(
    state: ListeningState,
    voiceStatus: VoiceStatus,
    answer: VoiceAnswer?,
    permissionMessage: Int?,
    onStart: () -> Unit,
    onEnroll: () -> Unit,
    onStop: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val status = permissionMessage ?: when (state) {
        ListeningState.OFF -> R.string.status_idle
        ListeningState.STARTING -> R.string.status_starting
        ListeningState.LISTENING -> R.string.status_listening
        ListeningState.STOPPING -> R.string.status_stopping
        ListeningState.START_FAILED -> R.string.status_start_failed
        ListeningState.MICROPHONE_UNAVAILABLE -> R.string.status_microphone_unavailable
    }
    val canStop = state == ListeningState.STARTING || state == ListeningState.LISTENING

    Scaffold { insets ->
        Column(
            modifier = Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_talilo),
                    contentDescription = null,
                    modifier = Modifier.size(32.dp)
                )
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = stringResource(status),
                style = MaterialTheme.typography.bodyLarge,
                color = if (state == ListeningState.LISTENING) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onBackground
                }
            )
            Button(
                enabled = state != ListeningState.STOPPING,
                onClick = if (canStop) onStop else onStart
            ) {
                Text(stringResource(if (canStop) R.string.stop_listening else R.string.start_listening))
            }
            if (permissionMessage != null) {
                TextButton(onClick = onOpenSettings) {
                    Text(stringResource(R.string.open_settings))
                }
            }
            VoiceStatusText(voiceStatus)
            if (BuildConfig.DEBUG && !canStop && state != ListeningState.STOPPING) {
                TextButton(onClick = onEnroll) {
                    Text(stringResource(R.string.enroll_wake))
                }
            }
            if (answer != null) {
                HorizontalDivider()
                Column(
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(stringResource(R.string.voice_result), style = MaterialTheme.typography.titleLarge)
                    if (answer.result == null) {
                        Text(stringResource(R.string.voice_repeat_result))
                    } else {
                        LedgerResultContent(answer.result)
                    }
                }
            }
            HorizontalDivider()
            LedgerPreview()
        }
    }
}

@Composable
private fun VoiceStatusText(status: VoiceStatus) {
    val text = when (status.phase) {
        VoicePhase.OFF -> return
        VoicePhase.DISABLED -> stringResource(R.string.voice_disabled)
        VoicePhase.NEEDS_ENROLLMENT -> stringResource(R.string.voice_needs_enrollment)
        VoicePhase.ENROLLING -> when (status.enrollmentIndex) {
            in 0 until WakeProfile.POSITIVE_COUNT ->
                stringResource(R.string.voice_enroll_talilo, status.enrollmentIndex + 1)
            WakeProfile.POSITIVE_COUNT -> stringResource(R.string.voice_enroll_tali)
            else -> stringResource(R.string.voice_enroll_lilo)
        }
        VoicePhase.ENROLLED -> stringResource(R.string.voice_enrolled)
        VoicePhase.ENROLL_RETRY -> stringResource(R.string.voice_enroll_retry)
        VoicePhase.ENROLL_SAVE_FAILED -> stringResource(R.string.voice_enroll_save_failed)
        VoicePhase.CONNECTING -> stringResource(R.string.voice_connecting)
        VoicePhase.BRIDGE_UNAVAILABLE -> stringResource(R.string.voice_bridge_missing)
        VoicePhase.PROVIDER_KEY_MISSING -> stringResource(R.string.voice_key_missing)
        VoicePhase.ARMED -> stringResource(R.string.voice_armed)
        VoicePhase.CUE -> stringResource(R.string.voice_wait_cue)
        VoicePhase.COMMAND -> stringResource(R.string.voice_command)
        VoicePhase.PROCESSING -> stringResource(R.string.voice_processing)
        VoicePhase.SPEAKING -> stringResource(R.string.voice_speaking)
        VoicePhase.FAILED -> stringResource(R.string.voice_failed)
    }
    Text(
        text = text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium
    )
}
