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
                // slaýder 15 s çenli; uzagy galam bilen ýazylýar
                Slider(sec.coerceIn(MIN_SEC, 15f), { setSeconds(i, (it * 2).roundToInt() / 2f) }, Modifier.weight(1f),
                    valueRange = MIN_SEC..15f, steps = 28)
                PencilButton { ask = true }
            }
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
fun CutPanel(o: Options, length: Long, replace: () -> Unit, addStart: () -> Unit, addEnd: () -> Unit, preview: (Long?) -> Unit, trim: (Long, Long) -> Unit) {
    var cut by remember(o.from, o.to) { mutableStateOf(o.from.toFloat()..o.to.toFloat()) }
    Text("Wideony kesmek: %.1f – %.1f sek".format(cut.start / 1000f, cut.endInclusive / 1000f))
    RangeSlider(cut, { new ->
        // süýşürilen tutawajyň ýerindäki kadr görkezilýär
        val t = if (new.start != cut.start) new.start else new.endInclusive - 50f
        cut = new
        preview(t.toLong().coerceIn(0L, length))
    }, valueRange = 0f..length.toFloat().coerceAtLeast(1f),
        onValueChangeFinished = {
            preview(null)
            val a = cut.start.toLong(); val b = cut.endInclusive.toLong()
            if (b - a >= 500) trim(a, b) else { cut = o.from.toFloat()..o.to.toFloat() }
        })
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(replace) { Text("Wideony çalyş") }
        OutlinedButton(addStart) { Text("Başyna wideo goş") }
        OutlinedButton(addEnd) { Text("Soňuna wideo goş") }
    }
}

@Composable
fun SizePanel(ratio: Float, hint: String? = null, set: (Float) -> Unit) {
    Text("Ekran ölçegi")
    if (hint != null) Text(hint, style = MaterialTheme.typography.labelSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Asyl" to 0f, "9:16" to 9f / 16, "1:1" to 1f, "16:9" to 16f / 9).forEach { (name, r) ->
            FilterChip(ratio == r, { set(r) }, { Text(name) })
        }
    }
}

@Composable
fun SavePanel(res: Int, setRes: (Int) -> Unit, edge: @Composable () -> Unit, save: () -> Unit) {
    Text("Hili")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(360, 480, 720, 1080).forEach { q -> FilterChip(res == q, { setRes(q) }, { Text("${q}p") }) }
    }
    edge()
    Button(save, Modifier.fillMaxWidth()) { Text("Wideony sakla") }
}
