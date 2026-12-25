# Reporte de QA — Persona Helium 3 (`N6_HELIUM_3`): Diego, 31 años (Rango 29–34 años)

**Proyecto:** SonoraOboe (`/home/antigravity/oboe-hires-player`)  
**Rol:** Helium 3 (`N6_HELIUM_3`) — Audiófilo Hi-Res, DAC USB-C y Google Oboe  
**Fecha:** 2026-12-25  
**Estado del nodo:** `failed` (1 defecto genuino de producción detectado en `PlayerController.kt`)  

---

## 1. Perfil de la Persona (Diego, 31 años)

- **Contexto real:** Ingeniero de sonido y audiófilo con biblioteca local sin pérdidas en formatos FLAC (24/48, 24/96, 24/192, 32/384), WAV (PCM 16/24/32-bit y float32 IEEE), CD lossless (16/44.1) y pistas lossy de referencia.
- **Hardware habitual:** Teléfono Android conectado a un DAC USB-C externo mediante OTG buscando ruta **Google Oboe Exclusive** y modo **Bit-Perfect** sin remuestreo ni alteración DSP; alterna con auriculares IEM (usando EQ paramétrico de 10 bandas + ReplayGain + limitador suave a -0.5 dBFS) y altavoz/auriculares Bluetooth (fallback a **Shared**).
- **Exigencias clave:**
  1. Clasificación precisa de niveles Hi-Res (`HI_RES_ULTRA`, `HI_RES_STUDIO`, `CD_LOSSLESS`, `STANDARD_LOSSY`).
  2. Parseo binario robusto de cabeceras FLAC (`STREAMINFO` + `VORBIS_COMMENT`) y WAV (PCM 16/24/32-bit, IEEE float32, extensible `0xFFFE` y alineamiento de chunks).
  3. Negociación Google Oboe `Exclusive` con fallback transparente a `Shared`.
  4. Bypass **Bit-Perfect** bit a bit frente a cadena DSP (EQ de 10 bandas + ReplayGain + limitador + volumen).
  5. Telemetría fiel de `xRunCount` y `ringUnderrunCount`, wrap-around exacto y conteo de muestras descartadas por overflow en `LockFreeRingBuffer`.
  6. Recuperación automática ante desconexión física del DAC USB (`oboe::Result::ErrorDisconnected`).

---

## 2. Entorno de Ejecución Aislado

- **Directorio de compilación exclusivo:** `build/test-run/helium-3/` (`classes/` y `native/`)
- **JVM / Kotlin:** `K2JVMCompiler` (`kotlin-stdlib-1.9.22`, `-jvm-target 17`), `JUnit 4.13.2`, precompilado `build/offline/core_classes`, propiedad `-Dsonora.project.root=/home/antigravity/oboe-hires-player`. Sin importaciones `android.*`.
- **C++17 Nativo:** `g++ -std=c++17 -O2 -Wall -Wextra -DOBOE_HOST_TEST` contra `oboe_host_stub.h` (sin NDK).

---

## 3. Resumen de Resultados

| Suite | Archivo de Prueba | Aprobados | Fallidos | Estado |
|---|---|---:|---:|---|
| **Kotlin (JUnit 4)** | `app/src/test/kotlin/org/hiresplayer/qa/Persona29to34HiResOboeTest.kt` | 13 | 1 | `FAILED` (defecto en `PlayerController.kt`) |
| **C++17 (Nativo Host)** | `tests/native/test_persona_29_34_oboe_hires.cpp` | 46 | 0 | `PASSED` |
| **Total (`N6_HELIUM_3`)** | — | **59** | **1** | **`failed`** |

---

## 4. Casos de Prueba Ejecutados y Aserciones Clave

### 4.1 Suite Kotlin JUnit 4 (`Persona29to34HiResOboeTest`) — 13/14 aprobados, 1 fallido

1. **`testHiResTierClassificationAllProfiles`** — **PASS**  
   Valida `classifyHiResTier` y propiedades de `AudioTrack` (`hiResTier`, `isHiRes`, `formatBadge`) para 32/384 y 24/192 (`HI_RES_ULTRA`), 24/96, 24/48 y 16/88.2 (`HI_RES_STUDIO`), 16/44.1 y 24/44.1 (`CD_LOSSLESS`), y MP3 24/48 (`STANDARD_LOSSY`).
2. **`testFlacBinaryParsingStreamInfoAndVorbisComments`** — **PASS**  
   Verifica parseo binario de FLAC 24/192 y 32/384 (`STREAMINFO` + `VORBIS_COMMENT`), extrayendo `sampleRateHz`, `bitDepth`, `channels`, `totalFrames`, `durationMs` y etiquetas `TITLE`, `ARTIST`, `ALBUM`, `ISRC` y `LYRICS`.
3. **`testFlacParsingEdgeCasesTruncatedAndMalformed`** — **PASS**  
   Comprueba que archivos vacíos, truncados, bloques `STREAMINFO` incompletos o `sampleRate = 0` retornen `AudioParseResult.Failure` sin excepciones no controladas.
4. **`testWavBinaryParsing16Bit24BitAnd32BitFloat`** — **PASS**  
   Valida contenedores RIFF/WAVE en 16-bit PCM (44.1 kHz), 24-bit PCM estéreo (96 kHz, incluyendo extensión de signo para muestras negativas) y 32-bit IEEE float (`format = 3`, 192 kHz) con `extractWavMonoSamples = true`.
5. **`testWavParsingOddChunkPaddingAndUnsupportedFormat`** — **PASS**  
   Verifica el salto correcto de un chunk `JUNK` de longitud impar (5 bytes + 1 byte de padding word-aligned) antes de `fmt ` y el rechazo limpio de formato no soportado (`format = 6`, A-law).
6. **`testOboeExclusiveNegotiationAndSharedFallback`** — **PASS**  
   Verifica adquisición de modo `Exclusive` cuando `allowExclusiveMode = true`, fallback automático a `Shared` cuando es rechazado, y cambio explícito mediante `setPreferExclusive(false)` manteniendo `PLAYING`.
7. **`testBitPerfectBypassModeTelemetryAndToggle`** — **PASS**  
   Confirma que `setBitPerfectBypass(true)` a 384 kHz/32-bit propaga `isBitPerfect = true` tanto en `PlayerSnapshot` como en `OboeRuntimeTelemetry` y permite alternar nuevamente a DSP activo.
8. **`testEqualizer10BandPresetsCustomClampingAndReplayGain`** — **PASS**  
   Verifica las 10 bandas (`[31..16000 Hz]`), aplicación del preset `STUDIO_REF`, acotado estricto en `[-12, +12]` dB con transición a `"Personalizado"`, ReplayGain acotado en `[-18, +18]` dB y volumen en `[0, 1]`.
9. **`testUnderrunAndXRunTelemetryAccumulation`** — **PASS**  
   Valida acumulación de `xRunCount` y `ringUnderrunCount`, tamaño de buffer (`384` frames) y latencia estimada (`4.0 ms` a 96 kHz).
10. **`testPcmPushAndCaptureMonoTapRoundTrip`** — **PASS**  
    Verifica `pushPcmFloat` estéreo, downmix mono `(L+R)/2` en `readCaptureMono`, y retorno `0` cuando el stream está cerrado o `numFrames <= 0`.
11. **`testSampleRateSwitchingAcrossHiResQueue`** — **FAIL (Defecto de Producción `DEF-HELIUM3-01`)**  
    Al avanzar manualmente con `controller.next()` desde la pista 1 (44.1 kHz, estado `PLAYING`) hacia la pista 2 (96 kHz), `telemetry.isPlaying` cae a `false` (`state` pasa a `READY`) debido a un bug en `PlayerController.kt`. Ver Sección 6.
12. **`testStreamRecoveryAfterSimulatedDisconnectAndReopen`** — **PASS**  
    Simula cierre inesperado del stream (`sim.closeStream()`) y comprueba que `controller.play()` detecta `!isOpen`, reabre el stream en modo `Shared` y reanuda `PLAYING`.
13. **`testPlayerControllerListenersAndSnapshotConsistency`** — **PASS**  
    Valida la secuencia de estados emitida al `PlayerStateListener` (`IDLE -> READY -> PLAYING -> PAUSED -> STOPPED`).
14. **`testAudioHeaderParserSupportsWaveFormatExtensibleAnd32BitInt`** — **PASS**  
    Valida parseo y extracción mono de WAV 32-bit PCM entero (`format = 1`) y `WAVE_FORMAT_EXTENSIBLE` (`format = 0xFFFE`).

### 4.2 Suite C++17 Nativa (`test_persona_29_34_oboe_hires.cpp`) — 46/46 checks aprobados

1. **`testHiResSampleRates384kHzAndClamping`** (7 checks PASS): Apertura exacta en 48/96/192/384 kHz, acotado de `768000 Hz -> 384000 Hz` y `bufferBursts = 16 -> 8`, y cálculo exacto de `estimatedLatencyMs`.
2. **`testExclusiveModeAndSharedFallbackNegotiation`** (4 checks PASS): Modo `Exclusive` a 192 kHz y fallback automático a `Shared` cuando `HostStubConfig::rejectExclusiveMode = true`.
3. **`testBitPerfectBypassPreservesSamplesBitForBit`** (3 checks PASS): Con EQ +12 dB, ReplayGain -12 dB y volumen 0.1, la salida en modo Bit-Perfect coincide bit a bit (`maxDiff < 1e-7f`) con el PCM original.
4. **`testParametric10BandEqReplayGainAndVolume`** (5 checks PASS): Clamping `[-12, +12]` dB, ReplayGain `-6 dB` (`~0.501x`), ganancia biquad +12 dB a 1 kHz (>3x amplitud) y bypass automático de banda de 16 kHz a 32 kHz por proximidad a Nyquist.
5. **`testSoftLimiterPreventsClippingAboveThreshold`** (2 checks PASS): Limitador suave a `-0.5 dBFS` (`0.944`) evita saturación (`< 1.0f`) con +12 dB de preamp; al desactivarlo pasa señal > 2.0f.
6. **`testRingBufferWrapAroundExactSampleIntegrity`** (9 checks PASS): Escritura/lectura estéreo cruzando el límite físico del buffer circular (`64` frames) con integridad exacta de todas las muestras.
7. **`testRingBufferOverflowDroppedFramesAndUnderrunCounters`** (5 checks PASS): Conteo exacto de `droppedFrames` (`12 + 5 = 17`) en overflow, relleno con ceros + incremento de `underrunCount` en underflow, y limpieza con `resetCounters()`.
8. **`testOboeEngineXRunAndRingUnderrunTelemetry`** (3 checks PASS): Telemetría conjunta de `ringUnderrunCount = 1`, `xRunCount = 7` y `framesRendered = 384`.
9. **`testUsbDacErrorDisconnectedAutoRecoveryPlayingAndPaused`** (5 checks PASS): Ante `ErrorDisconnected` en `PLAYING` con pérdida de modo Exclusive y caída de tasa máxima a 48 kHz, recupera automáticamente a `Shared 48 kHz`, `reconnectCount = 1` e `isPlaying = true`; en `PAUSED` reabre el stream (`reconnectCount = 2`) sin auto-iniciar reproducción (`isPlaying = false`).
10. **`testCaptureTapAndSpectrogramUltrasonicVerification`** (3 checks PASS): Señal Hi-Res 96 kHz con contenido hasta 36 kHz atraviesa `OboeAudioEngine` + tap `copyCaptureSamples` y `SpectrogramAnalyzer` confirma corte `>= 34 kHz` y energía ultrasónica `> -20 dB`.

---

## 5. Salida Exacta de Comandos

### 5.1 Compilación y ejecución Kotlin (JUnit 4)
```text
JUnit version 4.13.2
..............E
Time: 0.128
There was 1 failure:
1) testSampleRateSwitchingAcrossHiResQueue(org.hiresplayer.qa.Persona29to34HiResOboeTest)
java.lang.AssertionError: next() debe mantener reproducción activa (PLAYING) en transición manual
	at org.junit.Assert.fail(Assert.java:89)
	at org.junit.Assert.assertTrue(Assert.java:42)
	at org.hiresplayer.qa.Persona29to34HiResOboeTest.testSampleRateSwitchingAcrossHiResQueue(Persona29to34HiResOboeTest.kt:429)

FAILURES!!!
Tests run: 14,  Failures: 1
```

### 5.2 Compilación y ejecución C++17 (`g++ -std=c++17 -O2 -Wall -Wextra -DOBOE_HOST_TEST`)
Compilación limpia sin advertencias (`0 warnings`) y salida:
```text
Running C++17 Persona 29-34 (Diego - Hi-Res Oboe & USB DAC) Tests...
  [PASS] Open Hi-Res stream at exact target sampleRate
  ...
  [PASS] Spectrogram confirms >=34 kHz Hi-Res ultrasonic energy through Oboe capture tap
TOTAL C++17 Persona29-34: PASSED=46, FAILED=0
```

---

## 6. Defectos Encontrados

### `DEF-HELIUM3-01` (Severidad: Alta — Regresión de Transporte en Transición de Pistas Hi-Res)
- **Archivo:** `app/src/main/kotlin/org/hiresplayer/core/player/PlayerController.kt`
- **Líneas afectadas:**
  - `next(autoAdvance: Boolean = false)`: líneas `285–290`
  - `previous()`: líneas `310–314`
  - `openCurrentTrackStream()`: línea `467`
- **Descripción:**  
  `openCurrentTrackStream()` asigna incondicionalmente `state = PlaybackState.READY` en la línea 467. Tanto `next()` como `previous()` llaman primero a `openCurrentTrackStream()` y *después* comprueban `if (state == PlaybackState.PLAYING || autoAdvance)` (en `next()`, L287) o `if (state == PlaybackState.PLAYING)` (en `previous()`, L312). Debido a que `state` ya fue sobrescrito a `READY`, dicha condición es siempre `false` en transiciones manuales (`autoAdvance = false` en `next()`, y siempre en `previous()`).
- **Comportamiento esperado:**  
  Si el reproductor se encontraba en `PlaybackState.PLAYING` antes de cambiar de pista mediante `next()` o `previous()`, debe reabrir el stream Oboe para la nueva tasa de muestreo, invocar `engine.start()` y conservar `state = PlaybackState.PLAYING` (tal como ya hace correctamente `setPreferExclusive()` en las líneas 400–405 guardando `val wasPlaying = state == PlaybackState.PLAYING` antes de `openCurrentTrackStream()`).
- **Comportamiento actual:**  
  Al pulsar Siguiente (`next()`) o Anterior (`previous()`) mientras suena música, la pista cambia y el stream se reabre en el nuevo `sampleRateHz`, pero el motor Oboe queda detenido (`telemetry.isPlaying == false`) y el estado cae a `PlaybackState.READY`, obligando al usuario a pulsar Play manualmente en cada cambio de canción.
- **Prueba de reproducción:** `Persona29to34HiResOboeTest.testSampleRateSwitchingAcrossHiResQueue` (`Persona29to34HiResOboeTest.kt:429`).

---

## 7. Recomendaciones Técnicas y de UX

1. **Corregir `next()` y `previous()` en `PlayerController.kt`:** Capturar `val wasPlaying = state == PlaybackState.PLAYING` antes de llamar a `openCurrentTrackStream()` y restaurar `engine.start(); state = PlaybackState.PLAYING` cuando `wasPlaying || autoAdvance` (en `next`) o `wasPlaying` (en `previous`).
2. **Seguridad multihilo en `HiResDspProcessor` (`HiResDspProcessor.h:66`, `HiResDspProcessor.cpp:57,138`):** Convertir `mReplayGainLinear` en `std::atomic<float>` (actualmente `mReplayGainDb` es atómico pero `mReplayGainLinear` no lo es y se lee en el callback de audio `process()`).
3. **Prevención de desbordamiento entero en `AudioHeaderParser.parseWav` (`AudioHeaderParser.kt:199`):** Usar aritmética `Long` al avanzar `offset += chunkSize.toLong() + (chunkSize and 1)` para evitar que un `chunkSize` corrupto cercano a `Int.MAX_VALUE` produzca wrap-around negativo y una `ArrayIndexOutOfBoundsException` no capturada.
4. **UX para audiófilos (Diego):** Mostrar en el badge de telemetría en vivo la distinción entre `Exclusive` vs `Shared (Resampled)` y el conteo acumulado de `XRuns / Buffer Underruns` junto a la tasa nativa del DAC USB tras cada reconexión automática.
