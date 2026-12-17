package com.claristatus.app.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import android.net.Uri
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.Icons
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.claristatus.app.domain.*
import com.claristatus.app.ui.QuickPick
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
internal fun QuickDock(pick: QuickPick) {
    val tools = listOf("Trim" to LucideIcons.Scissors, "Text" to LucideIcons.Type,
        "Filter" to LucideIcons.Blend, "Speed" to LucideIcons.Gauge, "Music" to LucideIcons.Music2)
    Row(Modifier.fillMaxWidth().background(Palette.EditorTop).padding(start = 5.dp, end = 5.dp, top = if (compactStage) 2.dp else 10.dp, bottom = if (compactStage) 2.dp else 6.dp)) {
        tools.forEachIndexed { index, (title, icon) ->
            val selected = pick.tool == index
            val tint = if (selected) aqua else Palette.DockText
            Column(Modifier.weight(1f).heightIn(min = if (compactStage) 54.dp else 64.dp).clip(RoundedCornerShape(8.dp))
                .background(if (selected) Palette.DockSelected else Color.Transparent)
                .selectable(selected) { pick.tool = index },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)) {
                Icon(icon, null, Modifier.size(22.dp), tint = tint)
                Text(title, lineHeight = 15.sp, color = tint, fontSize = 12.sp)
            }
        }
    }
}

@Composable
internal fun QuickControls(pick: QuickPick, player: Playback, guides: Boolean, toggleGuides: () -> Unit) {
    val e = pick.edit
    val music = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && pick.active) pick.edit = pick.edit.copy(music = uri.toString(), musicOffsetUs = 0, musicTitle = null, selection = null)
    }
    val sample = Filmstrip(pick, player)
    Column(Modifier.fillMaxWidth().background(Palette.Timeline).heightIn(max = if (pick.tool == 4 && e.selection != null) 204.dp else 172.dp)
        .verticalScroll(key(pick.tool) { rememberScrollState() }).padding(horizontal = 14.dp, vertical = if (compactStage) 0.dp else 4.dp)) {
        when (pick.tool) {
            0 -> TrimControls(pick, player)
            1 -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BasicTextField(e.text, { pick.edit = e.copy(text = it) }, Modifier.weight(1f),
                        singleLine = true, textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                        cursorBrush = SolidColor(aqua), decorationBox = { field ->
                            Box(Modifier.background(well, RoundedCornerShape(9.dp)).heightIn(min = 48.dp)
                                .padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                                if (e.text.isEmpty()) Text("Enter text", color = quiet, fontSize = 14.sp)
                                field()
                            }
                        })
                    Row(Modifier.heightIn(min = 48.dp).clickable(onClick = toggleGuides),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(androidx.compose.material.icons.Icons.Default.CropFree, null, Modifier.size(18.dp), tint = if (guides) aqua else quiet)
                        Text(if (guides) " Guides on" else " Guides off", color = if (guides) aqua else quiet, fontSize = 12.sp)
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    for ((name, hex) in listOf("White" to "#ffffff", "Black" to "#171717",
                        "Gold" to "#ffce54", "Pink" to "#ff8491", "Mint" to "#80e2c3", "Blue" to "#82cbff")) {
                        Box(Modifier.width(52.dp).height(48.dp).semantics { contentDescription = name }
                            .selectable(e.color == hex) { pick.edit = e.copy(color = hex) },
                            contentAlignment = Alignment.Center) {
                            if (e.color == hex) Box(Modifier.size(37.dp).border(2.dp, aqua, CircleShape))
                            Box(Modifier.size(27.dp).background(Color(android.graphics.Color.parseColor(hex)), CircleShape))
                        }
                    }
                }
                Level("Size", e.size, 0.025f..0.1f, (e.size * 576).roundToInt().toString()) {
                    pick.edit = e.copy(size = it).move(0f, 0f)
                }
            }
            2 -> {
                Row(Modifier.fillMaxWidth()) {
                    listOf(QuickFilter.NONE, QuickFilter.WARM, QuickFilter.COOL, QuickFilter.VIVID, QuickFilter.MONO).forEach { look ->
                        val selected = e.filter == look
                        Column(Modifier.weight(1f).selectable(selected) { pick.edit = e.copy(filter = look) }
                            .padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(if (compactStage) 42.dp else 52.dp).border(2.dp, if (selected) aqua else Color.Transparent,
                                RoundedCornerShape(9.dp)).padding(2.dp).clip(RoundedCornerShape(7.dp)).background(well)) {
                                sample?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop, colorFilter = sampleTint(look)) }
                            }
                            Text(look.title, lineHeight = 14.sp, color = if (selected) aqua else Color.White, fontSize = 11.sp)
                        }
                    }
                }
                if (e.filter != QuickFilter.NONE) Level("Intensity", e.intensity) { pick.edit = e.copy(intensity = it) }
            }
            3 -> {
                Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf(.5, 1.0, 1.5, 2.0).forEach { rate ->
                        val active = e.speed == rate
                        val label = rate.toString().removeSuffix(".0") + "×"
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (active) aqua else well)
                            .heightIn(min = 48.dp).selectable(active) { pick.edit = e.copy(speed = rate) },
                            contentAlignment = Alignment.Center) {
                            Text(label, color = if (active) Palette.EditorTop else Color.White, fontSize = 13.sp,
                                fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Hint("Original pitch preserved")
            }
            4 -> {
                var adjust by remember(pick) { mutableStateOf(false) }
                fun showMusic(existing: Boolean) {
                    player.playing = false
                    adjust = existing
                    player.songDialog = true
                }
                if (player.songDialog) {
                    val scene = io.github.artcraftandroid.capcraft.ui.editor.SongScene(.6f, { player.scrub(it) }, { player.frame })
                    com.claristatus.app.music.MusicDialog(e.durationUs, scene,
                        { player.songDialog = false; player.scrub(0) }, if (adjust) e.selection else null) { uri, choice ->
                        if (pick.active) {
                            player.scrub(0)
                            pick.edit = e.copy(music = uri.toString(), musicOffsetUs = choice.offsetUs,
                                musicTitle = choice.song.track.title, selection = choice)
                        }
                        player.songDialog = false
                    }
                }
                e.selection?.let { choice ->
                    val length = minOf(e.durationUs/1000, choice.song.ms-choice.offsetUs/1000)
                    com.claristatus.app.music.Peaks(choice.song, choice.offsetUs/1000, length,
                        player.at.toFloat()/e.durationUs.coerceAtLeast(1),
                        Modifier.fillMaxWidth().height(48.dp).clickable { showMusic(true) }
                            .semantics { contentDescription = "Adjust music" }.padding(vertical=5.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (e.music != null) {
                        IconButton(onClick = { player.playing = !player.playing },
                            modifier = Modifier.background(well, RoundedCornerShape(10.dp))) {
                            Icon(if (player.playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Preview mix", tint = aqua)
                        }
                        val context = LocalContext.current
                        val title by produceState("Music", e.music) {
                            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching { io.github.artcraftandroid.capcraft.engine.Media.displayName(
                                    context.contentResolver, Uri.parse(e.music)) }.getOrDefault("Music")
                            }
                        }
                        Text(e.musicTitle ?: title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                    }
                    if (e.selection != null) {
                        TextButton(onClick = { showMusic(true) }) { Text("Adjust", color = aqua) }
                    } else {
                        Box(Modifier.weight(1f).background(well, RoundedCornerShape(10.dp)).heightIn(min = 48.dp)
                            .clickable { player.playing = false; music.launch(arrayOf("audio/*")) },
                            contentAlignment = Alignment.Center) {
                            Text(if (e.music == null) "＋ Phone" else "Change", color = aqua, fontSize = 13.sp)
                        }
                        TextButton(onClick = { showMusic(false) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("YouTube", color = aqua)
                        }
                    }
                    if (e.music != null) IconButton(onClick = { pick.edit = e.copy(music = null, musicOffsetUs = 0, musicTitle = null, selection = null) },
                        modifier = Modifier.background(well, RoundedCornerShape(10.dp))) {
                        Icon(LucideIcons.Trash2, "Remove music", tint = Color(0xffff9898))
                    }
                }
                if (e.music != null) {
                    Level("Video sound", e.videoVolume) { pick.edit = e.copy(videoVolume = it) }
                    Level("Music", e.musicVolume) { pick.edit = e.copy(musicVolume = it) }
                }
            }
        }
    }
}

@Composable
private fun Hint(message: String) {
    Box(Modifier.fillMaxWidth().padding(top = if (compactStage) 3.dp else 10.dp), contentAlignment = Alignment.Center) {
        Text(message, lineHeight = 15.sp, color = quiet, fontSize = 12.sp)
    }
}

// Tile illustrations only. The monitor and posted frames both use CapCraft.
private fun sampleTint(look: QuickFilter): ColorFilter? {
    val matrix = ColorMatrix()
    when (look) {
        QuickFilter.NONE -> return null
        QuickFilter.MONO -> matrix.setToSaturation(0f)
        QuickFilter.WARM -> matrix.setToScale(1.18f, 1f, .78f, 1f)
        QuickFilter.COOL -> matrix.setToScale(.78f, 1f, 1.18f, 1f)
        QuickFilter.VIVID -> matrix.setToSaturation(1.75f)
    }
    return ColorFilter.colorMatrix(matrix)
}

@Composable
private fun Level(title: String, value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f,
                  label: String = "${(value * 100).roundToInt()}%", change: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 12.sp)
        ThinTrack(title, (value - range.start) / (range.endInclusive - range.start), Modifier.weight(1f)) {
            change((range.start + it * (range.endInclusive - range.start)).coerceIn(range.start, range.endInclusive))
        }
        Text(label, fontSize = 12.sp)
    }
}

@Composable
private fun TrimControls(pick: QuickPick, player: Playback) {
    val e = pick.edit
    var edge by remember { mutableStateOf<Boolean?>(null) }
    val fps = pick.meta.frameRate.takeIf { it.isFinite() && it > 0f } ?: 30f
    val step = (1000.0 / fps).roundToLong().coerceAtLeast(1L)
    fun stamp(ms: Long) = "%02d:%02d.%03d".format(ms / 60000, ms / 1000 % 60, ms % 1000)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (start in listOf(true, false)) {
            Box(Modifier.clip(RoundedCornerShape(9.dp)).background(well).heightIn(min = 48.dp)
                .clickable { edge = start }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                Text(if (start) "In   " + stamp(e.start) else "Out   " + stamp(e.end), fontSize = 12.sp)
            }
        }
    }
    Hint("Tap a time to fine-tune by frame")
    if (pick.meta.hasKnownDimensions && pick.meta.displayWidth > pick.meta.displayHeight) {
        TextButton(onClick = { pick.edit = e.copy(crop = !e.crop) }) {
            Text(if (e.crop) "Fill · tap to fit" else "Fit · tap to fill")
        }
    }
    edge?.let { start ->
        val label = if (start) "In" else "Out"
        AlertDialog(onDismissRequest = { edge = null }, title = { Text(label) }, text = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                fun nudge(delta: Long) {
                    pick.edit = if (start) e.trim((e.start + delta).coerceAtMost(e.end - e.minimum), e.end)
                        else e.trim(e.start, e.end + delta)
                    player.scrub(if (start) 0L else pick.edit.durationUs - 33_334)
                }
                IconButton(onClick = { nudge(-step) }) { Icon(LucideIcons.Minus, "$label earlier") }
                Text(stamp(if (start) e.start else e.end))
                IconButton(onClick = { nudge(step) }) { Icon(LucideIcons.Plus, "$label later") }
            }
        }, confirmButton = { TextButton(onClick = { edge = null }) { Text("Done") } })
    }
}
