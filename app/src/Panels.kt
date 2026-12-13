@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun PhotoPanel(
    list: List<Bitmap>, picked: Int, o: Options, page: Int, setPage: (Int) -> Unit,
    pick: (Int) -> Unit, setSeconds: (Int, Float) -> Unit, remove: (Int) -> Unit, change: (Options) -> Unit, preview: (Int) -> Unit,
    move: (Int, Int) -> Unit, insert: (Int) -> Unit, setAll: (Float) -> Unit, swap: (Int) -> Unit,
    fit: (Boolean) -> Unit,
) {
    val i = picked.coerceIn(0, list.lastIndex)
    val sec = o.secs.getOrElse(i) { 3f }
    var ask by remember { mutableStateOf(false) }
    var del by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Wagt", "Tertip", "Surat", "Geçiş", "Effekt").forEachIndexed { x, name -> FilterChip(page == x, { setPage(x) }, { Text(name) }) }
    }
    if (page != 1) PhotoStrip(list, i, pick)
    when (page) {
        0 -> {
            Text("${i + 1}-nji suratyň wagty: ${secText(sec)} s")
            Row(verticalAlignment = Alignment.CenterVertically) {
                // slaýderiň çägi suratyň wagtyna görä giňelýär (iň az 30 s)
                val top = remember(i, ask) { maxOf(30f, kotlin.math.ceil(sec * 1.5f)) }
                val max = maxOf(top, sec)
                Slider(sec.coerceIn(MIN_SEC, max), { setSeconds(i, (it * 2).roundToInt() / 2f) }, Modifier.weight(1f),
                    valueRange = MIN_SEC..max)
                PencilButton { ask = true }
            }
            Nudge("Takyk sazlamak") { d -> setSeconds(i, ((sec * 10).roundToInt() + (d / 100).toInt()) / 10f) }
            OutlinedButton({ setAll(sec) }, Modifier.fillMaxWidth(), enabled = o.secs.any { it != sec }) {
                Text("Hemme surata ${secText(sec)} s ber")
            }
            FitMusicRow(o, fit)
        }
        1 -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ move(i, i - 1) }, enabled = i > 0) { Text("← Öňe") }
                OutlinedButton({ move(i, i + 1) }, enabled = i < list.lastIndex) { Text("Soňa →") }
                OutlinedButton({ swap(i) }) { Text("Çalyş") }
                OutlinedButton({ insert(i) }, enabled = list.size < MAX_PHOTOS) { Text("+ Öňüne") }
                OutlinedButton({ insert(i + 1) }, enabled = list.size < MAX_PHOTOS) { Text("+ Yzyna") }
                CircleIcon(Ic.TRASH, "Poz", Color(0xFFE5503C), 40.dp, enabled = list.size > 1, onClick = { del = true })
            }
            PhotoGrid(list, i, o.secs, pick, move)
        }
        2 -> {
            val l = o.look(i)
            Text("Ekranda süýräň, iki barmak bilen ulaldyň we aýlaň", style = MaterialTheme.typography.labelSmall)
            Text("Ulaltmak: %.1fx".format(l.zoom))
            Slider(l.zoom, { change(o.withLook(i, l.copy(zoom = it))) }, valueRange = 0.5f..4f)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ change(o.withLook(i, l.copy(turn = (l.turn + 1) % 4))) }) { Text("90° aýla") }
                OutlinedButton({ change(o.withLook(i, l.copy(zoom = 1f, x = 0f, y = 0f, turn = 0, angle = 0f))) }) { Text("Asyl ýagdaý") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Back.entries.forEach { v -> FilterChip(l.back == v, { change(o.withLook(i, l.copy(back = v))) }, { Text(v.title) }) }
            }
            OutlinedButton({ change(o.copy(looks = o.looksFor(list.size).map { it.copy(back = l.back) })) }, Modifier.fillMaxWidth()) {
                Text("Fony hemme surata ulan")
            }
        }
        3 -> if (i == 0) { Text("Birinji suratda geçiş ýok, başga surat saýlaň"); EdgeFadeRow(o, change) } else {
            val l = o.look(i)
            val type = o.transOf(i)
            val length = o.transSecOf(i)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Trans.entries.forEach { t -> FilterChip(type == t, { change(o.withLook(i, l.copy(trans = t))) }, { Text(t.title) }) }
            }
            Text("Geçiş wagty: ${secText(length)} s")
            Slider(length, { change(o.withLook(i, l.copy(transSec = (it * 10).roundToInt() / 10f))) },
                valueRange = 0.2f..2f, steps = 17)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ preview(i) }) { Text("Görmek") }
                OutlinedButton({
                    change(o.copy(trans = type, transSec = length,
                        looks = o.looksFor(list.size).map { it.copy(trans = null, transSec = null) }))
                }) { Text("Hemmesine ulan") }
            }
        }
        else -> EffectPanel(o, i, list.size, change, preview)
    }
    if (ask) {
        var input by remember { mutableStateOf(secText(sec)) }
        AlertDialog(onDismissRequest = { ask = false },
            title = { Text("Sazla") },
            text = {
                OutlinedTextField(input, { input = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(6) }, singleLine = true,
                    label = { Text("Wagty (0.5-den başlap)") }, suffix = { Text("s") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            },
            confirmButton = {
                TextButton({
                    // 0.1 takyklyk bilen
                    input.replace(',', '.').toFloatOrNull()?.let { setSeconds(i, (it * 10).roundToInt() / 10f) }
                    ask = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ ask = false }) { Text("Ýatyr") } })
    }
    if (del) AlertDialog(onDismissRequest = { del = false },
        text = { Text("${i + 1}-nji surat pozulsynmy?") },
        confirmButton = { TextButton({ del = false; remove(i) }) { Text("Poz") } },
        dismissButton = { TextButton({ del = false }) { Text("Ýatyr") } })
}

// suratlar 5-den hatara; basyp saklap, islendik ýere süýräp bolýar
@Composable
private fun PhotoGrid(list: List<Bitmap>, picked: Int, secs: List<Float>, pick: (Int) -> Unit, move: (Int, Int) -> Unit) {
    var from by remember { mutableIntStateOf(-1) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    var rowH by remember { mutableFloatStateOf(1f) }
    val moveNow by rememberUpdatedState(move)
    val stepX = with(LocalDensity.current) { 64.dp.toPx() }
    val gap = with(LocalDensity.current) { 8.dp.toPx() }

    // barmagyň aşagyndaky orun
    fun target(): Int {
        if (from < 0) return -1
        val col = (from % 5 + (drag.x / stepX).roundToInt()).coerceIn(0, 4)
        val row = (from / 5 + (drag.y / rowH).roundToInt()).coerceIn(0, list.lastIndex / 5)
        return (row * 5 + col).coerceAtMost(list.lastIndex)
    }
    val to = target()

    Text("Ýerini üýtgetmek üçin suraty basyp saklap süýräň", style = MaterialTheme.typography.labelSmall)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        list.indices.chunked(5).forEach { line ->
            Row(Modifier.onSizeChanged { rowH = it.height + gap }.zIndex(if (from in line) 1f else 0f),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { x ->
                    val held = x == from
                    val color = when {
                        to >= 0 && x == to && !held -> Color(0xFFFFEB3B)
                        x == picked -> Color(0xFF1DE9B6)
                        else -> Color.Transparent
                    }
                    Column(Modifier.width(56.dp).zIndex(if (held) 1f else 0f)
                        .graphicsLayer {
                            if (held) {
                                translationX = drag.x; translationY = drag.y
                                scaleX = 1.15f; scaleY = 1.15f; alpha = 0.9f
                            }
                        }
                        .pointerInput(x, list.size) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { from = x; drag = Offset.Zero },
                                onDrag = { change, amount -> change.consume(); drag += amount },
                                onDragEnd = {
                                    val a = from
                                    val z = target()
                                    from = -1
                                    if (z >= 0 && z != a) moveNow(a, z)
                                },
                                onDragCancel = { from = -1 },
                            )
                        }
                        .clickable { pick(x) },
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(list[x].asImageBitmap(), null, Modifier.size(56.dp)
                            .border(if (color == Color.Transparent) 0.dp else 3.dp, color),
                            contentScale = ContentScale.Crop)
                        Text("${secText(secs.getOrElse(x) { 3f })} s", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
fun CutPanel(o: Options, length: Long, replace: () -> Unit, addStart: () -> Unit, addEnd: () -> Unit, cutOut: (Long, Long) -> Unit, show: (Long) -> Unit, preview: (Long?) -> Unit, trim: (Long, Long) -> Unit) {
    var cut by remember(o.from, o.to) { mutableStateOf(o.from.toFloat()..o.to.toFloat()) }
    var short by remember { mutableStateOf(false) }
    Text("Wideony kesmek: ${stamp(cut.start.toLong())} – ${stamp(cut.endInclusive.toLong())}")
    RangeSlider(cut, { new ->
        short = false
        // süýşürilen tutawajyň ýerindäki kadr görkezilýär
        val t = if (new.start != cut.start) new.start else new.endInclusive - 50f
        cut = new
        preview(t.toLong().coerceIn(0L, length))
    }, valueRange = 0f..length.toFloat().coerceAtLeast(1f),
        onValueChangeFinished = {
            preview(null)
            val a = cut.start.toLong(); val b = cut.endInclusive.toLong()
            if (b - a >= 500) trim(a, b) else { short = true; cut = o.from.toFloat()..o.to.toFloat() }
        })
    fun move(da: Long, db: Long) {
        val a = (o.from + da).coerceIn(0L, length); val b = (o.to + db).coerceIn(0L, length)
        short = b - a < 500
        if (!short) trim(a, b)
    }
    Nudge("Başy") { move(it, 0) }
    Nudge("Soňy") { move(0, it) }
    if (short) Text("Iň az 0.5 sekunt saýlaň", color = MaterialTheme.colorScheme.error)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(replace) { Text("Wideony çalyş") }
        OutlinedButton(addStart) { Text("Başyna wideo goş") }
        OutlinedButton(addEnd) { Text("Soňuna wideo goş") }
    }
    val len = o.to - o.from
    // goşulan bölekleri aýratyn pozmak
    val edges = listOf(0L) + o.joins.filter { it > o.from && it < o.to }.map { it - o.from } + len
    if (edges.size > 2) for (i in 0 until edges.lastIndex) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Bölek ${i + 1}: ${stamp(edges[i])} – ${stamp(edges[i + 1])}", Modifier.weight(1f))
        TextButton({ cutOut(edges[i], edges[i + 1]) }) { Text("Poz") }
    }
    if (len >= 1500) {
        var hole by remember(o.from, o.to) { mutableStateOf(len / 3f..len * 2 / 3f) }
        Text("Ortadan aýyrmak: ${stamp(hole.start.toLong())} – ${stamp(hole.endInclusive.toLong())}")
        RangeSlider(hole, { new ->
            val t = if (new.start != hole.start) new.start else new.endInclusive
            hole = new
            preview(o.from + t.toLong().coerceIn(0L, len - 50))
        }, valueRange = 0f..len.toFloat(), onValueChangeFinished = { preview(null) })
        Nudge("Başy") {
            val x = (hole.start + it).coerceIn(0f, hole.endInclusive)
            hole = x..hole.endInclusive; show(x.toLong())
        }
        Nudge("Soňy") {
            val y = (hole.endInclusive + it).coerceIn(hole.start, len.toFloat())
            hole = hole.start..y; show(y.toLong().coerceAtMost(len - 50))
        }
        Button({ cutOut(hole.start.toLong(), hole.endInclusive.toLong()) },
            enabled = hole.endInclusive - hole.start >= 100f) { Text("Saýlanan bölegi aýyr") }
    }
}

private fun stamp(ms: Long) = "%02d:%02d.%d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)

// 0.1 sekuntlyk takyk süýşürmek
@Composable
private fun Nudge(name: String, move: (Long) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(name, Modifier.weight(1f))
        OutlinedButton({ move(-100) }) { Text("−0.1") }
        OutlinedButton({ move(100) }) { Text("+0.1") }
    }
}

@Composable
fun SizePanel(ratio: Float, hint: String? = null, time: Long, duration: Long, seek: (Long) -> Unit, full: () -> Unit, set: (Float) -> Unit) {
    val white = androidx.compose.ui.graphics.Color.White
    val end = maxOf(1L, duration - 1)
    // başyna, ahyryna, slaýder, doly ekran
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircleIcon(Ic.JUMP_START, "Başyna", androidx.compose.ui.graphics.Color.Transparent, 44.dp, onClick = { seek(0) })
        CircleIcon(Ic.JUMP_END, "Ahyryna", androidx.compose.ui.graphics.Color.Transparent, 44.dp, onClick = { seek(end) })
        Slider(time.coerceIn(0L, end).toFloat(), { seek(it.toLong()) }, Modifier.weight(1f).padding(horizontal = 8.dp),
            valueRange = 0f..end.toFloat(),
            colors = SliderDefaults.colors(thumbColor = white, activeTrackColor = white))
        CircleIcon(Ic.FULL, "Doly ekran", androidx.compose.ui.graphics.Color.Transparent, 44.dp, onClick = full)
    }
    if (hint != null) Text(hint, style = MaterialTheme.typography.labelSmall)
    // her düwmäniň görnüşi öz ölçegine laýyk
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
        listOf("Asyl" to 0f, "1:1" to 1f, "4:5" to 4f / 5, "9:16" to 9f / 16, "16:9" to 16f / 9, "3:4" to 3f / 4,
            "4:3" to 4f / 3, "2:3" to 2f / 3, "3:2" to 3f / 2, "2.35:1" to 2.35f, "2:1" to 2f).forEach { (name, r) ->
            val k = if (r > 0f) kotlin.math.sqrt(r) else 1f
            val on = ratio == r
            Box(Modifier.size((56 * k).dp, (56 / k).dp)
                .background(if (on) white else androidx.compose.ui.graphics.Color(0xFF3D3D3D), androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                .clickable { set(r) }, contentAlignment = Alignment.Center) {
                Text(name, color = if (on) androidx.compose.ui.graphics.Color.Black else white, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

@Composable
fun SavePanel(res: Int, sizeMb: Float, setRes: (Int) -> Unit, edge: @Composable () -> Unit, save: () -> Unit) {
    Text("Hili")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(360, 480, 720, 1080).forEach { q -> FilterChip(res == q, { setRes(q) }, { Text("${q}p") }) }
    }
    edge()
    Text(if (sizeMb < 1f) "Takmynan göwrümi: 1 MB-dan az" else "Takmynan göwrümi: ${sizeMb.toInt()} MB")
    Button(save, Modifier.fillMaxWidth()) { Text("Wideony sakla") }
}
