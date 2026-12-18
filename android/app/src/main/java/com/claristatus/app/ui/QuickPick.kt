package com.claristatus.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import com.claristatus.app.data.model.VideoMetadata
import com.claristatus.app.domain.*

/** Owned by MainViewModel through rotation. No saved draft after process death. */
internal class QuickPick(context: Context, val uri: Uri, val meta: VideoMetadata) {
    val timeline = QuickTimeline(context, uri, meta)
    private val undo = mutableStateListOf<QuickEdit>()
    private val redo = mutableStateListOf<QuickEdit>()
    private var lastChangeMs = 0L
    private var lastTool = -1
    private var current by mutableStateOf(QuickEdit(meta.durationMs))
    var edit: QuickEdit
        get() = current
        set(value) {
            if (value == current) return
            val now = android.os.SystemClock.elapsedRealtime()
            // Collapse consecutive slider and drag events, never different tools.
            if (undo.isEmpty() || lastTool != tool || now - lastChangeMs > 400 || current.music != value.music) {
                if (undo.size == 60) undo.removeAt(0)
                undo.add(current)
            }
            lastChangeMs = now
            lastTool = tool
            redo.clear()
            current = value
        }
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()
    fun step(back: Boolean) {
        val from = if (back) undo else redo
        if (from.isEmpty()) return
        (if (back) redo else undo).add(current)
        current = from.removeAt(from.lastIndex)
        lastTool = -1
    }
    fun discard() {
        undo.clear()
        redo.clear()
        current = QuickEdit(meta.durationMs)
        lastTool = -1
    }
    var caption by mutableStateOf("")
    var quality by mutableStateOf(QuickQuality.CLASSIC)
    var editing by mutableStateOf(false)
    var tool by mutableIntStateOf(0)
    var active by mutableStateOf(true)
        private set

    fun release() {
        active = false
        timeline.release()
    }
}
