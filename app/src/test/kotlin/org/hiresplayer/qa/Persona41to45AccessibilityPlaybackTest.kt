// SPDX-License-Identifier: MIT
package org.hiresplayer.qa

import org.hiresplayer.core.audio.InMemoryOboeSimulator
import org.hiresplayer.core.compliance.MitLocalStandardsValidator
import org.hiresplayer.core.library.LibraryFilter
import org.hiresplayer.core.library.LocalLibraryManager
import org.hiresplayer.core.lyrics.LrcParser
import org.hiresplayer.core.lyrics.LyricsScrollController
import org.hiresplayer.core.lyrics.ParsedLyrics
import org.hiresplayer.core.model.AccessibilityConfig
import org.hiresplayer.core.model.AudioFormatCodec
import org.hiresplayer.core.model.AudioTrack
import org.hiresplayer.core.model.PlaybackState
import org.hiresplayer.core.model.RepeatMode
import org.hiresplayer.core.player.PlayerController
import org.hiresplayer.core.player.PlayerSnapshot
import org.hiresplayer.core.player.PlayerStateListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * Suite QA para el arquetipo **Roberto, 44 años** (rango 41–45 años: Accesibilidad,
 * ergonomía visual y sesiones prolongadas en SonoraOboe).
 */
class Persona41to45AccessibilityPlaybackTest {

    /**
     * - Persona: Roberto, 44 años, ingeniero con presbicia leve que lee letras de noche.
     * - Precondiciones: Configuración inicial por defecto de [AccessibilityConfig] (18sp) e instancias extremas fuera de rango.
     * - Acción: Aumenta el tamaño de fuente por pasos de 2sp hasta superar el límite superior, luego disminuye hasta intentar bajar del mínimo, y evalúa clamping directo.
     * - Resultado esperado: El tamaño queda estrictamente acotado a `[14sp..32sp]` (`MIN_FONT_SP`..`MAX_FONT_SP`) sin desbordamientos.
     */
    @Test
    fun robertoScalesLyricsFontWithinAccessibleBounds() {
        var cfg = AccessibilityConfig()
        assertEquals(18f, cfg.clampedFontSizeSp, 0.001f)

        // Incrementar en pasos de 2sp más allá de 32sp debe detenerse en 32sp
        repeat(12) {
            cfg = cfg.withIncreasedFont(2f)
        }
        assertEquals(AccessibilityConfig.MAX_FONT_SP, cfg.lyricsFontSizeSp, 0.001f)
        assertEquals(32f, cfg.clampedFontSizeSp, 0.001f)

        // Decrementar en pasos de 2sp más allá de 14sp debe detenerse en 14sp
        repeat(15) {
            cfg = cfg.withDecreasedFont(2f)
        }
        assertEquals(AccessibilityConfig.MIN_FONT_SP, cfg.lyricsFontSizeSp, 0.001f)
        assertEquals(14f, cfg.clampedFontSizeSp, 0.001f)

        // Valores iniciales fuera de rango se acotan vía clampedFontSizeSp
        val tooSmall = AccessibilityConfig(lyricsFontSizeSp = 8f)
        val tooLarge = AccessibilityConfig(lyricsFontSizeSp = 48f)
        assertEquals(14f, tooSmall.clampedFontSizeSp, 0.001f)
        assertEquals(32f, tooLarge.clampedFontSizeSp, 0.001f)

        // Paso personalizado desde un valor intermedio
        val mid = AccessibilityConfig(lyricsFontSizeSp = 25f).withIncreasedFont(10f)
        assertEquals(32f, mid.clampedFontSizeSp, 0.001f)
    }

    /**
     * - Persona: Roberto, 44 años, alternando entre tableta vertical y pantalla dividida compacta.
     * - Precondiciones: Documento LRC sincronizado con 50 líneas y [LyricsScrollController] posicionado en mitad de la canción.
     * - Acción: Invoca `computeWindow` con fuentes de `14sp`, `22sp` y `32sp` en un viewport de `600dp`, además de viewports extremos (`120dp` y `2400dp`) y letras vacías.
     * - Resultado esperado: A mayor tamaño de fuente menor cantidad de líneas visibles (`14sp > 22sp > 32sp`), respetando el rango `[3..40]` líneas visibles y manejando letras vacías sin fallos.
     */
    @Test
    fun robertoLyricsWindowAdaptsLineCountAcrossFontSizesAndViewports() {
        val lyrics = buildSyncedLyrics(lineCount = 50, stepMs = 2_000L)
        val controller = LyricsScrollController(lyrics)
        val playbackPosMs = 50_000L // línea 25 activa

        val smallWin = controller.computeWindow(
            playbackPositionMs = playbackPosMs,
            viewportHeightDp = 600f,
            accessibility = AccessibilityConfig(lyricsFontSizeSp = 14f)
        )
        val mediumWin = controller.computeWindow(
            playbackPositionMs = playbackPosMs,
            viewportHeightDp = 600f,
            accessibility = AccessibilityConfig(lyricsFontSizeSp = 22f)
        )
        val largeWin = controller.computeWindow(
            playbackPositionMs = playbackPosMs,
            viewportHeightDp = 600f,
            accessibility = AccessibilityConfig(lyricsFontSizeSp = 32f)
        )

        // lineHeightDp = font * 2.1f -> 600/29.4 = 20, 600/46.2 = 12, 600/67.2 = 8
        assertEquals(20, smallWin.lines.size)
        assertEquals(12, mediumWin.lines.size)
        assertEquals(8, largeWin.lines.size)
        assertTrue(smallWin.lines.size > mediumWin.lines.size)
        assertTrue(mediumWin.lines.size > largeWin.lines.size)
        assertEquals(25, largeWin.activeLineIndex)
        assertTrue(largeWin.activeLineIndex in largeWin.startIndex..largeWin.endIndexInclusive)

        // Viewport compacto: mínimo 3 líneas visibles
        val compactWin = controller.computeWindow(
            playbackPositionMs = playbackPosMs,
            viewportHeightDp = 120f,
            accessibility = AccessibilityConfig(lyricsFontSizeSp = 32f)
        )
        assertEquals(3, compactWin.lines.size)

        // Viewport gigante: máximo 40 líneas visibles
        val hugeWin = controller.computeWindow(
            playbackPositionMs = playbackPosMs,
            viewportHeightDp = 2_400f,
            accessibility = AccessibilityConfig(lyricsFontSizeSp = 14f)
        )
        assertEquals(40, hugeWin.lines.size)

        // Letras vacías: devuelve ventana vacía segura
        val emptyController = LyricsScrollController(ParsedLyrics())
        val emptyWin = emptyController.computeWindow(5_000L, 600f, AccessibilityConfig(lyricsFontSizeSp = 28f))
        assertTrue(emptyWin.lines.isEmpty())
        assertEquals(-1, emptyWin.activeLineIndex)
        assertEquals(-1, emptyWin.endIndexInclusive)
    }

    /**
     * - Persona: Roberto, 44 años, sensible al deslumbramiento y mareo por animaciones rápidas en sesiones nocturnas.
     * - Precondiciones: Preferencias por defecto de [AccessibilityConfig].
     * - Acción: Activa `highContrastMode = true`, `reducedMotion = true` y `largeTouchTargets = true`, y ajusta el tamaño de fuente arriba/abajo.
     * - Resultado esperado: Los flags quedan persistidos con precisión, sobreviven al escalado de fuente y permiten calcular la ventana de letras sin efectos secundarios.
     */
    @Test
    fun robertoTogglesHighContrastReducedMotionAndLargeTouchTargets() {
        val base = AccessibilityConfig()
        assertFalse(base.highContrastMode)
        assertFalse(base.reducedMotion)
        assertFalse(base.largeTouchTargets)

        val nightErgonomic = base.copy(
            lyricsFontSizeSp = 26f,
            highContrastMode = true,
            reducedMotion = true,
            largeTouchTargets = true
        )
        assertTrue(nightErgonomic.highContrastMode)
        assertTrue(nightErgonomic.reducedMotion)
        assertTrue(nightErgonomic.largeTouchTargets)

        val stepped = nightErgonomic.withIncreasedFont(4f).withDecreasedFont(2f)
        assertEquals(28f, stepped.clampedFontSizeSp, 0.001f)
        assertTrue(stepped.highContrastMode)
        assertTrue(stepped.reducedMotion)
        assertTrue(stepped.largeTouchTargets)

        val ctrl = LyricsScrollController(buildSyncedLyrics(12))
        val win = ctrl.computeWindow(8_000L, 500f, stepped)
        assertTrue(win.lines.isNotEmpty())
        assertEquals(4, win.activeLineIndex)
    }

    /**
     * - Persona: Roberto, 44 años, escuchando un álbum en vivo cuyo archivo ELRC llega adelantado o atrasado respecto al audio Hi-Res.
     * - Precondiciones: Letras ELRC con etiqueta `[offset:100]` y palabras temporizadas.
     * - Acción: Aplica nudges de `±50 ms`, prueba los límites extremos `[-10000, +10000] ms`, verifica búsqueda de línea y palabra activa, y ejecuta `onLineTapped`.
     * - Resultado esperado: El offset cambia exactamente en múltiplos de `±50 ms`, se acota a `[-10000, +10000] ms`, desplaza línea/palabra activa y compensa el salto al tocar una línea.
     */
    @Test
    fun robertoFineTunesLyricsSyncOffsetAndTapToSeek() {
        val rawElrc = """
            [ti:Concierto Nocturno]
            [offset:100]
            [00:05.00]<00:05.00>Noche <00:05.50>clara
            [00:10.00]<00:10.00>Sonido <00:10.60>puro
        """.trimIndent()
        val parsed = LrcParser.parse(rawElrc)
        val ctrl = LyricsScrollController(parsed)
        assertEquals(100L, ctrl.getUserOffsetMs())

        // Nudges finos de ±50 ms
        assertEquals(150L, ctrl.nudgeOffsetMs(50L))
        assertEquals(200L, ctrl.nudgeOffsetMs(50L))
        assertEquals(150L, ctrl.nudgeOffsetMs(-50L))

        // Con +500 ms de offset, a los 9550 ms efectivos = 10050 ms -> línea 1, palabra 0
        ctrl.setUserOffsetMs(500L)
        assertEquals(1, ctrl.findActiveLineIndex(9_550L))
        assertEquals(0, ctrl.findActiveWordIndex(1, 9_550L))
        assertEquals(1, ctrl.findActiveWordIndex(1, 10_150L))

        // Al tocar línea 1 (10000 ms) con offset +500 ms, busca a 9500 ms y reactiva auto-scroll
        ctrl.onUserManualScroll(0)
        assertFalse(ctrl.isAutoScrollActive())
        assertEquals(9_500L, ctrl.onLineTapped(1))
        assertTrue(ctrl.isAutoScrollActive())

        // Clamping a límites [-10000, +10000]
        ctrl.setUserOffsetMs(25_000L)
        assertEquals(LyricsScrollController.MAX_OFFSET_MS, ctrl.getUserOffsetMs())
        assertEquals(10_000L, ctrl.nudgeOffsetMs(50L))

        ctrl.setUserOffsetMs(-25_000L)
        assertEquals(LyricsScrollController.MIN_OFFSET_MS, ctrl.getUserOffsetMs())
        assertEquals(-10_000L, ctrl.nudgeOffsetMs(-50L))

        // Al tocar línea 0 (5000 ms) con offset +8000 ms no puede ser negativo -> coerceAtLeast(0)
        ctrl.setUserOffsetMs(8_000L)
        assertEquals(0L, ctrl.onLineTapped(0))

        // Cargar nuevas letras reinicia offset desde metadata
        ctrl.loadLyrics(LrcParser.parse("[offset:-15000]\n[00:01.00]Inicio"))
        assertEquals(-10_000L, ctrl.getUserOffsetMs())
    }

    /**
     * - Persona: Roberto, 44 años, configurando un temporizador de apagado de 30 minutos antes de dormir.
     * - Precondiciones: `PlayerController` reproduciendo con reloj sintético inyectable en `t = 100_000 ms`.
     * - Acción: Inicia temporizador de `1_800_000 ms`, avanza reloj parcialmente, cancela para probar cancelación limpia, reinicia temporizador de `5_000 ms` y vence mediante `advancePlayback`.
     * - Resultado esperado: El tiempo restante decrece con el reloj, la cancelación evita pausa tras la hora original, y al vencer pausa automáticamente el motor Oboe y el estado pasa a `PAUSED`.
     */
    @Test
    fun robertoUsesSleepTimerWithAutoPauseAndCleanCancellation() {
        var nowMs = 100_000L
        val engine = InMemoryOboeSimulator()
        val controller = PlayerController(engine, clockMs = { nowMs })
        controller.setQueue(listOf(makeTrack(1, durationMs = 300_000L)), autoPlay = true)

        // Inicia temporizador de 30 minutos (1_800_000 ms)
        controller.startSleepTimer(1_800_000L)
        assertEquals(1_800_000L, controller.getSnapshot().sleepTimerRemainingMs)

        // Avanza 10 minutos: sigue reproduciendo
        nowMs += 600_000L
        assertFalse(controller.checkSleepTimer())
        assertEquals(1_200_000L, controller.getSnapshot().sleepTimerRemainingMs)
        assertEquals(PlaybackState.PLAYING, controller.getSnapshot().state)

        // Cancelación limpia: aunque pase el plazo original no debe pausar
        controller.cancelSleepTimer()
        assertNull(controller.getSnapshot().sleepTimerRemainingMs)
        nowMs += 2_000_000L
        assertFalse(controller.checkSleepTimer())
        controller.advancePlayback(1_000L)
        assertEquals(PlaybackState.PLAYING, controller.getSnapshot().state)
        assertTrue(controller.getSnapshot().telemetry.isPlaying)

        // Duración <= 0 cancela limpiamente el temporizador
        controller.startSleepTimer(60_000L)
        assertNotNull(controller.getSnapshot().sleepTimerRemainingMs)
        controller.startSleepTimer(0L)
        assertNull(controller.getSnapshot().sleepTimerRemainingMs)

        // Vencimiento automático durante advancePlayback
        controller.startSleepTimer(5_000L)
        nowMs += 5_000L
        controller.advancePlayback(1_000L)
        val afterExpire = controller.getSnapshot()
        assertNull(afterExpire.sleepTimerRemainingMs)
        assertEquals(PlaybackState.PAUSED, afterExpire.state)
        assertFalse(afterExpire.telemetry.isPlaying)
    }

    /**
     * - Persona: Roberto, 44 años, practicando un pasaje acústico repetido con Loop A-B.
     * - Precondiciones: Pista Hi-Res de `180_000 ms` en reproducción.
     * - Acción: Intenta fijar B antes que A, fija A negativo para probar clamping, fija B más allá de la duración, establece Loop `[40_000, 50_000]`, avanza cruzando B, mueve A `>= B` y limpia el loop.
     * - Resultado esperado: Rechaza `B` sin `A` o con `B <= A`, acota A/B a `[0, durationMs]`, envuelve la posición con módulo `(B - A)` al cruzar B y limpia B cuando A supera a B.
     */
    @Test
    fun robertoConfiguresAbLoopWithClampingWrapAroundAndInvalidRejection() {
        val engine = InMemoryOboeSimulator()
        val controller = PlayerController(engine)
        controller.setQueue(listOf(makeTrack(1, durationMs = 180_000L)), autoPlay = true)

        // Rechaza B si A aún no está definido
        assertFalse(controller.setLoopB(20_000L))

        // Clamping de A negativo -> 0 ms y B superior a duración -> 180_000 ms
        controller.setLoopA(-500L)
        assertEquals(0L, controller.getSnapshot().loopAMs)
        assertFalse(controller.setLoopB(0L)) // B == A rechazado
        assertTrue(controller.setLoopB(999_999L))
        assertEquals(180_000L, controller.getSnapshot().loopBMs)

        // Al mover A a 40_000 ms con B = 180_000 ms (B > A), B se conserva; B <= A nuevo sí se limpia
        controller.setLoopA(40_000L)
        assertEquals(180_000L, controller.getSnapshot().loopBMs)
        assertTrue(controller.setLoopB(50_000L))
        assertFalse(controller.setLoopB(40_000L))
        assertFalse(controller.setLoopB(35_000L))
        assertEquals(50_000L, controller.getSnapshot().loopBMs)

        // Wrap-around al cruzar B (48_000 + 4_500 = 52_500 -> 40_000 + (12_500 % 10_000) = 42_500)
        controller.seekTo(48_000L)
        controller.advancePlayback(4_500L)
        assertEquals(42_500L, controller.getSnapshot().positionMs)

        // Mover A >= B invalida B automáticamente
        controller.setLoopA(50_000L)
        assertEquals(50_000L, controller.getSnapshot().loopAMs)
        assertNull(controller.getSnapshot().loopBMs)

        // Limpieza explícita
        controller.clearAbLoop()
        assertNull(controller.getSnapshot().loopAMs)
        assertNull(controller.getSnapshot().loopBMs)
    }

    /**
     * - Persona: Roberto, 44 años, usando el botón "Anterior" durante sesiones largas sin mirar la pantalla.
     * - Precondiciones: Cola de 3 pistas iniciando en índice 1 (`track-2`).
     * - Acción: Ejecuta `previous()` en `3_001 ms` (`> 3000 ms`), en `3_000 ms` (`<= 3000 ms` exacto), en `1_200 ms`, y en índice `0` con `RepeatMode.OFF` y `RepeatMode.ALL`.
     * - Resultado esperado: Con `> 3000 ms` reinicia la pista actual a `0 ms`; con `<= 3000 ms` retrocede a la pista anterior o envuelve al final en `RepeatMode.ALL`.
     */
    @Test
    fun robertoSmartPreviousButtonRestartsAfterThreeSecondsAndRewindsAtOrBeforeBoundary() {
        val engine = InMemoryOboeSimulator()
        val controller = PlayerController(engine)
        val tracks = (1..3).map { makeTrack(it, durationMs = 200_000L) }
        controller.setQueue(tracks, startIndex = 1, autoPlay = true)

        // > 3000 ms (3001 ms): reinicia la pista actual sin cambiar de índice y mantiene PLAYING
        controller.seekTo(PlayerController.RESTART_THRESHOLD_MS + 1L)
        assertTrue(controller.previous())
        assertEquals(1, controller.getSnapshot().currentIndex)
        assertEquals(0L, controller.getSnapshot().positionMs)
        assertEquals(PlaybackState.PLAYING, controller.getSnapshot().state)

        // Exactamente 3000 ms (<= 3000 ms): retrocede a la pista anterior (índice 0) manteniendo PLAYING
        controller.seekTo(PlayerController.RESTART_THRESHOLD_MS)
        assertTrue(controller.previous())
        assertEquals(0, controller.getSnapshot().currentIndex)
        assertEquals(0L, controller.getSnapshot().positionMs)
        assertEquals(PlaybackState.PLAYING, controller.getSnapshot().state)

        // En índice 0 con <= 3000 ms y RepeatMode.OFF: permanece en índice 0
        controller.seekTo(1_200L)
        controller.setRepeatMode(RepeatMode.OFF)
        assertTrue(controller.previous())
        assertEquals(0, controller.getSnapshot().currentIndex)

        // En índice 0 con <= 3000 ms y RepeatMode.ALL: envuelve al último índice (2)
        controller.setRepeatMode(RepeatMode.ALL)
        controller.seekTo(500L)
        assertTrue(controller.previous())
        assertEquals(2, controller.getSnapshot().currentIndex)
        assertEquals(0L, controller.getSnapshot().positionMs)
    }

    /**
     * - Persona: Roberto, 44 años, curando sus pistas favoritas y revisando su historial reciente tras el fin de semana.
     * - Precondiciones: `PlayerController` con cola de 65 pistas y `LocalLibraryManager`.
     * - Acción: Alterna favoritos, exporta e importa favoritos en JSON local, reproduce secuencialmente las 65 pistas y vuelve a reproducir una pista antigua incluida en el historial.
     * - Resultado esperado: Los favoritos sobreviven al round-trip JSON local sin pérdida, el historial reciente se acota estrictamente a 50 elementos en orden más-reciente-primero y deduplica al re-reproducir.
     */
    @Test
    fun robertoPersistsFavoritesAndCapsRecentHistoryAtFiftyItems() {
        val engine = InMemoryOboeSimulator()
        val controller = PlayerController(engine)
        val tracks = (1..65).map { makeTrack(it, durationMs = 120_000L) }
        val lib = LocalLibraryManager(tracks)

        // Favoritos: toggle + persistencia JSON local
        assertTrue(controller.toggleFavorite("track-005"))
        assertTrue(controller.toggleFavorite("track-042"))
        assertTrue(controller.toggleFavorite("track-060"))
        assertFalse(controller.toggleFavorite("track-042")) // quita track-042

        val exportedJson = lib.exportFavoritesJson(controller.getSnapshot().favoriteTrackIds)
        assertTrue(exportedJson.contains("sonora-oboe-favorites-v1"))
        val restoredSet = lib.importFavoritesJson(exportedJson)
        assertEquals(setOf("track-005", "track-060"), restoredSet)

        // Restaurar en un nuevo controlador (simulando reinicio de app)
        val restoredController = PlayerController(InMemoryOboeSimulator())
        restoredController.setFavorites(restoredSet)
        assertEquals(setOf("track-005", "track-060"), restoredController.getSnapshot().favoriteTrackIds)

        // Reproducir 65 pistas distintas: historial acotado a 50
        restoredController.setQueue(tracks, startIndex = 0, autoPlay = true)
        for (i in 1 until tracks.size) {
            assertTrue(restoredController.next())
        }
        val snapAfter65 = restoredController.getSnapshot()
        assertEquals(PlayerController.MAX_RECENT_ITEMS, snapAfter65.recentTrackIds.size)
        assertEquals("track-065", snapAfter65.recentTrackIds.first())
        assertEquals("track-016", snapAfter65.recentTrackIds.last())
        assertFalse(snapAfter65.recentTrackIds.contains("track-001"))

        // Re-reproducir "track-020" (que estaba dentro de los 50): sube al frente sin duplicar
        restoredController.setQueue(tracks, startIndex = 19, autoPlay = true)
        val snapReplayed = restoredController.getSnapshot()
        assertEquals(50, snapReplayed.recentTrackIds.size)
        assertEquals("track-020", snapReplayed.recentTrackIds.first())
        assertEquals(1, snapReplayed.recentTrackIds.count { it == "track-020" })
    }

    /**
     * - Persona: Roberto, 44 años, escuchando una lista continua de 100 pistas durante toda la jornada laboral.
     * - Precondiciones: Cola de 100 pistas Hi-Res y `PlayerController` con semilla aleatoria determinista.
     * - Acción: Prueba clamping de `startIndex` fuera de rango, recorrido completo `0..99`, límites `RepeatMode.OFF` vs `RepeatMode.ALL`, `playNext`, `moveQueueItem`, `removeFromQueue` y `shuffle`.
     * - Resultado esperado: Los índices se mantienen consistentes sin desbordamientos, `currentTrack` coincide siempre con `queue[currentIndex]` y los límites de inicio/fin se respetan.
     */
    @Test
    fun robertoNavigatesHundredTrackLongSessionQueueWithoutIndexDrift() {
        val engine = InMemoryOboeSimulator()
        val controller = PlayerController(engine, random = Random(42))
        val tracks = (1..100).map { makeTrack(it, durationMs = 180_000L) }

        // Clamping de startIndex fuera de límites
        controller.setQueue(tracks, startIndex = -5, autoPlay = false)
        assertEquals(0, controller.getSnapshot().currentIndex)
        controller.setQueue(tracks, startIndex = 999, autoPlay = false)
        assertEquals(99, controller.getSnapshot().currentIndex)

        // Recorrido completo 0 -> 99
        controller.setQueue(tracks, startIndex = 0, autoPlay = true)
        for (expectedIdx in 1..99) {
            assertTrue(controller.next())
            assertEquals(expectedIdx, controller.getSnapshot().currentIndex)
            assertEquals(tracks[expectedIdx].id, controller.getSnapshot().currentTrack?.id)
        }

        // En índice 99 con RepeatMode.OFF: next() retorna false; autoAdvance detiene al finalizar pista
        assertFalse(controller.next(autoAdvance = false))
        assertEquals(99, controller.getSnapshot().currentIndex)
        controller.seekTo(179_000L)
        controller.advancePlayback(2_000L)
        assertEquals(PlaybackState.STOPPED, controller.getSnapshot().state)
        assertEquals(180_000L, controller.getSnapshot().positionMs)

        // Con RepeatMode.ALL envuelve 99 -> 0
        controller.play()
        controller.setRepeatMode(RepeatMode.ALL)
        assertTrue(controller.next())
        assertEquals(0, controller.getSnapshot().currentIndex)

        // Operaciones estructurales en cola larga manteniendo currentIndex exacto
        val extra = makeTrack(101, durationMs = 150_000L)
        controller.setQueue(tracks, startIndex = 50, autoPlay = true)
        controller.playNext(extra) // se inserta en 51, total 101 pistas
        assertEquals(101, controller.getSnapshot().queue.size)
        assertEquals(50, controller.getSnapshot().currentIndex)
        assertEquals("track-051", controller.getSnapshot().currentTrack?.id)
        assertEquals("track-101", controller.getSnapshot().queue[51].id)

        // Mover un elemento desde después (80) hacia antes (10) incrementa currentIndex (50 -> 51)
        assertTrue(controller.moveQueueItem(80, 10))
        assertEquals(51, controller.getSnapshot().currentIndex)
        assertEquals("track-051", controller.getSnapshot().currentTrack?.id)

        // Eliminar un elemento anterior (5) decrementa currentIndex (51 -> 50)
        assertTrue(controller.removeFromQueue(5))
        assertEquals(50, controller.getSnapshot().currentIndex)
        assertEquals("track-051", controller.getSnapshot().currentTrack?.id)

        // Shuffle determinista sobre 100 pistas salta a otro índice válido sin repetir inmediatamente
        controller.toggleShuffle()
        val beforeShuffleIdx = controller.getSnapshot().currentIndex
        assertTrue(controller.next())
        val afterShuffleIdx = controller.getSnapshot().currentIndex
        assertTrue(afterShuffleIdx in 0 until controller.getSnapshot().queue.size)
        assertNotEquals(beforeShuffleIdx, afterShuffleIdx)
    }

    /**
     * - Persona: Roberto, 44 años, explorando manualmente estrofas futuras en letras ELRC mientras escucha música.
     * - Precondiciones: Letras ELRC de 10 líneas con período de gracia manual de `3_500 ms` y reloj inyectable.
     * - Acción: Realiza scroll manual hacia la línea 8, consulta `computeWindow` antes y después de transcurrir los `3_500 ms` de gracia, y verifica palabras karaoke activas.
     * - Resultado esperado: Durante la gracia el viewport se centra en la línea manual (`isAutoScrollActive == false`); al vencer la gracia retoma la línea activa automáticamente.
     */
    @Test
    fun robertoReservesManualScrollGracePeriodAndKaraokeWordTracking() {
        var nowMs = 10_000L
        val lines = (0 until 10).joinToString("\n") { i ->
            val sec = i * 5
            val mm = (sec / 60).toString().padStart(2, '0')
            val ss = (sec % 60).toString().padStart(2, '0')
            val ssMid = ((sec + 2) % 60).toString().padStart(2, '0')
            val mmMid = ((sec + 2) / 60).toString().padStart(2, '0')
            "[$mm:$ss.00]<$mm:$ss.00>Verso$i <$mmMid:$ssMid.00>Final$i"
        }
        val parsed = LrcParser.parse(lines)
        val ctrl = LyricsScrollController(parsed, manualScrollGraceMs = 3_500L, clockMs = { nowMs })
        val access = AccessibilityConfig(lyricsFontSizeSp = 24f, reducedMotion = true)

        // En t = 11_000 ms de reproducción -> línea 2 (10s), palabra 0 (<00:10.00>Verso2)
        val initialWin = ctrl.computeWindow(11_000L, 260f, access)
        assertTrue(initialWin.isAutoScrollActive)
        assertEquals(2, initialWin.activeLineIndex)
        assertEquals(0, initialWin.activeWordIndex)

        // Scroll manual hacia la línea 8
        ctrl.onUserManualScroll(8)
        nowMs += 2_000L // todavía dentro de los 3_500 ms
        val manualWin = ctrl.computeWindow(12_500L, 260f, access)
        assertFalse(manualWin.isAutoScrollActive)
        assertEquals(2, manualWin.activeLineIndex)
        assertEquals(1, manualWin.activeWordIndex) // palabra 1 (<00:12.00>Final2)
        assertTrue(8 in manualWin.startIndex..manualWin.endIndexInclusive)

        // Expira el período de gracia (total +4_000 ms >= 3_500 ms)
        nowMs += 2_000L
        val resumedWin = ctrl.computeWindow(12_500L, 260f, access)
        assertTrue(resumedWin.isAutoScrollActive)
        assertTrue(resumedWin.activeLineIndex in resumedWin.startIndex..resumedWin.endIndexInclusive)
    }

    /**
     * - Persona: Roberto, 44 años, repitiendo una sola pista relajante (`RepeatMode.ONE`) con temporizador de sueño activo.
     * - Precondiciones: Cola de 2 pistas con `RepeatMode.ONE`, pista de `100_000 ms` y reloj inyectable.
     * - Acción: Alcanza el final de la pista (`100_000 ms`) antes del vencimiento del temporizador, y luego avanza cruzando la fecha límite del temporizador.
     * - Resultado esperado: Antes de vencer, `RepeatMode.ONE` reinicia la misma pista en `0 ms`; al vencer el temporizador, `advancePlayback` pausa la reproducción inmediatamente.
     */
    @Test
    fun robertoHandlesRepeatOneAndSleepTimerInteractionAtTrackEnd() {
        var nowMs = 50_000L
        val engine = InMemoryOboeSimulator()
        val controller = PlayerController(engine, clockMs = { nowMs })
        val tracks = listOf(makeTrack(1, durationMs = 100_000L), makeTrack(2, durationMs = 100_000L))
        controller.setQueue(tracks, startIndex = 0, autoPlay = true)
        controller.setRepeatMode(RepeatMode.ONE)
        controller.startSleepTimer(30_000L)

        // Llega al fin de la pista antes de que venza el temporizador (+10s < +30s)
        controller.seekTo(99_000L)
        nowMs += 10_000L
        controller.advancePlayback(2_000L)
        val looped = controller.getSnapshot()
        assertEquals(0, looped.currentIndex)
        assertEquals(0L, looped.positionMs)
        assertEquals(PlaybackState.PLAYING, looped.state)

        // Ahora vence el temporizador (+20s adicionales -> total +30s)
        nowMs += 20_000L
        controller.advancePlayback(1_000L)
        val paused = controller.getSnapshot()
        assertEquals(PlaybackState.PAUSED, paused.state)
        assertEquals(0L, paused.positionMs)
        assertNull(paused.sleepTimerRemainingMs)
    }

    /**
     * - Persona: Roberto, 44 años, preocupado por la privacidad local y la transparencia MIT en listas largas.
     * - Precondiciones: Biblioteca local de 20 pistas Hi-Res/CD y raíz del proyecto vía `sonora.project.root`.
     * - Acción: Filtra pistas Hi-Res de estudio/ultra, exporta e importa lista M3U8 filtrando rutas inseguras, y ejecuta la auditoría `MitLocalStandardsValidator.auditRepository`.
     * - Resultado esperado: El filtrado y M3U8 funcionan 100% offline rechazando `..` y URLs remotas, y el repositorio cumple licencia MIT, SPDX, cero telemetría y `localOnlyMode = true`.
     */
    @Test
    fun robertoVerifiesMitAndLocalOnlyComplianceForAccessibilitySession() {
        val libraryTracks = (1..20).map { i ->
            makeTrack(
                index = i,
                sampleRateHz = if (i % 2 == 0) 96_000 else 44_100,
                bitDepth = if (i % 2 == 0) 24 else 16
            )
        }
        val mgr = LocalLibraryManager(libraryTracks)
        val hiRes = mgr.filter(LibraryFilter(hiResOnly = true, minSampleRateHz = 96_000))
        assertEquals(10, hiRes.size)

        val m3u = mgr.exportM3u8(hiRes) + "\n../secret/keys.flac\nhttp://remote.invalid/stream.flac\n"
        val imported = mgr.importM3u8(m3u, localOnlyMode = true)
        assertEquals(10, imported.paths.size)
        assertEquals(2, imported.rejectedPaths.size)

        val rootProp = System.getProperty("sonora.project.root") ?: "."
        val report = MitLocalStandardsValidator.auditRepository(File(rootProp))
        assertTrue("Falta licencia MIT", report.mitLicensePresent)
        assertTrue("Faltan cabeceras SPDX: ${report.spdxMissingFiles}", report.spdxMissingFiles.isEmpty())
        assertTrue("localOnlyMode por defecto debe ser true", report.defaultLocalOnlyVerified)
        assertTrue("Telemetría detectada: ${report.telemetryFindings}", report.telemetryFindings.isEmpty())
        assertTrue("Imports android.* prohibidos en core: ${report.forbiddenCoreAndroidImports}", report.forbiddenCoreAndroidImports.isEmpty())
    }

    /**
     * - Persona: Roberto, 44 años, comprobando la emisión reactiva de snapshots hacia la capa de accesibilidad UI.
     * - Precondiciones: Listener suscrito a `PlayerController` con cola vacía y luego cargada.
     * - Acción: Suscribe el listener, carga una pista, aplica `setVolume`, ajusta favoritos y elimina el listener antes de una pausa.
     * - Resultado esperado: El listener recibe el snapshot inicial inmediato y cada transición posterior hasta ser removido limpiamente.
     */
    @Test
    fun robertoReceivesDeterministicPlayerSnapshotsAndRemovesListenerCleanly() {
        val controller = PlayerController(InMemoryOboeSimulator())
        val received = ArrayList<PlayerSnapshot>()
        val listener = PlayerStateListener { snap -> received.add(snap) }

        controller.addListener(listener)
        assertEquals(1, received.size)
        assertEquals(PlaybackState.IDLE, received.last().state)

        controller.setQueue(listOf(makeTrack(1)), autoPlay = true)
        controller.setVolume(0.75f)
        controller.toggleFavorite("track-001")
        assertEquals(4, received.size)
        assertEquals(0.75f, received.last().volume, 0.001f)
        assertTrue(received.last().favoriteTrackIds.contains("track-001"))

        controller.removeListener(listener)
        val countBeforePause = received.size
        controller.pause()
        assertEquals(countBeforePause, received.size)
        assertEquals(PlaybackState.PAUSED, controller.getSnapshot().state)
    }

    private fun makeTrack(
        index: Int,
        durationMs: Long = 200_000L,
        sampleRateHz: Int = 96_000,
        bitDepth: Int = 24
    ): AudioTrack {
        val padded = index.toString().padStart(3, '0')
        return AudioTrack(
            id = "track-$padded",
            title = "Pista Nocturna $padded",
            artist = "Cuarteto Sonora",
            album = "Sesión Larga Vol. 1",
            folderPath = "/Music/HiRes/Sesiones",
            filePath = "/Music/HiRes/Sesiones/track_$padded.flac",
            codec = AudioFormatCodec.FLAC,
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            channels = 2,
            bitrateKbps = 4608,
            durationMs = durationMs
        )
    }

    private fun buildSyncedLyrics(lineCount: Int, stepMs: Long = 2_000L): ParsedLyrics {
        val raw = (0 until lineCount).joinToString("\n") { i ->
            val totalMs = i * stepMs
            val min = (totalMs / 60_000L).toString().padStart(2, '0')
            val sec = ((totalMs % 60_000L) / 1_000L).toString().padStart(2, '0')
            val cs = ((totalMs % 1_000L) / 10L).toString().padStart(2, '0')
            "[$min:$sec.$cs]Línea accesible número $i"
        }
        return LrcParser.parse(raw)
    }
}
