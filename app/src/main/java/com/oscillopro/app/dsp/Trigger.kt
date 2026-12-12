package com.oscillopro.app.dsp

enum class TriggerMode { AUTO, NORMAL, SINGLE }
enum class TriggerSlope { RISING, FALLING, BOTH }

data class TriggerConfig(
    val mode: TriggerMode = TriggerMode.AUTO,
    val slope: TriggerSlope = TriggerSlope.RISING,
    /** Niveau en unités affichées (V après calibration et couplage). */
    val level: Float = 0f,
    /** Hystérésis en unités affichées : le signal doit repasser de l'autre côté de level ± hyst pour réarmer. */
    val hysteresis: Float = 0.02f,
    /** Canal source : 0 = CH1, 1 = CH2. */
    val source: Int = 0,
    /** Holdoff en secondes : délai minimal entre deux déclenchements. */
    val holdoff: Float = 0f,
    /** Position horizontale du point de déclenchement à l'écran (0..1). */
    val position: Float = 0.5f,
)

object TriggerDetector {

    /**
     * Cherche le DERNIER point de déclenchement dans [from, to) du signal [x].
     * Un front montant est validé lorsque le signal passe au-dessus de [level] après être
     * descendu sous level - hysteresis (et inversement pour un front descendant).
     *
     * @param minIndex indice en dessous duquel un déclenchement est refusé (holdoff vis-à-vis du précédent).
     * @param holdoffSamples écart minimal entre deux déclenchements acceptés pendant le balayage.
     * @return indice (fractionnaire, interpolé) du dernier déclenchement, ou -1.0.
     */
    fun findLast(
        x: FloatArray,
        from: Int,
        to: Int,
        level: Float,
        hysteresis: Float,
        slope: TriggerSlope,
        minIndex: Int = 0,
        holdoffSamples: Int = 0,
    ): Double {
        if (to - from < 2) return -1.0
        val hi = level + hysteresis
        val lo = level - hysteresis
        // Armement initial selon l'état avant la fenêtre de recherche
        var armedRise = false
        var armedFall = false
        var last = -1.0
        var nextAllowed = minIndex
        val start = maxOf(1, from)
        // Pré-armement sur quelques échantillons avant 'from'
        val warm = maxOf(0, from - 64)
        for (i in warm until start) {
            val v = x[i]
            if (v < lo) armedRise = true
            if (v > hi) armedFall = true
        }
        for (i in start until to) {
            val v = x[i]
            val p = x[i - 1]
            if (v < lo) armedRise = true
            if (v > hi) armedFall = true
            var hit = false
            if ((slope == TriggerSlope.RISING || slope == TriggerSlope.BOTH) && armedRise && p < level && v >= level) {
                hit = true
                armedRise = false
            }
            if (!hit && (slope == TriggerSlope.FALLING || slope == TriggerSlope.BOTH) && armedFall && p > level && v <= level) {
                hit = true
                armedFall = false
            }
            if (hit && i >= nextAllowed) {
                val d = v - p
                val frac = if (d != 0f) ((level - p) / d).toDouble() else 0.0
                last = (i - 1) + frac.coerceIn(0.0, 1.0)
                nextAllowed = i + holdoffSamples
            }
        }
        return last
    }
}
