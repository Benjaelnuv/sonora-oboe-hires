# Changelog

Todos los cambios relevantes de **SonoraOboe** siguen [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/) y [Versionado Semántico](https://semver.org/).

## [1.0.0] - 2026-12-25
### Añadido
- Motor nativo C++17 con **Google Oboe** (Exclusive/Shared, Hi-Res hasta 384 kHz, ring buffer lock-free, reconexión USB DAC, DSP EQ 10 bandas + ReplayGain + Bit-Perfect bypass).
- Analizador FFT/STFT nativo y Kotlin para verificación de autenticidad Hi-Res y detección de falsos upsamples.
- Integración local-first con **YouTube Music** (perfiles espectrales offline, espectrograma diferencial ΔdB, correlación Pearson sub-16 kHz, cliente HTTP opt-in bloqueado en modo local y captura oficial `AudioPlaybackCaptureConfiguration`).
- Letras desplazables LRC / Enhanced LRC con karaoke por palabra, scroll manual con gracia, *tap-to-seek*, ajuste de offset y accesibilidad (`14sp..32sp`, alto contraste).
- Biblioteca local, búsqueda, filtros Hi-Res, M3U8 seguro, cola, shuffle, repeat, Loop A-B, Sleep Timer y favoritos en JSON puro.
- Grafo de progreso DAG y auditoría QA multi-agente (1 agente Neon + 5 subagentes Helium, edades 18–45 años).
