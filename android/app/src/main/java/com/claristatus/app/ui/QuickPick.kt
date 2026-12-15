package com.claristatus.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import com.claristatus.app.data.model.VideoMetadata
import com.claristatus.app.domain.*

/** Owned by MainViewModel through rotation. No saved draft after process death. */
internal class QuickPick(context: Context, val uri: Uri, val meta: VideoMetadata) {
    val timeline = QuickTimeline(context, uri, meta)
    var edit by mutableStateOf(QuickEdit(meta.durationMs))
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
