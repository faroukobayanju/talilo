package com.kilolo.app

import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.PI
import kotlin.math.sin

internal class VoiceBridge {
    suspend fun ready(): Boolean =
        JSONObject(request("/health", limit = 1024).decodeToString()).getBoolean("ready")

    suspend fun transcribe(samples: ShortArray): String =
        JSONObject(request("/transcribe", "audio/wav", wave(samples), 8192).decodeToString()).getString("text")

    suspend fun speak(text: String): ByteArray = request(
        "/speak", "application/json", JSONObject().put("text", text).toString().encodeToByteArray(), 512 * 1024
    )

    private suspend fun request(
        route: String,
        type: String? = null,
        payload: ByteArray? = null,
        limit: Int
    ): ByteArray = suspendCancellableCoroutine { continuation ->
        check(BuildConfig.DEBUG)
        val connection = URL("http://127.0.0.1:8765$route")
            .openConnection(Proxy.NO_PROXY) as HttpURLConnection
        continuation.invokeOnCancellation { connection.disconnect() }
        executor.execute {
            try {
                if (!continuation.isActive) return@execute
                connection.connectTimeout = 2000
                connection.readTimeout = if (payload == null) 2000 else 17_000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                if (payload != null) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", type)
                    connection.setFixedLengthStreamingMode(payload.size)
                    connection.outputStream.use { it.write(payload) }
                }
                if (connection.responseCode != HttpURLConnection.HTTP_OK || connection.contentLength > limit) {
                    throw IOException("Voice bridge response unavailable")
                }
                val bytes = connection.inputStream.use { input ->
                    val result = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    var count = input.read(buffer)
                    while (count != -1) {
                        if (result.size() + count > limit) throw IOException("Voice bridge payload too large")
                        result.write(buffer, 0, count)
                        count = input.read(buffer)
                    }
                    result.toByteArray()
                }
                continuation.resume(bytes)
            } catch (failure: Exception) {
                continuation.resumeWithException(failure)
            } finally {
                connection.disconnect()
            }
        }
    }

    companion object {
        private val executor = Executors.newFixedThreadPool(2) { task ->
            Thread(task, "Talilo voice bridge").apply { isDaemon = true }
        }

        internal fun wave(samples: ShortArray): ByteArray {
            val bytes = samples.size * Short.SIZE_BYTES
            return ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".encodeToByteArray())
                putInt(bytes + 36)
                put("WAVEfmt ".encodeToByteArray())
                putInt(16)
                putShort(1)
                putShort(1)
                putInt(MicrophoneCapture.SAMPLE_RATE_HZ)
                putInt(MicrophoneCapture.SAMPLE_RATE_HZ * Short.SIZE_BYTES)
                putShort(Short.SIZE_BYTES.toShort())
                putShort(16)
                put("data".encodeToByteArray())
                putInt(bytes)
                for (sample in samples) putShort(sample)
            }.array()
        }
    }
}

internal object VoicePlayback {
    private val cueAudio by lazy {
        val rate = MicrophoneCapture.SAMPLE_RATE_HZ
        val duration = rate * 160 / 1000
        val ramp = rate * 8 / 1000
        val samples = ShortArray(duration) { index ->
            val gain = minOf(index, duration - 1 - index, ramp).toDouble() / ramp
            (sin(index * 2 * PI * 880 / rate) * gain * 10_000).toInt().toShort()
        }
        VoiceBridge.wave(samples)
    }

    suspend fun cue() = play(cueAudio, AudioAttributes.CONTENT_TYPE_SONIFICATION)

    suspend fun play(bytes: ByteArray, contentType: Int = AudioAttributes.CONTENT_TYPE_SPEECH) =
        suspendCancellableCoroutine<Unit> { continuation ->
            val player = MediaPlayer()
            val released = AtomicBoolean()
            fun releasePlayer(): Boolean {
                if (!released.compareAndSet(false, true)) return false
                player.release()
                return true
            }

            fun finish(failure: Throwable?) {
                if (!releasePlayer()) return
                if (failure == null) continuation.resume(Unit) else continuation.resumeWithException(failure)
            }
            continuation.invokeOnCancellation { releasePlayer() }
            if (!continuation.isActive) return@suspendCancellableCoroutine
            try {
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(contentType)
                        .build()
                )
                player.setDataSource(object : MediaDataSource() {
                    override fun getSize() = bytes.size.toLong()
                    override fun close() = Unit

                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                        if (position >= bytes.size) return -1
                        val start = position.toInt()
                        val count = minOf(size, bytes.size - start)
                        bytes.copyInto(buffer, offset, start, start + count)
                        return count
                    }
                })
                player.setOnPreparedListener {
                    if (!continuation.isActive) return@setOnPreparedListener
                    try {
                        it.start()
                    } catch (failure: IllegalStateException) {
                        finish(failure)
                    }
                }
                player.setOnCompletionListener { finish(null) }
                player.setOnErrorListener { _, _, _ ->
                    finish(IOException("Voice playback unavailable"))
                    true
                }
                player.prepareAsync()
            } catch (failure: Exception) {
                finish(failure)
            }
        }
}
