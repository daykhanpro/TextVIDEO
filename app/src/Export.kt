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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

object Exporter {
    var progress by mutableStateOf<Int?>(null)
    var message by mutableStateOf<String?>(null)
    var savedUri by mutableStateOf<Uri?>(null) // saklanan wideo: "Paýlaş" we "Aç" üçin
    private var transformer: Transformer? = null
    private var app: Context? = null
    var saving: Job? = null // galereýa göçürmek, muny hem ýatyryp bolýar
    private val scope = MainScope()

    fun start(ctx: Context, m: Media, blocks: List<Style>, o: Options, duration: Long) {
        val c = ctx.applicationContext
        app = c
        savedUri = null
        progress = 0
        try {
            transformer = export(c, m, blocks, duration, o) { error -> finish(error ?: "Saklandy: Movies/TextWideo") }
        } catch (e: Exception) {
            finish("Eksport başlamady: ${e.message}")
            return
        }
        c.startForegroundService(Intent(c, ExportService::class.java))
        scope.launch {
            val h = ProgressHolder()
            while (progress != null) {
                if (transformer?.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) progress = h.progress
                delay(300)
            }
        }
    }

    fun cancel(reason: String = "Eksport ýatyryldy") {
        if (progress == null) return
        transformer?.cancel()
        saving?.cancel()
        finish(reason)
    }

    private fun finish(text: String) {
        progress = null
        transformer = null
        saving = null
        message = text
        app?.let { it.stopService(Intent(it, ExportService::class.java)) }
    }
}

// programmadan çykylsa-da eksport dowam eder ýaly
class ExportService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("export", "Eksport", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "export").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Wideo taýýarlanýar").setOngoing(true).build()
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        startForeground(1, n, type)
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) = Exporter.cancel("Eksport wagty gutardy")
}

private class SceneOverlay(val blocks: List<Style>, val photos: List<Bitmap>?, val o: Options, val duration: Long) : BitmapOverlay() {
    private lateinit var bmp: Bitmap
    // hereketsiz surat bir gezek cyzylyp saklanyar, son kadrlarda dine gocurilyar
    private var slide: Bitmap? = null
    private var slideIndex = -1
    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        bmp = Bitmap.createBitmap(videoSize.width, videoSize.height, Bitmap.Config.ARGB_8888)
        slide = if (photos != null) Bitmap.createBitmap(videoSize.width, videoSize.height, Bitmap.Config.ARGB_8888) else null
        slideIndex = -1
    }
    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        bmp.eraseColor(0)
        val c = ACanvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val time = presentationTimeUs / 1000
        photos?.let { list ->
            val fixed = staticSlide(o, list.size, time)
            val cache = slide
            if (fixed < 0 || cache == null) drawSlides(c, w, h, list, o, time)
            else {
                if (slideIndex != fixed) {
                    drawSlides(ACanvas(cache), w, h, list, o, time)
                    slideIndex = fixed
                }
                c.drawBitmap(cache, 0f, 0f, null)
            }
        }
        blocks.forEach { drawOverlay(c, w, h, it, time) }
        drawEdgeFade(c, w, h, edgeFade(o, duration, time))
        return bmp
    }
}

// eksportda hem, çaklamada hem şol bir bitreýt ulanylýar
fun videoBitrate(w: Int, h: Int) = (w * h * 30 * 0.14).toInt()

fun estimateMb(m: Media, o: Options, duration: Long): Float {
    val (w, h) = outSize(m, o)
    val sound = o.tracks.isNotEmpty() || o.voice != null || (m.photos == null && o.videoVol > 0f)
    val len = duration / o.speed
    val bits = videoBitrate(w, h) + if (sound) 128_000 else 0
    return bits / 8f * (len / 1000f) / 1_000_000f
}

private fun export(ctx: Context, m: Media, s: List<Style>, duration: Long, o: Options, done: (String?) -> Unit): Transformer {
    // her eksporta aýratyn faýl: ýatyrylan eksport täzesine degmeýär
    ctx.cacheDir.listFiles()?.filter { it.name.startsWith("out") && it.extension == "mp4" }?.forEach { it.delete() }
    val out = File(ctx.cacheDir, "out_${System.currentTimeMillis()}.mp4")
    val (w, h) = outSize(m, o)
    val overlay: Effect = OverlayEffect(ImmutableList.of<TextureOverlay>(SceneOverlay(s, m.photos, o, duration)))
    val edited = if (m.photos != null) {
        // fotolar üçin gara esasy kadr, suratlary overlay çyzýar
        val base = File(ctx.cacheDir, "base.png")
        val black = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(-0x1000000) }
        base.outputStream().use { black.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val item = MediaItem.Builder().setUri(Uri.fromFile(base)).setImageDurationMs(duration).build()
        EditedMediaItem.Builder(item).setDurationUs(duration * 1000).setFrameRate(30)
            .setEffects(Effects(emptyList(), listOf(overlay)))
    } else {
        val fit: Effect = Presentation.createForWidthAndHeight(w, h,
            if (o.vlook.back == Back.FILL) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT)
        EditedMediaItem.Builder(clip(m, o)).setRemoveAudio(o.videoVol == 0f)
            .setEffects(Effects(speedAudio(o) + if (o.videoVol in 0.001f..0.999f) listOf(Gain(0) { o.videoVol }) else emptyList(), videoFxEffects(o) + listOf(fit, overlay) + speedVideo(o)))
    }
    val sequences = mutableListOf(EditedMediaItemSequence.Builder(edited.build()).build())
    val outDur = (duration / o.speed).toLong()
    sequences += musicSequences(o, outDur)
    o.voice?.takeIf { outDur - it.at >= 100 }?.let { v ->
        val item = MediaItem.Builder().setUri(v.uri).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(v.start)
                .setEndPositionMs(v.start + minOf(v.span, outDur - v.at)).build()).build()
        val total = minOf(v.span, outDur - v.at)
        sequences += EditedMediaItemSequence.Builder(EditedMediaItem.Builder(item).setRemoveVideo(true)
            .setEffects(Effects(listOf(Gain(0) { x -> voiceGain(x - v.at, total, o) }.apply { delayMs = v.at }), emptyList())).build()).build()
    }
    val encoder = androidx.media3.transformer.DefaultEncoderFactory.Builder(ctx)
        .setRequestedVideoEncoderSettings(
            androidx.media3.transformer.VideoEncoderSettings.Builder().setBitrate(videoBitrate(w, h)).build())
        .build()
    val t = Transformer.Builder(ctx).setVideoMimeType(MimeTypes.VIDEO_H264).setEncoderFactory(encoder)
        .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) {
                Exporter.saving = CoroutineScope(Dispatchers.Main).launch {
                    val r = runCatching { withContext(Dispatchers.IO) { save(ctx, out) { ensureActive() } } }
                    ensureActive() // ýatyrylan bolsa, habar çykarylmaýar
                    Exporter.savedUri = r.getOrNull()
                    done(r.exceptionOrNull()?.let { "Galereýa saklap bolmady: ${it.message}" })
                }
            }
            override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                val code = e.errorCodeName
                val hint = when {
                    "ENCOD" in code -> "Telefon bu hili goldamaýar, pesräk hil saýla."
                    "DECOD" in code -> "Wideo ýa-da ses formaty okalmady."
                    "IO" in code -> "Faýl okalmady ýa-da ýadyň ýeri ýetmedi."
                    else -> "Wideo taýýarlanmady."
                }
                done("$hint\n\n$code: ${e.cause?.message ?: e.message}")
            }
        }).build()
    t.start(Composition.Builder(sequences).build(), out.absolutePath)
    return t
}

private fun save(ctx: Context, file: File, check: () -> Unit): Uri {
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, "text_${System.currentTimeMillis()}.mp4")
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/TextWideo")
        put(MediaStore.Video.Media.IS_PENDING, 1) // doly ýazylýança galereýada görünmeýär
    }
    val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
    try {
        ctx.contentResolver.openOutputStream(uri)!!.use { o ->
            file.inputStream().use { i ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    check()
                    val n = i.read(buffer)
                    if (n < 0) break
                    o.write(buffer, 0, n)
                }
            }
        }
        check()
        val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        kotlin.check(ctx.contentResolver.update(uri, ready, null, null) > 0)
    } catch (e: Throwable) {
        ctx.contentResolver.delete(uri, null, null) // ýarym faýl galmaýar
        throw e
    }
    file.delete()
    return uri
}
