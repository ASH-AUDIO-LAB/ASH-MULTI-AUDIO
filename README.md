# ASH MULTI AUDIO

Aplicación Android experimental para comprobar la reproducción simultánea en varias salidas de audio desde un mismo teléfono.

## Estado del proyecto

La base inicial está guardada en GitHub. La compilación automática se ejecuta mediante GitHub Actions en cada actualización de `main`.

## Primera versión

- Detecta salidas de audio disponibles.
- Identifica Bluetooth A2DP, Bluetooth LE, USB y altavoz integrado.
- Intenta abrir dos canales PCM independientes mediante `AudioTrack`.
- Solicita una salida preferida distinta para cada canal.
- Genera tonos de prueba independientes para identificar cada canal.
- Detiene y libera los canales al pulsar **Detener audio** o cerrar la actividad.

## Limitaciones importantes

Android y el fabricante pueden impedir que dos dispositivos Bluetooth A2DP reproduzcan a la vez. Que la aplicación compile o que `setPreferredDevice` acepte una selección no demuestra que la ruta física se haya aplicado. La compatibilidad debe verificarse en el teléfono y con los altavoces reales.

Esta versión es una prueba técnica inicial; todavía no duplica el audio de otras aplicaciones como Spotify o YouTube y no garantiza sincronización entre marcas.

## Compilación

GitHub Actions compila automáticamente un APK de depuración al subir cambios a `main`. El archivo se publica como artefacto de la ejecución.
