// SPDX-License-Identifier: MIT
package org.hiresplayer.core.ytmusic

import org.hiresplayer.core.spectrogram.FftEngine
import org.hiresplayer.core.spectrogram.SpectrogramMatrix
import org.hiresplayer.core.util.SimpleJson
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Thrown whenever a remote HTTP request is attempted while [YouTubeMusicConfig.localOnlyMode] is true. */
class LocalModeBlockedException(message: String) : SecurityException(message)

/**
 * YouTube Music integration configuration.
 * Defaults to **100% local-only mode** (`localOnlyMode = true`) with zero external network calls.
 */
data class YouTubeMusicConfig(
    val localOnlyMode: Boolean = true,
    val youtubeApiKey: String? = null,
    val connectTimeoutMs: Int = 5_000
)

/** Reference codec profiles matching YouTube Music public audio delivery tiers. */
enum class YouTubeMusicStreamProfile(
    val displayName: String,
    val itag: Int,
    val approxBitrateKbps: Int,
    val typicalCutoffHz: Double,
    val rolloffWidthHz: Double
) {
    YTM_AAC_140_128K("YouTube Music AAC 128k (itag 140)", 140, 128, 16_000.0, 900.0),
    YTM_OPUS_251_160K("YouTube Music Opus ~160k (itag 251)", 251, 160, 20_000.0, 1_100.0),
    YTM_AAC_141_256K("YouTube Music Premium AAC 256k (itag 141)", 141, 256, 20_200.0, 1_000.0)
}

/** Public track metadata resolved from YouTube Music (when opt-in online lookup is enabled). */
data class YouTubeMusicTrackRef(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String? = null,
    val isrc: String? = null,
    val durationSec: Int? = null
)

/** Contract for fetching YouTube Music metadata; blocked strictly when `localOnlyMode == true`. */
interface YouTubeMusicMetadataClient {
    fun searchTrack(query: String, config: YouTubeMusicConfig): List<YouTubeMusicTrackRef>
}

/**
 * Opt-in HTTP metadata client using YouTube Data API v3 / oEmbed.
 * Never performs any network call when [YouTubeMusicConfig.localOnlyMode] is `true`.
 */
class HttpYouTubeMusicClient : YouTubeMusicMetadataClient {

    override fun searchTrack(query: String, config: YouTubeMusicConfig): List<YouTubeMusicTrackRef> {
        if (config.localOnlyMode) {
            throw LocalModeBlockedException(
                "Modo 100% local activo: las consultas remotas a YouTube Music están bloqueadas."
            )
        }
        val apiKey = config.youtubeApiKey?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Se requiere una clave API de YouTube Data API v3 (opt-in).")
        val encoded = URLEncoder.encode(query, "UTF-8")
        val endpoint = "https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&videoCategoryId=10&maxResults=5&q=$encoded&key=$apiKey"
        val conn = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = config.connectTimeoutMs
            readTimeout = config.connectTimeoutMs
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("YouTube API respondió HTTP $code")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseSearchResponseJson(body)
        } finally {
            conn.disconnect()
        }
    }

    /** Pure JSON parser for YouTube Data API v3 search responses (unit-testable offline). */
    @Suppress("UNCHECKED_CAST")
    fun parseSearchResponseJson(json: String): List<YouTubeMusicTrackRef> {
        val root = SimpleJson.parseObject(json)
        val items = root["items"] as? List<*> ?: return emptyList()
        val results = ArrayList<YouTubeMusicTrackRef>()
        for (raw in items) {
            val item = raw as? Map<String, Any?> ?: continue
            val idMap = item["id"] as? Map<String, Any?> ?: continue
            val snippet = item["snippet"] as? Map<String, Any?> ?: continue
            val videoId = idMap["videoId"]?.toString()?.takeIf { it.isNotBlank() } ?: continue
            val title = snippet["title"]?.toString().orEmpty()
            val channel = snippet["channelTitle"]?.toString().orEmpty()
            val thumbs = snippet["thumbnails"] as? Map<String, Any?>
            val high = thumbs?.get("high") as? Map<String, Any?>
            val def = thumbs?.get("default") as? Map<String, Any?>
            val thumbUrl = (high?.get("url") ?: def?.get("url"))?.toString()
            results.add(
                YouTubeMusicTrackRef(
                    videoId = videoId,
                    title = title,
                    artist = channel,
                    thumbnailUrl = thumbUrl
                )
            )
        }
        return results
    }
}

/**
 * Generates deterministic offline YouTube Music reference spectra matching AAC/Opus low-pass masks
 * derived from the local track's sub-16 kHz spectrum. Requires zero network connectivity.
 */
object OfflineYouTubeMusicProfileProvider {

    fun synthesizeReferenceSpectrum(
        localSpectrogram: SpectrogramMatrix,
        profile: YouTubeMusicStreamProfile
    ): SpectrogramMatrix {
        val bins = localSpectrogram.binCount
        val frames = localSpectrogram.frameCount
        val hzPerBin = localSpectrogram.hzPerBin

        fun attenuationAt(freqHz: Double): Float {
            if (freqHz <= profile.typicalCutoffHz - 300.0) return 0f
            val over = freqHz - (profile.typicalCutoffHz - 300.0)
            val drop = (over / profile.rolloffWidthHz) * 75.0
            return drop.coerceIn(0.0, 95.0).toFloat()
        }

        val ytmAvg = FloatArray(bins) { b ->
            val att = attenuationAt(b * hzPerBin)
            (localSpectrogram.averageSpectrumDb[b] - att).coerceIn(FftEngine.FLOOR_DB, 0f)
        }

        val ytmMag = FloatArray(localSpectrogram.magnitudesDb.size)
        for (f in 0 until frames) {
            val row = f * bins
            for (b in 0 until bins) {
                val att = attenuationAt(b * hzPerBin)
                ytmMag[row + b] = (localSpectrogram.magnitudesDb[row + b] - att)
                    .coerceIn(FftEngine.FLOOR_DB, 0f)
            }
        }

        return SpectrogramMatrix(
            sampleRateHz = localSpectrogram.sampleRateHz,
            fftSize = localSpectrogram.fftSize,
            hopSize = localSpectrogram.hopSize,
            frameCount = frames,
            binCount = bins,
            magnitudesDb = ytmMag,
            averageSpectrumDb = ytmAvg
        )
    }
}

/** Final verdict of comparing a local file spectrogram against a YouTube Music reference. */
enum class YtmComparisonVerdict(val label: String) {
    VERIFIED_100_AUTHENTIC_LOSSLESS_OR_HIRES("100% Auténtico — Supera al stream de YouTube Music"),
    SUSPECTED_YTM_RIP_OR_LOSSY_TRANSCODE("Sospecha de rip de YouTube Music o transcode lossy"),
    DIFFERENT_MASTER_OR_TRACK_MISMATCH("Máster diferente o canción no coincidente"),
    OFFLINE_PROFILE_ESTIMATE("Estimación local frente a perfil de referencia YouTube Music")
}

/** Complete differential spectrogram report comparing local audio vs YouTube Music. */
data class YtmComparisonReport(
    val verdict: YtmComparisonVerdict,
    val referenceProfile: YouTubeMusicStreamProfile?,
    val masterMatchCorrelation: Double,
    val excessEnergyAbove16kDb: Double,
    val excessEnergyAbove20kDb: Double,
    val localAverageSpectrumDb: FloatArray,
    val ytmAverageSpectrumDb: FloatArray,
    /** Difference per frequency bin: `localDb - ytmDb`. */
    val deltaSpectrumDb: FloatArray,
    /** Row-major difference matrix clamped to `[-60, +60]` dB (when frame grids align). */
    val deltaMatrixDb: FloatArray,
    val explanation: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is YtmComparisonReport) return false
        return verdict == other.verdict &&
            referenceProfile == other.referenceProfile &&
            masterMatchCorrelation == other.masterMatchCorrelation &&
            excessEnergyAbove16kDb == other.excessEnergyAbove16kDb &&
            excessEnergyAbove20kDb == other.excessEnergyAbove20kDb &&
            localAverageSpectrumDb.contentEquals(other.localAverageSpectrumDb) &&
            ytmAverageSpectrumDb.contentEquals(other.ytmAverageSpectrumDb) &&
            deltaSpectrumDb.contentEquals(other.deltaSpectrumDb) &&
            deltaMatrixDb.contentEquals(other.deltaMatrixDb) &&
            explanation == other.explanation
    }

    override fun hashCode(): Int {
        var result = verdict.hashCode()
        result = 31 * result + (referenceProfile?.hashCode() ?: 0)
        result = 31 * result + masterMatchCorrelation.hashCode()
        result = 31 * result + excessEnergyAbove16kDb.hashCode()
        result = 31 * result + excessEnergyAbove20kDb.hashCode()
        result = 31 * result + localAverageSpectrumDb.contentHashCode()
        result = 31 * result + ytmAverageSpectrumDb.contentHashCode()
        result = 31 * result + deltaSpectrumDb.contentHashCode()
        result = 31 * result + deltaMatrixDb.contentHashCode()
        result = 31 * result + explanation.hashCode()
        return result
    }
}

/**
 * Compares a local track's spectrogram against either a real captured YouTube Music spectrogram
 * or an offline codec profile mask to determine whether the local file is 100% authentic.
 */
object YouTubeMusicSpectrogramComparator {

    fun compareAgainstCaptured(
        localSpec: SpectrogramMatrix,
        ytmSpec: SpectrogramMatrix,
        minMasterCorrelation: Double = 0.72
    ): YtmComparisonReport = compareInternal(
        localSpec = localSpec,
        ytmSpec = ytmSpec,
        referenceProfile = null,
        isOfflineEstimate = false,
        minMasterCorrelation = minMasterCorrelation
    )

    fun compareAgainstOfflineProfile(
        localSpec: SpectrogramMatrix,
        profile: YouTubeMusicStreamProfile = YouTubeMusicStreamProfile.YTM_AAC_141_256K
    ): YtmComparisonReport {
        val refSpec = OfflineYouTubeMusicProfileProvider.synthesizeReferenceSpectrum(localSpec, profile)
        return compareInternal(
            localSpec = localSpec,
            ytmSpec = refSpec,
            referenceProfile = profile,
            isOfflineEstimate = true,
            minMasterCorrelation = 0.72
        )
    }

    private fun compareInternal(
        localSpec: SpectrogramMatrix,
        ytmSpec: SpectrogramMatrix,
        referenceProfile: YouTubeMusicStreamProfile?,
        isOfflineEstimate: Boolean,
        minMasterCorrelation: Double
    ): YtmComparisonReport {
        val sameGrid = localSpec.sampleRateHz == ytmSpec.sampleRateHz && localSpec.binCount == ytmSpec.binCount
        val bins = if (sameGrid) min(localSpec.binCount, ytmSpec.binCount) else localSpec.binCount
        val localAvg = localSpec.averageSpectrumDb.copyOf(bins)
        val ytmAvg = if (sameGrid) {
            ytmSpec.averageSpectrumDb.copyOf(bins)
        } else {
            resampleSpectrumByHz(
                source = ytmSpec.averageSpectrumDb,
                sourceOffset = 0,
                sourceBinCount = ytmSpec.binCount,
                sourceHzPerBin = ytmSpec.hzPerBin,
                sourceNyquistHz = ytmSpec.nyquistHz,
                targetBinCount = bins,
                targetHzPerBin = localSpec.hzPerBin
            )
        }
        val deltaAvg = FloatArray(bins) { b ->
            (localAvg[b] - ytmAvg[b]).coerceIn(-60f, 60f)
        }

        val frames = min(localSpec.frameCount, ytmSpec.frameCount)
        val deltaMatrix = FloatArray(frames * bins)
        for (f in 0 until frames) {
            val ytmRow = if (sameGrid) null else resampleSpectrumByHz(
                source = ytmSpec.magnitudesDb,
                sourceOffset = f * ytmSpec.binCount,
                sourceBinCount = ytmSpec.binCount,
                sourceHzPerBin = ytmSpec.hzPerBin,
                sourceNyquistHz = ytmSpec.nyquistHz,
                targetBinCount = bins,
                targetHzPerBin = localSpec.hzPerBin
            )
            for (b in 0 until bins) {
                val lDb = localSpec.magnitudesDb[f * localSpec.binCount + b]
                val yDb = if (sameGrid) {
                    ytmSpec.magnitudesDb[f * ytmSpec.binCount + b]
                } else {
                    ytmRow!![b]
                }
                deltaMatrix[f * bins + b] = (lDb - yDb).coerceIn(-60f, 60f)
            }
        }

        val corr = FftEngine.pearsonCorrelation(
            localAvg, ytmAvg, localSpec.sampleRateHz, minFreqHz = 200.0, maxFreqHz = 16_000.0
        )
        val excess16 = bandMeanDelta(deltaAvg, localSpec.hzPerBin, localSpec.nyquistHz, 16_200.0, 20_000.0)
        val excess20 = if (localSpec.nyquistHz > 20_500.0) {
            bandMeanDelta(deltaAvg, localSpec.hzPerBin, localSpec.nyquistHz, 20_500.0, min(32_000.0, localSpec.nyquistHz * 0.98))
        } else {
            0.0
        }

        val localUpperMean = bandMean(localAvg, localSpec.hzPerBin, localSpec.nyquistHz, 16_500.0, min(20_000.0, localSpec.nyquistHz * 0.98))
        val localMidMean = bandMean(localAvg, localSpec.hzPerBin, localSpec.nyquistHz, 1_000.0, 10_000.0)
        val upperDeficitVsMid = localMidMean - localUpperMean

        val (verdict, explanation) = when {
            !isOfflineEstimate && corr < minMasterCorrelation -> {
                YtmComparisonVerdict.DIFFERENT_MASTER_OR_TRACK_MISMATCH to
                    "Correlación espectral sub-16 kHz baja (${"%.2f".format(corr)}): parece tratarse de una canción o masterización distinta."
            }
            !isOfflineEstimate && (excess20 >= 6.0 || excess16 >= 5.0) -> {
                YtmComparisonVerdict.VERIFIED_100_AUTHENTIC_LOSSLESS_OR_HIRES to
                    "Correlación ${"%.2f".format(corr)} con el mismo máster y +${"%.1f".format(max(excess16, excess20))} dB de energía extra sobre el límite de YouTube Music."
            }
            !isOfflineEstimate -> {
                YtmComparisonVerdict.SUSPECTED_YTM_RIP_OR_LOSSY_TRANSCODE to
                    "Correlación alta (${"%.2f".format(corr)}), pero sin energía adicional sobre YouTube Music (Δ>16k=${"%.1f".format(excess16)} dB, Δ>20k=${"%.1f".format(excess20)} dB)."
            }
            else -> {
                if (upperDeficitVsMid > 45.0) {
                    YtmComparisonVerdict.SUSPECTED_YTM_RIP_OR_LOSSY_TRANSCODE to
                        "Estimación offline vs ${referenceProfile?.displayName}: la banda 16.5–20 kHz está ${upperDeficitVsMid.roundToInt()} dB bajo la banda media (posible rip/lossy)."
                } else {
                    YtmComparisonVerdict.OFFLINE_PROFILE_ESTIMATE to
                        "Estimación local frente a ${referenceProfile?.displayName}: energía preservada hasta el límite superior (exceso simulado >16 kHz: +${"%.1f".format(excess16)} dB, >20 kHz: +${"%.1f".format(excess20)} dB)."
                }
            }
        }

        return YtmComparisonReport(
            verdict = verdict,
            referenceProfile = referenceProfile,
            masterMatchCorrelation = corr,
            excessEnergyAbove16kDb = excess16,
            excessEnergyAbove20kDb = excess20,
            localAverageSpectrumDb = localAvg,
            ytmAverageSpectrumDb = ytmAvg,
            deltaSpectrumDb = deltaAvg,
            deltaMatrixDb = deltaMatrix,
            explanation = explanation
        )
    }

    private fun resampleSpectrumByHz(
        source: FloatArray,
        sourceOffset: Int,
        sourceBinCount: Int,
        sourceHzPerBin: Double,
        sourceNyquistHz: Double,
        targetBinCount: Int,
        targetHzPerBin: Double
    ): FloatArray {
        val out = FloatArray(targetBinCount) { FftEngine.FLOOR_DB }
        if (sourceBinCount <= 0 || sourceHzPerBin <= 0.0 || targetHzPerBin <= 0.0) return out
        val maxSrcIdx = sourceBinCount - 1
        for (b in 0 until targetBinCount) {
            val freqHz = b * targetHzPerBin
            if (freqHz > sourceNyquistHz) {
                out[b] = FftEngine.FLOOR_DB
            } else {
                val srcPos = (freqHz / sourceHzPerBin).coerceIn(0.0, maxSrcIdx.toDouble())
                val idx0 = srcPos.toInt()
                val idx1 = min(idx0 + 1, maxSrcIdx)
                val frac = (srcPos - idx0).toFloat()
                val v0 = source[sourceOffset + idx0]
                val v1 = source[sourceOffset + idx1]
                out[b] = v0 + (v1 - v0) * frac
            }
        }
        return out
    }

    private fun bandMean(arr: FloatArray, hzPerBin: Double, nyquistHz: Double, fMin: Double, fMax: Double): Double {
        if (arr.isEmpty() || fMax <= fMin) return FftEngine.FLOOR_DB.toDouble()
        val b0 = (fMin / hzPerBin).toInt().coerceIn(0, arr.lastIndex)
        val b1 = (min(nyquistHz, fMax) / hzPerBin).toInt().coerceIn(0, arr.lastIndex)
        if (b1 < b0) return FftEngine.FLOOR_DB.toDouble()
        var sum = 0.0
        for (b in b0..b1) sum += arr[b]
        return sum / (b1 - b0 + 1).toDouble()
    }

    private fun bandMeanDelta(delta: FloatArray, hzPerBin: Double, nyquistHz: Double, fMin: Double, fMax: Double): Double {
        if (delta.isEmpty() || fMax <= fMin) return 0.0
        val b0 = (fMin / hzPerBin).toInt().coerceIn(0, delta.lastIndex)
        val b1 = (min(nyquistHz, fMax) / hzPerBin).toInt().coerceIn(0, delta.lastIndex)
        if (b1 < b0) return 0.0
        var sum = 0.0
        for (b in b0..b1) sum += delta[b]
        val avg = sum / (b1 - b0 + 1).toDouble()
        return if (abs(avg) < 1e-6) 0.0 else avg
    }
}
