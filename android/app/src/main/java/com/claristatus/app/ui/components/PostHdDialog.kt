package com.claristatus.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.claristatus.app.domain.PreparedStatus
import com.claristatus.app.domain.prepareStatus
import io.github.artcraftandroid.capcraft.core.MobileSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

/** Stays inside the editor, including on failure. Only verified final parts
 * can reach the existing audience/recipient confirmation UI. */
@Composable
internal fun PostHdDialog(session: MobileSession, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var cancelling by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var retryPart by remember { mutableStateOf<Int?>(null) }
    var qualityMbps by remember { mutableIntStateOf(8) }
    var result by remember { mutableStateOf<List<PreparedStatus>?>(null) }
    DisposableEffect(Unit) {
        onDispose { result?.forEach { it.file.delete() } }
    }
    result?.let { parts ->
        RustPostDialog(parts.map { RustPostPart(it.file, it.ms, it.width, it.height) }, close)
        return
    }

    fun prepare(fhd: Boolean, qualityTargetBps: Int? = null) {
        if (job != null) return
        progress = 0f
        retryPart = null
        error = null
        job = scope.launch {
            try {
                result = prepareStatus(
                    context, session, fhd, { progress = it }, { retryPart = it }, qualityTargetBps
                )
            } catch (_: TimeoutCancellationException) {
                error = "Preparation timed out. No video was posted."
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = failure.message ?: "Preparation failed. No video was posted."
            } finally {
                job = null
                if (cancelling) close()
            }
        }
    }
    fun dismiss() {
        val running = job
        if (running == null) close() else {
            cancelling = true
            running.cancel()
        }
    }
    AlertDialog(
        onDismissRequest = { dismiss() },
        title = { Text("Post HD") },
        text = {
            when {
                cancelling -> Text("Cancelling…")
                job != null -> Text(
                    retryPart?.let { "Retrying part ${it + 1} at a lower bitrate · ${(progress * 100).toInt()}%" }
                        ?: "Preparing Status · ${(progress * 100).toInt()}%"
                )
                error != null -> Text("Could not prepare Status. ${error.orEmpty()} Choose a preset to retry.")
                else -> Text("Choose a quality. You can review before sending. Higher quality means a larger file and slower upload.")
            }
        },
        confirmButton = {
            if (job == null) {
                Column {
                    Row {
                        FilterChip(selected = qualityMbps == 4, onClick = { qualityMbps = 4 },
                            label = { Text("4 · Smaller") })
                        FilterChip(selected = qualityMbps == 8, onClick = { qualityMbps = 8 },
                            label = { Text("8 · Balanced") })
                        FilterChip(selected = qualityMbps == 12, onClick = { qualityMbps = 12 },
                            label = { Text("12 · Max") })
                    }
                    Row {
                        TextButton(onClick = { prepare(false) }) { Text("HD · 60s") }
                        Button(onClick = { prepare(true, qualityMbps * 1_000_000) }) {
                            Text("FHD · 30s")
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { dismiss() }, enabled = !cancelling) { Text("Cancel") }
        }
    )
}
