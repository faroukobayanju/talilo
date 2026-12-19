package com.kilolo.app

import android.content.Context
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

internal typealias WakeExample = Array<FloatArray>

internal class WakeProfile private constructor(private val examples: List<WakeExample>) {
    private val positives = examples.take(POSITIVE_COUNT)
    private val negatives = examples.drop(POSITIVE_COUNT)
    private val positiveDistance = positives.indices.maxOf { index ->
        positives.indices.filter { it != index }.minOf { distance(positives[index], positives[it]) }
    }
    private val negativeDistance = negatives.minOf { negative ->
        positives.minOf { distance(negative, it) }
    }

    private val isSeparated = negativeDistance > positiveDistance * 1.15
    private val threshold = minOf(positiveDistance * 1.5 + 0.04, negativeDistance * 0.88)

    fun matches(example: WakeExample): Boolean {
        val positive = positives.minOf { distance(example, it) }
        val negative = negatives.minOf { distance(example, it) }
        return positive <= threshold && positive < negative * 0.88
    }

    fun write(output: DataOutputStream) {
        output.writeInt(VERSION)
        for (example in examples) for (frame in example) for (value in frame) output.writeFloat(value)
    }

    companion object {
        const val POSITIVE_COUNT = 3
        const val EXAMPLE_COUNT = 5
        private const val VERSION = 1

        fun build(examples: List<WakeExample>): WakeProfile? {
            if (examples.size != EXAMPLE_COUNT) return null
            return WakeProfile(examples.toList()).takeIf { it.isSeparated }
        }

        fun read(input: DataInputStream): WakeProfile? {
            if (input.readInt() != VERSION) return null
            val examples = List(EXAMPLE_COUNT) {
                Array(WakeFeatures.FRAME_COUNT) {
                    FloatArray(WakeFeatures.COEFFICIENT_COUNT) {
                        input.readFloat().also { if (!it.isFinite() || abs(it) > 100f) throw IOException() }
                    }
                }
            }
            return if (input.read() == -1) build(examples) else null
        }

        /** Compare local spectral shapes with a narrow timing allowance. */
        private fun distance(first: WakeExample, second: WakeExample): Double {
            var previous = DoubleArray(first.size + 1) { Double.POSITIVE_INFINITY }
            var row = previous.copyOf()
            previous[0] = 0.0
            for (i in first.indices) {
                row.fill(Double.POSITIVE_INFINITY)
                for (j in maxOf(0, i - 4)..minOf(second.lastIndex, i + 4)) {
                    val cost = first[i].indices.sumOf { coefficient ->
                        val difference = (first[i][coefficient] - second[j][coefficient]).toDouble()
                        difference * difference
                    } / WakeFeatures.COEFFICIENT_COUNT
                    row[j + 1] = cost + minOf(previous[j], previous[j + 1], row[j])
                }
                val reuse = previous
                previous = row
                row = reuse
            }
            return previous.last() / first.size
        }
    }
}

internal class WakeEnrollment(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "talilo-wake-v1"))

    fun load(): WakeProfile? = try {
        DataInputStream(file.openRead()).use(WakeProfile::read)
    } catch (_: IOException) {
        null
    }

    fun store(profile: WakeProfile): Boolean {
        val output = try {
            file.startWrite()
        } catch (_: IOException) {
            return false
        }
        return try {
            val data = DataOutputStream(output)
            profile.write(data)
            data.flush()
            file.finishWrite(output)
            true
        } catch (_: IOException) {
            file.failWrite(output)
            false
        }
    }
}

internal object WakeFeatures {
    const val FRAME_COUNT = 24
    const val COEFFICIENT_COUNT = 12
    private const val WINDOW = 400
    private const val FFT_SIZE = 512
    private const val FILTERS = 24
    private const val RATE = MicrophoneCapture.SAMPLE_RATE_HZ
    private val window = DoubleArray(WINDOW) { 0.54 - 0.46 * cos(2 * PI * it / (WINDOW - 1)) }
    private val cosine = Array(COEFFICIENT_COUNT) { index ->
        DoubleArray(FILTERS) { cos(PI * (index + 1) * (it + 0.5) / FILTERS) / FILTERS }
    }
    private val bands = IntArray(FILTERS + 2) {
        val lowMel = 2595 * kotlin.math.log10(1 + 100.0 / 700)
        val highMel = 2595 * kotlin.math.log10(1 + 7200.0 / 700)
        val mel = lowMel + (highMel - lowMel) * it / (FILTERS + 1)
        val hertz = 700 * (10.0.pow(mel / 2595) - 1)
        ((FFT_SIZE + 1) * hertz / RATE).toInt()
    }
    private val reverse = IntArray(FFT_SIZE) { Integer.reverse(it) ushr (32 - 9) }
    private val fftCosine = DoubleArray(FFT_SIZE / 2) { cos(-2 * PI * it / FFT_SIZE) }
    private val fftSine = DoubleArray(FFT_SIZE / 2) { sin(-2 * PI * it / FFT_SIZE) }

    fun extract(samples: ShortArray): WakeExample {
        require(samples.size >= WINDOW)
        val real = DoubleArray(FFT_SIZE)
        val imaginary = DoubleArray(FFT_SIZE)
        val power = DoubleArray(FFT_SIZE / 2)
        val energy = DoubleArray(FILTERS)
        return Array(FRAME_COUNT) { frame ->
            val start = frame * (samples.size - WINDOW) / (FRAME_COUNT - 1)
            real.fill(0.0)
            imaginary.fill(0.0)
            for (index in window.indices) {
                val sample = samples[start + index].toDouble()
                val previous = samples[maxOf(0, start + index - 1)].toDouble()
                real[reverse[index]] = (sample - 0.97 * previous) * window[index]
            }
            transform(real, imaginary)
            for (index in power.indices) {
                power[index] = real[index] * real[index] + imaginary[index] * imaginary[index]
            }
            val floor = maxOf(1.0, power.max() * 1e-5)
            for (band in energy.indices) {
                val low = bands[band]
                val center = bands[band + 1]
                val high = bands[band + 2]
                var value = 0.0
                for (bin in low until center) value += power[bin] * (bin - low) / (center - low)
                for (bin in center until high) value += power[bin] * (high - bin) / (high - center)
                energy[band] = ln(maxOf(floor, value))
            }
            FloatArray(COEFFICIENT_COUNT) { coefficient ->
                energy.indices.sumOf { energy[it] * cosine[coefficient][it] }.toFloat()
            }
        }
    }

    private fun transform(real: DoubleArray, imaginary: DoubleArray) {
        var width = 2
        while (width <= FFT_SIZE) {
            val half = width / 2
            for (base in 0 until FFT_SIZE step width) {
                for (offset in 0 until half) {
                    val bin = offset * FFT_SIZE / width
                    val first = base + offset
                    val second = first + half
                    val mixedReal = real[second] * fftCosine[bin] - imaginary[second] * fftSine[bin]
                    val mixedImaginary = real[second] * fftSine[bin] + imaginary[second] * fftCosine[bin]
                    real[second] = real[first] - mixedReal
                    imaginary[second] = imaginary[first] - mixedImaginary
                    real[first] += mixedReal
                    imaginary[first] += mixedImaginary
                }
            }
            width *= 2
        }
    }
}
