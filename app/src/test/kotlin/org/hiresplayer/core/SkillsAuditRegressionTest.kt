// SPDX-License-Identifier: MIT
package org.hiresplayer.core

import org.hiresplayer.core.audio.AudioBufferBounds
import org.hiresplayer.core.lyrics.LyricLayoutEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Documented regression tests covering findings from the multi-skill audit:
 * - `frontend-master-architect` (WCAG 2.2 AA touch targets, focus rings, non-destructive UI)
 * - `unslop` (dead file cleanup, no truncation at large font sizes, clean copy)
 * - `android-kotlin-hub` (`edge-to-edge`, `android-jni-security`, `anr-audit-and-fix`, `android-permissions-security`)
 */
class SkillsAuditRegressionTest {

    private fun projectRoot(): File {
        val prop = System.getProperty("sonora.project.root") ?: "/home/antigravity/oboe-hires-player"
        return File(prop)
    }

    /**
     * Escenario: Envoltura dinámica de un verso largo a 32sp en pantalla estrecha (360dp).
     * Esperado: Conserva el 100% de las palabras (> 2 filas permitidas, cero truncamiento)
     * y ninguna fila excede maxWidthPx.
     */
    @Test
    fun lyricLayoutEngineWrapsLongVerseAt32SpWithoutTruncation() {
        val verse = "Escucha cada armónico abierto sobre veinte kilohercios sin recorte ni compresión artificial en tu teléfono"
        val charWidthPx = 19f // ~32sp glyph width approximation
        val maxWidthPx = 260f
        val rows = LyricLayoutEngine.wrapText(verse, maxWidthPx) { it.length * charWidthPx }

        assertTrue("Un verso largo a 32sp debe envolver en > 2 líneas, obtuvo ${rows.size}", rows.size > 2)
        val reconstructed = rows.joinToString(" ")
        assertEquals("Cero palabras perdidas o truncadas", verse, reconstructed)
        rows.forEach { row ->
            assertTrue("Fila '$row' excede ancho máximo $maxWidthPx", row.length * charWidthPx <= maxWidthPx + 0.01f)
        }
    }

    /**
     * Escenario: Palabra ultra-larga sin espacios frente a viewport estrecho.
     * Esperado: División limpia por caracteres sin desbordamiento ni pérdida de caracteres.
     */
    @Test
    fun lyricLayoutEngineBreaksOversizedSingleWordCleanly() {
        val longToken = "Supercalifragilisticoespialidoso"
        val maxWidthPx = 120f
        val charW = 15f
        val rows = LyricLayoutEngine.wrapText(longToken, maxWidthPx) { it.length * charW }

        assertTrue(rows.size >= 4)
        assertEquals(longToken, rows.joinToString(""))
        rows.forEach { row ->
            assertTrue("Segmento '$row' excede $maxWidthPx", row.length * charW <= maxWidthPx + 0.01f)
        }
    }

    /**
     * Escenario: Apilado vertical y hit-testing con bloques de distinta cantidad de líneas.
     * Esperado: Cero superposición (next.topY >= prev.bottomY), altura táctil >= 48dp y hit-test exacto.
     */
    @Test
    fun lyricLayoutEngineStacksBlocksWithoutOverlapAndSupportsExactHitTest() {
        val lines = listOf(
            "Corto",
            "Verso bastante largo que ocupa varias líneas seguidas en pantalla estrecha con letra grande",
            "Otro verso breve",
            "Línea final de prueba"
        )
        val minTouchPx = 48f
        val blocks = LyricLayoutEngine.computeBlocks(
            lines = lines,
            activeIndex = 1,
            maxWidthPx = 220f,
            activeTextSizePx = 32f,
            inactiveTextSizePx = 28f,
            verseGapPx = 16f,
            minTouchHeightPx = minTouchPx,
            measureActive = { it.length * 18f },
            measureInactive = { it.length * 15f }
        )

        assertEquals(lines.size, blocks.size)
        for (i in blocks.indices) {
            assertTrue("Bloque #$i menor a altura táctil mínima", blocks[i].heightPx >= minTouchPx - 0.01f)
            if (i < blocks.lastIndex) {
                assertTrue(
                    "Superposición entre bloque #$i (${blocks[i].bottomY}) y #${i + 1} (${blocks[i + 1].topY})",
                    blocks[i + 1].topY >= blocks[i].bottomY - 0.01f
                )
            }
            val hit = LyricLayoutEngine.findLineIndexAtY(blocks, blocks[i].centerY)
            assertEquals("Hit-test exacto para bloque #$i", i, hit)
        }
        assertEquals(-1, LyricLayoutEngine.findLineIndexAtY(blocks, -10f))
        assertEquals(-1, LyricLayoutEngine.findLineIndexAtY(blocks, blocks.last().bottomY + 10f))
        val midY = LyricLayoutEngine.centerYForScrollIndex(blocks, 0.5f)
        assertTrue(midY > blocks[0].centerY && midY < blocks[1].centerY)
    }

    /**
     * Escenario: Validación de límites JNI (`AudioBufferBounds`) contra overflow y lecturas fuera de rango.
     * Esperado: Rechaza dimensiones inválidas, Int.MAX_VALUE * 2, y arreglos más pequeños que numFrames * ch.
     */
    @Test
    fun audioBufferBoundsPreventsOverflowAndOutOfBoundsRequests() {
        assertEquals(0, AudioBufferBounds.validatePushFrames(0, 100, 2))
        assertEquals(0, AudioBufferBounds.validatePushFrames(200, 0, 2))
        assertEquals(0, AudioBufferBounds.validatePushFrames(200, -10, 2))
        assertEquals(0, AudioBufferBounds.validatePushFrames(200, 10, 0))
        assertEquals(0, AudioBufferBounds.validatePushFrames(200, Int.MAX_VALUE, 2))
        assertEquals(0, AudioBufferBounds.validatePushFrames(500_000, AudioBufferBounds.MAX_PUSH_FRAMES + 1, 2))

        // Clamps safely when array holds fewer frames than requested
        assertEquals(50, AudioBufferBounds.validatePushFrames(100, 80, 2))
        assertFalse(AudioBufferBounds.isValidPushRequest(100, 80, 2))
        assertTrue(AudioBufferBounds.isValidPushRequest(100, 50, 2))

        // Capture clamping
        assertEquals(0, AudioBufferBounds.clampCaptureSamples(-50))
        assertEquals(1024, AudioBufferBounds.clampCaptureSamples(1024))
        assertEquals(AudioBufferBounds.MAX_CAPTURE_SAMPLES, AudioBufferBounds.clampCaptureSamples(Int.MAX_VALUE))
    }

    /**
     * Escenario: Regresión de `edge-to-edge`, `android-permissions-security`, `anr-audit-and-fix`
     * y limpieza de código muerto (`MasteringPlatterView.kt`).
     * Esperado: Todos los arreglos críticos presentes en manifest, servicio y MainActivity.
     */
    @Test
    fun androidManifestServiceAndMainActivityPassSkillsAuditChecks() {
        val root = projectRoot()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertTrue(
            "MainActivity debe declarar android:windowSoftInputMode=\"adjustResize\"",
            manifest.contains("android:windowSoftInputMode=\"adjustResize\"")
        )

        val deadView = File(root, "app/src/main/kotlin/org/hiresplayer/android/ui/MasteringPlatterView.kt")
        assertFalse("MasteringPlatterView.kt huérfano debe haberse eliminado", deadView.exists())

        val service = File(root, "app/src/main/kotlin/org/hiresplayer/android/service/PlaybackForegroundService.kt")
            .readText(Charsets.UTF_8)
        assertTrue(
            "PlaybackForegroundService debe pasar FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK en startForeground",
            service.contains("FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK")
        )

        val mainActivity = File(root, "app/src/main/kotlin/org/hiresplayer/android/ui/MainActivity.kt")
            .readText(Charsets.UTF_8)
        assertTrue("MainActivity debe registrar setOnApplyWindowInsetsListener", mainActivity.contains("setOnApplyWindowInsetsListener"))
        assertTrue("MainActivity debe usar shouldShowRequestPermissionRationale", mainActivity.contains("shouldShowRequestPermissionRationale"))
        assertTrue("MainActivity debe abrir Ajustes tras denegación permanente", mainActivity.contains("ACTION_APPLICATION_DETAILS_SETTINGS"))
        assertTrue("MainActivity debe cerrar audioBridge en onDestroy", mainActivity.contains("audioBridge.closeStream()"))
        assertTrue("MainActivity debe exponer los 5 presets de EqualizerPreset.DEFAULTS", mainActivity.contains("EqualizerPreset.DEFAULTS.forEachIndexed"))
        assertFalse("No debe usar rebuildUi() dentro de botones de filtro/modo de biblioteca", mainActivity.contains("libraryFilterMode = modeIdx\n                rebuildUi()"))
        assertFalse("No debe truncar presets EQ con take(4)", mainActivity.contains("EqualizerPreset.DEFAULTS.take(4)"))
    }

    /**
     * Escenario: Regresión de `android-jni-security` sobre el puente nativo C++.
     * Esperado: Validación explícita de `GetArrayLength`, `ExceptionCheck()`, `DeleteLocalRef`,
     * captura `std::exception` y hardening de visibilidad en CMakeLists.txt.
     */
    @Test
    fun nativeJniBridgeAndCmakeEnforceSecurityHardening() {
        val root = projectRoot()
        val bridge = File(root, "app/src/main/cpp/NativeAudioBridge.cpp").readText(Charsets.UTF_8)
        assertTrue("NativeAudioBridge debe verificar GetArrayLength", bridge.contains("GetArrayLength"))
        assertTrue("NativeAudioBridge debe verificar ExceptionCheck()", bridge.contains("ExceptionCheck()"))
        assertTrue("NativeAudioBridge debe liberar referencias locales con DeleteLocalRef", bridge.contains("DeleteLocalRef"))
        assertTrue("NativeAudioBridge debe capturar std::exception antes de cruzar JNI", bridge.contains("catch (const std::exception&"))
        assertTrue("NativeAudioBridge debe validar numFrames * channels sin overflow", bridge.contains("requiredSamples"))

        val cmake = File(root, "app/src/main/cpp/CMakeLists.txt").readText(Charsets.UTF_8)
        assertTrue("CMakeLists debe incluir -fvisibility=hidden", cmake.contains("-fvisibility=hidden"))
        assertTrue("CMakeLists debe incluir -Wl,--exclude-libs,ALL", cmake.contains("-Wl,--exclude-libs,ALL"))
    }
}
