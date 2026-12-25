// SPDX-License-Identifier: MIT
package org.hiresplayer.core.model

/** Supported audio container/codec formats. */
enum class AudioFormatCodec(val extension: String, val isLossless: Boolean) {
    FLAC("flac", true),
    WAV("wav", true),
    ALAC("m4a", true),
    AIFF("aiff", true),
    MP3("mp3", false),
    AAC("aac", false),
    OPUS("opus", false),
    OGG("ogg", false),
    UNKNOWN("unknown", false)
}

/** Classification tier for audio fidelity based on sample rate, bit depth, and losslessness. */
enum class HiResTier(val displayLabel: String) {
    HI_RES_ULTRA("Hi-Res Ultra (192kHz+/24-32bit)"),
    HI_RES_STUDIO("Hi-Res Studio (48-96kHz/24bit+)"),
    CD_LOSSLESS("CD Lossless (44.1kHz/16bit)"),
    STANDARD_LOSSY("Lossy Estándar")
}

/** Classifies a track's nominal technical format into a [HiResTier]. */
fun classifyHiResTier(sampleRateHz: Int, bitDepth: Int, isLossless: Boolean): HiResTier {
    if (!isLossless) return HiResTier.STANDARD_LOSSY
    return when {
        sampleRateHz >= 176_400 && bitDepth >= 24 -> HiResTier.HI_RES_ULTRA
        (sampleRateHz >= 48_000 && bitDepth >= 24) || sampleRateHz >= 88_200 -> HiResTier.HI_RES_STUDIO
        else -> HiResTier.CD_LOSSLESS
    }
}

/** Immutable representation of a local audio track in the library. */
data class AudioTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val folderPath: String,
    val filePath: String,
    val codec: AudioFormatCodec,
    val sampleRateHz: Int,
    val bitDepth: Int,
    val channels: Int,
    val bitrateKbps: Int,
    val durationMs: Long,
    val isrc: String? = null,
    val embeddedLyrics: String? = null,
    val replayGainTrackDb: Float = 0.0f
) {
    val hiResTier: HiResTier
        get() = classifyHiResTier(sampleRateHz, bitDepth, codec.isLossless)

    val isHiRes: Boolean
        get() = hiResTier == HiResTier.HI_RES_STUDIO || hiResTier == HiResTier.HI_RES_ULTRA

    val formatBadge: String
        get() = "${codec.name} · ${bitDepth}-bit / ${sampleRateHz / 1000.0} kHz"
}

/** Playback transport lifecycle state. */
enum class PlaybackState {
    IDLE,
    READY,
    PLAYING,
    PAUSED,
    STOPPED,
    ERROR
}

/** Queue repeat strategies. */
enum class RepeatMode {
    OFF,
    ALL,
    ONE;

    fun next(): RepeatMode = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }
}

/** Configuration passed to the Google Oboe output stream. */
data class OboeOutputConfig(
    val sampleRateHz: Int = 96_000,
    val channelCount: Int = 2,
    val bitDepth: Int = 24,
    val preferExclusive: Boolean = true,
    val bitPerfectBypass: Boolean = false,
    val bufferBursts: Int = 2
)

/** Real-time telemetry reported by the Google Oboe engine (or simulator). */
data class OboeRuntimeTelemetry(
    val isOpen: Boolean = false,
    val isPlaying: Boolean = false,
    val isExclusive: Boolean = false,
    val isBitPerfect: Boolean = false,
    val sampleRateHz: Int = 0,
    val channelCount: Int = 0,
    val framesPerBurst: Int = 0,
    val bufferSizeInFrames: Int = 0,
    val xRunCount: Int = 0,
    val ringUnderrunCount: Long = 0,
    val estimatedLatencyMs: Double = 0.0
)

/** Accessibility preferences for lyrics reading and UI contrast (targets ages 18–45+). */
data class AccessibilityConfig(
    val lyricsFontSizeSp: Float = 18f,
    val highContrastMode: Boolean = false,
    val reducedMotion: Boolean = false,
    val largeTouchTargets: Boolean = false
) {
    val clampedFontSizeSp: Float
        get() = lyricsFontSizeSp.coerceIn(MIN_FONT_SP, MAX_FONT_SP)

    fun withIncreasedFont(stepSp: Float = 2f): AccessibilityConfig =
        copy(lyricsFontSizeSp = (lyricsFontSizeSp + stepSp).coerceIn(MIN_FONT_SP, MAX_FONT_SP))

    fun withDecreasedFont(stepSp: Float = 2f): AccessibilityConfig =
        copy(lyricsFontSizeSp = (lyricsFontSizeSp - stepSp).coerceIn(MIN_FONT_SP, MAX_FONT_SP))

    companion object {
        const val MIN_FONT_SP = 14f
        const val MAX_FONT_SP = 32f
    }
}

/** 10-band equalizer preset in dB ([-12, +12]). */
data class EqualizerPreset(
    val name: String,
    val bandGainsDb: List<Float>
) {
    init {
        require(bandGainsDb.size == BAND_FREQUENCIES_HZ.size) {
            "Expected ${BAND_FREQUENCIES_HZ.size} EQ bands, got ${bandGainsDb.size}"
        }
    }

    val clampedGainsDb: List<Float>
        get() = bandGainsDb.map { it.coerceIn(-12f, 12f) }

    companion object {
        val BAND_FREQUENCIES_HZ = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

        val FLAT = EqualizerPreset("Plano", List(10) { 0f })
        val STUDIO_REF = EqualizerPreset("Estudio", listOf(0.5f, 0.5f, 0f, -0.5f, 0f, 0f, 0.5f, 1.0f, 1.0f, 0.5f))
        val BASS_BOOST = EqualizerPreset("Graves+", listOf(5.0f, 4.0f, 3.0f, 1.5f, 0f, 0f, 0f, 0.5f, 1.0f, 0.5f))
        val VOCAL_CLEAR = EqualizerPreset("Voces Claras", listOf(-1f, -0.5f, 0f, 1.5f, 3.0f, 3.5f, 2.5f, 1.0f, 0.5f, 0f))
        val NIGHT_SOFT = EqualizerPreset("Nocturno", listOf(2.0f, 1.5f, 0.5f, 0f, -0.5f, -0.5f, -1.0f, -2.0f, -3.0f, -4.0f))

        val DEFAULTS = listOf(FLAT, STUDIO_REF, BASS_BOOST, VOCAL_CLEAR, NIGHT_SOFT)
    }
}
