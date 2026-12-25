// SPDX-License-Identifier: MIT
package org.hiresplayer.android.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import kotlin.concurrent.thread

/**
 * Legal Android API 29+ playback capture helper for comparing a live YouTube Music stream's
 * spectrogram against a local Hi-Res file using explicit user `MediaProjection` consent.
 * Respects DRM boundaries — never attempts to bypass protected streams.
 */
class YouTubeMusicPlaybackCapture(
    private val sampleRateHz: Int = 48_000
) {
    @Volatile
    private var isCapturing: Boolean = false
    private var audioRecord: AudioRecord? = null
    private var workerThread: Thread? = null

    fun startCapture(
        mediaProjection: MediaProjection,
        durationSeconds: Int = 6,
        onCaptured: (FloatArray, Int) -> Unit,
        onError: (String) -> Unit
    ) {
        if (isCapturing) {
            onError("Ya hay una captura en curso.")
            return
        }
        try {
            val config = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(sampleRateHz)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val minBufBytes = AudioRecord.getMinBufferSize(
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT
            ).coerceAtLeast(4096)

            val record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBufBytes * 4)
                .setAudioPlaybackCaptureConfig(config)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                onError("No se pudo inicializar AudioRecord para captura de YouTube Music.")
                return
            }

            audioRecord = record
            isCapturing = true
            record.startRecording()

            val targetSamples = (sampleRateHz * durationSeconds).coerceIn(4096, 48_000 * 15)
            workerThread = thread(name = "SonoraYtmCapture", isDaemon = true) {
                val out = FloatArray(targetSamples)
                var collected = 0
                val chunk = FloatArray(2048)
                try {
                    while (isCapturing && collected < targetSamples) {
                        val read = record.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
                        if (read > 0) {
                            val toCopy = read.coerceAtMost(targetSamples - collected)
                            System.arraycopy(chunk, 0, out, collected, toCopy)
                            collected += toCopy
                        }
                    }
                    if (collected > 0) {
                        onCaptured(out.copyOf(collected), sampleRateHz)
                    } else {
                        onError("No se detectó audio permitido por AudioPlaybackCapture.")
                    }
                } catch (e: Exception) {
                    onError("Error durante la captura: ${e.message}")
                } finally {
                    stopCapture()
                }
            }
        } catch (e: SecurityException) {
            onError("Permiso insuficiente para captura de reproducción: ${e.message}")
        } catch (e: Exception) {
            onError("No se pudo iniciar la captura de YouTube Music: ${e.message}")
        }
    }

    fun stopCapture() {
        isCapturing = false
        try {
            audioRecord?.stop()
        } catch (_: Exception) {}
        try {
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null
    }
}
