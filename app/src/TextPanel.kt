@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private val pages = listOf("Klawiatura", "Şrift", "Reňk", "Stil", "Animasiýa")

@Composable
fun TextPanel(blocks: Blocks, pickFont: () -> Unit, add: () -> Unit, seek: (Long) -> Unit) {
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
            chips {
                blocks.list.indices.forEach { i ->
                    FilterChip(blocks.index == i, { blocks.index = i; seek(blocks.current.start) }, { Text("Tekst ${i + 1}") })
                }
                AssistChip(add, { Text("+ Goş") })
            }
            OutlinedTextField(s.text, { set(s.copy(text = it, marks = null)) }, Modifier.fillMaxWidth(), label = { Text("Tekst") }, maxLines = 4)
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
            chips {
                listOf(
                    "Karaoke" to base.copy(anim = Anim.KARAOKE, highlight = 0xFFE91E63.toInt(), outline = true, keep = true),
                    "Neon" to base.copy(anim = Anim.FADE, highlight = 0xFF2196F3.toInt(), neon = true),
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
            Text("Ölçegi")
            Slider(s.size, { set(s.copy(size = it)) }, valueRange = 0.03f..0.25f)
            Text("Aýlamak: ${s.angle.toInt()}°")
            Slider(s.angle, { set(s.copy(angle = it)) }, valueRange = -180f..180f)
        }
        else -> chips {
            Anim.entries.forEach { a -> FilterChip(s.anim == a, { set(s.copy(anim = a)) }, { Text(a.title) }) }
        }
    }
}
