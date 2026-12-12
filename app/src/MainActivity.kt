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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File

class Media(val uri: Uri, val ratio: Float, val duration: Long, val photos: List<Bitmap>? = null)

data class Options(
    val ratio: Float = 0f, val res: Int = 720, val from: Long = 0, val to: Long = 0,
    val music: Uri? = null, val mute: Boolean = false, val trans: Trans = Trans.FADE, val seconds: Int = 3,
)

fun outSize(m: Media, o: Options): Pair<Int, Int> {
    val r = if (o.ratio > 0f) o.ratio else m.ratio
    val w = if (r >= 1f) (o.res * r).toInt() else o.res
    val h = if (r >= 1f) o.res else (o.res / r).toInt()
    return w / 2 * 2 to h / 2 * 2
}

fun clip(m: Media, o: Options) = MediaItem.Builder().setUri(m.uri).setClippingConfiguration(
    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(o.from).setEndPositionMs(o.to).build()).build()

class Editor : ViewModel() {
    var media by mutableStateOf<Media?>(null)
    var options by mutableStateOf(Options())
    var time by mutableLongStateOf(0)
    var id = ""
    val blocks = Blocks()
    val history = mutableStateListOf<List<Style>>()
    private val lock = Mutex()

    fun newId() { id = System.currentTimeMillis().toString() }

    // üýtgeşmeler awtomatik saklanýar
    fun autosave(ctx: Context, onError: (String) -> Unit) {
        val m = media ?: return
        val key = id
        val list = blocks.list
        val o = options
        viewModelScope.launch(Dispatchers.IO) {
            lock.withLock {
                runCatching { saveProject(ctx, key, m, list, o) }
                    .onFailure { withContext(Dispatchers.Main) { onError("Awtosaklama şowsuz: ${it.message}") } }
            }
        }
    }
}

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

class Blocks {
    var list by mutableStateOf(listOf(Style()))
    var index by mutableIntStateOf(0)
    var current: Style
        get() = list[index]
        set(v) { list = list.toMutableList().also { it[index] = v } }
    fun reset(first: Style) { index = 0; list = listOf(first) }
}

private enum class Tab(val icon: String, val title: String, val color: Long) {
    TEXT("T+", "Tekst", 0xFF82B374), LOOK("Aa", "Stil", 0xFFD4C95A), ANIM("≈", "Animasiýa", 0xFF4DB6A0),
    SOUND("♪", "Ses", 0xFFC4704F), CUT("✂\uFE0E", "Wagt", 0xFFE0A76C), SIZE("▭", "Ölçeg", 0xFFC97B8A),
    SAVE("✓", "Sakla", 0xFF82B374)
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm: Editor = viewModel()
    var media by vm::media
    val blocks = vm.blocks
    var style by blocks::current
    var playing by remember { mutableStateOf(true) }
    val history = vm.history
    var sync by remember { mutableStateOf<List<Long>?>(null) }
    var begin by remember { mutableLongStateOf(0) }
    var tab by remember { mutableStateOf<Tab?>(null) }
    var time by vm::time
    var o by vm::options
    val progress = Exporter.progress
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
                    blocks.reset(style.copy(start = 0, end = it.duration, marks = null)); history.clear(); sync = null; playing = true; time = 0; vm.newId(); media = it
                }
                .onFailure { Exporter.message = "Faýl açylmady: ${it.message}" }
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
        if (player != null && m != null) { player.setMediaItem(clip(m, o)); player.prepare(); player.seekTo(time); player.play() }
    }
    LaunchedEffect(player, o.mute) { player?.volume = if (o.mute) 0f else 1f }
    val song = remember(o.music) {
        o.music?.let { ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(it)); repeatMode = Player.REPEAT_MODE_ONE; prepare() } }
    }
    DisposableEffect(song) { onDispose { song?.release() } }
    DisposableEffect(player) { onDispose { player?.release() } }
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
    fun pause() {
        if (player != null) player.pause() else playing = false
    }
    fun toggle() {
        if (player != null) { if (player.isPlaying) player.pause() else player.play() }
        else { begin = System.currentTimeMillis() - time; playing = !playing }
    }
    fun addText() {
        val from = time.coerceIn(0L, maxOf(0L, duration - 500))
        val new = style.copy(text = "Täze tekst", start = from, end = duration, x = 0.5f, y = 0.5f, marks = null)
        if (blocks.list.size == 1 && style.text.isBlank()) style = new
        else {
            blocks.list = blocks.list + new
            blocks.index = blocks.list.lastIndex
        }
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
    LaunchedEffect(m, blocks.list, o) {
        delay(1500)
        vm.autosave(ctx.applicationContext) { Exporter.message = it }
    }
    fun loadSaved(key: String) {
        tab = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { loadProject(ctx, key) } }
                .onSuccess {
                    vm.id = key; o = it.options; blocks.index = 0; blocks.list = it.blocks
                    history.clear(); sync = null; playing = true; time = 0; media = it.media
                }
                .onFailure { Exporter.message = "Taslama açylmady: ${it.message}" }
        }
    }
    fun close() {
        vm.autosave(ctx.applicationContext) { Exporter.message = it }
        player?.pause(); song?.pause()
        tab = null; sync = null; history.clear(); media = null; o = Options()
    }
    BackHandler(m != null) {
        if (tab != null) tab = null else if (sync != null) sync = null else if (progress == null) close()
    }
    Scaffold { pad ->
        Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (m == null) {
                var projects by remember { mutableStateOf(listProjects(ctx)) }
                LaunchedEffect(Unit) { delay(800); projects = listProjects(ctx) }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("TextWideo", style = MaterialTheme.typography.headlineMedium)
                    Button(::pickVideo, Modifier.fillMaxWidth().height(72.dp)) { Text("＋ Täze wideo") }
                    FilledTonalButton(::pickPhoto, Modifier.fillMaxWidth().height(72.dp)) { Text("＋ Täze foto (10 çenli)") }
                    if (projects.isNotEmpty()) Text("Taslamalar", style = MaterialTheme.typography.titleMedium)
                    projects.forEach { (key, name) ->
                        Card({ loadSaved(key) }, Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(name, Modifier.weight(1f))
                                TextButton({ deleteProject(ctx, key); projects = listProjects(ctx) }) { Text("Poz") }
                            }
                        }
                    }
                }
            } else key(m) {
                val (ow, oh) = outSize(m, o)
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(::close, enabled = progress == null) { Text("←", style = MaterialTheme.typography.headlineSmall) }
                    Spacer(Modifier.weight(1f))
                    Button({ tab = Tab.SAVE }, enabled = progress == null && sync == null) { Text("Sakla") }
                }
                progress?.let {
                    Text("Taýýarlanýar: $it%")
                    LinearProgressIndicator({ it / 100f }, Modifier.fillMaxWidth())
                    TextButton({ Exporter.cancel() }) { Text("Ýatyr") }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.aspectRatio(ow.toFloat() / oh)
                    .background(androidx.compose.ui.graphics.Color.Black)
                    .textGestures(blocks, { time }, { sync != null || Exporter.progress != null },
                        onEdit = { tab = Tab.TEXT }, onTap = { toggle() })) {
                    if (m.photos == null) AndroidView({ c -> TextureView(c) },
                        Modifier.align(Alignment.Center).aspectRatio(m.ratio), update = { player?.setVideoTextureView(it) })
                    Canvas(Modifier.matchParentSize()) {
                        drawIntoCanvas { c ->
                            m.photos?.let { drawSlides(c.nativeCanvas, size.width, size.height, it, o.seconds * 1000L, time, o.trans) }
                            blocks.list.forEachIndexed { i, b ->
                                val shown = if (i == blocks.index && sync != null) b.copy(marks = sync) else b
                                drawOverlay(c.nativeCanvas, size.width, size.height, shown, time)
                            }
                            if (sync == null && progress == null)
                                drawFrame(c.nativeCanvas, size.width, size.height, blocks.current, time, 14.dp.toPx())
                        }
                    }
                }
                }
                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(::undo, enabled = history.isNotEmpty() && progress == null && sync == null) { Text("↩", style = MaterialTheme.typography.headlineSmall) }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TextButton(::toggle) { Text("⏯\uFE0E  %.1f / %.1f".format(time / 1000f, duration / 1000f)) }
                    }
                    TextButton(::addText, enabled = progress == null && sync == null) { Text("＋ Tekst") }
                }
                val marks = sync
                if (marks != null) {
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
                val current = tab
                if (current == null) {
                    Timeline(m, o.from, blocks, duration, { time }, sync == null && progress == null, ::pause, ::seek)
                    if (sync == null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp)) {
                        Tab.entries.filter { it != Tab.SAVE }.forEach { t ->
                            Column(Modifier.width(76.dp).clickable(enabled = progress == null) { tab = t }.padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(t.icon, color = androidx.compose.ui.graphics.Color(t.color), style = MaterialTheme.typography.headlineSmall)
                                Text(t.title, color = androidx.compose.ui.graphics.Color(t.color), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                } else Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(current.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            TextButton({ tab = null }) { Text("✓ Taýýar") }
                        }
                        val s = style
                        when (current) {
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
                }
                Tab.ANIM -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Anim.entries.forEach { a -> FilterChip(s.anim == a, { style = s.copy(anim = a) }, { Text(a.title) }) }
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
                Tab.CUT -> {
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
                Tab.SOUND -> {
                    Button({ music.launch(arrayOf("audio/*")) }, Modifier.fillMaxWidth()) { Text("Aýdym / ses goş") }
                    if (o.music != null) TextButton({ o = o.copy(music = null) }) { Text("Goşulan sesi aýyr") }
                    if (m.photos == null) FilterChip(o.mute, { o = o.copy(mute = !o.mute) }, { Text("Wideonyň sesini öçür") })
                }
                Tab.SIZE -> {
                    Text("Ekran ölçegi")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Asyl" to 0f, "9:16" to 9f / 16, "1:1" to 1f, "16:9" to 16f / 9).forEach { (name, r) ->
                            FilterChip(o.ratio == r, { o = o.copy(ratio = r) }, { Text(name) })
                        }
                    }
                }
                Tab.SAVE -> {
                    Text("Hili")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(360, 480, 720, 1080).forEach { q -> FilterChip(o.res == q, { o = o.copy(res = q) }, { Text("${q}p") }) }
                    }
                    Button({
                        if (m != null) {
                            tab = null
                            player?.pause()
                            song?.pause()
                            Exporter.start(ctx, m, blocks.list, o, duration)
                        }
                    }, Modifier.fillMaxWidth()) { Text("Wideony sakla") }
                }
                        }
                    }
                }
            }
        }
    }

    Exporter.message?.let {
        AlertDialog(onDismissRequest = { Exporter.message = null }, text = { Text(it) },
            confirmButton = { TextButton({ Exporter.message = null }) { Text("Bolýar") } })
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

