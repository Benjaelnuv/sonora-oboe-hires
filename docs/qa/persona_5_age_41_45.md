# Reporte QA — Helium 5 (`N6_HELIUM_5`): Roberto, 44 años (Rango 41–45 años)

## 1. Perfil de Persona y Contexto Real
- **Persona:** Roberto, 44 años (ingeniero de sistemas, presbicia leve, sesiones prolongadas de escucha nocturna y jornada laboral completa en SonoraOboe).
- **Enfoque QA:** Accesibilidad visual, ergonomía en lectura de letras sincronizadas (LRC / ELRC), ajuste fino de sincronización, temporizador de apagado, repetición de pasajes (Loop A-B), regla inteligente del botón Anterior, persistencia local de favoritos, historial reciente acotado a 50 elementos y estabilidad en colas largas de 100 pistas.
- **Archivo de pruebas:** `app/src/test/kotlin/org/hiresplayer/qa/Persona41to45AccessibilityPlaybackTest.kt`
- **Directorio de compilación aislado:** `build/test-run/helium-5`

---

## 2. Entorno de Ejecución
- **Compilador:** `org.jetbrains.kotlin.cli.jvm.K2JVMCompiler` (`-no-stdlib -jvm-target 17`)
- **Runner:** `org.junit.runner.JUnitCore` (JUnit 4.13.2)
- **Dependencias JVM offline:** `build/offline/core_classes`, `kotlin-stdlib-1.9.22.jar`, `kotlin-reflect-1.9.22.jar`, `junit-4.13.2.jar`, `hamcrest-core-1.3.jar`
- **Propiedad del sistema:** `-Dsonora.project.root=/home/antigravity/oboe-hires-player`
- **Política de aislamiento:** Cero importaciones `android.*`, sin modificaciones en `app/src/main/**`, `docs/progress-graph.json`, `scripts/**` ni `tests/native/CMakeLists.txt`.

---

## 3. Resumen de Resultados

| Métrica | Valor |
|---|---:|
| Total de pruebas ejecutadas | **13** |
| Pruebas aprobadas | **11** |
| Pruebas fallidas (defectos reales detectados) | **2** |
| Estado del nodo (`N6_HELIUM_5`) | `failed` |
| Tiempo de ejecución JUnit | `0.346 s` |

---

## 4. Detalle de Casos de Prueba

1. **`robertoScalesLyricsFontWithinAccessibleBounds` — PASS**
   - **Aserciones clave:** Verifica que `AccessibilityConfig` inicie en `18sp`, incremente por pasos de `2sp` hasta detenerse exactamente en `MAX_FONT_SP = 32f`, decremente hasta `MIN_FONT_SP = 14f`, y que valores extremos (`8f`, `48f`) queden acotados mediante `clampedFontSizeSp`.
2. **`robertoLyricsWindowAdaptsLineCountAcrossFontSizesAndViewports` — PASS**
   - **Aserciones clave:** En viewport de `600dp` con 50 líneas, `computeWindow` adapta la ventana visible inversamente al tamaño de fuente (`14sp -> 20 líneas`, `22sp -> 12 líneas`, `32sp -> 8 líneas`), respeta límites `[3..40]` en viewports extremos (`120dp -> 3`, `2400dp -> 40`) y maneja letras vacías sin errores.
3. **`robertoTogglesHighContrastReducedMotionAndLargeTouchTargets` — PASS**
   - **Aserciones clave:** Valida flags `highContrastMode`, `reducedMotion` y `largeTouchTargets`, su preservación tras `withIncreasedFont`/`withDecreasedFont` y compatibilidad con `computeWindow`.
4. **`robertoFineTunesLyricsSyncOffsetAndTapToSeek` — PASS**
   - **Aserciones clave:** Verifica nudges de `±50 ms`, acotamiento estricto a `[-10000, +10000] ms`, desplazamiento en `findActiveLineIndex` y `findActiveWordIndex` (ELRC), cálculo de tap-to-seek `(lineTs - userOffsetMs).coerceAtLeast(0L)` con reactivación de auto-scroll y reinicio al cargar nuevas letras.
5. **`robertoUsesSleepTimerWithAutoPauseAndCleanCancellation` — PASS**
   - **Aserciones clave:** Reloj determinista inyectable para temporizador de 30 minutos (`1_800_000 ms`), cálculo preciso de `sleepTimerRemainingMs`, cancelación limpia (incluyendo `durationMs <= 0`), y auto-pausa a `PlaybackState.PAUSED` con `telemetry.isPlaying == false` al vencer dentro de `advancePlayback`.
6. **`robertoConfiguresAbLoopWithClampingWrapAroundAndInvalidRejection` — PASS**
   - **Aserciones clave:** Rechazo de `setLoopB` sin `A` o cuando `B <= A`, clamping de `A` a `[0, durationMs]` y de `B` a `durationMs`, wrap-around exacto `A + ((nextPos - A) % (B - A))`, invalidación de `B` al mover `A >= B` y limpieza explícita con `clearAbLoop()`.
7. **`robertoSmartPreviousButtonRestartsAfterThreeSecondsAndRewindsAtOrBeforeBoundary` — FAIL (Defecto DEF-H5-02)**
   - **Aserciones clave:** A los `3_001 ms` reinicia la pista actual a `0 ms` manteniendo `currentIndex = 1` y `PLAYING`. A los `3_000 ms` (`<= 3000 ms`) retrocede correctamente al índice `0` y `0 ms`, pero **falla** al verificar que la reproducción continúe en `PlaybackState.PLAYING` (cae a `PlaybackState.READY`).
8. **`robertoPersistsFavoritesAndCapsRecentHistoryAtFiftyItems` — PASS**
   - **Aserciones clave:** `toggleFavorite`, round-trip JSON local vía `LocalLibraryManager.exportFavoritesJson` / `importFavoritesJson`, restauración con `setFavorites`, historial reciente estrictamente acotado a `50` elementos (`MAX_RECENT_ITEMS`) tras reproducir 65 pistas y deduplicación LIFO al re-reproducir `track-020`.
9. **`robertoNavigatesHundredTrackLongSessionQueueWithoutIndexDrift` — FAIL (Defecto DEF-H5-01)**
   - **Aserciones clave:** Clamping de `startIndex` (`-5 -> 0`, `999 -> 99`) y recorrido completo `0 -> 99` funcionan a nivel de índice, pero al invocar `next()` manualmente desde `PLAYING` el estado cae a `READY`, impidiendo que `advancePlayback(2_000L)` avance y detenga la última pista en `PlaybackState.STOPPED` (permanece en `READY`).
10. **`robertoReservesManualScrollGracePeriodAndKaraokeWordTracking` — PASS**
    - **Aserciones clave:** Período de gracia manual de `3_500 ms` con reloj inyectable, centrado de ventana manual mientras está en pausa de auto-scroll, retorno automático tras expirar la gracia y seguimiento de palabras ELRC.
11. **`robertoHandlesRepeatOneAndSleepTimerInteractionAtTrackEnd` — PASS**
    - **Aserciones clave:** `RepeatMode.ONE` reinicia la misma pista en `0 ms` al alcanzar `durationMs` y el vencimiento del sleep timer pausa la reproducción antes de continuar.
12. **`robertoVerifiesMitAndLocalOnlyComplianceForAccessibilitySession` — PASS**
    - **Aserciones clave:** Filtrado Hi-Res (`96 kHz / 24-bit`), exportación/importación M3U8 local bloqueando `..` y `http://`, y auditoría `MitLocalStandardsValidator.auditRepository` sin hallazgos.
13. **`robertoReceivesDeterministicPlayerSnapshotsAndRemovesListenerCleanly` — PASS**
    - **Aserciones clave:** Suscripción a `PlayerStateListener`, recepción inmediata de snapshot `IDLE` y transiciones posteriores, y desuscripción limpia con `removeListener`.

---

## 5. Salida Exacta de Compilación y Ejecución

```text
$ mkdir -p build/test-run/helium-5/classes
$ java -cp "/usr/share/gradle/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -jvm-target 17 \
  -cp "build/offline/core_classes:/usr/share/gradle/lib/kotlin-stdlib-1.9.22.jar:/usr/share/gradle/lib/kotlin-reflect-1.9.22.jar:/usr/share/gradle/lib/junit-4.13.2.jar:/usr/share/gradle/lib/hamcrest-core-1.3.jar" \
  -d build/test-run/helium-5/classes \
  app/src/test/kotlin/org/hiresplayer/qa/Persona41to45AccessibilityPlaybackTest.kt
$ java -cp "build/test-run/helium-5/classes:build/offline/core_classes:/usr/share/gradle/lib/kotlin-stdlib-1.9.22.jar:/usr/share/gradle/lib/kotlin-reflect-1.9.22.jar:/usr/share/gradle/lib/junit-4.13.2.jar:/usr/share/gradle/lib/hamcrest-core-1.3.jar" \
  -Dsonora.project.root=/home/antigravity/oboe-hires-player \
  org.junit.runner.JUnitCore org.hiresplayer.qa.Persona41to45AccessibilityPlaybackTest

JUnit version 4.13.2
.........E..E..
Time: 0.346
There were 2 failures:
1) robertoSmartPreviousButtonRestartsAfterThreeSecondsAndRewindsAtOrBeforeBoundary(org.hiresplayer.qa.Persona41to45AccessibilityPlaybackTest)
java.lang.AssertionError: expected:<PLAYING> but was:<READY>
	at org.junit.Assert.fail(Assert.java:89)
	at org.junit.Assert.failNotEquals(Assert.java:835)
	at org.junit.Assert.assertEquals(Assert.java:120)
	at org.junit.Assert.assertEquals(Assert.java:146)
	at org.hiresplayer.qa.Persona41to45AccessibilityPlaybackTest.robertoSmartPreviousButtonRestartsAfterThreeSecondsAndRewindsAtOrBeforeBoundary(Persona41to45AccessibilityPlaybackTest.kt:339)
2) robertoNavigatesHundredTrackLongSessionQueueWithoutIndexDrift(org.hiresplayer.qa.Persona41to45AccessibilityPlaybackTest)
java.lang.AssertionError: expected:<STOPPED> but was:<READY>
	at org.junit.Assert.fail(Assert.java:89)
	at org.junit.Assert.failNotEquals(Assert.java:835)
	at org.junit.Assert.assertEquals(Assert.java:120)
	at org.junit.Assert.assertEquals(Assert.java:146)
	at org.hiresplayer.qa.Persona41to45AccessibilityPlaybackTest.robertoNavigatesHundredTrackLongSessionQueueWithoutIndexDrift(Persona41to45AccessibilityPlaybackTest.kt:434)

FAILURES!!!
Tests run: 13,  Failures: 2
```

---

## 6. Defectos de Producción Encontrados (SIN modificar `app/src/main/**`)

### DEF-H5-01 — `PlayerController.next()` detiene la reproducción activa al cambiar de pista manualmente
- **Ubicación:** `app/src/main/kotlin/org/hiresplayer/core/player/PlayerController.kt`, líneas **285–290** (y línea **467** en `openCurrentTrackStream()`).
- **Causa raíz:** En `next(autoAdvance = false)`, se llama a `openCurrentTrackStream()` en la línea 285 antes de comprobar `if (state == PlaybackState.PLAYING || autoAdvance)` en la línea 287. Sin embargo, `openCurrentTrackStream()` asigna incondicionalmente `state = PlaybackState.READY` (línea 467), sobrescribiendo el estado `PLAYING` previo. Como resultado, `state == PlaybackState.PLAYING` evalúa siempre a `false` cuando `autoAdvance == false`.
- **Comportamiento esperado:** Si el reproductor estaba en `PlaybackState.PLAYING` antes de invocar `next()`, debe reabrir el stream Oboe, llamar a `engine.start()` y permanecer en `PlaybackState.PLAYING` (tal como hace correctamente `setPreferExclusive()` guardando `val wasPlaying = state == PlaybackState.PLAYING` en la línea 400).
- **Comportamiento actual:** Al pulsar "Siguiente" mientras se reproduce, el motor queda detenido (`telemetry.isPlaying == false`) y el estado cae a `PlaybackState.READY`, rompiendo también `advancePlayback()` posterior.
- **Reproducción:** `robertoNavigatesHundredTrackLongSessionQueueWithoutIndexDrift` (línea 434).

### DEF-H5-02 — `PlayerController.previous()` pierde el estado `PLAYING` y no reanuda el motor Oboe al retroceder de pista
- **Ubicación:** `app/src/main/kotlin/org/hiresplayer/core/player/PlayerController.kt`, líneas **310–314** (y línea **467** en `openCurrentTrackStream()`).
- **Causa raíz:** Al retroceder a la pista anterior (`positionMs <= RESTART_THRESHOLD_MS`), `previous()` invoca `openCurrentTrackStream()` en la línea 310, lo que sobreescribe `state = PlaybackState.READY` antes de evaluar `if (state == PlaybackState.PLAYING)` en la línea 312. Además, dentro del bloque `if` (línea 313) tampoco se restablece `state = PlaybackState.PLAYING` tras `engine.start()`.
- **Comportamiento esperado:** Guardar `val wasPlaying = state == PlaybackState.PLAYING` antes de `openCurrentTrackStream()`, y si `wasPlaying`, invocar `engine.start()` y asignar `state = PlaybackState.PLAYING`.
- **Comportamiento actual:** Al retroceder a la pista anterior durante reproducción activa, el audio se corta y el estado queda en `PlaybackState.READY`.
- **Reproducción:** `robertoSmartPreviousButtonRestartsAfterThreeSecondsAndRewindsAtOrBeforeBoundary` (línea 339).

---

## 7. Recomendaciones UX / Producto (Persona 44 años)
1. **Corregir preservación de estado `wasPlaying` en `next()`, `previous()` y `removeFromQueue()`** en `PlayerController.kt` para evitar pausas inesperadas en sesiones largas de escucha continua.
2. **Normalizar `withIncreasedFont` / `withDecreasedFont` sobre `clampedFontSizeSp`** en `AccessibilityConfig` (`AudioModels.kt:121-125`): actualmente operan sobre `lyricsFontSizeSp` sin acotar previo, por lo que una instancia cargada con valor corrupto/externo `48f` al llamar `withDecreasedFont(2f)` retorna `32f` en lugar de `30f`.
3. **Añadir acceso rápido a presets de accesibilidad en UI** (por ejemplo, perfil "Lectura Nocturna" con `26sp`, `highContrastMode = true`, `reducedMotion = true`, `largeTouchTargets = true`) y confirmación háptica/visual discreta al activar el temporizador de sueño.
4. **Exponer persistencia directa del historial reciente (`recentTrackIds`) en `LocalLibraryManager`** de forma simétrica a `exportFavoritesJson` / `importFavoritesJson`, para que usuarios de sesiones largas conserven sus últimas 50 pistas entre reinicios del dispositivo.
