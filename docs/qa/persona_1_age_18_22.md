# Reporte de QA — Persona 1 (`N6_HELIUM_1`): Mateo, 19 años

**Proyecto:** SonoraOboe (`oboe-hires-player`, licencia MIT, 100% local-first)  
**Rol QA:** Helium 1 (`N6_HELIUM_1`)  
**Rango de edad / Perfil:** 18–22 años — UX móvil, letras desplazables (LRC/ELRC), búsqueda rápida y control de cola  
**Suite de pruebas:** `app/src/test/kotlin/org/hiresplayer/qa/Persona18to22LyricsUiTest.kt`  
**Directorio aislado de compilación:** `build/test-run/helium-1`  

---

## 1. Perfil de la Persona (Mateo, 19 años)

Mateo estudia ingeniería y escucha música local Hi-Res (FLAC/WAV/ALAC) y pistas estándar en el transporte público usando su teléfono Android. Sus prioridades de experiencia de usuario son:
- **Letras sincronizadas fluidas:** Soporte para LRC clásico, ELRC palabra por palabra (karaoke) y estribillos compactados con múltiples timestamps (`[00:30.00][01:45.50]Estribillo`).
- **Tolerancia a archivos reales:** Fallback limpio a texto plano sin marcas de tiempo, manejo seguro de letras vacías y etiquetas comunitarias malformadas.
- **Control táctil de letras:** Tocar cualquier línea (*tap-to-seek*) respetando el `offsetMs` de sincronización, y desplazamiento manual libre con retorno automático tras un período de gracia configurable.
- **Búsqueda y cola ágiles:** Búsqueda rápida por título/artista/álbum insensible a mayúsculas, shuffle determinista sin destruir el orden visual de la cola, modos `RepeatMode` (`OFF`, `ALL`, `ONE`) y reordenamiento/edición de cola sin interrumpir la pista actual.

---

## 2. Entorno de Ejecución y Comandos

- **JVM / Compilador:** `org.jetbrains.kotlin.cli.jvm.K2JVMCompiler` (`-no-stdlib -jvm-target 17`, Kotlin `1.9.22`)
- **Runner:** JUnit `4.13.2` (sin dependencias `android.*`, ejecutado offline contra `build/offline/core_classes` y `InMemoryOboeSimulator`)
- **Propiedad de raíz:** `-Dsonora.project.root=/home/antigravity/oboe-hires-player`

### Comandos exactos ejecutados

```bash
mkdir -p build/test-run/helium-1/classes && \
java -cp "/usr/share/gradle/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -jvm-target 17 \
  -cp "build/offline/core_classes:/usr/share/gradle/lib/kotlin-stdlib-1.9.22.jar:/usr/share/gradle/lib/kotlin-reflect-1.9.22.jar:/usr/share/gradle/lib/junit-4.13.2.jar:/usr/share/gradle/lib/hamcrest-core-1.3.jar" \
  -d build/test-run/helium-1/classes \
  app/src/test/kotlin/org/hiresplayer/qa/Persona18to22LyricsUiTest.kt && \
java -cp "build/test-run/helium-1/classes:build/offline/core_classes:/usr/share/gradle/lib/kotlin-stdlib-1.9.22.jar:/usr/share/gradle/lib/kotlin-reflect-1.9.22.jar:/usr/share/gradle/lib/junit-4.13.2.jar:/usr/share/gradle/lib/hamcrest-core-1.3.jar" \
  -Dsonora.project.root=/home/antigravity/oboe-hires-player \
  org.junit.runner.JUnitCore org.hiresplayer.qa.Persona18to22LyricsUiTest
```

### Salida exacta de JUnit

```text
JUnit version 4.13.2
.........E.....
Time: 0.287
There was 1 failure:
1) repeatModesOffAllOneControlTrackEndAndWrapAround(org.hiresplayer.qa.Persona18to22LyricsUiTest)
java.lang.AssertionError: previous() mientras estaba PLAYING debe mantener PlaybackState.PLAYING tras abrir la pista anterior expected:<PLAYING> but was:<READY>
	at org.junit.Assert.fail(Assert.java:89)
	at org.junit.Assert.failNotEquals(Assert.java:835)
	at org.junit.Assert.assertEquals(Assert.java:120)
	at org.junit.Assert.assertEquals(Assert.java:146)
	at org.hiresplayer.qa.Persona18to22LyricsUiTest.repeatModesOffAllOneControlTrackEndAndWrapAround(Persona18to22LyricsUiTest.kt:461)

FAILURES!!!
Tests run: 14,  Failures: 1
```

**Resumen numérico:** 14 pruebas ejecutadas · **13 aprobadas** · **1 fallida** (causada por defecto real en producción).

---

## 3. Matriz de Casos de Prueba (`Persona18to22LyricsUiTest`)

| # | Método `@Test` | Área de enfoque | Estado | Aserciones clave |
|---|---|---|---|---|
| 1 | `parsesStandardLrcWithMetadataAndOffset` | Parseo LRC estándar | PASS | Extrae `[ti:]`, `[ar:]`, `[al:]`, `[offset:-250]`, `[mm:ss.xx]` y `[mm:ss.xxx]` a `ms` exactos; `isSynced = true`. |
| 2 | `parsesElrcWordByWordAndTracksActiveWord` | ELRC palabra por palabra | PASS | Parsea `<mm:ss.xx>palabra` en `LyricWord`, reconstruye `text` limpio y valida `findActiveWordIndex` por rango temporal. |
| 3 | `expandsMultiTimestampChorusLinesInChronologicalOrder` | Estribillos multi-timestamp | PASS | Expande `[00:30.00][01:45.50]Estribillo` en 2 entradas y ordena cronológicamente líneas fuera de orden. |
| 4 | `handlesPlainTextFallbackAndEmptyLyricsSafely` | Fallback texto plano y vacío | PASS | Texto plano genera `isSynced = false` y `onLineTapped` devuelve `null`; entrada en blanco devuelve ventana vacía sin excepciones. |
| 5 | `tapToSeekRespectsPositiveAndNegativeSyncOffsetAndClampsZero` | Tap-to-seek + `offsetMs` | PASS | Calcula `lineTs - userOffsetMs`, hace clamp a `0L`, soporta `nudgeOffsetMs(±50)` dentro de `[-10000, +10000]` y reactiva auto-scroll. |
| 6 | `manualScrollPausesAutoFollowAndResumesAfterGracePeriod` | Scroll manual + gracia | PASS | `onUserManualScroll` centra ventana en línea explorada, reinicia temporizador ante nuevo gesto, expira exactamente a 3500 ms y soporta `resumeAutoScroll()`. |
| 7 | `computeWindowAdaptsVisibleLinesToMobileFontSizes` | UX móvil / fuente accesible | PASS | `14sp` muestra más líneas visibles que `32sp` (mínimo 3), con clamping de `AccessibilityConfig` en `[14f, 32f]`. |
| 8 | `quickSearchFiltersByTitleArtistAlbumCaseInsensitiveAndTrimmed` | Búsqueda rápida local | PASS | `LocalLibraryManager.search` recorta espacios, busca substring insensible a mayúsculas en título/artista/álbum y combina con `hiResOnly`. |
| 9 | `shufflePreservesQueueOrderAndProducesDeterministicSequenceWithSeed` | Shuffle determinista | PASS | Mantiene orden original en `snapshot.queue`, evita repetición consecutiva con `queue.size > 1` y reproduce secuencia idéntica con `Random(2026)`. |
| 10 | `repeatModesOffAllOneControlTrackEndAndWrapAround` | Repeat OFF/ALL/ONE + `previous()` | **FAIL** | Valida `OFF` (`STOPPED`), `ALL` (wrap-around `next`), `ONE` (reinicio en `0L`) y `smart previous` (>3000 ms). **Falla al verificar que `previous()` mantiene `PLAYING` tras cambiar de pista.** |
| 11 | `queueReorderingPreservesCurrentTrackAcrossAllMoveDirections` | Reordenamiento de cola | PASS | `moveQueueItem` mantiene `currentTrack()` consistente al mover elementos antes/después de la actual o la actual misma; rechaza índices inválidos. |
| 12 | `queueAddPlayNextAndRemoveMaintainConsistentPlaybackIndex` | Edición dinámica de cola | PASS | `playNext`, `addToQueue`, `removeFromQueue` (anterior, actual, fuera de rango) y `clearQueue` mantienen `currentIndex`, `positionMs` y estado `IDLE`. |
| 13 | `tapToSeekOnControllerSyncsPlayerAndLyricsWindowEndToEnd` | Flujo integrado móvil | PASS | Reproduce track con ELRC embebida, scrollea manualmente, toca línea 2 (`seekTo(19_800L)`) y verifica palabra activa en `LyricsWindow`. |
| 14 | `malformedTagsAndOutOfOrderLyricsDoNotCrashMobileView` | Resiliencia LRC | PASS | Maneja `[offset:invalido]`, tags desconocidos, formato `[mm:ss:xx]` con dos puntos y líneas sueltas sin lanzar excepciones. |

---

## 4. Defectos Reales Encontrados en Producción

### DEF-HELIUM1-01 (Severidad: Alta) — `PlayerController.previous()` pierde el estado `PLAYING` al cambiar a la pista anterior

- **Archivo y líneas:** `app/src/main/kotlin/org/hiresplayer/core/player/PlayerController.kt`, líneas **310–314** (y `openCurrentTrackStream()` en línea **467**).
- **Reproducción:** Caso `Persona18to22LyricsUiTest.repeatModesOffAllOneControlTrackEndAndWrapAround` (líneas 459–465).
- **Causa raíz:**
  1. Cuando el usuario está reproduciendo (`state == PlaybackState.PLAYING`) y pulsa *Anterior* (`previous()`) con `positionMs <= 3000L`, el método llama a `openCurrentTrackStream()` en la línea **310**.
  2. `openCurrentTrackStream()` asigna incondicionalmente `state = PlaybackState.READY` en la línea **467**.
  3. A continuación, la línea **312** evalúa `if (state == PlaybackState.PLAYING)` — condición que **siempre es `false`** porque `state` acaba de sobrescribirse a `READY`.
  4. Como consecuencia, nunca se invoca `engine.start()` y el reproductor queda detenido en `PlaybackState.READY` en lugar de continuar reproduciendo la pista anterior.
- **Comportamiento esperado:** Capturar `val wasPlaying = state == PlaybackState.PLAYING` antes de `openCurrentTrackStream()` (igual que ya lo hace `setPreferExclusive` en las líneas 400–405) y, si `wasPlaying`, ejecutar `engine.start()` y restaurar `state = PlaybackState.PLAYING`.

### DEF-HELIUM1-02 (Severidad: Alta — hermano de DEF-HELIUM1-01) — `PlayerController.next(autoAdvance = false)` pierde el estado `PLAYING` en salto manual de pista

- **Archivo y líneas:** `app/src/main/kotlin/org/hiresplayer/core/player/PlayerController.kt`, líneas **285–290**.
- **Descripción:** Exactamente el mismo patrón defectuoso ocurre en `next(autoAdvance: Boolean = false)`:
  - En la línea **285** se llama a `openCurrentTrackStream()`, lo que fuerza `state = PlaybackState.READY`.
  - En la línea **287** se evalúa `if (state == PlaybackState.PLAYING || autoAdvance)`. Cuando el avance es automático (`autoAdvance = true`), el segundo término oculta el bug; pero cuando Mateo pulsa manualmente el botón *Siguiente* (`next(autoAdvance = false)`) mientras escucha música (`PLAYING`), `state == PlaybackState.PLAYING` ya es `false`, no se llama a `engine.start()` y la música se detiene en `READY`.

---

## 5. Observaciones de UX y Recomendaciones de Producto

1. **Búsqueda insensible a tildes/diacríticos en `LocalLibraryManager.search` (`LocalLibraryManager.kt:53-60`):**  
   Actualmente `filter()` solo aplica `.trim().lowercase()`. En español, si Mateo escribe `"cancion"` o `"electrica"` en el teclado móvil sin acentos, no encontrará `"Canción"` ni `"Ciudad Eléctrica"`. Se recomienda normalizar con `java.text.Normalizer.Form.NFD` removiendo marcas diacríticas (`\p{InCombiningDiacriticalMarks}+`) tanto en `query` como en los campos indexados.
2. **Historial real de Shuffle para `previous()` (`PlayerController.kt:296-317`):**  
   Cuando `shuffleEnabled == true`, `next()` elige índices aleatorios, pero `previous()` retrocede linealmente (`currentIndex - 1`), por lo que no regresa a la canción que Mateo acaba de escuchar. Conviene mantener una pila `shuffleHistory` para que el botón *Anterior* deshaga el camino aleatorio real.
3. **Interacción Shuffle + `RepeatMode.OFF` (`PlayerController.kt:263-282`):**  
   Con `shuffleEnabled == true` y `repeatMode == RepeatMode.OFF`, `next(autoAdvance = true)` sigue escogiendo pistas aleatorias indefinidamente en lugar de detener la cola tras completar una vuelta de todas las canciones. Se sugiere un orden barajado finito o conjunto de pistas pendientes cuando `repeatMode == OFF`.
4. **Espacios entre múltiples timestamps o texto previo a etiquetas ELRC (`LrcParser.kt:57, 76-78`):**  
   - En líneas con espacio entre marcas (`[00:30.00] [01:45.50]Estribillo`), `if (m.range.first == endOfTags)` detiene el agrupamiento en el primer tag. Permitir espacios opcionales entre tags consecutivos mejora compatibilidad con archivos LRC de usuarios.
   - Si una línea ELRC tiene una palabra inicial antes del primer `<mm:ss.xx>`, `wordMatches.joinToString("")` la omite del texto limpio. Conviene preservar el prefijo previo al primer `<...>` si existiera.
