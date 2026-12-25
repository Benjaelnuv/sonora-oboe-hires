# SonoraOboe — Reproductor Nativo Hi-Res Open Source (Kotlin + Google Oboe)

**SonoraOboe** es un reproductor de audio nativo para Android escrito en **Kotlin** y **C++17** con integración de **Google Oboe**, diseñado bajo **licencia MIT** y **modo 100% local por defecto** (cero telemetría, cero rastreo, cero dependencias en la nube obligatorias).

## Características principales
- **Motor Nativo Hi-Res (Google Oboe C++17)**:
  - Salida de baja latencia (`PerformanceMode::LowLatency`), `SharingMode::Exclusive` con fallback automático a `SharingMode::Shared`, PCM float32 de 44.1 kHz hasta 384 kHz.
  - Buffer circular lock-free SPSC (zero allocations en `onAudioReady`), conteo de XRuns y reconexión automática ante `ErrorDisconnected` (DAC USB / audífonos).
  - Modo **Bit-Perfect Bypass** o DSP opcional (EQ paramétrico biquad de 10 bandas, preamp ReplayGain y limitador suave `-0.5 dBFS`).
- **Letras desplazables (LRC / ELRC)**:
  - Búsqueda binaria $O(\log N)$ de línea activa y karaoke palabra por palabra (`<mm:ss.xx>`).
  - Desplazamiento manual libre con ventana de gracia antes de retomar auto-scroll, *tap-to-seek*, ajuste de offset (`±50 ms`, límite `±10 000 ms`), escalado de fuente accesible (`14sp..32sp`) y modo alto contraste.
- **Análisis de Espectrograma y Comparación con YouTube Music**:
  - FFT/STFT Radix-2 con ventanas Hann y Blackman-Harris normalizadas (`2.0 / windowSum`).
  - Detección de frecuencia de corte efectiva, pendiente *brickwall*, energía ultrasónica (`>20 kHz`) y falsos Hi-Res (*upsampled*).
  - Comparación espectral diferencial ($\Delta\text{dB}$) y correlación Pearson sub-16 kHz frente a perfiles de referencia de YouTube Music (`AAC 140 128k`, `Opus 251 160k`, `AAC 141 256k`) o captura autorizada por el usuario en Android (`AudioPlaybackCaptureConfiguration` + `MediaProjection`).
  - **Modo Local estricto por defecto**: cualquier llamada HTTP remota a YouTube Music está bloqueada a menos que el usuario la habilite explícitamente.
- **Funciones de reproductor Open Source**:
  - Cola de reproducción, reproducción aleatoria (*shuffle*), modos de repetición, **Loop A-B**, **Sleep Timer**, favoritos, historial reciente, biblioteca local con búsqueda/filtros y listas **M3U8** seguras (bloqueo de *path traversal*).
  - Auditor programático de cumplimiento MIT y privacidad local (`MitLocalStandardsValidator`).

## Arquitectura del Proyecto
```
oboe-hires-player/
├── app/src/main/cpp/          # Motor C++17 con Google Oboe, RingBuffer, DSP EQ y STFT/FFT
├── app/src/main/kotlin/
│   ├── org/hiresplayer/core/  # Lógica pura Kotlin (0 imports android.*)
│   └── org/hiresplayer/android/ # UI nativa Android SDK 35, Services y puente JNI
├── app/src/main/res/          # Recursos Material nativos (sin AppCompat/Material3 externo)
├── app/src/test/kotlin/       # Pruebas unitarias JUnit 4 (Base + 5 Personas QA 18–45 años)
├── tests/native/              # Pruebas unitarias C++17 (CMake + CTest + oboe_host_stub.h)
├── docs/                      # Grafo de progreso (JSON/Mermaid) y reportes QA documentados
└── scripts/                   # Automatización offline y actualización del grafo
```

## Compilación y Verificación Offline (esta VM)
En entornos sin conexión a internet o sin NDK instalado, ejecuta:
```bash
./scripts/run_offline_tests.sh
```
Este script ejecuta:
1. `aapt2 compile` + `aapt2 link` de `res/` y `AndroidManifest.xml` contra Android SDK API 35.
2. Compilación de todo `app/src/main/kotlin/` (`core/` + `android/`) con `K2JVMCompiler` 1.9.22.
3. Ejecución de todas las pruebas JUnit 4 (`core/` + suites QA de 18–45 años).
4. Compilación y ejecución de todas las pruebas C++17 con `cmake` y `ctest`.

## Compilar el APK completo en Android Studio (con NDK + Internet)
1. Abre la carpeta `/home/antigravity/oboe-hires-player` en **Android Studio** (con Android SDK 35, NDK r26+ y CMake 3.22.1+ instalados).
2. Sincroniza Gradle: descargará `com.google.oboe:oboe:1.9.0` vía **Prefab** y enlazará `oboe::oboe` en `CMakeLists.txt`.
3. Ejecuta `./gradlew assembleDebug` o presiona **Run** sobre un dispositivo Android API 29+ (recomendado con DAC USB Hi-Res).

## Licencia
Distribuido bajo la licencia [MIT](LICENSE). Consulta [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) y [SECURITY.md](SECURITY.md).
