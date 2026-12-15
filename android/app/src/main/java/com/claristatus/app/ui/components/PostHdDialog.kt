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
    var result by remember { mutableStateOf<List<PreparedStatus>?>(null) }
    DisposableEffect(Unit) {
        onDispose { result?.forEach { it.file.delete() } }
    }
    result?.let { parts ->
        RustPostDialog(parts.map { RustPostPart(it.file, it.ms, it.width, it.height) }, close)
        return
    }

    fun prepare(fhd: Boolean, testTargetBps: Int? = null) {
        if (job != null) return
        progress = 0f
        retryPart = null
        error = null
        job = scope.launch {
            try {
                result = prepareStatus(
                    context, session, fhd, { progress = it }, { retryPart = it }, testTargetBps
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
                else -> Text("Choose a quality. You can review before sending. Test rungs are ladder-up only.")
            }
        },
        confirmButton = {
            if (job == null) {
                Column {
                    Row {
                        TextButton(onClick = { prepare(false) }) { Text("HD · 60s") }
                        Button(onClick = { prepare(true) }) { Text("FHD · 30s") }
                    }
                    // TEST ONLY ladder-up rungs (Bani-approved 2026-12-15).
                    Row {
                        TextButton(onClick = { prepare(true, 4_500_000) }) { Text("Test 4.5") }
                        TextButton(onClick = { prepare(true, 5_500_000) }) { Text("Test 5.5") }
                        TextButton(onClick = { prepare(true, 7_000_000) }) { Text("Test 7") }
                    }
                    Row {
                        TextButton(onClick = { prepare(true, 9_000_000) }) { Text("Test 9") }
                        TextButton(onClick = { prepare(true, 12_000_000) }) { Text("Test 12") }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { dismiss() }, enabled = !cancelling) { Text("Cancel") }
        }
    )
}
