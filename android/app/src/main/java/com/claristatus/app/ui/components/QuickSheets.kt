package com.claristatus.app.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.claristatus.app.data.model.LandscapeFramingMode
import com.claristatus.app.domain.*
import com.claristatus.app.ui.QuickPick

@Composable
internal fun PrimaryAction(label: String, enabled: Boolean = true, send: Boolean = false, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp))
        .background(if (enabled) green else Color.LightGray)
        .clickable(enabled = enabled, onClick = click).heightIn(min = 58.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
        if (send) Icon(Icons.Default.Send, null, Modifier.size(21.dp), tint = Color(0xff082b21))
        Text(label, color = Color(0xff082b21), fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickSheet(title: String, close: () -> Unit, footer: (@Composable () -> Unit)? = null,
                        content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.White, contentColor = Color(0xff142523),
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        dragHandle = { Box(Modifier.padding(top = 12.dp, bottom = 8.dp).size(40.dp, 4.dp)
            .background(Color(0xffdde4e4), CircleShape)) }) {
        // Reserve space for the action before measuring the scrolling rows.
        Column(Modifier.fillMaxWidth().weight(1f, fill = false)
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp)
                IconButton(onClick = close) { Icon(Icons.Default.Close, "Close") }
            }
            content()
            if (footer == null) Spacer(Modifier.height(22.dp))
        }
        if (footer != null) {
            Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp,
                bottom = if (compactStage) 10.dp else 22.dp)) { footer() }
        }
    }
}

@Composable
private fun Segments(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = if (compactStage) 5.dp else 11.dp)
        .background(Color(0xffe9edf1), RoundedCornerShape(11.dp)).padding(3.dp)) {
        labels.forEachIndexed { i, label ->
            Box(Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                .background(if (selected == i) Color.White else Color.Transparent)
                .selectable(selected == i) { choose(i) }.heightIn(min = 48.dp),
                contentAlignment = Alignment.Center) {
                Text(label, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
    }
}

@Composable
internal fun QualitySheet(pick: QuickPick, fhd: Boolean, duration: Long, framing: ClassicFraming?,
                          onResolution: (Boolean) -> Unit, close: () -> Unit) {
    val split = if (fhd) 30_000L else 60_000L
    QuickSheet("Video quality", close, footer = { PrimaryAction("Done", click = close) }) {
        Segments(listOf("FHD · 30 s", "HD · 60 s"), if (fhd) 0 else 1) { onResolution(it == 0) }
        if (framing != null) {
            Text("Landscape framing", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            val modes = LandscapeFramingMode.entries
            Segments(modes.map { it.label }, framing.mode.ordinal) { framing.select(modes[it]) }
            if (framing.mode == LandscapeFramingMode.ROTATE) {
                TextButton(onClick = framing.flip) { Text(framing.angle.label + " ⇄") }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Rotate phone intro · 5 s", Modifier.weight(1f), fontSize = 14.sp)
                    Switch(framing.intro, onCheckedChange = framing.toggleIntro)
                }
            }
        }
        QuickQuality.entries.forEach { option ->
            val chosen = option == pick.quality
            val rate = if (option == QuickQuality.CLASSIC) option.applyTo(TargetConfigResolver.resolvePreset(split)).targetBitrateBps / 1e6 else option.mbps.toDouble() // label = chosen; encoder request is 0.80x internal
            val tint = if (chosen) Color(0xff07533b) else ink
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(15.dp))
                .background(if (chosen) Color(0xffe1f9ee) else Color.White)
                .selectable(chosen) { pick.quality = option }.heightIn(min = 64.dp)
                .padding(horizontal = 12.dp, vertical = if (compactStage) 4.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(option.label, lineHeight = 19.sp, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = tint)
                    Text(rate.toString().removeSuffix(".0") + " Mbps", color = Color(0xff536261), lineHeight = 17.sp, fontSize = 13.sp)
                }
                Text(estimate(option, split, duration), color = tint, fontSize = 13.sp)
                Spacer(Modifier.width(10.dp))
                if (chosen) Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = tint)
                else Box(Modifier.size(20.dp).border(1.dp, Color(0xffd7e2de), CircleShape))
            }
        }
        Text("Sizes are estimates for the full video. FHD splits at 30 seconds, HD at 60.",
            modifier = Modifier.padding(vertical = if (compactStage) 4.dp else 10.dp), color = Color(0xff536261), lineHeight = 17.sp, fontSize = 13.sp)
    }
}

@Composable
internal fun DiscardSheet(keep: () -> Unit, discard: () -> Unit) {
    Dialog(onDismissRequest = keep, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(horizontal = 16.dp).widthIn(max = 314.dp).background(Color.White, RoundedCornerShape(22.dp))
            .verticalScroll(rememberScrollState()).padding(22.dp), horizontalAlignment = Alignment.End) {
            Text("Discard all edits?", Modifier.fillMaxWidth(), color = ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text("Your video will return to its original length, sound and appearance.",
                Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp), fontSize = 15.sp, color = Color(0xff4b5966))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = keep, contentPadding = PaddingValues(0.dp)) {
                    Text("Keep edits", color = Color(0xff046454), fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = discard, contentPadding = PaddingValues(0.dp)) {
                    Text("Discard edits", color = Color(0xffb32825), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
