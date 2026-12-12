@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as ACanvas
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.TextureView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.common.util.Size
import androidx.media3.effect.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.*
import androidx.media3.transformer.Composition
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.*
import java.io.File

class Media(val uri: Uri, val ratio: Float, val duration: Long, val photo: Bitmap? = null)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { App() }
            }
        }
    }
}

private fun loadVideo(ctx: Context, uri: Uri): Media {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(ctx, uri)
        fun num(k: Int) = r.extractMetadata(k)?.toLongOrNull() ?: 0
        var w = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toFloat()
        var h = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toFloat()
        if (num(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L) w = h.also { h = w }
        return Media(uri, w / h, num(MediaMetadataRetriever.METADATA_KEY_DURATION))
    } finally { r.release() }
}

private fun loadPhoto(ctx: Context, uri: Uri): Media {
    val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val k = minOf(1f, 1920f / maxOf(info.size.width, info.size.height))
        d.setTargetSize((info.size.width * k).toInt() / 2 * 2, (info.size.height * k).toInt() / 2 * 2)
    }
    val f = File(ctx.cacheDir, "photo.jpg")
    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    return Media(Uri.fromFile(f), bmp.width.toFloat() / bmp.height, 5000, bmp)
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var media by remember { mutableStateOf<Media?>(null) }
    var style by remember { mutableStateOf(Style()) }

    fun open(uri: Uri?, photo: Boolean) {
        if (uri == null) return
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { if (photo) loadPhoto(ctx, uri) else loadVideo(ctx, uri) } }
                .onSuccess { style = style.copy(start = 0, end = it.duration); media = it }
                .onFailure { Toast.makeText(ctx, "Faýl açylmady", Toast.LENGTH_LONG).show() }
        }
    }
    val video = rememberLauncherForActivityResult(PickVisualMedia()) { open(it, false) }
    val photo = rememberLauncherForActivityResult(PickVisualMedia()) { open(it, true) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ video.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }) { Text("Wideo saýla") }
            Button({ photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }) { Text("Foto saýla") }
        }
        media?.let { m -> key(m) { Editor(m, style) { style = it } } }
    }
}

@Composable
fun Editor(m: Media, s: Style, change: (Style) -> Unit) {
    val ctx = LocalContext.current
    var time by remember { mutableLongStateOf(0) }
    var seconds by remember { mutableFloatStateOf(5f) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var job by remember { mutableStateOf<Transformer?>(null) }
    val duration = if (m.photo != null) (seconds * 1000).toLong() else m.duration
    val player = remember {
        if (m.photo != null) null else ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(m.uri))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
            play()
        }
    }
    DisposableEffect(Unit) { onDispose { player?.release(); job?.cancel() } }
    LaunchedEffect(duration) {
        val begin = System.currentTimeMillis()
        while (true) {
            withFrameMillis { }
            time = player?.currentPosition ?: ((System.currentTimeMillis() - begin) % duration.coerceAtLeast(1))
        }
    }

    Box(Modifier.heightIn(max = 400.dp).aspectRatio(m.ratio)) {
        if (m.photo != null) Image(m.photo.asImageBitmap(), null, Modifier.fillMaxSize())
        else AndroidView({ c -> TextureView(c).also { player?.setVideoTextureView(it) } }, Modifier.fillMaxSize())
        Canvas(Modifier.matchParentSize()) {
            drawIntoCanvas { drawOverlay(it.nativeCanvas, size.width, size.height, s, time) }
        }
    }
    if (player != null) OutlinedButton({ if (player.isPlaying) player.pause() else player.play() }) { Text("Oýnat / Duruz") }

    OutlinedTextField(s.text, { change(s.copy(text = it)) }, Modifier.fillMaxWidth(), label = { Text("Tekst") })
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Anim.entries.forEach { a -> FilterChip(s.anim == a, { change(s.copy(anim = a)) }, { Text(a.title) }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(0xFFE91E63, 0xFF2196F3, 0xFF4CAF50, 0xFFFF9800, 0xFF9C27B0).forEach { v ->
            val selected = s.highlight == v.toInt()
            Box(Modifier.size(40.dp).background(androidx.compose.ui.graphics.Color(v), CircleShape)
                .border(if (selected) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                .clickable { change(s.copy(highlight = v.toInt())) })
        }
    }
    if (m.photo != null) {
        Text("Wideonyň uzynlygy: ${seconds.toInt()} sek")
        Slider(seconds, { seconds = it.toInt().toFloat(); change(s.copy(start = 0, end = it.toInt() * 1000L)) }, valueRange = 2f..60f)
    }
    Text("Tekstiň wagty: %.1f – %.1f sek".format(s.start / 1000f, s.end / 1000f))
    RangeSlider(s.start.toFloat()..s.end.toFloat(),
        { change(s.copy(start = it.start.toLong(), end = it.endInclusive.toLong())) },
        valueRange = 0f..duration.toFloat().coerceAtLeast(1f))
    Text("Ölçegi")
    Slider(s.size, { change(s.copy(size = it)) }, valueRange = 0.04f..0.16f)
    Text("Beýikligi")
    Slider(s.y, { change(s.copy(y = it)) }, valueRange = 0.1f..0.9f)

    val p = progress
    if (p == null) Button({
        player?.pause()
        progress = 0
        job = export(ctx, m, s, duration) { ok ->
            progress = null
            Toast.makeText(ctx, if (ok) "Saklandy: Movies/TextWideo" else "Ýalňyşlyk boldy", Toast.LENGTH_LONG).show()
        }
    }, Modifier.fillMaxWidth()) { Text("Wideony sakla") }
    else {
        Text("Taýýarlanýar: $p%")
        LinearProgressIndicator({ p / 100f }, Modifier.fillMaxWidth())
        LaunchedEffect(Unit) {
            val h = ProgressHolder()
            while (true) {
                if (job?.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) progress = h.progress
                delay(300)
            }
        }
    }
}

private class TextOverlayBitmap(val s: Style) : BitmapOverlay() {
    private lateinit var bmp: Bitmap
    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        bmp = Bitmap.createBitmap(videoSize.width, videoSize.height, Bitmap.Config.ARGB_8888)
    }
    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        bmp.eraseColor(0)
        drawOverlay(ACanvas(bmp), bmp.width.toFloat(), bmp.height.toFloat(), s, presentationTimeUs / 1000)
        return bmp
    }
}

private fun export(ctx: Context, m: Media, s: Style, duration: Long, done: (Boolean) -> Unit): Transformer {
    val out = File(ctx.cacheDir, "out.mp4").apply { delete() }
    val item = MediaItem.Builder().setUri(m.uri)
    if (m.photo != null) item.setImageDurationMs(duration)
    val edited = EditedMediaItem.Builder(item.build())
        .setEffects(Effects(emptyList(), listOf(OverlayEffect(ImmutableList.of<TextureOverlay>(TextOverlayBitmap(s))))))
    if (m.photo != null) edited.setDurationUs(duration * 1000).setFrameRate(30)
    val t = Transformer.Builder(ctx).setVideoMimeType(MimeTypes.VIDEO_H264)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) {
                CoroutineScope(Dispatchers.Main).launch {
                    done(withContext(Dispatchers.IO) { runCatching { save(ctx, out) }.isSuccess })
                }
            }
            override fun onError(composition: Composition, result: ExportResult, e: ExportException) = done(false)
        }).build()
    t.start(edited.build(), out.absolutePath)
    return t
}

private fun save(ctx: Context, file: File) {
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, "text_${System.currentTimeMillis()}.mp4")
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/TextWideo")
    }
    val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
    ctx.contentResolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
    file.delete()
}
