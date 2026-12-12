package com.beehepbe.textwideo

import android.graphics.*

enum class Anim(val title: String) { KARAOKE("Karaoke"), TYPE("Harpma-harp"), FADE("Ýuwaşjadan"), SLIDE("Süýşüp") }

data class Style(
    val text: String = "Salam dünýä!",
    val anim: Anim = Anim.KARAOKE,
    val highlight: Int = 0xFFE91E63.toInt(),
    val size: Float = 0.08f,
    val y: Float = 0.75f,
    val start: Long = 0,
    val end: Long = 5000,
)

private fun wrap(text: String, p: Paint, max: Float): List<String> =
    text.split("\n").flatMap { para ->
        val lines = mutableListOf<String>()
        var rest = para.trim()
        while (rest.isNotEmpty()) {
            var n = p.breakText(rest, true, max, null).coerceAtLeast(1)
            if (n < rest.length) rest.lastIndexOf(' ', n).let { if (it > 0) n = it }
            lines += rest.take(n).trim()
            rest = rest.drop(n).trim()
        }
        lines
    }

fun drawOverlay(c: Canvas, w: Float, h: Float, s: Style, time: Long) {
    if (time < s.start || time > s.end || s.text.isBlank()) return
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = minOf(w, h) * s.size
        typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(textSize / 10, 0f, textSize / 20, Color.BLACK)
    }
    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.highlight }
    val lines = wrap(s.text, paint, w * 0.9f)
    val total = lines.sumOf { it.length }
    if (total == 0) return
    val passed = time - s.start
    val p = passed.toFloat() / (s.end - s.start).coerceAtLeast(1)
    if (s.anim == Anim.FADE) paint.alpha = (255 * (minOf(passed, s.end - time) / 600f).coerceIn(0f, 1f)).toInt()
    val rest = 1f - (passed / 700f).coerceIn(0f, 1f)
    val dx = if (s.anim == Anim.SLIDE) -w * rest * rest else 0f
    val pos = (p * total).coerceIn(0f, total - 0.001f)
    var shown = if (s.anim == Anim.TYPE) (p * 1.25f * total).toInt() else total
    val fm = paint.fontMetrics
    val lineH = paint.textSize * 1.35f
    var y = h * s.y - lineH * (lines.size - 1) / 2
    var first = 0
    for (line in lines) {
        val x = (w - paint.measureText(line)) / 2 + dx
        val i = pos.toInt() - first
        if (s.anim == Anim.KARAOKE && i in line.indices) {
            val prev = maxOf(i - 1, 0)
            val t = ((pos - pos.toInt()) * 3).coerceAtMost(1f)
            fun left(n: Int) = x + paint.measureText(line, 0, n)
            fun width(n: Int) = paint.measureText(line, n, n + 1)
            val l = left(prev) + (left(i) - left(prev)) * t
            val wd = width(prev) + (width(i) - width(prev)) * t
            val pad = paint.textSize * 0.08f
            c.drawRoundRect(l - pad, y + fm.ascent, l + wd + pad, y + fm.descent, pad * 3, pad * 3, bg)
        }
        val n = shown.coerceIn(0, line.length)
        c.drawText(line, 0, n, x, y, paint)
        shown -= line.length
        first += line.length
        y += lineH
    }
}
