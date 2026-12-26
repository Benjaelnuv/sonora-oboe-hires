// SPDX-License-Identifier: MIT
package org.hiresplayer.android.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/** Result of decoding a local audio file slice into float32 PCM samples. */
data class DecodedAudioBuffer(
    val sampleRateHz: Int,
    val channelCount: Int,
    val interleavedFloat: FloatArray,
    val monoFloat: FloatArray
)

/**
 * Decodes local audio files (FLAC, WAV, ALAC, MP3, AAC, Opus) via Android `MediaExtractor`
 * and `MediaCodec` into float32 PCM for Google Oboe playback and STFT spectrogram generation.
 * Supports both filesystem paths and `content://` URIs safely.
 */
object AndroidMediaDecoder {

    private fun configureDataSource(extractor: MediaExtractor, filePath: String, context: Context?) {
        if (filePath.startsWith("content://") && context != null) {
            extractor.setDataSource(context, Uri.parse(filePath), null)
        } else {
            extractor.setDataSource(filePath)
        }
    }

    fun decodeToFloat(
        filePath: String,
        maxFrames: Int = 262_144,
        startOffsetUs: Long = 0L,
        context: Context? = null
    ): DecodedAudioBuffer? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            configureDataSource(extractor, filePath, context)
            var audioTrackIndex = -1
            var selectedFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    selectedFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || selectedFormat == null) return null

            val mime = selectedFormat.getString(MediaFormat.KEY_MIME) ?: return null
            val sampleRate = selectedFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = selectedFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            extractor.selectTrack(audioTrackIndex)
            if (startOffsetUs > 0L) {
                extractor.seekTo(startOffsetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            selectedFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(selectedFormat, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            val maxSamples = (maxFrames.coerceAtLeast(1).toLong() * channels.toLong())
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val outInterleaved = ArrayList<Float>(maxSamples.coerceAtMost(65_536))
            var isInputEos = false
            var isOutputEos = false
            var actualEncoding = AudioFormat.ENCODING_PCM_16BIT

            while (!isOutputEos && outInterleaved.size < maxSamples) {
                if (!isInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                isInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            actualEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)
                            if (actualEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                val fBuf = outBuf.asFloatBuffer()
                                while (fBuf.hasRemaining() && outInterleaved.size < maxSamples) {
                                    outInterleaved.add(fBuf.get().coerceIn(-1f, 1f))
                                }
                            } else {
                                val sBuf = outBuf.asShortBuffer()
                                while (sBuf.hasRemaining() && outInterleaved.size < maxSamples) {
                                    outInterleaved.add((sBuf.get() / 32768f).coerceIn(-1f, 1f))
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            isOutputEos = true
                        }
                    }
                }
            }

            val interleavedArr = FloatArray(outInterleaved.size) { outInterleaved[it] }
            val frames = interleavedArr.size / channels
            val monoArr = FloatArray(frames) { f ->
                var sum = 0f
                for (c in 0 until channels) sum += interleavedArr[f * channels + c]
                sum / channels
            }
            return DecodedAudioBuffer(sampleRate, channels, interleavedArr, monoArr)
        } catch (_: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    /**
     * Streams decoded float32 PCM chunks incrementally so large Hi-Res tracks never allocate
     * their full waveform in RAM. Return `false` from [onChunk] to stop decoding early.
     */
    fun streamDecodeChunks(
        filePath: String,
        context: Context? = null,
        startOffsetUs: Long = 0L,
        isCancelled: () -> Boolean,
        onChunk: (sampleRateHz: Int, channelCount: Int, interleavedFloat: FloatArray, numFrames: Int) -> Boolean
    ): Boolean {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            configureDataSource(extractor, filePath, context)
            var audioTrackIndex = -1
            var selectedFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    selectedFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || selectedFormat == null) return false

            val mime = selectedFormat.getString(MediaFormat.KEY_MIME) ?: return false
            val sampleRate = selectedFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = selectedFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            extractor.selectTrack(audioTrackIndex)
            if (startOffsetUs > 0L) {
                extractor.seekTo(startOffsetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            selectedFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(selectedFormat, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var isInputEos = false
            var isOutputEos = false
            var actualEncoding = AudioFormat.ENCODING_PCM_16BIT

            while (!isOutputEos && !isCancelled()) {
                if (!isInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                isInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            actualEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && !isCancelled()) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)
                            val chunk = if (actualEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                val fBuf = outBuf.asFloatBuffer()
                                val count = fBuf.remaining()
                                FloatArray(count) { fBuf.get().coerceIn(-1f, 1f) }
                            } else {
                                val sBuf = outBuf.asShortBuffer()
                                val count = sBuf.remaining()
                                FloatArray(count) { (sBuf.get() / 32768f).coerceIn(-1f, 1f) }
                            }
                            val frames = chunk.size / channels
                            if (frames > 0 && !onChunk(sampleRate, channels, chunk, frames)) {
                                codec.releaseOutputBuffer(outIdx, false)
                                return true
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            isOutputEos = true
                        }
                    }
                }
            }
            return true
        } catch (_: Exception) {
            return false
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }
}
