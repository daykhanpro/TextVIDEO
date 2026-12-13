package com.beehepbe.textwideo

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Drag { SCRUB, SELECT, START, END, MOVE }

private const val MAX_ROWS = 8

// hatarlar köp bolsa, tekst meýdany ulalman, hatarlar inçelýär (iň köp 128dp)
private fun rowHeight(shown: Int) = minOf(32f, 128f / shown)

// wagty üst-üste düşmeýän tekstler bir hatarda yzly-yzyna durýar; üst-üste düşenler aşak geçýär
private fun trackRows(list: List<Style>): IntArray {
    val rows = IntArray(list.size) { -1 }
    val ends = mutableListOf<Long>()
    list.indices.filter { list[it].text.isNotBlank() }.sortedBy { list[it].start }.forEach { i ->
        var r = ends.indexOfFirst { it <= list[i].start }
        if (r < 0) { ends += 0L; r = ends.lastIndex }
        ends[r] = list[i].end
        rows[i] = r
    }
    return rows
}

private class Plan(val rows: IntArray, val shown: Int, val first: Int)

private fun makePlan(list: List<Style>, selected: Int): Plan {
    val rows = trackRows(list)
    val shown = ((rows.maxOrNull() ?: -1) + 1).coerceIn(1, MAX_ROWS)
    val first = (maxOf(rows.getOrElse(selected) { 0 }, 0) - shown + 1).coerceAtLeast(0)
    return Plan(rows, shown, first)
}

// ak çyzyk ortada durýar, zolak süýşýär; iki barmak bilen ulaldylýar
// ulaldylan ölçeg panel ýapylyp açylanda hem saklanýar
private var savedPps by mutableStateOf<Float?>(null)

// aýdymlaryň (we ses ýazgynyň) wagt çyzygyndaky zolagy; basylsa saýlanýar (-1 = ýazgy)
@Composable
fun SoundLane(o: Options, time: Long, duration: Long, selected: Int, select: (Int) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pps = savedPps ?: (60 * androidx.compose.ui.platform.LocalDensity.current.density)
    val peaks = o.tracks.map { t ->
        var p by remember(t.uri) { mutableStateOf<List<Float>>(emptyList()) }
        LaunchedEffect(t.uri) { p = waveform(ctx, t.uri, t.len) ?: emptyList() }
        p
    }
    // her bölek: (haýsy aýdym, başy, soňy)
    val parts = mutableListOf<Triple<Int, Long, Long>>()
    var at = 0L
    var n = 0
    while (o.tracks.any { it.span > 100 } && at < duration) {
        val i = n++ % o.tracks.size
        if (o.tracks[i].span <= 100) continue
        val end = minOf(duration, at + o.tracks[i].span)
        parts += Triple(i, at, end); at = end
    }
    val ink = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE } }
    fun lane(voice: Boolean) = if (voice) listOfNotNull(o.voice?.let { Triple(-1, 0L, minOf(duration, it.span)) }) else parts
    listOf(false, true).forEach { voice ->
        val list = lane(voice)
        if (list.isNotEmpty()) Canvas(Modifier.fillMaxWidth().height(if (voice) 26.dp else 40.dp)
            .pointerInput(list, time, pps) {
                detectTapGestures { p ->
                    val t = time + ((p.x - size.width / 2f) * 1000 / pps).toLong()
                    list.firstOrNull { t >= it.second && t < it.third }?.let { select(it.first) }
                }
            }) {
            fun px(t: Long) = size.width / 2f + (t - time) * pps / 1000
            ink.textSize = 13.dp.toPx()
            val round = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx())
            list.forEach { (i, from, to) ->
                val x = px(from)
                val w = px(to) - x
                drawRoundRect(if (voice) Color(0xFFD9666A) else Color(0xFF9B74C4), Offset(x, 1.dp.toPx()), Size(w, size.height - 2.dp.toPx()), round)
                val track = if (i >= 0) o.tracks[i] else null
                val wave = if (i >= 0) peaks.getOrNull(i).orEmpty() else emptyList()
                if (track != null && wave.isNotEmpty() && track.len > 0) {
                    var bx = maxOf(x, 0f)
                    while (bx < minOf(x + w, size.width)) {
                        val ms = track.start + ((bx - x) * 1000 / pps).toLong()
                        val h = wave[(ms * wave.size / track.len).toInt().coerceIn(0, wave.lastIndex)] * size.height * 0.6f
                        drawRect(Color(0x66FFFFFF), Offset(bx, size.height - h - 2.dp.toPx()), Size(2.dp.toPx(), h))
                        bx += 5.dp.toPx()
                    }
                }
                drawContext.canvas.save()
                drawContext.canvas.clipRect(x, 0f, x + w, size.height)
                drawContext.canvas.nativeCanvas.drawText(track?.name ?: "01", maxOf(x, 0f) + 8.dp.toPx(), 16.dp.toPx(), ink)
                drawContext.canvas.restore()
                if (i == selected) drawRoundRect(Color.White, Offset(x, 1.dp.toPx()), Size(w, size.height - 2.dp.toPx()), round,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
            }
        }
    }
}

@Composable
fun Timeline(
    media: Media, from: Long, blocks: Blocks, duration: Long, time: () -> Long,
    enabled: Boolean, pause: () -> Unit, seek: (Long) -> Unit, onAdd: (() -> Unit)? = null,
    secs: List<Float> = emptyList(), onPhoto: (Int) -> Unit = {}, onResize: (Int, Float) -> Unit = { _, _ -> },
    playing: Boolean = false,
    recorded: Long = 0,
    onMove: (Int, Int) -> Unit = { _, _ -> },
) {
    // barmak goýberilenden soň inersiýa bilen süýşmek
    val scope = rememberCoroutineScope()
    val fling = remember { arrayOfNulls<Job>(1) }
    LaunchedEffect(playing) { if (playing) fling[0]?.cancel() }
    val moveNow by rememberUpdatedState(onMove)
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    // süýrelýän surat: (nireden, nirä)
    var lift by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val length = duration.coerceAtLeast(1)
    var pps by remember { mutableFloatStateOf(savedPps ?: (60 * density)) } // 1 sekuntda piksel

    // wideonyň kiçi kadrlary
    val count = (length / 1000).toInt().coerceIn(1, 40)
    val frames = remember(media, from, length) { mutableStateListOf<Bitmap>() }
    LaunchedEffect(frames) {
        if (media.photos != null) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, media.uri)
                for (i in 0 until count) {
                    ensureActive()
                    val f = r.getScaledFrameAtTime((from + length * i / count) * 1000,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160) ?: continue
                    withContext(Dispatchers.Main) { frames.add(f) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // kadr alynmasa zolak boş galýar
            } finally {
                r.release()
            }
        }
    }

    val layout = makePlan(blocks.list, blocks.index)
    val addNow by rememberUpdatedState(onAdd)
    val photoTap by rememberUpdatedState(onPhoto)
    val resizeNow by rememberUpdatedState(onResize)
    // süýrelýän gyra: (surat, täze sekunt); barmak göterilende ýazylýar
    var resize by remember { mutableStateOf<Pair<Int, Float>?>(null) }
    Canvas(Modifier.fillMaxWidth().height((88 + layout.shown * rowHeight(layout.shown)).dp).pointerInput(length, enabled, secs) {
        if (!enabled) return@pointerInput
        val textTop = 70.dp.toPx()
        val near = 20.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown()
            val stopped = fling[0]?.isActive == true // diňe togtatmak üçin basylan
            fling[0]?.cancel()
            val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
            val now = time()
            val at = down.position
            fun px(t: Long) = size.width / 2f + (t - now) * pps / 1000
            // wideo zolagynyň başyndaky "+" düwmesi
            val tile = 48.dp.toPx()
            val plusLeft = 16.dp.toPx() // "+" çepde durýar
            val addTap = addNow != null && at.y in 18.dp.toPx()..(18.dp.toPx() + tile) && at.x in plusLeft..(plusLeft + tile)
            val plan = makePlan(blocks.list, blocks.index)
            val rowH = rowHeight(plan.shown).dp.toPx()
            val line = if (at.y >= textTop) ((at.y - textTop) / rowH).toInt() + plan.first else -1
            var hitIdx = -1
            var grab = Drag.SCRUB
            if (line >= 0) {
                val cur = blocks.list.getOrNull(blocks.index)
                // saýlanan tekstiň gyrasyny tutmak
                if (blocks.selected && cur != null && plan.rows.getOrElse(blocks.index) { -1 } == line) {
                    val a = px(cur.start)
                    val z = px(cur.end)
                    if (abs(at.x - z) < near && abs(at.x - z) <= abs(at.x - a)) grab = Drag.END
                    else if (abs(at.x - a) < near) grab = Drag.START
                    else if (at.x in a..z) grab = Drag.MOVE
                    if (grab != Drag.SCRUB) hitIdx = blocks.index
                }
                // başga tekste basylsa, ol saýlanýar
                if (hitIdx < 0) {
                    val i = blocks.list.indices.lastOrNull {
                        plan.rows.getOrElse(it) { -1 } == line && at.x in px(blocks.list[it].start)..px(blocks.list[it].end)
                    }
                    if (i != null) { hitIdx = i; grab = Drag.SELECT }
                }
            }
            val hit = blocks.list.getOrNull(hitIdx)
            // suratyň sag gyrasy tutuldymy
            resize = null
            val edge = if (media.photos != null && at.y in 18.dp.toPx()..66.dp.toPx())
                secs.indices.minByOrNull { abs(at.x - px(photoStart(secs, it + 1))) }
                    ?.takeIf { abs(at.x - px(photoStart(secs, it + 1))) < 16.dp.toPx() }
            else null
            var moved = false
            var pinch = false
            var total = 0f
            var up = false
            // suratyň üstünde basyp saklansa, ony süýräp ýerini çalşyp bolýar
            val pressedAt = now + ((at.x - size.width / 2f) * 1000 / pps).toLong()
            if (media.photos != null && secs.size > 1 && edge == null &&
                at.y in 18.dp.toPx()..66.dp.toPx() && pressedAt >= 0 && pressedAt < length) {
                val held = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val e = awaitPointerEvent()
                        val down1 = e.changes.filter { it.pressed }
                        if (down1.isEmpty()) { up = true; break }
                        if (down1.size > 1) break
                        val d = down1[0].position - at
                        if (abs(d.x) > viewConfiguration.touchSlop || abs(d.y) > viewConfiguration.touchSlop) {
                            total = d.x
                            break
                        }
                    }
                } == null
                if (held) {
                    val source = photoAt(secs, pressedAt)
                    var target = source
                    pause()
                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    lift = source to target
                    try {
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull { it.id == down.id } ?: break
                            e.changes.forEach { it.consume() }
                            if (!c.pressed) { if (target != source) moveNow(source, target); break }
                            val t = now + ((c.position.x - size.width / 2f) * 1000 / pps).toLong()
                            target = photoAt(secs, t.coerceIn(0L, length - 1))
                            lift = source to target
                        }
                    } finally { lift = null }
                    up = true
                    moved = true
                }
            }
            while (!up) {
                val e = awaitPointerEvent()
                val pressed = e.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size > 1) {
                    pinch = true
                    resize = null
                    pps = (pps * e.calculateZoom()).coerceIn(10 * density, 200 * density)
                    savedPps = pps
                } else if (!pinch) {
                    total += pressed[0].positionChange().x
                    tracker.addPosition(pressed[0].uptimeMillis, pressed[0].position)
                    if (!moved && abs(total) < viewConfiguration.touchSlop) continue
                    if (!moved) pause()
                    moved = true
                    val delta = (total * 1000 / pps).toLong()
                    if (edge != null) {
                        resize = edge to (((secs[edge] + total / pps) * 2).roundToInt() / 2f).coerceAtLeast(MIN_SEC)
                    } else if (grab == Drag.SCRUB || grab == Drag.SELECT) {
                        seek((now - delta).coerceIn(0L, maxOf(0L, length - 1)))
                    } else if (hit != null) {
                        var start = hit.start
                        var end = hit.end
                        var marks = hit.marks // gyrasy süýşürilse, sözme-söz sazlama saklanýar
                        if (grab == Drag.START) start = (hit.start + delta).coerceIn(0L, maxOf(0L, hit.end - 300))
                        if (grab == Drag.END) end = (hit.end + delta).coerceIn(minOf(length, hit.start + 300), length)
                        if (grab == Drag.MOVE) {
                            val d = delta.coerceIn(-hit.start, maxOf(-hit.start, length - hit.end))
                            start += d
                            end += d
                            marks = hit.marks?.map { it + d }
                        }
                        blocks.current = hit.copy(start = start, end = end, marks = marks)
                    }
                }
                e.changes.forEach { it.consume() }
            }
            resize?.let { (i, n) -> resizeNow(i, n) }
            resize = null
            if (moved && !pinch && !up && edge == null && (grab == Drag.SCRUB || grab == Drag.SELECT)) {
                val speed = tracker.calculateVelocity().x
                if (abs(speed) > 300 * density) {
                    val from0 = time()
                    val zoom = pps
                    fling[0] = scope.launch {
                        AnimationState(0f, speed).animateDecay(exponentialDecay()) {
                            val t = from0 - (value * 1000 / zoom).toLong()
                            seek(t.coerceIn(0L, maxOf(0L, length - 1)))
                            if (t <= 0 || t >= length - 1) cancelAnimation()
                        }
                    }
                }
            }
            if (!moved && !pinch && !stopped) {
                val tapped = now + ((at.x - size.width / 2f) * 1000 / pps).toLong()
                if (addTap) addNow?.invoke()
                else if (media.photos != null && at.y in 18.dp.toPx()..66.dp.toPx() && tapped >= 0 && tapped < length)
                    photoTap(photoAt(secs, tapped))
                else if (grab == Drag.SCRUB) blocks.selected = false // boş ýere basylsa saýlaw aýrylýar
                else if (grab == Drag.SELECT && hit != null) {
                    blocks.select(hitIdx)
                    if (now !in hit.start..hit.end) seek(hit.start) // tekst ekranda görünsin
                }
            }
        }
    }) {
        val now = time()
        val mid = size.width / 2
        fun px(t: Long) = mid + (t - now) * pps / 1000
        val canvas = drawContext.canvas.nativeCanvas
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFAAAAAA.toInt(); textSize = 11.dp.toPx() }

        // sekunt belgileri
        val step = listOf(1, 2, 5, 10, 30, 60).firstOrNull { it * pps >= 56.dp.toPx() } ?: 60
        var sec = maxOf(0L, (now - (mid * 1000 / pps).toLong()) / 1000 / step - 1) * step
        while (sec * 1000L <= length && px(sec * 1000L) < size.width) {
            canvas.drawText("%02d:%02d".format(sec / 60, sec % 60), px(sec * 1000L), size.height - 4.dp.toPx(), ink)
            sec += step
        }

        // wideo zolagy
        val top = 18.dp.toPx()
        val tile = 48.dp.toPx()
        val begin = px(0)
        // süýrelýän wagtynda täze uzynlyk görkezilýär
        val shown = resize?.let { (i, n) -> secs.mapIndexed { x, v -> if (x == i) n else v } } ?: secs
        val end = if (media.photos != null) px(shown.totalMs()) else px(length)
        drawRect(Color(0xFF333333), Offset(begin, top), Size(end - begin, tile))
        canvas.save()
        canvas.clipRect(maxOf(0f, begin), top, minOf(size.width, end), top + tile)
        fun frame(b: Bitmap, x: Float) {
            val side = minOf(b.width, b.height)
            val left = (b.width - side) / 2
            val up = (b.height - side) / 2
            canvas.drawBitmap(b, Rect(left, up, left + side, up + side), RectF(x, top, x + tile, top + tile), null)
        }
        val photos = media.photos
        if (photos != null) photos.forEachIndexed { i, b ->
            // her foto öz wagtyna görä ýer tutýar
            val a = px(photoStart(shown, i))
            val z = a + shown.getOrElse(i) { 3f } * pps
            if (z > 0 && a < size.width) {
                canvas.save()
                canvas.clipRect(a, top, z, top + tile)
                var x = a + tile * maxOf(0, (-a / tile).toInt())
                while (x < minOf(size.width, z)) { if (x + tile > 0) frame(b, x); x += tile }
                canvas.restore()
                drawLine(Color.White, Offset(z, top), Offset(z, top + tile), 2.dp.toPx())
            }
        } else {
            var x = begin + tile * maxOf(0, ((-begin) / tile).toInt())
            while (x < minOf(size.width, end)) {
                val t = ((x - begin + tile / 2) * 1000 / pps).toLong().coerceIn(0L, length - 1)
                frames.getOrNull((t * count / length).toInt().coerceAtMost(frames.lastIndex))?.let { frame(it, x) }
                x += tile
            }
        }
        canvas.restore()

        // süýräp bolýan gyralar we täze wagt
        if (photos != null) shown.indices.forEach { i ->
            val x = px(photoStart(shown, i + 1))
            val on = resize?.first == i
            drawRoundRect(if (on) Color(0xFFFFEB3B) else Color.White, Offset(x - 4.dp.toPx(), top + 10.dp.toPx()),
                Size(8.dp.toPx(), tile - 20.dp.toPx()), CornerRadius(4.dp.toPx()))
            if (on) canvas.drawText("${secText(shown[i])} s", x - 10.dp.toPx(), top + tile + 4.dp.toPx(),
                Paint(ink).apply { color = 0xFFFFEB3B.toInt(); textSize = 14.dp.toPx() })
        }

        // süýrelýän surat we onuň täze ýeri
        lift?.let { (a, b) ->
            if (photos != null && a in secs.indices && b in secs.indices) {
                val left = px(photoStart(secs, a))
                drawRect(Color(0xFFFFEB3B), Offset(left, top), Size(px(photoStart(secs, a + 1)) - left, tile),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
                if (a != b) {
                    val x = px(photoStart(secs, if (b > a) b + 1 else b))
                    drawLine(Color(0xFF00E5FF), Offset(x, top - 4.dp.toPx()), Offset(x, top + tile + 4.dp.toPx()), 4.dp.toPx())
                }
            }
        }

        // ýazylan bölek gyzyl
        if (recorded > 0) drawRect(Color(0x99E53946), Offset(begin, top), Size(px(recorded) - begin, tile))

        // klipiň daşyndaky ak çarçuwa
        drawRect(Color.White, Offset(begin, top), Size(end - begin, tile),
            style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))

        // "+" : täze surat goşmak
        if (onAdd != null) {
            val left = 16.dp.toPx()
            drawCircle(Color(0xFFFF4D6A), tile / 2, Offset(left + tile / 2, top + tile / 2))
            val cx = left + tile / 2
            val cy = top + tile / 2
            val arm = 9.dp.toPx()
            drawLine(Color.White, Offset(cx - arm, cy), Offset(cx + arm, cy), 3.dp.toPx(), StrokeCap.Round)
            drawLine(Color.White, Offset(cx, cy - arm), Offset(cx, cy + arm), 3.dp.toPx(), StrokeCap.Round)
        }

        // tekst hatarlary
        val round = CornerRadius(6.dp.toPx())
        ink.color = -1
        val rh = rowHeight(layout.shown).dp.toPx()
        val bar = rh - 4.dp.toPx()
        ink.textSize = minOf(13.dp.toPx(), bar * 0.46f)
        for (i in blocks.list.indices) {
            val s = blocks.list[i]
            if (s.text.isBlank()) continue
            val line = layout.rows.getOrElse(i) { -1 } - layout.first
            if (line !in 0 until layout.shown) continue
            val y = 70.dp.toPx() + line * rh
            val a = px(s.start)
            val z = px(s.end)
            val selected = blocks.selected && i == blocks.index
            drawRoundRect(if (selected) Color(0xFF82B374) else Color(0xFF4E6B46), Offset(a, y), Size(z - a, bar), round)
            canvas.save()
            canvas.clipRect(a, y, z, y + bar)
            canvas.drawText(s.text.replace('\n', ' '), maxOf(a, 0f) + 10.dp.toPx(), y + bar * 0.68f, ink)
            canvas.restore()
            if (selected) listOf(a, z).forEach {
                drawRoundRect(Color.White, Offset(it - 6.dp.toPx(), y), Size(12.dp.toPx(), bar), round)
            }
        }

        drawLine(Color.White, Offset(mid, 0f), Offset(mid, size.height), 2.dp.toPx())
    }
}
