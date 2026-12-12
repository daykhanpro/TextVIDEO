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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import kotlin.math.roundToInt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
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
    val music: Uri? = null, val musicName: String = "", val musicLen: Long = 0, val musicStart: Long = 0,
    val musicVol: Float = 1f, val videoVol: Float = 1f, val fadeIn: Boolean = false, val fadeOut: Boolean = false, val trans: Trans = Trans.FADE, val secs: List<Int> = emptyList(),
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

    var photosRev = 0 // foto sanawy üýtgände ulanylýar, saklananda täzeden ýazylýar
    private var savedRev = 0

    fun newId() { id = System.currentTimeMillis().toString(); savedRev = photosRev }
    fun use(key: String) { id = key; savedRev = photosRev }

    // üýtgeşmeler awtomatik saklanýar
    fun autosave(ctx: Context, onError: (String) -> Unit) {
        val m = media ?: return
        val key = id
        val list = blocks.list
        val o = options
        val rev = photosRev
        val rewrite = rev != savedRev
        viewModelScope.launch(Dispatchers.IO) {
            lock.withLock {
                runCatching { saveProject(ctx, key, m, list, o, rewrite) }
                    .onSuccess { withContext(Dispatchers.Main) { savedRev = rev } }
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
    var selected by mutableStateOf(false) // çarçuwa diňe tekste basylanda görünýär
    var current: Style
        get() = list[index]
        set(v) { list = list.toMutableList().also { it[index] = v } }
    fun reset(first: Style) { index = 0; list = listOf(first); selected = false }
    fun select(i: Int) { index = i; selected = true }

    fun remove() {
        selected = false
        if (list.size > 1) {
            val i = index
            index = (i - 1).coerceAtLeast(0)
            list = list.filterIndexed { n, _ -> n != i }
        } else current = current.copy(text = "", marks = null)
    }

    fun duplicate() {
        val s = current
        list = list + s.copy(y = (s.y + 0.1f).coerceAtMost(1f))
        select(list.lastIndex)
    }
}

private enum class Tab(val icon: String, val title: String, val color: Long) {
    TEXT(Ic.TEXT, "Täze tekst", 0xFF82B374),
    SOUND(Ic.MUSIC, "Ses", 0xFFC4704F), CUT(Ic.CUT, "Kesmek", 0xFFE0A76C), SIZE(Ic.SIZE, "Ölçeg", 0xFFC97B8A),
    SAVE(Ic.CHECK, "Sakla", 0xFF82B374)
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
    val future = remember { mutableStateListOf<List<Style>>() }
    var restored by remember { mutableStateOf<List<Style>?>(null) }
    var sync by remember { mutableStateOf<List<Long>?>(null) }
    var begin by remember { mutableLongStateOf(0) }
    var tab by remember { mutableStateOf<Tab?>(null) }
    var time by vm::time
    var o by vm::options
    val progress = Exporter.progress
    val m = media
    val duration = when {
        m == null -> 0L
        m.photos != null -> o.secs.sum() * 1000L
        else -> o.to - o.from
    }
    fun resize(length: Long) {
        blocks.list = blocks.list.map { it.copy(start = 0, end = length, marks = null) }
    }

    var picked by remember { mutableIntStateOf(0) } // saýlanan foto

    // diňe i-nji fotonyň wagty üýtgeýär (ms = 0 bolsa pozulýar), tekstler öz suratynda galýar
    fun retime(i: Int, ms: Long) {
        val from = photoStart(o.secs, i)
        val old = o.secs[i] * 1000L
        val total = o.secs.sum() * 1000L - old + ms
        fun map(t: Long) = when {
            t <= from -> t
            t >= from + old -> t - old + ms
            else -> from + (t - from) * ms / old
        }
        blocks.list = blocks.list.map { b ->
            val start = map(b.start).coerceIn(0L, maxOf(0L, total - 500))
            b.copy(start = start, end = map(b.end).coerceIn(minOf(total, start + 500), total), marks = b.marks?.map { map(it) })
        }
        history.clear(); future.clear(); sync = null
    }
    fun setSeconds(i: Int, n: Int) {
        if (media?.photos == null || i !in o.secs.indices) return
        val v = n.coerceIn(1, 60)
        if (v == o.secs[i]) return
        retime(i, v * 1000L)
        o = o.copy(secs = o.secs.mapIndexed { x, sec -> if (x == i) v else sec })
        time = photoStart(o.secs, i) + if (i > 0) 600 else 0
    }
    fun removePhoto(i: Int) {
        val cur = media ?: return
        val list = cur.photos ?: return
        if (list.size < 2 || i !in list.indices) return
        retime(i, 0)
        val rest = list.filterIndexed { x, _ -> x != i }
        o = o.copy(secs = o.secs.filterIndexed { x, _ -> x != i })
        picked = i.coerceAtMost(rest.lastIndex)
        time = photoStart(o.secs, picked)
        vm.photosRev++
        media = Media(cur.uri, cur.ratio, o.secs.sum() * 1000L, rest)
    }

    fun open(load: () -> Media) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { load() } }
                .onSuccess {
                    o = o.copy(from = 0, to = it.duration, secs = List(it.photos?.size ?: 0) { 3 })
                    blocks.reset(style.copy(text = "", start = 0, end = it.duration, marks = null)); history.clear(); future.clear(); sync = null; playing = true; time = 0; vm.newId(); media = it
                }
                .onFailure { Exporter.message = "Faýl açylmady: ${it.message}" }
        }
    }
    val video = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) open { loadVideo(ctx, uri) } }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        if (uris.isNotEmpty()) open { loadPhotos(ctx, uris) }
    }
    val addPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        val cur = media
        val old = cur?.photos
        if (uris.isNotEmpty() && cur != null && old != null) {
            val room = 10 - old.size
            if (uris.size > room) Toast.makeText(ctx, "Iň köp 10 surat bolýar", Toast.LENGTH_SHORT).show()
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { loadPhotos(ctx, uris.take(room)) } }
                    .onSuccess { added ->
                        val add = added.photos.orEmpty()
                        val ms = add.size * 3000L
                        // tekstler öz suratlary bilen galýar; başdan başlaýanlar başdan galýar
                        blocks.list = blocks.list.map { b ->
                            if (b.start == 0L && b.marks == null) b.copy(end = b.end + ms)
                            else b.copy(start = b.start + ms, end = b.end + ms, marks = b.marks?.map { it + ms })
                        }
                        vm.photosRev++
                        history.clear(); future.clear(); sync = null; time = 0
                        o = o.copy(secs = List(add.size) { 3 } + o.secs)
                        picked = 0
                        media = Media(cur.uri, cur.ratio, o.secs.sum() * 1000L, add + old)
                    }
                    .onFailure { Exporter.message = "Foto açylmady: ${it.message}" }
            }
        }
    }
    val music = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { songInfo(ctx, uri) } }
                .onSuccess { o = o.copy(music = uri, musicName = it.name, musicLen = it.length, musicStart = 0) }
                .onFailure { Exporter.message = "Aýdym açylmady: ${it.message}" }
        }
    }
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
    fun addPhotoAtStart() {
        val n = media?.photos?.size ?: return
        if (n >= 10) Toast.makeText(ctx, "Iň köp 10 surat bolýar", Toast.LENGTH_SHORT).show()
        else addPhotos.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    }

    val player = remember(m) {
        if (m == null || m.photos != null) null else ExoPlayer.Builder(ctx).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }
    LaunchedEffect(player, o.from, o.to) {
        if (player != null && m != null) { player.setMediaItem(clip(m, o)); player.prepare(); player.seekTo(time); player.play() }
    }
    LaunchedEffect(player, o.videoVol) { player?.volume = o.videoVol }
    val song = remember(o.music, o.musicStart) {
        o.music?.let { ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.Builder().setUri(it).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(o.musicStart).build()).build()); repeatMode = Player.REPEAT_MODE_ONE; prepare() } }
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
                it.volume = o.musicVol * fadeGain(time, duration, o)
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
    fun startSync() {
        val t = style
        if (words(t.text).isEmpty()) return
        style = t.copy(anim = Anim.KARAOKE, marks = null, end = duration)
        sync = emptyList()
        tab = null
        seek(t.start)
        player?.play()
        if (player == null) playing = true
    }
    var page by remember { mutableIntStateOf(0) }
    var backup by remember { mutableStateOf<List<Style>?>(null) } // ✕ üçin
    fun editText() { backup = blocks.list; page = 0; pause(); tab = Tab.TEXT }
    fun cancelText() {
        backup?.let { blocks.index = blocks.index.coerceAtMost(it.lastIndex); blocks.list = it }
        blocks.selected = false
        tab = null
    }
    // ✕ çarçuwa bilen pozulsa, redaktor ýapylýar
    LaunchedEffect(blocks.selected) { if (!blocks.selected && tab == Tab.TEXT) tab = null }
    // foto basylanda: şol fotonyň paneli açylýar
    fun pickOne(i: Int) {
        picked = i
        tab = Tab.CUT
        pause()
        seek(photoStart(o.secs, i) + if (i > 0) 600 else 0)
    }
    fun addText() {
        val from = time.coerceIn(0L, maxOf(0L, duration - 500))
        val new = style.copy(text = "", start = from, end = duration, x = 0.5f, y = 0.5f, marks = null)
        backup = blocks.list
        page = 0
        pause()
        if (blocks.list.size == 1 && style.text.isBlank()) style = new
        else {
            blocks.list = blocks.list + new
            blocks.index = blocks.list.lastIndex
        }
        blocks.selected = true
        tab = Tab.TEXT
    }
    // ýazylman galan boş tekst panel ýapylanda aýrylýar
    LaunchedEffect(tab) {
        if (tab != Tab.TEXT && blocks.list.size > 1 && blocks.list.any { it.text.isBlank() }) {
            val rest = blocks.list.filter { it.text.isNotBlank() }.ifEmpty { listOf(blocks.current) }
            blocks.index = 0
            blocks.list = rest
            blocks.selected = false
        }
    }
    fun undo() {
        if (history.isEmpty()) return
        if (blocks.list == history.last() && history.size > 1) history.removeAt(history.lastIndex)
        if (blocks.list != history.last()) future.add(blocks.list)
        blocks.index = blocks.index.coerceAtMost(history.last().lastIndex)
        restored = history.last()
        blocks.list = history.last()
    }
    fun redo() {
        if (future.isEmpty()) return
        val next = future.removeAt(future.lastIndex)
        blocks.index = blocks.index.coerceAtMost(next.lastIndex)
        restored = next
        blocks.list = next
    }
    LaunchedEffect(blocks.list) { if (blocks.list !== restored) future.clear() }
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
                    vm.use(key); o = it.options; blocks.index = 0; blocks.list = it.blocks; blocks.selected = false
                    history.clear(); future.clear(); sync = null; playing = true; time = 0; media = it.media
                }
                .onFailure { Exporter.message = "Taslama açylmady: ${it.message}" }
        }
    }
    fun close() {
        vm.autosave(ctx.applicationContext) { Exporter.message = it }
        player?.pause(); song?.pause()
        tab = null; sync = null; blocks.selected = false; history.clear(); future.clear(); media = null; o = Options()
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
                    Button(::pickVideo, Modifier.fillMaxWidth().height(72.dp)) { LineIcon(Ic.VIDEO); Spacer(Modifier.width(10.dp)); Text("Täze wideo") }
                    FilledTonalButton(::pickPhoto, Modifier.fillMaxWidth().height(72.dp)) { LineIcon(Ic.PHOTO); Spacer(Modifier.width(10.dp)); Text("Täze foto (10 çenli)") }
                    if (projects.isNotEmpty()) Text("Taslamalar", style = MaterialTheme.typography.titleMedium)
                    projects.forEach { (key, name) ->
                        Card({ loadSaved(key) }, Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(name, Modifier.weight(1f))
                                CircleIcon(Ic.TRASH, "Poz", Color(0xFFE5503C), 36.dp, onClick = { deleteProject(ctx, key); projects = listProjects(ctx) })
                            }
                        }
                    }
                }
            } else key(m) {
                val (ow, oh) = outSize(m, o)
                val editing = tab == Tab.TEXT
                if (!editing) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton(progress == null, ::close)
                    Spacer(Modifier.weight(1f))
                    ExportButton(progress == null && sync == null) { tab = Tab.SAVE }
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
                        onEdit = ::editText,
                        editing = { tab == Tab.TEXT },
                        onTap = { if (tab == Tab.TEXT) Unit else if (blocks.selected && sync == null) blocks.selected = false else toggle() })) {
                    if (m.photos == null) AndroidView({ c -> TextureView(c) },
                        Modifier.align(Alignment.Center).aspectRatio(m.ratio), update = { player?.setVideoTextureView(it) })
                    Canvas(Modifier.matchParentSize().clipToBounds()) {
                        drawIntoCanvas { c ->
                            m.photos?.let { drawSlides(c.nativeCanvas, size.width, size.height, it, o.secs, time, o.trans) }
                            blocks.list.forEachIndexed { i, b ->
                                var shown = if (i == blocks.index && sync != null) b.copy(marks = sync) else b
                                var at = time
                                // ýazylýan tekst animasiýasyz, doly görünýär (animasiýa sahypasyndan başga)
                                if (editing && i == blocks.index && page != 4) {
                                    shown = b.copy(anim = Anim.BOUNCE, marks = null)
                                    at = b.start
                                }
                                drawOverlay(c.nativeCanvas, size.width, size.height, shown, at)
                            }
                            if (sync == null && progress == null && blocks.selected)
                                drawFrame(c.nativeCanvas, size.width, size.height, blocks.current, time, 14.dp.toPx(), editing)
                        }
                    }
                }
                }
                if (!editing) Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircleIcon(Ic.UNDO, "Yza al", size = 40.dp, enabled = history.isNotEmpty() && progress == null && sync == null, onClick = ::undo)
                    CircleIcon(Ic.REDO, "Gaýtala", size = 40.dp, enabled = future.isNotEmpty() && progress == null && sync == null, onClick = ::redo)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircleIcon(Ic.PLAY_PAUSE, "Oýnat", Color(0xFF7C5CFF), 44.dp, onClick = ::toggle)
                            Text("  %.1f / %.1f".format(time / 1000f, duration / 1000f))
                        }
                    }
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
                    Timeline(m, o.from, blocks, duration, { time }, sync == null && progress == null, ::pause, ::seek,
                        if (m.photos != null) ::addPhotoAtStart else null, o.secs, ::pickOne)
                    if (sync == null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp)) {
                        Tab.entries.filter { it != Tab.SAVE }.forEach { t ->
                            Column(Modifier.width(76.dp).clickable(enabled = progress == null) {
                                if (t == Tab.TEXT) addText()
                                else if (t == Tab.CUT && m.photos != null) pickOne(photoAt(o.secs, time))
                                else tab = t
                            }.padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                CircleIcon(if (t == Tab.CUT && m.photos != null) Ic.TIMER else t.icon, t.title,
                                    androidx.compose.ui.graphics.Color(t.color), 48.dp)
                                Text(if (t == Tab.CUT && m.photos != null) "Wagt" else t.title, color = androidx.compose.ui.graphics.Color(t.color), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                } else if (current == Tab.TEXT) TextEditor(blocks, page, { page = it }, { font.launch(arrayOf("*/*")) },
                    ::cancelText, { tab = null }, ::startSync)
                else Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (current == Tab.CUT && m.photos != null) "Wagt" else current.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            CircleIcon(Ic.CHECK, "Taýýar", Color(0xFF3F9B6B), 40.dp, onClick = { tab = null })
                        }
                        val s = style
                        when (current) {
                Tab.TEXT -> {}
                Tab.CUT -> {
                    if (m?.photos != null) {
                        val list = m.photos
                        val i = picked.coerceIn(0, list.lastIndex)
                        val sec = o.secs.getOrElse(i) { 3 }
                        var ask by remember { mutableStateOf(false) }
                        var del by remember { mutableStateOf(false) }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            list.forEachIndexed { x, b ->
                                Column(Modifier.clickable { pickOne(x) }, horizontalAlignment = Alignment.CenterHorizontally) {
                                    Image(b.asImageBitmap(), null, Modifier.size(56.dp)
                                        .border(if (x == i) 3.dp else 0.dp, if (x == i) Color(0xFF1DE9B6) else Color.Transparent),
                                        contentScale = ContentScale.Crop)
                                    Text("${o.secs.getOrElse(x) { 3 }} s", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}-nji fotonyň wagty: $sec s", Modifier.weight(1f))
                            CircleIcon(Ic.TRASH, "Poz", Color(0xFFE5503C), 40.dp, enabled = list.size > 1, onClick = { del = true })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Slider(sec.toFloat().coerceAtMost(15f), { setSeconds(i, it.roundToInt()) }, Modifier.weight(1f),
                                valueRange = 1f..15f, steps = 13)
                            PencilButton { ask = true }
                        }
                        if (ask) {
                            var input by remember { mutableStateOf(sec.toString()) }
                            AlertDialog(onDismissRequest = { ask = false },
                                title = { Text("Sazla") },
                                text = {
                                    OutlinedTextField(input, { input = it.filter(Char::isDigit).take(2) }, singleLine = true,
                                        label = { Text("Wagty (1–60)") }, suffix = { Text("s") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                },
                                confirmButton = { TextButton({ input.toIntOrNull()?.let { setSeconds(i, it) }; ask = false }) { Text("OK") } },
                                dismissButton = { TextButton({ ask = false }) { Text("Ýatyr") } })
                        }
                        if (del) AlertDialog(onDismissRequest = { del = false },
                            text = { Text("${i + 1}-nji foto pozulsynmy?") },
                            confirmButton = { TextButton({ del = false; removePhoto(i) }) { Text("Poz") } },
                            dismissButton = { TextButton({ del = false }) { Text("Ýatyr") } })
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
                }
                Tab.SOUND -> {
                    AudioPanel(o, duration, m.photos == null, { music.launch(arrayOf("audio/*")) }, { o = it })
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

// tegelek, ýumşak kölegeli ykjam düwme; nyşan Canvas bilen çyzylýar
@Composable
private fun RoundButton(color: Color, enabled: Boolean, label: String, onClick: () -> Unit, icon: DrawScope.() -> Unit) {
    val c = if (enabled) color else Color(0xFF3A3A3F)
    Box(Modifier.padding(6.dp).size(44.dp)
        .shadow(12.dp, CircleShape, ambientColor = c, spotColor = c)
        .background(c, CircleShape)
        .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
        .clickable(enabled = enabled, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(22.dp)) { icon() }
    }
}

private fun DrawScope.stroke(x1: Float, y1: Float, x2: Float, y2: Float) =
    drawLine(Color.White, Offset(size.width * x1, size.width * y1), Offset(size.width * x2, size.width * y2),
        2.5.dp.toPx(), StrokeCap.Round)

@Composable
private fun BackButton(enabled: Boolean, onClick: () -> Unit) =
    RoundButton(Color(0xFF45454F), enabled, "Yza", onClick) {
        stroke(0.9f, 0.5f, 0.12f, 0.5f)
        stroke(0.12f, 0.5f, 0.45f, 0.17f)
        stroke(0.12f, 0.5f, 0.45f, 0.83f)
    }

@Composable
private fun PencilButton(onClick: () -> Unit) =
    RoundButton(Color(0xFF45454F), true, "Sazla", onClick) {
        stroke(0.3f, 0.7f, 0.74f, 0.26f)
        stroke(0.62f, 0.14f, 0.86f, 0.38f)
        stroke(0.12f, 0.88f, 0.3f, 0.7f)
    }

@Composable
private fun ExportButton(enabled: Boolean, onClick: () -> Unit) =
    RoundButton(Color(0xFF7C5CFF), enabled, "Eksport", onClick) {
        // ýokaryk ok
        stroke(0.5f, 0.08f, 0.5f, 0.64f)
        stroke(0.5f, 0.08f, 0.28f, 0.3f)
        stroke(0.5f, 0.08f, 0.72f, 0.3f)
        // gap
        stroke(0.12f, 0.56f, 0.12f, 0.92f)
        stroke(0.12f, 0.92f, 0.88f, 0.92f)
        stroke(0.88f, 0.92f, 0.88f, 0.56f)
    }

@Composable
fun Swatches(selected: Int, pick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0xFFFFFFFF, 0xFFFFEB3B, 0xFFE91E63, 0xFF2196F3, 0xFF4CAF50, 0xFFFF9800, 0xFF9C27B0, 0xFF000000).forEach { v ->
            val on = selected == v.toInt()
            Box(Modifier.size(36.dp).background(androidx.compose.ui.graphics.Color(v), CircleShape)
                .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                .clickable { pick(v.toInt()) })
        }
    }
}

