package com.oscillopro.app.data

import android.content.Context
import com.oscillopro.app.audio.InputSource
import com.oscillopro.app.dsp.TriggerConfig
import com.oscillopro.app.dsp.TriggerMode
import com.oscillopro.app.dsp.TriggerSlope

/** Sauvegarde des réglages dans SharedPreferences (restaurés au prochain lancement). */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("scope", Context.MODE_PRIVATE)

    fun save(s: ScopeSettings) {
        val e = sp.edit()
        e.putFloat("tdiv", s.timePerDiv.toFloat())
        s.channels.forEachIndexed { i, c ->
            e.putBoolean("c${i}_en", c.enabled)
            e.putFloat("c${i}_vdiv", c.voltsPerDiv)
            e.putFloat("c${i}_off", c.offsetDiv)
            e.putString("c${i}_cpl", c.coupling.name)
            e.putBoolean("c${i}_inv", c.invert)
            e.putInt("c${i}_probe", c.probe)
            e.putFloat("c${i}_cal", c.calibration)
            e.putBoolean("c${i}_caled", c.calibrated)
        }
        val t = s.trigger
        e.putString("t_mode", (if (t.mode == TriggerMode.SINGLE) TriggerMode.AUTO else t.mode).name)
        e.putString("t_slope", t.slope.name)
        e.putFloat("t_level", t.level)
        e.putFloat("t_hyst", t.hysteresis)
        e.putInt("t_src", t.source)
        e.putFloat("t_hold", t.holdoff)
        e.putFloat("t_pos", t.position)
        e.putString("disp", s.displayMode.name)
        e.putString("math", s.math.name)
        e.putInt("sr", s.sampleRate)
        e.putBoolean("stereo", s.stereo)
        e.putString("src", s.source.name)
        e.putInt("dev", s.deviceId ?: -1)
        e.putFloat("bufs", s.bufferSeconds)
        e.putString("cur", s.cursorMode.name)
        e.putInt("curch", s.cursorChannel)
        e.putBoolean("meas", s.showMeasurements)
        e.putBoolean("xyp", s.xyPersistence)
        e.putFloat("lw", s.lineWidthDp)
        e.apply()
    }

    fun load(): ScopeSettings {
        val d = ScopeSettings()
        if (!sp.contains("tdiv")) return d
        fun <T : Enum<T>> enumOf(key: String, def: T, values: Array<T>): T =
            sp.getString(key, null)?.let { n -> values.firstOrNull { it.name == n } } ?: def
        return try {
            val chans = d.channels.mapIndexed { i, c ->
                ChannelSettings(
                    enabled = sp.getBoolean("c${i}_en", c.enabled),
                    voltsPerDiv = sp.getFloat("c${i}_vdiv", c.voltsPerDiv),
                    offsetDiv = sp.getFloat("c${i}_off", c.offsetDiv),
                    coupling = enumOf("c${i}_cpl", c.coupling, Coupling.values()),
                    invert = sp.getBoolean("c${i}_inv", c.invert),
                    probe = sp.getInt("c${i}_probe", c.probe),
                    calibration = sp.getFloat("c${i}_cal", c.calibration),
                    calibrated = sp.getBoolean("c${i}_caled", c.calibrated),
                )
            }
            ScopeSettings(
                timePerDiv = sp.getFloat("tdiv", d.timePerDiv.toFloat()).toDouble(),
                channels = chans,
                trigger = TriggerConfig(
                    mode = enumOf("t_mode", TriggerMode.AUTO, TriggerMode.values()),
                    slope = enumOf("t_slope", TriggerSlope.RISING, TriggerSlope.values()),
                    level = sp.getFloat("t_level", 0f),
                    hysteresis = sp.getFloat("t_hyst", d.trigger.hysteresis),
                    source = sp.getInt("t_src", 0),
                    holdoff = sp.getFloat("t_hold", 0f),
                    position = sp.getFloat("t_pos", 0.5f),
                ),
                displayMode = enumOf("disp", d.displayMode, DisplayMode.values()),
                math = enumOf("math", d.math, MathOp.values()),
                sampleRate = sp.getInt("sr", d.sampleRate),
                stereo = sp.getBoolean("stereo", d.stereo),
                source = enumOf("src", d.source, InputSource.values()),
                deviceId = sp.getInt("dev", -1).takeIf { it >= 0 },
                bufferSeconds = sp.getFloat("bufs", d.bufferSeconds),
                cursorMode = enumOf("cur", d.cursorMode, CursorMode.values()),
                cursorChannel = sp.getInt("curch", 0),
                showMeasurements = sp.getBoolean("meas", true),
                xyPersistence = sp.getBoolean("xyp", true),
                lineWidthDp = sp.getFloat("lw", d.lineWidthDp),
            )
        } catch (_: Exception) {
            d
        }
    }
}
