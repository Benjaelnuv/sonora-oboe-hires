// SPDX-License-Identifier: MIT
package org.hiresplayer.android.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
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
 */
object AndroidMediaDecoder {

    fun decodeToFloat(
        filePath: String,
        maxFrames: Int = 262_144,
        startOffsetUs: Long = 0L
    ): DecodedAudioBuffer? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(filePath)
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
            val outInterleaved = ArrayList<Float>(maxFrames * channels)
            var isInputEos = false
            var isOutputEos = false
            var actualEncoding = AudioFormat.ENCODING_PCM_16BIT

            while (!isOutputEos && outInterleaved.size < maxFrames * channels) {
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
                                while (fBuf.hasRemaining() && outInterleaved.size < maxFrames * channels) {
                                    outInterleaved.add(fBuf.get().coerceIn(-1f, 1f))
                                }
                            } else {
                                val sBuf = outBuf.asShortBuffer()
                                while (sBuf.hasRemaining() && outInterleaved.size < maxFrames * channels) {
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
}
