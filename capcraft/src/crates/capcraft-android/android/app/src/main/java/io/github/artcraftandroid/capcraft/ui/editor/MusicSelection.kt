// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.artcraftandroid.capcraft.ui.editor

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.artcraftandroid.capcraft.core.MobileSession
import io.github.artcraftandroid.capcraft.core.TimelineView

// The host supplies the optional picker. Standalone CapCraft retains its own local shelf.
class SongScene(val aspect: Float, val seek: (Long) -> Unit, val frame: () -> android.graphics.Bitmap?)
typealias MusicPicker = @Composable (Long, SongScene, () -> Unit, (Uri, Long, Uri?) -> Unit) -> Unit
val LocalMusicPicker = staticCompositionLocalOf<MusicPicker?> { null }

fun MobileSession.addMusicWindow(path: String, atUs: Long, offsetUs: Long, lengthUs: Long): TimelineView {
    require(atUs >= 0 && offsetUs >= 0 && lengthUs >= 100_000)
    val added = addAudio(importSound(path).id, atUs)
    val id = added.createdId
    try {
        val duration = added.rows.flatMap { it.clips }.single { it.id == id }.durationUs
        require(duration - offsetUs >= 100_000)
        val wanted = minOf(lengthUs, duration - offsetUs)
        // Audio rows are non-magnetic. Trimming the head advances BOTH the source
        // and the lane start. Move back to the insertion point before trimming the tail.
        if (offsetUs > 0) {
            trim(id, true, offsetUs)
            moveClip(id, "", atUs)
        }
        if (duration - offsetUs > wanted) trim(id, false, wanted - (duration - offsetUs))
        val result = view()
        val clip = result.rows.flatMap { it.clips }.single { it.id == id }
        check(kotlin.math.abs(clip.startUs - atUs) <= 1 && kotlin.math.abs(clip.durationUs - wanted) <= 1)
        return result.copy(createdId = id)
    } catch (failure: Exception) {
        runCatching { delete(listOf(id)) }
        throw failure
    }
}

// A full-canvas transparent image uses the same placement as CapCraft drawings.
fun MobileSession.addSongArt(path: String, at: Long, duration: Long): TimelineView {
    val overlay = addOverlay(import(path).id, at)
    val id = overlay.createdId
    try {
        val before = overlay.rows.flatMap { it.clips }.single { it.id == id }
        if (before.durationUs != duration) trim(id, false, duration - before.durationUs)
        val result = view()
        val actual = result.rows.flatMap { it.clips }.single { it.id == id }
        check(actual.startUs == at && kotlin.math.abs(actual.durationUs - duration) <= 1)
        return result.copy(createdId = id)
    } catch (failure: Exception) {
        runCatching { delete(listOf(id)) }
        throw failure
    }
}
