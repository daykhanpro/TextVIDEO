package com.beehepbe.textwideo

import android.graphics.*

enum class Anim(val title: String) { KARAOKE("Karaoke"), TYPE("Harpma-harp"), FADE("Ýuwaşjadan"), SLIDE("Süýşüp"), BOUNCE("Bökýän"), ZOOM("Ulalýan"), WAVE("Tolkun") }

data class Style(
    val text: String = "Salam dünýä!",
    val anim: Anim = Anim.KARAOKE,
    val highlight: Int = 0xFFE91E63.toInt(),
    val size: Float = 0.08f,
    val y: Float = 0.75f,
    val start: Long = 0,
    val end: Long = 5000,
    val x: Float = 0.5f,
    val color: Int = Color.WHITE,
    val outline: Boolean = false,
    val neon: Boolean = false,
    val keep: Boolean = false,
    val font: String? = null,
    val marks: List<Long>? = null, // her sözüň başlanýan wagty
    val angle: Float = 0f,
    val shadow: Boolean = true,
    val back: Int = 0, // tekstiň fony, 0 = ýok
    val align: Int = 1, // 0 = çepe, 1 = ortada, 2 = saga
    val spacing: Float = 1.35f, // setir aralygy (tekstiň ölçegine görä)
)

fun words(t: String) = t.split(Regex("\\s+")).filter { it.isNotEmpty() }

private val fonts = java.util.concurrent.ConcurrentHashMap<String, Typeface>()

private fun typeface(path: String?): Typeface = path?.let {
    fonts.getOrPut(it) {
        if (it.startsWith("sys:")) Typeface.create(it.drop(4), Typeface.BOLD)
        else Typeface.Builder(java.io.File(it)).build() ?: Typeface.DEFAULT_BOLD
    }
} ?: Typeface.DEFAULT_BOLD

// her kadrda gaýtadan hasaplamazlyk üçin; LruCache preview we eksport akymlary üçin howpsuz
private val wrapCache = android.util.LruCache<String, List<String>>(64)
private val edgeCache = android.util.LruCache<String, List<Int>>(128)

private fun wrap(text: String, p: Paint, max: Float): List<String> {
    val key = "${p.textSize}|$max|${System.identityHashCode(p.typeface)}|$text"
    return wrapCache.get(key) ?: breakLines(text, p, max).also { wrapCache.put(key, it) }
}

private fun breakLines(text: String, p: Paint, max: Float): List<String> =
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

// harplaryň çäkleri: emoji birnäçe Char bolsa-da bölünmeýär
private fun edges(line: String): List<Int> = edgeCache.get(line) ?: findEdges(line).also { edgeCache.put(line, it) }

private fun findEdges(line: String): List<Int> {
    val it = android.icu.text.BreakIterator.getCharacterInstance()
    it.setText(line)
    return generateSequence(it.first()) { _ -> it.next().takeIf { n -> n != android.icu.text.BreakIterator.DONE } }.toList()
}

fun drawOverlay(c: Canvas, w: Float, h: Float, s: Style, time: Long) {
    if (time < s.start || time > s.end || s.text.isBlank()) return
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = s.color
        textSize = minOf(w, h) * s.size
        typeface = typeface(s.font)
        if (s.neon) setShadowLayer(textSize / 3, 0f, 0f, s.highlight)
        else if (s.shadow) setShadowLayer(textSize / 10, 0f, textSize / 20, Color.BLACK)
    }
    val stroke = if (!s.outline) null else Paint(paint).apply {
        clearShadowLayer()
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = textSize / 8
        strokeJoin = Paint.Join.ROUND
    }
    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.highlight }
    val lines = wrap(s.text, paint, w * 0.9f)
    val total = lines.sumOf { it.length }
    if (total == 0) return
    val maxW = lines.maxOf { paint.measureText(it) }
    val passed = time - s.start
    val p = passed.toFloat() / (s.end - s.start).coerceAtLeast(1)
    if (s.anim == Anim.FADE) paint.alpha = (255 * (minOf(passed, s.end - time) / 600f).coerceIn(0f, 1f)).toInt()
    val rest = 1f - (passed / 700f).coerceIn(0f, 1f)
    val dx = if (s.anim == Anim.SLIDE) -w * rest * rest else 0f
    val pos = (p * total).coerceIn(0f, total - 0.001f)
    var shown = if (s.anim == Anim.TYPE) (p * 1.25f * total).toInt() else total
    val bounce = if (s.anim == Anim.BOUNCE) kotlin.math.abs(kotlin.math.sin(passed / 220f)) * paint.textSize * 0.5f else 0f
    val checkpoint = c.save()
    c.rotate(s.angle, w * s.x, h * s.y)
    if (s.anim == Anim.ZOOM) {
        val z = 0.2f + 0.8f * (passed / 600f).coerceIn(0f, 1f)
        c.scale(z, z, w * s.x, h * s.y)
    }
    if (s.back != 0) {
        val e = paint.textSize * 0.25f
        c.drawRoundRect(textBounds(w, h, s).apply { inset(-e, -e / 2) }, e, e,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.back })
    }
    val fm = paint.fontMetrics
    val lineH = paint.textSize * s.spacing
    var y = h * s.y - lineH * (lines.size - 1) / 2
    var first = 0
    var seen = 0
    val k = s.marks?.indexOfLast { it <= time } ?: -1
    for (line in lines) {
        val lw = paint.measureText(line)
        val x = when (s.align) {
            0 -> w * s.x - maxW / 2
            2 -> w * s.x + maxW / 2 - lw
            else -> w * s.x - lw / 2
        } + dx
        var at = pos - first // setirdäki okalýan harp
        var low = 0
        val inLine = words(line)
        if (s.marks != null) {
            at = -1f
            if (k >= 0 && k - seen in inLine.indices) {
                var from = 0
                for (j in 0..k - seen) from = line.indexOf(inLine[j], if (j == 0) 0 else from + inLine[j - 1].length)
                val len = inLine[k - seen].length
                val next = s.marks.getOrNull(k + 1) ?: s.end
                val dur = minOf(next - s.marks[k], len * 150L).coerceAtLeast(1)
                low = from
                at = from + ((time - s.marks[k]).toFloat() / dur).coerceIn(0f, 0.999f) * len
            }
        }
        if (s.marks != null && k >= seen + inLine.size) at = line.length.toFloat()
        seen += inLine.size
        val pad = paint.textSize * 0.08f
        fun box(from: Float, to: Float) =
            c.drawRoundRect(from - pad, y + fm.ascent, to + pad, y + fm.descent, pad * 3, pad * 3, bg)
        val cuts = edges(line)
        if (s.anim == Anim.KARAOKE && at >= 0 && at < line.length) {
            val i = cuts.last { it <= at.toInt() }
            val prev = maxOf(cuts.lastOrNull { it < i } ?: 0, low)
            val t = ((at - i) * 3).coerceAtMost(1f)
            fun left(n: Int) = x + paint.measureText(line, 0, n)
            fun width(n: Int) = paint.measureText(line, n, cuts.first { it > n })
            val l = left(prev) + (left(i) - left(prev)) * t
            val wd = width(prev) + (width(i) - width(prev)) * t
            box(if (s.keep) x else l, l + wd)
        } else if (s.anim == Anim.KARAOKE && s.keep && at >= line.length) {
            box(x, x + paint.measureText(line))
        }
        val n = cuts.last { it <= shown.coerceIn(0, line.length) }
        fun put(from: Int, to: Int, px: Float, py: Float) {
            stroke?.let { c.drawText(line, from, to, px, py, it) }
            c.drawText(line, from, to, px, py, paint)
            if (s.neon) c.drawText(line, from, to, px, py, paint)
        }
        if (s.anim == Anim.WAVE) {
            cuts.zipWithNext().forEachIndexed { k2, (from, to) ->
                if (to <= n) {
                    val dy = kotlin.math.sin(passed / 150f + k2 * 0.6f) * paint.textSize * 0.2f
                    put(from, to, x + paint.measureText(line, 0, from), y + dy)
                }
            }
        } else put(0, n, x, y - bounce)
        shown -= line.length
        first += line.length
        y += lineH
    }
    c.restoreToCount(checkpoint)
}

enum class Trans(val title: String) { NONE("Ýok"), FADE("Ýuwaş"), SLIDE("Süýşme"), ZOOM("Ulalma") }

// i-nji fotonyň başlanýan wagty we berlen wagtdaky fotonyň belgisi
fun photoStart(secs: List<Int>, i: Int) = secs.take(i).sum() * 1000L

fun photoAt(secs: List<Int>, time: Long): Int {
    var end = 0L
    secs.forEachIndexed { i, s -> end += s * 1000L; if (time < end) return i }
    return maxOf(0, secs.lastIndex)
}

fun drawSlides(c: Canvas, w: Float, h: Float, photos: List<Bitmap>, secs: List<Int>, time: Long, trans: Trans) {
    val i = photoAt(secs, time).coerceAtMost(photos.lastIndex)
    val t = if (i == 0 || trans == Trans.NONE) 1f else ((time - photoStart(secs, i)) / 600f).coerceIn(0f, 1f)
    fun put(b: Bitmap, alpha: Float = 1f, dx: Float = 0f, zoom: Float = 1f) {
        val k = minOf(w / b.width, h / b.height) * zoom
        val bw = b.width * k
        val bh = b.height * k
        val x = (w - bw) / 2 + dx
        val y = (h - bh) / 2
        val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { this.alpha = (alpha * 255).toInt() }
        c.drawBitmap(b, null, RectF(x, y, x + bw, y + bh), p)
    }
    c.drawColor(Color.BLACK)
    if (t < 1f) put(photos[i - 1], if (trans == Trans.FADE) 1f - t else 1f, if (trans == Trans.SLIDE) -w * t else 0f)
    put(photos[i],
        if (trans == Trans.FADE || trans == Trans.ZOOM) t else 1f,
        if (trans == Trans.SLIDE) w * (1 - t) else 0f,
        if (trans == Trans.ZOOM) 0.5f + 0.5f * t else 1f)
}

// tekstiň ekrandaky tutýan ýeri (çarçuwa üçin)
fun textBounds(w: Float, h: Float, s: Style): RectF {
    val p = Paint().apply { textSize = minOf(w, h) * s.size; typeface = typeface(s.font) }
    val lines = wrap(s.text, p, w * 0.9f)
    val half = (lines.maxOfOrNull { p.measureText(it) } ?: 0f) / 2
    val lineH = p.textSize * s.spacing
    val extra = lineH * (lines.size - 1).coerceAtLeast(0)
    val first = h * s.y - extra / 2
    return RectF(w * s.x - half, first + p.fontMetrics.ascent, w * s.x + half, first + extra + p.fontMetrics.descent)
}
