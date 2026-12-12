package com.oscillopro.app.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.oscillopro.app.data.CursorMode
import com.oscillopro.app.data.DisplayMode
import com.oscillopro.app.data.Format
import com.oscillopro.app.data.MathOp
import com.oscillopro.app.data.ScopeSettings
import com.oscillopro.app.dsp.TriggerSlope
import com.oscillopro.app.dsp.Trace
import kotlin.math.abs

object ScopeColors {
    val background = Color(0xFF050805)
    val grid = Color(0xFF1E3326)
    val gridAxis = Color(0xFF2F5A3F)
    val ch = arrayOf(Color(0xFFFFD83B), Color(0xFF3BD8FF), Color(0xFFFF5BD8))
    val reference = Color(0xB3D0D0D0)
    val trigger = Color(0xFFFF8A3B)
    val cursor = Color(0xFFB8FF5B)
    val text = Color(0xFFCFE8D6)
}

/** Dessin de l'oscillogramme, utilisé à l'écran et pour l'export PNG. */
object ScopeRenderer {

    fun yForValue(v: Float, vdiv: Float, offsetDiv: Float, h: Float): Float =
        h / 2f - (v / vdiv + offsetDiv) * h / ScopeSettings.V_DIVS

    fun valueForY(y: Float, vdiv: Float, offsetDiv: Float, h: Float): Float =
        ((h / 2f - y) / (h / ScopeSettings.V_DIVS) - offsetDiv) * vdiv

    fun draw(scope: DrawScope, frame: DisplayFrame?, s: ScopeSettings, cursors: Cursors, density: Float) = with(scope) {
        val w = size.width
        val h = size.height
        drawRect(ScopeColors.background)
        drawGrid(w, h, density)
        if (frame == null) {
            text("En attente du signal…", w / 2f, h / 2f, ScopeColors.text, 16f * density, center = true)
            return@with
        }
        val stroke = s.lineWidthDp * density

        clipRect(0f, 0f, w, h) {
            if (s.displayMode == DisplayMode.XY && frame.xy != null) {
                drawXY(frame.xy, s, w, h, stroke)
            } else {
                frame.reference?.let { drawTrace(it, s.ch(0).voltsPerDiv, s.ch(0).offsetDiv, ScopeColors.reference, w, h, stroke) }
                if (s.math != MathOp.OFF) frame.traces[2]?.let {
                    drawTrace(it, s.ch(0).voltsPerDiv, s.ch(0).offsetDiv, ScopeColors.ch[2], w, h, stroke)
                }
                for (c in 1 downTo 0) {
                    val t = frame.traces[c] ?: continue
                    drawTrace(t, s.ch(c).voltsPerDiv, s.ch(c).offsetDiv, ScopeColors.ch[c], w, h, stroke)
                }
            }
        }

        if (s.displayMode == DisplayMode.YT) {
            drawMarkers(s, w, h, density)
            if (s.cursorMode != CursorMode.OFF) drawCursors(frame, s, cursors, w, h, density)
        }
        drawInfo(frame, s, w, h, density)
    }

    private fun DrawScope.drawGrid(w: Float, h: Float, d: Float) {
        val gx = w / ScopeSettings.H_DIVS
        val gy = h / ScopeSettings.V_DIVS
        val dash = PathEffect.dashPathEffect(floatArrayOf(2f * d, 4f * d))
        for (i in 1 until ScopeSettings.H_DIVS) {
            val x = i * gx
            drawLine(if (i == ScopeSettings.H_DIVS / 2) ScopeColors.gridAxis else ScopeColors.grid, Offset(x, 0f), Offset(x, h), 1f * d,
                pathEffect = if (i == ScopeSettings.H_DIVS / 2) null else dash)
        }
        for (i in 1 until ScopeSettings.V_DIVS) {
            val y = i * gy
            drawLine(if (i == ScopeSettings.V_DIVS / 2) ScopeColors.gridAxis else ScopeColors.grid, Offset(0f, y), Offset(w, y), 1f * d,
                pathEffect = if (i == ScopeSettings.V_DIVS / 2) null else dash)
        }
        // Graduations fines sur les axes centraux
        val cx = w / 2
        val cy = h / 2
        for (i in 0 until ScopeSettings.H_DIVS * 5) {
            val x = i * gx / 5
            drawLine(ScopeColors.gridAxis, Offset(x, cy - 3 * d), Offset(x, cy + 3 * d), 1f * d)
        }
        for (i in 0 until ScopeSettings.V_DIVS * 5) {
            val y = i * gy / 5
            drawLine(ScopeColors.gridAxis, Offset(cx - 3 * d, y), Offset(cx + 3 * d, y), 1f * d)
        }
        drawRect(ScopeColors.gridAxis, style = Stroke(1f * d))
    }

    private fun DrawScope.drawTrace(t: Trace, vdiv: Float, off: Float, color: Color, w: Float, h: Float, stroke: Float) {
        if (t.count == 0) return
        val path = Path()
        var started = false
        val p = t.points
        if (t.envelope) {
            for (k in 0 until t.count) {
                val x = p[3 * k] * w
                val y1 = yForValue(p[3 * k + 1], vdiv, off, h)
                val y2 = yForValue(p[3 * k + 2], vdiv, off, h)
                if (y1.isNaN() || y2.isNaN()) { started = false; continue }
                if (!started) { path.moveTo(x, y1); started = true } else path.lineTo(x, y1)
                path.lineTo(x, y2)
            }
        } else {
            for (k in 0 until t.count) {
                val x = p[2 * k] * w
                val y = yForValue(p[2 * k + 1], vdiv, off, h)
                if (y.isNaN()) { started = false; continue }
                if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
            }
            // Points visibles quand on zoome fort
            if (t.count < w / 12) {
                for (k in 0 until t.count) {
                    val y = yForValue(p[2 * k + 1], vdiv, off, h)
                    if (!y.isNaN()) drawCircle(color, stroke * 1.6f, Offset(p[2 * k] * w, y))
                }
            }
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    private fun DrawScope.drawXY(xy: FloatArray, s: ScopeSettings, w: Float, h: Float, stroke: Float) {
        val c1 = s.ch(0)
        val c2 = s.ch(1)
        val n = xy.size / 2
        if (n < 2) return
        val path = Path()
        for (k in 0 until n) {
            val x = w / 2f + (xy[2 * k] / c1.voltsPerDiv + c1.offsetDiv) * w / ScopeSettings.H_DIVS
            val y = yForValue(xy[2 * k + 1], c2.voltsPerDiv, c2.offsetDiv, h)
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val color = ScopeColors.ch[0].copy(alpha = if (s.xyPersistence) 0.55f else 1f)
        drawPath(path, color, style = Stroke(stroke, join = StrokeJoin.Round))
    }

    private fun DrawScope.drawMarkers(s: ScopeSettings, w: Float, h: Float, d: Float) {
        // Repères de zéro des voies (bord gauche)
        for (c in 0..1) {
            if (!s.ch(c).enabled) continue
            val y = yForValue(0f, s.ch(c).voltsPerDiv, s.ch(c).offsetDiv, h).coerceIn(0f, h)
            val path = Path().apply {
                moveTo(0f, y - 9 * d); lineTo(14 * d, y - 9 * d); lineTo(22 * d, y); lineTo(14 * d, y + 9 * d); lineTo(0f, y + 9 * d); close()
            }
            drawPath(path, ScopeColors.ch[c])
            text("${c + 1}", 7 * d, y + 4.5f * d, Color.Black, 12 * d, center = true, bold = true)
        }
        // Niveau de déclenchement (bord droit)
        val src = s.trigger.source.coerceIn(0, 1)
        val ty = yForValue(s.trigger.level, s.ch(src).voltsPerDiv, s.ch(src).offsetDiv, h).coerceIn(0f, h)
        val tp = Path().apply {
            moveTo(w, ty - 9 * d); lineTo(w - 14 * d, ty - 9 * d); lineTo(w - 22 * d, ty); lineTo(w - 14 * d, ty + 9 * d); lineTo(w, ty + 9 * d); close()
        }
        drawPath(tp, ScopeColors.trigger)
        text("T", w - 8 * d, ty + 4.5f * d, Color.Black, 12 * d, center = true, bold = true)
        // Position du déclenchement (bord haut)
        val tx = s.trigger.position * w
        val pp = Path().apply { moveTo(tx - 8 * d, 0f); lineTo(tx + 8 * d, 0f); lineTo(tx, 12 * d); close() }
        drawPath(pp, ScopeColors.trigger)
    }

    fun cursorReadout(frame: DisplayFrame, s: ScopeSettings, c: Cursors, h: Float = 1f): List<String> {
        val lines = ArrayList<String>()
        val pos = s.trigger.position
        if (s.cursorMode == CursorMode.TIME || s.cursorMode == CursorMode.BOTH) {
            val t1 = (c.t1 - pos) * frame.windowSec
            val t2 = (c.t2 - pos) * frame.windowSec
            val dt = t2 - t1
            lines += "t1 ${Format.time(t1)}   t2 ${Format.time(t2)}"
            lines += "Δt ${Format.time(abs(dt))}   1/Δt ${Format.freq(if (dt != 0.0) 1 / abs(dt) else Double.NaN)}"
        }
        if (s.cursorMode == CursorMode.VOLT || s.cursorMode == CursorMode.BOTH) {
            val ch = s.ch(s.cursorChannel.coerceIn(0, 1))
            val v1 = valueForY(c.v1 * h, ch.voltsPerDiv, ch.offsetDiv, h)
            val v2 = valueForY(c.v2 * h, ch.voltsPerDiv, ch.offsetDiv, h)
            lines += "CH${s.cursorChannel + 1}  V1 ${Format.volt(v1, ch.unit)}   V2 ${Format.volt(v2, ch.unit)}"
            lines += "ΔV ${Format.volt(abs(v1 - v2), ch.unit)}"
        }
        return lines
    }

    private fun DrawScope.drawCursors(frame: DisplayFrame, s: ScopeSettings, c: Cursors, w: Float, h: Float, d: Float) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(6f * d, 4f * d))
        val col = ScopeColors.cursor
        if (s.cursorMode == CursorMode.TIME || s.cursorMode == CursorMode.BOTH) {
            for ((i, f) in listOf(c.t1, c.t2).withIndex()) {
                drawLine(col, Offset(f * w, 0f), Offset(f * w, h), 1.2f * d, pathEffect = dash)
                text("t${i + 1}", f * w + 4 * d, h - 6 * d, col, 11 * d)
            }
        }
        if (s.cursorMode == CursorMode.VOLT || s.cursorMode == CursorMode.BOTH) {
            for ((i, f) in listOf(c.v1, c.v2).withIndex()) {
                drawLine(col, Offset(0f, f * h), Offset(w, f * h), 1.2f * d, pathEffect = dash)
                text("V${i + 1}", w - 46 * d, f * h - 4 * d, col, 11 * d)
            }
        }
        val lines = cursorReadout(frame, s, c, h)
        val lh = 15 * d
        val bw = 250 * d
        val top = 22 * d
        drawRect(Color(0xCC000000), Offset(w - bw - 30 * d, top), Size(bw, lh * lines.size + 8 * d))
        lines.forEachIndexed { i, l -> text(l, w - bw - 24 * d, top + lh * (i + 1), col, 12 * d) }
    }

    private fun DrawScope.drawInfo(f: DisplayFrame, s: ScopeSettings, w: Float, h: Float, d: Float) {
        val sz = 12 * d
        // Ligne du haut : réglages
        var x = 30 * d
        val y = 16 * d
        for (c in 0..1) {
            val ch = s.ch(c)
            if (!ch.enabled) continue
            val label = "CH${c + 1} ${Format.volt(ch.voltsPerDiv, ch.unit)}/div ${ch.coupling.name}${if (ch.probe == 10) " ×10" else ""}${if (ch.invert) " inv" else ""}"
            x += text(label, x, y, ScopeColors.ch[c], sz) + 14 * d
        }
        x += text("${Format.time(s.timePerDiv)}/div", x, y, ScopeColors.text, sz) + 14 * d
        val slope = when (s.trigger.slope) { TriggerSlope.RISING -> "↑"; TriggerSlope.FALLING -> "↓"; TriggerSlope.BOTH -> "↕" }
        val tsrc = s.ch(s.trigger.source.coerceIn(0, 1))
        text("T CH${s.trigger.source + 1} $slope ${Format.volt(s.trigger.level, tsrc.unit)} ${s.trigger.mode.name}", x, y, ScopeColors.trigger, sz)

        if (!s.showMeasurements) return
        // Bas : mesures principales
        var line = 0
        for (c in 1 downTo 0) {
            val ch = s.ch(c)
            if (!ch.enabled) continue
            val m = f.measurements[c]
            val txt = "CH${c + 1}  Vpp ${Format.volt(m.vpp, ch.unit)}  Vrms ${Format.volt(m.vRms, ch.unit)}  " +
                "f ${Format.freq(m.frequency)}  moy ${Format.freq(f.avgFrequency[c])}  RC ${Format.percent(m.dutyCycle)}"
            val yy = h - 8 * d - line * 16 * d
            drawRect(Color(0x99000000), Offset(26 * d, yy - 13 * d), Size(measureText(txt, sz) + 8 * d, 16 * d))
            text(txt, 30 * d, yy, ScopeColors.ch[c], sz)
            line++
        }
        if (!f.phaseDeg.isNaN()) {
            val txt = "Phase CH1→CH2 ${Format.degrees(f.phaseDeg)}"
            val yy = h - 8 * d - line * 16 * d
            text(txt, 30 * d, yy, ScopeColors.text, sz)
        }
    }

    // --- Texte via le Canvas natif ---
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }

    private fun measureText(t: String, size: Float): Float = synchronized(paint) {
        paint.textSize = size
        paint.measureText(t)
    }

    /** Dessine un texte et renvoie sa largeur. */
    private fun DrawScope.text(t: String, x: Float, y: Float, color: Color, size: Float, center: Boolean = false, bold: Boolean = false): Float =
        synchronized(paint) {
            paint.color = color.toArgb()
            paint.textSize = size
            paint.isFakeBoldText = bold
            paint.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
            drawContext.canvas.nativeCanvas.drawText(t, x, y, paint)
            paint.measureText(t)
        }

    /** Rendu hors écran pour l'export PNG. */
    fun renderToBitmap(frame: DisplayFrame, s: ScopeSettings, cursors: Cursors, width: Int, height: Int, density: Float): Bitmap {
        val img = ImageBitmap(width, height)
        val canvas = Canvas(img)
        // Échelle équivalente à un écran d'environ 900 dp de large
        val d = (width / 900f).coerceAtLeast(1f)
        CanvasDrawScope().draw(Density(d), LayoutDirection.Ltr, canvas, Size(width.toFloat(), height.toFloat())) {
            draw(this, frame, s, cursors, d)
        }
        return img.asAndroidBitmap()
    }
}
