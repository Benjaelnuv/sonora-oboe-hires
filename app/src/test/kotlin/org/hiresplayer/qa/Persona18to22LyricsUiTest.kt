// SPDX-License-Identifier: MIT
package org.hiresplayer.qa

import org.hiresplayer.core.audio.InMemoryOboeSimulator
import org.hiresplayer.core.library.LibraryFilter
import org.hiresplayer.core.library.LocalLibraryManager
import org.hiresplayer.core.lyrics.LrcParser
import org.hiresplayer.core.lyrics.LyricsScrollController
import org.hiresplayer.core.model.AccessibilityConfig
import org.hiresplayer.core.model.AudioFormatCodec
import org.hiresplayer.core.model.AudioTrack
import org.hiresplayer.core.model.PlaybackState
import org.hiresplayer.core.model.RepeatMode
import org.hiresplayer.core.player.PlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * QA Persona 1 (Helium 1): Mateo, 19 años — Usuario móvil enfocado en UX táctil,
 * letras sincronizadas/ELRC desplazables, búsqueda rápida y gestión dinámica de cola.
 */
class Persona18to22LyricsUiTest {

    private fun makeTrack(
        id: String,
        title: String,
        artist: String = "Artista Demo",
        album: String = "Álbum Demo",
        sampleRateHz: Int = 96_000,
        bitDepth: Int = 24,
        codec: AudioFormatCodec = AudioFormatCodec.FLAC,
        durationMs: Long = 210_000L,
        embeddedLyrics: String? = null
    ): AudioTrack = AudioTrack(
        id = id,
        title = title,
        artist = artist,
        album = album,
        folderPath = "/Music/$artist/$album",
        filePath = "/Music/$artist/$album/$id.${codec.extension}",
        codec = codec,
        sampleRateHz = sampleRateHz,
        bitDepth = bitDepth,
        channels = 2,
        bitrateKbps = if (codec.isLossless) 3200 else 320,
        durationMs = durationMs,
        embeddedLyrics = embeddedLyrics
    )

    private fun sampleCatalog(): List<AudioTrack> = listOf(
        makeTrack("t1", "Noche de Neón", "Luna Roja", "Ciudad Eléctrica", 96_000, 24, AudioFormatCodec.FLAC),
        makeTrack("t2", "Marea Alta", "Los Delfines", "Costa Sur", 44_100, 16, AudioFormatCodec.FLAC),
        makeTrack("t3", "Brisa Urbana", "Luna Roja", "Sesiones Acústicas", 192_000, 24, AudioFormatCodec.WAV),
        makeTrack("t4", "Eco en el Metro", "Mateo Beats", "Ciudad Eléctrica", 48_000, 16, AudioFormatCodec.MP3),
        makeTrack("t5", "Amanecer Hi-Res", "Solsticio", "Horizonte", 96_000, 24, AudioFormatCodec.ALAC)
    )

    /**
     * Escenario Mateo (19 años): Reproduce un archivo FLAC con archivo LRC estándar y metadatos.
     * Precondiciones: Letra LRC válida con etiquetas `[ti:]`, `[ar:]`, `[al:]`, `[offset:]` y tiempos
     * en formato `[mm:ss.xx]` y `[mm:ss.xxx]`.
     * Acción: Invocar `LrcParser.parse` sobre el contenido LRC.
     * Resultado esperado: Se extraen título, artista, álbum, `offsetMs`, `isSynced = true` y cada
     * línea queda convertida al milisegundo exacto sin palabras ELRC asociadas.
     */
    @Test
    fun parsesStandardLrcWithMetadataAndOffset() {
        val rawLrc = """
            [ti:Noche de Neón]
            [ar:Luna Roja]
            [al:Ciudad Eléctrica]
            [offset:-250]
            [00:04.50]Luces en la avenida
            [00:09.125]El bajo vibra en mi mochila
            [01:02.00]Corremos sin mirar atrás
        """.trimIndent()

        val parsed = LrcParser.parse(rawLrc)

        assertTrue(parsed.isSynced)
        assertEquals("Noche de Neón", parsed.title)
        assertEquals("Luna Roja", parsed.artist)
        assertEquals("Ciudad Eléctrica", parsed.album)
        assertEquals(-250L, parsed.offsetMs)
        assertEquals(3, parsed.lines.size)
        assertEquals(4_500L, parsed.lines[0].timestampMs)
        assertEquals("Luces en la avenida", parsed.lines[0].text)
        assertTrue(parsed.lines[0].words.isEmpty())
        assertEquals(9_125L, parsed.lines[1].timestampMs)
        assertEquals(62_000L, parsed.lines[2].timestampMs)
    }

    /**
     * Escenario Mateo (19 años): Canta en modo karaoke siguiendo el resaltado palabra por palabra (ELRC).
     * Precondiciones: Línea LRC enriquecida con tokens `<mm:ss.xx>palabra`.
     * Acción: Parsear con `LrcParser.parse` y consultar `findActiveWordIndex` en distintos instantes
     * usando `LyricsScrollController`.
     * Resultado esperado: `words` contiene las palabras y timestamps individuales, el texto limpio
     * concatena la frase completa y `findActiveWordIndex` avanza palabra a palabra con precisión.
     */
    @Test
    fun parsesElrcWordByWordAndTracksActiveWord() {
        val elrc = """
            [00:10.00]<00:10.00>Sube <00:10.45>el <00:10.70>volumen <00:11.30>ya
            [00:15.00]<00:15.00>Siente <00:15.60>el <00:16.00>ritmo
        """.trimIndent()

        val parsed = LrcParser.parse(elrc)
        assertTrue(parsed.isSynced)
        assertEquals(2, parsed.lines.size)

        val firstLine = parsed.lines[0]
        assertEquals("Sube el volumen ya", firstLine.text)
        assertEquals(4, firstLine.words.size)
        assertEquals(10_000L, firstLine.words[0].timestampMs)
        assertEquals("Sube ", firstLine.words[0].text)
        assertEquals(11_300L, firstLine.words[3].timestampMs)
        assertEquals("ya", firstLine.words[3].text)

        val ctrl = LyricsScrollController(parsed)
        assertEquals(-1, ctrl.findActiveLineIndex(9_500L))
        assertEquals(0, ctrl.findActiveLineIndex(10_800L))
        assertEquals(-1, ctrl.findActiveWordIndex(0, 9_999L))
        assertEquals(0, ctrl.findActiveWordIndex(0, 10_000L))
        assertEquals(1, ctrl.findActiveWordIndex(0, 10_500L))
        assertEquals(2, ctrl.findActiveWordIndex(0, 11_000L))
        assertEquals(3, ctrl.findActiveWordIndex(0, 12_000L))
        assertEquals(-1, ctrl.findActiveWordIndex(99, 10_500L))
    }

    /**
     * Escenario Mateo (19 años): Escucha un tema pop con estribillo compactado mediante múltiples timestamps.
     * Precondiciones: Archivo LRC con una línea de estribillo `[00:30.00][01:45.50]Estribillo`
     * intercalada con versos en orden no lineal.
     * Acción: Parsear con `LrcParser.parse` y recorrer `findActiveLineIndex` durante la reproducción.
     * Resultado esperado: La línea del estribillo se duplica en ambas marcas temporales y la lista final
     * queda ordenada cronológicamente de principio a fin.
     */
    @Test
    fun expandsMultiTimestampChorusLinesInChronologicalOrder() {
        val lrc = """
            [00:30.00][01:45.50]Estribillo: brillamos en la noche
            [00:12.00]Primer verso en la estación
            [01:10.00]Segundo verso bajo la lluvia
        """.trimIndent()

        val parsed = LrcParser.parse(lrc)
        assertTrue(parsed.isSynced)
        assertEquals(4, parsed.lines.size)

        assertEquals(12_000L, parsed.lines[0].timestampMs)
        assertEquals("Primer verso en la estación", parsed.lines[0].text)

        assertEquals(30_000L, parsed.lines[1].timestampMs)
        assertEquals("Estribillo: brillamos en la noche", parsed.lines[1].text)

        assertEquals(70_000L, parsed.lines[2].timestampMs)
        assertEquals("Segundo verso bajo la lluvia", parsed.lines[2].text)

        assertEquals(105_500L, parsed.lines[3].timestampMs)
        assertEquals("Estribillo: brillamos en la noche", parsed.lines[3].text)

        val ctrl = LyricsScrollController(parsed)
        assertEquals(1, ctrl.findActiveLineIndex(32_000L))
        assertEquals(3, ctrl.findActiveLineIndex(106_000L))
    }

    /**
     * Escenario Mateo (19 años): Abre una pista indie sin archivo `.lrc` (solo texto plano) o sin letra.
     * Precondiciones: Texto plano sin marcas de tiempo y cadena vacía/espacios.
     * Acción: Parsear ambos casos y consultar `findActiveLineIndex`, `onLineTapped` y `computeWindow`.
     * Resultado esperado: El texto plano produce `isSynced = false` conservando todas las líneas legibles
     * y `onLineTapped` retorna `null` (sin saltos falsos). La letra vacía produce una ventana segura vacía.
     */
    @Test
    fun handlesPlainTextFallbackAndEmptyLyricsSafely() {
        val plain = LrcParser.parse(
            """
            [ti:Demo Acústica]
            Caminando por el parque
            Sin reloj ni prisa alguna
            Solo música en los audífonos
            """.trimIndent()
        )
        assertFalse(plain.isSynced)
        assertEquals("Demo Acústica", plain.title)
        assertEquals(3, plain.lines.size)
        assertEquals("Caminando por el parque", plain.lines[0].text)

        val plainCtrl = LyricsScrollController(plain)
        assertEquals(0, plainCtrl.findActiveLineIndex(45_000L))
        assertNull("Un tap en letra sin timestamps no debe buscar posición", plainCtrl.onLineTapped(1))

        val empty = LrcParser.parse("   \n\t  ")
        assertFalse(empty.isSynced)
        assertTrue(empty.lines.isEmpty())

        val emptyCtrl = LyricsScrollController(empty)
        assertEquals(-1, emptyCtrl.findActiveLineIndex(0L))
        emptyCtrl.onUserManualScroll(0)
        val win = emptyCtrl.computeWindow(0L, 420f)
        assertTrue(win.lines.isEmpty())
        assertEquals(-1, win.activeLineIndex)
        assertEquals(-1, win.endIndexInclusive)
    }

    /**
     * Escenario Mateo (19 años): Adelanta la letra +500 ms (o -1200 ms) porque el LRC está desfasado y
     * toca una línea para saltar a ese verso exacto.
     * Precondiciones: Letra sincronizada con `[offset:500]` y posteriormente ajuste manual con `nudgeOffsetMs`.
     * Acción: Llamar a `onLineTapped(index)` tras desplazamiento manual y probar límites de `offsetMs`.
     * Resultado esperado: `onLineTapped` descuenta `userOffsetMs` (`lineTs - userOffsetMs`), hace clamp
     * a `0L` si resultaría negativo, reactiva `isAutoScrollActive()`, y `userOffsetMs` se limita a `[-10000, +10000]`.
     */
    @Test
    fun tapToSeekRespectsPositiveAndNegativeSyncOffsetAndClampsZero() {
        var now = 1_000L
        val lrc = """
            [offset:500]
            [00:00.30]Intro breve
            [00:10.00]Verso principal
            [00:25.00]Puente melódico
        """.trimIndent()
        val parsed = LrcParser.parse(lrc)
        val ctrl = LyricsScrollController(parsed, manualScrollGraceMs = 3_500L, clockMs = { now })

        assertEquals(500L, ctrl.getUserOffsetMs())
        ctrl.onUserManualScroll(2)
        assertFalse(ctrl.isAutoScrollActive())

        // Con offset +500ms, la línea de 10_000ms suena cuando playbackPositionMs = 9_500ms
        val seekTarget = ctrl.onLineTapped(1)
        assertEquals(9_500L, seekTarget)
        assertTrue("Al tocar una línea debe reanudarse el auto-scroll", ctrl.isAutoScrollActive())
        assertEquals(1, ctrl.findActiveLineIndex(seekTarget!!))

        // La línea de 300ms con offset +500ms haría -200ms -> debe hacer clamp a 0ms
        assertEquals(0L, ctrl.onLineTapped(0))

        // Ajuste fino ±50 ms y offset negativo
        ctrl.setUserOffsetMs(-1_200L)
        assertEquals(-1_150L, ctrl.nudgeOffsetMs(50L))
        assertEquals(26_150L, ctrl.onLineTapped(2))

        // Clamp en límites [-10000, +10000]
        ctrl.setUserOffsetMs(25_000L)
        assertEquals(LyricsScrollController.MAX_OFFSET_MS, ctrl.getUserOffsetMs())
        ctrl.setUserOffsetMs(-25_000L)
        assertEquals(LyricsScrollController.MIN_OFFSET_MS, ctrl.getUserOffsetMs())
        assertNull(ctrl.onLineTapped(-1))
        assertNull(ctrl.onLineTapped(10))
    }

    /**
     * Escenario Mateo (19 años): Desliza el dedo hacia abajo para leer el final de la canción mientras
     * sigue sonando el inicio, espera un momento y vuelve a scrollear antes de que acabe el período de gracia.
     * Precondiciones: Canción de 30 líneas sincronizadas en un viewport móvil (400 dp) con período de
     * gracia de 3500 ms y reloj simulado.
     * Acción: Invocar `onUserManualScroll`, verificar `computeWindow` antes y después de un segundo gesto
     * y avanzar el reloj hasta cumplir los 3500 ms (y probar `resumeAutoScroll()`).
     * Resultado esperado: Mientras dura el período de gracia, `isAutoScrollActive` es `false` y la ventana
     * permanece centrada en la línea manual; al expirar los 3500 ms, vuelve automáticamente a la línea activa.
     */
    @Test
    fun manualScrollPausesAutoFollowAndResumesAfterGracePeriod() {
        var now = 10_000L
        val raw = (0 until 30).joinToString("\n") { i ->
            val sec = i * 5
            val mm = sec / 60
            val ss = sec % 60
            "[%02d:%02d.00]Línea número $i".format(mm, ss)
        }
        val parsed = LrcParser.parse(raw)
        val ctrl = LyricsScrollController(parsed, manualScrollGraceMs = 3_500L, clockMs = { now })

        // Posición de reproducción en línea 1 (5_000ms)
        val initialWin = ctrl.computeWindow(5_000L, viewportHeightDp = 380f)
        assertTrue(initialWin.isAutoScrollActive)
        assertEquals(1, initialWin.activeLineIndex)
        assertEquals(0, initialWin.startIndex)

        // Usuario scrollea manualmente hacia el verso 22
        ctrl.onUserManualScroll(22)
        now += 2_000L
        val manualWin = ctrl.computeWindow(5_000L, viewportHeightDp = 380f)
        assertFalse(manualWin.isAutoScrollActive)
        assertEquals(1, manualWin.activeLineIndex)
        assertTrue("La ventana debe mostrar la línea 22 explorada", 22 in manualWin.startIndex..manualWin.endIndexInclusive)

        // Un segundo gesto manual reinicia el período de gracia desde now = 12_000
        ctrl.onUserManualScroll(25)
        now += 3_499L
        assertFalse("A 3499 ms del último gesto aún debe seguir en modo libre", ctrl.isAutoScrollActive())

        now += 1L // 3500 ms exactos desde el último gesto
        assertTrue("Al cumplir 3500 ms debe reanudar el seguimiento automático", ctrl.isAutoScrollActive())
        val resumedWin = ctrl.computeWindow(5_000L, viewportHeightDp = 380f)
        assertTrue(resumedWin.isAutoScrollActive)
        assertTrue(1 in resumedWin.startIndex..resumedWin.endIndexInclusive)

        // Reanudación explícita inmediata
        ctrl.onUserManualScroll(20)
        assertFalse(ctrl.isAutoScrollActive())
        ctrl.resumeAutoScroll()
        assertTrue(ctrl.isAutoScrollActive())
    }

    /**
     * Escenario Mateo (19 años): Ajusta el tamaño de fuente de letras en su móvil entre lectura compacta
     * (14 sp) y letra grande para cantar con amigos (32 sp).
     * Precondiciones: Canción de 40 líneas y `AccessibilityConfig` con distintos valores de fuente.
     * Acción: Invocar `computeWindow` con 14 sp, 32 sp y valores fuera de rango (10 sp / 50 sp).
     * Resultado esperado: Con letra más grande caben menos líneas visibles en el viewport (`visibleCount`
     * se reduce respetando el mínimo de 3 líneas) y el tamaño se mantiene dentro de `[14f, 32f]`.
     */
    @Test
    fun computeWindowAdaptsVisibleLinesToMobileFontSizes() {
        val raw = (0 until 40).joinToString("\n") { i ->
            "[00:%02d.00]Verso $i".format(i)
        }
        val ctrl = LyricsScrollController(LrcParser.parse(raw))

        val smallFontWin = ctrl.computeWindow(20_000L, viewportHeightDp = 500f, AccessibilityConfig(lyricsFontSizeSp = 14f))
        val largeFontWin = ctrl.computeWindow(20_000L, viewportHeightDp = 500f, AccessibilityConfig(lyricsFontSizeSp = 32f))

        assertTrue(
            "Con 14sp (${smallFontWin.lines.size} líneas) deben caber más líneas que con 32sp (${largeFontWin.lines.size})",
            smallFontWin.lines.size > largeFontWin.lines.size
        )
        assertTrue(largeFontWin.lines.size >= 3)

        // Clamping de configuración accesible
        val tooSmall = AccessibilityConfig(lyricsFontSizeSp = 8f).withDecreasedFont(4f)
        val tooLarge = AccessibilityConfig(lyricsFontSizeSp = 40f).withIncreasedFont(4f)
        assertEquals(AccessibilityConfig.MIN_FONT_SP, tooSmall.clampedFontSizeSp)
        assertEquals(AccessibilityConfig.MAX_FONT_SP, tooLarge.clampedFontSizeSp)
    }

    /**
     * Escenario Mateo (19 años): Usa la barra de búsqueda rápida de la biblioteca local mientras camina.
     * Precondiciones: `LocalLibraryManager` indexado con 5 pistas de distintos artistas, álbumes y códecs.
     * Acción: Ejecutar `search` con mayúsculas mezcladas, espacios alrededor, fragmentos de artista/álbum
     * y consultas combinadas en `filter(LibraryFilter(...))`.
     * Resultado esperado: Encuentra coincidencias por substring en título, artista y álbum de forma
     * insensible a mayúsculas, devuelve toda la lista ante consulta vacía y respeta el filtro Hi-Res.
     */
    @Test
    fun quickSearchFiltersByTitleArtistAlbumCaseInsensitiveAndTrimmed() {
        val library = LocalLibraryManager(sampleCatalog())

        val byTitle = library.search("  NOCHE ")
        assertEquals(listOf("t1"), byTitle.map { it.id })

        val byArtist = library.search("luna roja")
        assertEquals(listOf("t1", "t3"), byArtist.map { it.id })

        val byAlbum = library.search("eléctrica")
        assertEquals(listOf("t1", "t4"), byAlbum.map { it.id })

        val hiResInAlbum = library.filter(LibraryFilter(query = "ciudad", hiResOnly = true))
        assertEquals(listOf("t1"), hiResInAlbum.map { it.id })

        val allOnBlank = library.search("   ")
        assertEquals(5, allOnBlank.size)
    }

    /**
     * Escenario Mateo (19 años): Activa el modo aleatorio (shuffle) en su playlist sin perder el orden
     * visual de la cola y verificando reproducción determinista en pruebas.
     * Precondiciones: Dos `PlayerController` con el mismo `Random(seed = 2026)` y la misma cola de 5 pistas.
     * Acción: Activar `toggleShuffle()` y avanzar 6 veces con `next()`.
     * Resultado esperado: `snapshot.queue` conserva el orden original, ambas instancias siguen exactamente
     * la misma secuencia aleatoria de pistas y ninguna pista se repite de forma inmediata consecutiva.
     */
    @Test
    fun shufflePreservesQueueOrderAndProducesDeterministicSequenceWithSeed() {
        val catalog = sampleCatalog()
        val c1 = PlayerController(InMemoryOboeSimulator(), random = Random(2026))
        val c2 = PlayerController(InMemoryOboeSimulator(), random = Random(2026))

        c1.setQueue(catalog, startIndex = 0, autoPlay = true)
        c2.setQueue(catalog, startIndex = 0, autoPlay = true)
        c1.toggleShuffle()
        c2.toggleShuffle()

        assertTrue(c1.getSnapshot().shuffleEnabled)
        assertEquals(catalog.map { it.id }, c1.getSnapshot().queue.map { it.id })

        val seq1 = ArrayList<String>()
        val seq2 = ArrayList<String>()
        var prevId = c1.currentTrack()!!.id
        repeat(6) {
            assertTrue(c1.next())
            assertTrue(c2.next())
            val id1 = c1.currentTrack()!!.id
            val id2 = c2.currentTrack()!!.id
            assertNotEquals("Con >1 pista, shuffle no debe repetir inmediatamente la pista actual", prevId, id1)
            seq1.add(id1)
            seq2.add(id2)
            prevId = id1
        }
        assertEquals("Misma semilla debe producir secuencia determinista", seq1, seq2)
    }

    /**
     * Escenario Mateo (19 años): Cambia entre modos de repetición OFF, ALL y ONE según esté escuchando
     * un álbum completo o repitiendo su canción favorita.
     * Precondiciones: Cola de 3 pistas de 10 000 ms cada una sobre `InMemoryOboeSimulator`.
     * Acción: Probar `cycleRepeatMode()`, `advancePlayback()` al terminar pista en `OFF`, `ALL` y `ONE`,
     * y comportamiento de `previous()` antes y después de `RESTART_THRESHOLD_MS` (3000 ms).
     * Resultado esperado: `OFF` detiene en la última pista (`STOPPED`); `ALL` envuelve al índice 0 (y en
     * `previous()` envuelve al último); `ONE` reinicia la misma pista en `0L`; `previous()` > 3000 ms reinicia a 0.
     */
    @Test
    fun repeatModesOffAllOneControlTrackEndAndWrapAround() {
        val tracks = sampleCatalog().take(3).map { it.copy(durationMs = 10_000L) }
        val ctrl = PlayerController(InMemoryOboeSimulator())
        ctrl.setQueue(tracks, startIndex = 2, autoPlay = true)

        assertEquals(RepeatMode.OFF, ctrl.getSnapshot().repeatMode)
        assertFalse("En OFF al final de la cola next() manual retorna false", ctrl.next(autoAdvance = false))

        // Auto-avance en última pista con Repeat OFF -> STOPPED
        ctrl.advancePlayback(10_000L)
        assertEquals(PlaybackState.STOPPED, ctrl.getSnapshot().state)
        assertEquals(10_000L, ctrl.getSnapshot().positionMs)

        // Repeat ALL: wrap-around en next() y previous()
        assertEquals(RepeatMode.ALL, ctrl.cycleRepeatMode())
        ctrl.play()
        ctrl.advancePlayback(10_000L)
        assertEquals(0, ctrl.getSnapshot().currentIndex)
        assertEquals(PlaybackState.PLAYING, ctrl.getSnapshot().state)

        // Repeat ONE: permanece en la misma pista reiniciando positionMs
        assertEquals(RepeatMode.ONE, ctrl.cycleRepeatMode())
        ctrl.advancePlayback(10_000L)
        assertEquals(0, ctrl.getSnapshot().currentIndex)
        assertEquals(0L, ctrl.getSnapshot().positionMs)
        assertEquals(PlaybackState.PLAYING, ctrl.getSnapshot().state)

        // Volver a Repeat ALL para probar wrap-around hacia atrás y smart previous
        assertEquals(RepeatMode.OFF, ctrl.cycleRepeatMode())
        assertEquals(RepeatMode.ALL, ctrl.cycleRepeatMode())

        // Smart previous cuando pos > 3000ms reinicia la pista actual
        ctrl.seekTo(4_500L)
        assertTrue(ctrl.previous())
        assertEquals(0, ctrl.getSnapshot().currentIndex)
        assertEquals(0L, ctrl.getSnapshot().positionMs)
        assertEquals(PlaybackState.PLAYING, ctrl.getSnapshot().state)

        // En índice 0 con pos <= 3000ms y Repeat ALL -> previous() salta al último y debe seguir PLAYING
        assertTrue(ctrl.previous())
        assertEquals(2, ctrl.getSnapshot().currentIndex)
        assertEquals(
            "previous() mientras estaba PLAYING debe mantener PlaybackState.PLAYING tras abrir la pista anterior",
            PlaybackState.PLAYING,
            ctrl.getSnapshot().state
        )
    }

    /**
     * Escenario Mateo (19 años): Reordena la cola arrastrando canciones en la pantalla "A continuación".
     * Precondiciones: Cola de 4 pistas con pista actual en el índice 1 (`t2`).
     * Acción: Mover elemento posterior a antes de la actual (`3 -> 0`), anterior a después (`1 -> 3`
     * o `0 -> 2`), y mover la propia pista actual; probar también índices inválidos.
     * Resultado esperado: `currentTrack()` sigue apuntando exactamente a `t2` tras mover otras pistas,
     * acompaña a `t2` cuando se mueve ella misma, y rechaza índices fuera de rango o iguales.
     */
    @Test
    fun queueReorderingPreservesCurrentTrackAcrossAllMoveDirections() {
        val tracks = sampleCatalog().take(4)
        val ctrl = PlayerController(InMemoryOboeSimulator())
        ctrl.setQueue(tracks, startIndex = 1, autoPlay = true) // t2 activa

        // Mover t4 (índice 3) al inicio (índice 0): orden -> [t4, t1, t2, t3], currentIndex -> 2
        assertTrue(ctrl.moveQueueItem(3, 0))
        assertEquals(listOf("t4", "t1", "t2", "t3"), ctrl.getSnapshot().queue.map { it.id })
        assertEquals(2, ctrl.getSnapshot().currentIndex)
        assertEquals("t2", ctrl.currentTrack()?.id)

        // Mover t4 (índice 0, antes de t2) al final (índice 3): orden -> [t1, t2, t3, t4], currentIndex -> 1
        assertTrue(ctrl.moveQueueItem(0, 3))
        assertEquals(listOf("t1", "t2", "t3", "t4"), ctrl.getSnapshot().queue.map { it.id })
        assertEquals(1, ctrl.getSnapshot().currentIndex)
        assertEquals("t2", ctrl.currentTrack()?.id)

        // Mover la pista actual t2 (índice 1) a índice 3: orden -> [t1, t3, t4, t2], currentIndex -> 3
        assertTrue(ctrl.moveQueueItem(1, 3))
        assertEquals(listOf("t1", "t3", "t4", "t2"), ctrl.getSnapshot().queue.map { it.id })
        assertEquals(3, ctrl.getSnapshot().currentIndex)
        assertEquals("t2", ctrl.currentTrack()?.id)

        // Movimientos inválidos
        assertFalse(ctrl.moveQueueItem(2, 2))
        assertFalse(ctrl.moveQueueItem(-1, 2))
        assertFalse(ctrl.moveQueueItem(0, 99))
    }

    /**
     * Escenario Mateo (19 años): Añade temas con "Reproducir siguiente" y "Añadir a la cola", y elimina
     * canciones que ya no quiere escuchar.
     * Precondiciones: Cola inicial de 3 pistas (`t1`, `t2`, `t3`) con `t2` en reproducción (índice 1).
     * Acción: Ejecutar `playNext(t4)`, `addToQueue(t5)`, `removeFromQueue(0)` (anterior),
     * `removeFromQueue(currentIndex)` (actual) y finalmente `clearQueue()`.
     * Resultado esperado: `playNext` inserta inmediatamente después de `t2`; `addToQueue` al final;
     * eliminar antes de la actual ajusta `currentIndex` sin cortar `t2`; eliminar la actual avanza y
     * reinicia posición a `0L`; `clearQueue` deja estado `IDLE`.
     */
    @Test
    fun queueAddPlayNextAndRemoveMaintainConsistentPlaybackIndex() {
        val catalog = sampleCatalog()
        val ctrl = PlayerController(InMemoryOboeSimulator())
        ctrl.setQueue(catalog.take(3), startIndex = 1, autoPlay = true) // [t1, t2, t3], active=t2 (1)

        ctrl.playNext(catalog[3]) // t4 va en índice 2 -> [t1, t2, t4, t3]
        ctrl.addToQueue(catalog[4]) // t5 va al final -> [t1, t2, t4, t3, t5]
        assertEquals(listOf("t1", "t2", "t4", "t3", "t5"), ctrl.getSnapshot().queue.map { it.id })
        assertEquals(1, ctrl.getSnapshot().currentIndex)

        // Eliminar t1 (antes de t2) mantiene t2 como pista actual en índice 0
        ctrl.seekTo(15_000L)
        assertTrue(ctrl.removeFromQueue(0))
        assertEquals(0, ctrl.getSnapshot().currentIndex)
        assertEquals("t2", ctrl.currentTrack()?.id)
        assertEquals(15_000L, ctrl.getSnapshot().positionMs)

        // Eliminar pista actual (t2) avanza a t4 y reinicia posición a 0
        assertTrue(ctrl.removeFromQueue(0))
        assertEquals(0, ctrl.getSnapshot().currentIndex)
        assertEquals("t4", ctrl.currentTrack()?.id)
        assertEquals(0L, ctrl.getSnapshot().positionMs)

        assertFalse(ctrl.removeFromQueue(99))
        ctrl.clearQueue()
        assertEquals(PlaybackState.IDLE, ctrl.getSnapshot().state)
        assertEquals(-1, ctrl.getSnapshot().currentIndex)
        assertTrue(ctrl.getSnapshot().queue.isEmpty())
    }

    /**
     * Escenario Mateo (19 años): Flujo móvil completo leyendo letra ELRC mientras reproduce un tema Hi-Res,
     * hace scroll libre para buscar el estribillo y pulsa la línea para saltar ahí.
     * Precondiciones: Pista FLAC 24-bit/96kHz con letra ELRC embebida y `offset = 200`.
     * Acción: Cargar cola en `PlayerController`, reproducir 6000 ms, parsear `embeddedLyrics`,
     * hacer `onUserManualScroll(2)`, pulsar `onLineTapped(2)` y aplicar `seekTo` en `PlayerController`.
     * Resultado esperado: La ventana abandona el modo libre al tocar la línea, `PlayerController` se sitúa
     * exactamente en `lineTs - 200`, y `computeWindow` resalta la línea y palabra activas correspondientes.
     */
    @Test
    fun tapToSeekOnControllerSyncsPlayerAndLyricsWindowEndToEnd() {
        val elrc = """
            [offset:200]
            [00:05.00]<00:05.00>Primer <00:05.50>acorde
            [00:12.00]<00:12.00>Camino <00:12.60>libre
            [00:20.00]<00:20.00>Coro <00:20.40>central <00:21.00>vivo
        """.trimIndent()
        val track = makeTrack("t_elrc", "Coro Vivo", embeddedLyrics = elrc)
        val player = PlayerController(InMemoryOboeSimulator())
        player.setQueue(listOf(track), autoPlay = true)
        player.advancePlayback(6_000L)

        val parsed = LrcParser.parse(player.currentTrack()!!.embeddedLyrics!!)
        val lyricsCtrl = LyricsScrollController(parsed)
        assertEquals(0, lyricsCtrl.findActiveLineIndex(player.getSnapshot().positionMs))

        lyricsCtrl.onUserManualScroll(2)
        assertFalse(lyricsCtrl.isAutoScrollActive())

        val seekMs = lyricsCtrl.onLineTapped(2)!!
        assertEquals(19_800L, seekMs)
        player.seekTo(seekMs)
        player.advancePlayback(500L) // pos = 20_300ms, effective = 20_500ms

        val win = lyricsCtrl.computeWindow(player.getSnapshot().positionMs, viewportHeightDp = 420f)
        assertTrue(win.isAutoScrollActive)
        assertEquals(2, win.activeLineIndex)
        assertEquals(1, win.activeWordIndex) // "central " inicia en 20_400ms <= 20_500ms
    }

    /**
     * Escenario Mateo (19 años): Importa un archivo `.lrc` descargado de comunidad con etiquetas mixtas,
     * formato de milisegundos con dos puntos `[mm:ss:xx]` y `[offset:abc]` malformado.
     * Precondiciones: Cadena LRC con metadatos válidos, `[offset:invalido]`, línea `[00:08:50]` y línea
     * suelta sin timestamp intercalada.
     * Acción: Parsear con `LrcParser.parse` y alimentar `LyricsScrollController`.
     * Resultado esperado: No lanza excepciones, conserva `offsetMs = 0L` ante valor no numérico,
     * interpreta correctamente `[00:08:50]` como 8500 ms y mantiene estable la ventana de letras.
     */
    @Test
    fun malformedTagsAndOutOfOrderLyricsDoNotCrashMobileView() {
        val messyLrc = """
            [ti:Edición Fan]
            [offset:invalido]
            [unknownTag:valor]
            Comentario suelto sin tiempo
            [00:15.00]Segunda marca
            [00:08:50]Primera marca con dos puntos
        """.trimIndent()

        val parsed = LrcParser.parse(messyLrc)
        assertTrue(parsed.isSynced)
        assertEquals("Edición Fan", parsed.title)
        assertEquals(0L, parsed.offsetMs)
        assertEquals(2, parsed.lines.size)
        assertEquals(8_500L, parsed.lines[0].timestampMs)
        assertEquals("Primera marca con dos puntos", parsed.lines[0].text)
        assertEquals(15_000L, parsed.lines[1].timestampMs)

        val ctrl = LyricsScrollController(parsed)
        val win = ctrl.computeWindow(9_000L, viewportHeightDp = 360f)
        assertEquals(0, win.activeLineIndex)
        assertEquals(2, win.lines.size)
    }
}
