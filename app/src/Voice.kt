package com.beehepbe.textwideo

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

class VoiceRecorder {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var since = 0L
    var started = false // wideo oýnap başladymy

    @Suppress("DEPRECATION")
    fun start(ctx: Context): Boolean {
        val f = File(ctx.filesDir, "voice_${System.currentTimeMillis()}.m4a")
        val r = MediaRecorder()
        return runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(128_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(f.absolutePath)
            r.prepare(); r.start()
            recorder = r; file = f; since = System.currentTimeMillis(); started = false
        }.onFailure { r.release(); f.delete() }.isSuccess
    }

    fun stop(): Track? {
        val r = recorder ?: return null
        recorder = null
        val len = System.currentTimeMillis() - since
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        val f = file ?: return null
        if (!ok || len < 300) { f.delete(); return null }
        return Track(Uri.fromFile(f), "Ses ýazgy", len)
    }
}

// diňlenende aýdym/ses ýazgy wideo bilen bilelikde, öz başlanýan wagtynda (track.at) oýnaýar
@Composable
fun VoiceSync(track: Track?, on: () -> Boolean, time: () -> Long, volume: () -> Float) {
    val ctx = LocalContext.current
    val player = remember(track?.uri) {
        track?.let {
            ExoPlayer.Builder(ctx).build().apply {
                // wideodan alnan ses: diňe ses diňlenýär
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_VIDEO, true).build()
                setMediaItem(MediaItem.fromUri(it.uri)); prepare()
            }
        }
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    // programma arka plana geçende ses saklanýar
    DisposableEffect(player) {
        val lifecycle = (ctx as androidx.activity.ComponentActivity).lifecycle
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) player?.pause()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val cur by rememberUpdatedState(track)
    val onNow by rememberUpdatedState(on)
    val timeNow by rememberUpdatedState(time)
    val volNow by rememberUpdatedState(volume)
    LaunchedEffect(player) {
        if (player != null) while (true) {
            withFrameMillis { }
            val tr = cur ?: continue
            val t = timeNow() - tr.at
            player.volume = volNow()
            if (onNow() && t >= 0 && t < tr.span) {
                if (!player.playWhenReady || kotlin.math.abs(player.currentPosition - tr.start - t) > 700) {
                    player.seekTo(tr.start + t); player.play()
                }
            } else player.pause()
        }
    }
}

// "Aýdym" we "Ses ýazgy" düwmeleri
@Composable
fun SoundButtons(recording: Boolean, canAdd: Boolean, music: () -> Unit, record: () -> Unit) {
    Row {
        SoundButton(Ic.MUSIC, "AÝDYM", Color(0xFF9B74C4), canAdd && !recording, music)
        SoundButton(Ic.MIC, "ÝAZGY", Color(0xFFD9666A), true, record)
    }
}

// ✕ täzeden  ●/■  3 s  ✓
@Composable
fun RecordPanel(recording: Boolean, count: Int, wait: Boolean, toggleWait: () -> Unit, rec: () -> Unit,
                cancel: () -> Unit, redo: () -> Unit, ok: () -> Unit) {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        if (yes) rec() else Exporter.message = "Ses ýazmak üçin mikrofona rugsat gerek"
    }
    val red = Color(0xFFF94144)
    val idle = !recording && count == 0
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 20.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        @Composable
        fun side(show: Boolean, content: @Composable () -> Unit) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { if (show) content() }
        }
        side(idle) { CircleIcon(Ic.CLOSE, "Ýatyr", Color.Transparent, 48.dp, onClick = cancel) }
        side(idle) { CircleIcon(Ic.UNDO, "Täzeden", Color.Transparent, 48.dp, onClick = redo) }
        Box(Modifier.size(68.dp).border(4.dp, Color.White, CircleShape).clip(CircleShape).clickable {
            if (recording || count > 0 || ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) rec()
            else ask.launch(Manifest.permission.RECORD_AUDIO)
        }, contentAlignment = Alignment.Center) {
            if (count > 0) Text("$count", style = MaterialTheme.typography.headlineMedium, color = Color.White)
            else Box(Modifier.size(if (recording) 26.dp else 52.dp)
                .background(red, if (recording) RoundedCornerShape(4.dp) else CircleShape))
        }
        side(idle) { TextButton(toggleWait) { Text("3s", color = if (wait) red else Color.White) } }
        side(idle) { CircleIcon(Ic.CHECK, "Taýýar", Color.Transparent, 48.dp, onClick = ok) }
    }
}

@Composable
fun SoundAction(icon: String, title: String, enabled: Boolean, click: () -> Unit) {
    val tint = if (enabled) Color.White else Color.Gray
    Column(Modifier.width(96.dp).clickable(enabled = enabled, onClick = click).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        LineIcon(icon, tint, 28.dp)
        Text(title, Modifier.padding(top = 8.dp), color = tint, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun SoundButton(icon: String, title: String, color: Color, enabled: Boolean, click: () -> Unit) {
    Column(Modifier.width(84.dp).clickable(enabled = enabled, onClick = click).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val tint = if (enabled) color else Color.Gray
        Row(verticalAlignment = Alignment.Bottom) {
            LineIcon(icon, tint, 28.dp)
            LineIcon("M12 5v14M5 12h14", tint, 14.dp)
        }
        Text(title, Modifier.padding(top = 8.dp), color = tint, style = MaterialTheme.typography.labelMedium)
    }
}
