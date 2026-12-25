// SPDX-License-Identifier: MIT
package org.hiresplayer.core.audio

import org.hiresplayer.core.model.AudioFormatCodec
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/** Parsed technical metadata and optional embedded tags extracted from audio headers. */
data class ParsedAudioHeader(
    val codec: AudioFormatCodec,
    val sampleRateHz: Int,
    val bitDepth: Int,
    val channels: Int,
    val totalFrames: Long,
    val durationMs: Long,
    val bitrateKbps: Int,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val isrc: String? = null,
    val embeddedLyrics: String? = null,
    val pcmSamplesMono: FloatArray = FloatArray(0)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParsedAudioHeader) return false
        return codec == other.codec &&
            sampleRateHz == other.sampleRateHz &&
            bitDepth == other.bitDepth &&
            channels == other.channels &&
            totalFrames == other.totalFrames &&
            durationMs == other.durationMs &&
            bitrateKbps == other.bitrateKbps &&
            title == other.title &&
            artist == other.artist &&
            album == other.album &&
            isrc == other.isrc &&
            embeddedLyrics == other.embeddedLyrics &&
            pcmSamplesMono.contentEquals(other.pcmSamplesMono)
    }

    override fun hashCode(): Int {
        var result = codec.hashCode()
        result = 31 * result + sampleRateHz
        result = 31 * result + bitDepth
        result = 31 * result + channels
        result = 31 * result + totalFrames.hashCode()
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + bitrateKbps
        result = 31 * result + (title?.hashCode() ?: 0)
        result = 31 * result + (artist?.hashCode() ?: 0)
        result = 31 * result + (album?.hashCode() ?: 0)
        result = 31 * result + (isrc?.hashCode() ?: 0)
        result = 31 * result + (embeddedLyrics?.hashCode() ?: 0)
        result = 31 * result + pcmSamplesMono.contentHashCode()
        return result
    }
}

/** Sealed result preventing unhandled exceptions on corrupt or truncated audio files. */
sealed class AudioParseResult {
    data class Success(val header: ParsedAudioHeader) : AudioParseResult()
    data class Failure(val reason: String) : AudioParseResult()
}

/**
 * Pure Kotlin binary header parser for FLAC (`fLaC` + STREAMINFO + VORBIS_COMMENT),
 * WAV/RIFF (PCM 16/24/32-bit and IEEE float32 + optional mono extraction),
 * and MP3 (ID3v2 + MPEG frame sync header).
 */
object AudioHeaderParser {

    /** Detects container format by magic bytes and parses technical metadata safely. */
    fun parse(bytes: ByteArray, extractWavMonoSamples: Boolean = false, maxExtractedSamples: Int = 131_072): AudioParseResult {
        if (bytes.isEmpty()) return AudioParseResult.Failure("Archivo vacío (0 bytes)")
        if (bytes.size < 4) return AudioParseResult.Failure("Encabezado truncado (${bytes.size} bytes)")

        return when {
            bytes.matchesAscii(0, "fLaC") -> parseFlac(bytes)
            bytes.size >= 12 && bytes.matchesAscii(0, "RIFF") && bytes.matchesAscii(8, "WAVE") ->
                parseWav(bytes, extractWavMonoSamples, maxExtractedSamples)
            bytes.matchesAscii(0, "ID3") || isMpegFrameSync(bytes, 0) -> parseMp3(bytes)
            else -> AudioParseResult.Failure("Formato de audio no reconocido")
        }
    }

    /** Parses FLAC STREAMINFO and VORBIS_COMMENT metadata blocks. */
    fun parseFlac(bytes: ByteArray): AudioParseResult {
        if (bytes.size < 42 || !bytes.matchesAscii(0, "fLaC")) {
            return AudioParseResult.Failure("Encabezado FLAC inválido o truncado")
        }
        var offset = 4
        var sampleRate = 0
        var channels = 0
        var bitDepth = 0
        var totalSamples = 0L
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var isrc: String? = null
        var lyrics: String? = null
        var streamInfoFound = false

        while (offset + 4 <= bytes.size) {
            val header = bytes[offset].toInt() and 0xFF
            val isLast = (header and 0x80) != 0
            val blockType = header and 0x7F
            val length = ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
                (bytes[offset + 3].toInt() and 0xFF)
            offset += 4
            if (length < 0 || length > bytes.size - offset) {
                if (!streamInfoFound) return AudioParseResult.Failure("Bloque FLAC truncado")
                break
            }

            if (blockType == 0 && length >= 34) {
                // STREAMINFO: 10 bytes min/max block, 6 bytes min/max frame, then 8 packed bytes
                val packed = ByteBuffer.wrap(bytes, offset + 10, 8).order(ByteOrder.BIG_ENDIAN).long
                sampleRate = ((packed ushr 44) and 0xFFFFFL).toInt()
                channels = (((packed ushr 41) and 0x7L).toInt()) + 1
                bitDepth = (((packed ushr 36) and 0x1FL).toInt()) + 1
                totalSamples = packed and 0xFFFFFFFFFL
                streamInfoFound = true
            } else if (blockType == 4 && length >= 8) {
                val comments = parseVorbisComments(bytes, offset, length)
                title = comments["TITLE"] ?: title
                artist = comments["ARTIST"] ?: artist
                album = comments["ALBUM"] ?: album
                isrc = comments["ISRC"] ?: isrc
                lyrics = comments["LYRICS"] ?: comments["UNSYNCEDLYRICS"] ?: lyrics
            }

            offset += length
            if (isLast) break
        }

        if (!streamInfoFound || sampleRate <= 0 || channels <= 0 || bitDepth <= 0) {
            return AudioParseResult.Failure("FLAC STREAMINFO ausente o inválido")
        }

        val durationMs = if (totalSamples > 0) (totalSamples * 1000L) / sampleRate else 0L
        val bitrateKbps = if (durationMs > 0) ((bytes.size * 8L) / durationMs).toInt() else 0
        return AudioParseResult.Success(
            ParsedAudioHeader(
                codec = AudioFormatCodec.FLAC,
                sampleRateHz = sampleRate,
                bitDepth = bitDepth,
                channels = channels,
                totalFrames = totalSamples,
                durationMs = durationMs,
                bitrateKbps = bitrateKbps,
                title = title,
                artist = artist,
                album = album,
                isrc = isrc,
                embeddedLyrics = lyrics
            )
        )
    }

    /** Parses RIFF/WAVE headers (PCM 16/24/32-bit and IEEE float32) and optionally extracts mono samples. */
    fun parseWav(bytes: ByteArray, extractMonoSamples: Boolean = false, maxSamples: Int = 131_072): AudioParseResult {
        if (bytes.size < 44 || !bytes.matchesAscii(0, "RIFF") || !bytes.matchesAscii(8, "WAVE")) {
            return AudioParseResult.Failure("Encabezado WAV/RIFF inválido o truncado")
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var audioFormat = -1
        var channels = 0
        var sampleRate = 0
        var byteRate = 0
        var blockAlign = 0
        var bitDepth = 0
        var dataOffset = -1
        var dataSize = 0

        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(offset + 4)
            offset += 8
            if (chunkSize < 0) return AudioParseResult.Failure("Tamaño de chunk WAV inválido")
            val available = bytes.size - offset
            val safeSize = min(chunkSize, available)

            if (chunkId == "fmt " && safeSize >= 16) {
                audioFormat = buf.getShort(offset).toInt() and 0xFFFF
                channels = buf.getShort(offset + 2).toInt() and 0xFFFF
                sampleRate = buf.getInt(offset + 4)
                byteRate = buf.getInt(offset + 8)
                blockAlign = buf.getShort(offset + 12).toInt() and 0xFFFF
                bitDepth = buf.getShort(offset + 14).toInt() and 0xFFFF
            } else if (chunkId == "data") {
                dataOffset = offset
                dataSize = safeSize
            }
            // Chunks are word-aligned (padded to even length); guard against 32-bit Int overflow.
            val paddedSize = chunkSize.toLong() + (chunkSize and 1).toLong()
            val nextOffset = offset.toLong() + paddedSize
            if (nextOffset >= bytes.size.toLong()) break
            offset = nextOffset.toInt()
        }

        if (audioFormat == -1 || sampleRate <= 0 || channels <= 0 || bitDepth <= 0) {
            return AudioParseResult.Failure("Chunk WAV 'fmt ' ausente o inválido")
        }
        if (audioFormat != 1 && audioFormat != 3 && audioFormat != 0xFFFE) {
            return AudioParseResult.Failure("Codificación WAV no soportada (format=$audioFormat)")
        }
        val bytesPerFrame = if (blockAlign > 0) blockAlign else (channels * (bitDepth / 8))
        if (bytesPerFrame <= 0) return AudioParseResult.Failure("blockAlign WAV inválido")

        val totalFrames = if (dataOffset >= 0) dataSize.toLong() / bytesPerFrame else 0L
        val durationMs = if (totalFrames > 0) (totalFrames * 1000L) / sampleRate else 0L
        val bitrateKbps = if (byteRate > 0) {
            ((byteRate.toLong() * 8L) / 1000L).toInt()
        } else {
            ((sampleRate.toLong() * channels.toLong() * bitDepth.toLong()) / 1000L).toInt()
        }

        val mono = if (extractMonoSamples && dataOffset >= 0 && dataSize > 0) {
            extractWavMono(bytes, dataOffset, dataSize, audioFormat, channels, bitDepth, bytesPerFrame, maxSamples)
        } else {
            FloatArray(0)
        }

        return AudioParseResult.Success(
            ParsedAudioHeader(
                codec = AudioFormatCodec.WAV,
                sampleRateHz = sampleRate,
                bitDepth = bitDepth,
                channels = channels,
                totalFrames = totalFrames,
                durationMs = durationMs,
                bitrateKbps = bitrateKbps,
                pcmSamplesMono = mono
            )
        )
    }

    /** Parses MP3 files starting with ID3v2 tags and/or an MPEG audio frame header. */
    fun parseMp3(bytes: ByteArray): AudioParseResult {
        var offset = 0
        if (bytes.size >= 10 && bytes.matchesAscii(0, "ID3")) {
            val tagSize = ((bytes[6].toInt() and 0x7F) shl 21) or
                ((bytes[7].toInt() and 0x7F) shl 14) or
                ((bytes[8].toInt() and 0x7F) shl 7) or
                (bytes[9].toInt() and 0x7F)
            offset = 10 + tagSize
        }

        // Scan up to 4096 bytes for MPEG frame sync
        val scanLimit = min(bytes.size - 4, offset + 4096)
        var found = -1
        var idx = offset
        while (idx <= scanLimit) {
            if (isMpegFrameSync(bytes, idx)) {
                found = idx
                break
            }
            idx++
        }
        if (found < 0) {
            return AudioParseResult.Failure("No se encontró encabezado de trama MP3 válido")
        }

        val b1 = bytes[found + 1].toInt() and 0xFF
        val b2 = bytes[found + 2].toInt() and 0xFF
        val b3 = bytes[found + 3].toInt() and 0xFF

        val versionBits = (b1 ushr 3) and 0x03
        val layerBits = (b1 ushr 1) and 0x03
        val bitrateIdx = (b2 ushr 4) and 0x0F
        val sampleRateIdx = (b2 ushr 2) and 0x03
        val channelMode = (b3 ushr 6) and 0x03

        if (versionBits == 1 || layerBits != 1 || bitrateIdx == 0 || bitrateIdx == 15 || sampleRateIdx == 3) {
            return AudioParseResult.Failure("Encabezado de trama MP3 MPEG1 Layer III inválido")
        }

        val mpeg1Rates = intArrayOf(44100, 48000, 32000)
        val baseRate = mpeg1Rates[sampleRateIdx]
        val sampleRate = when (versionBits) {
            3 -> baseRate       // MPEG-1
            2 -> baseRate / 2   // MPEG-2
            0 -> baseRate / 4   // MPEG-2.5
            else -> return AudioParseResult.Failure("Versión MPEG inválida")
        }
        val mpeg1L3Bitrates = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
        val mpeg2L3Bitrates = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
        val bitrateKbps = if (versionBits == 3) mpeg1L3Bitrates[bitrateIdx] else mpeg2L3Bitrates[bitrateIdx]
        val channels = if (channelMode == 3) 1 else 2
        val audioBytes = (bytes.size - found).coerceAtLeast(0)
        val durationMs = if (bitrateKbps > 0) (audioBytes * 8L) / bitrateKbps else 0L

        return AudioParseResult.Success(
            ParsedAudioHeader(
                codec = AudioFormatCodec.MP3,
                sampleRateHz = sampleRate,
                bitDepth = 16,
                channels = channels,
                totalFrames = (durationMs * sampleRate) / 1000L,
                durationMs = durationMs,
                bitrateKbps = bitrateKbps
            )
        )
    }

    private fun parseVorbisComments(bytes: ByteArray, offset: Int, length: Int): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        if (offset < 0 || length < 0 || length > bytes.size - offset) return result
        val end = offset + length
        val buf = ByteBuffer.wrap(bytes, offset, length).slice().order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        if (length - pos < 4) return result
        val vendorLen = buf.getInt(pos)
        pos += 4
        if (vendorLen < 0 || vendorLen.toLong() + 4L > (length - pos).toLong()) return result
        pos += vendorLen
        val count = buf.getInt(pos)
        pos += 4
        if (count < 0 || count > 2048) return result
        for (i in 0 until count) {
            if (length - pos < 4) break
            val itemLen = buf.getInt(pos)
            pos += 4
            if (itemLen < 0 || itemLen.toLong() > (end - (offset + pos)).toLong()) break
            val entry = String(bytes, offset + pos, itemLen, Charsets.UTF_8)
            pos += itemLen
            val eqIdx = entry.indexOf('=')
            if (eqIdx > 0) {
                val key = entry.substring(0, eqIdx).uppercase()
                val value = entry.substring(eqIdx + 1)
                result[key] = value
            }
        }
        return result
    }

    private fun extractWavMono(
        bytes: ByteArray,
        dataOffset: Int,
        dataSize: Int,
        audioFormat: Int,
        channels: Int,
        bitDepth: Int,
        bytesPerFrame: Int,
        maxSamples: Int
    ): FloatArray {
        val totalFrames = (dataSize / bytesPerFrame).coerceAtMost(maxSamples)
        val out = FloatArray(totalFrames)
        val bytesPerSample = bitDepth / 8
        if (bytesPerSample <= 0) return FloatArray(0)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until totalFrames) {
            var sum = 0.0f
            for (c in 0 until channels) {
                val sOff = dataOffset + f * bytesPerFrame + c * bytesPerSample
                if (sOff + bytesPerSample > bytes.size) break
                val sample = when {
                    audioFormat == 3 && bitDepth == 32 -> buf.getFloat(sOff)
                    bitDepth == 16 -> buf.getShort(sOff).toFloat() / 32768.0f
                    bitDepth == 24 -> {
                        val b0 = bytes[sOff].toInt() and 0xFF
                        val b1 = bytes[sOff + 1].toInt() and 0xFF
                        val b2 = bytes[sOff + 2].toInt() // sign-extended
                        val raw = (b2 shl 16) or (b1 shl 8) or b0
                        raw.toFloat() / 8_388_608.0f
                    }
                    bitDepth == 32 && audioFormat != 3 -> buf.getInt(sOff).toFloat() / 2_147_483_648.0f
                    else -> 0.0f
                }
                sum += sample.coerceIn(-1.0f, 1.0f)
            }
            out[f] = sum / channels
        }
        return out
    }

    private fun isMpegFrameSync(bytes: ByteArray, idx: Int): Boolean {
        if (idx < 0 || idx + 3 >= bytes.size) return false
        val b0 = bytes[idx].toInt() and 0xFF
        val b1 = bytes[idx + 1].toInt() and 0xFF
        return b0 == 0xFF && (b1 and 0xE0) == 0xE0
    }

    private fun ByteArray.matchesAscii(offset: Int, text: String): Boolean {
        if (offset < 0 || offset + text.length > this.size) return false
        for (i in text.indices) {
            if (this[offset + i] != text[i].code.toByte()) return false
        }
        return true
    }
}
