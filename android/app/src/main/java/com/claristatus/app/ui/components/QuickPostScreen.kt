package com.claristatus.app.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.claristatus.app.data.model.TrimRange
import com.claristatus.app.domain.*
import com.claristatus.app.ui.QuickPick
import io.github.artcraftandroid.capcraft.ui.Palette
import kotlinx.coroutines.*

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.claristatus.app.data.model.LandscapeFramingMode
import com.claristatus.app.data.model.RotationAngle

// Preserve playback space on short phones while keeping 48 dp input targets.
internal val compactStage: Boolean
    @Composable get() = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 740

internal val aqua = Palette.Accent
internal val ink = Color(0xff102222)
internal val well = Color(0xff292a2c)
internal val green = Color(0xff00d67e)
internal val quiet = Color(0xffa3a3a3)

internal data class ClassicFraming(
    val mode: LandscapeFramingMode, val angle: RotationAngle, val intro: Boolean,
    val select: (LandscapeFramingMode) -> Unit, val flip: () -> Unit, val toggleIntro: (Boolean) -> Unit
)

internal class Playback {
    var songDialog by mutableStateOf(false)
    var frame: Bitmap? = null
    var at by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var muted by mutableStateOf(false)
    var seek by mutableStateOf<Long?>(null)
    fun scrub(time: Long) {
        playing = false
        at = time.coerceAtLeast(0)
        seek = at
    }
}

internal fun estimate(rate: QuickQuality, split: Long, us: Long): String {
    val preset = rate.applyTo(TargetConfigResolver.resolvePreset(split))
    return "Est. %.1f MB".format((preset.effectiveBitrateBps + 128_000.0) * us / 8e12)
}

@Composable
internal fun QuickPostScreen(
    pick: QuickPick, fhd: Boolean, framing: ClassicFraming, poster: Bitmap?,
    onResolution: (Boolean) -> Unit, onChange: () -> Unit, onClose: () -> Unit, onOriginal: () -> Boolean
) {
    val e = pick.edit
    val dark = pick.editing
    com.claristatus.app.ui.theme.SystemBarContrast(!dark)
    val landscape = !e.changed && pick.meta.displayWidth > pick.meta.displayHeight
    val intro = if (landscape && framing.mode == LandscapeFramingMode.ROTATE && framing.intro) 5000L else 0L
    val split = if (fhd) 30_000L else 60_000L
    val duration = e.durationUs + intro * 1000
    val valid = e.frames <= 7200L
    val partTimes = when {
        !valid -> emptyList()
        e.changed -> statusRanges(e.frames, split).map { it.durationUs }
        else -> VideoSplitter.calculateSplitsForRange(TrimRange(0L, e.sourceMs), split, intro).map {
            (it.trimRange.durationMs + if (it.hasIntroAnimation) intro else 0L) * 1000L
        }
    }
    val count = partTimes.size
    val format = if (fhd) "FHD" else "HD"
    val player = remember(pick) { Playback() }
    var quality by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var guides by remember { mutableStateOf(true) }
    fun back() {
        player.playing = false
        when {
            full -> full = false
            dark -> pick.editing = false
            e.changed -> discard = true
            else -> onClose()
        }
    }
    BackHandler(enabled = dark || e.changed) { back() }
    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = aqua, surface = Palette.EditorTop)
        else lightColorScheme(primary = Color(0xff006b49), surface = Color.White, onSurface = ink)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (!full) Row(Modifier.fillMaxWidth().heightIn(min = if (compactStage) 48.dp else 58.dp).padding(start = 6.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { back() }) { Icon(Icons.Default.ArrowBack, "Back", Modifier.size(21.dp)) }
                    Text(if (dark) "Basic edit" else "Quick Post", Modifier.weight(1f),
                        fontWeight = FontWeight.Bold, fontSize = if (dark) 16.sp else 17.sp)
                    if (dark) {
                        IconButton(onClick = { pick.step(true) }, enabled = pick.canUndo) {
                            Icon(Icons.Default.Undo, "Undo", Modifier.size(21.dp))
                        }
                        IconButton(onClick = { pick.step(false) }, enabled = pick.canRedo) {
                            Icon(Icons.Default.Redo, "Redo", Modifier.size(21.dp))
                        }
                        Box(Modifier.clip(RoundedCornerShape(11.dp)).background(well).clickable { back() }
                            .heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                            Text("Done", color = aqua, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    } else Row(Modifier.clickable { player.playing = false; onChange() }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Videocam, null, Modifier.size(20.dp))
                        Text(" Change", fontSize = 14.sp)
                    }
                }
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    if (valid && !preparing) QuickStage(pick, player, framing, poster, format,
                        dark && pick.tool == 1 && guides, if (landscape && !dark) {
                            { player.playing = false; quality = true }
                        } else null)
                    else Text(if (valid) "Preparing…" else "Trim or increase speed to stay within four minutes.")
                }
                Transport(player, e.durationUs, dark, full) { full = !full }
                if (!full) {
                    if (dark) {
                        QuickControls(pick, player, guides) { guides = !guides }
                    } else {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionTile(Modifier.weight(1f), { player.playing = false; pick.editing = true }) {
                                Icon(Icons.Default.Edit, null, Modifier.size(18.dp))
                                Text(if (e.changed) "Edit again" else "Basic edit", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                            ActionTile(Modifier.weight(1f), { player.playing = false; quality = true }) {
                                Text(pick.quality.label, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(20.dp))
                            }
                            if (e.changed) ActionTile(Modifier.width(48.dp), { back() }) {
                                Icon(Icons.Default.DeleteOutline, "Discard edits", Modifier.size(20.dp), tint = Color(0xffb32825))
                            }
                        }
                    }
                    if (valid) {
                        val parts = if (count == 1) "1 part" else "Auto-split into $count parts"
                        val label = if (count > 1 && !dark) {
                            val sizes = partTimes.groupingBy { it }.eachCount().entries.joinToString("\n") { (us, n) ->
                                val each = if (n > 1) " each" else ""
                                "$n × %.2f s · ".format(us / 1e6) + estimate(pick.quality, split, us) + each
                            }
                            "%.2f s · ".format(duration / 1e6) + parts +
                                "\n$format · ${split / 1000} s parts · ${pick.quality.label}\n$sizes"
                        } else {
                            (if (dark) "$format · " else "") + "%.2f s · ".format(duration / 1e6) +
                                parts + " · " + estimate(pick.quality, split, duration)
                        }
                        Box(Modifier.fillMaxWidth().background(if (dark) Palette.Timeline else Color.White)
                            .heightIn(min = if (compactStage) { if (dark) 24.dp else 36.dp } else if (dark) 40.dp else 50.dp), contentAlignment = Alignment.Center) {
                            Text(label, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                fontWeight = if (count > 1) FontWeight.Bold else FontWeight.Normal,
                                color = if (dark) Color(0xffcfd3d5) else Color(0xff526261),
                                lineHeight = 16.sp, fontSize = if (dark) 12.sp else 13.sp)
                        }
                    }
                    if (dark) QuickDock(pick)
                    else Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                        PrimaryAction(if (count > 1) "Post HD · $count parts" else "Post HD", valid && !preparing, true) {
                            player.playing = false
                            if (pick.active) {
                                if (e.changed) preparing = true
                                else if (!onOriginal()) error = true
                            }
                        }
                    }
                }
            }
        }
        if (quality) QualitySheet(pick, fhd, duration, if (landscape) framing else null, onResolution) { quality = false }
        if (discard) DiscardSheet({ discard = false }) {
            player.scrub(0)
            pick.discard()
            discard = false
        }
        if (error) AlertDialog(onDismissRequest = { error = false }, text = { Text("Couldn’t start preparation.") },
            confirmButton = { TextButton(onClick = { error = !pick.active || !onOriginal() }) { Text("Retry") } },
            dismissButton = { TextButton(onClick = { error = false }) { Text("Back to preview") } })
        if (preparing) QuickPrepare(pick, e, fhd, onClose) { preparing = false }
    }
}

@Composable
private fun ActionTile(modifier: Modifier, click: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(modifier.clip(RoundedCornerShape(15.dp)).background(Color(0xfff1f4f4))
        .clickable(onClick = click).heightIn(min = if (compactStage) 48.dp else 54.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically, content = content)
}
@Composable
private fun QuickPrepare(pick: QuickPick, edit: QuickEdit, fhd: Boolean, delivered: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var progress by remember { mutableFloatStateOf(0f) }
    var retryPart by remember { mutableStateOf<Int?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var missingMusic by remember { mutableStateOf(false) }
    val failed = failure != null
    var attempt by remember { mutableIntStateOf(0) }
    var parts by remember { mutableStateOf<List<PreparedStatus>?>(null) }
    LaunchedEffect(attempt) {
        progress = 0f
        retryPart = null
        failure = null
        missingMusic = false
        var files: List<PreparedStatus>? = null
        try {
            pick.timeline.use(edit) { session ->
                files = prepareStatus(context, session, fhd, { progress = it },
                    retrying = { retryPart = it }, quickQuality = pick.quality)
            }
            ensureActive()
            check(pick.active && pick.edit == edit)
            parts = checkNotNull(files)
            files = null
        } catch (_: TimeoutCancellationException) { failure = "Conversion timed out. Please retry." }
        catch (over: BitrateCeilingExceeded) { failure = over.quickMessage() }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: SecurityException) { failure = "Media access lost. Choose the file again." }
        catch (_: java.io.FileNotFoundException) { failure = "A source file is unavailable. Check the video and music." }
        catch (e: Exception) {
            val full = generateSequence<Throwable>(e) { it.cause }.take(8).any {
                (it as? android.system.ErrnoException)?.errno == android.system.OsConstants.ENOSPC ||
                    it.message.orEmpty().contains("ENOSPC")
            }
            failure = if (full) "Not enough space. Free up storage on this phone, then retry."
                else "Check your video and free space, then retry."
        }
        finally { files?.forEach { it.file.delete() } }
        // Probe only on failure, so successful edits never reopen a provider.
        if (failure != null && edit.music != null) {
            missingMusic = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openAssetFileDescriptor(android.net.Uri.parse(edit.music), "r")
                        ?.use { false } ?: true
                } catch (_: java.io.IOException) { true }
                catch (_: SecurityException) { true }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { false }
            }
            if (missingMusic) failure = "Can’t access this song. Retry or remove the music."
        }
    }
    DisposableEffect(Unit) { onDispose { parts?.forEach { it.file.delete() } } }
    val ready = parts
    if (ready != null && pick.active) {
        RustPostDialog(ready.map { RustPostPart(it.file, it.ms, it.width, it.height) }, close,
            onDeliveredClose = delivered, valid = { pick.active && pick.edit == edit })
    } else QuickSheet(if (failed) "Couldn’t prepare video" else "Preparing video", close) {
        if (failed) {
            Text("$failure Your edits are still here. Nothing was posted.",
                Modifier.padding(vertical = 16.dp), color = Color(0xff536261))
            PrimaryAction("Retry") { attempt++ }
            if (missingMusic) {
                TextButton(onClick = {
                    if (pick.active && pick.edit == edit) {
                        pick.edit = edit.copy(music = null, musicOffsetUs = 0, musicTitle = null, selection = null)
                        close()
                    }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Remove music", color = Color(0xff007b51))
                }
            }
        } else {
            Text(retryPart?.let { "Retrying part ${it + 1} at a lower bitrate" } ?: "${(progress * 100).toInt()}%")
            LinearProgressIndicator(progress = { progress }, color = Color(0xff00b86b), trackColor = Color(0xffdfe6e4),
                modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp).height(7.dp))
            Text("You’ll choose where to send it next.", color = Color(0xff536261))
        }
        TextButton(onClick = close, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (failed) "Back to preview" else "Cancel")
        }
    }
}
