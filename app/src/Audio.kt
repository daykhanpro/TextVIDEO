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

// aýdym saýlanan ýerinden başlaýar we wideo gutarýança gaýtalanýar
fun musicSequence(o: Options, duration: Long): EditedMediaItemSequence? {
    val uri = o.music ?: return null
    val length = o.musicLen - o.musicStart
    val items = mutableListOf<EditedMediaItem>()
    var at = 0L
    while (at < duration) {
        val part = if (length > 100) minOf(length, duration - at) else duration
        val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(o.musicStart)
        if (length > 100) clipping.setEndPositionMs(o.musicStart + part)
        val item = MediaItem.Builder().setUri(uri).setClippingConfiguration(clipping.build()).build()
        items += EditedMediaItem.Builder(item).setRemoveVideo(true)
            .setEffects(Effects(listOf(Gain(at) { t -> o.musicVol * fadeGain(t, duration, o) }), emptyList())).build()
        at += part
    }
    // uzynlygy näbelli bolsa, tutuş faýl gaýtalanýar
    return EditedMediaItemSequence.Builder(items).setIsLooping(length <= 100).build()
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
    val ctx = LocalContext.current
    val uri = o.music
    if (uri == null) {
        Button(pick, Modifier.fillMaxWidth().height(64.dp)) {
            LineIcon(Ic.MUSIC); Spacer(Modifier.width(10.dp)); Text("Aýdym saýla")
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircleIcon(Ic.MUSIC, "Aýdym", Color(0xFFC4704F), 40.dp)
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(o.musicName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(clock(o.musicLen), color = Color.Gray, style = MaterialTheme.typography.labelSmall)
            }
            CircleIcon(Ic.PLUS, "Çalyş", size = 36.dp, onClick = pick)
            CircleIcon(Ic.TRASH, "Aýyr", Color(0xFFE5503C), 36.dp, onClick = { set(o.copy(music = null)) })
        }
        var peaks by remember(uri) { mutableStateOf<List<Float>?>(null) }
        LaunchedEffect(uri) { peaks = waveform(ctx, uri, o.musicLen) }
        val length = o.musicLen.coerceAtLeast(1)
        val max = maxOf(0L, length - 1000)
        var start by remember(uri, o.musicStart) { mutableLongStateOf(o.musicStart) }
        val now by rememberUpdatedState(o)
        fun at(x: Float, w: Int) = (x / w * length).toLong().coerceIn(0L, max)
        Canvas(Modifier.fillMaxWidth().height(56.dp)
            .pointerInput(uri) { detectTapGestures { set(now.copy(musicStart = at(it.x, size.width))) } }
            .pointerInput(uri) {
                detectHorizontalDragGestures(onDragEnd = { set(now.copy(musicStart = start)) }) { change, dx ->
                    change.consume()
                    start = (start + (dx / size.width * length).toLong()).coerceIn(0L, max)
                }
            }) {
            val list = peaks ?: List(160) { 0f }
            val step = size.width / list.size
            val from = size.width * start / length
            val to = from + size.width * minOf(duration, length - start) / length
            drawRoundRect(Color(0x337C5CFF), Offset(from, 0f), Size(to - from, size.height), CornerRadius(6.dp.toPx()))
            list.forEachIndexed { i, p ->
                val x = i * step
                val h = maxOf(2.dp.toPx(), p * size.height)
                drawRect(if (x in from..to) Color(0xFF9D85FF) else Color(0xFF55555C), Offset(x, (size.height - h) / 2), Size(step * 0.65f, h))
            }
            drawRect(Color.White, Offset(from, 0f), Size(2.dp.toPx(), size.height))
        }
        Text(if (peaks == null) "Ses tolkuny taýýarlanýar..." else "Başlaýan ýeri: ${clock(start)}  (süýşüriň)",
            color = Color.Gray, style = MaterialTheme.typography.labelSmall)
        Volume("Aýdymyň sesi", o.musicVol) { set(o.copy(musicVol = it)) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(o.fadeIn, { set(o.copy(fadeIn = !o.fadeIn)) }, { Text("Ýuwaş başlasyn") })
            FilterChip(o.fadeOut, { set(o.copy(fadeOut = !o.fadeOut)) }, { Text("Ýuwaş gutarsyn") })
        }
    }
    if (hasVideo) Volume("Wideonyň sesi", o.videoVol) { set(o.copy(videoVol = it)) }
}

@Composable
private fun Volume(title: String, value: Float, set: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.width(110.dp), style = MaterialTheme.typography.labelMedium)
        Slider(value, set, Modifier.weight(1f))
        Text("${(value * 100).toInt()}%", Modifier.width(44.dp).padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
    }
}
