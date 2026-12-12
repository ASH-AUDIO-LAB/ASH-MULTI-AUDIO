package com.ashaudiolab.multiaudio

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

class MainActivity : Activity() {
    private lateinit var audioManager: AudioManager
    private lateinit var status: TextView
    private lateinit var devicesText: TextView
    private lateinit var devicesContainer: LinearLayout
    private lateinit var volumeContainer: LinearLayout
    private lateinit var pauseButton: Button
    private val playbackPaused = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private var tracks = mutableListOf<AudioTrack>()
    private var workers = mutableListOf<Thread>()
    private var mediaThread: Thread? = null
    private val mediaRunning = AtomicBoolean(false)
    private val speakerStartDelayMs = arrayOf(AtomicInteger(0), AtomicInteger(0))
    private val speakerVolumePercent = arrayOf(AtomicInteger(80), AtomicInteger(80))
    private val settings by lazy { getSharedPreferences("ash_multi_audio_settings", Context.MODE_PRIVATE) }
    private var selected = mutableSetOf<Int>()
    private val outputDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            runOnUiThread {
                refreshDevices()
                // Una conexión nueva no debe cambiar las dos salidas ya elegidas durante una sesión.
            }
        }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            runOnUiThread {
                val selectedOutputWasRemoved = removedDevices.any { selected.contains(it.id) }
                // Detener antes de refrescar: la lista puede proponer un altavoz de sustitución,
                // pero nunca debemos cambiar silenciosamente la ruta de una sesión activa.
                if (selectedOutputWasRemoved && (running.get() || mediaRunning.get())) {
                    stopTest("Se ha desconectado uno de los dos altavoces seleccionados. Audio detenido; vuelve a elegir ambos altavoces.")
                }
                refreshDevices()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        for (index in 0..1) {
            speakerStartDelayMs[index].set(settings.getInt("speaker_delay_$index", 0).coerceIn(0, 1500))
            speakerVolumePercent[index].set(settings.getInt("speaker_volume_$index", 80).coerceIn(0, 100))
        }
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 40)
        }
        buildUi()
        audioManager.registerAudioDeviceCallback(outputDeviceCallback, null)
        refreshDevices()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 40) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                refreshDevices()
            } else {
                status.text = "Permiso Bluetooth denegado. Autorízalo en Ajustes para identificar los altavoces."
            }
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(0xFF101010.toInt())
        }
        val title = TextView(this).apply {
            text = "ASH MULTI AUDIO"
            textSize = 25f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
        }
        val intro = TextView(this).apply {
            text = "Prueba dedicada a dos altavoces Bluetooth. No se utilizará el altavoz del teléfono ni una salida USB como sustituto."
            textSize = 15f
            setTextColor(0xFFCCCCCC.toInt())
            setPadding(0, 18, 0, 18)
        }
        status = TextView(this).apply {
            text = "Estado: listo"
            textSize = 14f
            setTextColor(0xFF80CBC4.toInt())
            setPadding(0, 12, 0, 12)
        }
        devicesText = TextView(this).apply {
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            text = "Altavoces Bluetooth disponibles:"
        }
        devicesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 8)
        }
        volumeContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 8)
        }
        val refresh = Button(this).apply { text = "Buscar / actualizar altavoces"; setOnClickListener { refreshDevices() } }
        val test = Button(this).apply { text = "Diagnóstico: tonos distintos"; setOnClickListener { startTest(false) } }
        val sameTest = Button(this).apply { text = "Diagnóstico: mismo tono en ambos"; setOnClickListener { startTest(true) } }
        val music = Button(this).apply { text = "Elegir música del teléfono"; setOnClickListener {
            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "audio/*"
            }
            startActivityForResult(pick, 51)
        } }
        pauseButton = Button(this).apply {
            text = "Pausar reproducción"
            setOnClickListener { toggleMusicPause() }
        }
        val stop = Button(this).apply { text = "Detener audio"; setOnClickListener { stopTest("Audio detenido") } }
        root.addView(title)
        root.addView(intro)
        root.addView(status)
        root.addView(devicesText)
        root.addView(devicesContainer)
        root.addView(TextView(this).apply {
            text = "Volumen independiente de cada canal"
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 12, 0, 0)
        })
        root.addView(volumeContainer)
        root.addView(refresh)
        root.addView(test)
        root.addView(sameTest)
        root.addView(music)
        root.addView(pauseButton)
        root.addView(stop)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun deviceIdentity(device: AudioDeviceInfo): String {
        val address = if (Build.VERSION.SDK_INT >= 28) {
            try { device.address?.trim().orEmpty() } catch (_: Exception) { "" }
        } else ""
        val name = try { device.productName?.toString()?.trim().orEmpty() } catch (_: Exception) { "" }
        return if (address.isNotBlank()) {
            "bt:${device.type}:${address.lowercase()}"
        } else {
            // Algunos fabricantes ocultan la dirección Bluetooth; el nombre es una alternativa menos precisa.
            "name:${device.type}:${name.lowercase()}"
        }
    }

    private fun saveSelectedSpeakerIdentities(eligible: List<AudioDeviceInfo>) {
        val keys = eligible.filter { selected.contains(it.id) }.map { deviceIdentity(it) }.toSet()
        settings.edit().putStringSet("selected_speakers", keys).putBoolean("speaker_selection_configured", true).apply()
    }

    private fun refreshDevices() {
        val previouslySelected = selected.toSet()
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val eligible = outputs.filter {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
        }.sortedBy { it.id }

        val savedKeys = settings.getStringSet("selected_speakers", emptySet())?.toSet().orEmpty()
        selected.clear()
        if (settings.getBoolean("speaker_selection_configured", false)) {
            selected.addAll(eligible.filter { deviceIdentity(it) in savedKeys }.map { it.id })
        } else {
            selected.addAll(previouslySelected.filter { id -> eligible.any { it.id == id } })
            if (selected.isEmpty() && eligible.isNotEmpty()) {
                eligible.take(2).forEach { selected.add(it.id) }
            }
            saveSelectedSpeakerIdentities(eligible)
        }

        devicesContainer.removeAllViews()
        if (eligible.isEmpty()) {
            devicesContainer.addView(TextView(this).apply {
                text = "No se detectan altavoces Bluetooth conectados. Empareja y conecta dos altavoces."
                textSize = 15f
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(0, 12, 0, 12)
            })
        } else {
            eligible.forEach { device ->
                val name = try {
                    device.productName?.toString() ?: "Dispositivo Bluetooth"
                } catch (_: SecurityException) {
                    "Dispositivo Bluetooth (permiso necesario)"
                }
                val checkBox = CheckBox(this).apply {
                    text = "$name · ${typeName(device.type)} · ID ${device.id}"
                    textSize = 14f
                    setTextColor(0xFFFFFFFF.toInt())
                    buttonTintList = android.content.res.ColorStateList.valueOf(0xFF80CBC4.toInt())
                    isChecked = selected.contains(device.id)
                    setOnCheckedChangeListener { buttonView, checked ->
                        if (running.get() || mediaRunning.get()) {
                            // No cambiar la selección visual durante una sesión: las rutas
                            // activas pertenecen a los dos dispositivos elegidos al arrancar.
                            buttonView.isChecked = selected.contains(device.id)
                            status.text = "Detén la reproducción antes de cambiar los altavoces."
                            return@setOnCheckedChangeListener
                        }
                        if (checked && selected.size >= 2) {
                            isChecked = false
                            status.text = "Puedes seleccionar como máximo dos altavoces."
                        } else {
                            if (checked) selected.add(device.id) else selected.remove(device.id)
                            saveSelectedSpeakerIdentities(eligible)
                            status.text = "Altavoces seleccionados: ${selected.size}/2"
                        }
                    }
                }
                devicesContainer.addView(checkBox)
            }
        }
        status.text = "Bluetooth detectados: ${eligible.size} · seleccionados: ${selected.size}/2"
    }

    private fun typeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Altavoz Bluetooth LE"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Altavoz del teléfono"
        else -> "Audio"
    }

    @Deprecated("Legacy activity result used for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 51 && resultCode == RESULT_OK) {
            data?.data?.let { startMusicPlayback(it) }
        }
    }

    private fun startMusicPlayback(uri: Uri) {
        stopTest("Preparando archivo de audio…")
        if (mediaThread?.isAlive == true || workers.any { it.isAlive }) {
            status.text = "La sesión anterior aún está cerrándose. Espera un momento antes de iniciar otra reproducción."
            return
        }
        playbackPaused.set(false)
        pauseButton.text = "Pausar reproducción"
        refreshDevices()
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { selected.contains(it.id) }
            .sortedBy { selected.indexOf(it.id) }
        if (outputs.size < 2) {
            status.text = "Conecta y selecciona dos altavoces Bluetooth antes de reproducir música."
            return
        }
        mediaRunning.set(true)
        try {
            startForegroundService(Intent(this, PlaybackKeepAliveService::class.java))
        } catch (e: Exception) {
            mediaRunning.set(false)
            status.text = "No se pudo iniciar el servicio de reproducción: ${e.message}"
            return
        }
        status.text = "Abriendo música…"
        mediaThread = thread(name = "ASH-Media-Decoder") {
            var extractor: MediaExtractor? = null
            var decoder: MediaCodec? = null
            val audioQueues = mutableListOf<ArrayBlockingQueue<ByteArray>>()
            val audioWriters = mutableListOf<Thread>()
            try {
                extractor = MediaExtractor()
                extractor.setDataSource(this, uri, null)
                var audioTrackIndex = -1
                var mime: String? = null
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val candidate = format.getString(MediaFormat.KEY_MIME)
                    if (candidate?.startsWith("audio/") == true) {
                        audioTrackIndex = i
                        mime = candidate
                        break
                    }
                }
                if (audioTrackIndex < 0 || mime == null) throw IllegalArgumentException("El archivo no contiene una pista de audio compatible.")
                extractor.selectTrack(audioTrackIndex)
                decoder = MediaCodec.createDecoderByType(mime)
                decoder.configure(extractor.getTrackFormat(audioTrackIndex), null, null, 0)
                decoder.start()

                var inputFinished = false
                var outputFinished = false
                var audioFormatReady = false
                val info = MediaCodec.BufferInfo()
                while (mediaRunning.get() && !outputFinished) {
                    // Al pausar, congelamos también el decodificador: las colas no se llenan
                    // mientras AudioTrack está pausado y la reanudación continúa desde el mismo punto.
                    if (playbackPaused.get()) {
                        Thread.sleep(25)
                        continue
                    }
                    if (!inputFinished) {
                        val inputIndex = decoder.dequeueInputBuffer(10000)
                        if (inputIndex >= 0) {
                            val inputBuffer = decoder.getInputBuffer(inputIndex)!!
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputFinished = true
                            } else {
                                decoder.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outputIndex = decoder.dequeueOutputBuffer(info, 10000)
                    when {
                        outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (audioFormatReady) {
                                throw IllegalStateException("El decodificador ha cambiado el formato PCM durante la reproducción. Se detiene para evitar mezclar formatos en las colas de los altavoces.")
                            }
                            val format = decoder.outputFormat
                            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            val channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            if (sampleRate !in 8000..192000) throw IllegalArgumentException("Frecuencia de audio no compatible: $sampleRate Hz.")
                            if (channelCount !in 1..2) throw IllegalArgumentException("Este archivo tiene $channelCount canales; la prueba admite mono o estéreo.")
                            val pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            } else {
                                AudioFormat.ENCODING_PCM_16BIT
                            }
                            if (pcmEncoding != AudioFormat.ENCODING_PCM_16BIT) {
                                throw IllegalArgumentException("El decodificador entrega PCM con codificación $pcmEncoding. De momento solo se admite PCM de 16 bits; no se enviará audio mal interpretado.")
                            }
                            val channelMask = if (channelCount == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                            val minBuffer = AudioTrack.getMinBufferSize(sampleRate, channelMask, pcmEncoding)
                            if (minBuffer <= 0) throw IllegalStateException("Formato PCM no compatible: $sampleRate Hz.")
                            outputs.take(2).forEachIndexed { index, device ->
                                val track = AudioTrack.Builder()
                                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate).setEncoding(pcmEncoding).setChannelMask(channelMask).build())
                                    .setBufferSizeInBytes(minBuffer.coerceAtLeast(8192) * 2)
                                    .setTransferMode(AudioTrack.MODE_STREAM)
                                    .build()
                                if (track.state != AudioTrack.STATE_INITIALIZED) {
                                    track.release()
                                    throw IllegalStateException("No se pudo inicializar el canal ${index + 1} para este archivo.")
                                }
                                val accepted = track.setPreferredDevice(device)
                                if (!accepted) {
                                    track.release()
                                    throw IllegalStateException("Android ha rechazado la salida Bluetooth solicitada para el canal ${index + 1}; no se iniciará en otra salida.")
                                }
                                track.setVolume(speakerVolumePercent[index].get() / 100f)
                                synchronized(tracks) { tracks.add(track) }
                                track.play()
                                if (playbackPaused.get()) track.pause()
                                val queue = ArrayBlockingQueue<ByteArray>(8)
                                audioQueues.add(queue)
                                val writer = thread(name = "ASH-File-Writer-$index") {
                                    try {
                                        // Compensación inicial manual por salida; no mide automáticamente la latencia Bluetooth.
                                        val startupDelay = speakerStartDelayMs[index].get()
                                        if (startupDelay > 0) Thread.sleep(startupDelay.toLong())
                                        while (true) {
                                            val pcm = queue.take()
                                            if (pcm.isEmpty()) break
                                            var offset = 0
                                            while (offset < pcm.size && mediaRunning.get()) {
                                                val written = track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                                                if (written <= 0) throw IllegalStateException("Error de escritura en el canal ${index + 1}: $written")
                                                offset += written
                                            }
                                        }
                                    } catch (e: Exception) {
                                        if (mediaRunning.get()) {
                                            mediaRunning.set(false)
                                            runOnUiThread { status.text = "Se ha interrumpido el canal ${index + 1}: ${e.message}" }
                                        }
                                    }
                                }
                                audioWriters.add(writer)
                                runOnUiThread {
                                    status.text = "Canal ${index + 1}: ${device.productName} · ruta solicitada ${if (accepted) "aceptada" else "rechazada"}"
                                }
                            }
                            audioFormatReady = true
                            runOnUiThread { buildVolumeControls() }

                            // Comprueba la ruta efectiva también durante la reproducción de archivos.
                            // La aceptación de setPreferredDevice() por sí sola no demuestra el enrutamiento.
                            val routeTracks = synchronized(tracks) { tracks.toList() }
                            thread(name = "ASH-File-Route-Check") {
                                try { Thread.sleep(1500) } catch (_: InterruptedException) {}
                                val routeLines = routeTracks.mapIndexed { index, activeTrack ->
                                    val routed = try { activeTrack.routedDevice } catch (_: Exception) { null }
                                    if (routed == null) {
                                        "Canal ${index + 1}: Android no informa de la salida efectiva."
                                    } else {
                                        val routeName = try { routed.productName?.toString() ?: "Dispositivo sin nombre" } catch (_: Exception) { "Dispositivo de audio" }
                                        val expected = outputs.getOrNull(index)?.id
                                        "Canal ${index + 1}: ${routeName} · ${typeName(routed.type)} · ID ${routed.id}" +
                                            if (expected == routed.id) " (coincide con la selección)" else " (NO coincide con la selección)"
                                    }
                                }
                                val routeIds = routeTracks.mapNotNull { activeTrack ->
                                    try { activeTrack.routedDevice?.id } catch (_: Exception) { null }
                                }.distinct()
                                val bothSelectedRoutesActive = routeTracks.size == 2 && routeTracks.indices.all { index ->
                                    try { routeTracks[index].routedDevice?.id == outputs[index].id } catch (_: Exception) { false }
                                }
                                runOnUiThread {
                                    if (mediaRunning.get()) {
                                        if (!bothSelectedRoutesActive) {
                                            stopTest("Reproducción detenida: Android no está enviando los dos canales a los altavoces seleccionados.")
                                        } else {
                                            status.text = routeLines.joinToString("\n") +
                                                if (routeIds.size == 2) "\n\nAndroid informa de dos rutas distintas. Aún hay que confirmar que ambos altavoces suenan físicamente."
                                                else "\n\nNo se han confirmado dos rutas distintas durante esta reproducción."
                                        }
                                    }
                                }
                            }
                        }
                        outputIndex >= 0 -> {
                            val outputBuffer = decoder.getOutputBuffer(outputIndex)
                            if (audioFormatReady && outputBuffer != null && info.size > 0) {
                                val base = outputBuffer.duplicate()
                                base.position(info.offset)
                                base.limit(info.offset + info.size)
                                val pcm = ByteArray(base.remaining())
                                val bytesPerFrame = 2 * (decoder.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                                if (pcm.isEmpty() || pcm.size % bytesPerFrame != 0) {
                                    throw IllegalStateException("El bloque PCM recibido no está alineado con los fotogramas de audio.")
                                }
                                base.get(pcm)
                                audioQueues.forEachIndexed { index, queue ->
                                    if (!queue.offer(pcm.copyOf(), 750, TimeUnit.MILLISECONDS)) {
                                        throw IllegalStateException("El canal ${index + 1} no puede seguir el ritmo de lectura. Se detiene para evitar acumular audio desincronizado.")
                                    }
                                }
                            }
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputFinished = true
                            decoder.releaseOutputBuffer(outputIndex, false)
                        }
                    }
                }
                if (mediaRunning.get() && outputFinished) {
                    audioQueues.forEach { it.put(ByteArray(0)) }
                    audioWriters.forEach { it.join(3000) }
                    if (audioWriters.any { it.isAlive }) {
                        throw IllegalStateException("Un canal no terminó de vaciar su audio pendiente.")
                    }
                }
                runOnUiThread {
                    if (mediaRunning.get()) status.text = "Reproducción finalizada."
                    else status.text = "Reproducción detenida."
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "No se pudo reproducir el archivo: ${e.message ?: "formato no compatible"}" }
            } finally {
                val completedNormally = mediaRunning.get()
                mediaRunning.set(false)
                playbackPaused.set(false)
                runOnUiThread { if (::pauseButton.isInitialized) pauseButton.text = "Pausar reproducción" }
                try { stopService(Intent(this, PlaybackKeepAliveService::class.java)) } catch (_: Exception) {}
                try { decoder?.stop() } catch (_: Exception) {}
                try { decoder?.release() } catch (_: Exception) {}
                try { extractor?.release() } catch (_: Exception) {}
                val activeTracks = synchronized(tracks) { tracks.toList() }
                if (!completedNormally) {
                    activeTracks.forEach { try { it.pause(); it.flush(); it.stop() } catch (_: Exception) {} }
                    audioQueues.forEach { it.clear(); it.offer(ByteArray(0)) }
                }
                audioWriters.forEach { writer -> try { writer.join(750) } catch (_: InterruptedException) {} }
                synchronized(tracks) {
                    tracks.forEach { try { it.pause(); it.flush(); it.stop(); it.release() } catch (_: Exception) {} }
                    tracks.clear()
                }
                runOnUiThread {
                    volumeContainer.removeAllViews()
                    if (!isFinishing) {
                        status.text = if (completedNormally) "Reproducción finalizada." else "Reproducción detenida."
                    }
                }
            }
        }
    }

    private fun toggleMusicPause() {
        if (!mediaRunning.get()) {
            status.text = "No hay música de archivo reproduciéndose."
            return
        }
        val pauseNow = !playbackPaused.get()
        playbackPaused.set(pauseNow)
        val activeTracks = synchronized(tracks) { tracks.toList() }
        activeTracks.forEach { track ->
            try {
                if (pauseNow) track.pause() else track.play()
            } catch (_: Exception) {}
        }
        pauseButton.text = if (pauseNow) "Reanudar reproducción" else "Pausar reproducción"
        status.text = if (pauseNow) "Reproducción pausada en los canales seleccionados." else "Reproducción reanudada."
    }

    private fun startTest(sameTone: Boolean = false) {
        stopTest("Preparando prueba")
        if (mediaThread?.isAlive == true || workers.any { it.isAlive }) {
            status.text = "La sesión de audio anterior aún está cerrándose. Espera un momento antes de iniciar la prueba."
            return
        }
        refreshDevices()
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { selected.contains(it.id) }
            .sortedBy { selected.indexOf(it.id) }
        if (outputs.size < 2) {
            status.text = "Prueba no iniciada: conecta dos altavoces Bluetooth compatibles. No se sustituye el segundo por el altavoz del móvil."
            return
        }
        running.set(true)
        val writeFailureReported = AtomicBoolean(false)
        outputs.take(2).forEachIndexed { index, device ->
            try {
                val sampleRate = 48000
                val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                if (min <= 0) throw IllegalStateException("Android no admite PCM estéreo a 48 kHz en esta salida (código $min).")
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setBufferSizeInBytes((min.coerceAtLeast(4096)) * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    track.release()
                    throw IllegalStateException("No se pudo inicializar el canal de audio.")
                }
                val accepted = track.setPreferredDevice(device)
                if (!accepted) {
                    track.release()
                    throw IllegalStateException("Android ha rechazado la salida Bluetooth solicitada para el canal ${index + 1}; no se iniciará en otra salida.")
                }
                tracks.add(track)
                track.play()
                val label = try { device.productName.toString() } catch (_: Exception) { "Salida ${index + 1}" }
                workers.add(thread(name = "ASH-Audio-$index") {
                    val startupDelay = speakerStartDelayMs[index].get()
                    if (startupDelay > 0) {
                        try { Thread.sleep(startupDelay.toLong()) } catch (_: InterruptedException) { return@thread }
                    }
                    val buffer = ShortArray(1024 * 2)
                    var phase = 0.0
                    val frequency = if (sameTone) 440.0 else if (index == 0) 440.0 else 554.37
                    while (running.get()) {
                        for (i in buffer.indices step 2) {
                            val value = (sin(phase) * 5000).toInt().toShort()
                            buffer[i] = value
                            buffer[i + 1] = value
                            phase += 2.0 * PI * frequency / sampleRate
                            if (phase > 2.0 * PI) phase -= 2.0 * PI
                        }
                        val written = track.write(buffer, 0, buffer.size)
                        if (written < 0) {
                            if (writeFailureReported.compareAndSet(false, true)) {
                                running.set(false)
                                runOnUiThread {
                                    stopTest("Android ha interrumpido el canal ${index + 1} (error $written). Comprueba la conexión Bluetooth y vuelve a intentarlo.")
                                }
                            }
                            break
                        }
                    }
                })
                status.text = "Canal ${index + 1}: $label · selección de ruta ${if (accepted) "aceptada" else "rechazada"}"
            } catch (e: Exception) {
                status.text = "Error al abrir salida ${index + 1}: ${e.message}"
                stopTest("Prueba interrumpida")
                return
            }
        }
        buildVolumeControls()
        status.text = if (sameTone) "Prueba activa: mismo tono en ambos canales. Midiendo rutas…" else "Prueba activa: tonos distintos por canal. Midiendo rutas…"
        val activeTracks = tracks.toList()
        thread(name = "ASH-Route-Check") {
            Thread.sleep(1200)
            val report = activeTracks.mapIndexed { index, track ->
                val routed = try { track.routedDevice } catch (_: Exception) { null }
                if (routed == null) {
                    "Canal ${index + 1}: Android no informa de una salida efectiva."
                } else {
                    val name = try { routed.productName?.toString() ?: "Dispositivo sin nombre" } catch (_: Exception) { "Dispositivo de audio" }
                    val expectedId = outputs.getOrNull(index)?.id
                    "Canal ${index + 1}: ${name} · ${typeName(routed.type)} · ID ${routed.id}" +
                        if (expectedId == routed.id) " (coincide con la selección)" else " (NO coincide con la selección)"
                }
            }
            val distinctRoutes = report.mapNotNull { line ->
                Regex("ID (\\d+)").find(line)?.groupValues?.get(1)
            }.distinct().size
            val bothSelectedRoutesActive = activeTracks.size == 2 && activeTracks.indices.all { index ->
                try { activeTracks[index].routedDevice?.id == outputs[index].id } catch (_: Exception) { false }
            }
            runOnUiThread {
                if (running.get()) {
                    if (!bothSelectedRoutesActive) {
                        stopTest("Prueba detenida: Android no está enviando ambos canales a los altavoces seleccionados.")
                    } else {
                        status.text = report.joinToString("\n") +
                            if (distinctRoutes == 2) "\n\nAndroid informa de dos rutas distintas. Falta confirmar que ambos altavoces suenan." else "\n\nNo se han confirmado dos rutas distintas."
                    }
                }
            }
        }
    }

    private fun buildVolumeControls() {
        volumeContainer.removeAllViews()
        tracks.forEachIndexed { index, track ->
            val label = TextView(this).apply {
                text = "Canal ${index + 1} · ${if (index == 0) "Altavoz 1" else "Altavoz 2"}: ${speakerVolumePercent[index].get()}%"
                textSize = 13f
                setTextColor(0xFFCCCCCC.toInt())
            }
            val slider = SeekBar(this).apply {
                max = 100
                progress = speakerVolumePercent[index].get()
                progressTintList = android.content.res.ColorStateList.valueOf(0xFF80CBC4.toInt())
                thumbTintList = android.content.res.ColorStateList.valueOf(0xFF80CBC4.toInt())
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        speakerVolumePercent[index].set(progress)
                        settings.edit().putInt("speaker_volume_$index", progress).apply()
                        try { track.setVolume(progress / 100f) } catch (_: Exception) {}
                        label.text = "Canal ${index + 1} · ${if (index == 0) "Altavoz 1" else "Altavoz 2"}: ${progress}%"
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            track.setVolume(speakerVolumePercent[index].get() / 100f)
            volumeContainer.addView(label)
            volumeContainer.addView(slider)

            val delayLabel = TextView(this).apply {
                text = "Retardo inicial canal ${index + 1}: ${speakerStartDelayMs[index].get()} ms (se aplica al iniciar la siguiente reproducción)"
                textSize = 12f
                setTextColor(0xFFAAAAAA.toInt())
                setPadding(0, 10, 0, 2)
            }
            val delaySlider = SeekBar(this).apply {
                max = 60 // 0–1500 ms en pasos de 25 ms
                progress = (speakerStartDelayMs[index].get() / 25).coerceIn(0, 60)
                progressTintList = android.content.res.ColorStateList.valueOf(0xFF80CBC4.toInt())
                thumbTintList = android.content.res.ColorStateList.valueOf(0xFF80CBC4.toInt())
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        val delayMs = progress * 25
                        speakerStartDelayMs[index].set(delayMs)
                        settings.edit().putInt("speaker_delay_$index", delayMs).apply()
                        delayLabel.text = "Retardo inicial canal ${index + 1}: $delayMs ms (se aplica al iniciar la siguiente reproducción)"
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            volumeContainer.addView(delayLabel)
            volumeContainer.addView(delaySlider)
        }
    }

    private fun stopTest(message: String) {
        running.set(false)
        mediaRunning.set(false)
        playbackPaused.set(false)
        if (::pauseButton.isInitialized) pauseButton.text = "Pausar reproducción"
        try { stopService(Intent(this, PlaybackKeepAliveService::class.java)) } catch (_: Exception) {}

        // Si hay un decodificador activo, primero se detienen sus AudioTrack para
        // desbloquear escrituras y se deja que su propio finally libere los recursos.
        val activeMediaThread = mediaThread
        if (activeMediaThread != null && Thread.currentThread() !== activeMediaThread) {
            val activeTracks = synchronized(tracks) { tracks.toList() }
            activeTracks.forEach { try { it.pause(); it.flush(); it.stop() } catch (_: Exception) {} }
            try { activeMediaThread.join(1500) } catch (_: InterruptedException) {}
            if (activeMediaThread.isAlive) {
                volumeContainer.removeAllViews()
                status.text = "$message · terminando de cerrar el audio…"
                return
            }
            mediaThread = null
        }

        // Detener las salidas antes de esperar a los escritores evita dejarlos bloqueados
        // dentro de AudioTrack.write mientras la Activity intenta liberar los recursos.
        val toneTracks = synchronized(tracks) { tracks.toList() }
        toneTracks.forEach { try { it.pause(); it.flush(); it.stop() } catch (_: Exception) {} }
        workers.forEach { try { it.join(1000) } catch (_: InterruptedException) {} }
        if (workers.any { it.isAlive }) {
            volumeContainer.removeAllViews()
            status.text = "$message · esperando a que termine el canal de audio…"
            return
        }
        workers.clear()
        synchronized(tracks) {
            tracks.forEach { try { it.pause(); it.flush(); it.stop(); it.release() } catch (_: Exception) {} }
            tracks.clear()
        }
        volumeContainer.removeAllViews()
        status.text = message
    }

    override fun onDestroy() {
        try { audioManager.unregisterAudioDeviceCallback(outputDeviceCallback) } catch (_: Exception) {}
        // Evita dejar AudioTrack o escritores vivos si Android recrea o cierra la Activity.
        stopTest("Aplicación cerrada")
        super.onDestroy()
    }
}
