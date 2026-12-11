package com.ashaudiolab.multiaudio

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

class MainActivity : Activity() {
    private lateinit var audioManager: AudioManager
    private lateinit var status: TextView
    private lateinit var devicesText: TextView
    private val running = AtomicBoolean(false)
    private var tracks = mutableListOf<AudioTrack>()
    private var workers = mutableListOf<Thread>()
    private var selected = mutableSetOf<Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 40)
        }
        buildUi()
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
        }
        val refresh = Button(this).apply { text = "Buscar / actualizar altavoces"; setOnClickListener { refreshDevices() } }
        val test = Button(this).apply { text = "Probar audio simultáneo"; setOnClickListener { startTest() } }
        val stop = Button(this).apply { text = "Detener audio"; setOnClickListener { stopTest("Audio detenido") } }
        root.addView(title)
        root.addView(intro)
        root.addView(status)
        root.addView(devicesText, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(refresh)
        root.addView(test)
        root.addView(stop)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun refreshDevices() {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val eligible = outputs.filter {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
        }.sortedBy { it.id }
        selected.clear()
        devicesText.text = if (eligible.isEmpty()) "No se detectan altavoces Bluetooth conectados. Empareja y conecta dos altavoces." else eligible.mapIndexed { index, d ->
            if (index < 2) selected.add(d.id)
            val name = try { d.productName?.toString() ?: "Dispositivo de audio" } catch (_: SecurityException) { "Dispositivo Bluetooth (permiso necesario)" }
            "${if (index < 2) "☑" else "☐"}  $name\n    Tipo: ${typeName(d.type)}  ·  ID: ${d.id}"
        }.joinToString("\n\n") + "\n\nSe seleccionan automáticamente hasta dos salidas Bluetooth. Esta prueba no usa altavoz interno ni USB."
        status.text = "Salidas Bluetooth detectadas: ${eligible.size}"
    }

    private fun typeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Altavoz Bluetooth LE"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Altavoz del teléfono"
        else -> "Audio"
    }

    private fun startTest() {
        stopTest("Preparando prueba")
        refreshDevices()
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { selected.contains(it.id) }
        if (outputs.size < 2) {
            status.text = "Prueba no iniciada: conecta dos altavoces Bluetooth compatibles. No se sustituye el segundo por el altavoz del móvil."
            return
        }
        running.set(true)
        outputs.take(2).forEachIndexed { index, device ->
            try {
                val sampleRate = 48000
                val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setBufferSizeInBytes((min.coerceAtLeast(4096)) * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                val accepted = track.setPreferredDevice(device)
                tracks.add(track)
                track.play()
                val label = try { device.productName.toString() } catch (_: Exception) { "Salida ${index + 1}" }
                workers.add(thread(name = "ASH-Audio-$index") {
                    val buffer = ShortArray(1024 * 2)
                    var phase = 0.0
                    val frequency = if (index == 0) 440.0 else 554.37
                    while (running.get()) {
                        for (i in buffer.indices step 2) {
                            val value = (sin(phase) * 5000).toInt().toShort()
                            buffer[i] = value
                            buffer[i + 1] = value
                            phase += 2.0 * PI * frequency / sampleRate
                            if (phase > 2.0 * PI) phase -= 2.0 * PI
                        }
                        track.write(buffer, 0, buffer.size)
                    }
                })
                status.text = "Canal ${index + 1}: $label · selección de ruta ${if (accepted) "aceptada" else "rechazada"}"
            } catch (e: Exception) {
                status.text = "Error al abrir salida ${index + 1}: ${e.message}"
                stopTest("Prueba interrumpida")
                return
            }
        }
        status.text = "Prueba activa. Midiendo las rutas reales de cada canal…"
        val activeTracks = tracks.toList()
        thread(name = "ASH-Route-Check") {
            Thread.sleep(1200)
            val report = activeTracks.mapIndexed { index, track ->
                val routed = try { track.routedDevice } catch (_: Exception) { null }
                if (routed == null) {
                    "Canal ${index + 1}: Android no informa de una salida efectiva."
                } else {
                    val name = try { routed.productName?.toString() ?: "Dispositivo sin nombre" } catch (_: Exception) { "Dispositivo de audio" }
                    "Canal ${index + 1}: ${name} · ${typeName(routed.type)} · ID ${routed.id}"
                }
            }
            val distinctRoutes = report.mapNotNull { line ->
                Regex("ID (\\d+)").find(line)?.groupValues?.get(1)
            }.distinct().size
            runOnUiThread {
                if (running.get()) {
                    status.text = report.joinToString("\n") +
                        if (distinctRoutes == 2) "\n\nAndroid informa de dos rutas distintas. Falta confirmar que ambos altavoces suenan." else "\n\nNo se han confirmado dos rutas distintas."
                }
            }
        }
    }

    private fun stopTest(message: String) {
        running.set(false)
        workers.forEach { try { it.join(150) } catch (_: InterruptedException) {} }
        workers.clear()
        tracks.forEach { try { it.pause(); it.flush(); it.stop(); it.release() } catch (_: Exception) {} }
        tracks.clear()
        status.text = message
    }

    override fun onDestroy() {
        stopTest("Aplicación cerrada")
        super.onDestroy()
    }
}
