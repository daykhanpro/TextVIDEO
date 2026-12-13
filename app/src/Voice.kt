package com.beehepbe.textwideo

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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

// diňlenende ses ýazgy wideo bilen bilelikde oýnaýar
@Composable
fun VoiceSync(track: Track?, on: () -> Boolean, time: () -> Long) {
    val ctx = LocalContext.current
    val player = remember(track?.uri) {
        track?.let { ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(it.uri)); prepare() } }
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    LaunchedEffect(player) {
        if (player != null && track != null) while (true) {
            withFrameMillis { }
            val t = time()
            if (on() && t < track.len) {
                if (!player.playWhenReady || kotlin.math.abs(player.currentPosition - t) > 700) {
                    player.seekTo(t); player.play()
                }
            } else player.pause()
        }
    }
}

// "Aýdym" we "Ses ýazgy" düwmeleri
@Composable
fun SoundButtons(recording: Boolean, canAdd: Boolean, music: () -> Unit, record: () -> Unit) {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) record() else Exporter.message = "Ses ýazmak üçin mikrofona rugsat gerek"
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.Center) {
        SoundButton(Ic.MUSIC, "AÝDYM", Color(0xFF9B74C4), canAdd && !recording, music)
        SoundButton(if (recording) Ic.PAUSE else Ic.MIC, if (recording) "SAKLA" else "ÝAZGY", Color(0xFFD9666A), true) {
            if (recording || ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record()
            else ask.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

@Composable
private fun SoundButton(icon: String, title: String, color: Color, enabled: Boolean, click: () -> Unit) {
    Column(Modifier.width(96.dp).clickable(enabled = enabled, onClick = click).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val tint = if (enabled) color else Color.Gray
        Row(verticalAlignment = Alignment.Bottom) {
            LineIcon(icon, tint, 28.dp)
            LineIcon("M12 5v14M5 12h14", tint, 14.dp)
        }
        Text(title, Modifier.padding(top = 8.dp), color = tint, style = MaterialTheme.typography.labelMedium)
    }
}
