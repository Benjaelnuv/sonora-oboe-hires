// SPDX-License-Identifier: MIT
package org.hiresplayer.qa

import org.hiresplayer.core.TestSignalFactory
import org.hiresplayer.core.audio.AudioHeaderParser
import org.hiresplayer.core.audio.AudioParseResult
import org.hiresplayer.core.model.AudioFormatCodec
import org.hiresplayer.core.model.AudioTrack
import org.hiresplayer.core.model.HiResTier
import org.hiresplayer.core.spectrogram.AuthenticityVerdict
import org.hiresplayer.core.spectrogram.FftEngine
import org.hiresplayer.core.spectrogram.SpectrogramAuthenticityAnalyzer
import org.hiresplayer.core.spectrogram.WindowFunction
import org.hiresplayer.core.ytmusic.HttpYouTubeMusicClient
import org.hiresplayer.core.ytmusic.LocalModeBlockedException
import org.hiresplayer.core.ytmusic.OfflineYouTubeMusicProfileProvider
import org.hiresplayer.core.ytmusic.YouTubeMusicConfig
import org.hiresplayer.core.ytmusic.YouTubeMusicSpectrogramComparator
import org.hiresplayer.core.ytmusic.YouTubeMusicStreamProfile
import org.hiresplayer.core.ytmusic.YtmComparisonVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Suite QA para Persona Helium 2: Valentina (25 años, rango 23–28 años),
 * productora musical que audita espectrogramas STFT, detección de falsos Hi-Res,
 * perfiles de transcodificación lossy y comparación diferencial contra YouTube Music.
 */
class Persona23to28YtMusicSpectrogramTest {

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * En su sesión de mastering, Valentina valida que el analizador STFT estime con precisión
     * los cortes espectrales en 16 kHz, 20 kHz, 22.05 kHz (CD/48k) y 40 kHz (Hi-Res 96 kHz).
     *
     * Precondiciones:
     * Cuatro señales multi-tono limitadas en banda a 16 kHz (44.1 kHz), 20 kHz (48 kHz),
     * 22 kHz (44.1 kHz) y 40 kHz (96 kHz), analizadas con FFT de 4096 puntos.
     *
     * Acción:
     * Ejecutar `SpectrogramAuthenticityAnalyzer.analyzeSamples` sobre cada señal.
     *
     * Resultado esperado:
     * Cada `effectiveCutoffHz` cae dentro de la tolerancia de su corte nominal y los veredictos
     * distinguen pérdida (16 kHz/20 kHz), CD lossless (22 kHz) y Hi-Res auténtico (40 kHz).
     */
    @Test
    fun valentinaDetectsSpectralCutoffsAcross16k20k22kAnd40k() {
        val sig16k = TestSignalFactory.bandLimitedSignal(16_384, 44_100, 16_000.0, stepHz = 200.0)
        val (_, rep16k) = SpectrogramAuthenticityAnalyzer.analyzeSamples(sig16k, 44_100, 16)
        assertTrue(
            "Corte esperado ~16 kHz, obtenido ${rep16k.effectiveCutoffHz}",
            rep16k.effectiveCutoffHz in 15_200.0..16_600.0
        )
        assertEquals(AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED, rep16k.verdict)

        val sig20k = TestSignalFactory.bandLimitedSignal(16_384, 48_000, 20_000.0, stepHz = 200.0)
        val (_, rep20k) = SpectrogramAuthenticityAnalyzer.analyzeSamples(sig20k, 48_000, 24)
        assertTrue(
            "Corte esperado ~20 kHz, obtenido ${rep20k.effectiveCutoffHz}",
            rep20k.effectiveCutoffHz in 19_200.0..20_550.0
        )
        assertEquals(AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED, rep20k.verdict)

        val sig22k = TestSignalFactory.bandLimitedSignal(16_384, 44_100, 22_000.0, stepHz = 200.0)
        val (_, rep22k) = SpectrogramAuthenticityAnalyzer.analyzeSamples(sig22k, 44_100, 16)
        assertTrue(
            "Corte esperado ~22 kHz, obtenido ${rep22k.effectiveCutoffHz}",
            rep22k.effectiveCutoffHz in 20_800.0..22_050.0
        )
        assertEquals(AuthenticityVerdict.AUTHENTIC_LOSSLESS_CD, rep22k.verdict)

        val sig40k = TestSignalFactory.bandLimitedSignal(16_384, 96_000, 40_000.0, stepHz = 250.0)
        val (_, rep40k) = SpectrogramAuthenticityAnalyzer.analyzeSamples(sig40k, 96_000, 24)
        assertTrue(
            "Corte esperado ~40 kHz, obtenido ${rep40k.effectiveCutoffHz}",
            rep40k.effectiveCutoffHz in 38_500.0..41_000.0
        )
        assertEquals(AuthenticityVerdict.AUTHENTIC_HIRES_100, rep40k.verdict)
        assertTrue(rep40k.ultrasonicEnergyRatioDb > -55.0)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina inspecciona un tono senoidal fuera de bin (spectral leakage) alternando entre
     * ventanas Hann y Blackman-Harris para comprobar menor fuga espectral en lóbulos laterales
     * y correcta normalización de pico cerca de 0 dBFS.
     *
     * Precondiciones:
     * Senoide unitaria centrada en bin (3000 Hz @ 48 kHz, FFT 4096) y senoide fuera de bin
     * (3005.86 Hz, bin 256.5).
     *
     * Acción:
     * Construir ventanas `HANN` y `BLACKMAN_HARRIS` y computar espectrogramas para ambas señales.
     *
     * Resultado esperado:
     * Las ventanas son simétricas, la senoide centrada alcanza pico cercano a 0 dBFS con ambas
     * ventanas y Blackman-Harris reduce significativamente los lóbulos laterales lejanos frente a Hann.
     */
    @Test
    fun valentinaComparesBlackmanHarrisVsHannWindowLeakageAndPeakAccuracy() {
        val sr = 48_000
        val fftSize = 4096
        val hannWin = FftEngine.buildWindow(fftSize, WindowFunction.HANN)
        val bhWin = FftEngine.buildWindow(fftSize, WindowFunction.BLACKMAN_HARRIS)

        assertEquals(fftSize, hannWin.size)
        assertEquals(fftSize, bhWin.size)
        assertTrue("Ventana Hann debe ser simétrica", abs(hannWin[123] - hannWin[fftSize - 1 - 123]) < 1e-12)
        assertTrue("Ventana BH debe ser simétrica", abs(bhWin[123] - bhWin[fftSize - 1 - 123]) < 1e-12)
        assertTrue("Extremo BH cercano a 0", bhWin[0] < 1e-4)

        val centeredSine = TestSignalFactory.sineWave(8192, sr, 3_000.0, 1.0)
        val specHannCentered = FftEngine.computeSpectrogram(centeredSine, sr, fftSize, 1024, WindowFunction.HANN)
        val specBhCentered = FftEngine.computeSpectrogram(centeredSine, sr, fftSize, 1024, WindowFunction.BLACKMAN_HARRIS)

        val peakHann = specHannCentered.averageSpectrumDb.maxOrNull() ?: -120f
        val peakBh = specBhCentered.averageSpectrumDb.maxOrNull() ?: -120f
        assertTrue("Pico Hann fuera de rango: $peakHann", peakHann in -1.5f..0.01f)
        assertTrue("Pico Blackman-Harris fuera de rango: $peakBh", peakBh in -1.5f..0.01f)

        val offBinFreq = 256.5 * sr / fftSize.toDouble()
        val offBinSine = TestSignalFactory.sineWave(8192, sr, offBinFreq, 1.0)
        val specHannOff = FftEngine.computeSpectrogram(offBinSine, sr, fftSize, 1024, WindowFunction.HANN)
        val specBhOff = FftEngine.computeSpectrogram(offBinSine, sr, fftSize, 1024, WindowFunction.BLACKMAN_HARRIS)

        val peakBin = specHannOff.binForFrequency(offBinFreq)
        val nearSidelobeBin = peakBin + 8 // ~94 Hz sobre el pico (8 bins)
        val nearHannDb = specHannOff.averageSpectrumDb[nearSidelobeBin]
        val nearBhDb = specBhOff.averageSpectrumDb[nearSidelobeBin]
        assertTrue(
            "Blackman-Harris ($nearBhDb dB) debe tener menor fuga espectral a +8 bins que Hann ($nearHannDb dB)",
            nearBhDb < nearHannDb - 20.0f
        )
        assertTrue("Lóbulos laterales Blackman-Harris a +8 bins deben caer <= -90 dBFS (fue $nearBhDb)", nearBhDb <= -90.0f)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina recibe supuestos archivos "FLAC 24-bit / 96 kHz" de un proveedor externo, pero
     * sospecha que son falsos Hi-Res reescalados desde CD (corte ~21.8 kHz) o desde MP3/AAC (16 kHz y 20 kHz).
     *
     * Precondiciones:
     * Tres señales en contenedor de 96 kHz / 24-bit con contenido truncado en 21.8 kHz, 20 kHz y 16 kHz.
     *
     * Acción:
     * Analizar cada archivo con `SpectrogramAuthenticityAnalyzer.analyzeSamples`.
     *
     * Resultado esperado:
     * El reescalado desde CD se marca como `SUSPECTED_UPSAMPLED_FAKE_HIRES` y los reescalados
     * desde cortes de 16 kHz / 20 kHz se marcan como `LOSSY_TRANSCODE_DETECTED` con alto `upsamplingArtifactScore`.
     */
    @Test
    fun valentinaDetectsFakeUpsampled96kHzFilesWith16k20kAndCdCutoffs() {
        val sr = 96_000
        val fakeFromCd = TestSignalFactory.bandLimitedSignal(16_384, sr, 21_800.0, stepHz = 200.0)
        val (_, repFakeCd) = SpectrogramAuthenticityAnalyzer.analyzeSamples(fakeFromCd, sr, 24)
        assertEquals(AuthenticityVerdict.SUSPECTED_UPSAMPLED_FAKE_HIRES, repFakeCd.verdict)
        assertTrue("upsamplingArtifactScore esperado >= 0.45", repFakeCd.upsamplingArtifactScore >= 0.45)
        assertTrue("ultrasonicEnergyRatioDb debe ser muy negativo", repFakeCd.ultrasonicEnergyRatioDb < -55.0)
        assertTrue(repFakeCd.authenticityScore in 40..70)

        val fakeFrom20k = TestSignalFactory.bandLimitedSignal(16_384, sr, 20_000.0, stepHz = 200.0)
        val (_, repFake20k) = SpectrogramAuthenticityAnalyzer.analyzeSamples(fakeFrom20k, sr, 24)
        assertEquals(AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED, repFake20k.verdict)
        assertTrue(repFake20k.upsamplingArtifactScore >= 0.45)

        val fakeFrom16k = TestSignalFactory.bandLimitedSignal(16_384, sr, 16_000.0, stepHz = 200.0)
        val (_, repFake16k) = SpectrogramAuthenticityAnalyzer.analyzeSamples(fakeFrom16k, sr, 24)
        assertEquals(AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED, repFake16k.verdict)
        assertTrue(repFake16k.upsamplingArtifactScore >= 0.70)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina evalúa cómo etiqueta el analizador forense cuatro perfiles lossy estándar
     * (128 kbps, 192 kbps, 256 kbps AAC/Opus y 320 kbps con caída gradual).
     *
     * Precondiciones:
     * Cuatro señales de 44.1/48 kHz simulando cortes brickwall en 16 kHz (128k), 18.2 kHz (192k),
     * 20 kHz (256k) y una caída gradual tipo pasa-bajos hasta 20.1 kHz (320k).
     *
     * Acción:
     * Analizar las cuatro señales con `SpectrogramAuthenticityAnalyzer.analyzeSamples`.
     *
     * Resultado esperado:
     * Los perfiles 128k, 192k, 256k y 320k deben ser clasificados como `LOSSY_TRANSCODE_DETECTED`
     * de forma coherente con su `estimatedSourceProfile`.
     */
    @Test
    fun valentinaAuditsLossyTranscodeProfiles128k192k256kAnd320k() {
        val sig128 = TestSignalFactory.bandLimitedSignal(16_384, 44_100, 16_000.0, stepHz = 200.0)
        val (_, rep128) = SpectrogramAuthenticityAnalyzer.analyzeSamples(sig128, 44_100, 16)
        assertEquals(AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED, rep128.verdict)
        assertTrue(rep128.estimatedSourceProfile.contains("128 kbps"))

        val sig192 = TestSignalFactory.bandLimitedSignal(16_384, 44_100, 18_200.0, stepHz = 200.0)
        val (_, rep192) = SpectrogramAuthenticityAnalyzer.analyzeSamples(sig192, 44_100, 16)
        assertEquals(AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED, rep192.verdict)
        assertTrue(rep192.estimatedSourceProfile.contains("192 kbps"))

        val sig256 = TestSignalFactory.bandLimitedSignal(16_384, 48_000, 20_000.0, stepHz = 200.0)
        val (_, rep256) = SpectrogramAuthenticityAnalyzer.analyzeSamples(sig256, 48_000, 16)
        assertEquals(AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED, rep256.verdict)
        assertTrue(rep256.estimatedSourceProfile.contains("256 kbps"))

        // Perfil 320 kbps con rolloff progresivo entre 18.8 kHz y 20.1 kHz (sharpness <= 22 dB/kHz)
        val sig320Soft = buildProgressiveRolloffSignal(
            sampleCount = 16_384,
            sampleRateHz = 44_100,
            flatUntilHz = 18_500.0,
            zeroAtHz = 20_100.0,
            stepHz = 150.0
        )
        val (_, rep320) = SpectrogramAuthenticityAnalyzer.analyzeSamples(sig320Soft, 44_100, 16)
        assertTrue(
            "Se esperaba perfil ~320 kbps o ~256 kbps, obtenido: ${rep320.estimatedSourceProfile} (cutoff=${rep320.effectiveCutoffHz}, sharpness=${rep320.shelfSharpnessDbPerKhz})",
            rep320.estimatedSourceProfile.contains("320 kbps") || rep320.estimatedSourceProfile.contains("256 kbps")
        )
        assertEquals(
            "Si estimatedSourceProfile identifica '${rep320.estimatedSourceProfile}' (corte ${rep320.effectiveCutoffHz} Hz), el veredicto no debe afirmar CD Lossless",
            AuthenticityVerdict.LOSSY_TRANSCODE_DETECTED,
            rep320.verdict
        )
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina compara en el espectrograma diferencial (`ΔdB`) contra una captura de YouTube Music
     * a igual frecuencia de muestreo: (1) su máster Hi-Res auténtico, (2) un rip de YTM, y
     * (3) una pista completamente distinta (mismatch).
     *
     * Precondiciones:
     * Espectrogramas a 96 kHz para máster Hi-Res (36 kHz), captura YTM (16 kHz), rip YTM (16 kHz)
     * y pista distinta con distribución espectral invertida en 200 Hz–16 kHz.
     *
     * Acción:
     * Llamar a `YouTubeMusicSpectrogramComparator.compareAgainstCaptured`.
     *
     * Resultado esperado:
     * Máster -> `VERIFIED_100_AUTHENTIC_LOSSLESS_OR_HIRES` con Δ>16k y Δ>20k > +10 dB;
     * Rip -> `SUSPECTED_YTM_RIP_OR_LOSSY_TRANSCODE`;
     * Pista distinta -> `DIFFERENT_MASTER_OR_TRACK_MISMATCH` con correlación < 0.72.
     */
    @Test
    fun valentinaVerifiesDifferentialSpectrogramHiResVsYtmRipAndMismatch() {
        val sr = 96_000
        val hiResMaster = FftEngine.computeSpectrogram(
            TestSignalFactory.bandLimitedSignal(16_384, sr, 36_000.0, stepHz = 250.0),
            sr, 4096, 1024
        )
        val ytmCaptured = FftEngine.computeSpectrogram(
            TestSignalFactory.bandLimitedSignal(16_384, sr, 16_000.0, stepHz = 250.0),
            sr, 4096, 1024
        )
        val ytmRipLocal = FftEngine.computeSpectrogram(
            TestSignalFactory.bandLimitedSignal(16_384, sr, 16_000.0, stepHz = 250.0),
            sr, 4096, 1024
        )
        // Pista distinta: solo armónicos en pares distintos y gran énfasis en 10-15 kHz vs sub-2 kHz
        val mismatchSignal = buildSparseHighBandSignal(16_384, sr, minHz = 8_500.0, maxHz = 15_500.0, stepHz = 375.0)
        val mismatchSpec = FftEngine.computeSpectrogram(mismatchSignal, sr, 4096, 1024)

        val cmpMaster = YouTubeMusicSpectrogramComparator.compareAgainstCaptured(hiResMaster, ytmCaptured)
        assertEquals(YtmComparisonVerdict.VERIFIED_100_AUTHENTIC_LOSSLESS_OR_HIRES, cmpMaster.verdict)
        assertTrue(cmpMaster.masterMatchCorrelation > 0.85)
        assertTrue(cmpMaster.excessEnergyAbove16kDb > 10.0)
        assertTrue(cmpMaster.excessEnergyAbove20kDb > 10.0)
        assertEquals(hiResMaster.frameCount * hiResMaster.binCount, cmpMaster.deltaMatrixDb.size)
        assertTrue(cmpMaster.deltaMatrixDb.all { it in -60f..60f })

        val cmpRip = YouTubeMusicSpectrogramComparator.compareAgainstCaptured(ytmRipLocal, ytmCaptured)
        assertEquals(YtmComparisonVerdict.SUSPECTED_YTM_RIP_OR_LOSSY_TRANSCODE, cmpRip.verdict)
        assertTrue(cmpRip.masterMatchCorrelation > 0.90)
        assertTrue(abs(cmpRip.excessEnergyAbove16kDb) < 1.0)

        val cmpMismatch = YouTubeMusicSpectrogramComparator.compareAgainstCaptured(mismatchSpec, ytmCaptured)
        assertEquals(YtmComparisonVerdict.DIFFERENT_MASTER_OR_TRACK_MISMATCH, cmpMismatch.verdict)
        assertTrue(cmpMismatch.masterMatchCorrelation < 0.72)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Flujo real de estudio: Valentina compara su máster local FLAC de **96 kHz** contra un stream
     * capturado de YouTube Music a **48 kHz** (frecuencia nativa de Opus 251 en YouTube Music)
     * perteneciente exactamente a la misma mezcla (idéntico contenido de 200 Hz a 16 kHz).
     *
     * Precondiciones:
     * `localSpec` generado a 96 kHz (contenido hasta 36 kHz, step 250 Hz) y `ytmSpec` generado
     * a 48 kHz con la misma señal base hasta 16 kHz (step 250 Hz), ambos con `fftSize = 4096`.
     *
     * Acción:
     * Invocar `YouTubeMusicSpectrogramComparator.compareAgainstCaptured(localSpec, ytmSpec)`.
     *
     * Resultado esperado:
     * El comparador debe alinear los espectros por frecuencia en Hz (no por índice crudo de bin),
     * detectar alta correlación sub-16 kHz (>= 0.72) y devolver `VERIFIED_100_AUTHENTIC_LOSSLESS_OR_HIRES`.
     */
    @Test
    fun valentinaCompares96kHzLocalMasterAgainst48kHzCapturedYouTubeMusicStream() {
        val localMaster96k = FftEngine.computeSpectrogram(
            TestSignalFactory.bandLimitedSignal(32_768, 96_000, 36_000.0, stepHz = 250.0),
            sampleRateHz = 96_000,
            fftSize = 4096,
            hopSize = 1024
        )
        val ytmStream48k = FftEngine.computeSpectrogram(
            TestSignalFactory.bandLimitedSignal(16_384, 48_000, 16_000.0, stepHz = 250.0),
            sampleRateHz = 48_000,
            fftSize = 4096,
            hopSize = 1024
        )

        val cmp = YouTubeMusicSpectrogramComparator.compareAgainstCaptured(localMaster96k, ytmStream48k)
        assertTrue(
            "La correlación sub-16 kHz entre 96 kHz local y 48 kHz YTM de la misma canción debe ser >= 0.72 (fue ${cmp.masterMatchCorrelation})",
            cmp.masterMatchCorrelation >= 0.72
        )
        assertEquals(
            "No debe confundir 96 kHz vs 48 kHz de la misma canción con un máster distinto",
            YtmComparisonVerdict.VERIFIED_100_AUTHENTIC_LOSSLESS_OR_HIRES,
            cmp.verdict
        )
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Trabajando sin conexión en el estudio, Valentina ejecuta la comparación contra los tres perfiles
     * offline de YouTube Music (`AAC 140 128k`, `Opus 251 160k`, `AAC 141 256k`).
     *
     * Precondiciones:
     * Máster Hi-Res 96 kHz (38 kHz) y un rip lossy 128k (15.5 kHz).
     *
     * Acción:
     * Evaluar `OfflineYouTubeMusicProfileProvider.synthesizeReferenceSpectrum` y
     * `YouTubeMusicSpectrogramComparator.compareAgainstOfflineProfile`.
     *
     * Resultado esperado:
     * El perfil offline preserva intacta la banda <= 14 kHz, atenúa progresivamente sobre el corte
     * del códec, clasifica el máster como `OFFLINE_PROFILE_ESTIMATE` con exceso > +20 dB en >20 kHz,
     * y señala el rip de 128k como `SUSPECTED_YTM_RIP_OR_LOSSY_TRANSCODE`.
     */
    @Test
    fun valentinaValidatesOfflineYouTubeMusicProfileComparison() {
        val sr = 96_000
        val hiResSpec = FftEngine.computeSpectrogram(
            TestSignalFactory.bandLimitedSignal(16_384, sr, 38_000.0, stepHz = 250.0),
            sr, 4096, 1024
        )
        val rip128Spec = FftEngine.computeSpectrogram(
            TestSignalFactory.bandLimitedSignal(16_384, sr, 15_500.0, stepHz = 250.0),
            sr, 4096, 1024
        )

        val synth140 = OfflineYouTubeMusicProfileProvider.synthesizeReferenceSpectrum(
            hiResSpec, YouTubeMusicStreamProfile.YTM_AAC_140_128K
        )
        val bin10k = hiResSpec.binForFrequency(10_000.0)
        val bin22k = hiResSpec.binForFrequency(22_000.0)
        assertEquals(hiResSpec.averageSpectrumDb[bin10k], synth140.averageSpectrumDb[bin10k], 1e-4f)
        assertTrue(synth140.averageSpectrumDb[bin22k] < hiResSpec.averageSpectrumDb[bin22k] - 50f)

        val cmp140 = YouTubeMusicSpectrogramComparator.compareAgainstOfflineProfile(
            hiResSpec, YouTubeMusicStreamProfile.YTM_AAC_140_128K
        )
        assertEquals(YtmComparisonVerdict.OFFLINE_PROFILE_ESTIMATE, cmp140.verdict)
        assertEquals(YouTubeMusicStreamProfile.YTM_AAC_140_128K, cmp140.referenceProfile)
        assertTrue(cmp140.excessEnergyAbove16kDb > 20.0)
        assertTrue(cmp140.excessEnergyAbove20kDb > 20.0)

        val cmp251 = YouTubeMusicSpectrogramComparator.compareAgainstOfflineProfile(
            hiResSpec, YouTubeMusicStreamProfile.YTM_OPUS_251_160K
        )
        assertEquals(YtmComparisonVerdict.OFFLINE_PROFILE_ESTIMATE, cmp251.verdict)
        assertTrue(cmp251.excessEnergyAbove20kDb > 20.0)

        val cmp256 = YouTubeMusicSpectrogramComparator.compareAgainstOfflineProfile(
            hiResSpec, YouTubeMusicStreamProfile.YTM_AAC_141_256K
        )
        assertEquals(YtmComparisonVerdict.OFFLINE_PROFILE_ESTIMATE, cmp256.verdict)
        assertTrue(cmp256.excessEnergyAbove20kDb > 20.0)

        val cmpRip = YouTubeMusicSpectrogramComparator.compareAgainstOfflineProfile(
            rip128Spec, YouTubeMusicStreamProfile.YTM_AAC_141_256K
        )
        assertEquals(YtmComparisonVerdict.SUSPECTED_YTM_RIP_OR_LOSSY_TRANSCODE, cmpRip.verdict)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina prueba el parser JSON offline de respuestas de búsqueda de YouTube Data API v3
     * (`HttpYouTubeMusicClient.parseSearchResponseJson`) incluyendo miniaturas de fallback,
     * caracteres Unicode escapados, resultados sin `videoId` y JSON inválido.
     *
     * Precondiciones:
     * Cadenas JSON sintéticas imitando respuestas reales de YouTube Data API v3.
     *
     * Acción:
     * Invocar `HttpYouTubeMusicClient().parseSearchResponseJson`.
     *
     * Resultado esperado:
     * Extrae `videoId`, `title` y `artist` correctamente, usa `high.url` o cae a `default.url`,
     * omite ítems de playlist/canal sin `videoId`, y rechaza JSON malformado.
     */
    @Test
    fun valentinaParsesYouTubeSearchResponseJsonWithFallbacksAndEdgeCases() {
        val client = HttpYouTubeMusicClient()
        val payload = """
            {
              "kind": "youtube#searchListResponse",
              "items": [
                {
                  "id": { "kind": "youtube#video", "videoId": "vid_hi_01" },
                  "snippet": {
                    "title": "Daft Punk \u2014 \"Contact\" (Master)",
                    "channelTitle": "Daft Punk - Topic",
                    "thumbnails": {
                      "default": { "url": "https://img.example/def1.jpg" },
                      "high": { "url": "https://img.example/high1.jpg" }
                    }
                  }
                },
                {
                  "id": { "kind": "youtube#video", "videoId": "vid_def_02" },
                  "snippet": {
                    "title": "Andes Analog",
                    "channelTitle": "Valentina Studio",
                    "thumbnails": {
                      "default": { "url": "https://img.example/def2.jpg" }
                    }
                  }
                },
                {
                  "id": { "kind": "youtube#playlist", "playlistId": "PL_999" },
                  "snippet": {
                    "title": "Playlist sin videoId",
                    "channelTitle": "Ignorar"
                  }
                },
                {
                  "id": { "kind": "youtube#video", "videoId": "   " },
                  "snippet": {
                    "title": "Blank ID",
                    "channelTitle": "Ignorar"
                  }
                },
                {
                  "id": { "kind": "youtube#video", "videoId": "vid_no_thumb_03" },
                  "snippet": {
                    "title": "Sin Miniatura",
                    "channelTitle": "Indie Lab"
                  }
                }
              ]
            }
        """.trimIndent()

        val tracks = client.parseSearchResponseJson(payload)
        assertEquals(3, tracks.size)

        assertEquals("vid_hi_01", tracks[0].videoId)
        assertEquals("Daft Punk — \"Contact\" (Master)", tracks[0].title)
        assertEquals("Daft Punk - Topic", tracks[0].artist)
        assertEquals("https://img.example/high1.jpg", tracks[0].thumbnailUrl)

        assertEquals("vid_def_02", tracks[1].videoId)
        assertEquals("https://img.example/def2.jpg", tracks[1].thumbnailUrl)

        assertEquals("vid_no_thumb_03", tracks[2].videoId)
        assertNull(tracks[2].thumbnailUrl)

        assertTrue(client.parseSearchResponseJson("""{"items": []}""").isEmpty())
        assertTrue(client.parseSearchResponseJson("{}").isEmpty())

        var failedOnArray = false
        try {
            client.parseSearchResponseJson("[]")
        } catch (_: IllegalArgumentException) {
            failedOnArray = true
        }
        assertTrue("Se esperaba IllegalArgumentException si la raíz JSON no es objeto", failedOnArray)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina protege material inédito en su equipo: verifica que `localOnlyMode = true`
     * sea el valor predeterminado y bloquee cualquier intento de consulta remota aunque
     * exista una clave API configurada.
     *
     * Precondiciones:
     * Instancia de `HttpYouTubeMusicClient` y configuraciones con `localOnlyMode = true`
     * (con y sin API key) y `localOnlyMode = false` con API key en blanco.
     *
     * Acción:
     * Llamar a `searchTrack`.
     *
     * Resultado esperado:
     * Lanza `LocalModeBlockedException` (`SecurityException`) inmediatamente cuando `localOnlyMode = true`,
     * y `IllegalStateException` si `localOnlyMode = false` pero falta la API key.
     */
    @Test
    fun valentinaEnforcesStrictNetworkBlockingWhenLocalOnlyModeIsTrue() {
        val defaultCfg = YouTubeMusicConfig()
        assertTrue("localOnlyMode debe ser true por defecto", defaultCfg.localOnlyMode)

        val client = HttpYouTubeMusicClient()

        var blockedDefault = false
        try {
            client.searchTrack("Unreleased Master", defaultCfg)
        } catch (ex: LocalModeBlockedException) {
            val secEx: SecurityException = ex
            blockedDefault = secEx.message?.isNotBlank() == true
        }
        assertTrue("Debe lanzar LocalModeBlockedException en configuración por defecto", blockedDefault)

        var blockedEvenWithKey = false
        try {
            client.searchTrack(
                "Unreleased Master",
                YouTubeMusicConfig(localOnlyMode = true, youtubeApiKey = "AIzaTestKeyShouldNotBypass")
            )
        } catch (_: LocalModeBlockedException) {
            blockedEvenWithKey = true
        }
        assertTrue("No debe permitir llamadas de red si localOnlyMode=true aunque haya API key", blockedEvenWithKey)

        var missingKeyRejected = false
        try {
            client.searchTrack("Test", YouTubeMusicConfig(localOnlyMode = false, youtubeApiKey = "   "))
        } catch (_: IllegalStateException) {
            missingKeyRejected = true
        }
        assertTrue("Debe exigir API key no vacía cuando localOnlyMode=false", missingKeyRejected)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina abre accidentalmente un stem vacío o en silencio digital / ruido de dither < -95 dBFS
     * y comprueba que el analizador no emita falsos veredictos de pérdida ni de Hi-Res.
     *
     * Precondiciones:
     * Arreglo vacío (`FloatArray(0)`), silencio absoluto (`FloatArray(8192)`) y señal de ruido
     * extremadamente bajo (-105 dBFS).
     *
     * Acción:
     * Ejecutar `FftEngine.computeSpectrogram` y `SpectrogramAuthenticityAnalyzer.analyze`.
     *
     * Resultado esperado:
     * Retorna `AuthenticityVerdict.INSUFFICIENT_SIGNAL` con `authenticityScore == 0`.
     */
    @Test
    fun valentinaVerifiesSilenceAndEmptyBufferReturnInsufficientSignal() {
        val emptySpec = FftEngine.computeSpectrogram(FloatArray(0), 96_000, 4096, 1024)
        assertEquals(0, emptySpec.frameCount)
        val emptyRep = SpectrogramAuthenticityAnalyzer.analyze(emptySpec, 24)
        assertEquals(AuthenticityVerdict.INSUFFICIENT_SIGNAL, emptyRep.verdict)
        assertEquals(0, emptyRep.authenticityScore)

        val silence = FloatArray(8192) { 0f }
        val (_, silenceRep) = SpectrogramAuthenticityAnalyzer.analyzeSamples(silence, 96_000, 24)
        assertEquals(AuthenticityVerdict.INSUFFICIENT_SIGNAL, silenceRep.verdict)
        assertEquals("Silencio", silenceRep.estimatedSourceProfile)

        val ultraQuiet = TestSignalFactory.sineWave(8192, 48_000, 1_000.0, amplitude = 1e-5) // ~ -100 dBFS
        val (_, quietRep) = SpectrogramAuthenticityAnalyzer.analyzeSamples(ultraQuiet, 48_000, 24)
        assertEquals(AuthenticityVerdict.INSUFFICIENT_SIGNAL, quietRep.verdict)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina procesa transientes cortos (menores a `fftSize`) y verifica las guardas de
     * `FftEngine` para tamaños FFT no potencia de 2 y arreglos incompatibles.
     *
     * Precondiciones:
     * Buffer corto de 1000 muestras (< 4096), llamada con `fftSize = 3000` (no potencia de 2)
     * y llamada directa a `fftInPlace` con tamaño inválido.
     *
     * Acción:
     * Ejecutar `computeSpectrogram` y `fftInPlace`.
     *
     * Resultado esperado:
     * El buffer corto produce 1 frame con zero-padding manteniendo el pico correcto, `fftSize = 3000`
     * cae de forma segura a 2048, y `fftInPlace` valida potencias de 2 e igualdad de longitudes.
     */
    @Test
    fun valentinaValidatesFftEdgeCasesZeroPaddingAndGuards() {
        val shortSine = TestSignalFactory.sineWave(1000, 48_000, 1_500.0, 0.8)
        val shortSpec = FftEngine.computeSpectrogram(shortSine, 48_000, fftSize = 4096, hopSize = 1024)
        assertEquals(1, shortSpec.frameCount)
        assertEquals(2049, shortSpec.binCount)

        val fallbackSpec = FftEngine.computeSpectrogram(shortSine, 48_000, fftSize = 3000, hopSize = 512)
        assertEquals(2048, fallbackSpec.fftSize)
        assertEquals(1025, fallbackSpec.binCount)

        var badSize = false
        try {
            FftEngine.fftInPlace(DoubleArray(1000), DoubleArray(1000))
        } catch (_: IllegalArgumentException) {
            badSize = true
        }
        assertTrue(badSize)

        var mismatchedLen = false
        try {
            FftEngine.fftInPlace(DoubleArray(1024), DoubleArray(512))
        } catch (_: IllegalArgumentException) {
            mismatchedLen = true
        }
        assertTrue(mismatchedLen)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina exporta un máster WAV de 24-bit / 96 kHz desde su DAW con armónicos hasta 38 kHz
     * y comprueba la cadena completa: codificación WAV 24-bit -> `AudioHeaderParser` -> STFT ->
     * `SpectrogramAuthenticityAnalyzer`.
     *
     * Precondiciones:
     * Señal sintética multi-tono hasta 38 kHz empaquetada en WAV PCM 24-bit mono.
     *
     * Acción:
     * Parsear los bytes WAV con `extractWavMonoSamples = true` y analizar las muestras extraídas.
     *
     * Resultado esperado:
     * `AudioHeaderParser` extrae las 16384 muestras 24-bit sin recortar ultrasónicos y el
     * analizador certifica `AUTHENTIC_HIRES_100` con corte > 36 kHz.
     */
    @Test
    fun valentinaVerifies24BitWavRoundTripPreservesUltrasonicHiResAuthenticity() {
        val sr = 96_000
        val signal = TestSignalFactory.bandLimitedSignal(16_384, sr, 38_000.0, stepHz = 250.0)
        val wavBytes = TestSignalFactory.buildWavBytes(sr, channels = 1, bitDepth = 24, samplesInterleaved = signal)

        val parsed = AudioHeaderParser.parse(wavBytes, extractWavMonoSamples = true)
        assertTrue(parsed is AudioParseResult.Success)
        val header = (parsed as AudioParseResult.Success).header
        assertEquals(AudioFormatCodec.WAV, header.codec)
        assertEquals(sr, header.sampleRateHz)
        assertEquals(24, header.bitDepth)
        assertEquals(16_384, header.pcmSamplesMono.size)

        val (_, report) = SpectrogramAuthenticityAnalyzer.analyzeSamples(header.pcmSamplesMono, header.sampleRateHz, header.bitDepth)
        assertEquals(AuthenticityVerdict.AUTHENTIC_HIRES_100, report.verdict)
        assertTrue("Corte ultrasónico esperado > 36 kHz, obtenido ${report.effectiveCutoffHz}", report.effectiveCutoffHz > 36_000.0)
        assertTrue(report.authenticityScore >= 95)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina comprueba que la clasificación de `HiResTier` en `AudioModels` y el formato de
     * insignias diferencien correctamente archivos FLAC/ALAC de estudio frente a codecs lossy
     * incluso si estos declaran 48 kHz.
     *
     * Precondiciones:
     * Instancias de `AudioTrack` en FLAC 44.1/16, FLAC 48/24, ALAC 96/24, FLAC 192/24 y OPUS 48/16.
     *
     * Acción:
     * Consultar `hiResTier`, `isHiRes` y `formatBadge`.
     *
     * Resultado esperado:
     * Solo los formatos lossless >= 48k/24bit o >= 88.2k son Hi-Res, y OPUS siempre es `STANDARD_LOSSY`.
     */
    @Test
    fun valentinaVerifiesHiResTierClassificationAndLossyExclusion() {
        val cdFlac = trackWith(AudioFormatCodec.FLAC, 44_100, 16)
        assertEquals(HiResTier.CD_LOSSLESS, cdFlac.hiResTier)
        assertTrue(!cdFlac.isHiRes)

        val studio48 = trackWith(AudioFormatCodec.FLAC, 48_000, 24)
        assertEquals(HiResTier.HI_RES_STUDIO, studio48.hiResTier)
        assertTrue(studio48.isHiRes)

        val studio96 = trackWith(AudioFormatCodec.ALAC, 96_000, 24)
        assertEquals(HiResTier.HI_RES_STUDIO, studio96.hiResTier)
        assertTrue(studio96.isHiRes)

        val ultra192 = trackWith(AudioFormatCodec.FLAC, 192_000, 24)
        assertEquals(HiResTier.HI_RES_ULTRA, ultra192.hiResTier)
        assertTrue(ultra192.isHiRes)
        assertEquals("FLAC · 24-bit / 192.0 kHz", ultra192.formatBadge)

        val opus48 = trackWith(AudioFormatCodec.OPUS, 48_000, 16)
        assertEquals(HiResTier.STANDARD_LOSSY, opus48.hiResTier)
        assertTrue(!opus48.isHiRes)
        assertNotEquals(HiResTier.HI_RES_STUDIO, opus48.hiResTier)
    }

    /**
     * Escenario (Valentina, 25 años, productora musical):
     * Valentina inspecciona el mapa diferencial bin-por-bin (`deltaSpectrumDb`) y cuadro-por-cuadro
     * (`deltaMatrixDb`) en la interfaz visual del espectrograma para confirmar que por debajo de 15 kHz
     * la diferencia respecto al perfil YTM sea nula (~0 dB) y por encima de 22 kHz sea fuertemente positiva.
     *
     * Precondiciones:
     * Máster Hi-Res a 96 kHz (contenido hasta 36 kHz) comparado en modo offline contra `YTM_OPUS_251_160K`.
     *
     * Acción:
     * Ejecutar `compareAgainstOfflineProfile` y muestrear bins en 5 kHz, 12 kHz y 25 kHz.
     *
     * Resultado esperado:
     * `deltaSpectrumDb` es ~0 dB en 5 kHz y 12 kHz, > +40 dB en 25 kHz, y `deltaMatrixDb` coincide
     * exactamente con el primer cuadro acotado a `[-60, 60]` dB.
     */
    @Test
    fun valentinaVerifiesDeltaSpectrumAndMatrixValuesAcrossBands() {
        val sr = 96_000
        val localSpec = FftEngine.computeSpectrogram(
            TestSignalFactory.bandLimitedSignal(16_384, sr, 36_000.0, stepHz = 250.0),
            sr, 4096, 1024
        )
        val report = YouTubeMusicSpectrogramComparator.compareAgainstOfflineProfile(
            localSpec, YouTubeMusicStreamProfile.YTM_OPUS_251_160K
        )

        val bin5k = localSpec.binForFrequency(5_000.0)
        val bin12k = localSpec.binForFrequency(12_000.0)
        val bin25k = localSpec.binForFrequency(25_000.0)

        assertEquals(0f, report.deltaSpectrumDb[bin5k], 1e-4f)
        assertEquals(0f, report.deltaSpectrumDb[bin12k], 1e-4f)
        assertTrue(
            "Delta esperado > +40 dB en 25 kHz, obtenido ${report.deltaSpectrumDb[bin25k]}",
            report.deltaSpectrumDb[bin25k] > 40f
        )
        assertEquals(localSpec.frameCount * localSpec.binCount, report.deltaMatrixDb.size)
        assertTrue(report.deltaMatrixDb[bin25k] > 40f)
        assertTrue(report.deltaMatrixDb.all { it in -60f..60f })
    }

    private fun trackWith(codec: AudioFormatCodec, sr: Int, bits: Int): AudioTrack = AudioTrack(
        id = "id_${codec.name}_$sr",
        title = "Studio Reference",
        artist = "Valentina",
        album = "Mastering QA",
        folderPath = "/Music/Master",
        filePath = "/Music/Master/ref.${codec.extension}",
        codec = codec,
        sampleRateHz = sr,
        bitDepth = bits,
        channels = 2,
        bitrateKbps = if (codec.isLossless) 4608 else 160,
        durationMs = 210_000L
    )

    private fun buildProgressiveRolloffSignal(
        sampleCount: Int,
        sampleRateHz: Int,
        flatUntilHz: Double,
        zeroAtHz: Double,
        stepHz: Double
    ): FloatArray {
        val out = FloatArray(sampleCount)
        val freqs = ArrayList<Pair<Double, Double>>()
        var f = 200.0
        while (f <= zeroAtHz) {
            val weight = when {
                f <= flatUntilHz -> 1.0
                else -> {
                    val t = ((f - flatUntilHz) / (zeroAtHz - flatUntilHz)).coerceIn(0.0, 1.0)
                    // Pendiente suave ~15-18 dB/kHz (10^(-0.85 * t))
                    Math.pow(10.0, -1.5 * t)
                }
            }
            freqs.add(f to weight)
            f += stepHz
        }
        val baseAmp = 0.7 / sqrt(freqs.size.toDouble())
        for ((idx, pair) in freqs.withIndex()) {
            val (freq, weight) = pair
            val amp = baseAmp * weight
            val phase = idx * 0.91
            for (i in 0 until sampleCount) {
                out[i] += (amp * sin(2.0 * PI * freq * i / sampleRateHz + phase)).toFloat()
            }
        }
        return out
    }

    private fun buildSparseHighBandSignal(
        sampleCount: Int,
        sampleRateHz: Int,
        minHz: Double,
        maxHz: Double,
        stepHz: Double
    ): FloatArray {
        val out = FloatArray(sampleCount)
        val freqs = ArrayList<Double>()
        var f = minHz
        while (f <= maxHz) {
            freqs.add(f)
            f += stepHz
        }
        val amp = 0.65 / sqrt(freqs.size.toDouble().coerceAtLeast(1.0))
        for ((idx, freq) in freqs.withIndex()) {
            val phase = idx * 0.77
            for (i in 0 until sampleCount) {
                out[i] += (amp * sin(2.0 * PI * freq * i / sampleRateHz + phase)).toFloat()
            }
        }
        return out
    }
}
