# ASH MULTI AUDIO

Aplicación Android experimental para comprobar si un teléfono permite reproducir simultáneamente por dos altavoces Bluetooth.

## Estado actual

La aplicación está en fase de validación técnica. El APK se compila automáticamente con GitHub Actions. No se considera demostrado el funcionamiento dual hasta probarlo físicamente en el teléfono de destino.

## Funciones implementadas en la prueba

- Detecta salidas Bluetooth Bluetooth A2DP y altavoces Bluetooth LE compatibles que Android expone como salida.
- Permite seleccionar manualmente hasta dos salidas detectadas.
- Incluye controles de volumen independientes para cada canal durante la prueba.
- Conserva la selección al actualizar la lista mientras los dispositivos sigan conectados.
- Actualiza la lista ante conexiones/desconexiones y detiene la prueba si ya no quedan dos altavoces Bluetooth seleccionables.
- Abre dos canales PCM independientes mediante `AudioTrack`.
- Permite elegir un archivo de audio local y decodificarlo a PCM para enviarlo a ambos canales.
- Utiliza un servicio de primer plano durante la reproducción de archivos para mantener visible la sesión de audio.
- Solicita una salida preferida distinta para cada canal.
- Genera tonos distintos para identificar cada canal.
- Consulta `AudioTrack.routedDevice` para mostrar la salida efectiva que Android informa para cada canal.
- Informa de si Android comunica dos identificadores de ruta diferentes.
- Detiene y libera los canales al pulsar **Detener audio** o cerrar la actividad.

## Qué falta demostrar

- Que el dispositivo Android/HONOR permite dos rutas Bluetooth simultáneas.
- Que ambos altavoces físicos emiten sonido a la vez.
- La estabilidad durante reproducción prolongada, cambios de conexión y pantalla apagada.
- La latencia y sincronización entre altavoces de distintas marcas.

Que `setPreferredDevice` acepte una selección o que `routedDevice` informe de dos rutas no sustituye la comprobación acústica real.

## Limitaciones

Esta prueba genera tonos propios de la aplicación. No captura ni duplica el audio de otras aplicaciones como Spotify o YouTube. Tampoco implementa todavía volumen independiente por altavoz, corrección de latencia, servicio de reproducción en segundo plano ni una interfaz de reproductor completa.

## Compilación

GitHub Actions compila automáticamente un APK de depuración al subir cambios a `main`. El archivo se publica como artefacto de la ejecución.
