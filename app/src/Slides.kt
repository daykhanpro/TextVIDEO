package com.beehepbe.textwideo

import android.graphics.*
import android.util.LruCache
import kotlin.math.abs
import kotlin.math.roundToLong

enum class Trans(val title: String) {
    NONE("Ýok"), FADE("Ýuwaş"), SLIDE("Süýşme"), UP("Ýokaryk"), WIPE("Süpürme"),
    ZOOM("Ulalma"), ROTATE("Aýlanma"), BLACK("Garadan")
}

enum class Back(val title: String) { BLACK("Gara zolak"), BLUR("Bulaşyk fon"), FILL("Ekrany doldur") }

// bir suratyň sazlamasy; trans = null bolsa umumy geçiş ulanylýar
data class Look(
    val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f, val turn: Int = 0, val angle: Float = 0f,
    val back: Back = Back.BLACK, val trans: Trans? = null, val transSec: Float? = null,
    val motion: Motion = Motion.NONE, val motionPower: Float = 1f,
    val tone: Tone = Tone.NONE, val bright: Float = 0f, val contrast: Float = 1f, val sat: Float = 1f,
)

fun Options.look(i: Int) = looks.getOrElse(i) { Look() }
fun Options.looksFor(n: Int) = List(n) { look(it) }
fun Options.withLook(i: Int, l: Look) = copy(looks = looksFor(secs.size).mapIndexed { x, old -> if (x == i) l else old })
fun Options.transOf(i: Int) = look(i).trans ?: trans
fun Options.transSecOf(i: Int) = look(i).transSec ?: transSec

const val MIN_SEC = 0.5f
fun Float.ms() = (this * 1000).roundToLong()
fun List<Float>.totalMs() = sumOf { it.ms() }
fun secText(s: Float) = if (s % 1f == 0f) s.toInt().toString() else s.toString()

// gysga suratda geçiş hem gysgalýar
fun transMs(o: Options, i: Int) =
    if (o.transOf(i) == Trans.NONE) 0L else minOf(o.transSecOf(i).ms(), o.secs[i].ms() * 6 / 10)

fun photoStart(secs: List<Float>, i: Int) = secs.take(i).totalMs()

// geçiş gutarandan soň surat doly görünýän pursat
fun photoShown(o: Options, i: Int) = photoStart(o.secs, i) + if (i > 0) transMs(o, i) else 0L

// i-nji suratyn oz wagtyndaky ilerlemesi: 0 (basy) .. 1 (ahyry)
fun progressOf(o: Options, i: Int, time: Long): Float {
    val d = o.secs.getOrElse(i) { 0f }.ms()
    return if (d <= 0L) 0f else ((time - photoStart(o.secs, i)) / d.toFloat()).coerceIn(0f, 1f)
}

// kadr bir suratyn hereketsiz gorunusi bolsa, onun indeksi (eksportda gaytadan cyzylmaz); hereket ya-da gecis bolsa -1
fun staticSlide(o: Options, count: Int, time: Long): Int {
    val i = photoAt(o.secs, time).coerceAtMost(count - 1)
    if (o.look(i).motion != Motion.NONE) return -1
    if (i > 0 && o.transOf(i) != Trans.NONE && time - photoStart(o.secs, i) < transMs(o, i)) return -1
    return i
}

fun photoAt(secs: List<Float>, time: Long): Int {
    var end = 0L
    secs.forEachIndexed { i, s -> end += s.ms(); if (time < end) return i }
    return maxOf(0, secs.lastIndex)
}

private val blurCache = LruCache<Bitmap, Bitmap>(40)

// ilki kiçeldip, soň goňşy nokatlary garyşdyryp bulaşdyrylýar
private fun blurred(b: Bitmap): Bitmap = blurCache.get(b) ?: run {
    var s = b
    while (maxOf(s.width, s.height) > 64)
        s = Bitmap.createScaledBitmap(s, maxOf(1, s.width / 2), maxOf(1, s.height / 2), true)
    val w = s.width
    val h = s.height
    var px = IntArray(w * h).also { s.getPixels(it, 0, w, 0, 0, w, h) }
    repeat(3) {
        px = IntArray(w * h) { n ->
            var r = 0; var g = 0; var bl = 0; var count = 0
            for (dy in -2..2) for (dx in -2..2) {
                val c = px[(n / w + dy).coerceIn(0, h - 1) * w + (n % w + dx).coerceIn(0, w - 1)]
                r += Color.red(c); g += Color.green(c); bl += Color.blue(c); count++
            }
            Color.rgb(r / count, g / count, bl / count)
        }
    }
    val small = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    Bitmap.createScaledBitmap(small, w * 4, h * 4, true).also { blurCache.put(b, it) }
}

// bir suratyň kadry: fon we surat
private fun page(c: Canvas, w: Float, h: Float, b: Bitmap, l: Look, progress: Float) {
    val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    p.colorFilter = l.colorFilter()
    val (zm, dx, dy) = l.motionAt(progress)
    c.save()
    c.clipRect(0f, 0f, w, h)
    if (l.back == Back.BLUR) {
        val s = blurred(b)
        val k = maxOf(w / s.width, h / s.height)
        c.drawBitmap(s, null, RectF((w - s.width * k) / 2, (h - s.height * k) / 2, (w + s.width * k) / 2, (h + s.height * k) / 2), p)
        c.drawRect(0f, 0f, w, h, Paint().apply { color = 0x66000000 })
    }
    val side = l.turn % 2 != 0
    val bw = (if (side) b.height else b.width).toFloat()
    val bh = (if (side) b.width else b.height).toFloat()
    val k = (if (l.back == Back.FILL) maxOf(w / bw, h / bh) else minOf(w / bw, h / bh)) * l.zoom * zm
    c.translate(w / 2 + (l.x + dx) * w, h / 2 + (l.y + dy) * h)
    // kiçijik gyşarma hasaba alynmaýar
    c.rotate(l.turn * 90f + if (abs(l.angle) < 4f) 0f else l.angle)
    c.scale(k, k)
    c.drawBitmap(b, -b.width / 2f, -b.height / 2f, p)
    c.restore()
}

fun drawSlides(c: Canvas, w: Float, h: Float, photos: List<Bitmap>, o: Options, time: Long) {
    val i = photoAt(o.secs, time).coerceAtMost(photos.lastIndex)
    val dur = if (i == 0) 0L else transMs(o, i)
    val t = if (dur <= 0L) 1f else ((time - photoStart(o.secs, i)) / dur.toFloat()).coerceIn(0f, 1f)

    // add: iki suratyň ýagtylygy goşulýar, ortada ekran garalmaýar
    fun show(n: Int, alpha: Float = 1f, add: Boolean = false) {
        val count = if (alpha < 1f || add) c.saveLayer(0f, 0f, w, h, Paint().apply {
            this.alpha = (alpha * 255 + 0.5f).toInt()
            if (add) xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }) else c.save()
        page(c, w, h, photos[n], o.look(n), progressOf(o, n, time))
        c.restoreToCount(count)
    }
    fun moved(change: () -> Unit, draw: () -> Unit) {
        c.save(); change(); draw(); c.restore()
    }

    c.drawColor(Color.BLACK)
    if (t >= 1f) { show(i); return }
    when (o.transOf(i)) {
        Trans.NONE -> show(i)
        Trans.FADE -> { show(i - 1, 1f - t); show(i, t, true) }
        Trans.SLIDE -> {
            moved({ c.translate(-w * t, 0f) }) { show(i - 1) }
            moved({ c.translate(w * (1 - t), 0f) }) { show(i) }
        }
        Trans.UP -> {
            moved({ c.translate(0f, -h * t) }) { show(i - 1) }
            moved({ c.translate(0f, h * (1 - t)) }) { show(i) }
        }
        Trans.WIPE -> {
            show(i - 1)
            moved({ c.clipRect(0f, 0f, w * t, h) }) { c.drawColor(Color.BLACK); show(i) }
        }
        Trans.ZOOM -> {
            show(i - 1, 1f - t)
            moved({ c.scale(0.5f + 0.5f * t, 0.5f + 0.5f * t, w / 2, h / 2) }) { show(i, t) }
        }
        Trans.ROTATE -> {
            show(i - 1, 1f - t)
            moved({
                c.rotate(-90f * (1 - t), w / 2, h / 2)
                c.scale(0.3f + 0.7f * t, 0.3f + 0.7f * t, w / 2, h / 2)
            }) { show(i, t) }
        }
        Trans.BLACK -> if (t < 0.5f) show(i - 1, 1f - 2 * t) else show(i, 2 * t - 1)
    }
}

// wideonyn basynda/ahyrynda garadan acylmak/garalmak: 0 = acyk, 1 = doly gara
const val EDGE_FADE_MS = 700f

fun edgeFade(o: Options, duration: Long, time: Long): Float {
    var a = 0f
    if (o.edgeIn) a = maxOf(a, 1f - time / EDGE_FADE_MS)
    if (o.edgeOut) a = maxOf(a, 1f - (duration - time) / EDGE_FADE_MS)
    return a.coerceIn(0f, 1f)
}

fun drawEdgeFade(c: Canvas, w: Float, h: Float, a: Float) {
    if (a <= 0f) return
    c.drawRect(0f, 0f, w, h, Paint().apply { color = Color.BLACK; alpha = (a * 255 + 0.5f).toInt() })
}
