package com.kilolo.app

import kotlin.math.sqrt

internal sealed interface Utterance {
    data class Spoken(val samples: ShortArray) : Utterance
    data object Rejected : Utterance
    data object TimedOut : Utterance
}

/** Bounded energy segmentation over 20 ms blocks, tolerant of partial microphone reads. */
internal class UtteranceSegmenter(
    private val frameLimit: Int,
    private val silenceEnd: Int,
    private val startDeadline: Int? = null
) {
    private val frame = ShortArray(FRAME_SIZE)
    private val prefix = ShortArray(FRAME_SIZE * PREFIX_FRAMES)
    private val speech = ShortArray(FRAME_SIZE * frameLimit)
    private var frameFill = 0
    private var prefixFill = 0
    private var speechFill = 0
    private var quietFrames = 0
    private var voicedFrames = 0
    private var elapsedFrames = 0
    private var noise = 100.0
    private var discarding = false

    fun accept(samples: ShortArray, count: Int, emit: (Utterance) -> Unit) {
        var offset = 0
        while (offset < count) {
            val copied = minOf(frame.size - frameFill, count - offset)
            samples.copyInto(frame, frameFill, offset, offset + copied)
            frameFill += copied
            offset += copied
            if (frameFill == frame.size) {
                frameFill = 0
                process()?.let(emit)
            }
        }
    }

    private fun process(): Utterance? {
        elapsedFrames += 1
        val level = sqrt(frame.sumOf { it.toDouble() * it } / frame.size)
        val voiced = level >= maxOf(175.0, noise * 2.7)
        if (!voiced && speechFill == 0 && !discarding) noise = noise * 0.95 + level * 0.05

        if (discarding) {
            quietFrames = if (voiced) 0 else quietFrames + 1
            if (quietFrames >= silenceEnd) {
                discarding = false
                quietFrames = 0
            }
            return null
        }
        if (speechFill == 0 && !voiced) {
            if (startDeadline != null && elapsedFrames >= startDeadline) {
                elapsedFrames = 0
                return Utterance.TimedOut
            }
            rememberPrefix()
            return null
        }

        if (speechFill == 0) {
            prefix.copyInto(speech, endIndex = prefixFill)
            speechFill = prefixFill
            prefixFill = 0
        }
        frame.copyInto(speech, speechFill)
        speechFill += frame.size
        if (voiced) voicedFrames += 1
        quietFrames = if (voiced) 0 else quietFrames + 1
        if (quietFrames >= silenceEnd) {
            // Keep a short natural tail while removing the silence used to detect the endpoint.
            val end = speechFill - (silenceEnd - 2) * frame.size
            val result = if (voicedFrames >= MIN_VOICED_FRAMES) {
                Utterance.Spoken(speech.copyOf(end))
            } else {
                Utterance.Rejected
            }
            reset()
            return result
        }
        if (speechFill == speech.size) {
            val result = if (startDeadline != null && voicedFrames >= MIN_VOICED_FRAMES) {
                Utterance.Spoken(speech.copyOf())
            } else {
                Utterance.Rejected
            }
            reset()
            discarding = true
            return result
        }
        return null
    }

    private fun rememberPrefix() {
        if (prefixFill == prefix.size) {
            prefix.copyInto(prefix, endIndex = prefix.size, startIndex = frame.size)
            prefixFill -= frame.size
        }
        frame.copyInto(prefix, prefixFill)
        prefixFill += frame.size
    }

    private fun reset() {
        speechFill = 0
        prefixFill = 0
        voicedFrames = 0
        quietFrames = 0
        elapsedFrames = 0
    }

    companion object {
        private const val FRAME_SIZE = 320
        private const val PREFIX_FRAMES = 5
        private const val MIN_VOICED_FRAMES = 8

        fun wake() = UtteranceSegmenter(frameLimit = 80, silenceEnd = 11)
        fun command() = UtteranceSegmenter(frameLimit = 250, silenceEnd = 24, startDeadline = 150)
    }
}
