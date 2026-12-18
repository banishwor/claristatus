package com.claristatus.app.ui.components

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.claristatus.app.data.model.TrimRange

internal fun captionForPart(text: String, index: Int) = if (index == 0) text.trim() else ""

@Composable
internal fun QuickReview(
    parts: List<RustPostPart>, quality: String, caption: String, update: (String) -> Unit,
    posted: Int, busy: Boolean, close: () -> Unit, captionLocked: Boolean = posted > 0
) {
    var selected by remember(parts) { mutableIntStateOf(0) }
    val part = parts[selected]
    val actualDurationMs = remember(part.file) {
        runCatching {
            val r = MediaMetadataRetriever()
            try { r.setDataSource(part.file.absolutePath)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } finally { r.release() }
        }.getOrNull()?.takeIf { it > 0 } ?: part.durationMs
    }
    val complete = posted == parts.size
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = close, enabled = !busy) { Icon(Icons.Default.ArrowBack, "Back") }
        Text(if (complete) "Posted to Status" else "Quick Post",
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
    if (!busy) {
        key(part.file) {
            VideoPlayerView(Uri.fromFile(part.file), TrimRange(0L, actualDurationMs.coerceAtLeast(1L)),
                modifier = Modifier.fillMaxWidth().height(
                    (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * .41f).dp
                ), isPlaying = false)
        }
    }
    if (parts.size > 1) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            parts.indices.forEach { i ->
                FilterChip(selected = selected == i, onClick = { selected = i }, enabled = !busy,
                    label = { Text("Part ${i + 1}" + if (i < posted) " · Posted" else "") })
            }
        }
    }
    val seconds = actualDurationMs / 1000
    val format = if (part.height >= 1920 || part.width >= 1920) "FHD" else "HD"
    Text("%d:%02d · %s · %s".format(seconds / 60, seconds % 60, format, quality))
    if (!complete) {
        TextField(value = caption, onValueChange = update, enabled = !busy && !captionLocked,
            modifier = Modifier.fillMaxWidth(), maxLines = 4,
            placeholder = { Text("Add a caption (optional)") },
            leadingIcon = { Icon(Icons.Default.Edit, null) },
            shape = RoundedCornerShape(14.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color(0xffeef1f3), unfocusedContainerColor = Color(0xffeef1f3),
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
        if (parts.size > 1) Text("Caption applies to part 1 only.", style = MaterialTheme.typography.bodySmall)
        if (captionLocked) Text("Caption already sent — locked for retry.", style = MaterialTheme.typography.bodySmall)
    } else if (caption.isNotBlank()) Text(caption.trim())
}
