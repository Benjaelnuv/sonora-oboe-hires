// SPDX-License-Identifier: MIT
package org.hiresplayer.core.audio

import org.hiresplayer.core.model.OboeOutputConfig
import org.hiresplayer.core.model.OboeRuntimeTelemetry

/**
 * Deterministic JVM simulator implementing [AudioEnginePort] for fast unit testing
 * of Hi-Res Exclusive/Shared negotiation, Bit-Perfect bypass, EQ, and telemetry.
 */
class InMemoryOboeSimulator(
    var allowExclusiveMode: Boolean = true,
    var simulatedFramesPerBurst: Int = 192
) : AudioEnginePort {

    private var config = OboeOutputConfig()
    private var isOpen = false
    private var isPlaying = false
    private var isExclusive = false
    private var bitPerfect = false
    private var replayGainDb = 0f
    private var volume = 1f
    private val eqGainsDb = FloatArray(10) { 0f }
    private var xRunCount = 0
    private var ringUnderrunCount = 0L
    private var lastCaptureMono = FloatArray(0)

    override fun openStream(config: OboeOutputConfig): Boolean {
        this.config = config
        this.isOpen = true
        this.isPlaying = false
        this.isExclusive = config.preferExclusive && allowExclusiveMode
        this.bitPerfect = config.bitPerfectBypass
        return true
    }

    override fun closeStream() {
        isOpen = false
        isPlaying = false
        isExclusive = false
    }

    override fun start(): Boolean {
        if (!isOpen) return false
        isPlaying = true
        return true
    }

    override fun pause(): Boolean {
        if (!isOpen) return false
        isPlaying = false
        return true
    }

    override fun stop() {
        isPlaying = false
    }

    override fun pushPcmFloat(interleavedFrames: FloatArray, numFrames: Int): Int {
        if (!isOpen || numFrames <= 0) return 0
        val ch = config.channelCount.coerceAtLeast(1)
        val availableFrames = (interleavedFrames.size / ch).coerceAtMost(numFrames)
        val mono = FloatArray(availableFrames)
        for (f in 0 until availableFrames) {
            var sum = 0f
            for (c in 0 until ch) {
                sum += interleavedFrames[f * ch + c]
            }
            mono[f] = sum / ch
        }
        lastCaptureMono = mono
        return availableFrames
    }

    override fun setBitPerfectBypass(enabled: Boolean) {
        bitPerfect = enabled
    }

    override fun setEqBandGainDb(bandIndex: Int, gainDb: Float) {
        if (bandIndex in eqGainsDb.indices) {
            eqGainsDb[bandIndex] = gainDb.coerceIn(-12f, 12f)
        }
    }

    override fun setReplayGainDb(gainDb: Float) {
        replayGainDb = gainDb.coerceIn(-18f, 18f)
    }

    override fun setVolume(linearGain: Float) {
        volume = linearGain.coerceIn(0f, 1f)
    }

    override fun readCaptureMono(maxSamples: Int): FloatArray {
        val count = maxSamples.coerceAtMost(lastCaptureMono.size).coerceAtLeast(0)
        return lastCaptureMono.copyOf(count)
    }

    fun getEqBandGainDb(bandIndex: Int): Float =
        if (bandIndex in eqGainsDb.indices) eqGainsDb[bandIndex] else 0f

    fun getReplayGainDb(): Float = replayGainDb

    fun getVolume(): Float = volume

    fun simulateUnderrun(count: Long = 1L) {
        ringUnderrunCount += count
        xRunCount += count.toInt()
    }

    override fun getTelemetry(): OboeRuntimeTelemetry {
        val bufFrames = simulatedFramesPerBurst * config.bufferBursts.coerceAtLeast(1)
        val latencyMs = if (config.sampleRateHz > 0) (bufFrames * 1000.0) / config.sampleRateHz else 0.0
        return OboeRuntimeTelemetry(
            isOpen = isOpen,
            isPlaying = isPlaying,
            isExclusive = isExclusive,
            isBitPerfect = bitPerfect,
            sampleRateHz = if (isOpen) config.sampleRateHz else 0,
            channelCount = if (isOpen) config.channelCount else 0,
            framesPerBurst = if (isOpen) simulatedFramesPerBurst else 0,
            bufferSizeInFrames = if (isOpen) bufFrames else 0,
            xRunCount = xRunCount,
            ringUnderrunCount = ringUnderrunCount,
            estimatedLatencyMs = latencyMs
        )
    }
}
