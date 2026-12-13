@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun PhotoPanel(
    list: List<Bitmap>, picked: Int, o: Options,
    pick: (Int) -> Unit, setSeconds: (Int, Int) -> Unit, remove: (Int) -> Unit, setTrans: (Trans) -> Unit,
    move: (Int, Int) -> Unit, append: () -> Unit,
) {
    val i = picked.coerceIn(0, list.lastIndex)
    val sec = o.secs.getOrElse(i) { 3 }
    var ask by remember { mutableStateOf(false) }
    var del by remember { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        list.forEachIndexed { x, b ->
            Column(Modifier.clickable { pick(x) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Image(b.asImageBitmap(), null, Modifier.size(56.dp)
                    .border(if (x == i) 3.dp else 0.dp, if (x == i) Color(0xFF1DE9B6) else Color.Transparent),
                    contentScale = ContentScale.Crop)
                Text("${o.secs.getOrElse(x) { 3 }} s", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ move(i, i - 1) }, enabled = i > 0) { Text("← Öňe") }
        OutlinedButton({ move(i, i + 1) }, enabled = i < list.lastIndex) { Text("Soňa →") }
        OutlinedButton(append, enabled = list.size < 10) { Text("+ Soňuna") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${i + 1}-nji fotonyň wagty: $sec s", Modifier.weight(1f))
        CircleIcon(Ic.TRASH, "Poz", Color(0xFFE5503C), 40.dp, enabled = list.size > 1, onClick = { del = true })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(sec.toFloat().coerceAtMost(15f), { setSeconds(i, it.roundToInt()) }, Modifier.weight(1f),
            valueRange = 1f..15f, steps = 13)
        PencilButton { ask = true }
    }
    if (ask) {
        var input by remember { mutableStateOf(sec.toString()) }
        AlertDialog(onDismissRequest = { ask = false },
            title = { Text("Sazla") },
            text = {
                OutlinedTextField(input, { input = it.filter(Char::isDigit).take(2) }, singleLine = true,
                    label = { Text("Wagty (1–60)") }, suffix = { Text("s") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            },
            confirmButton = { TextButton({ input.toIntOrNull()?.let { setSeconds(i, it) }; ask = false }) { Text("OK") } },
            dismissButton = { TextButton({ ask = false }) { Text("Ýatyr") } })
    }
    if (del) AlertDialog(onDismissRequest = { del = false },
        text = { Text("${i + 1}-nji foto pozulsynmy?") },
        confirmButton = { TextButton({ del = false; remove(i) }) { Text("Poz") } },
        dismissButton = { TextButton({ del = false }) { Text("Ýatyr") } })
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Trans.entries.forEach { t -> FilterChip(o.trans == t, { setTrans(t) }, { Text(t.title) }) }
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
fun SizePanel(ratio: Float, set: (Float) -> Unit) {
    Text("Ekran ölçegi")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Asyl" to 0f, "9:16" to 9f / 16, "1:1" to 1f, "16:9" to 16f / 9).forEach { (name, r) ->
            FilterChip(ratio == r, { set(r) }, { Text(name) })
        }
    }
}

@Composable
fun SavePanel(res: Int, setRes: (Int) -> Unit, save: () -> Unit) {
    Text("Hili")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(360, 480, 720, 1080).forEach { q -> FilterChip(res == q, { setRes(q) }, { Text("${q}p") }) }
    }
    Button(save, Modifier.fillMaxWidth()) { Text("Wideony sakla") }
}
