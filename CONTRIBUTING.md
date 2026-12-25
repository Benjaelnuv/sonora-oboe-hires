# Guía de Contribución — SonoraOboe

¡Gracias por contribuir a **SonoraOboe**! Al enviar un cambio aceptas que se publique bajo la licencia **MIT**.

## Estándares del repositorio
1. Todo archivo `.kt`, `.cpp` y `.h` debe comenzar con `// SPDX-License-Identifier: MIT`.
2. El paquete `org.hiresplayer.core` **no debe importar** clases de `android.*` ni librerías externas de pago/telemetría.
3. El modo **100% local (`localOnlyMode = true`)** debe mantenerse como valor predeterminado.
4. Ningún cambio debe incluir claves de API, tokens, rastreadores analíticos ni mecanismos para evadir DRM.
5. Toda nueva funcionalidad debe incluir pruebas unitarias documentadas (KDoc / comentarios Doxygen).

## Flujo de trabajo
1. Crea una rama descriptiva (`feat/...`, `fix/...`, `docs/...`).
2. Realiza cambios enfocados y ejecuta `./scripts/run_offline_tests.sh`.
3. Verifica que `docs/PROGRESS_GRAPH.md` refleje el estado real si agregas suites de prueba.
4. Abre un Pull Request explicando qué problema resuelve y cómo fue verificado.
