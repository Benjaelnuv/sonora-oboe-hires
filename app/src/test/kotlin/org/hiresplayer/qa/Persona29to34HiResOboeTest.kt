// SPDX-License-Identifier: MIT
package org.hiresplayer.qa

import org.hiresplayer.core.audio.AudioHeaderParser
import org.hiresplayer.core.audio.AudioParseResult
import org.hiresplayer.core.audio.InMemoryOboeSimulator
import org.hiresplayer.core.model.AudioFormatCodec
import org.hiresplayer.core.model.AudioTrack
import org.hiresplayer.core.model.EqualizerPreset
import org.hiresplayer.core.model.HiResTier
import org.hiresplayer.core.model.PlaybackState
import org.hiresplayer.core.model.classifyHiResTier
import org.hiresplayer.core.player.PlayerController
import org.hiresplayer.core.player.PlayerSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Pruebas unitarias JUnit 4 para la Persona **Diego (31 años, rango 29–34 años)**:
 * Audiófilo Hi-Res con DAC USB-C, exigencia de modo Exclusive en Google Oboe,
 * Bit-Perfect bypass vs. EQ de 10 bandas + ReplayGain y control estricto de XRuns.
 */
class Persona29to34HiResOboeTest {

    /**
     * Escenario: Diego (31 años, ingeniero de sonido) clasifica su biblioteca local FLAC/WAV/MP3.
     * Precondiciones: Pistas con distintas combinaciones de tasa de muestreo, profundidad de bits y códec.
     * Acción: Se evalúa `classifyHiResTier` y las propiedades `hiResTier`, `isHiRes` y `formatBadge` de `AudioTrack`.
     * Resultado esperado: 24/192 y 32/384 se clasifican como HI_RES_ULTRA; 24/48, 24/96 y 16/88.2 como
     * HI_RES_STUDIO; 16/44.1 y 24/44.1 como CD_LOSSLESS; MP3/AAC/OPUS como STANDARD_LOSSY.
     */
    @Test
    fun testHiResTierClassificationAllProfiles() {
        assertEquals(HiResTier.HI_RES_ULTRA, classifyHiResTier(192_000, 24, true))
        assertEquals(HiResTier.HI_RES_ULTRA, classifyHiResTier(384_000, 32, true))
        assertEquals(HiResTier.HI_RES_ULTRA, classifyHiResTier(176_400, 24, true))

        assertEquals(HiResTier.HI_RES_STUDIO, classifyHiResTier(96_000, 24, true))
        assertEquals(HiResTier.HI_RES_STUDIO, classifyHiResTier(48_000, 24, true))
        assertEquals(HiResTier.HI_RES_STUDIO, classifyHiResTier(88_200, 16, true))
        assertEquals(HiResTier.HI_RES_STUDIO, classifyHiResTier(192_000, 16, true))

        assertEquals(HiResTier.CD_LOSSLESS, classifyHiResTier(44_100, 16, true))
        assertEquals(HiResTier.CD_LOSSLESS, classifyHiResTier(44_100, 24, true))

        assertEquals(HiResTier.STANDARD_LOSSY, classifyHiResTier(48_000, 24, false))
        assertEquals(HiResTier.STANDARD_LOSSY, classifyHiResTier(44_100, 16, false))

        val ultraTrack = buildTrack(
            id = "diego-ultra",
            codec = AudioFormatCodec.FLAC,
            sampleRateHz = 384_000,
            bitDepth = 32
        )
        assertEquals(HiResTier.HI_RES_ULTRA, ultraTrack.hiResTier)
        assertTrue(ultraTrack.isHiRes)
        assertEquals("FLAC · 32-bit / 384.0 kHz", ultraTrack.formatBadge)

        val mp3Track = buildTrack(
            id = "diego-mp3",
            codec = AudioFormatCodec.MP3,
            sampleRateHz = 44_100,
            bitDepth = 16
        )
        assertEquals(HiResTier.STANDARD_LOSSY, mp3Track.hiResTier)
        assertFalse(mp3Track.isHiRes)
    }

    /**
     * Escenario: Diego importa álbumes máster en FLAC (24/192 y 32/384) con etiquetas Vorbis e ISRC.
     * Precondiciones: Encabezados binarios FLAC válidos con bloques STREAMINFO y VORBIS_COMMENT.
     * Acción: Se ejecuta `AudioHeaderParser.parse` sobre ambos flujos binarios.
     * Resultado esperado: Se extraen exactamente tasa de muestreo, bit depth, canales, duración y etiquetas
     * TITLE, ARTIST, ALBUM, ISRC y LYRICS sin excepciones.
     */
    @Test
    fun testFlacBinaryParsingStreamInfoAndVorbisComments() {
        val flac192 = buildFlacBytes(
            sampleRateHz = 192_000,
            channels = 2,
            bitDepth = 24,
            totalSamples = 192_000L * 245L,
            comments = mapOf(
                "TITLE" to "Cordillera Nocturna",
                "ARTIST" to "Cuarteto Austral",
                "ALBUM" to "Master Tape 2026",
                "ISRC" to "CLSON2600192",
                "LYRICS" to "[00:12.00]Eco en la cumbre"
            )
        )
        val res192 = AudioHeaderParser.parse(flac192)
        assertTrue(res192 is AudioParseResult.Success)
        val h192 = (res192 as AudioParseResult.Success).header
        assertEquals(AudioFormatCodec.FLAC, h192.codec)
        assertEquals(192_000, h192.sampleRateHz)
        assertEquals(24, h192.bitDepth)
        assertEquals(2, h192.channels)
        assertEquals(192_000L * 245L, h192.totalFrames)
        assertEquals(245_000L, h192.durationMs)
        assertEquals("Cordillera Nocturna", h192.title)
        assertEquals("Cuarteto Austral", h192.artist)
        assertEquals("Master Tape 2026", h192.album)
        assertEquals("CLSON2600192", h192.isrc)
        assertEquals("[00:12.00]Eco en la cumbre", h192.embeddedLyrics)

        val flac384 = buildFlacBytes(
            sampleRateHz = 384_000,
            channels = 2,
            bitDepth = 32,
            totalSamples = 384_000L * 60L
        )
        val res384 = AudioHeaderParser.parse(flac384)
        assertTrue(res384 is AudioParseResult.Success)
        val h384 = (res384 as AudioParseResult.Success).header
        assertEquals(384_000, h384.sampleRateHz)
        assertEquals(32, h384.bitDepth)
        assertEquals(60_000L, h384.durationMs)
    }

    /**
     * Escenario: Diego tiene archivos FLAC corruptos o descargados a medias en su tarjeta SD.
     * Precondiciones: Arreglos de bytes vacíos, truncados, sin STREAMINFO o con sampleRate=0.
     * Acción: Se invoca `AudioHeaderParser.parse` y `AudioHeaderParser.parseFlac`.
     * Resultado esperado: El parser devuelve `AudioParseResult.Failure` limpio sin lanzar excepciones.
     */
    @Test
    fun testFlacParsingEdgeCasesTruncatedAndMalformed() {
        assertTrue(AudioHeaderParser.parse(ByteArray(0)) is AudioParseResult.Failure)
        assertTrue(AudioHeaderParser.parse(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte())) is AudioParseResult.Failure)
        assertTrue(AudioHeaderParser.parse("fLaC\u0000\u0000".toByteArray(Charsets.US_ASCII)) is AudioParseResult.Failure)

        // Bloque STREAMINFO con longitud declarada mayor a los bytes disponibles
        val truncatedBlock = "fLaC".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x22) + ByteArray(34)
        assertTrue(AudioHeaderParser.parseFlac(truncatedBlock) is AudioParseResult.Failure)

        // FLAC con sampleRate = 0 en STREAMINFO debe fallar validación
        val zeroRateFlac = buildFlacBytes(sampleRateHz = 0, channels = 2, bitDepth = 24, totalSamples = 1000L)
        assertTrue(AudioHeaderParser.parseFlac(zeroRateFlac) is AudioParseResult.Failure)
    }

    /**
     * Escenario: Diego reproduce archivos WAV sin comprimir en 16-bit PCM, 24-bit PCM y 32-bit float IEEE.
     * Precondiciones: Señales sinusoidales deterministas codificadas en RIFF/WAVE little-endian.
     * Acción: Se parsean con `extractWavMonoSamples = true`.
     * Resultado esperado: Códec WAV, formato PCM/IEEE float correcto, duración exacta y muestras mono
     * reconstruidas fielmente (incluyendo extensión de signo en 24-bit PCM).
     */
    @Test
    fun testWavBinaryParsing16Bit24BitAnd32BitFloat() {
        val sr16 = 44_100
        val sine16 = sineWave(2048, sr16, 1000.0, 0.75)
        val wav16 = buildWavBytes(sr16, 1, 16, sine16, ieeeFloat = false)
        val res16 = AudioHeaderParser.parse(wav16, extractWavMonoSamples = true)
        assertTrue(res16 is AudioParseResult.Success)
        val h16 = (res16 as AudioParseResult.Success).header
        assertEquals(AudioFormatCodec.WAV, h16.codec)
        assertEquals(16, h16.bitDepth)
        assertEquals(44_100, h16.sampleRateHz)
        assertEquals(2048L, h16.totalFrames)
        assertEquals(2048, h16.pcmSamplesMono.size)
        assertTrue(abs(h16.pcmSamplesMono[11] - sine16[11]) < 0.001f)

        // 24-bit PCM estéreo con muestras positivas y negativas (sign-extension check)
        val sr24 = 96_000
        val mono24 = sineWave(1024, sr24, 2500.0, 0.8)
        val stereo24 = FloatArray(mono24.size * 2)
        for (i in mono24.indices) {
            stereo24[i * 2] = mono24[i]
            stereo24[i * 2 + 1] = mono24[i]
        }
        val wav24 = buildWavBytes(sr24, 2, 24, stereo24, ieeeFloat = false)
        val res24 = AudioHeaderParser.parse(wav24, extractWavMonoSamples = true)
        assertTrue(res24 is AudioParseResult.Success)
        val h24 = (res24 as AudioParseResult.Success).header
        assertEquals(24, h24.bitDepth)
        assertEquals(2, h24.channels)
        assertEquals(1024, h24.pcmSamplesMono.size)
        // Verificar muestra negativa (mitad de ciclo de 2500 Hz a 96 kHz ~ muestra 29)
        assertTrue(h24.pcmSamplesMono[29] < -0.1f)
        assertTrue(abs(h24.pcmSamplesMono[29] - mono24[29]) < 0.0005f)

        // 32-bit IEEE float (format = 3) a 192 kHz
        val sr32f = 192_000
        val sine32f = sineWave(1024, sr32f, 5000.0, 0.9)
        val wav32f = buildWavBytes(sr32f, 1, 32, sine32f, ieeeFloat = true)
        val res32f = AudioHeaderParser.parse(wav32f, extractWavMonoSamples = true)
        assertTrue(res32f is AudioParseResult.Success)
        val h32f = (res32f as AudioParseResult.Success).header
        assertEquals(32, h32f.bitDepth)
        assertEquals(192_000, h32f.sampleRateHz)
        assertEquals(1024, h32f.pcmSamplesMono.size)
        assertTrue(abs(h32f.pcmSamplesMono[15] - sine32f[15]) < 1e-5f)
    }

    /**
     * Escenario: Diego carga un WAV con chunk `JUNK` de tamaño impar y otro WAV comprimido A-law no soportado.
     * Precondiciones: Contenedor RIFF/WAVE con chunk `JUNK` de 5 bytes (+1 byte de padding word-aligned) antes de `fmt `.
     * Acción: Se parsea el WAV alineado y el WAV con format=6.
     * Resultado esperado: El chunk impar se salta correctamente gracias al alineamiento par y se lee `fmt `/`data`;
     * el formato no soportado retorna `AudioParseResult.Failure`.
     */
    @Test
    fun testWavParsingOddChunkPaddingAndUnsupportedFormat() {
        val samples = sineWave(512, 48_000, 1000.0, 0.5)
        val baseWav = buildWavBytes(48_000, 1, 16, samples, ieeeFloat = false)
        // Insertar chunk JUNK de 5 bytes ("ABCDE") + 1 byte pad (0x00) tras "WAVE" (offset 12)
        val junkChunk = byteArrayOf(
            'J'.code.toByte(), 'U'.code.toByte(), 'N'.code.toByte(), 'K'.code.toByte(),
            5, 0, 0, 0,
            'A'.code.toByte(), 'B'.code.toByte(), 'C'.code.toByte(), 'D'.code.toByte(), 'E'.code.toByte(),
            0
        )
        val paddedWav = ByteArray(baseWav.size + junkChunk.size)
        System.arraycopy(baseWav, 0, paddedWav, 0, 12)
        System.arraycopy(junkChunk, 0, paddedWav, 12, junkChunk.size)
        System.arraycopy(baseWav, 12, paddedWav, 12 + junkChunk.size, baseWav.size - 12)

        val res = AudioHeaderParser.parse(paddedWav, extractWavMonoSamples = true)
        assertTrue(res is AudioParseResult.Success)
        val h = (res as AudioParseResult.Success).header
        assertEquals(48_000, h.sampleRateHz)
        assertEquals(512, h.pcmSamplesMono.size)

        // WAV con audioFormat = 6 (A-law) debe rechazarse limpiamente
        val unsupportedWav = baseWav.copyOf()
        unsupportedWav[20] = 6
        unsupportedWav[21] = 0
        assertTrue(AudioHeaderParser.parse(unsupportedWav) is AudioParseResult.Failure)
    }

    /**
     * Escenario: Diego conecta su DAC USB-C (permite modo Exclusive) y luego pasa a altavoces (solo Shared).
     * Precondiciones: `InMemoryOboeSimulator` y `PlayerController` con pista FLAC 24/192.
     * Acción: Reproduce con `allowExclusiveMode = true`, luego con `allowExclusiveMode = false` y cambia `setPreferExclusive(false)`.
     * Resultado esperado: Con DAC compatible adquiere Exclusive; si es rechazado hace fallback a Shared (`isOpen=true`,
     * `isExclusive=false`); cambiar preferencia reabre el stream manteniendo reproducción activa.
     */
    @Test
    fun testOboeExclusiveNegotiationAndSharedFallback() {
        val sim = InMemoryOboeSimulator(allowExclusiveMode = true, simulatedFramesPerBurst = 192)
        val controller = PlayerController(sim)
        val hiResTrack = buildTrack("diego-192", AudioFormatCodec.FLAC, 192_000, 24)

        controller.setQueue(listOf(hiResTrack), autoPlay = true)
        val exclusiveSnap = controller.getSnapshot()
        assertTrue(exclusiveSnap.telemetry.isOpen)
        assertTrue(exclusiveSnap.telemetry.isExclusive)
        assertTrue(exclusiveSnap.telemetry.isPlaying)
        assertEquals(192_000, exclusiveSnap.telemetry.sampleRateHz)

        // Simular dispositivo que rechaza Exclusive -> fallback automático a Shared
        sim.allowExclusiveMode = false
        controller.setPreferExclusive(true)
        val fallbackSnap = controller.getSnapshot()
        assertTrue(fallbackSnap.telemetry.isOpen)
        assertFalse(fallbackSnap.telemetry.isExclusive)
        assertTrue(fallbackSnap.telemetry.isPlaying)
        assertEquals(PlaybackState.PLAYING, fallbackSnap.state)

        // Usuario desactiva preferExclusive explícitamente
        sim.allowExclusiveMode = true
        controller.setPreferExclusive(false)
        val sharedSnap = controller.getSnapshot()
        assertFalse(sharedSnap.telemetry.isExclusive)
        assertFalse(sharedSnap.preferExclusiveEnabled)
        assertTrue(sharedSnap.telemetry.isPlaying)
    }

    /**
     * Escenario: Diego activa el modo Bit-Perfect para enviar PCM puro 32/384 al DAC externo sin DSP.
     * Precondiciones: Pista WAV 32-bit/384kHz cargada en `PlayerController`.
     * Acción: Activa `setBitPerfectBypass(true)` y luego vuelve a `false`.
     * Resultado esperado: La telemetría refleja `isBitPerfect = true` y `sampleRateHz = 384000`, y al
     * desactivar vuelve a `isBitPerfect = false` en snapshot y motor.
     */
    @Test
    fun testBitPerfectBypassModeTelemetryAndToggle() {
        val sim = InMemoryOboeSimulator(allowExclusiveMode = true)
        val controller = PlayerController(sim)
        val track384 = buildTrack("diego-384", AudioFormatCodec.WAV, 384_000, 32)

        controller.setBitPerfectBypass(true)
        controller.setQueue(listOf(track384), autoPlay = true)

        val bpSnap = controller.getSnapshot()
        assertTrue(bpSnap.bitPerfectEnabled)
        assertTrue(bpSnap.telemetry.isBitPerfect)
        assertEquals(384_000, bpSnap.telemetry.sampleRateHz)

        controller.setBitPerfectBypass(false)
        val dspSnap = controller.getSnapshot()
        assertFalse(dspSnap.bitPerfectEnabled)
        assertFalse(dspSnap.telemetry.isBitPerfect)
    }

    /**
     * Escenario: Diego usa sus IEMs con EQ paramétrico/gráfico de 10 bandas y ReplayGain normalizado.
     * Precondiciones: `EqualizerPreset.DEFAULTS`, pista con `replayGainTrackDb = -7.5f`.
     * Acción: Aplica `STUDIO_REF`, ajusta banda 0 a +18 dB (excede límite) y banda 9 a -15 dB, cambia ReplayGain y volumen.
     * Resultado esperado: Todas las ganancias se acotan a [-12, +12] dB, el preset pasa a "Personalizado",
     * ReplayGain se propaga al motor y volumen se acota a [0, 1].
     */
    @Test
    fun testEqualizer10BandPresetsCustomClampingAndReplayGain() {
        val sim = InMemoryOboeSimulator()
        val controller = PlayerController(sim)
        val track = buildTrack(
            id = "diego-rg",
            codec = AudioFormatCodec.FLAC,
            sampleRateHz = 96_000,
            bitDepth = 24,
            replayGainDb = -7.5f
        )

        controller.setQueue(listOf(track), autoPlay = false)
        assertEquals(-7.5f, sim.getReplayGainDb(), 1e-4f)

        assertEquals(10, EqualizerPreset.BAND_FREQUENCIES_HZ.size)
        controller.applyEqualizerPreset(EqualizerPreset.STUDIO_REF)
        assertEquals("Estudio", controller.getSnapshot().activeEqPreset.name)
        assertEquals(1.0f, sim.getEqBandGainDb(7), 1e-4f) // 4 kHz

        // Clamp en límites [-12, +12] dB
        controller.setEqBandGainDb(0, 18.0f)
        controller.setEqBandGainDb(9, -15.0f)
        val customSnap = controller.getSnapshot()
        assertEquals("Personalizado", customSnap.activeEqPreset.name)
        assertEquals(12.0f, sim.getEqBandGainDb(0), 1e-4f)
        assertEquals(-12.0f, sim.getEqBandGainDb(9), 1e-4f)

        // Clamp de ReplayGain [-18, +18] y volumen [0, 1]
        sim.setReplayGainDb(-25.0f)
        assertEquals(-18.0f, sim.getReplayGainDb(), 1e-4f)
        controller.setVolume(1.5f)
        assertEquals(1.0f, sim.getVolume(), 1e-4f)
        controller.setVolume(-0.3f)
        assertEquals(0.0f, sim.getVolume(), 1e-4f)
    }

    /**
     * Escenario: Diego monitorea la estabilidad de su DAC USB verificando XRuns y underruns del ring buffer.
     * Precondiciones: Stream abierto a 96 kHz con `simulatedFramesPerBurst = 192` y `bufferBursts = 2`.
     * Acción: Se simulan underruns incrementales mediante `simulateUnderrun`.
     * Resultado esperado: `xRunCount` y `ringUnderrunCount` reflejan el conteo acumulado y la latencia
     * estimada coincide exactamente con `384 * 1000.0 / 96000 = 4.0 ms`.
     */
    @Test
    fun testUnderrunAndXRunTelemetryAccumulation() {
        val sim = InMemoryOboeSimulator(allowExclusiveMode = true, simulatedFramesPerBurst = 192)
        val controller = PlayerController(sim)
        val track = buildTrack("diego-96", AudioFormatCodec.FLAC, 96_000, 24)
        controller.setQueue(listOf(track), autoPlay = true)

        val initial = controller.getSnapshot().telemetry
        assertEquals(192, initial.framesPerBurst)
        assertEquals(384, initial.bufferSizeInFrames)
        assertEquals(4.0, initial.estimatedLatencyMs, 1e-4)
        assertEquals(0, initial.xRunCount)
        assertEquals(0L, initial.ringUnderrunCount)

        sim.simulateUnderrun(2L)
        sim.simulateUnderrun(3L)
        val after = controller.getSnapshot().telemetry
        assertEquals(5, after.xRunCount)
        assertEquals(5L, after.ringUnderrunCount)
    }

    /**
     * Escenario: Diego envía PCM float32 estéreo al motor Oboe para alimentar el espectrograma en vivo.
     * Precondiciones: Stream estéreo abierto en `InMemoryOboeSimulator`.
     * Acción: Invoca `pushPcmFloat` con tramas estéreo asimétricas L/R y lee `readCaptureMono`.
     * Resultado esperado: Retorna el número exacto de tramas escritas y el tap mono contiene el promedio `(L+R)/2`;
     * en stream cerrado o `numFrames <= 0` devuelve 0.
     */
    @Test
    fun testPcmPushAndCaptureMonoTapRoundTrip() {
        val sim = InMemoryOboeSimulator()
        assertEquals(0, sim.pushPcmFloat(floatArrayOf(0.5f, 0.5f), 1))

        val controller = PlayerController(sim)
        controller.setQueue(listOf(buildTrack("tap-1", AudioFormatCodec.WAV, 96_000, 24)), autoPlay = true)

        val interleaved = floatArrayOf(
            0.8f, 0.2f,   // mono = 0.5
            -0.6f, 0.2f,  // mono = -0.2
            1.0f, -1.0f   // mono = 0.0
        )
        assertEquals(3, sim.pushPcmFloat(interleaved, 3))
        assertEquals(0, sim.pushPcmFloat(interleaved, 0))

        val mono = sim.readCaptureMono(3)
        assertEquals(3, mono.size)
        assertEquals(0.5f, mono[0], 1e-5f)
        assertEquals(-0.2f, mono[1], 1e-5f)
        assertEquals(0.0f, mono[2], 1e-5f)
    }

    /**
     * Escenario: Diego tiene una cola mixta (CD 16/44.1 -> Studio 24/96 -> Ultra 32/384 -> MP3 48k).
     * Precondiciones: Cola de 4 pistas con distintas tasas de muestreo y ReplayGain.
     * Acción: Avanza con `next()` y retrocede con `previous()` manteniendo reproducción activa.
     * Resultado esperado: Cada transición reabre el stream Oboe con la tasa de muestreo y ReplayGain de la pista activa.
     */
    @Test
    fun testSampleRateSwitchingAcrossHiResQueue() {
        val sim = InMemoryOboeSimulator()
        val controller = PlayerController(sim)
        val queue = listOf(
            buildTrack("q1", AudioFormatCodec.FLAC, 44_100, 16, replayGainDb = -2.0f),
            buildTrack("q2", AudioFormatCodec.FLAC, 96_000, 24, replayGainDb = -5.5f),
            buildTrack("q3", AudioFormatCodec.WAV, 384_000, 32, replayGainDb = -1.0f),
            buildTrack("q4", AudioFormatCodec.MP3, 48_000, 16, replayGainDb = -8.0f)
        )

        controller.setQueue(queue, startIndex = 0, autoPlay = true)
        assertEquals(44_100, controller.getSnapshot().telemetry.sampleRateHz)
        assertEquals(-2.0f, sim.getReplayGainDb(), 1e-4f)

        assertTrue(controller.next())
        assertEquals(96_000, controller.getSnapshot().telemetry.sampleRateHz)
        assertEquals(-5.5f, sim.getReplayGainDb(), 1e-4f)
        assertTrue("next() debe mantener reproducción activa (PLAYING) en transición manual", controller.getSnapshot().telemetry.isPlaying)

        assertTrue(controller.next())
        assertEquals(384_000, controller.getSnapshot().telemetry.sampleRateHz)
        assertEquals(-1.0f, sim.getReplayGainDb(), 1e-4f)
        assertTrue("next() debe mantener reproducción activa al cambiar a 384 kHz", controller.getSnapshot().telemetry.isPlaying)

        assertTrue(controller.previous())
        assertEquals(96_000, controller.getSnapshot().telemetry.sampleRateHz)
        assertTrue("previous() debe mantener reproducción activa (PLAYING) en transición manual", controller.getSnapshot().telemetry.isPlaying)
    }

    /**
     * Escenario: El cable OTG del DAC USB de Diego se desconecta y `AudioEnginePort` cierra el stream.
     * Precondiciones: Sesión activa en `PLAYING`, luego `sim.closeStream()` simula caída del dispositivo.
     * Acción: El usuario pulsa `play()` tras reconectar (o el controlador detecta `!telemetry.isOpen`).
     * Resultado esperado: `PlayerController.play()` reabre el stream automáticamente y restaura `PLAYING`.
     */
    @Test
    fun testStreamRecoveryAfterSimulatedDisconnectAndReopen() {
        val sim = InMemoryOboeSimulator(allowExclusiveMode = true)
        val controller = PlayerController(sim)
        controller.setQueue(listOf(buildTrack("dac-rec", AudioFormatCodec.FLAC, 192_000, 24)), autoPlay = true)
        assertTrue(controller.getSnapshot().telemetry.isOpen)

        // Simular desconexión física del stream
        sim.closeStream()
        assertFalse(sim.getTelemetry().isOpen)
        assertFalse(sim.getTelemetry().isPlaying)

        // Cambiar disponibilidad de Exclusive al reconectar por salida estándar
        sim.allowExclusiveMode = false
        assertTrue(controller.play())

        val recovered = controller.getSnapshot()
        assertEquals(PlaybackState.PLAYING, recovered.state)
        assertTrue(recovered.telemetry.isOpen)
        assertTrue(recovered.telemetry.isPlaying)
        assertFalse(recovered.telemetry.isExclusive)
        assertEquals(192_000, recovered.telemetry.sampleRateHz)
    }

    /**
     * Escenario: La interfaz de Diego escucha snapshots reactivos durante todo el ciclo de reproducción.
     * Precondiciones: Listener registrado en `PlayerController`.
     * Acción: Ejecuta carga de cola, `play()`, `pause()`, `stop()`.
     * Resultado esperado: Se emiten snapshots coherentes con estados READY -> PLAYING -> PAUSED -> STOPPED.
     */
    @Test
    fun testPlayerControllerListenersAndSnapshotConsistency() {
        val sim = InMemoryOboeSimulator()
        val controller = PlayerController(sim)
        val snapshots = ArrayList<PlayerSnapshot>()
        controller.addListener { snapshots.add(it) }

        controller.setQueue(listOf(buildTrack("snap-1", AudioFormatCodec.FLAC, 96_000, 24)), autoPlay = false)
        controller.play()
        controller.pause()
        controller.stop()

        val states = snapshots.map { it.state }
        assertTrue(states.contains(PlaybackState.IDLE))
        assertTrue(states.contains(PlaybackState.READY))
        assertTrue(states.contains(PlaybackState.PLAYING))
        assertTrue(states.contains(PlaybackState.PAUSED))
        assertEquals(PlaybackState.STOPPED, snapshots.last().state)
        assertFalse(snapshots.last().telemetry.isPlaying)
    }

    /**
     * Escenario: Diego analiza masters WAV de 32-bit PCM entero y formato WAVE_FORMAT_EXTENSIBLE (0xFFFE).
     * Precondiciones: Contenedor WAV 32-bit PCM entero (format=1) y WAV extensible (format=0xFFFE).
     * Acción: Se invoca `AudioHeaderParser.parse(..., extractWavMonoSamples = true)`.
     * Resultado esperado: Ambos contenedores se parsean con éxito y las muestras de 32-bit PCM entero
     * se normalizan en [-1.0, 1.0].
     */
    @Test
    fun testAudioHeaderParserSupportsWaveFormatExtensibleAnd32BitInt() {
        val sr = 96_000
        val sine = sineWave(512, sr, 1500.0, 0.6)
        val wav32Int = buildWavBytes(sr, 1, 32, sine, ieeeFloat = false)
        val res32Int = AudioHeaderParser.parse(wav32Int, extractWavMonoSamples = true)
        assertTrue(res32Int is AudioParseResult.Success)
        val h32Int = (res32Int as AudioParseResult.Success).header
        assertEquals(32, h32Int.bitDepth)
        assertEquals(512, h32Int.pcmSamplesMono.size)
        assertTrue(abs(h32Int.pcmSamplesMono[10] - sine[10]) < 1e-4f)

        // WAVE_FORMAT_EXTENSIBLE (0xFFFE) con 24-bit PCM
        val wavExt = buildWavBytes(sr, 2, 24, FloatArray(256) { 0.25f }, ieeeFloat = false)
        wavExt[20] = 0xFE.toByte()
        wavExt[21] = 0xFF.toByte()
        val resExt = AudioHeaderParser.parse(wavExt, extractWavMonoSamples = true)
        assertTrue(resExt is AudioParseResult.Success)
        val hExt = (resExt as AudioParseResult.Success).header
        assertEquals(24, hExt.bitDepth)
        assertEquals(128, hExt.pcmSamplesMono.size)
        assertEquals(0.25f, hExt.pcmSamplesMono[0], 1e-3f)
    }

    // ---- Helpers privados exclusivos para las pruebas de Diego ----

    private fun buildTrack(
        id: String,
        codec: AudioFormatCodec,
        sampleRateHz: Int,
        bitDepth: Int,
        channels: Int = 2,
        replayGainDb: Float = 0.0f
    ): AudioTrack = AudioTrack(
        id = id,
        title = "Track $id",
        artist = "Estudio Referencia",
        album = "Colección Hi-Res",
        folderPath = "/Music/HiRes",
        filePath = "/Music/HiRes/$id.${codec.extension}",
        codec = codec,
        sampleRateHz = sampleRateHz,
        bitDepth = bitDepth,
        channels = channels,
        bitrateKbps = (sampleRateHz * bitDepth * channels) / 1000,
        durationMs = 180_000L,
        replayGainTrackDb = replayGainDb
    )

    private fun sineWave(sampleCount: Int, sampleRateHz: Int, freqHz: Double, amplitude: Double): FloatArray =
        FloatArray(sampleCount) { i ->
            (amplitude * sin(2.0 * PI * freqHz * i / sampleRateHz)).toFloat()
        }

    private fun buildFlacBytes(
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
            val vendor = "DiegoHiResQA".toByteArray(Charsets.UTF_8)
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

    private fun buildWavBytes(
        sampleRateHz: Int,
        channels: Int,
        bitDepth: Int,
        samplesInterleaved: FloatArray,
        ieeeFloat: Boolean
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
