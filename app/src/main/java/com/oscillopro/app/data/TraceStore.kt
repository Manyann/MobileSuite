package com.oscillopro.app.data

import android.content.Context
import com.oscillopro.app.dsp.Capture
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileFilter
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedTrace(
    val file: File,
    val name: String,
    val timestamp: Long,
    val sampleRate: Int,
    val channels: Int,
    val length: Int,
) {
    val durationSec: Double get() = length.toDouble() / sampleRate
}

class LoadedTrace(val info: SavedTrace, val capture: Capture, val viewStart: Double, val viewLength: Double)

/**
 * Sauvegarde / rappel de signaux au format binaire ".osc" :
 * en-tête (magic, version, métadonnées, fenêtre visible) puis échantillons float32 little-endian par canal.
 */
class TraceStore(context: Context) {
    private val dir = File(context.filesDir, "traces").apply { mkdirs() }

    fun list(): List<SavedTrace> =
        (dir.listFiles(FileFilter { f -> f.extension == "osc" }) ?: emptyArray())
            .mapNotNull { f -> runCatching { readHeader(f) }.getOrNull() }
            .sortedByDescending { it.timestamp }

    fun defaultName(): String =
        "Trace " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.FRANCE).format(Date())

    fun save(capture: Capture, name: String, viewStart: Double, viewLength: Double): SavedTrace {
        val safe = name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(60).ifBlank { "trace" }
        var f = File(dir, "$safe.osc")
        var k = 2
        while (f.exists()) f = File(dir, "$safe ($k).osc").also { k++ }
        DataOutputStream(BufferedOutputStream(FileOutputStream(f))).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeUTF(name)
            out.writeLong(capture.timestampMs)
            out.writeInt(capture.sampleRate)
            out.writeInt(capture.channelCount)
            out.writeInt(capture.length)
            out.writeDouble(capture.triggerIndex)
            out.writeDouble(viewStart)
            out.writeDouble(viewLength)
            for (c in 0 until capture.channelCount) out.writeBoolean(capture.calibrated[c])
            val bb = ByteBuffer.allocate(capture.length * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (c in 0 until capture.channelCount) {
                bb.clear()
                bb.asFloatBuffer().put(capture.channels[c], 0, capture.length)
                out.write(bb.array(), 0, capture.length * 4)
            }
        }
        return readHeader(f)
    }

    private fun readHeader(f: File): SavedTrace =
        DataInputStream(BufferedInputStream(FileInputStream(f))).use { inp ->
            require(inp.readInt() == MAGIC) { "Fichier invalide" }
            inp.readInt()
            val name = inp.readUTF()
            val ts = inp.readLong()
            val sr = inp.readInt()
            val ch = inp.readInt()
            val len = inp.readInt()
            SavedTrace(f, name, ts, sr, ch, len)
        }

    fun load(t: SavedTrace): LoadedTrace =
        DataInputStream(BufferedInputStream(FileInputStream(t.file))).use { inp ->
            require(inp.readInt() == MAGIC) { "Fichier invalide" }
            inp.readInt()
            inp.readUTF()
            val ts = inp.readLong()
            val sr = inp.readInt()
            val ch = inp.readInt()
            val len = inp.readInt()
            val trig = inp.readDouble()
            val vs = inp.readDouble()
            val vl = inp.readDouble()
            val cal = BooleanArray(ch) { inp.readBoolean() }
            val bytes = ByteArray(len * 4)
            val data = Array(ch) {
                inp.readFully(bytes)
                val arr = FloatArray(len)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(arr)
                arr
            }
            LoadedTrace(t, Capture(data, len, sr, trig, ts, cal), vs, vl)
        }

    fun delete(t: SavedTrace) = t.file.delete()

    fun rename(t: SavedTrace, newName: String): Boolean {
        // Réécrit simplement le fichier avec le nouveau nom
        val l = load(t)
        save(l.capture, newName, l.viewStart, l.viewLength)
        return t.file.delete()
    }

    companion object {
        private const val MAGIC = 0x4F534350 // "OSCP"
        private const val VERSION = 1
    }
}
