@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp

private val pages = listOf("Klawiatura", "Şrift", "Reňk", "Stil", "Animasiýa")

@Composable
fun TextPanel(blocks: Blocks, pickFont: () -> Unit, done: () -> Unit, seek: (Long) -> Unit, sync: () -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val s = blocks.current
    fun set(v: Style) { blocks.current = v }

    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        pages.forEachIndexed { i, name -> FilterChip(page == i, { page = i }, { Text(name) }) }
    }
    @Composable
    fun chips(content: @Composable () -> Unit) =
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

    when (page) {
        0 -> {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() } // klawiatura özi açylýar
            OutlinedTextField(s.text, { set(s.copy(text = it, marks = null)) }, Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text("Tekst ýaz...") }, maxLines = 4)
            chips {
                AssistChip({
                    blocks.list = blocks.list + s.copy(y = (s.y + 0.1f).coerceAtMost(1f))
                    blocks.index = blocks.list.lastIndex
                }, { Text("Nusga") }, enabled = s.text.isNotBlank())
                AssistChip({
                    if (blocks.list.size > 1) {
                        val rest = blocks.list.filterIndexed { i, _ -> i != blocks.index }
                        blocks.index = 0
                        blocks.list = rest
                    } else set(s.copy(text = "", marks = null))
                    done()
                }, { Text("Poz") })
                // beýleki ýazgylar
                blocks.list.forEachIndexed { i, b ->
                    if (i != blocks.index && b.text.isNotBlank())
                        FilterChip(false, { blocks.index = i; seek(b.start) }, { Text(b.text.replace('\n', ' ').take(14)) })
                }
            }
        }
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
        else -> {
            chips {
                Anim.entries.forEach { a -> FilterChip(s.anim == a, { set(s.copy(anim = a)) }, { Text(a.title) }) }
            }
            Button(sync, Modifier.fillMaxWidth(), enabled = s.text.isNotBlank()) { Text("Sözme-söz sazla") }
        }
    }
}
