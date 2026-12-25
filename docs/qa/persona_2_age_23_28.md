# Reporte de QA — Persona Helium 2 (`N6_HELIUM_2`): Valentina (25 años)

**Proyecto:** SonoraOboe (`/home/antigravity/oboe-hires-player`)  
**Rol / Persona:** Valentina, 25 años (rango 23–28 años) — Productora musical, ingeniería de mastering, verificación de espectrogramas y comparación contra YouTube Music  
**Archivo de pruebas:** `app/src/test/kotlin/org/hiresplayer/qa/Persona23to28YtMusicSpectrogramTest.kt`  
**Directorio aislado de compilación:** `build/test-run/helium-2`  
**Estado de ejecución:** `failed` (**13 pruebas aprobadas / 1 prueba fallida** por defecto real de producción en `YouTubeMusicSpectrogramComparator`)

---

## 1. Contexto de la Persona y Objetivos de QA

Valentina trabaja en producción musical y mastering digital. Utiliza SonoraOboe como herramienta local-first para auditar si los archivos Hi-Res (FLAC/ALAC/WAV de 48–192 kHz / 24-bit) que recibe de colaboradores o distribuidores son auténticos o si fueron reescalados desde CD (44.1 kHz) o desde transcodificaciones con pérdida (MP3/AAC/Opus), además de contrastar sus mezclas frente a streams de YouTube Music sin filtrar maquetas inéditas hacia la red.

Las áreas obligatorias cubiertas en esta suite fueron:
1. Detección de corte espectral (cutoff) FFT/STFT en señales de **16 kHz, 20 kHz, 22.05 kHz y 40 kHz** (44.1 kHz / 48 kHz / 96 kHz).
2. Ventaneo **Blackman-Harris vs Hann** (exactitud de pico cercano a 0 dBFS, simetría y supresión de lóbulos laterales / fuga espectral).
3. Detección de **falso Hi-Res reescalado** (contenedores de 96 kHz con contenido cortado a 21.8 kHz, 20 kHz o 16 kHz).
4. Perfiles de **transcodificación con pérdida** (128 kbps, 192 kbps, 256 kbps AAC/Opus y 320 kbps).
5. **Espectrograma diferencial (`ΔdB`)** contra YouTube Music: máster Hi-Res auténtico vs rip de YTM vs pista distinta (mismatched), incluyendo comparación realista multi-frecuencia de muestreo (96 kHz local vs 48 kHz YTM).
6. Modo de **perfil offline** de YouTube Music (`YTM_AAC_140_128K`, `YTM_OPUS_251_160K`, `YTM_AAC_141_256K`).
7. **Parseo JSON** de respuestas de búsqueda (`HttpYouTubeMusicClient.parseSearchResponseJson`).
8. **Bloqueo estricto de red** cuando `localOnlyMode = true`.

---

## 2. Entorno y Comando de Ejecución Aislada

- **Compilador:** `K2JVMCompiler` (Kotlin 1.9.22, target JVM 17, `-no-stdlib`, modo 100% offline sin red ni NDK)
- **Framework de pruebas:** JUnit 4.13.2 (`org.junit.runner.JUnitCore`)
- **Clases base precompiladas:** `build/offline/core_classes`
- **Clases de prueba aisladas:** `build/test-run/helium-2/classes`

```bash
mkdir -p build/test-run/helium-2/classes
java -cp "/usr/share/gradle/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -jvm-target 17 \
  -cp "build/offline/core_classes:/usr/share/gradle/lib/kotlin-stdlib-1.9.22.jar:/usr/share/gradle/lib/kotlin-reflect-1.9.22.jar:/usr/share/gradle/lib/junit-4.13.2.jar:/usr/share/gradle/lib/hamcrest-core-1.3.jar" \
  -d build/test-run/helium-2/classes \
  app/src/test/kotlin/org/hiresplayer/core/TestSignalFactory.kt \
  app/src/test/kotlin/org/hiresplayer/qa/Persona23to28YtMusicSpectrogramTest.kt
java -cp "build/test-run/helium-2/classes:build/offline/core_classes:/usr/share/gradle/lib/kotlin-stdlib-1.9.22.jar:/usr/share/gradle/lib/kotlin-reflect-1.9.22.jar:/usr/share/gradle/lib/junit-4.13.2.jar:/usr/share/gradle/lib/hamcrest-core-1.3.jar" \
  -Dsonora.project.root=/home/antigravity/oboe-hires-player \
  org.junit.runner.JUnitCore org.hiresplayer.qa.Persona23to28YtMusicSpectrogramTest
```

### Salida exacta de ejecución

```text
JUnit version 4.13.2
..........E....
Time: 2.035
There was 1 failure:
1) valentinaCompares96kHzLocalMasterAgainst48kHzCapturedYouTubeMusicStream(org.hiresplayer.qa.Persona23to28YtMusicSpectrogramTest)
java.lang.AssertionError: La correlación sub-16 kHz entre 96 kHz local y 48 kHz YTM de la misma canción debe ser >= 0.72 (fue 0.07405745315849327)
	at org.junit.Assert.fail(Assert.java:89)
	at org.junit.Assert.assertTrue(Assert.java:42)
	at org.hiresplayer.qa.Persona23to28YtMusicSpectrogramTest.valentinaCompares96kHzLocalMasterAgainst48kHzCapturedYouTubeMusicStream(Persona23to28YtMusicSpectrogramTest.kt:322)

FAILURES!!!
Tests run: 14,  Failures: 1
```

---

## 3. Matriz de Casos de Prueba (`14` casos `@Test`)

| # | Método `@Test` | Área de enfoque | Aserciones clave | Resultado |
|---|---|---|---|---|
| 1 | `valentinaDetectsSpectralCutoffsAcross16k20k22kAnd40k` | Cortes FFT/STFT (16k, 20k, 22.05k, 40k) | `effectiveCutoffHz` en rango para 16 kHz (44.1k), 20 kHz (48k), 22 kHz (44.1k) y 40 kHz (96k); `ultrasonicEnergyRatioDb > -55 dB` en 96k. | **PASS** |
| 2 | `valentinaComparesBlackmanHarrisVsHannWindowLeakageAndPeakAccuracy` | Blackman-Harris vs Hann | Simetría exacta de ventana, pico de senoide centrada en `[-1.5, 0.01]` dBFS, y fuga lateral en `+8 bins` (~94 Hz sobre pico fuera de bin 3005.86 Hz) `> 20 dB` menor con Blackman-Harris (`<= -90 dBFS`). | **PASS** |
| 3 | `valentinaDetectsFakeUpsampled96kHzFilesWith16k20kAndCdCutoffs` | Falso Hi-Res (96 kHz upsampled) | 96 kHz cortado a 21.8 kHz → `SUSPECTED_UPSAMPLED_FAKE_HIRES`; 96 kHz cortado a 20 kHz / 16 kHz → `LOSSY_TRANSCODE_DETECTED` con `upsamplingArtifactScore >= 0.45 / 0.70`. | **PASS** |
| 4 | `valentinaAuditsLossyTranscodeProfiles128k192k256kAnd320k` | Perfiles lossy (128k, 192k, 256k, 320k) | Clasificación correcta de `LOSSY_TRANSCODE_DETECTED` y `estimatedSourceProfile` acorde para 128k (~16 kHz), 192k (~18.2 kHz), 256k (~20 kHz) y 320k (rolloff hasta 20.1 kHz). | **PASS** |
| 5 | `valentinaVerifiesDifferentialSpectrogramHiResVsYtmRipAndMismatch` | Espectrograma diferencial (mismo SR) | Máster 36k vs YTM 16k → `VERIFIED_100_AUTHENTIC_LOSSLESS_OR_HIRES` (`r > 0.85`, Δ>16k y Δ>20k > +10 dB); rip 16k → `SUSPECTED_YTM_RIP_OR_LOSSY_TRANSCODE`; pista distinta → `DIFFERENT_MASTER_OR_TRACK_MISMATCH` (`r < 0.72`). | **PASS** |
| 6 | `valentinaCompares96kHzLocalMasterAgainst48kHzCapturedYouTubeMusicStream` | Espectrograma diferencial real (96 kHz local vs 48 kHz YTM) | Se esperaba `masterMatchCorrelation >= 0.72` y `VERIFIED_100_AUTHENTIC_LOSSLESS_OR_HIRES` para la misma mezcla. Obtuvo `r = 0.074` y veredicto erróneo. | **FAIL (BUG)** |
| 7 | `valentinaValidatesOfflineYouTubeMusicProfileComparison` | Perfil offline de YouTube Music | `synthesizeReferenceSpectrum` mantiene banda 10 kHz intacta y atenúa > 50 dB en 22 kHz; los 3 perfiles (`140`, `251`, `141`) marcan `OFFLINE_PROFILE_ESTIMATE` en máster y `SUSPECTED_YTM_RIP_OR_LOSSY_TRANSCODE` en rip 128k. | **PASS** |
| 8 | `valentinaParsesYouTubeSearchResponseJsonWithFallbacksAndEdgeCases` | Parser JSON de búsqueda YTM | Extracción de `videoId`, título con escapes `\u2014` y `\"`, fallback `thumbnails.high` → `default` → `null`, omisión de playlists/IDs en blanco y rechazo de raíz no-objeto (`[]`). | **PASS** |
| 9 | `valentinaEnforcesStrictNetworkBlockingWhenLocalOnlyModeIsTrue` | Bloqueo estricto `localOnlyMode = true` | `YouTubeMusicConfig().localOnlyMode == true` por defecto; lanza `LocalModeBlockedException` (`SecurityException`) incluso con `youtubeApiKey` no vacía; exige API key si `localOnlyMode = false`. | **PASS** |
| 10 | `valentinaVerifiesSilenceAndEmptyBufferReturnInsufficientSignal` | Silencio, buffers vacíos y dither bajo | Arreglo vacío, silencio absoluto y tono a -100 dBFS retornan `INSUFFICIENT_SIGNAL` con `authenticityScore == 0`. | **PASS** |
| 11 | `valentinaValidatesFftEdgeCasesZeroPaddingAndGuards` | Guardas FFT y zero-padding | Buffer < `fftSize` produce 1 frame con zero-padding; `fftSize = 3000` cae a 2048; `fftInPlace` rechaza tamaños no potencia de 2 y longitudes distintas. | **PASS** |
| 12 | `valentinaVerifies24BitWavRoundTripPreservesUltrasonicHiResAuthenticity` | Cadena WAV 24-bit/96kHz → STFT | Codificación y decodificación WAV PCM 24-bit/96 kHz mediante `TestSignalFactory` + `AudioHeaderParser` conserva energía hasta 38 kHz y obtiene `AUTHENTIC_HIRES_100`. | **PASS** |
| 13 | `valentinaVerifiesHiResTierClassificationAndLossyExclusion` | Clasificación `AudioModels` / `HiResTier` | FLAC/ALAC 44.1/16 (`CD_LOSSLESS`), 48/24 y 96/24 (`HI_RES_STUDIO`), 192/24 (`HI_RES_ULTRA`), OPUS 48/16 (`STANDARD_LOSSY`). | **PASS** |
| 14 | `valentinaVerifiesDeltaSpectrumAndMatrixValuesAcrossBands` | Mapa `deltaSpectrumDb` y `deltaMatrixDb` | ΔdB ≈ 0 dB en 5 kHz y 12 kHz, > +40 dB en 25 kHz, dimensiones `frameCount * binCount` y acotación estricta en `[-60, 60]` dB. | **PASS** |

---

## 4. Defectos Encontrados

### DEF-01 (Severidad Alta — Bloqueante): Desalineación de ejes de frecuencia al comparar espectrogramas con distinto `sampleRateHz` en `YouTubeMusicSpectrogramComparator`

- **Archivo:** `app/src/main/kotlin/org/hiresplayer/core/ytmusic/YouTubeMusicIntegration.kt`
- **Líneas:** `252–284` (`YouTubeMusicSpectrogramComparator.compareInternal`)
- **Prueba de reproducción:** `Persona23to28YtMusicSpectrogramTest.valentinaCompares96kHzLocalMasterAgainst48kHzCapturedYouTubeMusicStream`
- **Comportamiento esperado:**
  Al comparar un máster Hi-Res local (p. ej. `96 kHz`, `fftSize = 4096`, `hzPerBin = 23.4375 Hz`) frente a una captura real de YouTube Music (que transmite nativamente a `48 kHz` en Opus 251 o `44.1 kHz` en AAC, `hzPerBin = 11.71875 Hz`) de la **misma mezcla**, el comparador debe alinear ambos espectros por frecuencia física en Hz (`freqHz`) antes de calcular `deltaAvg`, `deltaMatrix`, `pearsonCorrelation`, `excessEnergyAbove16kDb` y `excessEnergyAbove20kDb`. La correlación sub-16 kHz esperada es `>= 0.72` y el veredicto debe ser `VERIFIED_100_AUTHENTIC_LOSSLESS_OR_HIRES`.
- **Comportamiento actual:**
  `compareInternal` resta e indexa directamente por índice crudo de bin `b` (`localAvg[b] - ytmAvg[b]` en línea 263, `localSpec.magnitudesDb[... + b] - ytmSpec.magnitudesDb[... + b]` en líneas 270–272) y pasa ambos arreglos con un único `localSpec.sampleRateHz` a `FftEngine.pearsonCorrelation` (línea 276–278). Como resultado, compara `local` en `[200 Hz, 16 kHz]` contra `ytm` en `[100 Hz, 8 kHz]`, produciendo una correlación espuria de **`0.07405745315849327`** y devolviendo falsamente `DIFFERENT_MASTER_OR_TRACK_MISMATCH`. Además, `excessEnergyAbove20kDb` termina restando la banda de 20–32 kHz del archivo local contra la banda de 10–16 kHz del stream de YouTube Music.

---

## 5. Observaciones de Borde y Recomendaciones UX / Producto

1. **Inconsistencia menor entre `upsamplingArtifactScore` / `estimatedSourceProfile` y `verdict` en `SpectrogramAuthenticityAnalyzer.kt`:**
   - **Líneas 89 y 106–147:** Un archivo de `96 kHz` con ruido ultrasónico muy tenue (`ultraRatioDb <= -65.0`, por lo que `upsamplingArtifactScore = 0.85`) pero con algún pico menor por encima de `22_500 Hz` cae en el `else` final y recibe `AUTHENTIC_LOSSLESS_CD` (puntaje `88`) en lugar de `SUSPECTED_UPSAMPLED_FAKE_HIRES`.
   - **Líneas 132–147 y 255:** En contenedores `<= 48 kHz`, un corte suave entre `19_600 Hz` y `20_600 Hz` con `sharpness <= 22.0 dB/kHz` recibe `estimatedSourceProfile = "Lossy ~320 kbps CBR/V0 o filtro pasa-bajos"` mientras el veredicto reporta `AUTHENTIC_LOSSLESS_CD` ("sin signos de corte lossy"). Se recomienda unificar ambos criterios o introducir un veredicto intermedio claro (`POSSIBLE_320K_OR_SOFT_LPF`).
2. **Comparación offline frente a rips de 256 kbps (`YouTubeMusicIntegration.kt`, líneas 286–311):**
   - `compareAgainstOfflineProfile` solo detecta rips si `upperDeficitVsMid` (en `16.5–20 kHz`) supera `45 dB`. Un rip AAC 256k / Opus 251 (corte ~20 kHz) conserva energía en `16.5–20 kHz` y obtiene `OFFLINE_PROFILE_ESTIMATE` en lugar de advertir ausencia total de contenido > 20.5 kHz en contenedores `>= 88.2 kHz`.
3. **UX de ventana espectral para productoras:**
   - Exponer explícitamente en la UI el selector entre **Blackman-Harris** (recomendada por defecto para detectar falsos Hi-Res y artefactos sutiles sin fuga espectral lateral) y **Hann** (mayor resolución temporal para transientes), mostrando la resolución efectiva en Hz/bin (`sampleRateHz / fftSize`).
