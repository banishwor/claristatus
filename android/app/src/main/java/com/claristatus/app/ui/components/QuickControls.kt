package com.claristatus.app.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
    Row(Modifier.fillMaxWidth().background(Palette.Chrome)) {
        tools.forEachIndexed { index, (title, icon) ->
            val tint = if (pick.tool == index) aqua else Palette.DockText
            Column(Modifier.weight(1f).heightIn(min = 56.dp).clickable { pick.tool = index }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, null, tint = tint)
                Text(title, color = tint, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun QuickControls(pick: QuickPick, guides: Boolean, toggleGuides: () -> Unit) {
    val e = pick.edit
    val music = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && pick.active) pick.edit = pick.edit.copy(music = uri.toString())
    }
    Column(Modifier.fillMaxWidth().background(Palette.Timeline).heightIn(max = 190.dp).verticalScroll(key(pick.tool) { rememberScrollState() }).padding(horizontal = 6.dp)) {
        when (pick.tool) {
            0 -> TrimControls(pick)
            1 -> {
                OutlinedTextField(e.text, { pick.edit = e.copy(text = it) },
                    Modifier.fillMaxWidth(), singleLine = true, label = { Text("Text · drag on video") })
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = toggleGuides, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(if (guides) "Guides on" else "Guides off", style = MaterialTheme.typography.labelMedium)
                    }
                    for ((name, hex) in listOf("White" to "#ffffff", "Black" to "#000000",
                        "Gold" to "#ffce54", "Pink" to "#ff8491", "Aqua" to "#52ffdb")) {
                        Box(Modifier.size(48.dp).semantics { contentDescription = name }.clickable {
                            pick.edit = e.copy(color = hex)
                        }.padding(9.dp).border(2.dp, if (e.color == hex) aqua else Color.Gray, CircleShape)
                            .background(Color(android.graphics.Color.parseColor(hex)), CircleShape))
                    }
                }
                Level("Size", e.size, 0.025f..0.1f) { pick.edit = e.copy(size = it).move(0f, 0f) }
            }
            2 -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    QuickFilter.entries.forEach { look ->
                        val selected = e.filter == look
                        Box(Modifier.weight(1f).heightIn(min = 48.dp)
                            .selectable(selected) { pick.edit = e.copy(filter = look) }
                            .background(if (selected) Palette.DockSelected else Palette.Timeline),
                            contentAlignment = Alignment.Center) {
                            Text(look.title, color = if (selected) aqua else Color.White,
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                if (e.filter != QuickFilter.NONE) Level("Intensity", e.intensity) {
                    pick.edit = e.copy(intensity = it)
                }
            }
            3 -> {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    listOf(.5, 1.0, 1.5, 2.0).forEach { rate ->
                        FilterChip(e.speed == rate, { pick.edit = e.copy(speed = rate) },
                            { Text("$rate×") }, Modifier.padding(end = 6.dp))
                    }
                }
                Text("Keep original pitch · music plays at normal speed", style = MaterialTheme.typography.bodySmall)
            }
            4 -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { music.launch(arrayOf("audio/*")) }, modifier = Modifier.weight(1f)) {
                        Text(if (e.music == null) "Choose music from phone" else "Change music")
                    }
                    if (e.music != null) IconButton(onClick = { pick.edit = e.copy(music = null) }) {
                        Icon(LucideIcons.Trash2, "Remove music")
                    }
                }
                Level("Video sound", e.videoVolume) { pick.edit = e.copy(videoVolume = it) }
                if (e.music != null) Level("Music", e.musicVolume) { pick.edit = e.copy(musicVolume = it) }
            }
        }
    }
}

@Composable
private fun Level(title: String, value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f,
                  change: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodySmall)
        Slider(value, change, Modifier.weight(1f).semantics { contentDescription = title }, valueRange = range)
        Text("${(value * 100).roundToInt()}%")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrimControls(pick: QuickPick) {
    val e = pick.edit
    val context = LocalContext.current
    val stills = remember(pick) { mutableStateListOf<Bitmap>() }
    LaunchedEffect(pick) {
        for (i in stills.size until 8) {
            ThumbnailExtractor.extractFrame(context, pick.uri, i * e.sourceMs / 8, 96, 120)?.let { stills.add(it) }
        }
    }
    Box(contentAlignment = Alignment.Center) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            stills.forEach { image ->
                Image(image.asImageBitmap(), null, Modifier.weight(1f).height(46.dp), contentScale = ContentScale.Crop)
            }
        }
        RangeSlider(value = e.start.toFloat()..e.end.toFloat(), onValueChange = { range ->
            pick.edit = e.trim(range.start.roundToLong().coerceAtMost(e.end - e.minimum),
                range.endInclusive.roundToLong())
        }, valueRange = 0f..e.sourceMs.toFloat(), modifier = Modifier.semantics { contentDescription = "Trim range" })
    }
    val fps = pick.meta.frameRate.takeIf { it.isFinite() && it > 0f } ?: 30f
    val step = (1000.0 / fps)
        .roundToLong().coerceAtLeast(1L)
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        for (start in listOf(true, false)) {
            fun nudge(delta: Long) {
                pick.edit = if (start) e.trim((e.start + delta).coerceAtMost(e.end - e.minimum), e.end)
                    else e.trim(e.start, e.end + delta)
            }
            val label = if (start) "In" else "Out"
            IconButton(onClick = { nudge(-step) }) { Icon(LucideIcons.Minus, "$label earlier") }
            Text("%s %.3f s".format(label, (if (start) e.start else e.end) / 1000.0),
                style = MaterialTheme.typography.labelSmall)
            IconButton(onClick = { nudge(step) }) { Icon(LucideIcons.Plus, "$label later") }
        }
    }
    if (pick.meta.hasKnownDimensions) TextButton(onClick = { pick.edit = e.copy(crop = !e.crop) }) {
        Text(if (e.crop) "Fill · tap to fit" else "Fit · tap to fill")
    }
}
