package com.oscillopro.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import com.oscillopro.app.data.CursorMode
import com.oscillopro.app.data.DisplayMode
import com.oscillopro.app.data.ScopeSettings
import kotlin.math.abs

private sealed interface DragTarget {
    data object Background : DragTarget
    data class Cursor(val which: Int) : DragTarget // 0=t1 1=t2 2=v1 3=v2
    data object TriggerLevel : DragTarget
    data class ChannelOffset(val ch: Int) : DragTarget
}

/**
 * Écran de l'oscilloscope.
 * Gestes :
 *  - tap : pause / reprise
 *  - pincement horizontal : base de temps ; pincement vertical : V/div de la voie active
 *  - glisser vertical : position de la voie active ; glisser horizontal (à l'arrêt) : navigation dans la mémoire
 *  - glisser les repères (voies à gauche, T à droite) et les curseurs
 */
@Composable
fun ScopeDisplay(
    vm: ScopeViewModel,
    frame: DisplayFrame?,
    settings: ScopeSettings,
    cursors: Cursors,
    activeChannel: Int,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    val active by rememberUpdatedState(activeChannel)

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            val slop = viewConfiguration.touchSlop
            val grab = 28f * density
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                val start = down.position
                val target = hitTest(start, vm.settings.value, vm.cursors.value, w, h, grab)
                var moved = false
                var pinchAxis = -1
                var prevSpan = 0f
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        moved = true
                        val a = pressed[0].position
                        val b = pressed[1].position
                        val dx = abs(a.x - b.x)
                        val dy = abs(a.y - b.y)
                        if (pinchAxis < 0) {
                            pinchAxis = if (dx > dy) 0 else 1
                            prevSpan = if (pinchAxis == 0) dx else dy
                        } else {
                            val span = if (pinchAxis == 0) dx else dy
                            if (prevSpan > 30f && span > 30f) {
                                val st = vm.settings.value
                                val ratio = (prevSpan / span).coerceIn(0.8f, 1.25f)
                                if (pinchAxis == 0) vm.setTimePerDiv(st.timePerDiv * ratio)
                                else vm.setVoltsPerDiv(active, st.ch(active).voltsPerDiv * ratio)
                            }
                            prevSpan = span
                        }
                        event.changes.forEach { it.consume() }
                    } else if (pinchAxis < 0) {
                        val ch = pressed[0]
                        if (!moved && (ch.position - start).getDistance() > slop) moved = true
                        if (moved) {
                            val delta = ch.position - ch.previousPosition
                            onDrag(vm, target, ch.position, delta, vm.settings.value, vm.cursors.value, w, h, active)
                            ch.consume()
                        }
                    }
                }
                if (!moved && pinchAxis < 0) vm.toggleRun()
            }
        }
    ) {
        ScopeRenderer.draw(this, frame, settings, cursors, density)
    }
}

private fun hitTest(p: Offset, s: ScopeSettings, c: Cursors, w: Float, h: Float, grab: Float): DragTarget {
    if (s.displayMode == DisplayMode.YT && s.cursorMode != CursorMode.OFF) {
        val cand = ArrayList<Pair<Float, DragTarget>>()
        if (s.cursorMode == CursorMode.TIME || s.cursorMode == CursorMode.BOTH) {
            cand += abs(p.x - c.t1 * w) to DragTarget.Cursor(0)
            cand += abs(p.x - c.t2 * w) to DragTarget.Cursor(1)
        }
        if (s.cursorMode == CursorMode.VOLT || s.cursorMode == CursorMode.BOTH) {
            cand += abs(p.y - c.v1 * h) to DragTarget.Cursor(2)
            cand += abs(p.y - c.v2 * h) to DragTarget.Cursor(3)
        }
        cand.minByOrNull { it.first }?.let { if (it.first < grab) return it.second }
    }
    if (s.displayMode == DisplayMode.YT) {
        if (p.x > w - grab * 1.5f) {
            val src = s.trigger.source.coerceIn(0, 1)
            val ty = ScopeRenderer.yForValue(s.trigger.level, s.ch(src).voltsPerDiv, s.ch(src).offsetDiv, h)
            if (abs(p.y - ty) < grab) return DragTarget.TriggerLevel
        }
        if (p.x < grab * 1.5f) {
            for (ch in 0..1) {
                if (!s.ch(ch).enabled) continue
                val y = ScopeRenderer.yForValue(0f, s.ch(ch).voltsPerDiv, s.ch(ch).offsetDiv, h)
                if (abs(p.y - y) < grab) return DragTarget.ChannelOffset(ch)
            }
        }
    }
    return DragTarget.Background
}

private fun onDrag(
    vm: ScopeViewModel, target: DragTarget, pos: Offset, delta: Offset,
    s: ScopeSettings, c: Cursors, w: Float, h: Float, active: Int,
) {
    when (target) {
        is DragTarget.Cursor -> {
            val fx = (pos.x / w).coerceIn(0f, 1f)
            val fy = (pos.y / h).coerceIn(0f, 1f)
            vm.setCursors(
                when (target.which) {
                    0 -> c.copy(t1 = fx)
                    1 -> c.copy(t2 = fx)
                    2 -> c.copy(v1 = fy)
                    else -> c.copy(v2 = fy)
                }
            )
        }
        DragTarget.TriggerLevel -> {
            val src = s.trigger.source.coerceIn(0, 1)
            vm.setTriggerLevel(ScopeRenderer.valueForY(pos.y.coerceIn(0f, h), s.ch(src).voltsPerDiv, s.ch(src).offsetDiv, h))
        }
        is DragTarget.ChannelOffset -> {
            val ch = s.ch(target.ch)
            vm.setOffset(target.ch, ch.offsetDiv - delta.y / (h / ScopeSettings.V_DIVS))
        }
        DragTarget.Background -> {
            if (abs(delta.x) > abs(delta.y)) {
                vm.panHorizontal(delta.x / w)
            } else {
                val ch = s.ch(active)
                vm.setOffset(active, ch.offsetDiv - delta.y / (h / ScopeSettings.V_DIVS))
            }
        }
    }
}
