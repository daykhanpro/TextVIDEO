@file:OptIn(ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import androidx.compose.foundation.background
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import kotlinx.coroutines.*
import java.nio.ByteBuffer


// ýuwaş-ýuwaşdan başlamak we gutarmak
fun fadeGain(t: Long, total: Long, o: Options): Float {
    fun len(sec: Float) = minOf(sec * 1000f, total / 2f).coerceAtLeast(1f)
    var g = 1f
    if (o.fadeIn) g = minOf(g, t / len(o.fadeInSec))
    if (o.fadeOut) g = minOf(g, (total - t) / len(o.fadeOutSec))
    return g.coerceIn(0f, 1f)
}

// eksportda sesiň gatylygyny üýtgedýär; time = bölegiň wideodaky başlanýan ýeri
class Gain(private val time: Long, private val gain: (Long) -> Float) : BaseAudioProcessor() {
    private var frames = 0L
    var delayMs = 0L // bölek wideoda şu wagtdan başlasyn: öňünden sessizlik goşulýar
    private var delayed = false
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT)
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val channels = inputAudioFormat.channelCount
        val silence = if (delayed) 0 else (delayMs * inputAudioFormat.sampleRate / 1000).toInt() * channels * 2
        delayed = true
        val out = replaceOutputBuffer(inputBuffer.remaining() + silence)
        repeat(silence / 2) { out.putShort(0) }
        frames += silence / (channels * 2)
        while (inputBuffer.remaining() >= channels * 2) {
            val g = gain(time + frames * 1000 / inputAudioFormat.sampleRate)
            repeat(channels) { out.putShort((inputBuffer.short * g).toInt().coerceIn(-32768, 32767).toShort()) }
            frames++
        }
        out.flip()
    }
}

// bir aýdym: start-dan stop-a çenli bölegi oýnalýar (end = 0 bolsa, soňuna çenli)
// at = aýdymyň wideoda başlanýan wagty (ms); vol/fadeIn/fadeOut = diňe şu aýdymyň sesi we ýuwaş başlamagy/gutarmagy
data class Track(val uri: Uri, val name: String, val len: Long, val start: Long = 0, val end: Long = 0,
                 val at: Long = 0, val vol: Float = 1f, val fadeIn: Float = 0f, val fadeOut: Float = 0f) {
    val stop: Long get() = if (end > start && end < len) end else len
    val span: Long get() = stop - start
}

// bir aýdymyň gatylygy: rel = aýdymyň öz wagty (ms), total = oýnaljak uzynlygy
fun trackGain(rel: Long, t: Track, total: Long = t.span): Float {
    var g = 1f
    if (t.fadeIn > 0f) g = minOf(g, rel / (t.fadeIn * 1000f))
    if (t.fadeOut > 0f) g = minOf(g, (total - rel) / (t.fadeOut * 1000f))
    return t.vol * g.coerceIn(0f, 1f)
}

// her aýdym öz sekwensiýasynda, wideoda saýlanan wagtyndan başlaýar
fun musicSequences(o: Options, duration: Long): List<EditedMediaItemSequence> = o.tracks.mapNotNull { t ->
    val room = duration - t.at
    if (room < 100) return@mapNotNull null
    if (t.span <= 100) {
        // uzynlygy näbelli bolsa, tutuş faýl gaýtalanýar
        val item = MediaItem.Builder().setUri(t.uri).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(t.start).build()).build()
        val edited = EditedMediaItem.Builder(item).setRemoveVideo(true)
            .setEffects(Effects(listOf(Gain(0) { _ -> t.vol }.apply { delayMs = t.at }), emptyList())).build()
        return@mapNotNull EditedMediaItemSequence.Builder(listOf(edited)).setIsLooping(true).build()
    }
    val part = minOf(t.span, room)
    val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(t.start).setEndPositionMs(t.start + part)
    val item = MediaItem.Builder().setUri(t.uri).setClippingConfiguration(clipping.build()).build()
    val edited = EditedMediaItem.Builder(item).setRemoveVideo(true)
        .setEffects(Effects(listOf(Gain(0) { x -> trackGain(x - t.at, t, part) }.apply { delayMs = t.at }), emptyList())).build()
    EditedMediaItemSequence.Builder(listOf(edited)).build()
}

class Song(val name: String, val length: Long)

fun songInfo(ctx: Context, uri: Uri): Song {
    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Aýdym"
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(ctx, uri)
        return Song(name.substringBeforeLast('.'), r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0)
    } finally { r.release() }
}

// ses tolkuny: faýl dekodlanyp, her bölegiň iň gaty sesi alynýar
suspend fun waveform(ctx: Context, uri: Uri, length: Long, bars: Int = 160): List<Float> = withContext(Dispatchers.IO) {
    val peaks = FloatArray(bars)
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        ex.setDataSource(ctx, uri, null)
        val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        val format = ex.getTrackFormat(track)
        ex.selectTrack(track)
        val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec = c
        c.configure(format, null, null, 0)
        c.start()
        val info = MediaCodec.BufferInfo()
        var ended = false
        while (true) {
            ensureActive()
            if (!ended) {
                val i = c.dequeueInputBuffer(5000)
                if (i >= 0) {
                    val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                    ended = n < 0
                    c.queueInputBuffer(i, 0, maxOf(n, 0), maxOf(ex.sampleTime, 0L), if (ended) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    if (!ended) ex.advance()
                }
            }
            val o = c.dequeueOutputBuffer(info, 5000)
            if (o >= 0) {
                val data = c.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                val bar = (info.presentationTimeUs / 1000 * bars / maxOf(length, 1L)).toInt().coerceIn(0, bars - 1)
                var x = 0
                while (x < data.limit()) { peaks[bar] = maxOf(peaks[bar], kotlin.math.abs(data.get(x) / 32768f)); x += 16 }
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // tolkun alynmasa, tekiz zolak görkezilýär
    } finally {
        codec?.release()
        ex.release()
    }
    peaks.toList()
}

private fun clock(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

// bir aýdymy redaktirlemek meýdany; time = oýnaýjynyň wagty (wideo wagty)
@Composable
fun SongEditor(o: Options, index: Int, duration: Long, time: Long, set: (Options) -> Unit, done: () -> Unit) {
    val voice = index < 0
    val track = (if (voice) o.voice else o.tracks.getOrNull(index)) ?: return
    val accent = if (voice) Color(0xFFD9666A) else Color(0xFF9B74C4)
    fun upd(n: Track) = set(if (voice) o.copy(voice = n) else o.copy(tracks = o.tracks.mapIndexed { x, old -> if (x == index) n else old }))
    Column(Modifier.fillMaxWidth().background(Color(0xFF272727)).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (voice) "01" else track.name, Modifier.weight(1f), color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium)
            CircleIcon(Ic.CHECK, "Taýýar", Color.Transparent, 44.dp, onClick = done)
        }
        Text("Wideonyň uzynlygy ${clock(duration)}", Modifier.align(Alignment.End), style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Başlanýar: ${clock(track.at)}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            OutlinedButton({ upd(track.copy(at = time.coerceIn(0L, maxOf(0L, duration - 500)))) }) { Text("Şu ýerden") }
            OutlinedButton({ upd(track.copy(at = 0L)) }, enabled = track.at != 0L) { Text("Başdan") }
        }
        key(index, track.uri) {
            TrackRow(track, accent) { n -> upd(n) }
        }
        Volume("Sesi", if (voice) o.voiceVol else track.vol) { if (voice) set(o.copy(voiceVol = it)) else upd(track.copy(vol = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val up = if (voice) o.voiceFadeIn else track.fadeIn
            val down = if (voice) o.voiceFadeOut else track.fadeOut
            Fade("Ýuwaş başlamak", up, Modifier.weight(1f)) {
                if (voice) set(o.copy(voiceFadeIn = it)) else upd(track.copy(fadeIn = it))
            }
            Fade("Ýuwaş gutarmak", down, Modifier.weight(1f)) {
                if (voice) set(o.copy(voiceFadeOut = it)) else upd(track.copy(fadeOut = it))
            }
        }
    }
}

// ses ýazgynyň gatylygy (t = ýazgynyň wideodaky wagty)
fun voiceGain(t: Long, total: Long, o: Options): Float {
    var g = 1f
    if (o.voiceFadeIn > 0f) g = minOf(g, t / (o.voiceFadeIn * 1000f))
    if (o.voiceFadeOut > 0f) g = minOf(g, (total - t) / (o.voiceFadeOut * 1000f))
    return o.voiceVol * g.coerceIn(0f, 1f)
}

@Composable
private fun Fade(title: String, sec: Float, modifier: Modifier, set: (Float) -> Unit) {
    Column(modifier) {
        Text("$title %.1f s".format(sec), style = MaterialTheme.typography.labelMedium, maxLines = 1)
        Slider(sec, { set((it * 10).toInt() / 10f) }, valueRange = 0f..5f)
    }
}

// bir aýdym: ses tolkuny, başlaýan we gutarýan ýeri (tutawajlary süýşüriň ýa-da basyň)
@Composable
private fun TrackRow(track: Track, accent: Color, change: (Track) -> Unit) {
    val ctx = LocalContext.current
    var peaks by remember(track.uri) { mutableStateOf<List<Float>?>(null) }
    LaunchedEffect(track.uri) { peaks = waveform(ctx, track.uri, track.len) }
    val length = track.len.coerceAtLeast(1)
    val gap = minOf(1000L, length)
    var a by remember(track.start) { mutableLongStateOf(track.start) }
    var b by remember(track.stop) { mutableLongStateOf(track.stop) }
    var grabEnd by remember { mutableStateOf(false) }
    val now by rememberUpdatedState(track)
    fun commit() = change(now.copy(start = a, end = if (b >= length) 0L else b))
    fun move(ms: Long) {
        if (track.len <= 100) return
        if (grabEnd) b = ms.coerceIn(a + gap, length) else a = ms.coerceIn(0L, b - gap)
    }
    Canvas(Modifier.fillMaxWidth().height(56.dp)
        .pointerInput(track.uri) {
            detectTapGestures { p ->
                val ms = (p.x / size.width * length).toLong()
                grabEnd = kotlin.math.abs(ms - b) < kotlin.math.abs(ms - a)
                move(ms); commit()
            }
        }
        .pointerInput(track.uri) {
            var at = 0L
            detectHorizontalDragGestures(onDragStart = { p ->
                at = (p.x / size.width * length).toLong()
                grabEnd = kotlin.math.abs(at - b) < kotlin.math.abs(at - a)
            }, onDragEnd = { commit() }) { ev, dx ->
                ev.consume()
                at = (at + (dx / size.width * length).toLong()).coerceIn(0L, length)
                move(at)
            }
        }) {
        val list = peaks ?: List(160) { 0f }
        val step = size.width / list.size
        val from = size.width * a / length
        val to = size.width * b / length
        drawRoundRect(accent.copy(alpha = 0.3f), Offset(from, 0f), Size(to - from, size.height), CornerRadius(6.dp.toPx()))
        list.forEachIndexed { i, p ->
            val x = i * step
            val h = maxOf(2.dp.toPx(), p * size.height)
            drawRect(if (x in from..to) accent else Color(0xFF55555C), Offset(x, (size.height - h) / 2), Size(step * 0.65f, h))
        }
        drawRect(Color.White, Offset(from, 0f), Size(2.dp.toPx(), size.height))
        drawRect(Color.White, Offset(to - 2.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
    }
    Text(if (peaks == null) "Ses tolkuny taýýarlanýar..." else "Başy: ${clock(a)}   Soňy: ${clock(b)}   Uzynlygy: ${clock(b - a)}  (süýşüriň)",
        color = Color.Gray, style = MaterialTheme.typography.labelSmall)
}

@Composable
fun Volume(title: String, value: Float, set: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.width(110.dp), style = MaterialTheme.typography.labelMedium)
        Slider(value, set, Modifier.weight(1f))
        Text("${(value * 100).toInt()}%", Modifier.width(44.dp).padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
    }
}
