package com.oscillopro.app.dsp

import kotlin.math.abs
import kotlin.math.sqrt

/** Mesures automatiques d'un canal. NaN = non mesurable. */
data class ChannelMeasurements(
    val vMax: Float = Float.NaN,
    val vMin: Float = Float.NaN,
    val vpp: Float = Float.NaN,
    val vMean: Float = Float.NaN,
    val vRms: Float = Float.NaN,
    val vRmsAc: Float = Float.NaN,
    val frequency: Double = Double.NaN,
    val period: Double = Double.NaN,
    val dutyCycle: Double = Double.NaN,
    val riseTime: Double = Double.NaN,
    val fallTime: Double = Double.NaN,
)

object Measurements {

    /** Statistiques d'amplitude sur [from, to). */
    fun amplitude(x: FloatArray, from: Int, to: Int): ChannelMeasurements {
        val a = maxOf(0, from)
        val b = minOf(x.size, to)
        if (b - a < 2) return ChannelMeasurements()
        var mx = -Float.MAX_VALUE
        var mn = Float.MAX_VALUE
        var sum = 0.0
        var sum2 = 0.0
        for (i in a until b) {
            val v = x[i]
            if (v > mx) mx = v
            if (v < mn) mn = v
            sum += v
            sum2 += v.toDouble() * v
        }
        val n = (b - a).toDouble()
        val mean = sum / n
        val rms = sqrt(sum2 / n)
        val varAc = (sum2 / n - mean * mean).coerceAtLeast(0.0)
        return ChannelMeasurements(
            vMax = mx, vMin = mn, vpp = mx - mn,
            vMean = mean.toFloat(), vRms = rms.toFloat(), vRmsAc = sqrt(varAc).toFloat(),
        )
    }

    /**
     * Fronts montants au niveau milieu (avec hystérésis de 10 % de l'amplitude), en indices interpolés.
     */
    fun risingCrossings(x: FloatArray, from: Int, to: Int, mid: Float, hyst: Float): DoubleArray {
        val list = ArrayList<Double>()
        var armed = false
        val a = maxOf(1, from)
        val b = minOf(x.size, to)
        for (i in a until b) {
            val v = x[i]
            val p = x[i - 1]
            if (v < mid - hyst) armed = true
            if (armed && p < mid && v >= mid) {
                val d = v - p
                val frac = if (d != 0f) (mid - p) / d else 0f
                list.add((i - 1) + frac.toDouble())
                armed = false
            }
        }
        return list.toDoubleArray()
    }

    /** Mesures temporelles (fréquence, période, rapport cyclique, temps de montée/descente). */
    fun timing(x: FloatArray, from: Int, to: Int, sampleRate: Int, amp: ChannelMeasurements): ChannelMeasurements {
        val a = maxOf(0, from)
        val b = minOf(x.size, to)
        if (b - a < 4 || amp.vpp.isNaN() || amp.vpp <= 1e-6f) return amp
        val mid = (amp.vMax + amp.vMin) / 2f
        val hyst = amp.vpp * 0.1f
        val rc = risingCrossings(x, a, b, mid, hyst)
        if (rc.size < 2) return amp
        val periodSamples = (rc.last() - rc.first()) / (rc.size - 1)
        if (periodSamples <= 0.0) return amp
        val period = periodSamples / sampleRate
        // Rapport cyclique sur un nombre entier de périodes
        val s = rc.first().toInt() + 1
        val e = rc.last().toInt()
        var high = 0
        for (i in s..e) if (x[i] >= mid) high++
        val duty = if (e > s) high.toDouble() / (e - s + 1) else Double.NaN
        return amp.copy(
            frequency = 1.0 / period,
            period = period,
            dutyCycle = duty,
            riseTime = edgeTime(x, a, b, amp, rising = true) / sampleRate,
            fallTime = edgeTime(x, a, b, amp, rising = false) / sampleRate,
        )
    }

    /** Durée (en échantillons) du premier front complet 10 % → 90 % (ou 90 % → 10 %). */
    fun edgeTime(x: FloatArray, from: Int, to: Int, amp: ChannelMeasurements, rising: Boolean): Double {
        val l10 = amp.vMin + 0.1f * amp.vpp
        val l90 = amp.vMin + 0.9f * amp.vpp
        val startLevel = if (rising) l10 else l90
        val endLevel = if (rising) l90 else l10
        var i = maxOf(1, from)
        val b = minOf(x.size, to)
        // Se placer d'abord du "bon côté" du front
        while (i < b && (if (rising) x[i] > l10 else x[i] < l90)) i++
        while (i < b) {
            // Passage du niveau de départ
            val p = x[i - 1]
            val v = x[i]
            val crossStart = if (rising) (p < startLevel && v >= startLevel) else (p > startLevel && v <= startLevel)
            if (crossStart) {
                val t0 = interp(i, p, v, startLevel)
                var j = i
                while (j < b) {
                    val pj = x[j - 1]
                    val vj = x[j]
                    val crossEnd = if (rising) (pj < endLevel && vj >= endLevel) else (pj > endLevel && vj <= endLevel)
                    val abort = if (rising) vj < startLevel - 0.05f * amp.vpp else vj > startLevel + 0.05f * amp.vpp
                    if (crossEnd) return interp(j, pj, vj, endLevel) - t0
                    if (abort && j > i) break
                    j++
                }
                i = j
            }
            i++
        }
        return Double.NaN
    }

    private fun interp(i: Int, p: Float, v: Float, level: Float): Double {
        val d = v - p
        val f = if (d != 0f) (level - p) / d else 0f
        return (i - 1) + f.toDouble()
    }

    /** Déphasage CH2 par rapport à CH1 en degrés (-180..180]. */
    fun phase(x1: FloatArray, x2: FloatArray, from: Int, to: Int, m1: ChannelMeasurements, m2: ChannelMeasurements, sampleRate: Int): Double {
        if (m1.period.isNaN() || m2.vpp.isNaN() || m2.vpp <= 1e-6f) return Double.NaN
        val c1 = risingCrossings(x1, from, to, (m1.vMax + m1.vMin) / 2f, m1.vpp * 0.1f)
        val c2 = risingCrossings(x2, from, to, (m2.vMax + m2.vMin) / 2f, m2.vpp * 0.1f)
        if (c1.isEmpty() || c2.isEmpty()) return Double.NaN
        val ps = m1.period * sampleRate
        var acc = 0.0
        var n = 0
        for (t1 in c1) {
            // Front de CH2 le plus proche
            var best = Double.NaN
            for (t2 in c2) {
                val d = t2 - t1
                if (best.isNaN() || abs(d) < abs(best)) best = d
            }
            if (!best.isNaN() && abs(best) <= ps) {
                acc += best
                n++
            }
        }
        if (n == 0) return Double.NaN
        var deg = acc / n / ps * 360.0
        while (deg > 180.0) deg -= 360.0
        while (deg <= -180.0) deg += 360.0
        return deg
    }

    /** Mesure complète d'un canal : amplitude sur la fenêtre visible, temps sur une zone élargie. */
    fun measure(x: FloatArray, viewFrom: Int, viewTo: Int, timingFrom: Int, timingTo: Int, sampleRate: Int): ChannelMeasurements {
        val amp = amplitude(x, viewFrom, viewTo)
        val ampT = if (timingFrom == viewFrom && timingTo == viewTo) amp else amplitude(x, timingFrom, timingTo)
        val t = timing(x, timingFrom, timingTo, sampleRate, ampT)
        return amp.copy(
            frequency = t.frequency, period = t.period, dutyCycle = t.dutyCycle,
            riseTime = t.riseTime, fallTime = t.fallTime,
        )
    }
}

/** Moyenne glissante exponentielle pour la "fréquence moyenne". */
class FrequencyAverager(private val alpha: Double = 0.15) {
    private var value = Double.NaN
    fun update(f: Double): Double {
        if (f.isNaN()) return value
        value = if (value.isNaN() || abs(f - value) / value > 0.2) f else value + alpha * (f - value)
        return value
    }
    fun reset() { value = Double.NaN }
}
