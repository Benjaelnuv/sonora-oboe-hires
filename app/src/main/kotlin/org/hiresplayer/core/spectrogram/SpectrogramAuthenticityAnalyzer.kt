// SPDX-License-Identifier: MIT
package org.hiresplayer.core.spectrogram

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Authenticity verdict assigned after spectral cutoff and ultrasonic energy analysis. */
enum class AuthenticityVerdict(val label: String) {
    AUTHENTIC_HIRES_100("100% Hi-Res Auténtico"),
    AUTHENTIC_LOSSLESS_CD("Lossless CD Auténtico (44.1 kHz)"),
    SUSPECTED_UPSAMPLED_FAKE_HIRES("Sospecha de Falso Hi-Res (Upsampled)"),
    LOSSY_TRANSCODE_DETECTED("Transcodificación Lossy Detectada"),
    INSUFFICIENT_SIGNAL("Señal Insuficiente o Silencio")
}

/** Detailed authenticity metrics returned by [SpectrogramAuthenticityAnalyzer]. */
data class AuthenticityReport(
    val verdict: AuthenticityVerdict,
    val nominalSampleRateHz: Int,
    val nominalBitDepth: Int,
    val effectiveCutoffHz: Double,
    val shelfSharpnessDbPerKhz: Double,
    val ultrasonicEnergyRatioDb: Double,
    val upsamplingArtifactScore: Double,
    val authenticityScore: Int,
    val estimatedSourceProfile: String,
    val explanation: String
)

/**
 * Spectral forensics analyzer detecting true Hi-Res audio (>22 kHz content),
 * genuine CD lossless (~20–22.05 kHz), upsampled fake Hi-Res files,
 * and lossy transcodes (128k AAC/MP3, 192k, 256k Opus/YouTube Music, 320k MP3).
 */
object SpectrogramAuthenticityAnalyzer {

    fun analyze(
        spectrogram: SpectrogramMatrix,
        nominalBitDepth: Int = 24,
        thresholdDropDb: Double = 60.0
    ): AuthenticityReport {
        val avg = spectrogram.averageSpectrumDb
        val sr = spectrogram.sampleRateHz
        if (avg.size < 8 || spectrogram.frameCount == 0) {
            return AuthenticityReport(
                verdict = AuthenticityVerdict.INSUFFICIENT_SIGNAL,
                nominalSampleRateHz = sr,
                nominalBitDepth = nominalBitDepth,
                effectiveCutoffHz = 0.0,
                shelfSharpnessDbPerKhz = 0.0,
                ultrasonicEnergyRatioDb = -120.0,
                upsamplingArtifactScore = 0.0,
                authenticityScore = 0,
                estimatedSourceProfile = "Desconocido",
                explanation = "No hay suficientes muestras PCM para calcular el espectrograma."
            )
        }

        val refLevelDb = measureReferenceDb(avg, spectrogram.hzPerBin, spectrogram.nyquistHz)
        if (refLevelDb <= -90.0) {
            return AuthenticityReport(
                verdict = AuthenticityVerdict.INSUFFICIENT_SIGNAL,
                nominalSampleRateHz = sr,
                nominalBitDepth = nominalBitDepth,
                effectiveCutoffHz = 0.0,
                shelfSharpnessDbPerKhz = 0.0,
                ultrasonicEnergyRatioDb = -120.0,
                upsamplingArtifactScore = 0.0,
                authenticityScore = 0,
                estimatedSourceProfile = "Silencio",
                explanation = "El archivo contiene únicamente silencio o ruido muy bajo (< -90 dBFS)."
            )
        }

        val cutoffHz = estimateCutoffFrequencyHz(avg, spectrogram.hzPerBin, refLevelDb, thresholdDropDb)
        val sharpness = computeShelfSharpnessDbPerKhz(avg, spectrogram.hzPerBin, spectrogram.nyquistHz, cutoffHz)
        val ultraRatioDb = computeUltrasonicEnergyRatioDb(avg, spectrogram.hzPerBin, spectrogram.nyquistHz)

        val isHiResContainer = sr >= 48_000 && (sr >= 88_200 || nominalBitDepth >= 24)
        val hasUltrasonicContent = sr > 48_000 && cutoffHz >= 23_500.0 && ultraRatioDb > -55.0

        val upsamplingScore = when {
            sr > 48_000 && cutoffHz <= 22_300.0 -> {
                val base = ((22_500.0 - cutoffHz) / 6_000.0).coerceIn(0.45, 1.0)
                val shelfBonus = (sharpness / 80.0).coerceIn(0.0, 0.35)
                (base * 0.7 + shelfBonus).coerceIn(0.0, 1.0)
            }
            sr > 48_000 && ultraRatioDb <= -65.0 -> 0.85
            else -> (sharpness / 150.0).coerceIn(0.0, 0.25)
        }

        val estimatedProfile = estimateSourceProfile(cutoffHz, sr, hasUltrasonicContent, sharpness)

        val (verdict, score, explanation) = when {
            // Clear lossy cutoff below 19.6 kHz regardless of container sample rate
            cutoffHz < 19_600.0 -> {
                val lossyScore = (cutoffHz / 22_000.0 * 48.0).roundToInt().coerceIn(5, 49)
                Triple(
                    AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED,
                    lossyScore,
                    "Corte abrupto detectado en ${cutoffHz.roundToInt()} Hz (pendiente ${sharpness.roundToInt()} dB/kHz). Perfil estimado: $estimatedProfile."
                )
            }
            // High-res container (>48 kHz) with ultrasonic spectrum genuinely populated
            hasUltrasonicContent -> {
                val hiScore = (90 + ((cutoffHz - 23_500.0) / 1_600.0).roundToInt()).coerceIn(90, 100)
                Triple(
                    AuthenticityVerdict.AUTHENTIC_HIRES_100,
                    hiScore,
                    "Energía real por encima de 20 kHz hasta ${cutoffHz.roundToInt()} Hz (relación ultrasónica ${"%.1f".format(ultraRatioDb)} dB). Hi-Res 100% auténtico."
                )
            }
            // High-res sample rate (>48 kHz) whose spectrum terminates at CD/lossy boundary
            sr > 48_000 && cutoffHz <= 22_500.0 -> {
                val isLossyBrick = cutoffHz < 20_600.0 && sharpness > 22.0
                if (isLossyBrick) {
                    Triple(
                        AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED,
                        42,
                        "Archivo declarado en ${sr / 1000.0} kHz pero cortado en ${cutoffHz.roundToInt()} Hz (${sharpness.roundToInt()} dB/kHz): posible transcode lossy upsampled."
                    )
                } else {
                    Triple(
                        AuthenticityVerdict.SUSPECTED_UPSAMPLED_FAKE_HIRES,
                        56,
                        "Contenedor ${sr / 1000.0} kHz sin contenido ultrasónico útil (corte en ${cutoffHz.roundToInt()} Hz). Probablemente escalado desde 44.1 kHz (fake Hi-Res)."
                    )
                }
            }
            // 44.1 / 48 kHz container with cutoff in 19.6–20.6 kHz and steep shelf indicates high-bitrate lossy
            sr <= 48_000 && cutoffHz < 20_600.0 && sharpness > 22.0 -> {
                Triple(
                    AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED,
                    52,
                    "Corte característico de códec lossy de alto bitrate en ${cutoffHz.roundToInt()} Hz (${estimatedProfile})."
                )
            }
            // Genuine CD / 48 kHz lossless
            else -> {
                val cdScore = if (isHiResContainer) 88 else 95
                Triple(
                    AuthenticityVerdict.AUTHENTIC_LOSSLESS_CD,
                    cdScore,
                    "Espectro completo hasta ${cutoffHz.roundToInt()} Hz sin signos de corte lossy."
                )
            }
        }

        return AuthenticityReport(
            verdict = verdict,
            nominalSampleRateHz = sr,
            nominalBitDepth = nominalBitDepth,
            effectiveCutoffHz = cutoffHz,
            shelfSharpnessDbPerKhz = sharpness,
            ultrasonicEnergyRatioDb = ultraRatioDb,
            upsamplingArtifactScore = upsamplingScore,
            authenticityScore = score,
            estimatedSourceProfile = estimatedProfile,
            explanation = explanation
        )
    }

    /** Convenience helper running STFT + authenticity analysis directly on mono PCM samples. */
    fun analyzeSamples(
        monoSamples: FloatArray,
        sampleRateHz: Int,
        nominalBitDepth: Int = 24,
        fftSize: Int = 4096,
        hopSize: Int = 1024
    ): Pair<SpectrogramMatrix, AuthenticityReport> {
        val spec = FftEngine.computeSpectrogram(monoSamples, sampleRateHz, fftSize, hopSize)
        return spec to analyze(spec, nominalBitDepth)
    }

    private fun measureReferenceDb(avg: FloatArray, hzPerBin: Double, nyquistHz: Double): Double {
        val b0 = (1_000.0 / hzPerBin).toInt().coerceIn(0, avg.lastIndex)
        val b1 = (min(12_000.0, nyquistHz * 0.9) / hzPerBin).toInt().coerceIn(0, avg.lastIndex)
        val active = ArrayList<Float>()
        for (b in b0..b1) {
            if (avg[b] > -95f) active.add(avg[b])
        }
        return if (active.isNotEmpty()) {
            active.sort()
            active[active.size * 3 / 4].toDouble()
        } else {
            avg.maxOrNull()?.toDouble() ?: -120.0
        }
    }

    private fun estimateCutoffFrequencyHz(
        avg: FloatArray,
        hzPerBin: Double,
        refLevelDb: Double,
        thresholdDropDb: Double
    ): Double {
        val threshold = max(FftEngine.FLOOR_DB + 8.0, refLevelDb - thresholdDropDb)
        for (b in avg.lastIndex downTo 1) {
            if (avg[b] >= threshold) {
                return b * hzPerBin
            }
        }
        return 0.0
    }

    private fun computeShelfSharpnessDbPerKhz(
        avg: FloatArray,
        hzPerBin: Double,
        nyquistHz: Double,
        cutoffHz: Double
    ): Double {
        if (cutoffHz <= 1_000.0 || avg.size < 4) return 0.0
        fun bandMean(fMin: Double, fMax: Double): Double {
            val b0 = (max(0.0, fMin) / hzPerBin).toInt().coerceIn(0, avg.lastIndex)
            val b1 = (min(nyquistHz, fMax) / hzPerBin).toInt().coerceIn(0, avg.lastIndex)
            if (b1 < b0) return FftEngine.FLOOR_DB.toDouble()
            var sum = 0.0
            for (b in b0..b1) sum += avg[b]
            return sum / (b1 - b0 + 1).toDouble()
        }
        val below = bandMean(cutoffHz - 1_000.0, cutoffHz - 150.0)
        val above = bandMean(cutoffHz + 150.0, cutoffHz + 1_150.0)
        return max(0.0, below - above)
    }

    private fun computeUltrasonicEnergyRatioDb(
        avg: FloatArray,
        hzPerBin: Double,
        nyquistHz: Double
    ): Double {
        if (nyquistHz <= 20_500.0) return -120.0
        fun bandMean(fMin: Double, fMax: Double): Double {
            val b0 = (fMin / hzPerBin).toInt().coerceIn(0, avg.lastIndex)
            val b1 = (min(nyquistHz * 0.98, fMax) / hzPerBin).toInt().coerceIn(0, avg.lastIndex)
            if (b1 <= b0) return FftEngine.FLOOR_DB.toDouble()
            var sum = 0.0
            for (b in b0..b1) sum += avg[b]
            return sum / (b1 - b0 + 1).toDouble()
        }
        val mid = bandMean(1_000.0, 10_000.0)
        val ultra = bandMean(20_500.0, min(40_000.0, nyquistHz * 0.98))
        return ultra - mid
    }

    private fun estimateSourceProfile(
        cutoffHz: Double,
        sampleRateHz: Int,
        hasUltrasonic: Boolean,
        sharpness: Double
    ): String = when {
        hasUltrasonic -> "Master Hi-Res (${sampleRateHz / 1000.0} kHz)"
        cutoffHz < 16_500.0 -> "Lossy ~128 kbps (MP3/AAC 140 YouTube Music)"
        cutoffHz < 18_800.0 -> "Lossy ~192 kbps (AAC/MP3)"
        cutoffHz < 20_600.0 && sharpness > 22.0 -> "Lossy ~256 kbps AAC / Opus 251 (YouTube Music)"
        cutoffHz < 20_600.0 -> "Lossy ~320 kbps CBR/V0 o filtro pasa-bajos"
        sampleRateHz > 48_000 -> "CD 44.1 kHz escalado (upsampled)"
        else -> "CD Lossless 16-bit / 44.1 kHz"
    }
}
