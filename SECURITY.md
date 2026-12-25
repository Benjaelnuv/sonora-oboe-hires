# Política de Seguridad — SonoraOboe

## Principios de privacidad y seguridad
- **Local-first**: la aplicación opera sin conexión por defecto (`localOnlyMode = true`).
- **Sin telemetría**: no existen endpoints de analíticas ni recolección de datos personales.
- **Playlists seguras**: el importador/exportador M3U8 bloquea rutas con *path traversal* (`..`) y valida esquemas locales.
- **Respeto a DRM**: la captura de audio para espectrogramas en Android solo utiliza la API oficial `AudioPlaybackCaptureConfiguration` con consentimiento explícito del usuario (`MediaProjection`).
- **Cero secretos embebidos**: nunca se incluyen claves de API ni credenciales en el código fuente.

## Reporte de vulnerabilidades
Si detectas una vulnerabilidad (por ejemplo, corrupciones de memoria en C++, parsing inseguro de FLAC/WAV/M3U8 o filtración de tráfico en modo local):
1. No abras un issue público con el exploit.
2. Prepara un caso de prueba mínimo reproducible (preferiblemente en JUnit 4 o CTest).
3. Contacta a los mantenedores del repositorio con el asunto `[SECURITY] SonoraOboe`.
