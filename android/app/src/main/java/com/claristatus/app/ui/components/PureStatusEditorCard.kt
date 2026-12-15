package com.claristatus.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.claristatus.app.R
import com.claristatus.app.data.model.LandscapeFramingMode
import com.claristatus.app.data.model.RotationAngle
import com.claristatus.app.data.model.SplitSegment
import com.claristatus.app.data.model.TrimRange
import com.claristatus.app.ui.theme.*

@Composable
fun PureStatusEditorCard(
    splitSegments: List<SplitSegment>,
    selectedPartIndex: Int,
    qualityOption: String,
    splitDurationMs: Long,
    isLandscape: Boolean = false,
    framingMode: LandscapeFramingMode = LandscapeFramingMode.FIT,
    rotationAngle: RotationAngle = RotationAngle.CLOCKWISE_90,
    addRotationIntro: Boolean = false,
    onSelectPart: (SplitSegment) -> Unit,
    onQualitySelected: (String) -> Unit,
    onSplitDurationSelected: (Long) -> Unit,
    onFramingModeSelected: (LandscapeFramingMode) -> Unit = {},
    onToggleRotationAngle: () -> Unit = {},
    onToggleRotationIntro: (Boolean) -> Unit = {},
    onToggleTrimEditor: () -> Unit,
    onOpenEditStep: () -> Unit = {},
    onOpenCapCraftEditor: () -> Unit = {},
    editSummary: String = "",
    onCompress: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Tip Carousel States: Material icon + text (no emoji), matching
    // the PR 9 pattern elsewhere in the app.
    val tips = listOf(
        Triple(
            Icons.Default.AutoAwesome,
            R.string.tip_1080p_quality_icon,
            stringResource(R.string.tip_1080p_quality)
        ),
        Triple(
            Icons.Default.Bolt,
            R.string.tip_hardware_accelerated_icon,
            stringResource(R.string.tip_hardware_accelerated)
        ),
        Triple(
            Icons.Default.Palette,
            R.string.tip_rec709_color_icon,
            stringResource(R.string.tip_rec709_color)
        ),
        Triple(
            Icons.Default.ContentCut,
            R.string.tip_auto_splitter_icon,
            stringResource(R.string.tip_auto_splitter)
        )
    )
    var currentTipIndex by remember { mutableIntStateOf(0) }

    Column(
        // Scrollable (UI pack B2): in landscape / on short screens the
        // stacked card exceeded the height and the Compress button was
        // clipped unreachable. Same layout, scroll container only.
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Floating Tip Capsule (PureStatus style)
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(24.dp)),
            color = EditorBorderLight.copy(alpha = 0.95f),
            shadowElevation = 4.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = {
                        currentTipIndex = if (currentTipIndex > 0) currentTipIndex - 1 else tips.size - 1
                    }
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.previous_tip),
                        tint = EditorInk,
                        modifier = Modifier.size(16.dp)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp)
                ) {
                    Icon(
                        imageVector = tips[currentTipIndex].first,
                        contentDescription = stringResource(tips[currentTipIndex].second),
                        tint = EditorInk,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = tips[currentTipIndex].third,
                        style = MaterialTheme.typography.bodyMedium,
                        color = EditorInk,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.weight(1f)
                    )
                }

                IconButton(
                    onClick = {
                        currentTipIndex = if (currentTipIndex < tips.size - 1) currentTipIndex + 1 else 0
                    }
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = stringResource(R.string.next_tip),
                        tint = EditorInk,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // 2. Main Floating Rounded Card (PureStatus style)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
            color = EditorCardBackground.copy(alpha = 0.98f),
            shadowElevation = 16.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // A. Horizontal Video Part Thumbnails
                if (splitSegments.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(splitSegments) { segment ->
                            val isSelected = segment.partIndex == selectedPartIndex
                            val borderColor = if (isSelected) EditorSelectionBlue else Color.Transparent

                            Surface(
                                modifier = Modifier
                                    .padding(horizontal = 5.dp)
                                    .size(width = 76.dp, height = 76.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { onSelectPart(segment) },
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(if (isSelected) 3.dp else 1.dp, if (isSelected) borderColor else EditorBorder),
                                color = ObsidianBackground
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    if (segment.thumbnail != null) {
                                        Image(
                                            bitmap = segment.thumbnail.asImageBitmap(),
                                            contentDescription = stringResource(R.string.part_number, segment.partIndex),
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PlayCircle,
                                                contentDescription = null,
                                                tint = Color.White.copy(alpha = 0.6f),
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }

                                    // Duration Badge pill on bottom-left
                                    Surface(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(5.dp),
                                        shape = RoundedCornerShape(6.dp),
                                        color = Color.Black.copy(alpha = 0.75f)
                                    ) {
                                        Text(
                                            text = formatShortDuration(segment.trimRange),
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // B. Trim + optional Edit pill buttons (icon + text).
                // Edit is optional: Compress below works without it,
                // exactly as before (quick convert + post path).
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onToggleTrimEditor() },
                        shape = RoundedCornerShape(20.dp),
                        color = EditorPanelBackground,
                        shadowElevation = 2.dp,
                        border = BorderStroke(1.dp, EditorBorderLight)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCut,
                                contentDescription = stringResource(R.string.trim_video),
                                tint = EditorInkStrong,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.trim_video),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = EditorInkStrong,
                                fontSize = 14.sp
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onOpenEditStep() },
                        shape = RoundedCornerShape(20.dp),
                        color = EditorPanelBackground,
                        shadowElevation = 2.dp,
                        border = BorderStroke(
                            1.dp,
                            if (editSummary.isNotEmpty()) EditorEmerald else EditorBorderLight
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = stringResource(R.string.edit_video),
                                tint = if (editSummary.isNotEmpty()) EditorEmerald else EditorInkStrong,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.edit_video),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = EditorInkStrong,
                                fontSize = 14.sp
                            )
                        }
                    }
                    // CapCraft full editor (AGPL imported editor). Optional:
                    // Compress below works without it, exactly as before.
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onOpenCapCraftEditor() },
                        shape = RoundedCornerShape(20.dp),
                        color = EditorPanelBackground,
                        shadowElevation = 2.dp,
                        border = BorderStroke(1.dp, EditorBorderLight)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Movie,
                                contentDescription = stringResource(R.string.capcraft_editor),
                                tint = EditorInkStrong,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.capcraft_editor),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = EditorInkStrong,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
                if (editSummary.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.edit_applied_summary, editSummary),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = EditorEmerald,
                        fontSize = 11.sp
                    )
                }

                // C. Landscape Framing & Rotation Controls (Only visible for Landscape videos)
                if (isLandscape) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = EditorPanelBackground,
                        border = BorderStroke(1.dp, EditorBorderLight)
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ScreenRotation,
                                        contentDescription = null,
                                        tint = EditorEmerald,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.landscape_framing),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = EditorInk,
                                        fontSize = 13.sp
                                    )
                                }

                                // If Rotate is selected, show the Flip Angle button
                                if (framingMode == LandscapeFramingMode.ROTATE) {
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onToggleRotationAngle() },
                                        shape = RoundedCornerShape(8.dp),
                                        color = EditorEmerald.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, EditorEmerald.copy(alpha = 0.3f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.RotateRight,
                                                contentDescription = null,
                                                tint = EditorEmerald,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = rotationAngle.label,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = EditorEmerald
                                            )
                                        }
                                    }
                                }
                            }

                            // 3 Framing Tabs: Fit, Crop, Rotate
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = EditorInnerSurface,
                                border = BorderStroke(1.dp, EditorBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(3.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    LandscapeFramingMode.values().forEach { mode ->
                                        val isSelected = framingMode == mode
                                        Surface(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { onFramingModeSelected(mode) },
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isSelected) EditorInkStrong else Color.Transparent
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(vertical = 6.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = mode.label,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isSelected) ObsidianBackground else EditorTextMuted
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // If Rotate is selected: Show Toggle for "Rotate Phone" intro animation (5s)
                            if (framingMode == LandscapeFramingMode.ROTATE) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = EditorInnerSurface,
                                    border = BorderStroke(1.dp, if (addRotationIntro) EditorEmerald.copy(alpha = 0.5f) else EditorBorderLight),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onToggleRotationIntro(!addRotationIntro) }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.add_rotate_phone_intro),
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = EditorInkStrong
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = EditorEmerald
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.intro_duration_badge),
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = ObsidianBackground,
                                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = stringResource(R.string.rotate_intro_detail),
                                                fontSize = 10.sp,
                                                color = EditorTextMuted
                                            )
                                        }

                                        Switch(
                                            checked = addRotationIntro,
                                            onCheckedChange = { onToggleRotationIntro(it) },
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = Color.White,
                                                checkedTrackColor = EditorEmerald
                                            ),
                                            modifier = Modifier.scale(0.8f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // D. Two Segmented Toggles Side-by-Side: Quality & Split Time
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left Toggle: Quality
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.quality),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = EditorTextLabel,
                            fontSize = 12.sp
                        )

                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = EditorPanelBackground,
                            border = BorderStroke(1.dp, EditorBorder),
                            modifier = Modifier.fillMaxWidth(0.95f)
                        ) {
                            Row(
                                modifier = Modifier.padding(3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                // Full HD Pill (Disabled when 60s is selected)
                                val is1080pDisabled = splitDurationMs > 30_000L
                                val isFhd = qualityOption == "1080p" && !is1080pDisabled

                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable(enabled = !is1080pDisabled) { onQualitySelected("1080p") },
                                    shape = RoundedCornerShape(16.dp),
                                    color = when {
                                        is1080pDisabled -> EditorBorderLight.copy(alpha = 0.4f)
                                        isFhd -> EditorMutedFill.copy(alpha = 0.35f)
                                        else -> Color.Transparent
                                    }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = stringResource(R.string.full_hd),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = when {
                                                is1080pDisabled -> EditorMutedFill.copy(alpha = 0.6f)
                                                isFhd -> EditorInkStrong
                                                else -> EditorTextMuted
                                            }
                                        )
                                        Surface(
                                            color = if (is1080pDisabled) EditorMutedFill else EditorBadgeRed,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = if (is1080pDisabled) stringResource(R.string.only_30s) else stringResource(R.string.quality_1080p),
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }

                                // HD Pill
                                val isHd = qualityOption == "720p"
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable { onQualitySelected("720p") },
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isHd) EditorMutedFill.copy(alpha = 0.35f) else Color.Transparent
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = stringResource(R.string.hd),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isHd) EditorInkStrong else EditorTextMuted
                                        )
                                        Surface(
                                            color = EditorBadgeRed,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.quality_720p),
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    // Right Toggle: Split Time
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.split_time),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = EditorTextLabel,
                            fontSize = 12.sp
                        )

                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = EditorPanelBackground,
                            border = BorderStroke(1.dp, EditorBorder),
                            modifier = Modifier.fillMaxWidth(0.95f)
                        ) {
                            Row(
                                modifier = Modifier.padding(3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                val is30s = splitDurationMs == 30_000L
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable { onSplitDurationSelected(30_000L) },
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (is30s) EditorMutedFill.copy(alpha = 0.45f) else Color.Transparent
                                ) {
                                    Text(
                                        text = stringResource(R.string.split_30s),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (is30s) EditorInkStrong else EditorTextMuted,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                }

                                val is60s = splitDurationMs == 60_000L
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable { onSplitDurationSelected(60_000L) },
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (is60s) EditorMutedFill.copy(alpha = 0.45f) else Color.Transparent
                                ) {
                                    Text(
                                        text = stringResource(R.string.split_60s),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (is60s) EditorInkStrong else EditorTextMuted,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Primary Action Button (Single Clean 1080p CTA)
                val partCount = splitSegments.size.coerceAtLeast(1)
                val isSinglePart = partCount == 1

                Button(
                    onClick = onCompress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldPrimary,
                        contentColor = ObsidianBackground
                    ),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = ObsidianBackground
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (isSinglePart) stringResource(R.string.compress_in_quality, qualityOption) else stringResource(R.string.compress_all_stories, partCount, qualityOption),
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = ObsidianBackground
                            )
                            Text(
                                text = if (qualityOption == "1080p") stringResource(R.string.compress_spec_1080p) else stringResource(R.string.compress_spec_720p),
                                fontSize = 11.sp,
                                color = ObsidianBackground.copy(alpha = 0.8f),
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatShortDuration(trimRange: TrimRange): String {
    val totalSeconds = trimRange.durationMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format("%d:%02d", minutes, seconds)
}
