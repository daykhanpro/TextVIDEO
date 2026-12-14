package com.beehepbe.textwideo

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class Project(val media: Media, val blocks: List<Style>, val options: Options)

// her suratyn (bitmap) diskdaky faylynyn ady: tanalan surat gaytadan yazylmayar we gysylmayar
object PhotoFiles {
    val names: MutableMap<Bitmap, String> = java.util.Collections.synchronizedMap(java.util.WeakHashMap())
}

private fun root(ctx: Context) = File(ctx.filesDir, "projects").apply { mkdirs() }

class ProjectInfo(val id: String, val name: String?, val date: String, val thumb: File?, val size: Long = 0)

fun sizeText(b: Long) = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%d MB".format(b shr 20)
    else -> "%d KB".format(b shr 10)
}

fun listProjects(ctx: Context): List<ProjectInfo> =
    root(ctx).listFiles().orEmpty().filter { File(it, "project.json").exists() }.sortedByDescending { it.name }
        .map { dir ->
            ProjectInfo(
                dir.name,
                runCatching { File(dir, "name.txt").readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() },
                java.text.SimpleDateFormat("dd.MM.yyyy HH:mm").format(java.util.Date(dir.name.toLong())),
                dir.listFiles().orEmpty().firstOrNull { it.name.startsWith("thumb_") && it.extension == "jpg" },
                dir.listFiles().orEmpty().filter { it.isFile }.sumOf { it.length() },
            )
        }

// taslama ady aýratyn faýlda saklanýar; boş at berilse, sene görkezilýär
fun renameProject(ctx: Context, id: String, name: String) {
    val f = File(File(root(ctx), id), "name.txt")
    val n = name.trim()
    if (n.isEmpty()) f.delete() else f.writeText(n)
}

fun deleteProject(ctx: Context, id: String) { File(root(ctx), id).deleteRecursively() }

// ilki .tmp ýazylýar, doly bolansoň köne faýlyň ýerine geçýär
private fun writeSafe(file: File, write: (java.io.FileOutputStream) -> Unit) {
    val tmp = File(file.parentFile, "${file.name}.tmp")
    tmp.outputStream().use { write(it); it.flush(); it.fd.sync() }
    check(tmp.renameTo(file)) { "${file.name} ýazylmady" }
}

fun saveProject(ctx: Context, id: String, m: Media, blocks: List<Style>, o: Options, rewritePhotos: Boolean = false) {
    val dir = File(root(ctx), id).apply { mkdirs() }
    // bir gezek göçürilýär; ýarym galan faýl ulanylmaz ýaly ilki .tmp
    fun copy(uri: Uri, name: String) {
        if (File(dir, name).exists()) return
        val tmp = File(dir, "$name.tmp")
        // ilki tiz usul (kernel gocurme); bolmasa, uly buferli adaty gocurme
        val fast = runCatching {
            ctx.contentResolver.openFileDescriptor(uri, "r")!!.use { pfd ->
                java.io.FileInputStream(pfd.fileDescriptor).channel.use { src ->
                    java.io.FileOutputStream(tmp).channel.use { dst ->
                        val size = src.size()
                        var pos = 0L
                        while (pos < size) pos += src.transferTo(pos, size - pos, dst)
                        size > 0 && tmp.length() == size
                    }
                }
            }
        }.getOrDefault(false)
        if (!fast) ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 20) } }
        check(tmp.renameTo(File(dir, name)))
    }
    // wideo çalşylsa, köne faýl galýar (undo üçin); atlary uri-den alynýar
    val video = if (m.photos != null) null else {
        val own = m.uri.scheme == "file" && m.uri.path?.startsWith(dir.path) == true
        val name = if (own) m.uri.lastPathSegment!! else "video_${Integer.toHexString(m.uri.toString().hashCode())}"
        copy(m.uri, name)
        name
    }
    // taze surat bir gezek ayry ada yazylyar; tanalan surat (yer calsyrylsa-da) gaytadan gysylmaz
    val photoFiles: List<String> = if (video != null) emptyList() else m.photos!!.map { b ->
        PhotoFiles.names[b]?.takeIf { File(dir, it).exists() } ?: run {
            val name = "p_${System.nanoTime().toString(36)}.jpg"
            writeSafe(File(dir, name)) { check(b.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            PhotoFiles.names[b] = name
            name
        }
    }
    // taslamalar sanawy üçin kiçi surat: wideonyň ilkinji kadry ýa-da ilkinji foto
    runCatching {
        val thumbName = "thumb_${video ?: "photo"}.jpg"
        val f = File(dir, thumbName)
        if (!f.exists() || (video == null && rewritePhotos)) {
            val bmp: Bitmap? = if (video == null) m.photos!!.first().let { b ->
                val k = minOf(1f, 240f / maxOf(b.width, b.height))
                Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
            } else {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(File(dir, video).path)
                    r.getScaledFrameAtTime(o.from * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240)
                } finally { r.release() }
            }
            if (bmp != null) writeSafe(f) { check(bmp.compress(Bitmap.CompressFormat.JPEG, 80, it)) }
        }
        if (f.exists()) dir.listFiles().orEmpty().filter { it.name.startsWith("thumb_") && it.name != thumbName }.forEach { it.delete() }
    }
    // her aýdym öz faýlyna göçürilýär; birnäçe aýdym bolup biler
    val tracks = JSONArray()
    o.tracks.forEach { t ->
        val own = t.uri.scheme == "file" && t.uri.path?.startsWith(dir.path) == true
        val name = if (own) t.uri.lastPathSegment!! else if (video != null && t.uri == m.uri) video else "music${t.uri.toString().hashCode()}"
        copy(t.uri, name)
        tracks.put(JSONObject().put("file", name).put("name", t.name).put("len", t.len).put("start", t.start).put("end", t.end)
            .put("at", t.at).put("vol", t.vol.toDouble()).put("fin", t.fadeIn.toDouble()).put("fout", t.fadeOut.toDouble()))
    }
    val list = JSONArray()
    blocks.forEach { s ->
        list.put(JSONObject().put("text", s.text).put("anim", s.anim.name).put("highlight", s.highlight)
            .put("size", s.size.toDouble()).put("x", s.x.toDouble()).put("y", s.y.toDouble())
            .put("start", s.start).put("end", s.end).put("color", s.color).put("outline", s.outline)
            .put("neon", s.neon).put("angle", s.angle.toDouble()).put("shadow", s.shadow).put("back", s.back).put("align", s.align).put("spacing", s.spacing.toDouble()).put("keep", s.keep).putOpt("font", s.font)
            .putOpt("marks", s.marks?.let { JSONArray(it) }))
    }
    val json = JSONObject().put("photos", m.photos?.size ?: 0).put("files", JSONArray(photoFiles)).putOpt("video", video).put("blocks", list)
        .put("mediaRatio", m.ratio.toDouble()).put("ratio", o.ratio.toDouble()).put("res", o.res).put("from", o.from).put("to", o.to).put("joins", JSONArray(o.joins))
        .put("tracks", tracks).putOpt("voice", o.voice?.let { v ->
            val name = v.uri.lastPathSegment!!
            copy(v.uri, name)
            JSONObject().put("file", name).put("len", v.len).put("start", v.start).put("end", v.end).put("at", v.at)
                .put("vol", o.voiceVol.toDouble()).put("in", o.voiceFadeIn.toDouble()).put("out", o.voiceFadeOut.toDouble())
        }).put("transSec", o.transSec.toDouble()).put("edgeIn", o.edgeIn).put("edgeOut", o.edgeOut)
        .put("looks", JSONArray().also { a ->
            o.looks.forEach { l ->
                a.put(JSONObject().put("zoom", l.zoom.toDouble()).put("x", l.x.toDouble()).put("y", l.y.toDouble())
                    .put("turn", l.turn).put("angle", l.angle.toDouble()).put("back", l.back.name)
                    .putOpt("trans", l.trans?.name).putOpt("transSec", l.transSec?.toDouble())
                    .put("motion", l.motion.name).put("motionPower", l.motionPower.toDouble())
                    .put("tone", l.tone.name).put("bright", l.bright.toDouble())
                    .put("contrast", l.contrast.toDouble()).put("sat", l.sat.toDouble()))
            }
        })
        .put("musicVol", o.musicVol.toDouble()).put("videoVol", o.videoVol.toDouble()).put("fadeIn", o.fadeIn).put("fadeInSec", o.fadeInSec.toDouble()).put("fadeOutSec", o.fadeOutSec.toDouble()).put("fadeOut", o.fadeOut).put("trans", o.trans.name).put("secs", JSONArray(o.secs.map { it.toDouble() }))
        .put("vlook", JSONObject().put("turn", o.vlook.turn).put("zoom", o.vlook.zoom.toDouble()).put("px", o.vlook.x.toDouble()).put("py", o.vlook.y.toDouble()).put("back", o.vlook.back.name).put("tone", o.vlook.tone.name).put("bright", o.vlook.bright.toDouble())
            .put("contrast", o.vlook.contrast.toDouble()).put("sat", o.vlook.sat.toDouble()))
        .put("speed", o.speed.toDouble()).put("flipH", o.flipH).put("flipV", o.flipV)
    writeSafe(File(dir, "project.json")) { it.write(json.toString().toByteArray()) }
    // artyk galan suratlar pozulýar (json ýazylandan soň)
    val keepPhotos = photoFiles.toSet()
    val photoName = Regex("p(\\d+|_[0-9a-z]+)\\.jpg")
    dir.listFiles().orEmpty().forEach { f -> if (photoName.matches(f.name) && f.name !in keepPhotos) f.delete() }
}

// hiç bir taslamada ulanylmaýan şriftler; bir taslama okalmasa, hiç zat pozulmaýar
fun cleanFonts(ctx: Context, before: Long) {
    runCatching {
        val used = root(ctx).listFiles().orEmpty().map { File(it, "project.json") }.filter { it.exists() }
            .flatMap { file ->
                val blocks = JSONObject(file.readText()).getJSONArray("blocks")
                List(blocks.length()) { blocks.getJSONObject(it).optString("font") }
            }.toSet()
        ctx.filesDir.listFiles().orEmpty()
            .filter { it.name.startsWith("font_") && it.lastModified() < before && it.absolutePath !in used }
            .forEach { it.delete() }
    }
}

fun loadProject(ctx: Context, id: String): Project {
    val dir = File(root(ctx), id)
    val j = JSONObject(File(dir, "project.json").readText())
    val count = j.getInt("photos")
    // taze taslamalarda suratlaryn atlary "files" icinde; koneleride p0.jpg, p1.jpg ...
    val files = j.optJSONArray("files")?.let { a -> List(a.length()) { a.getString(it) } } ?: List(count) { "p$it.jpg" }
    // çalşylan aýdymlar taslama açylanda pozulýar: açyk taslamada undo olary yzyna getirip biler
    val keep = mutableSetOf(j.optString("music"))
    j.optJSONArray("tracks")?.let { a -> for (n in 0 until a.length()) keep += a.getJSONObject(n).getString("file") }
    dir.listFiles().orEmpty().filter { it.name.startsWith("music") && it.name !in keep }.forEach { it.delete() }
    // çalşylan wideolar hem taslama açylanda pozulýar (köne taslamalarda faýl "video")
    val videoName = j.optString("video", "video")
    dir.listFiles().orEmpty().filter { it.name.startsWith("video") && it.name != videoName }.forEach { it.delete() }
    val media = if (count == 0) loadVideo(ctx, Uri.fromFile(File(dir, videoName)))
    else loadPhotos(ctx, files.map { Uri.fromFile(File(dir, it)) }).let {
        it.photos!!.forEachIndexed { n, b -> PhotoFiles.names[b] = files[n] }
        // suratlaryň ýeri üýtgese-de, taslamanyň ekran ölçegi şol bir galýar
        Media(it.uri, j.optDouble("mediaRatio", it.ratio.toDouble()).toFloat(), it.duration, it.photos)
    }
    val list = j.getJSONArray("blocks")
    val blocks = List(list.length()) { n ->
        val b = list.getJSONObject(n)
        fun num(k: String) = b.getDouble(k).toFloat()
        Style(
            text = b.getString("text"), anim = Anim.valueOf(b.getString("anim")), highlight = b.getInt("highlight"),
            size = num("size"), x = num("x"), y = num("y"), start = b.getLong("start"), end = b.getLong("end"),
            color = b.getInt("color"), outline = b.getBoolean("outline"), neon = b.getBoolean("neon"),
            angle = b.optDouble("angle", 0.0).toFloat(), shadow = b.optBoolean("shadow", true), back = b.optInt("back", 0),
            align = b.optInt("align", 1), spacing = b.optDouble("spacing", 1.35).toFloat(),
            keep = b.getBoolean("keep"), font = if (b.has("font")) b.getString("font") else null,
            marks = b.optJSONArray("marks")?.let { a -> List(a.length()) { a.getLong(it) } },
        )
    }
    val looks = j.optJSONArray("looks")?.let { a ->
        List(a.length()) { n ->
            val l = a.getJSONObject(n)
            fun num(k: String) = l.getDouble(k).toFloat()
            Look(num("zoom"), num("x"), num("y"), l.getInt("turn"), num("angle"), Back.valueOf(l.getString("back")),
                if (l.has("trans")) Trans.valueOf(l.getString("trans")) else null,
                if (l.has("transSec")) num("transSec") else null,
                motion = runCatching { Motion.valueOf(l.optString("motion", "NONE")) }.getOrDefault(Motion.NONE),
                motionPower = l.optDouble("motionPower", 1.0).toFloat(),
                tone = runCatching { Tone.valueOf(l.optString("tone", "NONE")) }.getOrDefault(Tone.NONE),
                bright = l.optDouble("bright", 0.0).toFloat(), contrast = l.optDouble("contrast", 1.0).toFloat(),
                sat = l.optDouble("sat", 1.0).toFloat())
        }
    } ?: emptyList()
    var run = 0L // köne taslamalarda aýdymlar yzly-yzyna goýulýar
    val o = Options(
        vlook = j.optJSONObject("vlook")?.let { v ->
            Look(turn = v.optInt("turn", 0), zoom = v.optDouble("zoom", 1.0).toFloat(), x = v.optDouble("px", 0.0).toFloat(), y = v.optDouble("py", 0.0).toFloat(),
                back = runCatching { Back.valueOf(v.optString("back", "BLACK")) }.getOrDefault(Back.BLACK), tone = runCatching { Tone.valueOf(v.optString("tone", "NONE")) }.getOrDefault(Tone.NONE),
                bright = v.optDouble("bright", 0.0).toFloat(), contrast = v.optDouble("contrast", 1.0).toFloat(), sat = v.optDouble("sat", 1.0).toFloat())
        } ?: Look(),
        speed = j.optDouble("speed", 1.0).toFloat(), flipH = j.optBoolean("flipH"), flipV = j.optBoolean("flipV"),
        looks = looks, transSec = j.optDouble("transSec", 0.6).toFloat(),
        edgeIn = j.optBoolean("edgeIn"), edgeOut = j.optBoolean("edgeOut"),
        ratio = j.getDouble("ratio").toFloat(), res = j.getInt("res"), from = j.getLong("from"), to = j.getLong("to"),
        joins = j.optJSONArray("joins")?.let { a -> List(a.length()) { a.getLong(it) } } ?: emptyList(),
        voice = j.optJSONObject("voice")?.let { Track(Uri.fromFile(File(dir, it.getString("file"))), "Ses ýazgy", it.getLong("len"), it.optLong("start"), it.optLong("end"), at = it.optLong("at")) },
        voiceVol = j.optJSONObject("voice")?.optDouble("vol", 1.0)?.toFloat() ?: 1f,
        voiceFadeIn = j.optJSONObject("voice")?.optDouble("in", 0.0)?.toFloat() ?: 0f,
        voiceFadeOut = j.optJSONObject("voice")?.optDouble("out", 0.0)?.toFloat() ?: 0f,
        tracks = j.optJSONArray("tracks")?.let { a ->
            List(a.length()) { n ->
                val t = a.getJSONObject(n)
                Track(Uri.fromFile(File(dir, t.getString("file"))), t.optString("name", "Aýdym"), t.optLong("len"), t.optLong("start"), t.optLong("end"),
                    at = if (t.has("at")) t.optLong("at") else run,
                    vol = t.optDouble("vol", j.optDouble("musicVol", 1.0)).toFloat(),
                    fadeIn = t.optDouble("fin", if (j.optBoolean("fadeIn")) j.optDouble("fadeInSec", 2.0) else 0.0).toFloat(),
                    fadeOut = t.optDouble("fout", if (j.optBoolean("fadeOut")) j.optDouble("fadeOutSec", 2.0) else 0.0).toFloat(),
                ).also { run += it.span }
            }
        } ?: if (j.has("music")) listOf( // köne taslamalarda diňe bir aýdym bar
            Track(Uri.fromFile(File(dir, j.getString("music"))), j.optString("musicName", "Aýdym"), j.optLong("musicLen"), j.optLong("musicStart"))
        ) else emptyList(),
        musicVol = j.optDouble("musicVol", 1.0).toFloat(), fadeIn = j.optBoolean("fadeIn"), fadeInSec = j.optDouble("fadeInSec", 2.0).toFloat(), fadeOutSec = j.optDouble("fadeOutSec", 2.0).toFloat(), fadeOut = j.optBoolean("fadeOut"),
        // köne taslamalarda diňe "mute" bar
        videoVol = j.optDouble("videoVol", if (j.optBoolean("mute")) 0.0 else 1.0).toFloat(), trans = Trans.valueOf(j.getString("trans")), // köne taslamalarda hemme fotonyň wagty birmeňzeş ("seconds")
        secs = j.optJSONArray("secs")?.let { a -> List(a.length()) { a.getDouble(it).toFloat() } } ?: List(count) { j.optInt("seconds", 3).toFloat() },
    )
    return Project(media, blocks, o)
}
