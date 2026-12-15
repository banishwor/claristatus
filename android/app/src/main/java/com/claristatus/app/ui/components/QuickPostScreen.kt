package com.claristatus.app.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.claristatus.app.data.model.TrimRange
import com.claristatus.app.domain.*
import com.claristatus.app.ui.QuickPick
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.core.Motion
import io.github.artcraftandroid.capcraft.core.isPlaying
import io.github.artcraftandroid.capcraft.core.pause
import io.github.artcraftandroid.capcraft.core.play
import io.github.artcraftandroid.capcraft.core.positionUs
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.toBitmap
import kotlinx.coroutines.*

private val green = Color(0xff00d47d)
internal val aqua = Palette.Accent

@Composable
internal fun QuickPostScreen(
    pick: QuickPick, fhd: Boolean, onResolution: (Boolean) -> Unit,
    onChange: () -> Unit, onClose: () -> Unit, onOriginal: () -> Boolean
) {
    val e = pick.edit
    val dark = pick.editing
    var qualityOpen by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var guides by remember { mutableStateOf(true) }
    val split = if (fhd) 30_000L else 60_000L
    val preset = pick.quality.applyTo(TargetConfigResolver.resolvePreset(split))
    val valid = e.frames <= 7200L
    val count = when {
        !valid -> 0
        e.changed -> statusRanges(e.frames, split).size
        else -> VideoSplitter.calculateSplitsForRange(TrimRange(0L, e.sourceMs), split).size
    }
    val mb = (preset.effectiveBitrateBps + 128_000.0) * e.durationUs / 8e12
    fun back() {
        when {
            dark -> pick.editing = false
            e.changed -> discard = true
            else -> onClose()
        }
    }
    BackHandler(enabled = dark || e.changed) { back() }
    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = aqua, surface = Palette.EditorTop)
        else lightColorScheme(primary = Color(0xff006b49), surface = Color.White)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { back() }) { Icon(Icons.Default.ArrowBack, "Back") }
                    Text(if (dark) "Basic edit" else "Quick Post", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium)
                    if (dark) {
                        IconButton(onClick = { pick.step(true) }, enabled = pick.canUndo) {
                            Icon(Icons.Default.Undo, "Undo")
                        }
                        IconButton(onClick = { pick.step(false) }, enabled = pick.canRedo) {
                            Icon(Icons.Default.Redo, "Redo")
                        }
                        TextButton(onClick = { pick.editing = false }) { Text("Done") }
                    }
                    else TextButton(onClick = onChange) { Text("Change") }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (!preparing && valid) {
                        if (e.changed || dark) QuickMonitor(pick, dark && pick.tool == 1, guides)
                        else VideoPlayerView(pick.uri, TrimRange(0, e.sourceMs),
                            Modifier.fillMaxSize(), isPlaying = false)
                    } else Text(if (valid) "Preparing…" else "Trim or increase speed to stay within four minutes.")
                }
                if (dark) {
                    QuickControls(pick, guides) { guides = !guides }
                } else {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { pick.editing = true }, modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(6.dp)) { Text(if (e.changed) "Edit again" else "Basic edit") }
                        OutlinedButton(onClick = { qualityOpen = true }, modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(6.dp)) { Text(pick.quality.label + " ▾") }
                        if (e.changed) IconButton(onClick = { discard = true }) { Icon(Icons.Default.Delete, "Discard edits") }
                    }
                }
                if (valid) Text(
                    "%s · %.2f s · %d %s · Est. %.1f MB".format(if (fhd) "FHD" else "HD",
                        e.durationUs / 1e6, count, if (count == 1) "part" else "parts", mb),
                    modifier = Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall
                )
                if (dark) QuickDock(pick)
                else Button(
                    onClick = {
                        if (pick.active) {
                            if (e.changed) preparing = true
                            else if (!onOriginal()) error = "Couldn’t start preparation. Try again."
                        }
                    }, enabled = valid && !preparing,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = green, contentColor = Color.Black)
                ) { Text("Post HD") }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (qualityOpen) AlertDialog(
            onDismissRequest = { qualityOpen = false }, title = { Text("Video quality") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row {
                        listOf(true, false).forEach { full ->
                            FilterChip(selected = fhd == full, onClick = { onResolution(full) },
                                label = { Text(if (full) "FHD · 30 s" else "HD · 60 s") })
                        }
                    }
                    QuickQuality.entries.forEach { option ->
                        val spec = option.applyTo(TargetConfigResolver.resolvePreset(split))
                        Row(Modifier.fillMaxWidth().clickable { pick.quality = option }.heightIn(min = 52.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(option == pick.quality, onClick = null)
                            Text(option.label, Modifier.padding(horizontal = 8.dp).weight(1f))
                            Text("${spec.targetBitrateBps / 1e6} Mbps")
                        }
                    }
                    Text("Classic uses the original settings. Higher bitrates increase file size.")
                }
            }, confirmButton = { TextButton(onClick = { qualityOpen = false }) { Text("Done") } }
        )
        if (discard) AlertDialog(onDismissRequest = { discard = false },
            title = { Text("Discard all edits?") }, text = { Text("Your original video will stay unchanged.") },
            confirmButton = { TextButton(onClick = {
                pick.discard()
                discard = false
            }) { Text("Discard edits") } },
            dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep edits") } })
        error?.let { message -> AlertDialog(onDismissRequest = { error = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("Back to preview") } }) }
        if (preparing) QuickPrepare(pick, e, fhd, onClose) { preparing = false }
    }
}

@Composable
private fun QuickMonitor(pick: QuickPick, textTool: Boolean, guides: Boolean) {
    val edit = pick.edit
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var rendered by remember { mutableStateOf<QuickEdit?>(null) }
    var at by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { playing = false; resumed = false }
    }
    LaunchedEffect(edit, resumed, retry) {
        if (!resumed) return@LaunchedEffect
        failed = false
        playing = false
        delay(120)
        try {
            pick.timeline.use(edit) { session ->
                at = at.coerceAtMost(edit.durationUs - 1)
                var running = false
                var last = -1L
                while (currentCoroutineContext().isActive) {
                    if (running != playing) {
                        if (playing && at >= edit.durationUs - 33_334) at = 0
                        running = playing
                        withContext(Threads.commands) { if (running) play(at) else pause() }
                    }
                    if (running) {
                        val (now, audible) = withContext(Threads.commands) { positionUs() to isPlaying() }
                        if (playing) {
                            at = now.coerceIn(0L, edit.durationUs - 1)
                            if (!audible || at >= edit.durationUs - 1) playing = false
                        }
                    }
                    if (at != last) {
                        last = at
                        image = withContext(Threads.preview) {
                            session.frame(last, 360u, 600u, if (running) Motion.PLAYING else Motion.STILL).toBitmap()
                        } ?: error("No frame")
                        rendered = edit
                    }
                    delay(if (running) 16 else 50)
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true; playing = false; image = null }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).aspectRatio(.6f).background(Color.Black)
            .pointerInput(textTool) {
                if (textTool) detectDragGestures { change, delta ->
                    change.consume()
                    pick.edit = pick.edit.move(delta.x / size.width, delta.y / size.height)
                }
            }, contentAlignment = Alignment.Center) {
            image?.let { Image(it.asImageBitmap(), if (rendered == edit) "Edited video" else "Updating preview", Modifier.fillMaxSize()) }
            if (textTool && guides) for (alignment in listOf(Alignment.TopCenter, Alignment.BottomCenter)) {
                Box(Modifier.align(alignment).fillMaxWidth().fillMaxHeight(.18f)
                    .background(Color.Black.copy(alpha = .65f)), contentAlignment = Alignment.Center) {
                    Text("Keep clear", color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (image == null && !failed) CircularProgressIndicator()
        }
        if (failed) TextButton(onClick = { failed = false; retry++ }) { Text("Can’t preview these edits. Retry") }
        else Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { playing = !playing }) {
                Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Pause" else "Play")
            }
            Slider(at.toFloat().coerceAtMost(edit.durationUs.toFloat()), {
                playing = false; at = it.toLong().coerceAtMost(edit.durationUs - 1)
            }, Modifier.weight(1f), valueRange = 0f..edit.durationUs.toFloat())
            Text("%.1f s".format(at / 1e6))
        }
    }
}

@Composable
private fun QuickPrepare(pick: QuickPick, edit: QuickEdit, fhd: Boolean, delivered: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var progress by remember { mutableFloatStateOf(0f) }
    var retryPart by remember { mutableStateOf<Int?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var parts by remember { mutableStateOf<List<PreparedStatus>?>(null) }
    LaunchedEffect(attempt) {
        progress = 0f
        retryPart = null
        failed = false
        var files: List<PreparedStatus>? = null
        try {
            pick.timeline.use(edit) { session ->
                files = prepareStatus(context, session, fhd, { progress = it }, pick.quality) { retryPart = it }
            }
            ensureActive()
            check(pick.active && pick.edit == edit)
            parts = checkNotNull(files)
            files = null
        } catch (_: TimeoutCancellationException) { failed = true }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
        finally { files?.forEach { it.file.delete() } }
    }
    DisposableEffect(Unit) { onDispose { parts?.forEach { it.file.delete() } } }
    val ready = parts
    if (ready != null && pick.active) {
        RustPostDialog(ready.map { RustPostPart(it.file, it.ms, it.width, it.height) }, close,
            onDeliveredClose = delivered)
    } else AlertDialog(onDismissRequest = close, title = {
        Text(if (failed) "Couldn’t prepare video" else "Preparing video")
    }, text = {
        Column {
            if (failed) Text("Check your media and free space. Your edits are still here. Nothing was posted.")
            else {
                LinearProgressIndicator(progress = { progress })
                Text("${(progress * 100).toInt()}%")
                retryPart?.let { Text("Retrying part ${it + 1} at a lower bitrate") }
            }
        }
    }, confirmButton = {
        if (failed) TextButton(onClick = { attempt++ }) { Text("Retry") }
    }, dismissButton = { TextButton(onClick = close) { Text(if (failed) "Back to preview" else "Cancel") } })
}
