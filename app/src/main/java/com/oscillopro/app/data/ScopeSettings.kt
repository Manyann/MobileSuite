package com.oscillopro.app.data

import com.oscillopro.app.audio.InputSource
import com.oscillopro.app.dsp.TriggerConfig
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

enum class Coupling { DC, AC }
enum class DisplayMode { YT, XY }
enum class MathOp(val label: String) { OFF("Off"), ADD("CH1 + CH2"), SUB("CH1 − CH2"), MUL("CH1 × CH2") }
enum class CursorMode(val label: String) { OFF("Off"), TIME("Temps"), VOLT("Tension"), BOTH("Les deux") }

data class ChannelSettings(
    val enabled: Boolean = true,
    /** Volts (unités calibrées) par division. */
    val voltsPerDiv: Float = 0.1f,
    /** Position verticale du zéro, en divisions (-4..4). */
    val offsetDiv: Float = 0f,
    val coupling: Coupling = Coupling.AC,
    val invert: Boolean = false,
    /** Facteur de sonde : 1 ou 10. */
    val probe: Int = 1,
    /** Facteur de calibration : unités calibrées par unité pleine échelle (-1..1). */
    val calibration: Float = 1f,
    val calibrated: Boolean = false,
) {
    val gain: Float get() = calibration * probe * (if (invert) -1f else 1f)
    val unit: String get() = if (calibrated) "V" else "u"
}

data class ScopeSettings(
    /** Secondes par division (10 divisions horizontales). */
    val timePerDiv: Double = 0.001,
    val channels: List<ChannelSettings> = listOf(
        ChannelSettings(),
        ChannelSettings(enabled = false, offsetDiv = -2f),
    ),
    /** Hystérésis du trigger exprimée en divisions du canal source. */
    val trigger: TriggerConfig = TriggerConfig(hysteresis = 0.2f),
    val displayMode: DisplayMode = DisplayMode.YT,
    val math: MathOp = MathOp.OFF,
    val sampleRate: Int = 48000,
    val stereo: Boolean = true,
    val source: InputSource = InputSource.UNPROCESSED,
    val deviceId: Int? = null,
    /** Profondeur mémoire en secondes. */
    val bufferSeconds: Float = 10f,
    val cursorMode: CursorMode = CursorMode.OFF,
    val cursorChannel: Int = 0,
    val showMeasurements: Boolean = true,
    val xyPersistence: Boolean = true,
    val lineWidthDp: Float = 1.5f,
) {
    fun ch(i: Int) = channels[i]
    fun withChannel(i: Int, f: (ChannelSettings) -> ChannelSettings) =
        copy(channels = channels.mapIndexed { idx, c -> if (idx == i) f(c) else c })

    companion object {
        const val H_DIVS = 10
        const val V_DIVS = 8
    }
}

object Steps {
    /** Valeur 1-2-5 la plus proche >= x. */
    fun niceCeil(x: Double): Double {
        if (x <= 0) return 1e-6
        val e = floor(log10(x))
        val base = 10.0.pow(e)
        val m = x / base
        val n = when {
            m <= 1.0 + 1e-9 -> 1.0
            m <= 2.0 + 1e-9 -> 2.0
            m <= 5.0 + 1e-9 -> 5.0
            else -> 10.0
        }
        return n * base
    }

    /** Pas 1-2-5 suivant (dir = +1) ou précédent (dir = -1). */
    fun step(x: Double, dir: Int): Double {
        val c = niceCeil(x * 0.999)
        return if (dir > 0) niceCeil(c * 1.01) else {
            val e = floor(log10(c))
            val base = 10.0.pow(e)
            val m = Math.round(c / base).toInt()
            when (m) {
                1 -> 0.5 * base
                2 -> 1.0 * base
                5 -> 2.0 * base
                else -> 5.0 * base
            }
        }
    }

    fun ceilInt(x: Double) = ceil(x).toInt()
}

object Format {
    fun time(s: Double): String {
        if (s.isNaN()) return "—"
        val a = kotlin.math.abs(s)
        return when {
            a >= 1.0 -> "%.3g s".format(s)
            a >= 1e-3 -> "%.3g ms".format(s * 1e3)
            a >= 1e-6 -> "%.3g µs".format(s * 1e6)
            a == 0.0 -> "0 s"
            else -> "%.3g ns".format(s * 1e9)
        }
    }

    fun freq(f: Double): String {
        if (f.isNaN() || f.isInfinite()) return "—"
        return when {
            f >= 1e6 -> "%.4g MHz".format(f / 1e6)
            f >= 1e3 -> "%.4g kHz".format(f / 1e3)
            else -> "%.4g Hz".format(f)
        }
    }

    fun volt(v: Float, unit: String): String {
        if (v.isNaN()) return "—"
        val a = kotlin.math.abs(v)
        return when {
            a >= 1f || a == 0f -> "%.3g %s".format(v, unit)
            a >= 1e-3f -> "%.3g m%s".format(v * 1e3f, unit)
            else -> "%.3g µ%s".format(v * 1e6f, unit)
        }
    }

    fun percent(d: Double) = if (d.isNaN()) "—" else "%.1f %%".format(d * 100)
    fun degrees(d: Double) = if (d.isNaN()) "—" else "%.1f°".format(d)
}
