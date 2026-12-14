@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.beehepbe.textwideo

import androidx.compose.ui.draw.clip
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File

const val MAX_PHOTOS = 30

class Media(val uri: Uri, val ratio: Float, val duration: Long, val photos: List<Bitmap>? = null)

data class Options(
    val ratio: Float = 0f, val res: Int = 720, val from: Long = 0, val to: Long = 0,
    val tracks: List<Track> = emptyList(),
    val musicVol: Float = 1f, val videoVol: Float = 1f, val fadeIn: Boolean = false, val fadeOut: Boolean = false, val fadeInSec: Float = 2f, val fadeOutSec: Float = 2f, val trans: Trans = Trans.FADE, val secs: List<Float> = emptyList(),
    val transSec: Float = 0.6f, val looks: List<Look> = emptyList(),
    val edgeIn: Boolean = false, val edgeOut: Boolean = false, // wideonyn basynda/ahyrynda gara fade
    val voice: Track? = null, // mikrofondan ýazylan ses
    val voiceVol: Float = 1f, val voiceFadeIn: Float = 0f, val voiceFadeOut: Float = 0f,
    val joins: List<Long> = emptyList(), // goşulan wideolaryň birleşen ýerleri (faýl wagty, ms)
    val speed: Float = 1f, // wideonyň tizligi (0.25x..4x)
    val vlook: Look = Look(), // wideonyň aýlanyşy (turn) we reňk sazlamasy
    val flipH: Boolean = false, val flipV: Boolean = false, // wideonyň aýnasy
)

fun outSize(m: Media, o: Options): Pair<Int, Int> {
    val r = if (o.ratio > 0f) o.ratio else m.shownRatio(o)
    val w = if (r >= 1f) (o.res * r).toInt() else o.res
    val h = if (r >= 1f) o.res else (o.res / r).toInt()
    return w / 2 * 2 to h / 2 * 2
}

fun clip(m: Media, o: Options) = MediaItem.Builder().setUri(m.uri).setClippingConfiguration(
    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(o.from).setEndPositionMs(o.to).build()).build()

private val mediaAudio = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

// taryhyň bir ädimi
class Shot(val blocks: List<Style>, val o: Options, val media: Media) {
    fun same(x: Shot) = blocks == x.blocks && media === x.media && o.copy(res = 0) == x.o.copy(res = 0)
}

// taryhdaky durli suratlaryn sany (identity boyunca)
fun distinctPhotos(shots: List<Shot>): Int {
    val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Bitmap, Boolean>())
    shots.forEach { sh -> sh.media.photos?.forEach { seen.add(it) } }
    return seen.size
}

class Editor : ViewModel() {
    var media by mutableStateOf<Media?>(null)
    var options by mutableStateOf(Options())
    var time by mutableLongStateOf(0)
    var id = ""
    val blocks = Blocks()
    val history = mutableStateListOf<Shot>()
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
        if (savedInstanceState == null) {
            val app = applicationContext
            val started = System.currentTimeMillis()
            kotlin.concurrent.thread {
                cleanFonts(app, started)
                app.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("merge_") }.forEach { it.delete() }
            }
        }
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

// surat kop bolsa, her suratyn uzyn tarapy kicelyar: jemi yat ~100 MB-dan gecmez
// total = taslamadaky suratlaryn jemi sany (goshulyanlar bilen)
fun photoSide(total: Int): Float {
    val pixels = 100_000_000f / 4f / maxOf(1, total)
    return kotlin.math.sqrt(pixels / 0.6f).coerceIn(960f, 1920f)
}

fun loadPhotos(ctx: Context, uris: List<Uri>, total: Int = uris.size): Media {
    val side = photoSide(total)
    val list = uris.map { uri ->
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val k = minOf(1f, side / maxOf(info.size.width, info.size.height))
            d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
        }
    }
    // ekran olcegi suratlaryn kopcilik ugry (dik/yatyk) boyunca; deň bolsa, birinji suratyn ugry
    val tall = list.filter { it.height > it.width }
    val wide = list.filter { it.height <= it.width }
    val lead = when {
        tall.size > wide.size -> tall
        wide.size > tall.size -> wide
        list[0].height > list[0].width -> tall
        else -> wide
    }.first()
    return Media(Uri.EMPTY, lead.width.toFloat() / lead.height, list.size * 3000L, list)
}

// iki wideony biri-biriniň yzyna goşýar (täzeden kodlanýar); netijesi cache-de saklanýar
fun mergeVideos(ctx: Context, first: MediaItem, second: MediaItem, ratio: Float, res: Int, out: File, done: (String?) -> Unit): Transformer {
    val w = (if (ratio >= 1f) (res * ratio).toInt() else res) / 2 * 2
    val h = (if (ratio >= 1f) res else (res / ratio).toInt()) / 2 * 2
    fun item(mi: MediaItem): EditedMediaItem {
        val fit: Effect = Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT)
        return EditedMediaItem.Builder(mi).setEffects(Effects(emptyList(), listOf(fit))).build()
    }
    val sequence = EditedMediaItemSequence.Builder(item(first), item(second)).build()
    val t = Transformer.Builder(ctx).setVideoMimeType(MimeTypes.VIDEO_H264)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) = done(null)
            override fun onError(composition: Composition, result: ExportResult, e: ExportException) =
                done("${e.errorCodeName}: ${e.cause?.message ?: e.message}")
        }).build()
    t.start(Composition.Builder(listOf(sequence)).build(), out.absolutePath)
    return t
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
    TEXT(Ic.TEXT, "Täze tekst", 0xFF82B374), STICKER(Ic.STICKER, "Stiker", 0xFF6C9BD1),
    SOUND(Ic.MUSIC, "Ses", 0xFFC4704F), CUT(Ic.CUT, "Kesmek", 0xFFE0A76C), EFFECT(Ic.FILTER, "Effekt", 0xFFB48ED6), SIZE(Ic.SIZE, "Ölçeg", 0xFFC97B8A),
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
    var playing by remember { mutableStateOf(false) }
    var stopAt by remember { mutableStateOf<Long?>(null) } // "Görmek" şu ýerde saklanýar
    val history = vm.history
    val future = remember { mutableStateListOf<Shot>() }
    var restored by remember { mutableStateOf<Shot?>(null) }
    var sync by remember { mutableStateOf<List<Long>?>(null) }
    var begin by remember { mutableLongStateOf(0) }
    var tab by remember { mutableStateOf<Tab?>(null) }
    var full by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var picked1 by remember { mutableIntStateOf(0) } // saýlanan aýdym, -1 = ses ýazgy
    var editSong by remember { mutableStateOf(false) }
    var recScreen by remember { mutableStateOf(false) }
    var recordAt by remember { mutableLongStateOf(0) } // ses ýazgynyň başlanýan wagty
    var draft by remember { mutableStateOf<Track?>(null) } // entek tassyklanmadyk ýazgy
    var count by remember { mutableIntStateOf(0) }
    var wait3 by remember { mutableStateOf(false) }
    val countJob = remember { arrayOfNulls<Job>(1) }
    val voiceRec = remember { VoiceRecorder() }
    var time by vm::time
    var o by vm::options
    val progress = Exporter.progress
    val m = media
    val duration = when {
        m == null -> 0L
        m.photos != null -> o.secs.totalMs()
        else -> o.to - o.from
    }
    // wideo kesilende tekstler öz kadrlarynda galýar, sözme-söz sazlama hem süýşýär
    fun trim(a: Long, b: Long) {
        if (a == o.from && b == o.to) return
        val shift = a - o.from
        val old = o.to - o.from
        val len = b - a
        blocks.list = blocks.list.map {
            // başdan başlaýan ýa-da soňuna çenli durýan tekst şeýleligine galýar
            val start = if (it.start == 0L && it.marks == null) 0L else (it.start - shift).coerceIn(0L, len - 500)
            val end = if (it.end >= old) len else (it.end - shift).coerceIn(start + 500, len)
            it.copy(start = start, end = end, marks = it.marks?.map { m -> m - shift })
        }
        o = o.copy(from = a, to = b)
        time = 0
        sync = null
    }

    // saýlaýjydan (aýdym, foto) gaýdyp gelende oýnalyş dowam etsin
    val pickerOpen = remember { booleanArrayOf(false) }
    val wasPlaying = remember { booleanArrayOf(false) }
    var loading by remember { mutableStateOf<String?>(null) } // wideo ýa-da taslama açylýarka görkezilýär
    var picked by remember { mutableIntStateOf(0) } // saýlanan foto
    var insertAt by remember { mutableIntStateOf(0) } // täze suratlaryň goşuljak orny

    // diňe i-nji fotonyň wagty üýtgeýär (ms = 0 bolsa pozulýar), tekstler öz suratynda galýar
    fun retime(i: Int, ms: Long) {
        val from = photoStart(o.secs, i)
        val old = o.secs[i].ms()
        val total = o.secs.totalMs() - old + ms
        fun map(t: Long) = when {
            t <= from -> t
            t >= from + old -> t - old + ms
            else -> from + (t - from) * ms / old
        }
        blocks.list = blocks.list.map { b ->
            val start = map(b.start).coerceIn(0L, maxOf(0L, total - 500))
            b.copy(start = start, end = map(b.end).coerceIn(minOf(total, start + 500), total), marks = b.marks?.map { map(it) })
        }
        sync = null
    }
    fun setSeconds(i: Int, n: Float) {
        if (media?.photos == null || i !in o.secs.indices) return
        val v = n.coerceAtLeast(MIN_SEC)
        if (v == o.secs[i]) return
        retime(i, v.ms())
        o = o.copy(secs = o.secs.mapIndexed { x, sec -> if (x == i) v else sec })
        if (!playing) time = photoShown(o, i) // oýnap durka plaýer bökmeýär
    }
    // hemme surata birmeňzeş wagt
    fun setAll(n: Float) {
        o.secs.indices.forEach { setSeconds(it, n) }
        val i = picked.coerceIn(0, maxOf(0, o.secs.lastIndex))
        time = photoShown(o, i)
    }
    // suratlaryn jemi wagtyny aydymyn uzynlygyna denleyar; tekstler oz suratynda galyar
    fun fitToMusic(equal: Boolean) {
        if (media?.photos == null) return
        val music = musicTotal(o)
        if (music <= 0L) return
        if (music / 100 < (MIN_SEC * 10).roundToInt() * o.secs.size)
            Toast.makeText(ctx, "A\u00FDdym gaty gysga, her surat i\u0148 az ${secText(MIN_SEC)} s bol\u00FDar", Toast.LENGTH_LONG).show()
        fitSeconds(o.secs, music, equal).forEachIndexed { i, v -> setSeconds(i, v) }
        time = photoShown(o, picked.coerceIn(0, maxOf(0, o.secs.lastIndex)))
    }
    fun removePhoto(i: Int) {
        val cur = media ?: return
        val list = cur.photos ?: return
        if (list.size < 2 || i !in list.indices) return
        retime(i, 0)
        val rest = list.filterIndexed { x, _ -> x != i }
        o = o.copy(secs = o.secs.filterIndexed { x, _ -> x != i }, looks = o.looksFor(o.secs.size).filterIndexed { x, _ -> x != i })
        picked = i.coerceAtMost(rest.lastIndex)
        time = photoStart(o.secs, picked)
        vm.photosRev++
        media = Media(cur.uri, cur.ratio, o.secs.totalMs(), rest)
    }

    fun open(load: () -> Media) {
        scope.launch {
            loading = "Açylýar..."
            runCatching { withContext(Dispatchers.IO) { load() } }
                .onSuccess {
                    o = o.copy(from = 0, to = it.duration, secs = List(it.photos?.size ?: 0) { 3f }, looks = emptyList())
                    blocks.reset(style.copy(text = "", start = 0, end = it.duration, marks = null)); history.clear(); future.clear(); sync = null; playing = false; time = 0; vm.newId(); media = it
                }
                .onFailure { Exporter.message = "Faýl açylmady: ${it.message}" }
            loading = null
        }
    }
    val video = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) open { loadVideo(ctx, uri) } }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { uris ->
        if (uris.isNotEmpty()) open { loadPhotos(ctx, uris.take(MAX_PHOTOS)) }
    }
    val addPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { uris ->
        val cur = media
        val old = cur?.photos
        if (uris.isNotEmpty() && cur != null && old != null) {
            val room = MAX_PHOTOS - old.size
            if (uris.size > room) Toast.makeText(ctx, "Iň köp $MAX_PHOTOS surat bolýar", Toast.LENGTH_SHORT).show()
            scope.launch {
                loading = "Açylýar..."
                runCatching { withContext(Dispatchers.IO) { loadPhotos(ctx, uris.take(room), old.size + minOf(room, uris.size)) } }
                    .onSuccess { added ->
                        val add = added.photos.orEmpty()
                        val at = insertAt.coerceIn(0, old.size)
                        // taze suratlar saylanan suratyn wagtyny alyar (ya-da 3 s)
                        val sec = o.secs.getOrElse(picked) { 3f }
                        val ms = add.size * sec.ms()
                        val from = photoStart(o.secs, at)
                        val total = o.secs.totalMs()
                        // tekstler öz suratlary bilen galýar; başdan başlaýanlar başdan galýar
                        blocks.list = blocks.list.map { b ->
                            val stays = b.start < from || (b.start == 0L && b.marks == null)
                            b.copy(
                                start = if (stays) b.start else b.start + ms,
                                end = if (b.end > from || b.end >= total) b.end + ms else b.end,
                                marks = b.marks?.map { if (it >= from) it + ms else it },
                            )
                        }
                        vm.photosRev++
                        sync = null
                        o = o.copy(secs = o.secs.toMutableList().apply { addAll(at, List(add.size) { sec }) },
                            looks = o.looksFor(old.size).toMutableList().apply { addAll(at, List(add.size) { Look() }) })
                        picked = at
                        time = photoShown(o, at)
                        media = Media(cur.uri, cur.ratio, o.secs.totalMs(), old.toMutableList().apply { addAll(at, add) })
                    }
                    .onFailure { Exporter.message = "Foto açylmady: ${it.message}" }
                loading = null
            }
        }
    }
    // bir suraty başga surat bilen çalyşýar: wagty we tekstler öz ýerinde galýar
    var swapAt by remember { mutableIntStateOf(0) }
    val swapPicker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            loading = "Açylýar..."
            runCatching { withContext(Dispatchers.IO) { loadPhotos(ctx, listOf(uri), media?.photos?.size ?: 1) } }
                .onSuccess { next ->
                    val cur = media
                    val old = cur?.photos
                    if (cur != null && old != null && swapAt in old.indices) {
                        vm.photosRev++
                        sync = null
                        picked = swapAt
                        // täze suratda ýer we ölçeg sazlamasy täzeden başlaýar, geçiş we fon galýar
                        o = o.withLook(swapAt, o.look(swapAt).copy(zoom = 1f, x = 0f, y = 0f, turn = 0, angle = 0f))
                        time = photoShown(o, swapAt)
                        media = Media(cur.uri, cur.ratio, cur.duration, old.toMutableList().also { it[swapAt] = next.photos!!.first() })
                    }
                }
                .onFailure { Exporter.message = "Foto açylmady: ${it.message}" }
            loading = null
        }
    }
    // wideony çalyşýar: tekstler, aýdym we sazlamalar galýar, tekstleriň wagty täze uzynlyga laýyklanýar
    fun swapVideo(next: Media) {
        val old = o.to - o.from
        val len = next.duration
        blocks.list = blocks.list.map { b ->
            val start = if (b.start == 0L && b.marks == null) 0L else b.start.coerceIn(0L, maxOf(0L, len - 500))
            val end = if (b.end >= old) len else b.end.coerceIn(minOf(len, start + 500), len)
            b.copy(start = start, end = end, marks = b.marks?.takeIf { a -> a.all { it < len } })
        }
        o = o.copy(from = 0, to = len, joins = emptyList())
        sync = null; time = 0; playing = false
        media = next
    }
    val replace = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            loading = "Açylýar..."
            runCatching { withContext(Dispatchers.IO) { loadVideo(ctx, uri) } }
                .onSuccess { swapVideo(it) }
                .onFailure { Exporter.message = "Wideo açylmady: ${it.message}" }
            loading = null
        }
    }

    // ikinji wideo: häzirki (kesilen) bölegi bilen birleşdirilýär
    var merging by remember { mutableStateOf(false) }
    var mergePct by remember { mutableIntStateOf(0) }
    val merger = remember { arrayOfNulls<Transformer>(1) }
    var addAtEnd by remember { mutableStateOf(true) }
    fun addVideo(uri: Uri) {
        val cur = media ?: return
        if (cur.photos != null || merging) return
        val atEnd = addAtEnd
        val opts = o
        scope.launch {
            val extra = runCatching { withContext(Dispatchers.IO) { loadVideo(ctx, uri) } }.getOrElse {
                Exporter.message = "Wideo açylmady: ${it.message}"; return@launch
            }
            val out = File(ctx.cacheDir, "merge_${System.currentTimeMillis()}.mp4")
            val mine = clip(cur, opts)
            val added = MediaItem.fromUri(uri)
            fun finish(error: String?) {
                merging = false; merger[0] = null
                if (error != null) { out.delete(); Exporter.message = "Wideolar birleşmedi.\n\n$error"; return }
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { loadVideo(ctx, Uri.fromFile(out)) } }
                        .onSuccess { merged ->
                            val first = opts.to - opts.from
                            val ms = extra.duration
                            val total = merged.duration
                            // tekstler öz kadrlary bilen galýar; başdan başlaýanlar başdan galýar
                            blocks.list = blocks.list.map { b ->
                                if (atEnd) { if (b.end >= first) b.copy(end = total) else b }
                                else if (b.start == 0L && b.marks == null) b.copy(end = (b.end + ms).coerceAtMost(total))
                                else b.copy(start = b.start + ms, end = (b.end + ms).coerceAtMost(total), marks = b.marks?.map { it + ms })
                            }
                            val rel = opts.joins.filter { it > opts.from && it < opts.to }.map { it - opts.from }
                            o = o.copy(from = 0, to = total,
                                joins = if (atEnd) rel + first else listOf(ms) + rel.map { it + ms })
                            sync = null; time = 0; playing = false
                            media = merged
                        }
                        .onFailure { out.delete(); Exporter.message = "Wideo açylmady: ${it.message}" }
                }
            }
            merging = true; mergePct = 0
            try {
                merger[0] = if (atEnd) mergeVideos(ctx, mine, added, cur.ratio, maxOf(opts.res, 720), out, ::finish)
                else mergeVideos(ctx, added, mine, cur.ratio, maxOf(opts.res, 720), out, ::finish)
            } catch (e: Exception) { finish(e.message ?: "Başlamady"); return@launch }
            val h = ProgressHolder()
            while (merging) {
                if (merger[0]?.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) mergePct = h.progress
                delay(300)
            }
        }
    }
    // ortadan bölek aýyrmak: [a, b] aralygy (häzirki klipiň wagty), galan iki bölek birleşdirilýär
    fun cutMiddle(a: Long, b: Long) {
        val cur = media ?: return
        if (cur.photos != null || merging) return
        val opts = o
        val old = opts.to - opts.from
        if (a < 500 && old - b < 500) { Exporter.message = "Iň bolmanda 0.5 sekunt wideo galmaly"; return }
        if (a < 500) { trim(opts.from + b, opts.to); return }
        if (old - b < 500) { trim(opts.from, opts.from + a); return }
        val out = File(ctx.cacheDir, "merge_${System.currentTimeMillis()}.mp4")
        fun part(from: Long, to: Long) = clip(cur, opts.copy(from = from, to = to))
        fun finish(error: String?) {
            merging = false; merger[0] = null
            if (error != null) { out.delete(); Exporter.message = "Bölek aýrylmady.\n\n$error"; return }
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { loadVideo(ctx, Uri.fromFile(out)) } }
                    .onSuccess { merged ->
                        val total = merged.duration
                        fun map(t: Long) = (if (t <= a) t else if (t >= b) t - (b - a) else a).coerceIn(0L, total)
                        // doly aýrylan bölegiň içindäki tekstler hem pozulýar
                        val kept = blocks.list.filterNot { it.start >= a && it.end <= b }.map { t ->
                            val start = if (t.start == 0L && t.marks == null) 0L else map(t.start).coerceAtMost(maxOf(0L, total - 500))
                            val end = if (t.end >= old) total else map(t.end).coerceIn(minOf(total, start + 500), total)
                            t.copy(start = start, end = end,
                                marks = t.marks?.takeIf { x -> x.none { it > a && it < b } }?.map { map(it) })
                        }
                        blocks.list = kept.ifEmpty { listOf(style.copy(text = "", start = 0, end = total, marks = null)) }
                        blocks.index = 0; blocks.selected = false
                        val rel = opts.joins.filter { it > opts.from && it < opts.to }.map { it - opts.from }
                        val seam = if (rel.any { it in a..b }) listOf(a) else emptyList()
                        o = o.copy(from = 0, to = total,
                            joins = (rel.filter { it < a } + seam + rel.filter { it > b }.map { it - (b - a) })
                                .filter { it > 0 && it < total }.distinct())
                        sync = null; time = 0; playing = false
                        media = merged
                    }
                    .onFailure { out.delete(); Exporter.message = "Wideo açylmady: ${it.message}" }
            }
        }
        merging = true; mergePct = 0
        try {
            merger[0] = mergeVideos(ctx, part(opts.from, opts.from + a), part(opts.from + b, opts.to),
                cur.ratio, maxOf(opts.res, 1080), out, ::finish)
        } catch (e: Exception) { finish(e.message ?: "Başlamady"); return }
        scope.launch {
            val h = ProgressHolder()
            while (merging) {
                if (merger[0]?.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) mergePct = h.progress
                delay(300)
            }
        }
    }
    val addVid = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) addVideo(uri) }
    val music = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { songInfo(ctx, uri) } }
                .onSuccess { o = o.copy(tracks = o.tracks + Track(uri, it.name, it.length, at = (time / o.speed).toLong().coerceAtMost(maxOf(0L, (duration / o.speed).toLong() - 500)))) }
                .onFailure { Exporter.message = "Aýdym açylmady: ${it.message}" }
        }
    }
    // saýlanan aýdymy oýnaýjynyň ýerinde ikä bölýär
    fun splitSong() {
        val i = picked1
        val t = o.tracks.getOrNull(i) ?: return
        if (o.tracks.size >= 5) return
        val at = (time / o.speed).toLong()
        val rel = at - t.at
        if (rel < 500 || rel > t.span - 500) {
            Toast.makeText(ctx, "Oýnaýjyny aýdymyň içine goýuň", Toast.LENGTH_SHORT).show()
            return
        }
        val a = t.copy(end = t.start + rel, fadeOut = 0f)
        val b = t.copy(start = t.start + rel, at = at, fadeIn = 0f)
        pause()
        o = o.copy(tracks = o.tracks.toMutableList().also { it[i] = a; it.add(i + 1, b) })
    }
    // wideonyň sesi aýdym hökmünde goşulýar, wideonyň öz sesi öçürilýär
    fun extractAudio() {
        val cur = m ?: return
        if (cur.photos != null || o.tracks.size >= 5) return
        val has = MediaMetadataRetriever().run {
            try { setDataSource(ctx, cur.uri); extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes" }
            catch (e: Exception) { false } finally { release() }
        }
        if (!has) { Toast.makeText(ctx, "Bu wideoda ses ýok", Toast.LENGTH_SHORT).show(); return }
        val track = Track(cur.uri, "Wideo sesi", cur.duration, o.from, if (o.to < cur.duration) o.to else 0L)
        val index = o.tracks.size
        o = o.copy(tracks = o.tracks + track, videoVol = 0f)
        picked1 = index
        Toast.makeText(ctx, "Wideonyň sesi aýdym bolup goşuldy", Toast.LENGTH_SHORT).show()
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
    fun addPhoto(at: Int) {
        insertAt = at
        val n = media?.photos?.size ?: return
        if (n >= MAX_PHOTOS) Toast.makeText(ctx, "Iň köp $MAX_PHOTOS surat bolýar", Toast.LENGTH_SHORT).show()
        else { pickerOpen[0] = true; addPhotos.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
    }

    fun swapPhoto(i: Int) {
        swapAt = i
        pickerOpen[0] = true
        swapPicker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    }

    // goňşy suratlaryň ýerini çalyşýar; bir suratyň içindäki tekst onuň bilen göçýär
    fun movePhoto(i: Int, j: Int) {
        val cur = media ?: return
        val list = cur.photos ?: return
        if (i !in list.indices || j !in list.indices || kotlin.math.abs(i - j) != 1) return
        val first = minOf(i, j)
        val a = photoStart(o.secs, first)
        val mid = a + o.secs[first].ms()
        val end = mid + o.secs[first + 1].ms()
        fun shift(b: Style, d: Long) = b.copy(start = b.start + d, end = b.end + d, marks = b.marks?.map { it + d })
        blocks.list = blocks.list.map {
            if (it.start >= a && it.end <= mid) shift(it, end - mid)
            else if (it.start >= mid && it.end <= end) shift(it, a - mid)
            else it // birnäçe surata uzaýan tekst ýerinde galýar
        }
        o = o.copy(secs = o.secs.toMutableList().also { java.util.Collections.swap(it, i, j) },
            looks = o.looksFor(list.size).toMutableList().also { java.util.Collections.swap(it, i, j) })
        vm.photosRev++
        sync = null
        media = Media(cur.uri, cur.ratio, cur.duration, list.toMutableList().also { java.util.Collections.swap(it, i, j) })
        picked = j
        time = photoShown(o, j)
    }

    val player = remember(m) {
        if (m == null || m.photos != null) null else ExoPlayer.Builder(ctx).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF // ahyrynda saklanýar
            setAudioAttributes(mediaAudio, true) // audio focus
            setHandleAudioBecomingNoisy(true) // nauşnik aýrylsa pauza
            val p = this
            addListener(object : Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    p.pause()
                    Toast.makeText(ctx, "Wideo oýnalmady: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
                }
            })
        }
    }
    LaunchedEffect(player, o.from, o.to) {
        if (player != null && m != null) { player.setMediaItem(clip(m, o)); player.prepare(); player.seekTo(time) }
    }
    LaunchedEffect(player, o.speed) { player?.setPlaybackSpeed(o.speed) }
    LaunchedEffect(player, o.videoVol, recording) { player?.volume = if (recording) 0f else o.videoVol }
    val photoMode = m?.photos != null
    DisposableEffect(player) { onDispose { player?.release() } }
    // kesmek slaýderi süýşürilende: doly wideo açylýar we tutawajyň ýerindäki kadr görkezilýär
    var previewing by remember(m) { mutableStateOf(false) }
    fun previewCut(t: Long?) {
        val p = player ?: return
        val cur = m ?: return
        if (t != null) {
            if (!previewing) {
                previewing = true
                p.setMediaItem(MediaItem.fromUri(cur.uri))
                p.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
                p.prepare()
            }
            p.pause()
            p.seekTo(t)
            time = t
        } else if (previewing) {
            previewing = false
            p.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
            p.setMediaItem(clip(cur, o))
            p.prepare()
            p.seekTo(0)
            time = 0
        }
    }
    fun replaceVideo() { player?.pause(); replace.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }
    fun appendVideo(end: Boolean) { addAtEnd = end; player?.pause(); addVid.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }
    // programma arka plana geçende wideo we aýdym saklanýar
    DisposableEffect(player) {
        val lifecycle = (ctx as ComponentActivity).lifecycle
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START && pickerOpen[0]) {
                pickerOpen[0] = false
                if (wasPlaying[0] && m != null) {
                    wasPlaying[0] = false
                    if (player != null) player.play()
                    else { begin = System.currentTimeMillis(); playing = true }
                }
            }
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                wasPlaying[0] = pickerOpen[0] && (player?.isPlaying ?: playing)
                player?.pause()
                playing = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var isOn by remember { mutableStateOf(false) } // düwmäniň nyşany üçin
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(isOn, m != null) {
        view.keepScreenOn = isOn && m != null // oýnap durka ekran öçmeýär
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(full) {
        val bars = androidx.core.view.WindowCompat.getInsetsController((ctx as ComponentActivity).window, view)
        val types = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        if (full) bars.hide(types)
        onDispose { if (full) bars.show(types) }
    }
    LaunchedEffect(tab, m == null) { if (tab != null || m == null) full = false }
    LaunchedEffect(player, duration) {
        begin = System.currentTimeMillis()
        while (duration > 0) {
            withFrameMillis { }
            val now = System.currentTimeMillis()
            if (player != null) {
                time = player.currentPosition
                if (player.playbackState == Player.STATE_ENDED && player.playWhenReady) {
                    // söz sazlamasynda öňki ýaly başa dolanýar, galan ýagdaýda pauza
                    if (sync != null) player.seekTo(0) else player.pause()
                }
            } else if (playing) {
                val t = time + (now - begin)
                val stop = stopAt
                if (stop != null && t >= stop) { time = stop - 1; playing = false; stopAt = null }
                else if (t < duration) time = t
                else if (sync != null) time = 0
                else { time = duration - 1; playing = false }
            }
            begin = now
            isOn = player?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED } ?: playing
        }
    }
    fun seek(t: Long) {
        stopAt = null
        time = t
        if (player != null) player.seekTo(t) else begin = System.currentTimeMillis()
    }
    fun pause() {
        if (player != null) player.pause() else playing = false
    }
    fun toggle() {
        stopAt = null
        val atEnd = time >= duration - 100
        if (player != null) {
            if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) player.pause()
            else {
                if (atEnd || player.playbackState == Player.STATE_ENDED) seek(0)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        } else {
            if (!playing && atEnd) seek(0)
            begin = System.currentTimeMillis()
            playing = !playing
        }
    }
    fun startSync() {
        val t = style
        if (words(t.text).isEmpty()) return
        // tekst diňe sazlama gutaranda üýtgeýär, ýatyrylsa öňki ýagdaýy galýar
        sync = emptyList()
        tab = null
        seek(t.start)
        player?.play()
        if (player == null) playing = true
    }
    // sözler gutarmanka wideo başa dolansa, sazlama birinji sözden täzeden başlaýar
    LaunchedEffect(sync) {
        val last = sync?.lastOrNull() ?: return@LaunchedEffect
        snapshotFlow { time < last - 500 }.first { it }
        sync = emptyList()
        seek(style.start)
        Toast.makeText(ctx, "Wideo gutardy, sözleri täzeden sazlaň", Toast.LENGTH_SHORT).show()
    }
    fun startExport() {
        val cur = m ?: return
        player?.pause()
        Exporter.start(ctx, cur, blocks.list, o, duration)
    }
    // rugsat berilmese-de eksport başlaýar, diňe bildiriş görünmeýär
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { startExport() }
    var page by remember { mutableIntStateOf(0) }
    var photoPage by remember { mutableIntStateOf(0) } // surat panelindäki bölüm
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
        seek(photoShown(o, i))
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
    // emoji/stiker: ýöne tekst bloky, ortada goşulýar; süýräp, ulaldyp bolýar
    fun addSticker(e: String) {
        val from = time.coerceIn(0L, maxOf(0L, duration - 500))
        val new = style.copy(text = e, anim = Anim.FADE, size = 0.14f, start = from, end = duration, x = 0.5f, y = 0.5f,
            marks = null, angle = 0f, back = 0, outline = false, neon = false, keep = false)
        if (blocks.list.size == 1 && style.text.isBlank()) style = new
        else {
            blocks.list = blocks.list + new
            blocks.index = blocks.list.lastIndex
        }
        blocks.selected = true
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
    fun now() = media?.let { Shot(blocks.list, o, it) }
    // yzyna gaýtarmak we gaýtalamak: tekst, ölçeg, ses, kesim we suratlar
    fun restore(shot: Shot) {
        restored = shot
        val trimmed = shot.o.from != o.from || shot.o.to != o.to
        blocks.index = blocks.index.coerceAtMost(shot.blocks.lastIndex)
        blocks.list = shot.blocks
        o = shot.o.copy(res = o.res) // eksport hili taryha girmeýär
        if (shot.media !== media) {
            vm.photosRev++
            media = shot.media
            time = 0
        } else if (trimmed) time = 0
    }
    fun undo() {
        val cur = now() ?: return
        if (history.isEmpty()) return
        if (cur.same(history.last()) && history.size > 1) history.removeAt(history.lastIndex)
        if (!cur.same(history.last())) {
            future.add(cur)
            restore(history.last())
        }
    }
    fun redo() {
        if (future.isEmpty()) return
        val next = future.removeAt(future.lastIndex)
        history.add(next)
        restore(next)
    }
    LaunchedEffect(blocks.list, o, m) {
        val cur = now() ?: return@LaunchedEffect
        if (restored?.same(cur) != true) future.clear()
    }
    // 0.5 sekunt üýtgemese, taryha ýazylýar
    LaunchedEffect(blocks.list, o, m) {
        delay(500)
        val cur = now() ?: return@LaunchedEffect
        if (history.lastOrNull()?.same(cur) != true) {
            history.add(cur)
            if (history.size > 50) history.removeAt(0)
            // pozulan we calsyrylan suratlar taryhda yygnanmasyn: artyk bitmap bolsa, in kone adimlar ayrylyar
            val limit = (cur.media.photos?.size ?: 0) + 8
            while (history.size > 2 && distinctPhotos(history) > limit) history.removeAt(0)
        }
    }
    LaunchedEffect(m, blocks.list, o) {
        delay(1500)
        vm.autosave(ctx.applicationContext) { Exporter.message = it }
    }
    fun loadSaved(key: String) {
        tab = null
        scope.launch {
            loading = "Taslama açylýar..."
            runCatching { withContext(Dispatchers.IO) { loadProject(ctx, key) } }
                .onSuccess {
                    vm.use(key); o = it.options; blocks.index = 0; blocks.list = it.blocks; blocks.selected = false
                    history.clear(); future.clear(); sync = null; playing = false; time = 0; media = it.media
                }
                .onFailure { Exporter.message = "Taslama açylmady: ${it.message}" }
            loading = null
        }
    }
    fun close() {
        vm.autosave(ctx.applicationContext) { Exporter.message = it }
        player?.pause()
        tab = null; sync = null; blocks.selected = false; history.clear(); future.clear(); media = null; o = Options()
    }
    BackHandler(m != null) {
        if (full) full = false else if (tab != null) tab = null else if (sync != null) sync = null else if (progress == null) close()
    }
    Scaffold { pad ->
        Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (m == null) {
                HomeScreen(::pickVideo, ::pickPhoto, ::loadSaved)
            } else key(m) {
                val (ow, oh) = outSize(m, o)
                val editing = tab == Tab.TEXT
                val adjusting = tab == Tab.CUT && m.photos != null && photoPage == 2
                val looking = adjusting || (tab == Tab.CUT && m.photos != null && photoPage == 4)
                LaunchedEffect(looking, picked) {
                    if (looking) { pause(); seek(photoShown(o, picked.coerceIn(0, maxOf(0, o.secs.lastIndex)))) }
                }
                if (!editing && !full) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton(progress == null, ::close)
                    Spacer(Modifier.weight(1f))
                    TextButton({ tab = Tab.SAVE }, enabled = progress == null && sync == null) {
                        Text("Eksport", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleMedium)
                    }
                }
                progress?.let {
                    Text("Taýýarlanýar: $it%")
                    LinearProgressIndicator({ it / 100f }, Modifier.fillMaxWidth())
                    TextButton({ Exporter.cancel() }) { Text("Ýatyr") }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.aspectRatio(ow.toFloat() / oh)
                    .background(androidx.compose.ui.graphics.Color.Black)
                    .then(if (adjusting) Modifier.pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, turn ->
                            val i = picked.coerceIn(0, maxOf(0, o.secs.lastIndex))
                            val l = o.look(i)
                            o = o.withLook(i, l.copy(
                                x = (l.x + pan.x / size.width).coerceIn(-1.5f, 1.5f),
                                y = (l.y + pan.y / size.height).coerceIn(-1.5f, 1.5f),
                                zoom = (l.zoom * zoom).coerceIn(0.5f, 4f),
                                angle = l.angle + turn))
                        }
                    } else Modifier.textGestures(blocks, { time }, { sync != null || Exporter.progress != null },
                        onEdit = ::editText,
                        editing = { tab == Tab.TEXT },
                        onTap = { if (tab == Tab.TEXT) Unit else if (blocks.selected && sync == null) blocks.selected = false else toggle() }))) {
                    if (m.photos == null) VideoSurface(m, o, player, ow.toFloat() / oh)
                    Canvas(Modifier.matchParentSize().clipToBounds()) {
                        drawIntoCanvas { c ->
                            m.photos?.let { drawSlides(c.nativeCanvas, size.width, size.height, it, o, time) }
                            blocks.list.forEachIndexed { i, b ->
                                var shown = if (i == blocks.index && sync != null) b.copy(anim = Anim.KARAOKE, marks = sync, end = duration) else b
                                var at = time
                                // ýazylýan tekst animasiýasyz, doly görünýär (animasiýa sahypasyndan başga)
                                if (editing && i == blocks.index && page != 4) {
                                    shown = b.copy(anim = Anim.BOUNCE, marks = null)
                                    at = b.start
                                }
                                drawOverlay(c.nativeCanvas, size.width, size.height, shown, at)
                            }
                            if (!looking && !editing) drawEdgeFade(c.nativeCanvas, size.width, size.height, edgeFade(o, duration, time))
                            if (sync == null && progress == null && blocks.selected)
                                drawFrame(c.nativeCanvas, size.width, size.height, blocks.current, time, 14.dp.toPx(), editing)
                        }
                    }
                    if (!isOn && !editing && !(tab == Tab.CUT && m.photos != null) && !blocks.selected && sync == null && progress == null)
                        Box(Modifier.align(Alignment.Center)) {
                            CircleIcon(Ic.PLAY, "Oýnat", Color(0x99000000), 68.dp)
                        }
                }
                }
                if (!editing && (full || (tab != Tab.SIZE && !(tab == Tab.SOUND && (editSong || recScreen))))) {
                    val end = maxOf(1L, duration - 1)
                    // wagt çyzygy gizlenende kiçi slaýder
                    if (full || (tab != null && tab != Tab.SOUND && !(tab == Tab.CUT && m.photos != null)))
                        androidx.compose.material3.Slider(
                            value = time.coerceIn(0L, end).toFloat(),
                            onValueChange = { pause(); seek(it.toLong()) },
                            valueRange = 0f..end.toFloat(),
                            enabled = sync == null && progress == null,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(32.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val free = sync == null && progress == null
                        fun jump(t: Long) { seek(t.coerceIn(0L, end)) }
                        Row(Modifier.weight(1f)) {
                            if (!full) CircleIcon(Ic.UNDO, "Yza al", androidx.compose.ui.graphics.Color.Transparent, 44.dp, enabled = history.isNotEmpty() && free, onClick = ::undo)
                            if (!full) CircleIcon(Ic.REDO, "Gaýtala", androidx.compose.ui.graphics.Color.Transparent, 44.dp, enabled = future.isNotEmpty() && free, onClick = ::redo)
                        }
                        // 5 s geçiriji düwmeler diňe doly ekranda
                        if (full) CircleIcon(Ic.BACK5, "5 sekunt yza", androidx.compose.ui.graphics.Color.Transparent, 44.dp, enabled = free, onClick = { jump(time - 5000) })
                        CircleIcon(if (isOn) Ic.PAUSE else Ic.PLAY, if (isOn) "Pauza" else "Oýnat", androidx.compose.ui.graphics.Color.Transparent, 56.dp, onClick = ::toggle)
                        if (full) CircleIcon(Ic.FWD5, "5 sekunt öňe", androidx.compose.ui.graphics.Color.Transparent, 44.dp, enabled = free, onClick = { jump(time + 5000) })
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                            if (tab == Tab.SOUND) CircleIcon(Ic.CHECK, "Taýýar", androidx.compose.ui.graphics.Color.Transparent, 44.dp, onClick = { tab = null })
                            else CircleIcon(if (full) Ic.EXIT_FULL else Ic.FULL, if (full) "Kiçelt" else "Doly ekran", androidx.compose.ui.graphics.Color.Transparent, 44.dp,
                                onClick = { tab = null; full = !full })
                        }
                    }
                    if (full) Text("${clock(time)} / ${clock(duration)}")
                }
                val marks = sync
                if (marks != null) {
                    val list = words(style.text)
                    Button({
                        if (marks.isEmpty() || time > marks.last()) {
                            val new = marks + time
                            if (new.size < list.size) sync = new
                            else {
                                style = style.copy(anim = Anim.KARAOKE, marks = new, start = new.first(), end = minOf(duration, time + 1500))
                                sync = null
                            }
                        }
                    }, Modifier.fillMaxWidth().height(72.dp)) { Text("Bas: ${list.getOrElse(marks.size) { "" }}") }
                    TextButton({ sync = null }) { Text("Ýatyr") }
                }
                val current = tab
                val photoPanel = current == Tab.CUT && m.photos != null
                val outT = { (time / o.speed).toLong() }
                VoiceSync(if (recScreen) draft else o.voice, { isOn && !recording }, outT) {
                    val v = if (recScreen) draft else o.voice
                    voiceGain(outT() - (v?.at ?: 0L), v?.span ?: duration, o)
                }
                o.tracks.forEachIndexed { i, t ->
                    key(i, t.uri) { VoiceSync(t, { isOn && !recording }, outT) { trackGain(outT() - t.at, t) } }
                }
                fun stopRecording() {
                    if (!recording) return
                    recording = false
                    pause()
                    voiceRec.stop()?.let { draft = it.copy(at = recordAt) }
                }
                val strip: @Composable () -> Unit = {
                if (!full && (current == null || photoPanel || current == Tab.SOUND)) Timeline(m, o.from, blocks, duration, { time }, sync == null && progress == null, ::pause, ::seek,
                        if (m.photos != null) ({ addPhoto(0) }) else null, o.secs, ::pickOne, ::setSeconds, playing = isOn, recorded = if (!recScreen) 0L else if (recording) time else draft?.span ?: 0L) { from, to ->
                            var i = from
                            while (i != to) { val j = if (to > i) i + 1 else i - 1; movePhoto(i, j); i = j }
                        }
                if (!full && (current == null || photoPanel || current == Tab.SOUND))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(clock(time), style = MaterialTheme.typography.labelMedium)
                        Text(clock(duration), style = MaterialTheme.typography.labelMedium, color = androidx.compose.ui.graphics.Color.Gray)
                    }
                }
                if (current != null && current != Tab.SOUND) strip()
                if (current == null) {
                    if (sync == null && !full) Row(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xFF272727))
                        .horizontalScroll(rememberScrollState())) {
                        Tab.entries.filter { it != Tab.SAVE && !(it == Tab.EFFECT && m.photos != null) }.forEach { t ->
                            val timer = t == Tab.CUT && m.photos != null
                            Column(Modifier.width(78.dp).clickable(enabled = progress == null) {
                                    if (t == Tab.TEXT) addText()
                                    else if (timer) pickOne(photoAt(o.secs, time))
                                    else tab = t
                                }.padding(vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                LineIcon(if (timer) Ic.TIMER else t.icon,
                                    if (progress == null) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color.Gray, 26.dp)
                                Text((if (timer) "Wagt" else t.title).uppercase(), Modifier.padding(top = 8.dp),
                                    color = androidx.compose.ui.graphics.Color.Gray, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                    }
                    strip()
                } else if (current == Tab.TEXT) TextEditor(blocks, page, { page = it }, { pickerOpen[0] = true; font.launch(arrayOf("*/*")) },
                    ::cancelText, { tab = null }, ::startSync, duration)
                else if (current == Tab.SOUND) Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xFF272727))) {
                    // wideo gutaranda ýazgy özi saklanýar
                    LaunchedEffect(recording, isOn) {
                        if (recording) { if (isOn) voiceRec.started = true else if (voiceRec.started) stopRecording() }
                    }
                    DisposableEffect(Unit) { onDispose { countJob[0]?.cancel(); count = 0; stopRecording(); draft = null; recScreen = false } }
                    if (o.tracks.isEmpty()) picked1 = -1
                    val has = if (picked1 < 0) o.voice != null else picked1 < o.tracks.size
                    if (!has) editSong = false
                    if (recScreen) {
                        fun leave() { countJob[0]?.cancel(); count = 0; stopRecording(); pause(); draft = null; recScreen = false }
                        fun begin() {
                            pause()
                            if (time >= duration - 500) seek(0)
                            recordAt = (time / o.speed).toLong()
                            if (voiceRec.start(ctx)) { draft = null; recording = true; toggle() }
                            else Exporter.message = "Ses ýazyp bolmady"
                        }
                        RecordPanel(recording, count, wait3, { wait3 = !wait3 }, {
                            if (recording) stopRecording()
                            else if (count > 0) { countJob[0]?.cancel(); count = 0 }
                            else if (wait3) countJob[0] = scope.launch {
                                for (n in 3 downTo 1) { count = n; delay(1000) }
                                count = 0; begin()
                            }
                            else begin()
                        }, { leave() }, { pause(); draft = null }, {
                            draft?.let { o = o.copy(voice = it, voiceVol = 1f, voiceFadeIn = 0f, voiceFadeOut = 0f); picked1 = -1 }
                            leave()
                        })
                        strip()
                    } else if (editSong) {
                        SongEditor(o, picked1, (duration / o.speed).toLong(), (time / o.speed).toLong(), { o = it }) { editSong = false }
                    } else {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.Center) {
                    SoundButtons(recording, o.tracks.size < 5, { pickerOpen[0] = true; music.launch(arrayOf("audio/*")) }) {
                        pause(); draft = null; recScreen = true
                    }
                    if (m.photos == null) SoundAction(Ic.VIDEO, "WIDEODAN", o.tracks.size < 5 && !recording) { extractAudio() }
                    // saýlanan sesi redaktirlemek we pozmak
                    if (o.tracks.isNotEmpty() || o.voice != null) {
                        if (picked1 >= o.tracks.size) picked1 = 0
                        SoundAction(Ic.PENCIL, "REDAKTIRLE", has && !recording) { pause(); editSong = true }
                        SoundAction(Ic.CUT, "BÖL", picked1 >= 0 && has && !recording && o.tracks.size < 5) { splitSong() }
                        SoundAction(Ic.TRASH, "POZ", !recording && (has || o.voice != null)) {
                            if (picked1 >= 0 && has) o = o.copy(tracks = o.tracks.filterIndexed { x, _ -> x != picked1 })
                            else o = o.copy(voice = null)
                            picked1 = if (o.tracks.isEmpty()) -1 else 0
                        }
                    }
                    }
                    SoundLane(o, (time / o.speed).toLong(), (duration / o.speed).toLong(), picked1) { picked1 = it }
                    strip()
                    if (m.photos == null) Box(Modifier.padding(horizontal = 16.dp)) {
                        Volume("Wideonyň sesi", o.videoVol) { o = o.copy(videoVol = it) }
                    }
                    }
                }
                else Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().heightIn(max = if (photoPanel) 300.dp else 280.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val center = current == Tab.SIZE // sözbaşy ortada
                            if (center) Spacer(Modifier.width(40.dp))
                            Text(if (current == Tab.CUT && m.photos != null) "Wagt" else current.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                textAlign = if (center) androidx.compose.ui.text.style.TextAlign.Center else null)
                            CircleIcon(Ic.CHECK, "Taýýar", if (center) androidx.compose.ui.graphics.Color.Transparent else Color(0xFF3F9B6B), 40.dp, onClick = { tab = null })
                        }
                        val s = style
                        when (current) {
                Tab.TEXT -> {}
                Tab.STICKER -> StickerPanel { addSticker(it) }
                Tab.EFFECT -> if (m.photos == null) VideoEffectPanel(o) { o = it }
                Tab.CUT -> {
                    if (m?.photos != null) PhotoPanel(
                        m.photos, picked, o, photoPage, { photoPage = it },
                        pick = { pickOne(it) }, setSeconds = { i, n -> setSeconds(i, n) },
                        remove = { removePhoto(it) }, change = { o = it },
                        preview = { i -> seek(maxOf(0L, photoStart(o.secs, i) - 700)); stopAt = photoStart(o.secs, i + 1); playing = true },
                        // uzaga süýrelse, goňşy bilen ädimme-ädim çalşylýar: tekstler öz suratynda galýar
                        move = { from, to ->
                            var i = from
                            while (i != to) { val j = if (to > i) i + 1 else i - 1; movePhoto(i, j); i = j }
                        }, insert = { addPhoto(it) }, setAll = { setAll(it) }, swap = { swapPhoto(it) },
                        fit = { fitToMusic(it) },
                    )
                    else if (m != null) CutPanel(o, m.duration, { replaceVideo() }, { appendVideo(false) }, { appendVideo(true) }, { x, y -> pause(); cutMiddle(x, y) }, { t -> pause(); seek(t) }, ::previewCut) { a, b -> trim(a, b) }
                }
                Tab.SOUND -> {
                    // ses bölümi ýokarda aýratyn çyzylýar
                }
                Tab.SIZE -> {
                    val list = m.photos
                    val tall = list?.count { it.height > it.width } ?: 0
                    val minor = minOf(tall, (list?.size ?: 0) - tall)
                    val hint = if (minor > 0) "Suratlary\u0148 ugry gary\u015Fyk: $minor" + " surat be\u00FDleki ugurda we zolakly g\u00F6r\u00FCn\u00FD\u00E4r. \u00ABSurat\u00BB b\u00F6l\u00FCminde \u00ABBula\u015Fyk fon\u00BB \u00FDa-da \u00ABEkrany doldur\u00BB sa\u00FDlap bilersi\u0148iz." else null
                    SizePanel(o.ratio, hint, time, duration, { pause(); seek(it) }, { tab = null; full = true }) { o = o.copy(ratio = it) }
                }
                Tab.SAVE -> {
                    SavePanel(o.res, estimateMb(m, o, duration), { o = o.copy(res = it) }, { EdgeFadeRow(o) { n -> o = n } }) {
                        tab = null
                        val permission = android.Manifest.permission.POST_NOTIFICATIONS
                        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                            ctx.checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) askNotify.launch(permission)
                        else startExport()
                    }
                }
                        }
                    }
                }
            }
        }
    }

    loading?.let { text ->
        AlertDialog(onDismissRequest = {},
            text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(36.dp)); Spacer(Modifier.width(16.dp)); Text(text) } },
            confirmButton = {})
    }
    if (merging) AlertDialog(onDismissRequest = {},
        title = { Text("Wideo taýýarlanýar") },
        text = { Column { LinearProgressIndicator({ mergePct / 100f }, Modifier.fillMaxWidth()); Text("$mergePct%") } },
        confirmButton = { TextButton({ merger[0]?.cancel(); merging = false; merger[0] = null }) { Text("Ýatyr") } })

    Exporter.message?.let {
        fun close() { Exporter.message = null; Exporter.savedUri = null }
        val saved = Exporter.savedUri
        // saklanan wideony başga programmada paýlaşmak ýa-da açmak
        fun send(intent: android.content.Intent) {
            runCatching { ctx.startActivity(intent) }
                .onFailure { Toast.makeText(ctx, "Programma tapylmady", Toast.LENGTH_SHORT).show() }
        }
        AlertDialog(onDismissRequest = ::close, text = { Text(it) },
            confirmButton = {
                Row {
                    if (saved != null) {
                        TextButton({
                            send(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_VIEW)
                                .setDataAndType(saved, "video/mp4").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                        }) { Text("Aç") }
                        TextButton({
                            send(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND)
                                .setType("video/mp4").putExtra(android.content.Intent.EXTRA_STREAM, saved)
                                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                        }) { Text("Paýlaş") }
                    }
                    TextButton(::close) { Text("Bolýar") }
                }
            })
    }
}

private fun clock(ms: Long): String = "%02d:%02d".format(ms / 60000, ms / 1000 % 60)

