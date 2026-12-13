@file:OptIn(ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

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

private const val FADE = 2000f

// ýuwaş-ýuwaşdan başlamak we gutarmak
fun fadeGain(t: Long, total: Long, o: Options): Float {
    val len = minOf(FADE, total / 2f).coerceAtLeast(1f)
    var g = 1f
    if (o.fadeIn) g = minOf(g, t / len)
    if (o.fadeOut) g = minOf(g, (total - t) / len)
    return g.coerceIn(0f, 1f)
}

// eksportda sesiň gatylygyny üýtgedýär; time = bölegiň wideodaky başlanýan ýeri
class Gain(private val time: Long, private val gain: (Long) -> Float) : BaseAudioProcessor() {
    private var frames = 0L
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT)
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val channels = inputAudioFormat.channelCount
        while (inputBuffer.remaining() >= channels * 2) {
            val g = gain(time + frames * 1000 / inputAudioFormat.sampleRate)
            repeat(channels) { out.putShort((inputBuffer.short * g).toInt().coerceIn(-32768, 32767).toShort()) }
            frames++
        }
        out.flip()
    }
}

// bir aýdym: start-dan stop-a çenli bölegi oýnalýar (end = 0 bolsa, soňuna çenli)
data class Track(val uri: Uri, val name: String, val len: Long, val start: Long = 0, val end: Long = 0) {
    val stop: Long get() = if (end > start && end < len) end else len
    val span: Long get() = stop - start
}

// aýdymlar yzly-yzyna goýulýar we wideo gutarýança gaýtalanýar
fun musicSequence(o: Options, duration: Long): EditedMediaItemSequence? {
    if (o.tracks.isEmpty()) return null
    val known = o.tracks.filter { it.span > 100 }
    if (known.isEmpty()) {
        // uzynlygy näbelli bolsa, tutuş faýl gaýtalanýar
        val t = o.tracks.first()
        val item = MediaItem.Builder().setUri(t.uri).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(t.start).build()).build()
        val edited = EditedMediaItem.Builder(item).setRemoveVideo(true)
            .setEffects(Effects(listOf(Gain(0) { x -> o.musicVol * fadeGain(x, duration, o) }), emptyList())).build()
        return EditedMediaItemSequence.Builder(listOf(edited)).setIsLooping(true).build()
    }
    val items = mutableListOf<EditedMediaItem>()
    var at = 0L
    var n = 0
    while (at < duration) {
        val t = known[n % known.size]
        n++
        val part = minOf(t.span, duration - at)
        val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(t.start).setEndPositionMs(t.start + part)
        val item = MediaItem.Builder().setUri(t.uri).setClippingConfiguration(clipping.build()).build()
        items += EditedMediaItem.Builder(item).setRemoveVideo(true)
            .setEffects(Effects(listOf(Gain(at) { x -> o.musicVol * fadeGain(x, duration, o) }), emptyList())).build()
        at += part
    }
    return EditedMediaItemSequence.Builder(items).build()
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
private suspend fun waveform(ctx: Context, uri: Uri, length: Long, bars: Int = 160): List<Float> = withContext(Dispatchers.IO) {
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

@Composable
fun AudioPanel(o: Options, duration: Long, hasVideo: Boolean, pick: () -> Unit, set: (Options) -> Unit) {
    o.tracks.forEachIndexed { i, track ->
        key(i, track.uri) {
            TrackRow(track, { n -> set(o.copy(tracks = o.tracks.mapIndexed { x, old -> if (x == i) n else old })) },
                { set(o.copy(tracks = o.tracks.filterIndexed { x, _ -> x != i })) })
        }
    }
    if (o.tracks.size < 5) Button(pick, Modifier.fillMaxWidth().height(if (o.tracks.isEmpty()) 64.dp else 48.dp)) {
        LineIcon(Ic.MUSIC); Spacer(Modifier.width(10.dp)); Text(if (o.tracks.isEmpty()) "Aýdym saýla" else "Aýdym goş")
    }
    if (o.tracks.isNotEmpty()) {
        if (o.tracks.size > 1) Text("Aýdymlar yzly-yzyna oýnalýar we wideo gutarýança gaýtalanýar.",
            color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        Volume("Aýdymyň sesi", o.musicVol) { set(o.copy(musicVol = it)) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(o.fadeIn, { set(o.copy(fadeIn = !o.fadeIn)) }, { Text("Ýuwaş başlasyn") })
            FilterChip(o.fadeOut, { set(o.copy(fadeOut = !o.fadeOut)) }, { Text("Ýuwaş gutarsyn") })
        }
    }
    if (hasVideo) Volume("Wideonyň sesi", o.videoVol) { set(o.copy(videoVol = it)) }
}

// bir aýdym: ses tolkuny, başlaýan we gutarýan ýeri (tutawajlary süýşüriň ýa-da basyň)
@Composable
private fun TrackRow(track: Track, change: (Track) -> Unit, remove: () -> Unit) {
    val ctx = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircleIcon(Ic.MUSIC, "Aýdym", Color(0xFFC4704F), 40.dp)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Text(track.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(clock(track.len), color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        }
        CircleIcon(Ic.TRASH, "Aýyr", Color(0xFFE5503C), 36.dp, onClick = remove)
    }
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
        drawRoundRect(Color(0x337C5CFF), Offset(from, 0f), Size(to - from, size.height), CornerRadius(6.dp.toPx()))
        list.forEachIndexed { i, p ->
            val x = i * step
            val h = maxOf(2.dp.toPx(), p * size.height)
            drawRect(if (x in from..to) Color(0xFF9D85FF) else Color(0xFF55555C), Offset(x, (size.height - h) / 2), Size(step * 0.65f, h))
        }
        drawRect(Color.White, Offset(from, 0f), Size(2.dp.toPx(), size.height))
        drawRect(Color.White, Offset(to - 2.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
    }
    Text(if (peaks == null) "Ses tolkuny taýýarlanýar..." else "Başy: ${clock(a)}   Soňy: ${clock(b)}   Uzynlygy: ${clock(b - a)}  (süýşüriň)",
        color = Color.Gray, style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun Volume(title: String, value: Float, set: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.width(110.dp), style = MaterialTheme.typography.labelMedium)
        Slider(value, set, Modifier.weight(1f))
        Text("${(value * 100).toInt()}%", Modifier.width(44.dp).padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
    }
}
