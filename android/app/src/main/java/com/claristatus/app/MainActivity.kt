package com.claristatus.app

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.claristatus.app.data.model.CompressionPreset
import com.claristatus.app.data.model.SplitSegment
import com.claristatus.app.data.model.TrimRange
import com.claristatus.app.data.model.VideoMetadata
import com.claristatus.app.service.TranscodeState
import com.claristatus.app.ui.MainViewModel
import com.claristatus.app.ui.components.*
import com.claristatus.app.ui.theme.*

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        setContent {
            ClariStatusTheme {
                val viewModel: MainViewModel = viewModel()
                val context = LocalContext.current

                val selectedUri by viewModel.selectedUri.collectAsState()
                val metadata by viewModel.metadata.collectAsState()
                val bgFrameBitmap by viewModel.bgFrameBitmap.collectAsState()
                val splitSegments by viewModel.splitSegments.collectAsState()
                val selectedPartIndex by viewModel.selectedPartIndex.collectAsState()
                val splitDurationMs by viewModel.splitDurationMs.collectAsState()
                val qualityOption by viewModel.qualityOption.collectAsState()
                val overallTrimRange by viewModel.overallTrimRange.collectAsState()
                val framingMode by viewModel.framingMode.collectAsState()
                val rotationAngle by viewModel.rotationAngle.collectAsState()
                val addRotationIntro by viewModel.addRotationIntro.collectAsState()
                val transcodeState by viewModel.transcodeState.collectAsState()
                val isLoadingMetadata by viewModel.isLoadingMetadata.collectAsState()
                val durationError by viewModel.durationError.collectAsState()
                val metadataError by viewModel.metadataError.collectAsState()
                val showTrimEditor by viewModel.showTrimEditor.collectAsState()
                val isCompanionSendInFlight by viewModel.isCompanionSendInFlight.collectAsState()
                val companionSendUiState by viewModel.companionSendUiState.collectAsState()
                val companionSentFileKeys by viewModel.companionSentFileKeys.collectAsState()
                // Combined build: parts queued for on-phone Rust posting.
                var rustPostParts by remember { mutableStateOf<List<RustPostPart>?>(null) }

                val photoPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia()
                ) { uri ->
                    if (uri != null) {
                        viewModel.onVideoPicked(uri)
                    }
                }

                val activity = context as? ComponentActivity
                var lastBackPressTime by remember { mutableLongStateOf(0L) }
                var showCancelConfirm by remember { mutableStateOf(false) }

                // If compression ends while the confirm dialog is up, the
                // dialog goes away with it instead of lingering (A4).
                LaunchedEffect(transcodeState) {
                    if (transcodeState !is TranscodeState.Processing) {
                        showCancelConfirm = false
                    }
                }

                BackHandler {
                    when {
                        // Back during compression must not silently cancel
                        // the batch (A4): ask first. The progress dialog
                        // blocks its own dismissal, but this handler is
                        // what used to kill the job underneath it.
                        transcodeState is TranscodeState.Processing -> {
                            showCancelConfirm = true
                        }
                        // A companion send already on the wire can't be
                        // cancelled from here, and reset() would strand
                        // its result with no UI to show it on (A4).
                        isCompanionSendInFlight -> {
                            Toast.makeText(context, context.getString(R.string.toast_sending_via_pc), Toast.LENGTH_SHORT).show()
                        }
                        selectedUri != null -> viewModel.reset()
                        else -> {
                            val currentTime = System.currentTimeMillis()
                            if (currentTime - lastBackPressTime < 2000L) {
                                activity?.finish()
                            } else {
                                lastBackPressTime = currentTime
                                Toast.makeText(context, context.getString(R.string.toast_press_back_again), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }

                // 4-Minute Limit Alert Dialog
                if (durationError != null) {
                    AlertDialog(
                        onDismissRequest = { viewModel.dismissDurationError() },
                        icon = { Icon(imageVector = Icons.Default.Warning, contentDescription = null, tint = ErrorRed) },
                        title = { Text(stringResource(R.string.video_exceeds_limit), fontWeight = FontWeight.Bold, color = TextPrimary) },
                        text = { Text(durationError ?: "", color = TextSecondary) },
                        confirmButton = {
                            Button(
                                onClick = {
                                    viewModel.dismissDurationError()
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBackground)
                            ) {
                                Text(stringResource(R.string.choose_another_video), fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { viewModel.dismissDurationError() }) {
                                Text(stringResource(R.string.dismiss), color = TextSecondary)
                            }
                        },
                        containerColor = ObsidianSurface
                    )
                }

                // Metadata Failure Alert Dialog (UI pack A2): a corrupt or
                // unsupported video used to fail silently on pick.
                if (metadataError != null) {
                    AlertDialog(
                        onDismissRequest = { viewModel.dismissMetadataError() },
                        icon = { Icon(imageVector = Icons.Default.Warning, contentDescription = null, tint = ErrorRed) },
                        title = { Text(stringResource(R.string.couldnt_read_video), fontWeight = FontWeight.Bold, color = TextPrimary) },
                        text = { Text(metadataError ?: "", color = TextSecondary) },
                        confirmButton = {
                            Button(
                                onClick = {
                                    viewModel.dismissMetadataError()
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBackground)
                            ) {
                                Text(stringResource(R.string.choose_another_video), fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { viewModel.dismissMetadataError() }) {
                                Text(stringResource(R.string.dismiss), color = TextSecondary)
                            }
                        },
                        containerColor = ObsidianSurface
                    )
                }

                // Confirm-cancel dialog (UI pack A4): Back during
                // compression asks instead of silently cancelling.
                // Confirming cancels the batch and returns to the editor,
                // same as the progress dialog's own Cancel.
                if (showCancelConfirm && transcodeState is TranscodeState.Processing) {
                    AlertDialog(
                        onDismissRequest = { showCancelConfirm = false },
                        icon = { Icon(imageVector = Icons.Default.Warning, contentDescription = null, tint = WarningYellow) },
                        title = { Text(stringResource(R.string.cancel_compression_title), fontWeight = FontWeight.Bold, color = TextPrimary) },
                        text = {
                            Text(
                                stringResource(R.string.cancel_compression_message),
                                color = TextSecondary
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = { showCancelConfirm = false },
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBackground)
                            ) {
                                Text(stringResource(R.string.keep_compressing), fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    showCancelConfirm = false
                                    viewModel.cancelCompression()
                                }
                            ) {
                                Text(stringResource(R.string.cancel_compression), color = ErrorRed)
                            }
                        },
                        containerColor = ObsidianSurface
                    )
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = ObsidianBackground
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (selectedUri == null) {
                            // 1. Initial State: Empty / Picker Screen
                            EmptyPickerScreen(
                                isLoadingMetadata = isLoadingMetadata,
                                qualityOption = qualityOption,
                                onPickVideo = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                    )
                                }
                            )
                        } else {
                            // 2. Video Selected: Blurred Static Background Frame + PureStatus Bottom Card
                            Box(modifier = Modifier.fillMaxSize()) {
                                // Static blurred frame backdrop (No playing video)
                                if (bgFrameBitmap != null) {
                                    Image(
                                        bitmap = bgFrameBitmap!!.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .blur(radius = 28.dp)
                                    )
                                    // Subtle dark vignette/scrim overlay
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Black.copy(alpha = 0.40f))
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(ObsidianBackground)
                                    )
                                }

                                // Top Controls: Status Quality Pill & Red Close (X)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .statusBarsPadding()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = ObsidianCard,
                                        shape = RoundedCornerShape(16.dp),
                                        border = BorderStroke(1.dp, ObsidianBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AutoAwesome,
                                                contentDescription = null,
                                                tint = EmeraldPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = if (qualityOption == "1080p") stringResource(R.string.quality_1080p_ultra_hd) else stringResource(R.string.quality_720p_hd),
                                                style = MaterialTheme.typography.labelLarge,
                                                color = TextPrimary
                                            )
                                        }
                                    }

                                    // Red circular Close (X) button
                                    Surface(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable { viewModel.reset() },
                                        color = Color(0xFFEF4444),
                                        shadowElevation = 6.dp
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = stringResource(R.string.close),
                                                tint = Color.White,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                }

                                // Floating Bottom Sheet
                                val isLandscapeVideo = metadata?.let { it.hasKnownDimensions && it.displayWidth > it.displayHeight } ?: false
                                PureStatusEditorCard(
                                    splitSegments = splitSegments,
                                    selectedPartIndex = selectedPartIndex,
                                    qualityOption = qualityOption,
                                    splitDurationMs = splitDurationMs,
                                    isLandscape = isLandscapeVideo,
                                    framingMode = framingMode,
                                    rotationAngle = rotationAngle,
                                    addRotationIntro = addRotationIntro,
                                    onSelectPart = { segment -> viewModel.selectPart(segment) },
                                    onQualitySelected = { q -> viewModel.onQualityOptionSelected(q) },
                                    onSplitDurationSelected = { ms -> viewModel.onSplitDurationSelected(ms) },
                                    onFramingModeSelected = { mode -> viewModel.setFramingMode(mode) },
                                    onToggleRotationAngle = { viewModel.toggleRotationAngle() },
                                    onToggleRotationIntro = { enabled -> viewModel.setAddRotationIntro(enabled) },
                                    onToggleTrimEditor = { viewModel.toggleTrimEditor(true) },
                                    onCompress = {
                                        viewModel.startBatchCompression(context)
                                    },
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .navigationBarsPadding()
                                )
                            }
                        }

                        // Manual "Edit Video" Trimmer Dialog (Across whole video)
                        if (showTrimEditor && metadata != null && selectedUri != null) {
                            var previewScrubPositionMs by remember { mutableStateOf<Long?>(null) }
                            val isLandscapeVideo = metadata?.let { it.hasKnownDimensions && it.displayWidth > it.displayHeight } ?: false
                            val previewRotation = if (isLandscapeVideo && framingMode == com.claristatus.app.data.model.LandscapeFramingMode.ROTATE) rotationAngle.degrees else 0f

                            Dialog(
                                onDismissRequest = { viewModel.toggleTrimEditor(false) },
                                properties = DialogProperties(usePlatformDefaultWidth = false)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = ObsidianSurface,
                                    border = BorderStroke(1.dp, ObsidianBorder),
                                    modifier = Modifier
                                        .fillMaxWidth(0.94f)
                                        .padding(vertical = 16.dp)
                                ) {
                                    Column(
                                        // Scrollable (UI pack B2): the fixed
                                        // preview + slider + Done clipped
                                        // on short/landscape screens.
                                        modifier = Modifier
                                            .padding(18.dp)
                                            .verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        // Header with Title and Close button
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ContentCut,
                                                    contentDescription = stringResource(R.string.trim_video_title),
                                                    tint = EmeraldPrimary,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                                Text(
                                                    text = stringResource(R.string.trim_video_title),
                                                    style = MaterialTheme.typography.titleLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = TextPrimary
                                                )
                                            }

                                            IconButton(
                                                onClick = { viewModel.toggleTrimEditor(false) }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = stringResource(R.string.close),
                                                    tint = TextSecondary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }

                                        // Live Video Preview with scrub seeking & playback loop
                                        VideoPlayerView(
                                            uri = selectedUri!!,
                                            trimRange = overallTrimRange,
                                            seekToMs = previewScrubPositionMs,
                                            rotationDegrees = previewRotation,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(230.dp)
                                        )

                                        val selectedSec = overallTrimRange.durationSeconds
                                        val partsCount = splitSegments.size
                                        Text(
                                            text = stringResource(R.string.trim_selected_summary, "%.1f".format(selectedSec), partsCount, stringResource(if (partsCount == 1) R.string.story else R.string.stories)),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = EmeraldPrimary,
                                            fontWeight = FontWeight.SemiBold
                                        )

                                        TrimSlider(
                                            totalDurationMs = metadata?.durationMs ?: 30_000L,
                                            trimRange = overallTrimRange,
                                            onTrimChange = { newRange -> viewModel.onOverallTrimRangeChanged(newRange) },
                                            onScrubPosition = { pos -> previewScrubPositionMs = pos },
                                            onScrubFinished = { previewScrubPositionMs = null }
                                        )

                                        Button(
                                            onClick = { viewModel.toggleTrimEditor(false) },
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBackground),
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Text(stringResource(R.string.done), fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }

                        // Transcode States Dialogs
                        when (val state = transcodeState) {
                            is TranscodeState.Processing -> {
                                TranscodeProgressDialog(
                                    progressPercentage = state.progressPercentage,
                                    currentPart = state.currentPart,
                                    totalParts = state.totalParts,
                                    onCancel = { viewModel.cancelCompression() }
                                )
                            }
                            is TranscodeState.BatchSuccess -> {
                                BatchExportSuccessDialog(
                                    batchState = state,
                                    onShareSinglePart = { file -> viewModel.shareSinglePart(context, file) },
                                    onSendViaCompanion = { segment ->
                                        segment.outputFile?.let { file ->
                                            viewModel.openCompanionSendDialog(
                                                file = file,
                                                initialIp = com.claristatus.app.domain.CompanionClient.getServerIp(context),
                                                initialPhone = com.claristatus.app.domain.CompanionClient.getPhoneNumber(context),
                                                partIndex = segment.partIndex,
                                                totalParts = segment.totalParts
                                            )
                                        }
                                    },
                                    isPartSent = { file -> viewModel.companionFileKey(file) in companionSentFileKeys },
                                    onPostAllViaRust = {
                                        val (w, h) = com.claristatus.app.domain.TargetConfigResolver
                                            .calculateTargetDimensions(0, 0, state.preset.maxEdge)
                                        rustPostParts = state.completedParts
                                            .mapNotNull { segment ->
                                                segment.outputFile?.let { file ->
                                                    RustPostPart(file, segment.trimRange.durationMs, w, h)
                                                }
                                            }
                                    },
                                    onDone = { viewModel.reset() }
                                )
                            }
                            is TranscodeState.Success -> {
                                ExportSuccessDialog(
                                    successState = state,
                                    originalSizeBytes = metadata?.fileSizeBytes ?: 0L,
                                    onShare = { viewModel.shareSinglePart(context, state.outputFile) },
                                    onSendViaCompanion = {
                                        viewModel.openCompanionSendDialog(
                                            file = state.outputFile,
                                            initialIp = com.claristatus.app.domain.CompanionClient.getServerIp(context),
                                            initialPhone = com.claristatus.app.domain.CompanionClient.getPhoneNumber(context)
                                        )
                                    },
                                    onPostViaRust = {
                                        val (w, h) = com.claristatus.app.domain.TargetConfigResolver
                                            .calculateTargetDimensions(0, 0, state.preset.maxEdge)
                                        rustPostParts = listOf(
                                            RustPostPart(state.outputFile, state.durationMs, w, h)
                                        )
                                    },
                                    onDone = { viewModel.reset() }
                                )
                            }
                            is TranscodeState.Error -> {
                                // Themed like the other dialogs (A5), with a
                                // Retry (C4): the batch inputs are still in
                                // the ViewModel, so Retry re-runs the same
                                // compression instead of OK -> editor ->
                                // Compress again.
                                AlertDialog(
                                    onDismissRequest = { viewModel.cancelCompression() },
                                    icon = { Icon(imageVector = Icons.Default.Warning, contentDescription = null, tint = ErrorRed) },
                                    title = { Text(stringResource(R.string.compression_failed), fontWeight = FontWeight.Bold, color = TextPrimary) },
                                    text = { Text(state.message, color = TextSecondary) },
                                    confirmButton = {
                                        Button(
                                            onClick = {
                                                // False only if the inputs are
                                                // gone (e.g. re-attached after
                                                // process death): fall back to
                                                // dismissing instead of a dead
                                                // Retry tap.
                                                if (!viewModel.startBatchCompression(context)) {
                                                    viewModel.cancelCompression()
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = ObsidianBackground)
                                        ) {
                                            Text(stringResource(R.string.retry), fontWeight = FontWeight.Bold)
                                        }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { viewModel.cancelCompression() }) {
                                            Text(stringResource(R.string.dismiss), color = TextSecondary)
                                        }
                                    },
                                    containerColor = ObsidianSurface
                                )
                            }
                            else -> { /* Idle or Cancelled */ }
                        }
                    }
                }

                // Companion send dialog (UI pack B1): rendered from
                // ViewModel state, not from the success dialogs, so
                // rotation mid-send recreates it onto the in-flight
                // send with its outcome still to come.
                rustPostParts?.let { parts ->
                    RustPostDialog(
                        parts = parts,
                        onDismiss = { rustPostParts = null }
                    )
                }

                companionSendUiState?.let { sendState ->
                    CompanionSendDialog(
                        state = sendState,
                        onServerIpChange = { viewModel.onCompanionServerIpChanged(it) },
                        onPhoneNumberChange = { viewModel.onCompanionPhoneNumberChanged(it) },
                        onToggleManualIp = { viewModel.toggleCompanionManualIp() },
                        onToggleHotspotHelp = { viewModel.toggleCompanionHotspotHelp() },
                        onScanAgain = { viewModel.triggerCompanionScan() },
                        onSend = { viewModel.sendCompanionFromDialog(context) },
                        onRetryInterrupted = { viewModel.retryInterruptedSend(context) },
                        onDiscardInterrupted = { viewModel.discardInterruptedSend() },
                        onDismiss = { viewModel.dismissCompanionSendDialog() }
                    )
                }
            }
        }
    }
}

@Composable
fun EmptyPickerScreen(
    onPickVideo: () -> Unit,
    modifier: Modifier = Modifier,
    isLoadingMetadata: Boolean = false,
    qualityOption: String = "1080p"
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )

            Surface(
                color = ObsidianCard,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, ObsidianBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = EmeraldPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (qualityOption == "1080p") stringResource(R.string.quality_1080p_ultra_hd) else stringResource(R.string.quality_720p_hd),
                        style = MaterialTheme.typography.labelLarge,
                        color = TextPrimary
                    )
                }
            }
        }

        // Hero Center Section
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Surface(
                modifier = Modifier.size(100.dp),
                shape = RoundedCornerShape(30.dp),
                color = ObsidianCard,
                border = BorderStroke(1.dp, ObsidianBorder)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Icon(
                        imageVector = Icons.Default.VideoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(48.dp)
                    )
                }
            }

            Text(
                text = stringResource(R.string.crystal_clear_status),
                style = MaterialTheme.typography.headlineLarge,
                color = TextPrimary,
                textAlign = TextAlign.Center
            )

            Text(
                text = stringResource(R.string.picker_tagline),
                style = MaterialTheme.typography.bodyLarge,
                color = TextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            // Feature Badges
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FeaturePill(icon = Icons.Default.ElectricBolt, label = stringResource(R.string.feature_hardware_fast))
                FeaturePill(icon = Icons.Default.Lock, label = stringResource(R.string.feature_offline))
                FeaturePill(icon = Icons.Default.AutoAwesome, label = stringResource(R.string.feature_story_splitter))
            }
        }

        // Primary Select Button. While metadata is loading (A3) it shows a
        // spinner and is disabled, so the picker can't be relaunched mid-read.
        Button(
            onClick = onPickVideo,
            enabled = !isLoadingMetadata,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = ObsidianBackground
            ),
            shape = RoundedCornerShape(16.dp)
        ) {
            if (isLoadingMetadata) {
                CircularProgressIndicator(
                    color = ObsidianBackground,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.reading_video),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            } else {
                Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.select_video_from_gallery),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun FeaturePill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Surface(
        color = ObsidianCard,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, ObsidianBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = EmeraldPrimary,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                fontSize = 11.sp
            )
        }
    }
}
