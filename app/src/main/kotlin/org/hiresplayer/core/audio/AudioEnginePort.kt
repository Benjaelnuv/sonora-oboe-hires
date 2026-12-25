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
