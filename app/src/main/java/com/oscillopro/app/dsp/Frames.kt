package com.oscillopro.app.dsp

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Données acquises (unités calibrées, avant couplage AC). Utilisé en mode arrêt, pour la
 * sauvegarde et l'export.
 */
class Capture(
    val channels: Array<FloatArray>,
    val length: Int,
    val sampleRate: Int,
    /** Indice (fractionnaire) du point de déclenchement dans les tableaux, ou -1. */
    val triggerIndex: Double,
    val timestampMs: Long = System.currentTimeMillis(),
    val calibrated: BooleanArray = BooleanArray(channels.size),
) {
    val channelCount: Int get() = channels.size
    val durationSec: Double get() = length.toDouble() / sampleRate
}

/**
 * Trace prête à dessiner : soit des échantillons bruts (zoom fort), soit des paires min/max
 * par colonne (enveloppe, zoom faible). Les positions sont normalisées en 0..1 sur la largeur.
 */
class Trace(
    /** RAW : [x0,y0,x1,y1,...] ; ENVELOPE : [x, min, max, x, min, max, ...]. NaN = trou. */
    val points: FloatArray,
    val count: Int,
    val envelope: Boolean,
)

object Decimator {

    /**
     * Construit une trace pour la fenêtre [start, start+length) (indices fractionnaires) de [x].
     * [offset] est soustrait à chaque valeur (couplage AC).
     */
    fun build(x: FloatArray, dataLen: Int, start: Double, length: Double, columns: Int, offset: Float = 0f): Trace {
        if (length <= 0.0 || dataLen <= 0) return Trace(FloatArray(0), 0, false)
        val samplesPerCol = length / columns
        if (samplesPerCol <= 2.0) {
            // Mode brut : chaque échantillon visible (+1 de part et d'autre pour la continuité)
            val i0 = max(0, floor(start).toInt() - 1)
            val i1 = min(dataLen - 1, ceil(start + length).toInt() + 1)
            if (i1 < i0) return Trace(FloatArray(0), 0, false)
            val n = i1 - i0 + 1
            val pts = FloatArray(n * 2)
            for (k in 0 until n) {
                val i = i0 + k
                pts[2 * k] = ((i - start) / length).toFloat()
                pts[2 * k + 1] = x[i] - offset
            }
            return Trace(pts, n, false)
        }
        val pts = FloatArray(columns * 3)
        var count = 0
        for (c in 0 until columns) {
            val a = start + c * samplesPerCol
            val b = a + samplesPerCol
            val ia = max(0, floor(a).toInt())
            val ib = min(dataLen, ceil(b).toInt())
            if (ib <= ia) continue
            var mn = Float.MAX_VALUE
            var mx = -Float.MAX_VALUE
            for (i in ia until ib) {
                val v = x[i]
                if (v < mn) mn = v
                if (v > mx) mx = v
            }
            pts[3 * count] = (c + 0.5f) / columns
            pts[3 * count + 1] = mn - offset
            pts[3 * count + 2] = mx - offset
            count++
        }
        return Trace(pts, count, true)
    }

    /** Paires (x,y) pour le mode XY, sous-échantillonnées à [maxPoints]. */
    fun buildXY(x: FloatArray, y: FloatArray, dataLen: Int, start: Double, length: Double, maxPoints: Int, ox: Float, oy: Float): FloatArray {
        val i0 = max(0, floor(start).toInt())
        val i1 = min(dataLen, ceil(start + length).toInt())
        val n = i1 - i0
        if (n <= 0) return FloatArray(0)
        val step = max(1, n / maxPoints)
        val m = (n + step - 1) / step
        val out = FloatArray(m * 2)
        var k = 0
        var i = i0
        while (i < i1 && k < m) {
            out[2 * k] = x[i] - ox
            out[2 * k + 1] = y[i] - oy
            k++
            i += step
        }
        return if (k == m) out else out.copyOf(k * 2)
    }

    fun mean(x: FloatArray, from: Int, to: Int): Float {
        val a = max(0, from)
        val b = min(x.size, to)
        if (b <= a) return 0f
        var s = 0.0
        for (i in a until b) s += x[i]
        return (s / (b - a)).toFloat()
    }
}
