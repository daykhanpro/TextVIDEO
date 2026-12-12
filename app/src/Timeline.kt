package com.beehepbe.textwideo

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlin.math.abs

private enum class Drag { SCRUB, SELECT, START, END, MOVE }

private const val ROWS = 3

// ak çyzyk ortada durýar, zolak süýşýär; iki barmak bilen ulaldylýar
@Composable
fun Timeline(
    media: Media, from: Long, blocks: Blocks, duration: Long, time: () -> Long,
    enabled: Boolean, pause: () -> Unit, seek: (Long) -> Unit,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val length = duration.coerceAtLeast(1)
    var pps by remember { mutableFloatStateOf(60 * density) } // 1 sekuntda piksel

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

    Canvas(Modifier.fillMaxWidth().height((70 + ROWS * 32).dp).pointerInput(length, enabled) {
        if (!enabled) return@pointerInput
        val textTop = 70.dp.toPx()
        val rowH = 32.dp.toPx()
        val near = 20.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown()
            val now = time()
            val at = down.position
            fun px(t: Long) = size.width / 2f + (t - now) * pps / 1000
            val first = (blocks.index - ROWS + 1).coerceAtLeast(0)
            val row = if (at.y >= textTop) ((at.y - textTop) / rowH).toInt() + first else -1
            val hit = blocks.list.getOrNull(row)?.takeIf { it.text.isNotBlank() }
            var grab = Drag.SCRUB
            if (hit != null) {
                val a = px(hit.start)
                val z = px(hit.end)
                if (row != blocks.index) {
                    if (at.x in a..z) grab = Drag.SELECT
                } else if (abs(at.x - z) < near && abs(at.x - z) <= abs(at.x - a)) grab = Drag.END
                else if (abs(at.x - a) < near) grab = Drag.START
                else if (at.x in a..z) grab = Drag.MOVE
            }
            var moved = false
            var pinch = false
            var total = 0f
            while (true) {
                val e = awaitPointerEvent()
                val pressed = e.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size > 1) {
                    pinch = true
                    pps = (pps * e.calculateZoom()).coerceIn(10 * density, 200 * density)
                } else if (!pinch) {
                    total += pressed[0].positionChange().x
                    if (!moved && abs(total) < viewConfiguration.touchSlop) continue
                    if (!moved) pause()
                    moved = true
                    val delta = (total * 1000 / pps).toLong()
                    if (grab == Drag.SCRUB || grab == Drag.SELECT) {
                        seek((now - delta).coerceIn(0L, maxOf(0L, length - 1)))
                    } else if (hit != null) {
                        var start = hit.start
                        var end = hit.end
                        var marks: List<Long>? = null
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
            if (!moved && !pinch && grab == Drag.SELECT) blocks.index = row
        }
    }) {
        val now = time()
        val mid = size.width / 2
        fun px(t: Long) = mid + (t - now) * pps / 1000
        val canvas = drawContext.canvas.nativeCanvas
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFAAAAAA.toInt(); textSize = 11.dp.toPx() }

        // sekunt belgileri
        val step = listOf(1, 2, 5, 10, 30, 60).firstOrNull { it * pps >= 56.dp.toPx() } ?: 60
        var sec = 0
        while (sec * 1000L <= length) {
            val x = px(sec * 1000L)
            if (x > -60.dp.toPx() && x < size.width) canvas.drawText("%02d:%02d".format(sec / 60, sec % 60), x, 12.dp.toPx(), ink)
            sec += step
        }

        // wideo zolagy
        val top = 18.dp.toPx()
        val tile = 48.dp.toPx()
        val begin = px(0)
        val end = px(length)
        drawRect(Color(0xFF333333), Offset(begin, top), Size(end - begin, tile))
        canvas.save()
        canvas.clipRect(maxOf(0f, begin), top, minOf(size.width, end), top + tile)
        var x = begin + tile * maxOf(0, ((-begin) / tile).toInt())
        while (x < minOf(size.width, end)) {
            val t = ((x - begin + tile / 2) * 1000 / pps).toLong().coerceIn(0L, length - 1)
            val photos = media.photos
            val b = if (photos != null) photos[(t * photos.size / length).toInt()]
            else frames.getOrNull((t * count / length).toInt().coerceAtMost(frames.lastIndex))
            if (b != null) {
                val side = minOf(b.width, b.height)
                val left = (b.width - side) / 2
                val up = (b.height - side) / 2
                canvas.drawBitmap(b, Rect(left, up, left + side, up + side), RectF(x, top, x + tile, top + tile), null)
            }
            x += tile
        }
        canvas.restore()

        // tekst hatarlary
        val first = (blocks.index - ROWS + 1).coerceAtLeast(0)
        val round = CornerRadius(6.dp.toPx())
        ink.color = -1
        ink.textSize = 13.dp.toPx()
        for (i in first until minOf(blocks.list.size, first + ROWS)) {
            val s = blocks.list[i]
            if (s.text.isBlank()) continue
            val y = 70.dp.toPx() + (i - first) * 32.dp.toPx()
            val a = px(s.start)
            val z = px(s.end)
            val selected = i == blocks.index
            drawRoundRect(if (selected) Color(0xFF82B374) else Color(0xFF4E6B46), Offset(a, y), Size(z - a, 28.dp.toPx()), round)
            canvas.save()
            canvas.clipRect(a, y, z, y + 28.dp.toPx())
            canvas.drawText(s.text.replace('\n', ' '), maxOf(a, 0f) + 10.dp.toPx(), y + 19.dp.toPx(), ink)
            canvas.restore()
            if (selected) listOf(a, z).forEach {
                drawRoundRect(Color.White, Offset(it - 6.dp.toPx(), y), Size(12.dp.toPx(), 28.dp.toPx()), round)
            }
        }

        drawLine(Color.White, Offset(mid, 0f), Offset(mid, size.height), 2.dp.toPx())
    }
}
