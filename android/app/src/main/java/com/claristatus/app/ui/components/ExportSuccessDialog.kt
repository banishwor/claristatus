package com.claristatus.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.res.stringResource
import com.claristatus.app.R
import com.claristatus.app.service.TranscodeState
import com.claristatus.app.ui.theme.*

@Composable
fun ExportSuccessDialog(
    successState: TranscodeState.Success,
    originalSizeBytes: Long,
    onShare: () -> Unit,
    // Opens the companion send dialog, whose state lives in the
    // ViewModel so it survives rotation (UI pack B1).
    onSendViaCompanion: () -> Unit,
    // Combined convert+post: post converted file directly from phone.
    onPostFromPhone: () -> Unit = {},
    onDone: () -> Unit
) {
    val originalSizeMb = originalSizeBytes / (1024.0f * 1024.0f)
    val compressedSizeMb = successState.outputSizeMb
    val savedPercentage = if (originalSizeMb > 0) {
        (((originalSizeMb - compressedSizeMb) / originalSizeMb) * 100).toInt().coerceAtLeast(0)
    } else 0

    val is1080pAvailable = successState.durationMs <= 30_000L && 
        (successState.preset.maxEdge >= 1920 || successState.preset.badgeLabel.contains("1080p"))

    var show720pPrompt by remember { mutableStateOf(false) }

    if (show720pPrompt) {
        Share720pGuidanceDialog(
            onConfirm = {
                show720pPrompt = false
                onShare()
            },
            onDismiss = { show720pPrompt = false }
        )
    }

    Dialog(onDismissRequest = onDone) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = ObsidianSurface,
            border = BorderStroke(1.dp, ObsidianBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = SuccessGreen,
                    modifier = Modifier.size(46.dp)
                )

                Text(
                    text = stringResource(R.string.compression_complete),
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )

                // Comparison Box
                Surface(
                    color = ObsidianCard,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(R.string.original),
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                            Text(
                                text = stringResource(R.string.size_mb, "%.1f".format(originalSizeMb)),
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Surface(
                            color = SuccessGreen.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.saved_percent, savedPercentage),
                                style = MaterialTheme.typography.labelLarge,
                                color = SuccessGreen,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(R.string.compressed),
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                            Text(
                                text = stringResource(R.string.size_mb, "%.1f".format(compressedSizeMb)),
                                style = MaterialTheme.typography.titleMedium,
                                color = EmeraldPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // WhatsApp Guidance (shared, UI pack C2)
                PostingToStatusGuidanceCard(
                    is1080pAvailable = is1080pAvailable,
                    availableText = stringResource(R.string.guidance_single_1080p_available),
                    cornerRadius = 16.dp,
                    borderAlpha = 0.3f,
                    modifier = Modifier.fillMaxWidth()
                )

                // Non-blocking faststart warning: the video is ready
                // and sendable, it just may not stream progressively.
                if (successState.hasFastStartWarning) {
                    Surface(
                        color = WarningYellow.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, WarningYellow.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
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
                                text = stringResource(R.string.faststart_warning),
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                // Combined route: post from phone, no PC. Converted file
                // uploads as-is; encode specs untouched.
                Button(
                    onClick = onPostFromPhone,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldPrimary,
                        contentColor = ObsidianBackground
                    )
                ) {
                    Icon(imageVector = Icons.Default.Smartphone, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = "Post from phone (no PC)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }

                // Action Buttons: 1080p (PC) & 720p (Phone)
                if (is1080pAvailable) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onSendViaCompanion,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldPrimary,
                                contentColor = ObsidianBackground
                            )
                        ) {
                            Icon(imageVector = Icons.Default.Computer, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = stringResource(R.string.quality_1080p), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }

                        Button(
                            onClick = { show720pPrompt = true },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2563EB),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(imageVector = Icons.Default.Smartphone, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = stringResource(R.string.quality_720p), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                } else {
                    // Only 720p (1080p removed when 60s is selected)
                    Button(
                        onClick = { show720pPrompt = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldPrimary,
                            contentColor = ObsidianBackground
                        )
                    ) {
                        Icon(imageVector = Icons.Default.Smartphone, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.quality_720p), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }

                // Compress Another Button
                TextButton(
                    onClick = onDone,
                    colors = ButtonDefaults.textButtonColors(contentColor = TextSecondary)
                ) {
                    Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = stringResource(R.string.compress_another_video), fontSize = 12.sp)
                }
            }
        }
    }
}
