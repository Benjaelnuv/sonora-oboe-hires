// SPDX-License-Identifier: MIT
package org.hiresplayer.core.audio

import org.hiresplayer.core.model.OboeOutputConfig
import org.hiresplayer.core.model.OboeRuntimeTelemetry

/**
 * Abstraction over the native Google Oboe audio engine so pure Kotlin controllers
 * can be unit-tested on JVM with [InMemoryOboeSimulator] and wired to JNI on Android.
 */
interface AudioEnginePort {
    fun openStream(config: OboeOutputConfig): Boolean
    fun closeStream()
    fun start(): Boolean
    fun pause(): Boolean
    fun stop()
    fun pushPcmFloat(interleavedFrames: FloatArray, numFrames: Int): Int
    fun setBitPerfectBypass(enabled: Boolean)
    fun setEqBandGainDb(bandIndex: Int, gainDb: Float)
    fun setReplayGainDb(gainDb: Float)
    fun setVolume(linearGain: Float)
    fun readCaptureMono(maxSamples: Int): FloatArray
    fun getTelemetry(): OboeRuntimeTelemetry
}

/**
 * Shared bounds-checking rules matching the native JNI layer (`NativeAudioBridge.cpp`)
 * to prevent buffer over-reads, oversized allocations, and integer multiplication overflow.
 */
object AudioBufferBounds {
    const val MAX_PUSH_FRAMES: Int = 65_536
    const val MAX_CAPTURE_SAMPLES: Int = 65_536

    /**
     * Returns the safe frame count to push into native audio output, clamped to
     * `[0, MAX_PUSH_FRAMES]` and bounded by `arraySize / channelCount`.
     * Returns `0` for non-positive dimensions or invalid requests exceeding [MAX_PUSH_FRAMES].
     */
    fun validatePushFrames(arraySize: Int, numFrames: Int, channelCount: Int): Int {
        if (arraySize <= 0 || numFrames <= 0 || channelCount <= 0) return 0
        if (numFrames > MAX_PUSH_FRAMES) return 0
        val maxFramesInArray = (arraySize.toLong() / channelCount.toLong()).coerceAtLeast(0L)
        val safe = numFrames.toLong().coerceAtMost(maxFramesInArray)
        return safe.toInt()
    }

    /** Returns true only when `numFrames * channelCount` fits strictly inside `arraySize` without overflow. */
    fun isValidPushRequest(arraySize: Int, numFrames: Int, channelCount: Int): Boolean {
        if (arraySize <= 0 || numFrames <= 0 || channelCount <= 0) return false
        if (numFrames > MAX_PUSH_FRAMES) return false
        val requiredSamples = numFrames.toLong() * channelCount.toLong()
        return requiredSamples <= arraySize.toLong()
    }

    fun clampCaptureSamples(maxSamples: Int): Int =
        maxSamples.coerceIn(0, MAX_CAPTURE_SAMPLES)
}
