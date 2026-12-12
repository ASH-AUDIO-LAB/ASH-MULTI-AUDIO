# ASH MULTI AUDIO

Aplicación Android experimental para validar la reproducción de audio de una misma fuente local hacia dos salidas Bluetooth seleccionadas.

## Estado real

El proyecto compila mediante GitHub Actions y genera un APK de depuración. Esto verifica la compilación, no la compatibilidad de doble Bluetooth del teléfono. No se considera terminado ni validado hasta realizar pruebas acústicas en el HONOR 90 Smart (CLK-NX1).

## Funciones presentes en el código

- Detección de salidas Bluetooth A2DP y de altavoces Bluetooth LE que Android expone como `TYPE_BLE_SPEAKER`.
- Selección manual de hasta dos salidas detectadas.
- Conservación de la selección al actualizar la lista mientras los dispositivos sigan conectados.
- Actualización de la lista ante eventos de conexión/desconexión.
- Prueba de tonos diferentes mediante dos objetos `AudioTrack` independientes.
- Selección de un archivo local mediante el selector de documentos y decodificación con `MediaExtractor`/`MediaCodec`.
- Envío del PCM decodificado a los dos canales mediante colas acotadas y un hilo de escritura independiente por salida, para evitar que una escritura lenta bloquee directamente a la otra.\n- Comprobación de la ruta efectiva comunicada por Android también durante la reproducción de archivos.\n- Validación del formato PCM (actualmente PCM de 16 bits, mono o estéreo), alineación de fotogramas y cambios de formato inesperados; los formatos no admitidos se rechazan de forma explícita.
- Controles de volumen independientes para los `AudioTrack` activos.
- Solicitud de una salida preferida distinta para cada canal y lectura de `AudioTrack.routedDevice` durante la prueba de tonos.
- Servicio Android de primer plano declarado para la sesión de reproducción de archivos.
- Parada y liberación de recursos al detener la reproducción o cerrar la actividad.

## Pendiente de validar o completar

- Compatibilidad real de dos salidas Bluetooth simultáneas en el HONOR 90 Smart.
- Confirmación acústica de que ambos altavoces emiten a la vez.
- Confirmación acústica de las dos salidas durante la reproducción de archivos, además del diagnóstico de rutas que informa Android.
- Estabilidad prolongada, pantalla apagada, cambio de aplicación y desconexiones durante la reproducción.
- Sincronización y compensación de latencia entre altavoces.
- Ampliar el soporte de formatos PCM (por ejemplo, PCM float) y archivos multicanal.
- Reproductor completo: pausa, reanudación, avance, biblioteca y estado de reproducción.
- Verificación de que el servicio de primer plano mantiene de forma fiable la sesión en los distintos firmwares Android.

## Límites importantes

- La aplicación reproduce archivos elegidos dentro de la propia aplicación. No intercepta ni duplica universalmente el audio de Spotify, YouTube u otras aplicaciones.
- `AudioTrack.setPreferredDevice()` solicita una ruta; que la petición sea aceptada no garantiza que el sistema/HAL mantenga dos salidas Bluetooth simultáneas.
- `AudioTrack.routedDevice` informa de la ruta que Android comunica, pero no demuestra que el altavoz físico esté emitiendo sonido.
- Android y el firmware del fabricante pueden impedir dos rutas A2DP simultáneas para una aplicación normal.
- No se garantiza sincronización perfecta entre marcas/modelos.

## Compilación

GitHub Actions compila automáticamente un APK de depuración al subir cambios a `main`. El paquete se publica como artefacto de la ejecución. Una compilación correcta no equivale a una prueba funcional en el teléfono.


### Ajuste manual de sincronización (experimental)
- Cada canal dispone de un retardo inicial ajustable de 0 a 1500 ms, en pasos de 25 ms.
- El valor se aplica al iniciar la siguiente prueba o reproducción de archivo y se conserva mientras la aplicación siga abierta.
- Es una compensación manual aproximada del inicio; no mide ni corrige automáticamente la latencia variable de Bluetooth durante la reproducción.
- La sincronización real entre altavoces debe validarse escuchando ambos dispositivos y ajustando el retardo en el teléfono de destino.


### Preferencias guardadas
Los niveles de volumen independientes de los dos canales y sus retardos iniciales se guardan en las preferencias privadas de la aplicación. Se restauran al volver a abrirla. Los ajustes se aplican al siguiente inicio de reproducción; el volumen también se aplica al crear cada nuevo canal.


### Selección recordada de altavoces
La aplicación guarda los dos dispositivos elegidos y trata de reconocerlos al reconectar. Utiliza la dirección Bluetooth cuando Android la expone; si el fabricante la oculta, recurre al tipo y nombre del dispositivo, que no son identificadores únicos si hay dos altavoces con el mismo nombre. Si un altavoz guardado no está conectado, no lo sustituye silenciosamente por otro. La primera instalación propone hasta dos salidas detectadas; después respeta la selección guardada, incluso si se deja vacía.


### Cierre seguro de reproducción
Al detener una reproducción de archivo, la aplicación solicita primero el fin de las escrituras y deja que el hilo decodificador libere sus propios recursos. Si el cierre tarda más de 1,5 segundos, evita liberar los AudioTrack desde otro hilo mientras aún podrían estar utilizándose.


### Diagnóstico con señal idéntica
La pantalla ofrece dos pruebas: tonos diferentes para distinguir qué canal suena y un tono idéntico en ambos canales para comprobar la reproducción simultánea de la misma señal. La prueba de tonos no sustituye la reproducción de un archivo musical ni la comprobación acústica en dos altavoces reales.


### Pausa y reanudación
Durante la reproducción de un archivo local aparecen controles para pausar y reanudar los canales de audio activos conjuntamente. La pausa detiene la salida de los AudioTrack de la sesión; las colas de audio están limitadas para evitar crecimiento de memoria mientras se pausa. La función debe validarse en el dispositivo físico con dos salidas Bluetooth.


### Protección contra rutas no deseadas
La aplicación no continúa si Android rechaza la salida Bluetooth solicitada. Tras iniciar una sesión, comprueba la salida efectiva de cada AudioTrack; si cualquiera no coincide con el altavoz seleccionado, detiene la reproducción en lugar de aceptar silenciosamente una ruta alternativa. La comprobación de ruta del sistema no sustituye la verificación física del sonido.


### Cambio seguro entre sesiones
La app comprueba que el decodificador de la sesión anterior haya terminado de cerrarse antes de permitir iniciar otra reproducción o prueba. Así evita solapar dos sesiones que todavía estén liberando sus canales de audio.


### Pausa sin consumir las colas
Al pausar la reproducción de un archivo, la aplicación pausa los AudioTrack y detiene temporalmente el bucle de decodificación. Así no sigue produciendo bloques PCM que puedan llenar las colas limitadas mientras las salidas están detenidas. Al reanudar, el decodificador continúa desde el punto pendiente.


### Protección de selección y cierre de actividad
La selección de altavoces queda bloqueada mientras hay una prueba o reproducción activa, para evitar que la interfaz muestre una selección distinta de las rutas abiertas. Al destruir o recrear la Activity se solicita el cierre de la sesión de audio y sus recursos.


### Cierre seguro de tonos de diagnóstico
Al detener una prueba de tonos, se paran primero los AudioTrack para desbloquear posibles escrituras pendientes y después se espera a los hilos escritores. No se inicia otra sesión mientras queden hilos de audio de la prueba anterior activos.
