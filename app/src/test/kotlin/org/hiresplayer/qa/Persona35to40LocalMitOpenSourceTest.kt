// SPDX-License-Identifier: MIT
package org.hiresplayer.qa

import org.hiresplayer.core.audio.AudioHeaderParser
import org.hiresplayer.core.audio.AudioParseResult
import org.hiresplayer.core.compliance.MitLocalStandardsValidator
import org.hiresplayer.core.library.LibraryFilter
import org.hiresplayer.core.library.LocalLibraryManager
import org.hiresplayer.core.model.AudioFormatCodec
import org.hiresplayer.core.model.AudioTrack
import org.hiresplayer.core.model.HiResTier
import org.hiresplayer.core.spectrogram.FftEngine
import org.hiresplayer.core.util.SimpleJson
import org.hiresplayer.core.ytmusic.HttpYouTubeMusicClient
import org.hiresplayer.core.ytmusic.LocalModeBlockedException
import org.hiresplayer.core.ytmusic.OfflineYouTubeMusicProfileProvider
import org.hiresplayer.core.ytmusic.YouTubeMusicConfig
import org.hiresplayer.core.ytmusic.YouTubeMusicStreamProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Pruebas QA para la Persona 4 (rango 35–40 años): Camila, 38 años.
 * Enfoque: Estándares MIT, trazabilidad SPDX, arquitectura Kotlin pura sin telemetría,
 * modo 100% local por defecto, seguridad M3U8, gestión de biblioteca/favoritos y resiliencia
 * ante archivos de audio vacíos, truncados o corruptos.
 */
class Persona35to40LocalMitOpenSourceTest {

    private fun projectRoot(): File {
        val prop = System.getProperty("sonora.project.root") ?: "/home/antigravity/oboe-hires-player"
        return File(prop)
    }

    /**
     * Persona: Camila (38 años), ingeniera y entusiasta del software libre que audita la licencia
     * antes de adoptar e integrar SonoraOboe en su entorno local.
     * Precondiciones: Archivo `LICENSE` presente en la raíz del repositorio (`sonora.project.root`).
     * Acción: Lee `LICENSE` y verifica la presencia de las cláusulas obligatorias de la licencia MIT,
     * además del resultado `mitLicensePresent` de `MitLocalStandardsValidator.auditRepository`.
     * Resultado esperado: El archivo `LICENSE` existe, contiene el texto legal íntegro de la
     * licencia MIT y pasa la validación automática.
     */
    @Test
    fun mitLicenseFileExistsAndContainsRequiredClauses() {
        val root = projectRoot()
        val licenseFile = File(root, "LICENSE")
        assertTrue("Debe existir el archivo LICENSE en la raíz del proyecto", licenseFile.exists())

        val text = licenseFile.readText(Charsets.UTF_8)
        assertTrue("LICENSE debe declarar 'MIT License'", text.contains("MIT License"))
        assertTrue(
            "LICENSE debe incluir la atribución a SonoraOboe Contributors",
            text.contains("SonoraOboe Contributors")
        )
        assertTrue(
            "LICENSE debe incluir la cláusula de concesión de permisos sin cargo",
            text.contains("Permission is hereby granted, free of charge")
        )
        assertTrue(
            "LICENSE debe exigir preservar el aviso de copyright y permiso",
            text.contains("The above copyright notice and this permission notice shall be included")
        )
        assertTrue(
            "LICENSE debe incluir la exención de garantías 'AS IS'",
            text.contains("THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND")
        )

        val report = MitLocalStandardsValidator.auditRepository(root)
        assertTrue("MitLocalStandardsValidator debe confirmar mitLicensePresent", report.mitLicensePresent)
    }

    /**
     * Persona: Camila (38 años), revisora de cumplimiento open-source que verifica la trazabilidad
     * de licenciamiento archivo por archivo para redistribución sin ambigüedades legales.
     * Precondiciones: Directorios de producción `app/src/main/kotlin` y `app/src/main/cpp` existentes
     * en `sonora.project.root`.
     * Acción: Escanea todos los archivos `.kt`, `.cpp` y `.h` bajo `app/src/main/kotlin` y
     * `app/src/main/cpp` comprobando `SPDX-License-Identifier: MIT` en sus primeras 5 líneas y
     * valida `spdxMissingFiles` del auditor del repositorio.
     * Resultado esperado: Al menos 20 archivos fuente de producción auditados y 0 archivos sin
     * encabezado `SPDX-License-Identifier: MIT`.
     */
    @Test
    fun allProductionKotlinAndCppFilesCarrySpdxMitHeader() {
        val root = projectRoot()
        val sourceDirs = listOf(
            File(root, "app/src/main/kotlin"),
            File(root, "app/src/main/cpp")
        )
        var inspectedCount = 0
        val missing = ArrayList<String>()

        for (dir in sourceDirs) {
            assertTrue("Debe existir el directorio de producción ${dir.path}", dir.exists())
            dir.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "cpp" || it.extension == "h") }
                .forEach { file ->
                    inspectedCount++
                    val headerLines = file.readText(Charsets.UTF_8)
                        .lineSequence()
                        .take(5)
                        .joinToString("\n")
                    if (!headerLines.contains("SPDX-License-Identifier: MIT")) {
                        missing.add(file.relativeTo(root).path)
                    }
                }
        }

        assertTrue("Se esperaba auditar al menos 20 archivos Kotlin/C++, encontrados=$inspectedCount", inspectedCount >= 20)
        assertTrue("Archivos de producción sin encabezado SPDX MIT: $missing", missing.isEmpty())

        val report = MitLocalStandardsValidator.auditRepository(root)
        assertTrue(
            "MitLocalStandardsValidator reportó archivos sin SPDX: ${report.spdxMissingFiles}",
            report.spdxMissingFiles.isEmpty()
        )
    }

    /**
     * Persona: Camila (38 años), usuaria preocupada por su privacidad que exige cero rastreadores,
     * SDKs de analítica o permisos intrusivos en el código y manifiesto de la aplicación.
     * Precondiciones: Código fuente de producción y `app/src/main/AndroidManifest.xml` accesibles.
     * Acción: Ejecuta `MitLocalStandardsValidator.auditRepository(root)` para buscar endpoints de
     * telemetría prohibidos y audita `AndroidManifest.xml` verificando políticas de privacidad y
     * ausencia de SDKs/permisos de tracking.
     * Resultado esperado: 0 hallazgos de telemetría; manifiesto con `allowBackup="false"`,
     * `usesCleartextTraffic="false"`, servicio no exportado y sin permisos de ubicación/contactos/AD_ID.
     */
    @Test
    fun repositoryAndManifestContainZeroForbiddenTelemetryOrTrackers() {
        val root = projectRoot()
        val report = MitLocalStandardsValidator.auditRepository(root)
        assertTrue(
            "No deben existir endpoints de telemetría en producción: ${report.telemetryFindings}",
            report.telemetryFindings.isEmpty()
        )

        val manifestFile = File(root, "app/src/main/AndroidManifest.xml")
        assertTrue("Debe existir app/src/main/AndroidManifest.xml", manifestFile.exists())
        val manifest = manifestFile.readText(Charsets.UTF_8)
        val manifestLower = manifest.lowercase()

        assertTrue("AndroidManifest debe deshabilitar backup automático", manifest.contains("android:allowBackup=\"false\""))
        assertTrue("AndroidManifest debe bloquear tráfico HTTP en claro", manifest.contains("android:usesCleartextTraffic=\"false\""))
        assertTrue("PlaybackForegroundService debe mantener exported=\"false\"", manifest.contains("android:exported=\"false\""))

        val forbiddenManifestTokens = listOf(
            "access_fine_location",
            "access_coarse_location",
            "read_contacts",
            "ad_id",
            "firebaseanalytics",
            "google-analytics",
            "crashlytics",
            "mixpanel",
            "sentry"
        )
        for (token in forbiddenManifestTokens) {
            assertFalse("AndroidManifest no debe contener '$token'", manifestLower.contains(token))
        }
    }

    /**
     * Persona: Camila (38 años), desarrolladora que desea auditar y compilar el núcleo de audio
     * en una JVM estándar sin dependencias del SDK de Android.
     * Precondiciones: Archivos bajo `app/src/main/kotlin/org/hiresplayer/core`.
     * Acción: Verifica `forbiddenCoreAndroidImports` en `ComplianceReport` y realiza un escaneo
     * exhaustivo de todos los `.kt` del paquete `org.hiresplayer.core` buscando `import android.`
     * o `import androidx.`.
     * Resultado esperado: El núcleo Kotlin está 100% aislado (0 imports `android.*` o `androidx.*`).
     */
    @Test
    fun pureKotlinCoreHasZeroAndroidImportsAndCompilesIsolated() {
        val root = projectRoot()
        val report = MitLocalStandardsValidator.auditRepository(root)
        assertTrue(
            "El núcleo org.hiresplayer.core no debe importar android.*: ${report.forbiddenCoreAndroidImports}",
            report.forbiddenCoreAndroidImports.isEmpty()
        )

        val coreDir = File(root, "app/src/main/kotlin/org/hiresplayer/core")
        assertTrue("Debe existir el directorio del núcleo ${coreDir.path}", coreDir.exists())
        val coreFiles = coreDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Se esperaban múltiples archivos en core", coreFiles.size >= 10)

        val violations = ArrayList<String>()
        for (file in coreFiles) {
            file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                val trimmed = line.trimStart()
                if (trimmed.startsWith("import android.") || trimmed.startsWith("import androidx.")) {
                    violations.add("${file.relativeTo(root).path}:${idx + 1} -> $trimmed")
                }
            }
        }
        assertTrue("Imports Android prohibidos en core: $violations", violations.isEmpty())
    }

    /**
     * Persona: Camila (38 años), escuchando música FLAC offline en modo estricto de privacidad
     * sin permitir solicitudes de red externas ni siquiera accidentalmente.
     * Precondiciones: Configuración por defecto `YouTubeMusicConfig()` y cliente `HttpYouTubeMusicClient`.
     * Acción: Comprueba que `localOnlyMode` sea `true` por defecto; invoca `searchTrack` con la
     * configuración por defecto y también con una clave API ficticia manteniendo `localOnlyMode = true`;
     * finalmente valida que `OfflineYouTubeMusicProfileProvider` sintetice un espectro sin red.
     * Resultado esperado: Ambos intentos de búsqueda HTTP lanzan `LocalModeBlockedException` y el
     * proveedor offline produce un espectrograma válido localmente.
     */
    @Test
    fun localOnlyModeEnabledByDefaultBlocksExternalYouTubeMusicCalls() {
        val defaultConfig = YouTubeMusicConfig()
        assertTrue("YouTubeMusicConfig().localOnlyMode debe ser true por defecto", defaultConfig.localOnlyMode)

        val report = MitLocalStandardsValidator.auditRepository(projectRoot())
        assertTrue("ComplianceReport debe confirmar defaultLocalOnlyVerified", report.defaultLocalOnlyVerified)

        val client = HttpYouTubeMusicClient()
        var blockedWithoutKey = false
        try {
            client.searchTrack("Bach Goldberg Variations FLAC", defaultConfig)
        } catch (_: LocalModeBlockedException) {
            blockedWithoutKey = true
        }
        assertTrue("Debe lanzar LocalModeBlockedException con configuración por defecto", blockedWithoutKey)

        var blockedEvenWithApiKey = false
        try {
            client.searchTrack(
                "Miles Davis Kind of Blue",
                YouTubeMusicConfig(localOnlyMode = true, youtubeApiKey = "AIzaFakeKeyDoNotSend")
            )
        } catch (_: LocalModeBlockedException) {
            blockedEvenWithApiKey = true
        }
        assertTrue(
            "Debe bloquear red incluso si existe API key cuando localOnlyMode=true",
            blockedEvenWithApiKey
        )

        val sr = 48_000
        val sine = buildSineSamples(8192, sr, 4_000.0, 0.8)
        val localSpec = FftEngine.computeSpectrogram(sine, sr, fftSize = 2048, hopSize = 512)
        val offlineRef = OfflineYouTubeMusicProfileProvider.synthesizeReferenceSpectrum(
            localSpec,
            YouTubeMusicStreamProfile.YTM_AAC_140_128K
        )
        assertEquals(localSpec.binCount, offlineRef.binCount)
        assertEquals(localSpec.frameCount, offlineRef.frameCount)
    }

    /**
     * Persona: Camila (38 años), validando que las rutas de reproducción provengan exclusivamente
     * del almacenamiento local o proveedores Android `content://` y nunca de servidores externos.
     * Precondiciones: `MitLocalStandardsValidator.isLocalUri`.
     * Acción: Evalúa URIs locales válidas (`file://`, `content://`, rutas absolutas y relativas
     * limpias) frente a URIs remotas (`http://`, `https://`, `rtsp://`, `ftp://`, `ws://`), cadenas
     * vacías y rutas con traversal (`..`).
     * Resultado esperado: Acepta (`true`) las rutas/URIs locales válidas y rechaza (`false`)
     * esquemas remotos, entradas vacías y secuencias `..`.
     */
    @Test
    fun isLocalUriAcceptsValidLocalPathsAndRejectsRemoteSchemesAndTraversal() {
        val validLocal = listOf(
            "file:///storage/emulated/0/Music/HiRes/01_prelude.flac",
            "FILE:///mnt/sdcard/Albums/jazz.wav",
            "content://media/external/audio/media/4096",
            "/storage/emulated/0/Music/Classical/symphony.flac",
            "Music/Lossless/track01.flac"
        )
        for (uri in validLocal) {
            assertTrue("Se esperaba que isLocalUri aceptara '$uri'", MitLocalStandardsValidator.isLocalUri(uri))
        }

        val rejected = listOf(
            "",
            "   ",
            "http://example.com/audio.mp3",
            "https://cdn.example.org/stream.flac",
            "HTTPS://192.168.1.50/track.wav",
            "rtsp://stream.local/live",
            "ftp://nas.example/music/song.flac",
            "ws://socket.example/audio",
            "/storage/emulated/0/Music/../../etc/passwd",
            "/storage/emulated/0/Music/..",
            "../../secret/keys.txt",
            "..\\..\\Windows\\System32\\config"
        )
        for (uri in rejected) {
            assertFalse("Se esperaba que isLocalUri rechazara '$uri'", MitLocalStandardsValidator.isLocalUri(uri))
        }
    }

    /**
     * Persona: Camila (38 años), generando respaldos portables de sus listas de reproducción Hi-Res
     * en formato estándar UTF-8 M3U8 para conservarlas entre dispositivos sin nube.
     * Precondiciones: `LocalLibraryManager` con pistas FLAC y WAV con caracteres UTF-8 (tildes y `ñ`).
     * Acción: Exporta la lista con `exportM3u8`, verifica formato `#EXTM3U` / `#EXTINF`, y la
     * reimporta con `importM3u8(..., localOnlyMode = true)`.
     * Resultado esperado: El round-trip conserva el 100% de las rutas locales y no genera rechazos.
     */
    @Test
    fun m3u8ExportAndImportRoundTripPreservesLocalTracks() {
        val tracks = listOf(
            sampleTrack(
                id = "c1",
                title = "Otoño en Valparaíso",
                artist = "Víctor Jara",
                album = "Archivo Maestro",
                folder = "/Music/Folclore",
                filePath = "/Music/Folclore/otoño_valparaíso.flac",
                codec = AudioFormatCodec.FLAC,
                sampleRateHz = 96_000,
                bitDepth = 24,
                durationMs = 215_000L
            ),
            sampleTrack(
                id = "c2",
                title = "Estudio N° 4",
                artist = "Camila Quartet",
                album = "Sesión Analógica",
                folder = "/Music/Jazz",
                filePath = "/Music/Jazz/estudio_4.wav",
                codec = AudioFormatCodec.WAV,
                sampleRateHz = 192_000,
                bitDepth = 24,
                durationMs = 184_000L
            )
        )
        val manager = LocalLibraryManager(tracks)
        val m3u = manager.exportM3u8()

        assertTrue("El M3U8 debe comenzar con #EXTM3U", m3u.startsWith("#EXTM3U\n"))
        assertTrue("Debe incluir duración en segundos y artista/título", m3u.contains("#EXTINF:215,Víctor Jara - Otoño en Valparaíso"))
        assertTrue("Debe incluir metadatos de la segunda pista", m3u.contains("#EXTINF:184,Camila Quartet - Estudio N° 4"))

        val imported = manager.importM3u8(m3u, localOnlyMode = true)
        assertEquals(
            listOf("/Music/Folclore/otoño_valparaíso.flac", "/Music/Jazz/estudio_4.wav"),
            imported.paths
        )
        assertTrue("No debe haber rutas rechazadas en un round-trip limpio", imported.rejectedPaths.isEmpty())
    }

    /**
     * Persona: Camila (38 años), importando una lista `.m3u8` externa potencialmente manipulada
     * para comprobar que SonoraOboe bloquea ataques de traversal, bytes nulos y streams remotos.
     * Precondiciones: Contenido M3U8 mixto con entradas legítimas, `../`, `..\`, `\u0000`,
     * `http://`, `https://`, `rtsp://` y `ftp://`.
     * Acción: Ejecuta `importM3u8` con `localOnlyMode = true` y valida que todas las entradas
     * inseguras pasen a `rejectedPaths`. También verifica que con `localOnlyMode = false` se sigan
     * bloqueando `..` y `\u0000`.
     * Resultado esperado: Solo las rutas locales seguras son aceptadas; 7 entradas peligrosas son
     * bloqueadas en modo local.
     */
    @Test
    fun m3u8ImportBlocksPathTraversalNullBytesAndRemoteUris() {
        val manager = LocalLibraryManager()
        val craftedM3u = listOf(
            "#EXTM3U",
            "#EXTINF:180,Artista - Pista Segura",
            "/Music/HiRes/segura.flac",
            "Albums/Live/concierto.wav",
            "../../etc/passwd",
            "/Music/HiRes/../../private/key.pem",
            "sub\\..\\..\\secret.flac",
            "/Music/HiRes/corrupt\u0000track.flac",
            "http://tracker.evil.example/a.mp3",
            "HTTPS://cdn.evil.example/b.flac",
            "rtsp://stream.evil.example/live",
            "ftp://files.evil.example/c.wav"
        ).joinToString("\n")

        val localResult = manager.importM3u8(craftedM3u, localOnlyMode = true)
        assertEquals(
            listOf("/Music/HiRes/segura.flac", "Albums/Live/concierto.wav"),
            localResult.paths
        )
        assertEquals(8, localResult.rejectedPaths.size)
        assertTrue(localResult.rejectedPaths.any { it.contains("..") })
        assertTrue(localResult.rejectedPaths.any { it.contains('\u0000') })
        assertTrue(localResult.rejectedPaths.any { it.startsWith("http://") })
        assertTrue(localResult.rejectedPaths.any { it.startsWith("HTTPS://") })
        assertTrue(localResult.rejectedPaths.any { it.startsWith("rtsp://") })
        assertTrue(localResult.rejectedPaths.any { it.startsWith("ftp://") })

        val onlineOptInResult = manager.importM3u8(craftedM3u, localOnlyMode = false)
        assertFalse(
            "Incluso con localOnlyMode=false debe bloquear path traversal",
            onlineOptInResult.paths.any { it.contains("..") }
        )
        assertFalse(
            "Incluso con localOnlyMode=false debe bloquear bytes nulos",
            onlineOptInResult.paths.any { it.contains('\u0000') }
        )
    }

    /**
     * Persona: Camila (38 años), organizando su biblioteca local de alta fidelidad por carpeta,
     * artista, álbum y nivel técnico sin depender de bases de datos externas.
     * Precondiciones: `LocalLibraryManager` con 5 pistas en distintas carpetas, artistas, álbumes
     * y tasas de muestreo (MP3 44.1k, FLAC CD 44.1k, FLAC Studio 96k, WAV Ultra 192k).
     * Acción: Consulta `getFolders()`, `getArtists()`, `getAlbums()` y filtra mediante
     * `LibraryFilter` por carpeta, artista (sin sensibilidad a mayúsculas), álbum y `hiResOnly`.
     * Resultado esperado: Agrupaciones ordenadas y sin duplicados, y filtrado exacto para cada faceta.
     */
    @Test
    fun libraryFiltersAccuratelyByFolderArtistAlbumAndHiRes() {
        val t1 = sampleTrack("1", "Aurora", "Nils Frahm", "Spaces", "/Music/NeoClassical", "/Music/NeoClassical/aurora.flac", AudioFormatCodec.FLAC, 96_000, 24)
        val t2 = sampleTrack("2", "Says", "Nils Frahm", "Spaces", "/Music/NeoClassical", "/Music/NeoClassical/says.flac", AudioFormatCodec.FLAC, 96_000, 24)
        val t3 = sampleTrack("3", "Hammer", "Nils Frahm", "All Melody", "/Music/Studio", "/Music/Studio/hammer.wav", AudioFormatCodec.WAV, 192_000, 24)
        val t4 = sampleTrack("4", "So What", "Miles Davis", "Kind of Blue", "/Music/Jazz", "/Music/Jazz/sowhat.flac", AudioFormatCodec.FLAC, 44_100, 16)
        val t5 = sampleTrack("5", "Podcast Demo", "Camila", "Notas", "/Music/Voice", "/Music/Voice/demo.mp3", AudioFormatCodec.MP3, 44_100, 16)

        val mgr = LocalLibraryManager(listOf(t1, t2, t3, t4, t5))

        assertEquals(listOf("/Music/Jazz", "/Music/NeoClassical", "/Music/Studio", "/Music/Voice"), mgr.getFolders())
        assertEquals(listOf("Camila", "Miles Davis", "Nils Frahm"), mgr.getArtists())
        assertEquals(listOf("All Melody", "Kind of Blue", "Notas", "Spaces"), mgr.getAlbums())

        val byFolder = mgr.filter(LibraryFilter(folderPath = "/Music/NeoClassical"))
        assertEquals(listOf("1", "2"), byFolder.map { it.id })

        val byArtistCaseInsensitive = mgr.filter(LibraryFilter(artist = "nils frahm"))
        assertEquals(listOf("1", "2", "3"), byArtistCaseInsensitive.map { it.id })

        val byAlbumCaseInsensitive = mgr.filter(LibraryFilter(album = "kind of blue"))
        assertEquals(listOf("4"), byAlbumCaseInsensitive.map { it.id })

        val byCombined = mgr.filter(
            LibraryFilter(artist = "Nils Frahm", hiResOnly = true, minSampleRateHz = 176_400)
        )
        assertEquals(listOf("3"), byCombined.map { it.id })
        assertEquals(HiResTier.HI_RES_ULTRA, byCombined.first().hiResTier)
    }

    /**
     * Persona: Camila (38 años), respaldando sus pistas favoritas en un archivo JSON local legible
     * y auditando que la serialización/deserialización no pierda datos ni introduzca entradas vacías.
     * Precondiciones: `LocalLibraryManager` con conjunto de favoritos que incluye caracteres
     * especiales y Unicode, además de un conjunto vacío y JSON con valores en blanco.
     * Acción: Ejecuta `exportFavoritesJson`, valida los campos JSON con `SimpleJson.parseObject`
     * y reimporta con `importFavoritesJson`.
     * Resultado esperado: Round-trip fiel de IDs, esquema `sonora-oboe-favorites-v1`, orden
     * determinista y descarte de IDs vacíos o nulos.
     */
    @Test
    fun favoritesJsonRoundTripPreservesIdsSpecialCharsAndEmptyState() {
        val mgr = LocalLibraryManager()
        val favorites = linkedSetOf("track-03", "ñandú/\"quote\"", "track-01", "album\\2026:01")

        val json = mgr.exportFavoritesJson(favorites)
        val parsedObj = SimpleJson.parseObject(json)
        assertEquals("sonora-oboe-favorites-v1", parsedObj["schema"])
        assertEquals(4L, parsedObj["count"])

        val restored = mgr.importFavoritesJson(json)
        assertEquals(favorites, restored)

        val emptyJson = mgr.exportFavoritesJson(emptySet())
        assertTrue(mgr.importFavoritesJson(emptyJson).isEmpty())

        val dirtyJson = """{"schema":"sonora-oboe-favorites-v1","favorites":["ok-1","",null,"   ","ok-2"]}"""
        assertEquals(setOf("ok-1", "ok-2"), mgr.importFavoritesJson(dirtyJson))
    }

    /**
     * Persona: Camila (38 años), escaneando una tarjeta microSD que contiene descargas incompletas
     * y archivos de 0 bytes tras un fallo de copia, esperando estabilidad total sin cierres forzados.
     * Precondiciones: Arreglos de bytes vacíos, de menos de 4 bytes y encabezados truncados de FLAC,
     * WAV y MP3.
     * Acción: Llama a `AudioHeaderParser.parse(...)` con cada muestra incompleta.
     * Resultado esperado: Cada llamada retorna `AudioParseResult.Failure` con mensaje no vacío y
     * cero excepciones no controladas.
     */
    @Test
    fun audioHeaderParserHandlesEmptyAndTruncatedBytesSafely() {
        val samples = listOf(
            ByteArray(0),
            byteArrayOf(0x00),
            byteArrayOf(0x66, 0x4C, 0x61), // "fLa"
            "fLaC\u0000\u0000\u0000\u0022".toByteArray(Charsets.US_ASCII), // FLAC < 42 bytes
            "RIFF\u0024\u0000\u0000\u0000WAVE".toByteArray(Charsets.US_ASCII), // WAV < 44 bytes
            "RIFF\u0024\u0000\u0000\u0000WAVEfmt ".toByteArray(Charsets.US_ASCII), // WAV truncado en fmt
            byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0, 0, 0, 0, 10), // ID3 sin frame MP3
            byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte()) // Sync MP3 truncado (3 bytes)
        )

        samples.forEachIndexed { idx, bytes ->
            val res = AudioHeaderParser.parse(bytes, extractWavMonoSamples = true)
            assertTrue("Muestra truncada #$idx debía devolver Failure, obtuvo $res", res is AudioParseResult.Failure)
            val reason = (res as AudioParseResult.Failure).reason
            assertTrue("El motivo de fallo #$idx no debe estar vacío", reason.isNotBlank())
        }
    }

    /**
     * Persona: Camila (38 años), protegiendo su reproductor frente a archivos con encabezados
     * binarios corruptos (valores fuera de rango en FLAC, WAV y MP3).
     * Precondiciones: Encabezados corruptos de FLAC (longitud de bloque excedida, tasa de muestreo 0),
     * WAV (formato desconocido `0x9999`, `chunkSize` negativo, `blockAlign=0`) y MP3 (bits
     * reservados de versión, bitrate `15` y sample rate `3` inválidos).
     * Acción: Ejecuta `AudioHeaderParser.parse(...)` sobre todas las muestras corruptas.
     * Resultado esperado: Todos los casos retornan `AudioParseResult.Failure` sin excepciones.
     */
    @Test
    fun audioHeaderParserRejectsCorruptFlacWavAndMp3HeadersWithoutCrashing() {
        // 1. FLAC con STREAMINFO de 34 bytes pero sampleRate = 0
        val flacZeroSr = buildFlacBytes(sampleRateHz = 0, channels = 2, bitDepth = 24, totalSamples = 1000L)

        // 2. FLAC con bloque metadata cuyo tamaño excede el arreglo de bytes
        val flacOverrun = ByteArray(48)
        "fLaC".toByteArray(Charsets.US_ASCII).copyInto(flacOverrun, 0)
        flacOverrun[4] = 0x80.toByte()
        flacOverrun[5] = 0x01 // length = 0x010000 = 65536 > 48
        flacOverrun[6] = 0x00
        flacOverrun[7] = 0x00

        // 3. WAV con audioFormat no soportado (0x9999)
        val wavUnsupportedFmt = buildMinimalWavHeader(
            audioFormat = 0x9999,
            channels = 2,
            sampleRateHz = 48_000,
            bitDepth = 16,
            blockAlign = 4,
            fmtChunkSize = 16,
            dataChunkSize = 4
        )

        // 4. WAV con chunkSize negativo en 'fmt '
        val wavNegativeChunk = buildMinimalWavHeader(
            audioFormat = 1,
            channels = 2,
            sampleRateHz = 48_000,
            bitDepth = 16,
            blockAlign = 4,
            fmtChunkSize = -1,
            dataChunkSize = 4
        )

        // 5. WAV con blockAlign=0 y bitDepth=4 (<8 -> bytesPerFrame=0)
        val wavZeroBlockAlign = buildMinimalWavHeader(
            audioFormat = 1,
            channels = 2,
            sampleRateHz = 48_000,
            bitDepth = 4,
            blockAlign = 0,
            fmtChunkSize = 16,
            dataChunkSize = 4
        )

        // 6. MP3 con header corrupto (bitrateIdx = 15, sampleRateIdx = 3)
        val mp3BadHeader = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0xFC.toByte(), 0x00)

        // 7. Bytes aleatorios sin firma mágica
        val unknownBytes = ByteArray(64) { (it * 37).toByte() }

        val corruptCases = listOf(
            "flacZeroSr" to flacZeroSr,
            "flacOverrun" to flacOverrun,
            "wavUnsupportedFmt" to wavUnsupportedFmt,
            "wavNegativeChunk" to wavNegativeChunk,
            "wavZeroBlockAlign" to wavZeroBlockAlign,
            "mp3BadHeader" to mp3BadHeader,
            "unknownBytes" to unknownBytes
        )

        for ((name, bytes) in corruptCases) {
            val res = AudioHeaderParser.parse(bytes, extractWavMonoSamples = true)
            assertTrue("Caso corrupto '$name' debía devolver Failure, obtuvo $res", res is AudioParseResult.Failure)
        }
    }

    /**
     * Persona: Camila (38 años), realizando pruebas de seguridad binaria (fuzzing dirigido) sobre
     * longitudes enteras máximas (`Int.MAX_VALUE`) en chunks WAV y bloques VORBIS_COMMENT de FLAC.
     * Precondiciones: (a) Archivo WAV cuyo chunk `fmt ` declara `chunkSize = Int.MAX_VALUE` (`0x7FFFFFFF`);
     * (b) Archivo FLAC válido en `STREAMINFO` con un bloque `VORBIS_COMMENT` cuyo `vendorLen = Int.MAX_VALUE`.
     * Acción: Invoca `AudioHeaderParser.parse(...)` sobre ambos archivos malformados.
     * Resultado esperado: Según el contrato de `AudioParseResult` (evitar excepciones no controladas
     * en archivos corruptos), `parse` debe retornar `AudioParseResult` limpiamente sin lanzar
     * `IndexOutOfBoundsException` ni `StringIndexOutOfBoundsException` por desbordamiento de enteros.
     */
    @Test
    fun audioHeaderParserResistsIntegerOverflowInMaliciousWavChunkAndFlacVorbisLengths() {
        val errors = ArrayList<String>()

        val maliciousWav = buildMinimalWavHeader(
            audioFormat = 1,
            channels = 2,
            sampleRateHz = 48_000,
            bitDepth = 16,
            blockAlign = 4,
            fmtChunkSize = Int.MAX_VALUE,
            dataChunkSize = 4
        )
        try {
            val wavResult = AudioHeaderParser.parse(maliciousWav)
            assertNotNull(wavResult)
        } catch (t: Throwable) {
            errors.add("WAV(chunkSize=Int.MAX_VALUE) -> ${t::class.java.simpleName}: ${t.message}")
        }

        val maliciousFlacVendor = buildFlacWithCorruptVorbisVendorLength(Int.MAX_VALUE)
        try {
            val flacResult = AudioHeaderParser.parse(maliciousFlacVendor)
            assertNotNull(flacResult)
        } catch (t: Throwable) {
            errors.add("FLAC(vendorLen=Int.MAX_VALUE) -> ${t::class.java.simpleName}: ${t.message}")
        }

        val maliciousFlacItem = buildFlacWithCorruptVorbisItemLength(Int.MAX_VALUE)
        try {
            val flacItemResult = AudioHeaderParser.parse(maliciousFlacItem)
            assertNotNull(flacItemResult)
        } catch (t: Throwable) {
            errors.add("FLAC(itemLen=Int.MAX_VALUE) -> ${t::class.java.simpleName}: ${t.message}")
        }

        if (errors.isNotEmpty()) {
            fail("AudioHeaderParser.parse lanzó excepciones no controladas por desbordamiento de enteros: ${errors.joinToString(" | ")}")
        }
    }

    /**
     * Persona: Camila (38 años), verificando que los archivos íntegros FLAC, WAV y MP3 de su
     * biblioteca local se analizan con precisión técnica y metadatos completos.
     * Precondiciones: Encabezados sintéticos válidos de FLAC 24-bit/96kHz con Vorbis comments,
     * WAV IEEE float32 48kHz estéreo y MP3 MPEG-1 Layer III 320 kbps con cabecera ID3v2 vacía.
     * Acción: Invoca `AudioHeaderParser.parse(...)` para cada formato.
     * Resultado esperado: Todos retornan `AudioParseResult.Success` con tasas de muestreo,
     * canales, profundidad de bits y etiquetas exactas.
     */
    @Test
    fun audioHeaderParserParsesValidFlacWavAndMp3HeadersDeterministically() {
        val flac = buildFlacBytes(
            sampleRateHz = 96_000,
            channels = 2,
            bitDepth = 24,
            totalSamples = 96_000L * 60L,
            comments = mapOf(
                "TITLE" to "Clair de Lune",
                "ARTIST" to "Debussy",
                "ALBUM" to "Suite Bergamasque",
                "ISRC" to "FRMIT2600042",
                "LYRICS" to "[00:01.00]Instrumental"
            )
        )
        val flacRes = AudioHeaderParser.parse(flac) as AudioParseResult.Success
        assertEquals(AudioFormatCodec.FLAC, flacRes.header.codec)
        assertEquals(96_000, flacRes.header.sampleRateHz)
        assertEquals(24, flacRes.header.bitDepth)
        assertEquals(2, flacRes.header.channels)
        assertEquals(60_000L, flacRes.header.durationMs)
        assertEquals("Clair de Lune", flacRes.header.title)
        assertEquals("Debussy", flacRes.header.artist)
        assertEquals("Suite Bergamasque", flacRes.header.album)
        assertEquals("FRMIT2600042", flacRes.header.isrc)

        val wav = buildMinimalWavHeader(
            audioFormat = 3, // IEEE float32
            channels = 2,
            sampleRateHz = 48_000,
            bitDepth = 32,
            blockAlign = 8,
            fmtChunkSize = 16,
            dataChunkSize = 16
        )
        val wavRes = AudioHeaderParser.parse(wav, extractWavMonoSamples = true) as AudioParseResult.Success
        assertEquals(AudioFormatCodec.WAV, wavRes.header.codec)
        assertEquals(48_000, wavRes.header.sampleRateHz)
        assertEquals(32, wavRes.header.bitDepth)
        assertEquals(2, wavRes.header.channels)
        assertEquals(2L, wavRes.header.totalFrames)
        assertEquals(2, wavRes.header.pcmSamplesMono.size)

        // ID3v2 (tagSize=0, 10 bytes) + MPEG-1 Layer III, 320 kbps (idx=14), 44100 Hz (idx=0), stereo (mode=0)
        val mp3 = ByteArray(10 + 1024)
        mp3[0] = 'I'.code.toByte()
        mp3[1] = 'D'.code.toByte()
        mp3[2] = '3'.code.toByte()
        mp3[3] = 3
        mp3[10] = 0xFF.toByte()
        mp3[11] = 0xFB.toByte() // MPEG-1, Layer III
        mp3[12] = 0xE0.toByte() // bitrateIdx=14 (320kbps), sampleRateIdx=0 (44100Hz)
        mp3[13] = 0x00          // Stereo
        val mp3Res = AudioHeaderParser.parse(mp3) as AudioParseResult.Success
        assertEquals(AudioFormatCodec.MP3, mp3Res.header.codec)
        assertEquals(44_100, mp3Res.header.sampleRateHz)
        assertEquals(320, mp3Res.header.bitrateKbps)
        assertEquals(2, mp3Res.header.channels)
    }

    private fun sampleTrack(
        id: String,
        title: String,
        artist: String,
        album: String,
        folder: String,
        filePath: String,
        codec: AudioFormatCodec,
        sampleRateHz: Int,
        bitDepth: Int,
        durationMs: Long = 180_000L
    ): AudioTrack = AudioTrack(
        id = id,
        title = title,
        artist = artist,
        album = album,
        folderPath = folder,
        filePath = filePath,
        codec = codec,
        sampleRateHz = sampleRateHz,
        bitDepth = bitDepth,
        channels = 2,
        bitrateKbps = if (codec.isLossless) 2304 else 320,
        durationMs = durationMs
    )

    private fun buildSineSamples(sampleCount: Int, sampleRateHz: Int, freqHz: Double, amplitude: Double): FloatArray =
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
            val vendor = "SonoraOboeQA".toByteArray(Charsets.UTF_8)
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

    private fun buildFlacWithCorruptVorbisVendorLength(vendorLength: Int): ByteArray {
        val base = buildFlacBytes(48_000, 2, 24, 48_000L)
        // Clear isLast flag on STREAMINFO
        base[4] = 0x00
        val vorbisPayload = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(vendorLength)
            .putInt(0)
            .putInt(0)
            .array()
        val header = byteArrayOf((0x80 or 4).toByte(), 0, 0, vorbisPayload.size.toByte())
        return base + header + vorbisPayload
    }

    private fun buildFlacWithCorruptVorbisItemLength(itemLength: Int): ByteArray {
        val base = buildFlacBytes(48_000, 2, 24, 48_000L)
        base[4] = 0x00
        val vorbisPayload = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0) // vendorLen = 0
            .putInt(1) // comment count = 1
            .putInt(itemLength) // malicious itemLen
            .putInt(0)
            .array()
        val header = byteArrayOf((0x80 or 4).toByte(), 0, 0, vorbisPayload.size.toByte())
        return base + header + vorbisPayload
    }

    private fun buildMinimalWavHeader(
        audioFormat: Int,
        channels: Int,
        sampleRateHz: Int,
        bitDepth: Int,
        blockAlign: Int,
        fmtChunkSize: Int,
        dataChunkSize: Int
    ): ByteArray {
        val safeData = dataChunkSize.coerceAtLeast(0)
        val totalSize = 44 + safeData
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(totalSize - 8)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(fmtChunkSize)
        buf.putShort(audioFormat.toShort())
        buf.putShort(channels.toShort())
        buf.putInt(sampleRateHz)
        buf.putInt(sampleRateHz * blockAlign)
        buf.putShort(blockAlign.toShort())
        buf.putShort(bitDepth.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(safeData)
        return buf.array()
    }
}
