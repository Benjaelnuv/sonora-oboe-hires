// SPDX-License-Identifier: MIT
package org.hiresplayer.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared deterministic signal and binary container builders for unit testing
 * spectrograms, Hi-Res headers, and YouTube Music authenticity verification.
 */
object TestSignalFactory {

    /** Generates a flat band-limited multi-tone signal up to [cutoffHz] with deterministic phase. */
    fun bandLimitedSignal(
        sampleCount: Int,
        sampleRateHz: Int,
        cutoffHz: Double,
        stepHz: Double = 250.0,
        amplitude: Double = 0.7
    ): FloatArray {
        val out = FloatArray(sampleCount)
        val numTones = (((cutoffHz - 200.0) / stepHz).toInt()).coerceAtLeast(1)
        val toneAmp = amplitude / sqrt(numTones.toDouble())
        for (t in 0 until numTones) {
            val freq = 200.0 + t * stepHz
            val phase = t * 1.13
            for (i in 0 until sampleCount) {
                out[i] += (toneAmp * sin(2.0 * PI * freq * i / sampleRateHz + phase)).toFloat()
            }
        }
        return out
    }

    /** Generates a pure sine wave normalized to [amplitude]. */
    fun sineWave(sampleCount: Int, sampleRateHz: Int, freqHz: Double, amplitude: Double = 1.0): FloatArray =
        FloatArray(sampleCount) { i ->
            (amplitude * sin(2.0 * PI * freqHz * i / sampleRateHz)).toFloat()
        }

    /** Builds a synthetic valid FLAC header containing STREAMINFO and optional VORBIS_COMMENT. */
    fun buildFlacBytes(
        sampleRateHz: Int,
        channels: Int,
        bitDepth: Int,
        totalSamples: Long,
        comments: Map<String, String> = emptyMap()
    ): ByteArray {
        val hasComments = comments.isNotEmpty()
        val streamInfo = ByteArray(34)
        var packed = 0L
        packed = packed or ((sampleRateHz.toLong() and 0xFFFFFL) shl 44)
        packed = packed or (((channels - 1).toLong() and 0x7L) shl 41)
        packed = packed or (((bitDepth - 1).toLong() and 0x1FL) shl 36)
        packed = packed or (totalSamples and 0xFFFFFFFFFL)
        ByteBuffer.wrap(streamInfo, 10, 8).order(ByteOrder.BIG_ENDIAN).putLong(packed)

        val parts = ArrayList<Byte>()
        "fLaC".toByteArray(Charsets.US_ASCII).forEach { parts.add(it) }

        val siHeader = (if (hasComments) 0x00 else 0x80) or 0
        parts.add(siHeader.toByte())
        parts.add(((streamInfo.size ushr 16) and 0xFF).toByte())
        parts.add(((streamInfo.size ushr 8) and 0xFF).toByte())
        parts.add((streamInfo.size and 0xFF).toByte())
        streamInfo.forEach { parts.add(it) }

        if (hasComments) {
            val vendor = "SonoraOboeTest".toByteArray(Charsets.UTF_8)
            val entries = comments.map { (k, v) -> "$k=$v".toByteArray(Charsets.UTF_8) }
            val commentSize = 4 + vendor.size + 4 + entries.sumOf { 4 + it.size }
            val cBuf = ByteBuffer.allocate(commentSize).order(ByteOrder.LITTLE_ENDIAN)
            cBuf.putInt(vendor.size)
            cBuf.put(vendor)
            cBuf.putInt(entries.size)
            entries.forEach {
                cBuf.putInt(it.size)
                cBuf.put(it)
            }
            val cBytes = cBuf.array()
            parts.add((0x80 or 4).toByte())
            parts.add(((cBytes.size ushr 16) and 0xFF).toByte())
            parts.add(((cBytes.size ushr 8) and 0xFF).toByte())
            parts.add((cBytes.size and 0xFF).toByte())
            cBytes.forEach { parts.add(it) }
        }
        return parts.toByteArray()
    }

    /** Builds a synthetic valid RIFF/WAVE PCM or IEEE float32 file. */
    fun buildWavBytes(
        sampleRateHz: Int,
        channels: Int,
        bitDepth: Int,
        samplesInterleaved: FloatArray,
        ieeeFloat: Boolean = false
    ): ByteArray {
        val bytesPerSample = bitDepth / 8
        val dataSize = samplesInterleaved.size * bytesPerSample
        val totalSize = 44 + dataSize
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(totalSize - 8)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(if (ieeeFloat) 3 else 1)
        buf.putShort(channels.toShort())
        buf.putInt(sampleRateHz)
        buf.putInt(sampleRateHz * channels * bytesPerSample)
        buf.putShort((channels * bytesPerSample).toShort())
        buf.putShort(bitDepth.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (s in samplesInterleaved) {
            val clamped = s.coerceIn(-1f, 1f)
            when {
                ieeeFloat && bitDepth == 32 -> buf.putFloat(clamped)
                bitDepth == 16 -> buf.putShort((clamped * 32767f).toInt().toShort())
                bitDepth == 24 -> {
                    val raw = (clamped * 8_388_607f).toInt()
                    buf.put((raw and 0xFF).toByte())
                    buf.put(((raw ushr 8) and 0xFF).toByte())
                    buf.put(((raw ushr 16) and 0xFF).toByte())
                }
                bitDepth == 32 -> buf.putInt((clamped * 2_147_483_647.0).toInt())
            }
        }
        return buf.array()
    }
}
