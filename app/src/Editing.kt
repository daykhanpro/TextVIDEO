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

// wagt zolagy: ýaşyl zolagyň uçlaryny çekip tekstiň wagtyny üýtgetmek
@Composable
fun Timeline(blocks: Blocks, duration: Long, time: () -> Long, enabled: Boolean, seek: (Long) -> Unit) {
    val length = duration.coerceAtLeast(1)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(84.dp).pointerInput(duration, enabled) {
        if (!enabled) return@pointerInput
        val pad = 16.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown()
            val span = size.width - pad * 2
            fun msAt(x: Float) = ((x - pad) / span * length).toLong().coerceIn(0L, length)
            val s = blocks.current
            val a = pad + span * s.start / length
            val z = pad + span * s.end / length
            val x = down.position.x
            // 0 = başy, 1 = ahyry, 2 = bütin zolak, 3 = wideony aýlamak
            val grab = when {
                down.position.y > 40.dp.toPx() || s.text.isBlank() -> 3
                abs(x - z) < pad * 1.5f && abs(x - z) <= abs(x - a) -> 1
                abs(x - a) < pad * 1.5f -> 0
                x in a..z -> 2
                else -> 3
            }
            if (grab == 3) seek(msAt(x))
            drag(down.id) { c ->
                c.consume()
                if (grab == 3) seek(msAt(c.position.x))
                else {
                    val delta = ((c.position.x - x) / span * length).toLong()
                    val start = when (grab) {
                        0 -> (s.start + delta).coerceIn(0L, maxOf(0L, s.end - 300))
                        2 -> s.start + delta.coerceIn(-s.start, maxOf(-s.start, length - s.end))
                        else -> s.start
                    }
                    val end = when (grab) {
                        1 -> (s.end + delta).coerceIn(minOf(length, s.start + 300), length)
                        2 -> s.end + start - s.start
                        else -> s.end
                    }
                    val marks = if (grab == 2) s.marks?.map { it + start - s.start } else null
                    blocks.current = s.copy(start = start, end = end, marks = marks)
                }
            }
        }
    }) {
        val pad = 16.dp.toPx()
        val span = size.width - pad * 2
        fun px(t: Long) = pad + span * t.coerceIn(0L, length) / length
        val green = Color(0xFF82B374)
        val round = CornerRadius(6.dp.toPx())
        val s = blocks.current
        val a = px(s.start)
        val z = px(s.end)
        if (s.text.isNotBlank()) {
            drawRoundRect(green, Offset(a, 0f), Size(z - a, 36.dp.toPx()), round)
            listOf(a, z).forEach { x ->
                drawRoundRect(Color.White, Offset(x - 6.dp.toPx(), 0f), Size(12.dp.toPx(), 36.dp.toPx()), round)
            }
        }
        drawIntoCanvasText(this, s.text, a + 12.dp.toPx(), 23.dp.toPx(), z - 8.dp.toPx())
        blocks.list.forEach {
            drawRect(green, Offset(px(it.start), 42.dp.toPx()), Size(px(it.end) - px(it.start), 3.dp.toPx()))
        }
        drawRoundRect(Color(0xFF444444), Offset(pad, 50.dp.toPx()), Size(span, 30.dp.toPx()), round)
        val now = px(time())
        drawLine(Color.White, Offset(now, 0f), Offset(now, size.height), 3.dp.toPx())
    }
}

private fun drawIntoCanvasText(
    scope: androidx.compose.ui.graphics.drawscope.DrawScope, text: String, x: Float, y: Float, right: Float,
) {
    if (right <= x || text.isBlank()) return
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; textSize = with(scope) { 14.dp.toPx() } }
    val line = text.replace('\n', ' ')
    val n = p.breakText(line, true, right - x, null)
    scope.drawContext.canvas.nativeCanvas.drawText(line, 0, n, x, y, p)
}
