package com.kilolo.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Delivers 16 kHz mono PCM frames to [onSamples] on the capture thread. Only the first
 * sampleCount entries are valid. A consumer must copy samples it needs after the callback.
 */
internal class MicrophoneCapture(
    private val mainExecutor: Executor,
    private val onSamples: (samples: ShortArray, sampleCount: Int) -> Unit,
    private val onStarted: () -> Unit,
    private val onFinished: (microphoneUnavailable: Boolean) -> Unit
) {
    private val stopRequested = AtomicBoolean()
    private val silenced = AtomicBoolean()
    private val worker = Thread(::record, "Talilo microphone")

    fun start() = worker.start()

    fun stop() {
        stopRequested.set(true)
        worker.interrupt()
    }

    @SuppressLint("MissingPermission") // The foreground service checks RECORD_AUDIO.
    private fun record() {
        var recorder: AudioRecord? = null
        var unavailable = false
        val recordingCallback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                if (configs.any { it.isClientSilenced }) silenced.set(true)
            }
        }

        try {
            if (stopRequested.get()) return

            val minimumBufferBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            check(minimumBufferBytes > 0) { "16 kHz mono PCM input is unavailable" }

            val audio = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE_HZ)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minimumBufferBytes, FRAME_SAMPLES * Short.SIZE_BYTES * 2))
                .build()
            recorder = audio
            check(audio.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord failed to initialize" }

            audio.registerAudioRecordingCallback(mainExecutor, recordingCallback)
            if (stopRequested.get()) return
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "AudioRecord did not enter the recording state"
            }
            check(audio.activeRecordingConfiguration?.isClientSilenced != true) {
                "Android silenced the microphone input"
            }

            val samples = ShortArray(FRAME_SAMPLES)
            var hasSamples = false
            var lastFrameTime = SystemClock.elapsedRealtime()
            while (!stopRequested.get() && !silenced.get()) {
                val count = audio.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
                check(count >= 0) { "AudioRecord read failed with code $count" }
                if (count == 0) {
                    check(SystemClock.elapsedRealtime() - lastFrameTime < FRAME_TIMEOUT_MS) {
                        "The microphone did not provide audio frames"
                    }
                    Thread.sleep(READ_RETRY_DELAY_MS)
                    continue
                }

                lastFrameTime = SystemClock.elapsedRealtime()
                if (!hasSamples) {
                    hasSamples = true
                    mainExecutor.execute(onStarted)
                }
                if (!stopRequested.get() && !silenced.get()) onSamples(samples, count)
            }
            unavailable = silenced.get()
        } catch (_: InterruptedException) {
            // Stop interrupted the wait for the next audio frame.
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Microphone capture ended", failure)
            unavailable = true
        } finally {
            recorder?.let { audio ->
                try {
                    audio.unregisterAudioRecordingCallback(recordingCallback)
                    if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop()
                } catch (failure: IllegalStateException) {
                    Log.w(TAG, "AudioRecord stopped before cleanup", failure)
                } finally {
                    audio.release()
                }
            }
            mainExecutor.execute { onFinished(unavailable) }
        }
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        private const val TAG = "MicrophoneCapture"
        private const val FRAME_SAMPLES = SAMPLE_RATE_HZ / 50
        private const val READ_RETRY_DELAY_MS = 10L
        private const val FRAME_TIMEOUT_MS = 5_000L
    }
}
