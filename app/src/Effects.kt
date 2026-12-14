@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.beehepbe.textwideo

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import android.graphics.Bitmap
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

// suratda yuwas hereket (Ken Burns)
enum class Motion(val title: String) {
    NONE("\u00DDok"), IN("Ulalma"), OUT("Ki\u00E7elme"), LEFT("\u00C7epe"), RIGHT("Saga"), UP("\u00DDokary"), DOWN("A\u015Fak")
}

// renk filtrleri
enum class Tone(val title: String) {
    NONE("\u00DDok"), BW("Gara-ak"), SEPIA("Sepi\u00FDa"), WARM("\u00DDyly"), COOL("Sowuk"), VINTAGE("K\u00F6nelen"), VIVID("Re\u0148kli")
}

// p = 0..1 suratyn oz wagtyndaky ilerleme; netije: (ulaltma kopeldijisi, x suysme, y suysme)
// suysme ekranyn ini/boyuna degisli; panda gosmaca ulaltma bar, sonun ucin gyra bos galmayar
fun Look.motionAt(p: Float): Triple<Float, Float, Float> {
    val a = 0.15f * motionPower
    val m = a * 0.45f * (1f - 2f * p)
    return when (motion) {
        Motion.NONE -> Triple(1f, 0f, 0f)
        Motion.IN -> Triple(1f + a * p, 0f, 0f)
        Motion.OUT -> Triple(1f + a * (1f - p), 0f, 0f)
        Motion.LEFT -> Triple(1f + a, m, 0f)
        Motion.RIGHT -> Triple(1f + a, -m, 0f)
        Motion.UP -> Triple(1f + a, 0f, m)
        Motion.DOWN -> Triple(1f + a, 0f, -m)
    }
}

fun Look.hasColor() = tone != Tone.NONE || bright != 0f || contrast != 1f || sat != 1f

// ton + doýgunlyk (kontrast we ýagtylyksyz); wideo eksportynda hem ulanylýar
fun Look.mixMatrix(): ColorMatrix {
    val m = ColorMatrix()
    when (tone) {
        Tone.NONE -> {}
        Tone.BW -> m.setSaturation(0f)
        Tone.SEPIA -> m.set(floatArrayOf(
            0.393f, 0.769f, 0.189f, 0f, 0f,
            0.349f, 0.686f, 0.168f, 0f, 0f,
            0.272f, 0.534f, 0.131f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f))
        Tone.WARM -> m.set(floatArrayOf(
            1.08f, 0f, 0f, 0f, 6f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 0.9f, 0f, -6f,
            0f, 0f, 0f, 1f, 0f))
        Tone.COOL -> m.set(floatArrayOf(
            0.92f, 0f, 0f, 0f, -6f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1.1f, 0f, 8f,
            0f, 0f, 0f, 1f, 0f))
        Tone.VINTAGE -> m.set(floatArrayOf(
            0.88f, 0.12f, 0f, 0f, 14f,
            0.04f, 0.88f, 0.04f, 0f, 8f,
            0.05f, 0.10f, 0.72f, 0f, 10f,
            0f, 0f, 0f, 1f, 0f))
        Tone.VIVID -> m.setSaturation(1.35f)
    }
    if (sat != 1f) m.postConcat(ColorMatrix().apply { setSaturation(sat) })
    return m
}

// hemme sazlama adaty bolsa null: gosmaca cykdajy yok
fun Look.colorFilter(): ColorMatrixColorFilter? {
    if (!hasColor()) return null
    val m = mixMatrix()
    if (contrast != 1f || bright != 0f) {
        val c = contrast
        val t = 128f * (1f - c) + 255f * bright
        m.postConcat(ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, t,
            0f, c, 0f, 0f, t,
            0f, 0f, c, 0f, t,
            0f, 0f, 0f, 1f, 0f)))
    }
    return ColorMatrixColorFilter(m)
}

// aydymyn jemi uzynlygy (ms): uzynlygy malim aydymlaryn bolekleri
fun musicTotal(o: Options) = o.tracks.filter { it.span > 100 }.sumOf { it.span }

// suratlaryn wagtyny aydymyn uzynlygyna denleyar; netije: her suratyn wagty (0.1 s takyklyk)
// equal = hemmesine den; false bolsa hazirki gatnasyk saklanyar
fun fitSeconds(secs: List<Float>, musicMs: Long, equal: Boolean): List<Float> {
    val n = secs.size
    if (n == 0 || musicMs <= 0L) return secs
    val min = (MIN_SEC * 10).roundToInt()
    val goal = maxOf((musicMs / 100).toInt(), min * n)
    val units = if (equal) MutableList(n) { goal / n + if (it < goal % n) 1 else 0 }
    else {
        val sum = secs.sumOf { (it * 10).roundToInt() }.coerceAtLeast(1)
        secs.map { maxOf(min, (it * 10 * goal.toDouble() / sum).roundToInt()) }.toMutableList()
    }
    // tegelekleme galyndysyny in uzyn suratdan alyar ya-da ona gosyar
    var diff = goal - units.sum()
    while (diff != 0) {
        val i = (if (diff > 0) units.indices.maxByOrNull { units[it] }
        else units.indices.filter { units[it] > min }.maxByOrNull { units[it] }) ?: break
        val step = if (diff > 0) 1 else -1
        units[i] += step
        diff -= step
    }
    return units.map { it / 10f }
}

private fun clock(ms: Long) = "%.1f s".format(ms / 1000f)

// "Wagt" sahypasy: aydyma denleme
@Composable
fun FitMusicRow(o: Options, fit: (Boolean) -> Unit) {
    val music = musicTotal(o)
    if (music <= 0L) {
        Text("A\u00FDdym go\u015Fsa\u0148yz, suratlary\u0148 wagtyny a\u00FDdyma de\u0148l\u00E4p bol\u00FDar", style = MaterialTheme.typography.labelSmall)
        return
    }
    val now = o.secs.totalMs()
    Text("Suratlar: ${clock(now)}  /  A\u00FDdym: ${clock(music)}")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ fit(true) }, enabled = kotlin.math.abs(now - music) > 100) { Text("A\u00FDdyma de\u0148le (de\u0148 pa\u00FDla)") }
        OutlinedButton({ fit(false) }, enabled = kotlin.math.abs(now - music) > 100) { Text("A\u00FDdyma de\u0148le (gatna\u015Fygy sakla)") }
    }
}

// "Effekt" sahypasy: yuwas hereket, filtr, yagtylyk
@Composable
fun EffectPanel(o: Options, i: Int, count: Int, change: (Options) -> Unit, preview: (Int) -> Unit) {
    val l = o.look(i)
    Text("\u00DDuwa\u015F hereket (Ken Burns)")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Motion.entries.forEach { v -> FilterChip(l.motion == v, { change(o.withLook(i, l.copy(motion = v))) }, { Text(v.title) }) }
    }
    if (l.motion != Motion.NONE) {
        Text("G\u00FC\u00FDji: %.1fx".format(l.motionPower))
        Slider(l.motionPower, { change(o.withLook(i, l.copy(motionPower = (it * 10).roundToInt() / 10f))) }, valueRange = 0.5f..2f)
    }
    Text("Filtr")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tone.entries.forEach { v -> FilterChip(l.tone == v, { change(o.withLook(i, l.copy(tone = v))) }, { Text(v.title) }) }
    }
    Text("\u00DDagtylyk: ${(l.bright * 100).roundToInt()}")
    Slider(l.bright, { change(o.withLook(i, l.copy(bright = (it * 100).roundToInt() / 100f))) }, valueRange = -0.5f..0.5f)
    Text("Kontrast: %.1fx".format(l.contrast))
    Slider(l.contrast, { change(o.withLook(i, l.copy(contrast = (it * 10).roundToInt() / 10f))) }, valueRange = 0.5f..1.8f)
    Text("Do\u00FDgunlyk: %.1fx".format(l.sat))
    Slider(l.sat, { change(o.withLook(i, l.copy(sat = (it * 10).roundToInt() / 10f))) }, valueRange = 0f..2f)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ preview(i) }) { Text("G\u00F6rmek") }
        OutlinedButton({
            change(o.withLook(i, l.copy(motion = Motion.NONE, motionPower = 1f, tone = Tone.NONE, bright = 0f, contrast = 1f, sat = 1f)))
        }) { Text("Asyl \u00FDagda\u00FD") }
        OutlinedButton({
            change(o.copy(looks = o.looksFor(count).map {
                it.copy(motion = l.motion, motionPower = l.motionPower, tone = l.tone, bright = l.bright, contrast = l.contrast, sat = l.sat)
            }))
        }) { Text("Hemme surata ulan") }
    }
}


// wideonyn basy/ahyry: garadan acylmak we garalmak
@Composable
fun EdgeFadeRow(o: Options, change: (Options) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(o.edgeIn, { change(o.copy(edgeIn = !o.edgeIn)) }, { Text("Ba\u015Fda garadan a\u00E7ylsyn") })
        FilterChip(o.edgeOut, { change(o.copy(edgeOut = !o.edgeOut)) }, { Text("So\u0148unda garalsyn") })
    }
}

// ahli suratlar kicijik zolakda: basyp, bir suratdan beyleki surata gecmek
@Composable
fun PhotoStrip(list: List<Bitmap>, picked: Int, pick: (Int) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(picked) { state.animateScrollToItem((picked - 2).coerceAtLeast(0)) }
    LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(list) { x, b ->
            Image(b.asImageBitmap(), null,
                Modifier.size(44.dp).border(if (x == picked) 3.dp else 0.dp, if (x == picked) Color(0xFF1DE9B6) else Color.Transparent)
                    .clickable { pick(x) },
                contentScale = ContentScale.Crop)
        }
    }
}
