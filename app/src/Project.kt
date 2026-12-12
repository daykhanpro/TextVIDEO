package com.beehepbe.textwideo

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class Project(val media: Media, val blocks: List<Style>, val options: Options)

private fun dir(ctx: Context) = File(ctx.filesDir, "project").apply { mkdirs() }

fun hasProject(ctx: Context) = File(dir(ctx), "project.json").exists()

fun saveProject(ctx: Context, m: Media, blocks: List<Style>, o: Options) {
    val dir = dir(ctx)
    // ilki wagtlaýyn faýla ýazýarys: çeşme şol faýlyň özi bolup biler
    fun copy(uri: Uri, name: String) {
        val tmp = File(dir, "$name.tmp")
        ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
        check(tmp.renameTo(File(dir, name)))
    }
    if (m.photos == null) copy(m.uri, "video")
    else m.photos.forEachIndexed { i, b -> File(dir, "p$i.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) } }
    o.music?.let { copy(it, "music") }
    val list = JSONArray()
    blocks.forEach { s ->
        list.put(JSONObject().put("text", s.text).put("anim", s.anim.name).put("highlight", s.highlight)
            .put("size", s.size.toDouble()).put("x", s.x.toDouble()).put("y", s.y.toDouble())
            .put("start", s.start).put("end", s.end).put("color", s.color).put("outline", s.outline)
            .put("neon", s.neon).put("keep", s.keep).putOpt("font", s.font)
            .putOpt("marks", s.marks?.let { JSONArray(it) }))
    }
    val json = JSONObject().put("photos", m.photos?.size ?: 0).put("blocks", list)
        .put("ratio", o.ratio.toDouble()).put("res", o.res).put("from", o.from).put("to", o.to)
        .put("music", o.music != null).put("mute", o.mute).put("trans", o.trans.name).put("seconds", o.seconds)
    File(dir, "project.json").writeText(json.toString())
}

fun loadProject(ctx: Context): Project {
    val dir = dir(ctx)
    val j = JSONObject(File(dir, "project.json").readText())
    val count = j.getInt("photos")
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
            keep = b.getBoolean("keep"), font = if (b.has("font")) b.getString("font") else null,
            marks = b.optJSONArray("marks")?.let { a -> List(a.length()) { a.getLong(it) } },
        )
    }
    val o = Options(
        ratio = j.getDouble("ratio").toFloat(), res = j.getInt("res"), from = j.getLong("from"), to = j.getLong("to"),
        music = if (j.getBoolean("music")) Uri.fromFile(File(dir, "music")) else null,
        mute = j.getBoolean("mute"), trans = Trans.valueOf(j.getString("trans")), seconds = j.getInt("seconds"),
    )
    return Project(media, blocks, o)
}
