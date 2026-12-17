package com.claristatus.app.domain

import android.content.Context
import android.net.Uri
import io.github.artcraftandroid.capcraft.ui.editor.addMusicWindow
import io.github.artcraftandroid.capcraft.ui.editor.addSongArt
import com.claristatus.app.data.model.VideoMetadata
import io.github.artcraftandroid.capcraft.CapCraftEngine
import io.github.artcraftandroid.capcraft.core.*
import io.github.artcraftandroid.capcraft.engine.Threads
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.abs

/** One pick owns the source copies. Never enter CapCraft's saved project list. */
internal class QuickTimeline(private val context: Context, private val uri: Uri, private val meta: VideoMetadata) {
    private val folder = File(context.cacheDir, "quick-" + UUID.randomUUID())
    private val lease = Mutex()
    private var song: String? = null
    @Volatile private var released = false

    fun release() {
        released = true
        CoroutineScope(Threads.commands).launch { lease.withLock { folder.deleteRecursively() } }
    }

    private fun local(input: Uri, name: String): String {
        val file = File(folder, name)
        if (!file.exists()) {
            val pending = File(folder, "$name.partial")
            try {
                checkNotNull(context.contentResolver.openInputStream(input)).use { stream ->
                    pending.outputStream().use { stream.copyTo(it) }
                }
                check(pending.length() > 0 && pending.renameTo(file))
            } finally { pending.delete() }
        }
        return file.absolutePath
    }

    /** Rebuild from an immutable snapshot. No intermediate export or mutated source. */
    suspend fun use(edit: QuickEdit, block: suspend (MobileSession) -> Unit) = lease.withLock {
        CapCraftEngine.init(context).await().getOrThrow()
        var opened: MobileSession? = null
        try {
            withContext(Threads.commands) {
                check(!released)
                check(folder.isDirectory || folder.mkdirs())
                val video = local(uri, "source.mp4")
                if (song != edit.music) {
                    for (name in listOf("music.m4a", "music.webm")) {
                        val old = File(folder, name)
                        check(!old.exists() || old.delete())
                    }
                    song = null
                }
                val sound = edit.music?.let { selected ->
                    local(Uri.parse(selected), if (selected.endsWith(".webm")) "music.webm" else "music.m4a").also { song = selected }
                }
                ensureActive()
                val session = MobileSession.open(folder.path)
                opened = session
                session.populate(edit, video, sound)
            }
            block(checkNotNull(opened))
        } finally {
            withContext(NonCancellable + Threads.commands) {
                opened?.let {
                    runCatching { pause() }
                    runCatching { clearPlayback() }
                    it.destroy()
                }
            }
        }
    }

    private fun MobileSession.populate(e: QuickEdit, video: String, sound: String?) {
        val clip = addToMain(listOf(import(video).id), 0L).rows.flatMap { it.clips }.single()
        setCanvas(1152u, 1920u)
        fun command(op: String, id: String, fields: JSONObject.() -> Unit) {
            val json = JSONObject().put("op", op).put("clipId", id).apply(fields)
            apply(json.toString(), null)
        }
        fun patch(id: String, fields: JSONObject.() -> Unit) =
            command("updateClip", id) { put("patch", JSONObject().apply(fields)) }

        if (e.end < e.sourceMs) trim(clip.id, false, e.end * 1000 - clip.durationUs)
        if (e.start > 0) trim(clip.id, true, e.start * 1000)
        if (e.speed != 1.0) command("setClipSpeed", clip.id) { put("speed", e.speed) }
        patch(clip.id) { put("volume", e.videoVolume.toDouble()); put("preservePitch", true) }
        if (e.crop) {
            require(meta.hasKnownDimensions)
            val ratio = meta.displayWidth.toDouble() / meta.displayHeight / .6
            command("setClipTransform", clip.id) {
                put("scale", maxOf(ratio, 1 / ratio))
                put("offsetX", 0); put("offsetY", 0); put("rotation", 0)
            }
        }
        val length = view().durationUs
        check(abs(length - e.durationUs) <= 33_334L)
        e.effect?.let {
            val layer = addLayer(it, e.filter.title, 0L, length)
            patch(layer.createdId) { put("opacity", e.intensity.toDouble()) }
        }
        if (e.text.isNotBlank()) {
            val style = JSONObject().put("content", e.text).put("fontFamily", "Inter")
                .put("fontWeight", 700).put("fontSize", e.size.toDouble())
                .put("color", e.color).put("shadow", true)
            val title = addText(0L, length, style.toString())
            // Use CapCraft's measured bounds, including the font's baseline offset.
            val box = clipBoxes(0L).first { it.clipId == title.createdId }
            val placement = safeTitle(e, box.width, box.height, box.cx, box.cy)
            command("setClipTransform", title.createdId) {
                put("offsetX", placement.x); put("offsetY", placement.y)
                put("scale", placement.scale); put("rotation", 0)
            }
        }
        sound?.let {
            val added = if (e.musicTitle == null) addAudio(importSound(it).id, 0L)
                else addMusicWindow(it, 0L, e.musicOffsetUs, length)
            val music = added.rows.flatMap { row -> row.clips }.single { c -> c.id == added.createdId }
            if (music.durationUs > length) trim(music.id, false, length - music.durationUs)
            patch(music.id) { put("volume", e.musicVolume.toDouble()) }
            e.selection?.png?.let { art -> addSongArt(art.absolutePath, 0L, minOf(length, music.durationUs)) }
        }
        check(abs(view().durationUs - length) <= 33_334L)
    }
}
