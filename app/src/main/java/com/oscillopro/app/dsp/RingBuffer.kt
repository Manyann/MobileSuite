package com.oscillopro.app.dsp

import kotlin.math.min

/**
 * Tampon circulaire multi-canal. Écrit par le thread audio, lu par le thread d'acquisition.
 * Les indices "absolus" comptent les échantillons depuis le démarrage (Long, ne reboucle pas).
 */
class MultiChannelRingBuffer(val channels: Int, val capacity: Int) {
    private val data = Array(channels) { FloatArray(capacity) }
    private val lock = Any()

    @Volatile
    var totalWritten: Long = 0L
        private set

    /** Écrit [frames] trames entrelacées de [srcChannels] canaux. */
    fun write(interleaved: FloatArray, frames: Int, srcChannels: Int) {
        synchronized(lock) {
            var w = (totalWritten % capacity).toInt()
            for (i in 0 until frames) {
                val base = i * srcChannels
                for (c in 0 until channels) {
                    val sc = if (c < srcChannels) c else srcChannels - 1
                    data[c][w] = interleaved[base + sc]
                }
                w++
                if (w == capacity) w = 0
            }
            totalWritten += frames
        }
    }

    fun available(): Int = min(capacity.toLong(), totalWritten).toInt()

    /**
     * Copie les [count] derniers échantillons de chaque canal dans [out] (tableaux de taille >= count).
     * @return l'indice absolu du premier échantillon copié et le nombre réellement copié.
     */
    fun latest(count: Int, out: Array<FloatArray>): Pair<Long, Int> {
        synchronized(lock) {
            val n = min(count, available())
            val startAbs = totalWritten - n
            val startPos = (startAbs % capacity).toInt()
            val firstPart = min(n, capacity - startPos)
            for (c in 0 until min(channels, out.size)) {
                System.arraycopy(data[c], startPos, out[c], 0, firstPart)
                if (n > firstPart) System.arraycopy(data[c], 0, out[c], firstPart, n - firstPart)
            }
            return startAbs to n
        }
    }

    fun clear() {
        synchronized(lock) { totalWritten = 0L }
    }
}
