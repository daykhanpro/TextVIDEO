package com.beehepbe.textwideo

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import kotlin.math.abs

private enum class Grab { NONE, MOVE, SIZE, DELETE, EDIT }

private fun visible(s: Style, t: Long) = t in s.start..s.end && s.text.isNotBlank()

// çarçuwa: düwmeler ekrandan çykmaz ýaly çäklendirilýär
private fun frame(w: Float, h: Float, s: Style, r: Float) = textBounds(w, h, s).apply {
    inset(-r / 2, -r / 2)
    left = left.coerceIn(r, w - r); right = right.coerceIn(r, w - r)
    top = top.coerceIn(r, h - r); bottom = bottom.coerceIn(r, h - r)
}

fun drawFrame(c: Canvas, w: Float, h: Float, s: Style, t: Long, r: Float) {
    if (!visible(s, t)) return
    val f = frame(w, h, s, r)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = -1; style = Paint.Style.STROKE; strokeWidth = r / 10
    }
    c.drawRect(f, p)
    p.style = Paint.Style.FILL
    p.textSize = r * 1.3f
    p.textAlign = Paint.Align.CENTER
    fun button(x: Float, y: Float, icon: String, back: Int, front: Int) {
        p.color = back; c.drawCircle(x, y, r, p)
        p.color = front; c.drawText(icon, x, y - (p.ascent() + p.descent()) / 2, p)
    }
    button(f.left, f.top, "✕", 0xFFE5503C.toInt(), -1)
    button(f.right, f.top, "✎", -1, 0xFF000000.toInt())
    button(f.right, f.bottom, "⤡", -1, 0xFF000000.toInt())
}

fun Modifier.textGestures(
    blocks: Blocks, time: () -> Long, locked: () -> Boolean, onEdit: () -> Unit, onTap: () -> Unit,
) = pointerInput(Unit) {
    val r = 14.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown()
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        val at = down.position
        fun near(x: Float, y: Float) = (at - Offset(x, y)).getDistance() <= r * 1.6f
        var grab = Grab.NONE
        if (!locked()) {
            if (visible(blocks.current, time())) {
                val f = frame(w, h, blocks.current, r)
                if (near(f.right, f.bottom)) grab = Grab.SIZE
                else if (near(f.right, f.top)) grab = Grab.EDIT
                else if (near(f.left, f.top)) grab = Grab.DELETE
            }
            if (grab == Grab.NONE) {
                val hit = blocks.list.indices.lastOrNull {
                    visible(blocks.list[it], time()) && frame(w, h, blocks.list[it], r).contains(at.x, at.y)
                }
                if (hit != null) { blocks.index = hit; grab = Grab.MOVE }
            }
        }
        var moved = false
        var total = Offset.Zero
        while (true) {
            val e = awaitPointerEvent()
            val pressed = e.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            val b = blocks.current
            if (pressed.size > 1) {
                moved = true
                if (!locked()) blocks.current = b.copy(size = (b.size * e.calculateZoom()).coerceIn(0.03f, 0.25f))
            } else {
                val d = pressed[0].positionChange()
                total += d
                if (!moved && total.getDistance() < viewConfiguration.touchSlop) continue
                val step = if (moved) d else total
                moved = true
                if (grab == Grab.MOVE) blocks.current = b.copy(
                    x = (b.x + step.x / w).coerceIn(0f, 1f), y = (b.y + step.y / h).coerceIn(0f, 1f))
                if (grab == Grab.SIZE) {
                    val center = Offset(w * b.x, h * b.y)
                    val old = (pressed[0].position - step - center).getDistance().coerceAtLeast(r)
                    val new = (pressed[0].position - center).getDistance()
                    blocks.current = b.copy(size = (b.size * new / old).coerceIn(0.03f, 0.25f))
                }
            }
            e.changes.forEach { it.consume() }
        }
        if (!moved) when (grab) {
            Grab.DELETE -> if (blocks.list.size > 1) {
                val rest = blocks.list.filterIndexed { i, _ -> i != blocks.index }
                blocks.index = 0
                blocks.list = rest
            } else blocks.current = blocks.current.copy(text = "", marks = null)
            Grab.EDIT -> onEdit()
            Grab.NONE -> onTap()
            else -> {}
        }
    }
}

