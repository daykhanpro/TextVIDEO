@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.beehepbe.textwideo

import android.view.TextureView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Effect
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.Crop
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.roundToInt

// 90° aýlanandan soň wideonyň ekrandaky gatnaşygy üýtgeýär
fun Media.shownRatio(o: Options): Float = if (photos == null && o.vlook.turn % 2 != 0) 1f / ratio else ratio

// Look.mixMatrix (4x5, setir boýunça) -> OpenGL 4x4 (sütün boýunça); ýagtylyk/kontrast aýratyn effekt
private fun Look.rgbMix(): FloatArray? {
    if (tone == Tone.NONE && sat == 1f) return null
    val a = mixMatrix().array
    val gl = FloatArray(16)
    for (r in 0..3) for (c in 0..3) gl[c * 4 + r] = a[r * 5 + c]
    return gl
}

// eksport üçin wideo effektleri: aýlamak, aýna, reňk. Tertip: aýlamak -> aýna -> reňk
fun videoFxEffects(o: Options): List<Effect> {
    val out = mutableListOf<Effect>()
    val l = o.vlook
    val turn = ((l.turn % 4) + 4) % 4
    // Media3 sagat peýkamyna garşy aýlaýar, ekranda bolsa sagat peýkamy boýunça görkezilýär
    if (turn != 0) out += ScaleAndRotateTransformation.Builder().setRotationDegrees(-90f * turn).build()
    if (o.flipH || o.flipV) out += ScaleAndRotateTransformation.Builder()
        .setScale(if (o.flipH) -1f else 1f, if (o.flipV) -1f else 1f).build()
    if (l.zoom > 1f) {
        // kropla: ekranyň (aýlanyp, aýnadan soňky) görünýän bölegi; x/y = -1..1 süýşme
        val k = 1f - 1f / l.zoom
        val cx = (-l.x * k).coerceIn(-k, k)
        val cy = (l.y * k).coerceIn(-k, k)
        out += Crop(cx - 1f / l.zoom, cx + 1f / l.zoom, cy - 1f / l.zoom, cy + 1f / l.zoom)
    }
    l.rgbMix()?.let { m ->
        out += object : RgbMatrix {
            override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = m
        }
    }
    if (l.contrast != 1f) out += Contrast(((l.contrast - 1f) / (l.contrast + 1f)).coerceIn(-1f, 1f))
    if (l.bright != 0f) out += Brightness(l.bright.coerceIn(-1f, 1f))
    return out
}

// tizlik: wideo kadrlary SpeedChangeEffect, ses SonicAudioProcessor bilen; tekstler öňdäki effektlerde, asyl wagtda galýar
fun speedVideo(o: Options): List<Effect> = if (o.speed == 1f) emptyList() else listOf(androidx.media3.effect.SpeedChangeEffect(o.speed))
fun speedAudio(o: Options): List<androidx.media3.common.audio.AudioProcessor> =
    if (o.speed == 1f) emptyList() else listOf(androidx.media3.common.audio.SonicAudioProcessor().apply { setSpeed(o.speed); setPitch(1f) })

// wideo çaklamasy: aýlamak, aýna we reňk filtri (tekstler üstünden aýrybaşga çyzylýar)
@Composable
fun BoxScope.VideoSurface(m: Media, o: Options, player: ExoPlayer?, frame: Float) {
    val l = o.vlook
    val turn = ((l.turn % 4) + 4) % 4
    val odd = turn % 2 == 1
    val fill = l.back == Back.FILL
    val paint = remember(l.tone, l.bright, l.contrast, l.sat) {
        android.graphics.Paint().apply { colorFilter = l.colorFilter() }
    }
    val sr = m.shownRatio(o)
    val density = LocalDensity.current
    BoxWithConstraints(
        Modifier.align(Alignment.Center).aspectRatio(if (fill) frame else sr).clipToBounds()
    ) {
        val bw = maxWidth
        val bh = maxHeight
        // ekranda görünýän wideonyň ölçegi: "Ekrany doldur" bolsa gyrasy kesilýär
        val wide = bw / bh > sr
        val cw = if (!fill) bw else if (wide) bw else bh * sr
        val ch = if (!fill) bh else if (wide) bw / sr else bh
        val z = l.zoom.coerceAtLeast(1f)
        val tx = with(density) { l.x * (z - 1f) / 2f * cw.toPx() }
        val ty = with(density) { l.y * (z - 1f) / 2f * ch.toPx() }
        Box(
            Modifier.requiredSize(cw, ch).graphicsLayer(
                scaleX = z * (if (o.flipH) -1f else 1f), scaleY = z * (if (o.flipV) -1f else 1f),
                translationX = tx, translationY = ty),
            contentAlignment = Alignment.Center
        ) {
            AndroidView({ c -> TextureView(c) },
                Modifier.requiredSize(if (odd) ch else cw, if (odd) cw else ch).graphicsLayer(rotationZ = 90f * turn),
                update = { it.setLayerPaint(paint); player?.setVideoTextureView(it) })
        }
    }
}

// "Effekt" tabynyň paneli (diňe wideo üçin)
@Composable
fun VideoEffectPanel(o: Options, change: (Options) -> Unit) {
    val l = o.vlook
    fun set(n: Look) = change(o.copy(vlook = n))
    Text("Tizlik: %.2fx".format(o.speed))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f).forEach { v ->
            FilterChip(o.speed == v, { change(o.copy(speed = v)) }, { Text("${v}x") })
        }
    }
    Text("Aýlamak we aýna")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ set(l.copy(turn = (l.turn + 1) % 4)) }) { Text("90° aýla") }
        FilterChip(o.flipH, { change(o.copy(flipH = !o.flipH)) }, { Text("Çepe-saga aýna") })
        FilterChip(o.flipV, { change(o.copy(flipV = !o.flipV)) }, { Text("Ýokary-aşak aýna") })
    }
    Text("Fon we kropla")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Back.BLACK, Back.FILL).forEach { v -> FilterChip(l.back == v, { set(l.copy(back = v)) }, { Text(v.title) }) }
    }
    Text("Ulaltmak: %.1fx".format(l.zoom))
    Slider(l.zoom, { set(l.copy(zoom = (it * 10).roundToInt() / 10f)) }, valueRange = 1f..4f)
    if (l.zoom > 1f) {
        Text("Çepe-saga süýşürmek")
        Slider(l.x, { set(l.copy(x = it)) }, valueRange = -1f..1f)
        Text("Ýokary-aşak süýşürmek")
        Slider(l.y, { set(l.copy(y = it)) }, valueRange = -1f..1f)
    }
    Text("Filtr")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tone.entries.forEach { v -> FilterChip(l.tone == v, { set(l.copy(tone = v)) }, { Text(v.title) }) }
    }
    Text("Ýagtylyk: ${(l.bright * 100).roundToInt()}")
    Slider(l.bright, { set(l.copy(bright = (it * 100).roundToInt() / 100f)) }, valueRange = -0.5f..0.5f)
    Text("Kontrast: %.1fx".format(l.contrast))
    Slider(l.contrast, { set(l.copy(contrast = (it * 10).roundToInt() / 10f)) }, valueRange = 0.5f..1.8f)
    Text("Doýgunlyk: %.1fx".format(l.sat))
    Slider(l.sat, { set(l.copy(sat = (it * 10).roundToInt() / 10f)) }, valueRange = 0f..2f)
    OutlinedButton({ change(o.copy(vlook = Look(), flipH = false, flipV = false, speed = 1f)) },
        enabled = o.vlook != Look() || o.flipH || o.flipV || o.speed != 1f) { Text("Asyl ýagdaý") }
}

private val stickers = listOf(
    "😀", "😂", "😍", "😎", "🥳", "😭", "😡", "🤔", "👍", "👎", "👏", "🙏", "💪", "\u2764\uFE0F", "🔥", "⭐", "✨", "🎉", "🎁", "🎵",
    "🎶", "💯", "✅", "❌", "⚡", "🌈", "\u2600\uFE0F", "🌙", "🌸", "🍀", "🎬", "📷", "🏆", "👑", "💎", "🚀",
)

// "Stiker" tabynyň paneli: basylan emoji wideoň ortasyna goşulýar
@Composable
fun StickerPanel(add: (String) -> Unit) {
    Text("Basyň, emoji ortada goşular; soň süýräp, ulaldyp bolýar", style = MaterialTheme.typography.labelSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        stickers.forEach { e ->
            Text(e, Modifier.clickable { add(e) }.padding(8.dp), fontSize = 28.sp)
        }
    }
}
