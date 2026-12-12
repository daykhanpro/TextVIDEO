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
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import kotlin.math.*

private enum class Grab { NONE, MOVE, SIZE, DELETE, EDIT, COPY }

private fun visible(s: Style, t: Long) = t in s.start..s.end && s.text.isNotBlank()

// ýazylýan wagty boş tekstde hem çarçuwa görünýär
private fun boxed(s: Style, editing: Boolean) = if (editing && s.text.isBlank()) s.copy(text = "|") else s

// çarçuwa: düwmeler ekrandan çykmaz ýaly çäklendirilýär
private fun frame(w: Float, h: Float, s: Style, r: Float) = textBounds(w, h, s).apply {
    inset(-r / 2, -r / 2)
    left = left.coerceIn(r, w - r); right = right.coerceIn(r, w - r)
    top = top.coerceIn(r, h - r); bottom = bottom.coerceIn(r, h - r)
}

private fun unrotate(p: Offset, w: Float, h: Float, s: Style): Offset {
    val a = Math.toRadians(-s.angle.toDouble())
    val c = Offset(w * s.x, h * s.y)
    val d = p - c
    return c + Offset((d.x * cos(a) - d.y * sin(a)).toFloat(), (d.x * sin(a) + d.y * cos(a)).toFloat())
}

fun drawFrame(c: Canvas, w: Float, h: Float, style0: Style, t: Long, r: Float, editing: Boolean = false) {
    val s = boxed(style0, editing)
    if (!visible(s, t)) return
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = r / 10 }
    // orta deňlenende kömekçi çyzyklar
    p.color = 0xFFFFEB3B.toInt()
    if (s.x == 0.5f) c.drawLine(w / 2, 0f, w / 2, h, p)
    if (s.y == 0.5f) c.drawLine(0f, h / 2, w, h / 2, p)
    c.save()
    c.rotate(s.angle, w * s.x, h * s.y)
    val f = frame(w, h, s, r)
    p.color = -1
    c.drawRect(f, p)
    p.style = Paint.Style.FILL
    fun button(x: Float, y: Float, icon: String, back: Int, front: Int) {
        p.color = back; c.drawCircle(x, y, r, p)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = front; style = Paint.Style.STROKE; strokeWidth = 2.2f
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        val k = r * 1.2f / 24f
        c.save()
        c.translate(x - 12 * k, y - 12 * k)
        c.scale(k, k)
        c.drawPath(PathParser().parsePathString(icon).toPath().asAndroidPath(), line)
        c.restore()
    }
    button(f.left, f.top, Ic.CLOSE, 0xFFE5503C.toInt(), -1)
    if (style0.text.isBlank()) c.drawLine(f.centerX(), f.centerY() - r, f.centerX(), f.centerY() + r, p.apply { color = -1; strokeWidth = r / 6 })
    if (!editing) {
        button(f.right, f.top, Ic.PENCIL, -1, 0xFF000000.toInt())
        button(f.left, f.bottom, Ic.COPY, -1, 0xFF000000.toInt())
    }
    button(f.right, f.bottom, Ic.RESIZE, -1, 0xFF000000.toInt())
    c.restore()
}

fun Modifier.textGestures(
    blocks: Blocks, time: () -> Long, locked: () -> Boolean, onEdit: () -> Unit, onTap: () -> Unit,
    editing: () -> Boolean = { false },
) = pointerInput(Unit) {
    val r = 14.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown()
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        var grab = Grab.NONE
        if (!locked()) {
            val cur = boxed(blocks.current, editing())
            if (blocks.selected && visible(cur, time())) {
                val f = frame(w, h, cur, r)
                val at = unrotate(down.position, w, h, cur)
                fun near(x: Float, y: Float) = (at - Offset(x, y)).getDistance() <= r * 1.6f
                if (near(f.right, f.bottom)) grab = Grab.SIZE
                else if (!editing() && near(f.right, f.top)) grab = Grab.EDIT
                else if (near(f.left, f.top)) grab = Grab.DELETE
                else if (!editing() && near(f.left, f.bottom)) grab = Grab.COPY
            }
            if (grab == Grab.NONE) {
                val hit = blocks.list.indices.lastOrNull {
                    val b = blocks.list[it]
                    val at = unrotate(down.position, w, h, b)
                    visible(b, time()) && frame(w, h, b, r).contains(at.x, at.y)
                }
                if (hit != null) { blocks.select(hit); grab = Grab.MOVE }
            }
        }
        val orig = blocks.current
        val center = Offset(w * orig.x, h * orig.y)
        val from = down.position - center
        var moved = false
        var total = Offset.Zero
        while (true) {
            val e = awaitPointerEvent()
            val pressed = e.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            if (pressed.size > 1) {
                moved = true
                val b = blocks.current
                if (!locked() && blocks.selected) blocks.current = b.copy(
                    size = (b.size * e.calculateZoom()).coerceIn(0.03f, 0.25f), angle = b.angle + e.calculateRotation())
            } else {
                total += pressed[0].positionChange()
                if (!moved && total.getDistance() < viewConfiguration.touchSlop) continue
                moved = true
                fun snap(v: Float) = if (abs(v - 0.5f) < 0.02f) 0.5f else v.coerceIn(0f, 1f)
                if (grab == Grab.MOVE) blocks.current = blocks.current.copy(x = snap(orig.x + total.x / w), y = snap(orig.y + total.y / h))
                if (grab == Grab.SIZE) {
                    val to = pressed[0].position - center
                    val turn = Math.toDegrees((atan2(to.y, to.x) - atan2(from.y, from.x)).toDouble()).toFloat()
                    var angle = (orig.angle + turn + 540f).mod(360f) - 180f
                    if (abs(angle) < 4f) angle = 0f
                    val scale = to.getDistance() / from.getDistance().coerceAtLeast(r)
                    blocks.current = orig.copy(size = (orig.size * scale).coerceIn(0.03f, 0.25f), angle = angle)
                }
            }
            e.changes.forEach { it.consume() }
        }
        if (!moved) when (grab) {
            Grab.DELETE -> blocks.remove()
            Grab.COPY -> blocks.duplicate()
            Grab.EDIT -> onEdit()
            Grab.NONE -> onTap()
            else -> {}
        }
    }
}
