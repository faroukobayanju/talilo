package com.kilolo.app

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

internal enum class VoicePhase {
    OFF, DISABLED, NEEDS_ENROLLMENT, ENROLLING, ENROLLED, ENROLL_RETRY, ENROLL_SAVE_FAILED,
    CONNECTING, BRIDGE_UNAVAILABLE, PROVIDER_KEY_MISSING, ARMED, CUE, COMMAND, PROCESSING,
    SPEAKING, FAILED;

    val keepStatusAfterStop: Boolean
        get() = when (this) {
            NEEDS_ENROLLMENT, ENROLLED, ENROLL_RETRY, ENROLL_SAVE_FAILED,
            BRIDGE_UNAVAILABLE, PROVIDER_KEY_MISSING, FAILED -> true
            else -> false
        }
}

internal data class VoiceStatus(val phase: VoicePhase, val enrollmentIndex: Int = 0)
internal data class VoiceAnswer(val result: LedgerResult?)

internal class VoiceSession(
    context: Context,
    private val enrolling: Boolean,
    private val status: MutableStateFlow<VoiceStatus>,
    private val answer: MutableStateFlow<VoiceAnswer?>,
    private val stopCapture: () -> Unit
) {
    private val storage = WakeEnrollment(context)
    private val bridge = VoiceBridge()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val stateLock = Any()

    @Volatile private var phase = VoicePhase.OFF
    @Volatile private var profile: WakeProfile? = null
    private var closed = false

    // Capture thread only.
    private var activeSegmenter: UtteranceSegmenter? = null
    private var capturePhase = VoicePhase.OFF
    private val enrollment = mutableListOf<WakeExample>()
    private var nextEnrollmentTime = 0L

    fun start() {
        if (!BuildConfig.DEBUG) {
            transition(VoicePhase.DISABLED)
            return
        }
        if (enrolling) {
            transition(VoicePhase.ENROLLING)
            return
        }
        profile = storage.load()
        if (profile == null) {
            stopWithStatus(VoicePhase.NEEDS_ENROLLMENT)
            return
        }
        transition(VoicePhase.CONNECTING)
        scope.launch {
            try {
                if (bridge.ready()) {
                    transition(VoicePhase.ARMED)
                } else {
                    stopWithStatus(VoicePhase.PROVIDER_KEY_MISSING)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                stopWithStatus(VoicePhase.BRIDGE_UNAVAILABLE)
            }
        }
    }

    fun close() {
        synchronized(stateLock) {
            closed = true
            if (!phase.keepStatusAfterStop) {
                status.value = VoiceStatus(if (BuildConfig.DEBUG) VoicePhase.OFF else VoicePhase.DISABLED)
            }
            phase = VoicePhase.OFF
        }
        scope.cancel()
    }

    fun samples(samples: ShortArray, count: Int) {
        val current = phase
        if (capturePhase != current) {
            capturePhase = current
            activeSegmenter = when (current) {
                VoicePhase.ENROLLING, VoicePhase.ARMED -> UtteranceSegmenter.wake()
                VoicePhase.COMMAND -> UtteranceSegmenter.command()
                else -> null
            }
            // Drop the frame that can overlap cue completion. No earlier frames reach the command.
            if (current == VoicePhase.COMMAND) return
        }
        if (current == VoicePhase.ENROLLING && SystemClock.elapsedRealtime() < nextEnrollmentTime) return
        activeSegmenter?.accept(samples, count) { utterance ->
            if (phase != current) return@accept
            when (current) {
                VoicePhase.ENROLLING -> enroll(utterance)
                VoicePhase.ARMED -> {
                    if (utterance is Utterance.Spoken &&
                        profile?.matches(WakeFeatures.extract(utterance.samples)) == true
                    ) {
                        if (transition(VoicePhase.CUE)) scope.launch { cue() }
                    }
                }
                VoicePhase.COMMAND -> {
                    if (transition(VoicePhase.PROCESSING)) {
                        scope.launch { reply((utterance as? Utterance.Spoken)?.samples) }
                    }
                }
                else -> Unit
            }
        }
    }

    private fun enroll(utterance: Utterance) {
        if (utterance !is Utterance.Spoken || enrollment.size >= WakeProfile.EXAMPLE_COUNT) return
        enrollment.add(WakeFeatures.extract(utterance.samples))
        nextEnrollmentTime = SystemClock.elapsedRealtime() + 400
        if (enrollment.size < WakeProfile.EXAMPLE_COUNT) {
            transition(VoicePhase.ENROLLING, enrollment.size)
            return
        }
        val candidate = WakeProfile.build(enrollment)
        scope.launch {
            val result = when {
                candidate == null -> VoicePhase.ENROLL_RETRY
                storage.store(candidate) -> VoicePhase.ENROLLED
                else -> VoicePhase.ENROLL_SAVE_FAILED
            }
            stopWithStatus(result)
        }
    }

    private suspend fun cue() {
        try {
            withTimeout(3_000) { VoicePlayback.cue() }
            transition(VoicePhase.COMMAND)
        } catch (_: TimeoutCancellationException) {
            stopWithStatus(VoicePhase.FAILED)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            stopWithStatus(VoicePhase.FAILED)
        }
    }

    private suspend fun reply(samples: ShortArray?) {
        try {
            val transcript = samples?.let { bridge.transcribe(it) }
            val result = transcript?.let(VoiceIntent::resolve)
            answer.value = VoiceAnswer(result)
            val speech = bridge.speak(VoiceIntent.reply(result))
            if (!transition(VoicePhase.SPEAKING)) return
            withTimeout(20_000) { VoicePlayback.play(speech) }
            delay(250)
            transition(VoicePhase.ARMED)
        } catch (_: TimeoutCancellationException) {
            stopWithStatus(VoicePhase.FAILED)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            stopWithStatus(VoicePhase.FAILED)
        }
    }

    private fun stopWithStatus(next: VoicePhase) {
        if (transition(next)) stopCapture()
    }

    private fun transition(next: VoicePhase, step: Int = 0): Boolean = synchronized(stateLock) {
        if (closed) return@synchronized false
        phase = next
        status.value = VoiceStatus(next, step)
        true
    }
}
