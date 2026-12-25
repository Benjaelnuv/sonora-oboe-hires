# Reporte QA — Persona 4 (35–40 años): Camila, 38 años

**Agente:** Helium 4 (`N6_HELIUM_4`)  
**Persona evaluada:** Camila, 38 años — Ingeniera de software y defensora de estándares open-source MIT, trazabilidad legal y privacidad 100% local.  
**Proyecto:** SonoraOboe (`/home/antigravity/oboe-hires-player`)  
**Fecha:** 2026-12-25  
**Estado general:** `failed` (**13 aprobadas / 1 fallida** de 14 pruebas JUnit 4 ejecutadas; se detectaron defectos reales de desbordamiento de enteros en `AudioHeaderParser.kt` ante archivos WAV/FLAC malformados).

---

## 1. Contexto de la Persona y Entorno de Ejecución

Camila (38 años) audita SonoraOboe antes de adoptarlo como su reproductor Hi-Res local de cabecera y antes de recomendarlo en su comunidad open-source. Sus criterios no son negociables:
1. Licencia **MIT** válida y encabezados `SPDX-License-Identifier: MIT` presentes en todos los archivos de producción (Kotlin y C++).
2. Cero telemetría, analítica o rastreadores en código y manifiesto Android.
3. Núcleo `org.hiresplayer.core` 100% Kotlin puro, compilable y ejecutable fuera de Android (`0` imports `android.*`).
4. Privacidad local por defecto (`localOnlyMode = true`) bloqueando peticiones de red externas incluso si hubiera una clave API presente.
5. Validación estricta de URIs locales, importación segura de playlists M3U8, filtrado exacto de biblioteca, persistencia JSON de favoritos y resiliencia total frente a archivos de audio vacíos, truncados o corruptos.

### Entorno aislado de compilación y ejecución
- **Directorio aislado:** `build/test-run/helium-4/classes`
- **Archivo de pruebas:** `app/src/test/kotlin/org/hiresplayer/qa/Persona35to40LocalMitOpenSourceTest.kt`
- **Compilador:** `K2JVMCompiler` (`kotlin-stdlib-1.9.22`, JVM target 17) contra `build/offline/core_classes`
- **Runner:** `org.junit.runner.JUnitCore` con `-Dsonora.project.root=/home/antigravity/oboe-hires-player`

### Comando exacto ejecutado y salida real
```bash
mkdir -p build/test-run/helium-4/classes && java -cp "/usr/share/gradle/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -jvm-target 17 -cp "build/offline/core_classes:/usr/share/gradle/lib/kotlin-stdlib-1.9.22.jar:/usr/share/gradle/lib/kotlin-reflect-1.9.22.jar:/usr/share/gradle/lib/junit-4.13.2.jar:/usr/share/gradle/lib/hamcrest-core-1.3.jar" -d build/test-run/helium-4/classes app/src/test/kotlin/org/hiresplayer/qa/Persona35to40LocalMitOpenSourceTest.kt && java -cp "build/test-run/helium-4/classes:build/offline/core_classes:/usr/share/gradle/lib/kotlin-stdlib-1.9.22.jar:/usr/share/gradle/lib/kotlin-reflect-1.9.22.jar:/usr/share/gradle/lib/junit-4.13.2.jar:/usr/share/gradle/lib/hamcrest-core-1.3.jar" -Dsonora.project.root=/home/antigravity/oboe-hires-player org.junit.runner.JUnitCore org.hiresplayer.qa.Persona35to40LocalMitOpenSourceTest
```

Salida capturada:
```text
JUnit version 4.13.2
...E...........
Time: 0.85
There was 1 failure:
1) audioHeaderParserResistsIntegerOverflowInMaliciousWavChunkAndFlacVorbisLengths(org.hiresplayer.qa.Persona35to40LocalMitOpenSourceTest)
java.lang.AssertionError: AudioHeaderParser.parse lanzó excepciones no controladas por desbordamiento de enteros: WAV(chunkSize=Int.MAX_VALUE) -> StringIndexOutOfBoundsException: Range [-2147483628, -2147483628 + 4) out of bounds for length 48 | FLAC(vendorLen=Int.MAX_VALUE) -> IndexOutOfBoundsException: null | FLAC(itemLen=Int.MAX_VALUE) -> StringIndexOutOfBoundsException: Range [58, 58 + 2147483647) out of bounds for length 62
	at org.junit.Assert.fail(Assert.java:89)
	at org.hiresplayer.qa.Persona35to40LocalMitOpenSourceTest.audioHeaderParserResistsIntegerOverflowInMaliciousWavChunkAndFlacVorbisLengths(Persona35to40LocalMitOpenSourceTest.kt:629)

FAILURES!!!
Tests run: 14,  Failures: 1
```

---

## 2. Matriz de Casos de Prueba (14 casos)

| # | Método `@Test` | Área de enfoque | Estado | Aserciones clave verificadas |
|---|---|---|---|---|
| 1 | `mitLicenseFileExistsAndContainsRequiredClauses` | Validez de `LICENSE` (MIT) | PASS | Presencia de `LICENSE`, `MIT License`, `SonoraOboe Contributors`, cláusulas de permiso/aviso/`AS IS` y `MitLocalStandardsValidator.auditRepository().mitLicensePresent`. |
| 2 | `allProductionKotlinAndCppFilesCarrySpdxMitHeader` | Encabezados `SPDX-License-Identifier: MIT` | PASS | Escaneo directo de todos los `.kt`, `.cpp` y `.h` bajo `app/src/main/kotlin` y `app/src/main/cpp` (≥20 archivos) + `spdxMissingFiles.isEmpty()`. |
| 3 | `repositoryAndManifestContainZeroForbiddenTelemetryOrTrackers` | Cero telemetría / privacidad | PASS | `telemetryFindings.isEmpty()` y verificación de `AndroidManifest.xml` (`allowBackup="false"`, `usesCleartextTraffic="false"`, `exported="false"` en servicio y ausencia de permisos/SDKs intrusivos). |
| 4 | `pureKotlinCoreHasZeroAndroidImportsAndCompilesIsolated` | Aislamiento puro del núcleo Kotlin | PASS | `forbiddenCoreAndroidImports.isEmpty()` y escaneo por archivo bajo `org/hiresplayer/core/**` confirmando 0 `import android.` / `import androidx.`. |
| 5 | `localOnlyModeEnabledByDefaultBlocksExternalYouTubeMusicCalls` | `localOnlyMode = true` por defecto | PASS | `YouTubeMusicConfig().localOnlyMode == true`, `HttpYouTubeMusicClient.searchTrack` lanza `LocalModeBlockedException` (con y sin API key) y `OfflineYouTubeMusicProfileProvider` opera sin red. |
| 6 | `isLocalUriAcceptsValidLocalPathsAndRejectsRemoteSchemesAndTraversal` | Validación `isLocalUri` | PASS | Acepta `file://`, `content://`, rutas absolutas/relativas limpias; rechaza `http://`, `https://`, `rtsp://`, `ftp://`, `ws://`, vacíos y secuencias `..`. |
| 7 | `m3u8ExportAndImportRoundTripPreservesLocalTracks` | Exportación/importación M3U8 | PASS | Encabezado `#EXTM3U`, `#EXTINF` con duración en segundos y artista/título, preservación UTF-8 (`ñ`, tildes) y round-trip exacto sin rechazos. |
| 8 | `m3u8ImportBlocksPathTraversalNullBytesAndRemoteUris` | Seguridad M3U8 | PASS | Bloquea `../../`, `sub\..\..\`, `\u0000`, `http://`, `HTTPS://`, `rtsp://` y `ftp://` en modo local; mantiene bloqueo de traversal y bytes nulos incluso con `localOnlyMode = false`. |
| 9 | `libraryFiltersAccuratelyByFolderArtistAlbumAndHiRes` | Filtrado de biblioteca | PASS | `getFolders()`, `getArtists()`, `getAlbums()` ordenados sin duplicados; filtrado exacto por `folderPath`, `artist` (case-insensitive), `album` (case-insensitive), `hiResOnly` y `minSampleRateHz`. |
| 10 | `favoritesJsonRoundTripPreservesIdsSpecialCharsAndEmptyState` | Round-trip JSON de favoritos | PASS | Esquema `sonora-oboe-favorites-v1`, preservación de comillas/barras/Unicode, manejo de conjunto vacío y descarte de entradas en blanco o `null`. |
| 11 | `audioHeaderParserHandlesEmptyAndTruncatedBytesSafely` | Resiliencia vacíos/truncados | PASS | 0 bytes, 1–3 bytes y encabezados truncados de FLAC, WAV y MP3 retornan `AudioParseResult.Failure` con motivo descriptivo y sin excepciones. |
| 12 | `audioHeaderParserRejectsCorruptFlacWavAndMp3HeadersWithoutCrashing` | Resiliencia encabezados corruptos | PASS | FLAC con `sampleRate=0` o bloque excedido, WAV con formato `0x9999` / `chunkSize=-1` / `blockAlign=0`, MP3 inválido y bytes aleatorios retornan `Failure` sin caídas. |
| 13 | `audioHeaderParserResistsIntegerOverflowInMaliciousWavChunkAndFlacVorbisLengths` | Resiliencia ante desbordamiento de enteros en WAV/FLAC | **FAIL** | Detectó 3 excepciones no controladas (`StringIndexOutOfBoundsException` e `IndexOutOfBoundsException`) por aritmética `Int` de 32 bits sin verificación de overflow. |
| 14 | `audioHeaderParserParsesValidFlacWavAndMp3HeadersDeterministically` | Parsing válido FLAC/WAV/MP3 | PASS | Extracción determinista de `sampleRateHz`, `bitDepth`, `channels`, `bitrateKbps`, muestras mono float32 WAV y etiquetas Vorbis en FLAC. |

---

## 3. Defectos Reales Encontrados en Producción

### DEF-H4-01 (Severidad: Alta) — Desbordamiento de enteros de 32 bits al avanzar chunks en `AudioHeaderParser.parseWav`
- **Archivo:** `app/src/main/kotlin/org/hiresplayer/core/audio/AudioHeaderParser.kt` (líneas 181–199, especialmente línea 199)
- **Código afectado:**
  ```kotlin
  val chunkSize = buf.getInt(offset + 4)
  offset += 8
  if (chunkSize < 0) return AudioParseResult.Failure("Tamaño de chunk WAV inválido")
  ...
  offset += chunkSize + (chunkSize and 1)
  ```
- **Descripción:** Si un archivo WAV corrupto o manipulado declara `chunkSize = Int.MAX_VALUE` (`0x7FFFFFFF`), la guarda `chunkSize < 0` no se activa. Luego, `chunkSize + (chunkSize and 1)` (`0x7FFFFFFF + 1`) desborda a `Int.MIN_VALUE` (`-2147483648`), volviendo `offset` negativo (`-2147483628`). En la siguiente iteración del bucle `while (offset + 8 <= bytes.size)`, la condición resulta verdadera y `String(bytes, offset, 4, Charsets.US_ASCII)` (línea 180) lanza `StringIndexOutOfBoundsException` no controlada.
- **Comportamiento esperado:** Debe retornar `AudioParseResult.Failure(...)` sin lanzar excepciones no controladas (contrato explícito de `AudioParseResult`).
- **Reproducción:** `Persona35to40LocalMitOpenSourceTest.audioHeaderParserResistsIntegerOverflowInMaliciousWavChunkAndFlacVorbisLengths`.

### DEF-H4-02 (Severidad: Alta) — Desbordamiento de enteros de 32 bits en `AudioHeaderParser.parseVorbisComments` (`vendorLen` e `itemLen`)
- **Archivo:** `app/src/main/kotlin/org/hiresplayer/core/audio/AudioHeaderParser.kt` (líneas 309–322: línea 311 para `vendorLen` y línea 320 para `itemLen`)
- **Código afectado:**
  ```kotlin
  val vendorLen = buf.getInt(pos)
  pos += 4
  if (vendorLen < 0 || pos + vendorLen + 4 > length) return result
  pos += vendorLen
  val count = buf.getInt(pos)
  ...
  val itemLen = buf.getInt(pos)
  pos += 4
  if (itemLen < 0 || offset + pos + itemLen > end) break
  val entry = String(bytes, offset + pos, itemLen, Charsets.UTF_8)
  ```
- **Descripción:**
  1. Cuando `vendorLen = Int.MAX_VALUE` (`0x7FFFFFFF`), la expresión `pos + vendorLen + 4` desborda en aritmética `Int` a un valor negativo (`< length`), superando la validación. Luego `pos += vendorLen` vuelve `pos` negativo y `buf.getInt(pos)` (línea 313) lanza `IndexOutOfBoundsException`.
  2. Cuando `itemLen = Int.MAX_VALUE`, la suma `offset + pos + itemLen` desborda a negativo (`< end`), el `break` no se ejecuta y `String(bytes, offset + pos, itemLen, Charsets.UTF_8)` (línea 321) lanza `StringIndexOutOfBoundsException`.
- **Comportamiento esperado:** Usar aritmética `Long` al sumar desplazamientos y longitudes (`pos.toLong() + vendorLen + 4L > length.toLong()`, `offset.toLong() + pos + itemLen > end.toLong()`) para abortar limpiamente sin excepciones no controladas.
- **Reproducción:** `Persona35to40LocalMitOpenSourceTest.audioHeaderParserResistsIntegerOverflowInMaliciousWavChunkAndFlacVorbisLengths`.

---

## 4. Recomendaciones de Producto, Seguridad y UX

1. **Corregir aritmética de límites con `Long` en `AudioHeaderParser.kt`:** Usar `Long` en `parseWav` (`offset.toLong() + chunkSize + (chunkSize and 1)`) y en `parseVorbisComments` (`vendorLen`, `itemLen`), además de abortar si un chunk excede `bytes.size`.
2. **Endurecer `MitLocalStandardsValidator.isLocalUri` para URIs `file://`:** Actualmente `trimmed.startsWith("file://") -> true` acepta rutas como `file:///music/../../etc/passwd` o `file://remote-host/share/song.flac`. Se recomienda validar que la autoridad sea vacía o `localhost` y que los segmentos de ruta bajo `file://` no contengan `..`.
3. **Endurecer `LocalLibraryManager.isUnsafePath` en modo local:** Además de `http://`, `https://`, `ftp://` y `rtsp://`, conviene rechazar cualquier esquema desconocido con `://` (ej. `mms://`, `smb://`, `ws://`) salvo `file://` y `content://` en `localOnlyMode = true`, alineándolo con `MitLocalStandardsValidator.isLocalUri`.
4. **Transparencia de privacidad para usuarios avanzados:** Mantener el permiso `INTERNET` en `AndroidManifest.xml` claramente documentado en la pantalla de ajustes («Modo 100% Local activo — 0 conexiones salientes») para reforzar la confianza de perfiles técnicos como Camila.
