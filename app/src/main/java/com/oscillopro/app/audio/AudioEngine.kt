package com.oscillopro.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import android.util.Log
import com.oscillopro.app.dsp.MultiChannelRingBuffer

enum class InputSource(val label: String) {
    UNPROCESSED("Brut (sans traitement)"),
    VOICE_RECOGNITION("Reconnaissance vocale"),
    MIC("Micro standard"),
    CAMCORDER("Caméscope"),
}

data class InputDevice(val id: Int, val name: String, val type: Int, val maxChannels: Int)

data class EngineStatus(
    val running: Boolean = false,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val deviceName: String = "",
    val error: String? = null,
)

/**
 * Acquisition audio continue via AudioRecord en PCM float.
 * Écrit dans un [MultiChannelRingBuffer] à 2 canaux (le canal 2 duplique le 1 si l'entrée est mono).
 */
class AudioEngine(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Volatile private var thread: Thread? = null
    @Volatile private var stopRequested = false

    @Volatile var buffer: MultiChannelRingBuffer = MultiChannelRingBuffer(2, 48000)
        private set

    @Volatile var status = EngineStatus()
        private set

    fun unprocessedSupported(): Boolean =
        audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"

    fun listInputs(): List<InputDevice> =
        audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).map { d ->
            val ch = d.channelCounts.maxOrNull() ?: 2
            InputDevice(d.id, describe(d), d.type, ch)
        }

    private fun describe(d: AudioDeviceInfo): String {
        val kind = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Micro intégré"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Casque filaire (jack)"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
            AudioDeviceInfo.TYPE_LINE_ANALOG -> "Entrée ligne"
            else -> "Entrée"
        }
        val name = d.productName.toString()
        val addr = if (Build.VERSION.SDK_INT >= 28 && !d.address.isNullOrBlank()) " ${d.address}" else ""
        return if (name.isBlank()) "$kind$addr" else "$kind – $name$addr"
    }

    /**
     * Démarre (ou redémarre) l'acquisition.
     * @param bufferSeconds profondeur mémoire du tampon circulaire.
     */
    @SuppressLint("MissingPermission")
    fun start(sampleRate: Int, stereo: Boolean, source: InputSource, deviceId: Int?, bufferSeconds: Float) {
        stop()
        val src = when (source) {
            InputSource.UNPROCESSED -> if (unprocessedSupported()) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
            InputSource.VOICE_RECOGNITION -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            InputSource.MIC -> MediaRecorder.AudioSource.MIC
            InputSource.CAMCORDER -> MediaRecorder.AudioSource.CAMCORDER
        }

        var record: AudioRecord? = null
        var channels = if (stereo) 2 else 1
        for (attempt in 0..1) {
            val mask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_FLOAT)
            if (minBuf > 0) {
                try {
                    val r = AudioRecord.Builder()
                        .setAudioSource(src)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(mask)
                                .build()
                        )
                        .setBufferSizeInBytes(maxOf(minBuf * 4, sampleRate * channels * 4 / 5))
                        .build()
                    if (r.state == AudioRecord.STATE_INITIALIZED) {
                        record = r
                        break
                    } else r.release()
                } catch (e: Exception) {
                    Log.w(TAG, "AudioRecord $channels ch: ${e.message}")
                }
            }
            if (channels == 1) break
            channels = 1 // repli mono
        }

        val rec: AudioRecord = record ?: run {
            status = EngineStatus(error = "Impossible d'ouvrir l'entrée audio à $sampleRate Hz")
            return
        }

        if (deviceId != null) {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.id == deviceId }?.let { rec.setPreferredDevice(it) }
        }

        val actualRate = rec.sampleRate
        val capacity = (actualRate * bufferSeconds.coerceIn(1f, 60f)).toInt()
        buffer = MultiChannelRingBuffer(2, capacity)
        val ringRef = buffer
        stopRequested = false

        val ch = channels
        val t = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val frames = maxOf(256, actualRate / 200) // ~5 ms
            val tmp = FloatArray(frames * ch)
            try {
                rec.startRecording()
                val dev = rec.routedDevice
                status = EngineStatus(true, actualRate, ch, dev?.let { describe(it) } ?: "Entrée par défaut")
                while (!stopRequested) {
                    val n = rec.read(tmp, 0, tmp.size, AudioRecord.READ_BLOCKING)
                    if (n > 0) ringRef.write(tmp, n / ch, ch)
                    else if (n < 0) {
                        status = status.copy(error = "Erreur de lecture audio ($n)")
                        break
                    }
                }
            } catch (e: Exception) {
                status = status.copy(running = false, error = e.message)
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                rec.release()
                status = status.copy(running = false)
            }
        }, "OscilloAudio")
        thread = t
        t.start()
    }

    fun stop() {
        stopRequested = true
        thread?.join(500)
        thread = null
    }

    companion object {
        private const val TAG = "AudioEngine"
        val SAMPLE_RATES = listOf(8000, 16000, 22050, 44100, 48000, 96000, 192000)
    }
}
