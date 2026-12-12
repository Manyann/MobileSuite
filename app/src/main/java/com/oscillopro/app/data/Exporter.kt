package com.oscillopro.app.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.oscillopro.app.dsp.Capture
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Export CSV / PNG : fichier dans le cache, partage via la feuille de partage Android, et copie publique. */
object Exporter {

    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun exportDir(context: Context) = File(context.cacheDir, "exports").apply { mkdirs() }

    /**
     * Écrit en CSV les échantillons de [from, to) de la capture (valeurs affichées : calibration + couplage).
     * @param offsets valeur soustraite par canal (couplage AC).
     * @param t0 temps du premier échantillon exporté par rapport au déclenchement.
     */
    fun writeCsv(
        context: Context,
        capture: Capture,
        from: Int,
        to: Int,
        offsets: FloatArray,
        enabled: BooleanArray,
        units: Array<String>,
        t0: Double,
    ): File {
        val f = File(exportDir(context), "oscillo_${stamp()}.csv")
        val a = from.coerceIn(0, capture.length)
        val b = to.coerceIn(a, capture.length)
        val chs = (0 until capture.channelCount).filter { enabled.getOrElse(it) { true } }
        f.bufferedWriter().use { w ->
            w.write("# Oscillo Pro export ; fe=${capture.sampleRate} Hz ; ${b - a} échantillons\n")
            w.write("time_s")
            for (c in chs) w.write(",ch${c + 1}_${units[c]}")
            w.write("\n")
            val dt = 1.0 / capture.sampleRate
            val sb = StringBuilder(64)
            for (i in a until b) {
                sb.setLength(0)
                sb.append(String.format(Locale.US, "%.9f", t0 + (i - a) * dt))
                for (c in chs) {
                    sb.append(',')
                    sb.append(String.format(Locale.US, "%.6g", capture.channels[c][i] - offsets[c]))
                }
                sb.append('\n')
                w.write(sb.toString())
            }
        }
        return f
    }

    fun writePng(context: Context, bitmap: Bitmap): File {
        val f = File(exportDir(context), "oscillo_${stamp()}.png")
        FileOutputStream(f).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f
    }

    fun share(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Partager").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * Copie le fichier dans Téléchargements/OscilloPro (CSV, .osc) ou Images/OscilloPro (PNG).
     * Android 10+ : MediaStore, sans permission. Android 8–9 : dossier de l'app sur le stockage externe.
     * @return description de l'emplacement.
     */
    fun saveToPublic(context: Context, file: File, mime: String): String {
        val isImage = mime.startsWith("image/")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    (if (isImage) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS) + "/OscilloPro"
                )
            }
            val collection = if (isImage) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val uri = context.contentResolver.insert(collection, values) ?: error("Écriture impossible")
            context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            return (if (isImage) "Images" else "Téléchargements") + "/OscilloPro/${file.name}"
        } else {
            val d = context.getExternalFilesDir(if (isImage) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS)
                ?: error("Stockage indisponible")
            val dest = File(d, file.name)
            file.copyTo(dest, overwrite = true)
            return dest.absolutePath
        }
    }
}
