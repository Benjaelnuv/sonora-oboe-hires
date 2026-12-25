// SPDX-License-Identifier: MIT
package org.hiresplayer.core.spectrogram

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Window functions supported by [FftEngine]. */
enum class WindowFunction {
    HANN,
    BLACKMAN_HARRIS
}

/**
 * Computed Short-Time Fourier Transform (STFT) spectrogram matrix.
 *
 * [magnitudesDb] is row-major (`frameCount * binCount`) in dBFS clamped to `[-120, 0]`.
 */
data class SpectrogramMatrix(
    val sampleRateHz: Int,
    val fftSize: Int,
    val hopSize: Int,
    val frameCount: Int,
    val binCount: Int,
    val magnitudesDb: FloatArray,
    val averageSpectrumDb: FloatArray
) {
    val nyquistHz: Double get() = sampleRateHz * 0.5
    val hzPerBin: Double get() = nyquistHz / (binCount - 1).coerceAtLeast(1)

    fun magnitudeAt(frame: Int, bin: Int): Float = magnitudesDb[frame * binCount + bin]

    fun binForFrequency(freqHz: Double): Int =
        (freqHz / hzPerBin).toInt().coerceIn(0, binCount - 1)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpectrogramMatrix) return false
        return sampleRateHz == other.sampleRateHz &&
            fftSize == other.fftSize &&
            hopSize == other.hopSize &&
            frameCount == other.frameCount &&
            binCount == other.binCount &&
            magnitudesDb.contentEquals(other.magnitudesDb) &&
            averageSpectrumDb.contentEquals(other.averageSpectrumDb)
    }

    override fun hashCode(): Int {
        var result = sampleRateHz
        result = 31 * result + fftSize
        result = 31 * result + hopSize
        result = 31 * result + frameCount
        result = 31 * result + binCount
        result = 31 * result + magnitudesDb.contentHashCode()
        result = 31 * result + averageSpectrumDb.contentHashCode()
        return result
    }
}

/**
 * Pure Kotlin iterative Cooley-Tukey Radix-2 FFT and STFT engine.
 * Window normalization uses `2.0 / windowSum` so a unit-amplitude sine wave peaks near 0 dBFS.
 */
object FftEngine {

    const val FLOOR_DB = -120.0f

    fun isPowerOfTwo(n: Int): Boolean = n >= 2 && (n and (n - 1)) == 0

    fun buildWindow(size: Int, windowFunction: WindowFunction = WindowFunction.HANN): DoubleArray {
        val window = DoubleArray(size) { 1.0 }
        if (size <= 1) return window
        val denom = (size - 1).toDouble()
        for (i in 0 until size) {
            val x = i.toDouble() / denom
            window[i] = when (windowFunction) {
                WindowFunction.HANN -> 0.5 * (1.0 - cos(2.0 * PI * x))
                WindowFunction.BLACKMAN_HARRIS -> {
                    0.35875 -
                        0.48829 * cos(2.0 * PI * x) +
                        0.14128 * cos(4.0 * PI * x) -
                        0.01168 * cos(6.0 * PI * x)
                }
            }
        }
        return window
    }

    /** In-place iterative Radix-2 FFT on parallel [real] and [imag] arrays. */
    fun fftInPlace(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        require(n == imag.size) { "Real and imag arrays must have identical length" }
        require(isPowerOfTwo(n)) { "FFT size must be a power of two >= 2, got $n" }

        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len.toDouble()
            val wLenR = cos(angle)
            val wLenI = sin(angle)
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wR = 1.0
                var wI = 0.0
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }

    /** Computes a normalized STFT spectrogram matrix from mono float32 PCM samples. */
    fun computeSpectrogram(
        monoSamples: FloatArray,
        sampleRateHz: Int,
        fftSize: Int = 2048,
        hopSize: Int = fftSize / 4,
        windowFunction: WindowFunction = WindowFunction.HANN
    ): SpectrogramMatrix {
        val safeRate = max(8_000, sampleRateHz)
        val safeFft = if (isPowerOfTwo(fftSize) && fftSize >= 64) fftSize else 2048
        val safeHop = max(1, hopSize)
        val binCount = safeFft / 2 + 1

        if (monoSamples.isEmpty()) {
            return SpectrogramMatrix(
                sampleRateHz = safeRate,
                fftSize = safeFft,
                hopSize = safeHop,
                frameCount = 0,
                binCount = binCount,
                magnitudesDb = FloatArray(0),
                averageSpectrumDb = FloatArray(binCount) { FLOOR_DB }
            )
        }

        val window = buildWindow(safeFft, windowFunction)
        val windowSum = window.sum()
        val norm = if (windowSum > 0.0) 2.0 / windowSum else 2.0 / safeFft.toDouble()

        val frameCount = if (monoSamples.size > safeFft) {
            1 + (monoSamples.size - safeFft) / safeHop
        } else {
            1
        }

        val magnitudes = FloatArray(frameCount * binCount) { FLOOR_DB }
        val powerSum = DoubleArray(binCount)
        val real = DoubleArray(safeFft)
        val imag = DoubleArray(safeFft)

        for (f in 0 until frameCount) {
            val offset = f * safeHop
            for (i in 0 until safeFft) {
                val sample = if (offset + i < monoSamples.size) monoSamples[offset + i].toDouble() else 0.0
                real[i] = sample * window[i]
                imag[i] = 0.0
            }
            fftInPlace(real, imag)

            val rowOffset = f * binCount
            for (b in 0 until binCount) {
                val scale = if (b == 0 || b == safeFft / 2) norm * 0.5 else norm
                val mag = sqrt(real[b] * real[b] + imag[b] * imag[b]) * scale
                val db = if (mag > 1e-6) {
                    max(FLOOR_DB.toDouble(), min(0.0, 20.0 * log10(mag))).toFloat()
                } else {
                    FLOOR_DB
                }
                magnitudes[rowOffset + b] = db
                powerSum[b] += mag * mag
            }
        }

        val avgSpectrum = FloatArray(binCount) { FLOOR_DB }
        for (b in 0 until binCount) {
            val rms = sqrt(powerSum[b] / frameCount.toDouble())
            avgSpectrum[b] = if (rms > 1e-6) {
                max(FLOOR_DB.toDouble(), min(0.0, 20.0 * log10(rms))).toFloat()
            } else {
                FLOOR_DB
            }
        }

        return SpectrogramMatrix(
            sampleRateHz = safeRate,
            fftSize = safeFft,
            hopSize = safeHop,
            frameCount = frameCount,
            binCount = binCount,
            magnitudesDb = magnitudes,
            averageSpectrumDb = avgSpectrum
        )
    }

    /** Computes Pearson correlation between two spectra in `[minFreqHz, maxFreqHz]`. */
    fun pearsonCorrelation(
        specA: FloatArray,
        specB: FloatArray,
        sampleRateHz: Int,
        minFreqHz: Double = 200.0,
        maxFreqHz: Double = 16_000.0
    ): Double {
        val bins = min(specA.size, specB.size)
        if (bins < 4 || sampleRateHz <= 0) return 0.0
        val nyquist = sampleRateHz * 0.5
        val hzPerBin = nyquist / (bins - 1).toDouble()
        val b0 = (max(0.0, minFreqHz) / hzPerBin).toInt().coerceIn(0, bins - 1)
        val b1 = (min(nyquist, maxFreqHz) / hzPerBin).toInt().coerceIn(0, bins - 1)
        if (b1 <= b0) return 0.0

        val n = (b1 - b0 + 1).toDouble()
        var sumA = 0.0
        var sumB = 0.0
        for (b in b0..b1) {
            sumA += specA[b]
            sumB += specB[b]
        }
        val meanA = sumA / n
        val meanB = sumB / n

        var num = 0.0
        var denA = 0.0
        var denB = 0.0
        for (b in b0..b1) {
            val da = specA[b] - meanA
            val db = specB[b] - meanB
            num += da * db
            denA += da * da
            denB += db * db
        }
        val denom = sqrt(denA * denB)
        if (denom < 1e-12) return 0.0
        return (num / denom).coerceIn(-1.0, 1.0)
    }
}
