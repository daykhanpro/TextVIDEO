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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.common.Effect
import androidx.media3.common.util.Size
import androidx.media3.effect.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.*
import androidx.media3.transformer.Composition
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.*
import java.io.File

class Media(val uri: Uri, val ratio: Float, val duration: Long, val photos: List<Bitmap>? = null)

data class Options(
    val ratio: Float = 0f, val res: Int = 720, val from: Long = 0, val to: Long = 0,
    val music: Uri? = null, val mute: Boolean = false, val trans: Trans = Trans.FADE, val seconds: Int = 3,
)

private fun outSize(m: Media, o: Options): Pair<Int, Int> {
    val r = if (o.ratio > 0f) o.ratio else m.ratio
    val w = if (r >= 1f) (o.res * r).toInt() else o.res
    val h = if (r >= 1f) o.res else (o.res / r).toInt()
    return w / 2 * 2 to h / 2 * 2
}

private fun clip(m: Media, o: Options) = MediaItem.Builder().setUri(m.uri).setClippingConfiguration(
    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(o.from).setEndPositionMs(o.to).build()).build()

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

fun loadVideo(ctx: Context, uri: Uri): Media {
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

fun loadPhotos(ctx: Context, uris: List<Uri>): Media {
    val list = uris.map { uri ->
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val k = minOf(1f, 1440f / maxOf(info.size.width, info.size.height))
            d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
        }
    }
    return Media(Uri.EMPTY, list[0].width.toFloat() / list[0].height, list.size * 3000L, list)
}

private class Blocks {
    var list by mutableStateOf(listOf(Style()))
    var index by mutableIntStateOf(0)
    var current: Style
        get() = list[index]
        set(v) { list = list.toMutableList().also { it[index] = v } }
    fun reset(first: Style) { index = 0; list = listOf(first) }
}

private enum class Tab(val icon: String, val title: String) {
    FILE("📁", "Faýl"), TEXT("✏️", "Tekst"), LOOK("🎨", "Stil"), TIME("⏱️", "Wagt"), SAVE("💾", "Sakla")
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var media by remember { mutableStateOf<Media?>(null) }
    val blocks = remember { Blocks() }
    var style by blocks::current
    var playing by remember { mutableStateOf(true) }
    val history = remember { mutableStateListOf<List<Style>>() }
    var saved by remember { mutableStateOf(hasProject(ctx)) }
    var sync by remember { mutableStateOf<List<Long>?>(null) }
    var begin by remember { mutableLongStateOf(0) }
    var tab by remember { mutableStateOf<Tab?>(null) }
    var time by remember { mutableLongStateOf(0) }
    var o by remember { mutableStateOf(Options()) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var job by remember { mutableStateOf<Transformer?>(null) }
    val m = media
    val duration = when {
        m == null -> 0L
        m.photos != null -> m.photos.size * o.seconds * 1000L
        else -> o.to - o.from
    }
    fun resize(length: Long) {
        blocks.list = blocks.list.map { it.copy(start = 0, end = length, marks = null) }
    }

    fun open(load: () -> Media) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { load() } }
                .onSuccess {
                    o = o.copy(from = 0, to = it.duration, seconds = 3)
                    blocks.reset(style.copy(start = 0, end = it.duration, marks = null)); history.clear(); sync = null; playing = true; media = it
                }
                .onFailure { Toast.makeText(ctx, "Faýl açylmady", Toast.LENGTH_LONG).show() }
        }
    }
    val video = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) open { loadVideo(ctx, uri) } }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        if (uris.isNotEmpty()) open { loadPhotos(ctx, uris) }
    }
    val music = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) o = o.copy(music = it) }
    val font = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val index = blocks.index
            val path = withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(ctx.filesDir, "font_${System.currentTimeMillis()}.ttf")
                    ctx.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
                    checkNotNull(android.graphics.Typeface.Builder(f).build())
                    f.absolutePath
                }.getOrNull()
            }
            if (path == null) Toast.makeText(ctx, "Şrift açylmady", Toast.LENGTH_LONG).show()
            else if (index in blocks.list.indices) {
                blocks.index = index
                style = style.copy(font = path)
            }
        }
    }
    fun pickVideo() { tab = null; video.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }
    fun pickPhoto() { tab = null; photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }

    val player = remember(m) {
        if (m == null || m.photos != null) null else ExoPlayer.Builder(ctx).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }
    LaunchedEffect(player, o.from, o.to) {
        if (player != null && m != null) { player.setMediaItem(clip(m, o)); player.prepare(); player.play() }
    }
    LaunchedEffect(player, o.mute) { player?.volume = if (o.mute) 0f else 1f }
    val song = remember(o.music) {
        o.music?.let { ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(it)); repeatMode = Player.REPEAT_MODE_ONE; prepare() } }
    }
    DisposableEffect(song) { onDispose { song?.release() } }
    DisposableEffect(player) { onDispose { player?.release() } }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    LaunchedEffect(player, duration, song) {
        begin = System.currentTimeMillis() - if (player == null) time.coerceIn(0L, maxOf(0L, duration - 1)) else 0L
        while (duration > 0) {
            withFrameMillis { }
            if (player != null) time = player.currentPosition
            else if (playing) time = (System.currentTimeMillis() - begin) % duration
            song?.let {
                val on = player?.isPlaying ?: (m != null && playing)
                if (it.playWhenReady != on) it.playWhenReady = on
                val d = it.duration
                if (d > 0 && kotlin.math.abs(it.currentPosition - time % d) > 300) it.seekTo(time % d)
            }
        }
    }
    fun seek(t: Long) {
        time = t
        if (player != null) player.seekTo(t) else begin = System.currentTimeMillis() - t
    }
    fun toggle() {
        if (player != null) { if (player.isPlaying) player.pause() else player.play() }
        else { begin = System.currentTimeMillis() - time; playing = !playing }
    }
    fun undo() {
        if (history.isEmpty()) return
        if (blocks.list == history.last() && history.size > 1) history.removeAt(history.lastIndex)
        blocks.index = blocks.index.coerceAtMost(history.last().lastIndex)
        blocks.list = history.last()
    }
    // 0.5 sekunt üýtgemese, taryha ýazylýar
    LaunchedEffect(blocks.list, m) {
        delay(500)
        if (m != null && history.lastOrNull() != blocks.list) {
            history.add(blocks.list)
            if (history.size > 50) history.removeAt(0)
        }
    }
    fun saveNow() {
        val current = media ?: return
        tab = null
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { saveProject(ctx, current, blocks.list, o) }.isSuccess }
            saved = hasProject(ctx)
            Toast.makeText(ctx, if (ok) "Taslama saklandy" else "Saklanmady", Toast.LENGTH_LONG).show()
        }
    }
    fun loadSaved() {
        tab = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { loadProject(ctx) } }
                .onSuccess {
                    o = it.options; blocks.index = 0; blocks.list = it.blocks
                    history.clear(); sync = null; playing = true; media = it.media
                }
                .onFailure { Toast.makeText(ctx, "Taslama açylmady", Toast.LENGTH_LONG).show() }
        }
    }
    LaunchedEffect(job) {
        val h = ProgressHolder()
        while (progress != null) {
            if (job?.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) progress = h.progress
            delay(300)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("TextWideo") }, actions = {
                TextButton(::undo, enabled = history.isNotEmpty() && progress == null && sync == null) { Text("↩ Yza") }
            })
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        enabled = progress == null && sync == null && (m != null || t == Tab.FILE),
                        icon = { Text(t.icon) }, label = { Text(t.title) },
                    )
                }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            progress?.let {
                Text("Taýýarlanýar: $it%")
                LinearProgressIndicator({ it / 100f }, Modifier.fillMaxWidth())
            }
            if (m == null) {
                Text("Başlamak üçin wideo ýa-da foto saýla")
                Button(::pickVideo) { Text("Wideo saýla") }
                OutlinedButton(::pickPhoto) { Text("Foto saýla") }
            } else key(m) {
                val (ow, oh) = outSize(m, o)
                Box(Modifier.heightIn(max = 420.dp).aspectRatio(ow.toFloat() / oh)
                    .background(androidx.compose.ui.graphics.Color.Black)
                    .clickable { toggle() }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val b = blocks.current
                            blocks.current = b.copy(
                                x = (b.x + pan.x / size.width).coerceIn(0f, 1f),
                                y = (b.y + pan.y / size.height).coerceIn(0f, 1f),
                                size = (b.size * zoom).coerceIn(0.03f, 0.25f))
                        }
                    }) {
                    if (m.photos == null) AndroidView({ c -> TextureView(c) },
                        Modifier.align(Alignment.Center).aspectRatio(m.ratio), update = { player?.setVideoTextureView(it) })
                    Canvas(Modifier.matchParentSize()) {
                        drawIntoCanvas { c ->
                            m.photos?.let { drawSlides(c.nativeCanvas, size.width, size.height, it, o.seconds * 1000L, time, o.trans) }
                            blocks.list.forEachIndexed { i, b ->
                                val shown = if (i == blocks.index && sync != null) b.copy(marks = sync) else b
                                drawOverlay(c.nativeCanvas, size.width, size.height, shown, time)
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(::toggle) { Text("⏯") }
                    Slider(time.toFloat(), { seek(it.toLong()) }, Modifier.weight(1f),
                        enabled = sync == null, valueRange = 0f..duration.toFloat().coerceAtLeast(1f))
                    Text(" %.1f / %.1f".format(time / 1000f, duration / 1000f))
                }
                val marks = sync
                if (marks == null) Text("Teksti süýşür, iki barmak bilen ulalt")
                else {
                    val list = words(style.text)
                    Button({
                        if (marks.isEmpty() || time > marks.last()) {
                            val new = marks + time
                            if (new.size < list.size) sync = new
                            else {
                                style = style.copy(marks = new, start = new.first(), end = minOf(duration, time + 1500))
                                sync = null
                            }
                        }
                    }, Modifier.fillMaxWidth().height(72.dp)) { Text("Bas: ${list.getOrElse(marks.size) { "" }}") }
                    TextButton({ sync = null }) { Text("Ýatyr") }
                }
            }
        }
    }

    val current = tab ?: return
    ModalBottomSheet(onDismissRequest = { tab = null }, scrimColor = androidx.compose.ui.graphics.Color.Transparent) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(current.title, style = MaterialTheme.typography.titleLarge)
            val s = style
            when (current) {
                Tab.FILE -> {
                    Button(::pickVideo, Modifier.fillMaxWidth()) { Text("Wideo saýla") }
                    OutlinedButton(::pickPhoto, Modifier.fillMaxWidth()) { Text("Fotolar saýla (10 çenli)") }
                    if (saved) OutlinedButton(::loadSaved, Modifier.fillMaxWidth()) { Text("Saklanan taslamany aç") }
                    if (m != null) {
                        Button(::saveNow, Modifier.fillMaxWidth()) { Text("Taslamany sakla") }
                        OutlinedButton({ music.launch(arrayOf("audio/*")) }, Modifier.fillMaxWidth()) { Text("Aýdym / ses goş") }
                        if (o.music != null) TextButton({ o = o.copy(music = null) }) { Text("Goşulan sesi aýyr") }
                        if (m.photos == null) FilterChip(o.mute, { o = o.copy(mute = !o.mute) }, { Text("Wideonyň sesini öçür") })
                    }
                }
                Tab.TEXT -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        blocks.list.indices.forEach { i ->
                            FilterChip(blocks.index == i, { blocks.index = i; seek(blocks.current.start) }, { Text("Tekst ${i + 1}") })
                        }
                        AssistChip({
                            val from = time.coerceIn(0, maxOf(0, duration - 500))
                            blocks.list = blocks.list + s.copy(text = "Täze tekst", start = from, end = duration, x = 0.5f, y = 0.5f, marks = null)
                            blocks.index = blocks.list.lastIndex
                        }, { Text("+ Goş") })
                        if (blocks.list.size > 1) AssistChip({
                            val rest = blocks.list.filterIndexed { i, _ -> i != blocks.index }
                            blocks.index = 0
                            blocks.list = rest
                        }, { Text("Poz") })
                    }
                    OutlinedTextField(s.text, { style = s.copy(text = it, marks = null) }, Modifier.fillMaxWidth(), label = { Text("Tekst") }, maxLines = 4)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Anim.entries.forEach { a -> FilterChip(s.anim == a, { style = s.copy(anim = a) }, { Text(a.title) }) }
                    }
                }
                Tab.LOOK -> {
                    Text("Taýýar şablonlar")
                    val base = s.copy(color = -1, outline = false, neon = false, keep = false)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "Karaoke" to base.copy(anim = Anim.KARAOKE, highlight = 0xFFE91E63.toInt(), outline = true, keep = true),
                            "Neon" to base.copy(anim = Anim.FADE, highlight = 0xFF2196F3.toInt(), neon = true),
                            "Gutlag" to base.copy(anim = Anim.BOUNCE, color = 0xFFFFEB3B.toInt(), outline = true, size = 0.11f),
                            "Sada" to base.copy(anim = Anim.FADE, size = 0.06f, y = 0.85f, x = 0.5f),
                        ).forEach { (name, t) -> AssistChip({ style = t }, { Text(name) }) }
                    }
                    Text("Tekst reňki")
                    Swatches(s.color) { style = s.copy(color = it) }
                    Text("Fon we neon reňki")
                    Swatches(s.highlight) { style = s.copy(highlight = it) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(s.outline, { style = s.copy(outline = !s.outline) }, { Text("Gyra") })
                        FilterChip(s.neon, { style = s.copy(neon = !s.neon) }, { Text("Neon") })
                        FilterChip(s.keep, { style = s.copy(keep = !s.keep) }, { Text("Okalany reňkli") })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ font.launch(arrayOf("*/*")) }) { Text("TTF şrift saýla") }
                        if (s.font != null) TextButton({ style = s.copy(font = null) }) { Text("Adaty") }
                    }
                    Text("Ölçegi")
                    Slider(s.size, { style = s.copy(size = it) }, valueRange = 0.03f..0.25f)
                    Text("Beýikligi")
                    Slider(s.y, { style = s.copy(y = it) }, valueRange = 0.1f..0.9f)
                }
                Tab.TIME -> {
                    if (m?.photos != null) {
                        Text("Her foto: ${o.seconds} sek")
                        Slider(o.seconds.toFloat(), {
                            if (it.toInt() != o.seconds) { o = o.copy(seconds = it.toInt()); resize(m.photos.size * it.toInt() * 1000L) }
                        }, valueRange = 2f..15f)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Trans.entries.forEach { t -> FilterChip(o.trans == t, { o = o.copy(trans = t) }, { Text(t.title) }) }
                        }
                    } else if (m != null) {
                        var cut by remember(o.from, o.to) { mutableStateOf(o.from.toFloat()..o.to.toFloat()) }
                        Text("Wideony kesmek: %.1f – %.1f sek".format(cut.start / 1000f, cut.endInclusive / 1000f))
                        RangeSlider(cut, { cut = it }, valueRange = 0f..m.duration.toFloat().coerceAtLeast(1f),
                            onValueChangeFinished = {
                                val a = cut.start.toLong(); val b = cut.endInclusive.toLong()
                                if (b - a >= 500) { o = o.copy(from = a, to = b); resize(b - a) } else { cut = o.from.toFloat()..o.to.toFloat() }
                            })
                    }
                    Text("Tekstiň wagty: %.1f – %.1f sek".format(s.start / 1000f, s.end / 1000f))
                    RangeSlider(s.start.toFloat()..s.end.toFloat(),
                        { style = s.copy(start = it.start.toLong(), end = it.endInclusive.toLong(), marks = null) },
                        valueRange = 0f..duration.toFloat().coerceAtLeast(1f))
                    Button({
                        if (words(s.text).isNotEmpty()) {
                            style = s.copy(anim = Anim.KARAOKE, marks = null, end = duration)
                            sync = emptyList()
                            tab = null
                            seek(s.start)
                            player?.play()
                            if (player == null) playing = true
                        }
                    }, Modifier.fillMaxWidth()) { Text("Sözme-söz sazla") }
                }
                Tab.SAVE -> {
                    Text("Ekran ölçegi")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Asyl" to 0f, "9:16" to 9f / 16, "1:1" to 1f, "16:9" to 16f / 9).forEach { (name, r) ->
                            FilterChip(o.ratio == r, { o = o.copy(ratio = r) }, { Text(name) })
                        }
                    }
                    Text("Hili")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(360, 480, 720, 1080).forEach { q -> FilterChip(o.res == q, { o = o.copy(res = q) }, { Text("${q}p") }) }
                    }
                    Button({
                        if (m != null) {
                            tab = null
                            player?.pause()
                            song?.pause()
                            progress = 0
                            job = export(ctx, m, blocks.list, duration, o) { ok ->
                                progress = null
                                Toast.makeText(ctx, if (ok) "Saklandy" else "Ýalňyşlyk boldy", Toast.LENGTH_LONG).show()
                            }
                        }
                    }, Modifier.fillMaxWidth()) { Text("Wideony sakla") }
                }
            }
        }
    }
}

@Composable
private fun Swatches(selected: Int, pick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0xFFFFFFFF, 0xFFFFEB3B, 0xFFE91E63, 0xFF2196F3, 0xFF4CAF50, 0xFFFF9800, 0xFF9C27B0, 0xFF000000).forEach { v ->
            val on = selected == v.toInt()
            Box(Modifier.size(36.dp).background(androidx.compose.ui.graphics.Color(v), CircleShape)
                .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                .clickable { pick(v.toInt()) })
        }
    }
}

private class SceneOverlay(val blocks: List<Style>, val photos: List<Bitmap>?, val o: Options) : BitmapOverlay() {
    private lateinit var bmp: Bitmap
    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        bmp = Bitmap.createBitmap(videoSize.width, videoSize.height, Bitmap.Config.ARGB_8888)
    }
    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        bmp.eraseColor(0)
        val c = ACanvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val time = presentationTimeUs / 1000
        photos?.let { drawSlides(c, w, h, it, o.seconds * 1000L, time, o.trans) }
        blocks.forEach { drawOverlay(c, w, h, it, time) }
        return bmp
    }
}

private fun export(ctx: Context, m: Media, s: List<Style>, duration: Long, o: Options, done: (Boolean) -> Unit): Transformer {
    val out = File(ctx.cacheDir, "out.mp4").apply { delete() }
    val (w, h) = outSize(m, o)
    val overlay: Effect = OverlayEffect(ImmutableList.of<TextureOverlay>(SceneOverlay(s, m.photos, o)))
    val edited = if (m.photos != null) {
        // fotolar üçin gara esasy kadr, suratlary overlay çyzýar
        val base = File(ctx.cacheDir, "base.png")
        val black = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(-0x1000000) }
        base.outputStream().use { black.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val item = MediaItem.Builder().setUri(Uri.fromFile(base)).setImageDurationMs(duration).build()
        EditedMediaItem.Builder(item).setDurationUs(duration * 1000).setFrameRate(30)
            .setEffects(Effects(emptyList(), listOf(overlay)))
    } else {
        val fit: Effect = Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT)
        EditedMediaItem.Builder(clip(m, o)).setRemoveAudio(o.mute)
            .setEffects(Effects(emptyList(), listOf(fit, overlay)))
    }
    val sequences = mutableListOf(EditedMediaItemSequence.Builder(edited.build()).build())
    o.music?.let {
        val audio = EditedMediaItem.Builder(MediaItem.fromUri(it)).setRemoveVideo(true).build()
        sequences += EditedMediaItemSequence.Builder(audio).setIsLooping(true).build()
    }
    val t = Transformer.Builder(ctx).setVideoMimeType(MimeTypes.VIDEO_H264)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) {
                CoroutineScope(Dispatchers.Main).launch {
                    done(withContext(Dispatchers.IO) { runCatching { save(ctx, out) }.isSuccess })
                }
            }
            override fun onError(composition: Composition, result: ExportResult, e: ExportException) = done(false)
        }).build()
    t.start(Composition.Builder(sequences).build(), out.absolutePath)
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
