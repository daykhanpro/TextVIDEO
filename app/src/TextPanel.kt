@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType

// surat 1: giriziş meýdany, aşagynda ✕ gurallar ✓ zolagy, onuň aşagynda klawiatura
private val tools = listOf(Ic.KEYBOARD to 0, Ic.PALETTE to 2, Ic.FONT to 1, Ic.STYLE to 3, Ic.ANIM to 4, Ic.TIMER to 5)

@Composable
fun TextEditor(
    blocks: Blocks, page: Int, setPage: (Int) -> Unit, pickFont: () -> Unit,
    cancel: () -> Unit, done: () -> Unit, sync: () -> Unit, duration: Long,
) {
    val s = blocks.current
    fun set(v: Style) { blocks.current = v }
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(page) {
        if (page == 0) { focus.requestFocus(); keyboard?.show() } // klawiatura özi açylýar
        else { manager.clearFocus(); keyboard?.hide() }
    }
    Column(Modifier.fillMaxWidth().background(Color(0xFF1C1C1E))) {
        TextField(s.text, { set(s.copy(text = it, marks = null)) },
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp).focusRequester(focus)
                .onFocusChanged { if (it.isFocused && page != 0) setPage(0) },
            maxLines = 3,
            trailingIcon = { if (s.text.isNotEmpty()) CircleIcon(Ic.CLOSE, "Arassala", size = 30.dp, onClick = { set(s.copy(text = "", marks = null)) }) },
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
        Row(Modifier.fillMaxWidth().background(Color(0xFF272729)).padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            CircleIcon(Ic.CLOSE, "Ýatyr", Color(0xFFE5503C), 40.dp, onClick = cancel)
            tools.forEach { (icon, i) ->
                CircleIcon(icon, "Gural", if (page == i) Color(0xFF7C5CFF) else Color(0xFF45454F), 40.dp,
                    selected = page == i, onClick = { setPage(i) })
            }
            CircleIcon(Ic.CHECK, "Taýýar", Color(0xFF3F9B6B), 40.dp, onClick = done)
        }
    }
    if (page != 0) Column(Modifier.fillMaxWidth().height(260.dp).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
    @Composable
    fun chips(content: @Composable () -> Unit) =
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

    when (page) {
        1 -> {
            chips {
                listOf("Adaty" to null, "Serif" to "sys:serif", "Inçe" to "sys:sans-serif-condensed",
                    "Mono" to "sys:monospace", "El ýazgy" to "sys:cursive", "Şadyýan" to "sys:casual").forEach { (name, f) ->
                    FilterChip(s.font == f, { set(s.copy(font = f)) }, { Text(name) })
                }
            }
            Button(pickFont) { Text("TTF şrift saýla") }
        }
        2 -> {
            Text("Tekst reňki")
            Swatches(s.color) { set(s.copy(color = it)) }
            Text("Karaoke we neon reňki")
            Swatches(s.highlight) { set(s.copy(highlight = it)) }
            Text("Fon reňki")
            FilterChip(s.back == 0, { set(s.copy(back = 0)) }, { Text("Fonsuz") })
            Swatches(s.back) { set(s.copy(back = it)) }
        }
        3 -> {
            val base = s.copy(color = -1, outline = false, neon = false, keep = false, shadow = true, back = 0)
            Text("Tekst ölçegi")
            Slider(s.size, { set(s.copy(size = it)) }, valueRange = 0.03f..0.25f)
            Text("Deňleme")
            chips {
                listOf("Çepe" to 0, "Ortada" to 1, "Saga" to 2).forEach { (name, a) ->
                    FilterChip(s.align == a, { set(s.copy(align = a)) }, { Text(name) })
                }
            }
            Text("Setir aralygy: %.2f".format(java.util.Locale.US, s.spacing))
            Slider(s.spacing, { set(s.copy(spacing = it)) }, valueRange = 0.9f..2.2f)
            Text("Taýýar nusgalar")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "Karaoke" to base.copy(anim = Anim.KARAOKE, highlight = 0xFFE91E63.toInt(), outline = true, keep = true),
                    "Gutlag" to base.copy(anim = Anim.BOUNCE, color = 0xFFFFEB3B.toInt(), outline = true, size = 0.11f),
                    "Sary ýazgy" to base.copy(anim = Anim.SLIDE, color = 0xFF000000.toInt(), back = 0xFFFFEB3B.toInt(), shadow = false),
                    "Habar" to base.copy(anim = Anim.TYPE, back = 0xFFE5503C.toInt(), y = 0.85f, size = 0.06f),
                    "Sada" to base.copy(anim = Anim.FADE, size = 0.06f, y = 0.85f, x = 0.5f),
                ).forEach { (name, t) -> AssistChip({ set(t) }, { Text(name) }) }
            }
            chips {
                FilterChip(s.outline, { set(s.copy(outline = !s.outline)) }, { Text("Gyra") })
                FilterChip(s.shadow, { set(s.copy(shadow = !s.shadow)) }, { Text("Kölege") })
                FilterChip(s.neon, { set(s.copy(neon = !s.neon)) }, { Text("Neon") })
                FilterChip(s.keep, { set(s.copy(keep = !s.keep)) }, { Text("Okalany reňkli") })
            }
        }
        5 -> {
            // tekstiň başlanýan we gutarýan wagtyny san bilen girizmek
            fun fmt(ms: Long) = "%.2f".format(java.util.Locale.US, ms / 1000.0)
            var from by remember(blocks.index, s.start) { mutableStateOf(fmt(s.start)) }
            var to by remember(blocks.index, s.end) { mutableStateOf(fmt(s.end)) }
            fun ms(v: String) = v.trim().replace(',', '.').toDoubleOrNull()?.let { (it * 1000).toLong() }
            Text("Wideonyň uzynlygy: ${fmt(duration)} sek")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(from, { from = it.take(8) }, Modifier.weight(1f), singleLine = true, label = { Text("Başy (sek)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(to, { to = it.take(8) }, Modifier.weight(1f), singleLine = true, label = { Text("Soňy (sek)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            Button({
                val a = ms(from) ?: s.start
                val b = ms(to) ?: s.end
                // sözme-söz sazlama (marks) saklanýar, diňe tekstiň gyralary üýtgeýär
                val start = a.coerceIn(0L, maxOf(0L, duration - 300))
                val end = b.coerceIn(minOf(duration, start + 300), duration)
                set(s.copy(start = start, end = end))
                from = fmt(start); to = fmt(end)
                manager.clearFocus(); keyboard?.hide()
            }, Modifier.fillMaxWidth()) { Text("Ulan") }
        }
        else -> {
            chips {
                Anim.entries.forEach { a -> FilterChip(s.anim == a, { set(s.copy(anim = a)) }, { Text(a.title) }) }
            }
            Button(sync, Modifier.fillMaxWidth(), enabled = s.text.isNotBlank()) { Text("Sözme-söz sazla") }
        }
    }
}
}
