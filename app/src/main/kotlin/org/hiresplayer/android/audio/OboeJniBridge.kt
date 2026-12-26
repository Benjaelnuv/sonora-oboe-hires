// SPDX-License-Identifier: MIT
package org.hiresplayer.android.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import org.hiresplayer.core.audio.AudioBufferBounds
import org.hiresplayer.core.audio.AudioEnginePort
import org.hiresplayer.core.model.OboeOutputConfig
import org.hiresplayer.core.model.OboeRuntimeTelemetry

/**
 * JNI bridge binding the native C++17 Google Oboe library (`libsonora_oboe.so`)
 * to the Kotlin [AudioEnginePort] contract.
 *
 * When `libsonora_oboe.so` is unavailable (e.g., in an APK compiled offline without
 * Android NDK / Oboe Prefab binaries), it falls back cleanly to Android's native
 * `AudioTrack` in `ENCODING_PCM_FLOAT` + `PERFORMANCE_MODE_LOW_LATENCY` mode (API 29+)
 * so beta testing works without crashes while transparently reporting the active backend.
 */
class OboeJniBridge : AudioEnginePort {

    companion object {
        @Volatile
        private var nativeLoaded: Boolean = false

        init {
            try {
                System.loadLibrary("sonora_oboe")
                nativeLoaded = true
            } catch (_: UnsatisfiedLinkError) {
                nativeLoaded = false
            }
        }

        fun isNativeLibraryLoaded(): Boolean = nativeLoaded
        fun activeBackendLabel(): String =
            if (nativeLoaded) "Oboe NDK" else "AudioTrack Float (fallback offline)"
    }

    @Volatile
    private var activeChannelCount: Int = 2

    // Fallback Android AudioTrack state (used strictly when nativeLoaded == false)
    private val fallbackLock = Any()
    private var fallbackTrack: AudioTrack? = null
    private var fallbackConfig: OboeOutputConfig = OboeOutputConfig()
    private var fallbackPlaying: Boolean = false
    private var fallbackBitPerfect: Boolean = false
    private var fallbackBufferFrames: Int = 0
    private var fallbackLastMono: FloatArray = FloatArray(0)
    private var fallbackVolume: Float = 1.0f

    private external fun nativeOpenStream(
        sampleRate: Int,
        channelCount: Int,
        bitDepth: Int,
        preferExclusive: Boolean,
        bitPerfectBypass: Boolean
    ): Boolean

    private external fun nativeCloseStream()
    private external fun nativeStart(): Boolean
    private external fun nativePause(): Boolean
    private external fun nativeStop()
    private external fun nativePushPcmFloat(pcmData: FloatArray, numFrames: Int): Int
    private external fun nativeSetBitPerfectBypass(enabled: Boolean)
    private external fun nativeSetEqBandGainDb(bandIndex: Int, gainDb: Float)
    private external fun nativeSetReplayGainDb(gainDb: Float)
    private external fun nativeSetVolume(linearGain: Float)
    private external fun nativeReadCaptureMono(maxSamples: Int): FloatArray?
    private external fun nativeGetTelemetry(): DoubleArray?

    override fun openStream(config: OboeOutputConfig): Boolean {
        val safeChannels = config.channelCount.coerceIn(1, 8)
        if (nativeLoaded) {
            val opened = nativeOpenStream(
                sampleRate = config.sampleRateHz,
                channelCount = safeChannels,
                bitDepth = config.bitDepth,
                preferExclusive = config.preferExclusive,
                bitPerfectBypass = config.bitPerfectBypass
            )
            if (opened) {
                activeChannelCount = safeChannels
            }
            return opened
        }
        synchronized(fallbackLock) {
            closeFallbackTrackLocked()
            return try {
                val sr = config.sampleRateHz.coerceIn(8_000, 192_000)
                val ch = if (safeChannels == 1) 1 else 2
                val chMask = if (ch == 1) {
                    AudioFormat.CHANNEL_OUT_MONO
                } else {
                    AudioFormat.CHANNEL_OUT_STEREO
                }
                val bytesPerSample = 4 // float32
                val minBufBytes = AudioTrack.getMinBufferSize(
                    sr, chMask, AudioFormat.ENCODING_PCM_FLOAT
                ).coerceAtLeast(1024 * ch * bytesPerSample)
                val bufferBytes = minBufBytes * 2
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(sr)
                            .setChannelMask(chMask)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
                fallbackTrack = track
                fallbackConfig = config.copy(sampleRateHz = sr, channelCount = ch)
                activeChannelCount = ch
                fallbackBitPerfect = config.bitPerfectBypass
                fallbackPlaying = false
                fallbackBufferFrames = bufferBytes / (bytesPerSample * ch)
                track.setVolume(if (fallbackBitPerfect) 1.0f else fallbackVolume)
                track.state == AudioTrack.STATE_INITIALIZED
            } catch (_: Exception) {
                fallbackTrack = null
                false
            }
        }
    }

    override fun closeStream() {
        if (nativeLoaded) {
            nativeCloseStream()
        } else {
            synchronized(fallbackLock) {
                closeFallbackTrackLocked()
            }
        }
    }

    override fun start(): Boolean {
        if (nativeLoaded) return nativeStart()
        synchronized(fallbackLock) {
            return try {
                val track = fallbackTrack ?: return false
                track.play()
                fallbackPlaying = true
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun pause(): Boolean {
        if (nativeLoaded) return nativePause()
        synchronized(fallbackLock) {
            return try {
                val track = fallbackTrack ?: return false
                track.pause()
                fallbackPlaying = false
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun stop() {
        if (nativeLoaded) {
            nativeStop()
            return
        }
        synchronized(fallbackLock) {
            try {
                fallbackTrack?.stop()
                fallbackTrack?.flush()
            } catch (_: Exception) {
            }
            fallbackPlaying = false
        }
    }

    override fun pushPcmFloat(interleavedFrames: FloatArray, numFrames: Int): Int {
        val ch = activeChannelCount.coerceAtLeast(1)
        val safeFrames = AudioBufferBounds.validatePushFrames(interleavedFrames.size, numFrames, ch)
        if (safeFrames <= 0 || !AudioBufferBounds.isValidPushRequest(interleavedFrames.size, safeFrames, ch)) {
            return 0
        }
        if (nativeLoaded) {
            return nativePushPcmFloat(interleavedFrames, safeFrames)
        }
        synchronized(fallbackLock) {
            val track = fallbackTrack ?: return 0
            val trackCh = fallbackConfig.channelCount.coerceAtLeast(1)
            val trackFrames = AudioBufferBounds.validatePushFrames(interleavedFrames.size, safeFrames, trackCh)
            if (trackFrames <= 0) return 0
            val sampleCount = trackFrames * trackCh
            val written = track.write(interleavedFrames, 0, sampleCount, AudioTrack.WRITE_NON_BLOCKING)
            if (written > 0) {
                val frames = written / trackCh
                val mono = FloatArray(frames) { f ->
                    var sum = 0f
                    for (c in 0 until trackCh) sum += interleavedFrames[f * trackCh + c]
                    sum / trackCh
                }
                fallbackLastMono = mono
                return frames
            }
            return 0
        }
    }

    override fun setBitPerfectBypass(enabled: Boolean) {
        if (nativeLoaded) {
            nativeSetBitPerfectBypass(enabled)
        } else {
            synchronized(fallbackLock) {
                fallbackBitPerfect = enabled
                fallbackTrack?.setVolume(if (enabled) 1.0f else fallbackVolume)
            }
        }
    }

    override fun setEqBandGainDb(bandIndex: Int, gainDb: Float) {
        if (nativeLoaded) nativeSetEqBandGainDb(bandIndex, gainDb)
    }

    override fun setReplayGainDb(gainDb: Float) {
        if (nativeLoaded) nativeSetReplayGainDb(gainDb)
    }

    override fun setVolume(linearGain: Float) {
        if (nativeLoaded) {
            nativeSetVolume(linearGain)
        } else {
            synchronized(fallbackLock) {
                fallbackVolume = linearGain.coerceIn(0f, 1f)
                if (!fallbackBitPerfect) {
                    fallbackTrack?.setVolume(fallbackVolume)
                }
            }
        }
    }

    override fun readCaptureMono(maxSamples: Int): FloatArray {
        val clamped = AudioBufferBounds.clampCaptureSamples(maxSamples)
        if (clamped == 0) return FloatArray(0)
        if (nativeLoaded) return nativeReadCaptureMono(clamped) ?: FloatArray(0)
        synchronized(fallbackLock) {
            val count = clamped.coerceAtMost(fallbackLastMono.size)
            return fallbackLastMono.copyOf(count)
        }
    }

    override fun getTelemetry(): OboeRuntimeTelemetry {
        if (!nativeLoaded) {
            synchronized(fallbackLock) {
                val track = fallbackTrack
                val isOpen = track != null && track.state == AudioTrack.STATE_INITIALIZED
                val sr = if (isOpen) fallbackConfig.sampleRateHz else 0
                val underruns = if (isOpen) (track?.underrunCount ?: 0) else 0
                val latencyMs = if (sr > 0) (fallbackBufferFrames * 1000.0) / sr else 0.0
                return OboeRuntimeTelemetry(
                    isOpen = isOpen,
                    isPlaying = fallbackPlaying,
                    isExclusive = false,
                    isBitPerfect = fallbackBitPerfect,
                    sampleRateHz = sr,
                    channelCount = if (isOpen) fallbackConfig.channelCount else 0,
                    framesPerBurst = if (isOpen) (fallbackBufferFrames / 4).coerceAtLeast(1) else 0,
                    bufferSizeInFrames = if (isOpen) fallbackBufferFrames else 0,
                    xRunCount = underruns,
                    ringUnderrunCount = underruns.toLong(),
                    estimatedLatencyMs = latencyMs
                )
            }
        }
        val raw = nativeGetTelemetry() ?: return OboeRuntimeTelemetry()
        if (raw.size < 11) return OboeRuntimeTelemetry()
        return OboeRuntimeTelemetry(
            isOpen = raw[0] >= 0.5,
            isPlaying = raw[1] >= 0.5,
            isExclusive = raw[2] >= 0.5,
            isBitPerfect = raw[3] >= 0.5,
            sampleRateHz = raw[4].toInt(),
            channelCount = raw[5].toInt(),
            framesPerBurst = raw[6].toInt(),
            bufferSizeInFrames = raw[7].toInt(),
            xRunCount = raw[8].toInt(),
            ringUnderrunCount = raw[9].toLong(),
            estimatedLatencyMs = raw[10]
        )
    }

    private fun closeFallbackTrackLocked() {
        fallbackPlaying = false
        try {
            fallbackTrack?.stop()
        } catch (_: Exception) {
        }
        try {
            fallbackTrack?.release()
        } catch (_: Exception) {
        }
        fallbackTrack = null
        fallbackBufferFrames = 0
        fallbackLastMono = FloatArray(0)
    }
}
