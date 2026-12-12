package com.claristatus.app.domain

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class RecentProject(val id: Long, val label: String, val convertedPath: String, val quality: String, val createdAt: Long)

/** Local-only recent projects. Converted file is app-owned (filesDir);
 *  source Uri is never stored. Cap 20, delete removes metadata + copy. */
object RecentProjects {
    private fun file(ctx: Context) = File(ctx.filesDir, "recent-projects.json")
    fun list(ctx: Context): List<RecentProject> = runCatching {
        val arr = JSONArray(file(ctx).takeIf { it.exists() }?.readText() ?: "[]")
        (0 until arr.length()).mapNotNull { runCatching { val o = arr.getJSONObject(it)
            RecentProject(o.getLong("id"), o.getString("label"), o.getString("path"), o.getString("quality"), o.getLong("createdAt")) }.getOrNull() }
    }.getOrDefault(emptyList())
    fun add(ctx: Context, converted: File, quality: String) {
        val dir = File(ctx.filesDir, "recent").apply { mkdirs() }
        val key = (converted.absolutePath + converted.length()).hashCode().toUInt()
        val copy = File(dir, "$key-${converted.name}")
        if (list(ctx).any { it.convertedPath == copy.absolutePath }) return
        runCatching { converted.copyTo(copy, overwrite = true) }.getOrElse { copy.delete(); return }
        val all = listOf(RecentProject(key.toLong(), converted.name, copy.absolutePath, quality, System.currentTimeMillis())) + list(ctx)
        val items = all.distinctBy { it.convertedPath }.take(20)
        all.drop(20).forEach { File(it.convertedPath).delete() }
        save(ctx, items)
    }
    fun delete(ctx: Context, id: Long) {
        val items = list(ctx); items.firstOrNull { it.id == id }?.let { File(it.convertedPath).delete() }
        save(ctx, items.filter { it.id != id })
    }
    private fun save(ctx: Context, items: List<RecentProject>) {
        val arr = JSONArray(); items.forEach { arr.put(JSONObject()
            .put("id", it.id).put("label", it.label).put("path", it.convertedPath)
            .put("quality", it.quality).put("createdAt", it.createdAt)) }
        runCatching { file(ctx).writeText(arr.toString()) }
    }
}
