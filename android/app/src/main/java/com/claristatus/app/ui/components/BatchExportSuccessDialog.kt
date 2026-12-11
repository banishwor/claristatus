package com.claristatus.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.res.stringResource
import com.claristatus.app.R
import com.claristatus.app.data.model.SplitSegment
import com.claristatus.app.service.TranscodeState
import com.claristatus.app.ui.theme.*
import java.io.File

@Composable
fun BatchExportSuccessDialog(
    batchState: TranscodeState.BatchSuccess,
    onShareSinglePart: (File) -> Unit,
    // Opens the companion send dialog, whose state lives in the
    // ViewModel so it survives rotation (UI pack B1).
    onSendViaCompanion: (SplitSegment) -> Unit,
    // Per-part delivered state (UI pack C3), backed by ViewModel state
    // so it survives dismissal/reopen. Only delivered parts return true.
    isPartSent: (File) -> Boolean = { false },
    // Combined route: post this part's converted file from phone, no PC.
    onPostFromPhone: (File) -> Unit = {},
    onDone: () -> Unit
) {
    val totalSizeMb = batchState.totalSizeMb
    val is1080pAvailable = batchState.completedParts.all { it.trimRange.durationMs <= 30_000L } &&
        (batchState.preset.maxEdge >= 1920 || batchState.preset.badgeLabel.contains("1080p"))

    var targetFileFor720pPrompt by remember { mutableStateOf<File?>(null) }

    // 720p WhatsApp Chat Guidance Dialog (shared, UI pack C2)
    if (targetFileFor720pPrompt != null) {
        Share720pGuidanceDialog(
            onConfirm = {
                val file = targetFileFor720pPrompt
                targetFileFor720pPrompt = null
                if (file != null) onShareSinglePart(file)
            },
            onDismiss = { targetFileFor720pPrompt = null }
        )
    }

    Dialog(onDismissRequest = onDone) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = ObsidianSurface,
            border = BorderStroke(1.dp, ObsidianBorder),
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Header
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = SuccessGreen,
                        modifier = Modifier.size(44.dp)
                    )

                    Text(
                        text = stringResource(R.string.all_stories_ready),
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = stringResource(R.string.batch_summary, batchState.completedParts.size, batchState.preset.badgeLabel, "%.1f".format(totalSizeMb)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                }

                // WhatsApp Guidance Card (shared, UI pack C2)
                PostingToStatusGuidanceCard(
                    is1080pAvailable = is1080pAvailable,
                    availableText = stringResource(R.string.guidance_batch_1080p_available),
                    cornerRadius = 14.dp,
                    borderAlpha = 0.25f,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                )

                // Non-blocking faststart warning: affected parts are
                // still ready to send, they just may not stream
                // progressively.
                if (batchState.completedParts.any { it.hasFastStartWarning }) {
                    Surface(
                        color = WarningYellow.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, WarningYellow.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = WarningYellow,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.faststart_warning_batch),
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                // List of parts with individual 1080p (if <=30s) and 720p buttons
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(batchState.completedParts) { segment ->
                        val file = segment.outputFile
                        val sizeMb = if (file != null) file.length() / (1024.0f * 1024.0f) else 0f

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ObsidianCard,
                            border = BorderStroke(1.dp, ObsidianBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                          Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.part_of_total, segment.partIndex, segment.totalParts),
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        text = stringResource(R.string.part_detail, "%.1f".format(segment.trimRange.durationSeconds), "%.1f".format(sizeMb)),
                                        color = TextSecondary,
                                        fontSize = 11.sp
                                    )
                                    if (segment.hasFastStartWarning) {
                                        Text(
                                            text = stringResource(R.string.faststart_warning_part),
                                            color = WarningYellow,
                                            fontSize = 11.sp
                                        )
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    // 1080p PC Companion Button (Only shown if 1080p is available / duration <= 30s).
                                    // Once the companion confirms delivery the
                                    // part shows a checkmark and re-send is
                                    // disabled (UI pack C3); the 720p phone
                                    // route stays available.
                                    if (is1080pAvailable) {
                                        val isSent = file != null && isPartSent(file)
                                        Button(
                                            onClick = { if (file != null) onSendViaCompanion(segment) },
                                            enabled = !isSent,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = EmeraldPrimary,
                                                contentColor = ObsidianBackground
                                            ),
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(34.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isSent) Icons.Default.CheckCircle else Icons.Default.Computer,
                                                contentDescription = null,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Spacer(modifier = Modifier.width(3.dp))
                                            Text(text = if (isSent) stringResource(R.string.sent) else stringResource(R.string.quality_1080p), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    // 720p Phone Direct Button (with phone icon)
                                    Button(
                                        onClick = { if (file != null) targetFileFor720pPrompt = file },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF2563EB),
                                            contentColor = Color.White
                                        ),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        Icon(imageVector = Icons.Default.Smartphone, contentDescription = null, modifier = Modifier.size(13.dp))
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(text = stringResource(R.string.quality_720p), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            // Combined route per part: converted file
                            // uploads as-is; encode specs untouched.
                            Button(
                                onClick = { if (file != null) onPostFromPhone(file) },
                                enabled = file != null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = EmeraldPrimary,
                                    contentColor = ObsidianBackground
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .padding(bottom = 10.dp)
                                    .height(40.dp)
                            ) {
                                Icon(imageVector = Icons.Default.Smartphone, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = "Post from phone (no PC)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                          }
                        }
                    }
                }

                // Actions Bottom (Share All removed per user request)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Done / Start Over
                    TextButton(
                        onClick = onDone,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(contentColor = TextSecondary)
                    ) {
                        Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = stringResource(R.string.compress_another_video), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
