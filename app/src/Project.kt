package com.beehepbe.textwideo

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class Project(val media: Media, val blocks: List<Style>, val options: Options)

private fun root(ctx: Context) = File(ctx.filesDir, "projects").apply { mkdirs() }

fun listProjects(ctx: Context): List<Pair<String, String>> =
    root(ctx).listFiles().orEmpty().filter { File(it, "project.json").exists() }.sortedByDescending { it.name }
        .map { it.name to java.text.SimpleDateFormat("dd.MM.yyyy HH:mm").format(java.util.Date(it.name.toLong())) }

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
        ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
        check(tmp.renameTo(File(dir, name)))
    }
    if (m.photos == null) copy(m.uri, "video")
    else m.photos.forEachIndexed { i, b ->
        val f = File(dir, "p$i.jpg")
        if (rewritePhotos || !f.exists()) writeSafe(f) { check(b.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
    }
    val music = o.music?.let {
        val own = it.scheme == "file" && it.path?.startsWith(dir.path) == true
        val name = if (own) it.lastPathSegment!! else "music${it.toString().hashCode()}"
        copy(it, name)
        name
    }
    val list = JSONArray()
    blocks.forEach { s ->
        list.put(JSONObject().put("text", s.text).put("anim", s.anim.name).put("highlight", s.highlight)
            .put("size", s.size.toDouble()).put("x", s.x.toDouble()).put("y", s.y.toDouble())
            .put("start", s.start).put("end", s.end).put("color", s.color).put("outline", s.outline)
            .put("neon", s.neon).put("angle", s.angle.toDouble()).put("shadow", s.shadow).put("back", s.back).put("keep", s.keep).putOpt("font", s.font)
            .putOpt("marks", s.marks?.let { JSONArray(it) }))
    }
    val json = JSONObject().put("photos", m.photos?.size ?: 0).put("blocks", list)
        .put("ratio", o.ratio.toDouble()).put("res", o.res).put("from", o.from).put("to", o.to)
        .putOpt("music", music).put("musicName", o.musicName).put("musicLen", o.musicLen).put("musicStart", o.musicStart)
        .put("musicVol", o.musicVol.toDouble()).put("videoVol", o.videoVol.toDouble()).put("fadeIn", o.fadeIn).put("fadeOut", o.fadeOut).put("trans", o.trans.name).put("secs", JSONArray(o.secs))
    writeSafe(File(dir, "project.json")) { it.write(json.toString().toByteArray()) }
    // artyk galan suratlar pozulýar (json ýazylandan soň)
    dir.listFiles().orEmpty().forEach { f ->
        val oldPhoto = Regex("p(\\d+)\\.jpg").matchEntire(f.name)
            ?.let { it.groupValues[1].toInt() >= (m.photos?.size ?: 0) } == true
        if (oldPhoto) f.delete()
    }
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
    // çalşylan aýdymlar taslama açylanda pozulýar: açyk taslamada undo olary yzyna getirip biler
    dir.listFiles().orEmpty().filter { it.name.startsWith("music") && it.name != j.optString("music") }.forEach { it.delete() }
    val media = if (count == 0) loadVideo(ctx, Uri.fromFile(File(dir, "video")))
    else loadPhotos(ctx, List(count) { Uri.fromFile(File(dir, "p$it.jpg")) })
    val list = j.getJSONArray("blocks")
    val blocks = List(list.length()) { n ->
        val b = list.getJSONObject(n)
        fun num(k: String) = b.getDouble(k).toFloat()
        Style(
            text = b.getString("text"), anim = Anim.valueOf(b.getString("anim")), highlight = b.getInt("highlight"),
            size = num("size"), x = num("x"), y = num("y"), start = b.getLong("start"), end = b.getLong("end"),
            color = b.getInt("color"), outline = b.getBoolean("outline"), neon = b.getBoolean("neon"),
            angle = b.optDouble("angle", 0.0).toFloat(), shadow = b.optBoolean("shadow", true), back = b.optInt("back", 0),
            keep = b.getBoolean("keep"), font = if (b.has("font")) b.getString("font") else null,
            marks = b.optJSONArray("marks")?.let { a -> List(a.length()) { a.getLong(it) } },
        )
    }
    val o = Options(
        ratio = j.getDouble("ratio").toFloat(), res = j.getInt("res"), from = j.getLong("from"), to = j.getLong("to"),
        music = if (j.has("music")) Uri.fromFile(File(dir, j.getString("music"))) else null,
        musicName = j.optString("musicName", "Aýdym"), musicLen = j.optLong("musicLen"), musicStart = j.optLong("musicStart"),
        musicVol = j.optDouble("musicVol", 1.0).toFloat(), fadeIn = j.optBoolean("fadeIn"), fadeOut = j.optBoolean("fadeOut"),
        // köne taslamalarda diňe "mute" bar
        videoVol = j.optDouble("videoVol", if (j.optBoolean("mute")) 0.0 else 1.0).toFloat(), trans = Trans.valueOf(j.getString("trans")), // köne taslamalarda hemme fotonyň wagty birmeňzeş ("seconds")
        secs = j.optJSONArray("secs")?.let { a -> List(a.length()) { a.getInt(it) } } ?: List(count) { j.optInt("seconds", 3) },
    )
    return Project(media, blocks, o)
}
