package com.claristatus.app

import android.app.Activity
import android.content.Intent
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
import kotlinx.coroutines.launch
import com.claristatus.app.data.model.CompressionPreset
import com.claristatus.app.data.model.SplitSegment
import com.claristatus.app.data.model.TrimRange
import com.claristatus.app.data.model.VideoMetadata
import com.claristatus.app.service.TranscodeState
import com.claristatus.app.ui.MainViewModel
import com.claristatus.app.ui.components.*
import com.claristatus.app.ui.theme.*

class MainActivity : ComponentActivity() {
    private var newShareUri by mutableStateOf<android.net.Uri?>(null)
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_SEND) {
            newShareUri = if (android.os.Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
            intent.action = Intent.ACTION_MAIN
            intent.removeExtra(Intent.EXTRA_STREAM)
        }
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        io.github.artcraftandroid.capcraft.ClariStatusHandoff.directPost = { session, close ->
            PostHdDialog(session, close)
        }
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        setContent {
            ClariStatusTheme {
                val viewModel: MainViewModel = viewModel()
                var pendingCapCraftEdit by remember { mutableStateOf(false) }
                LaunchedEffect(newShareUri) {
                    val u = newShareUri
                    if (u != null) { pendingCapCraftEdit = false; viewModel.onVideoPicked(u); newShareUri = null }
                }
                LaunchedEffect(Unit) {
                    val shared = if (android.os.Build.VERSION.SDK_INT >= 33)
                        intent?.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                    else @Suppress("DEPRECATION") intent?.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
                    if (intent?.action == Intent.ACTION_SEND && shared != null) {
                        pendingCapCraftEdit = false
                        viewModel.onVideoPicked(shared)
                        intent?.action = Intent.ACTION_MAIN
                        intent?.removeExtra(Intent.EXTRA_STREAM)
                    }
                }
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                var editorCopying by remember { mutableStateOf(false) }

                if (editorCopying) {
                    androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Text("Preparing editor…")
                        }
                    }
                }
                val quickPick by viewModel.quick.collectAsState()
                val selectedUri by viewModel.selectedUri.collectAsState()
                LaunchedEffect(selectedUri, pendingCapCraftEdit) {
                    val uri = selectedUri
                    if (pendingCapCraftEdit && uri != null) { while (editorCopying) kotlinx.coroutines.delay(200); editorCopying = true; try {
                        pendingCapCraftEdit = false
                        startActivity(Intent(this@MainActivity, io.github.artcraftandroid.capcraft.MainActivity::class.java).apply {
                            action = Intent.ACTION_SEND; type = "video/*"
                            putExtra(Intent.EXTRA_STREAM, copyForEditor(context, uri))
                            putExtra(com.claristatus.app.ui.MainViewModel.EXTRA_CAPCRAFT_HANDOFF, true)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        })
                        } finally { editorCopying = false }
                    }
                }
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
                val autoConvertFromSaved by viewModel.autoConvertFromSaved.collectAsState()
                val isLoadingMetadata by viewModel.isLoadingMetadata.collectAsState()
                val durationError by viewModel.durationError.collectAsState()
                val metadataError by viewModel.metadataError.collectAsState()
                val showTrimEditor by viewModel.showTrimEditor.collectAsState()
                val showEditStep by viewModel.showEditStep.collectAsState()
                val editSettings by viewModel.editSettings.collectAsState()
                val isEdited by viewModel.isEdited.collectAsState()
                val editExportProgress by viewModel.editExportProgress.collectAsState()
                val editError by viewModel.editError.collectAsState()
                val homeError by viewModel.homeError.collectAsState()
                val homeErrorRetryable by viewModel.homeErrorRetryable.collectAsState()
                val isPreparingCapCraftExport by viewModel.isPreparingCapCraftExport.collectAsState()
                val editSourceUri by viewModel.editSourceUri.collectAsState()
                val editSourceTrimRange by viewModel.editSourceTrimRange.collectAsState()
                val isCompanionSendInFlight by viewModel.isCompanionSendInFlight.collectAsState()
                val companionSendUiState by viewModel.companionSendUiState.collectAsState()
                val companionSentFileKeys by viewModel.companionSentFileKeys.collectAsState()
                // Combined build: parts queued for on-phone Rust posting.
                var rustPostParts by remember(quickPick) { mutableStateOf<List<RustPostPart>?>(null) }

                val photoPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia()
                ) { uri ->
                    if (uri != null) {
                        viewModel.onVideoPicked(uri)
                    }
                }


                // CapCraft editor: SEND the selected video to CapCraft's
                // MainActivity (same APK, library module, exported=false)
                // with the claristatus_handoff extra. Its export returns
                // RESULT_OK with the exported cache file's path in the
                // claristatus_export_path extra; that file is copied into
                // a cache intermediate and feeds the existing conversion
                // pipeline via viewModel.onCapCraftExported(). Cancelling
                // leaves the selection untouched, so quick convert + post
                // still works.
                val capCraftLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    val exportedPath = result.data?.getStringExtra(
                        com.claristatus.app.ui.MainViewModel.EXTRA_CAPCRAFT_EXPORT_PATH
                    )
                    if (result.resultCode == Activity.RESULT_OK && !exportedPath.isNullOrBlank()) {
                        viewModel.onCapCraftExported(
                            exportedPath,
                            result.data?.getBooleanExtra(
                                com.claristatus.app.ui.MainViewModel.EXTRA_CAPCRAFT_AUTO_CONVERT,
                                false
                            ) ?: false
                        )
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
                    when (val s = transcodeState) {
                        is TranscodeState.Success ->
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.claristatus.app.domain.RecentProjects.add(context, s.outputFile, qualityOption) }
                        is TranscodeState.BatchSuccess ->
                            s.completedParts.mapNotNull { it.outputFile }.forEach {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.claristatus.app.domain.RecentProjects.add(context, it, qualityOption) }
                            }
                        else -> {}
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
                            // 1. Initial State: CapCraft home kept as-is
                            // underneath, Quick Convert + WhatsApp chip
                            // added on top (approved UI spec, Bani
                            // 12 Dec 2026). Quick Convert reaches the
                            // existing convert pipeline; editor export
                            // hands off to it as before.
                            CapCraftHome(
                                isLoadingMetadata = isLoadingMetadata,
                                onQuickConvert = {
                                    pendingCapCraftEdit = false
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                    )
                                },
                                onEditorExported = { exportedPath, autoConvert ->
                                    viewModel.onCapCraftExported(exportedPath, autoConvert)
                                }
                            )
                        } else if (quickPick != null) {
                            val pick = requireNotNull(quickPick)
                            // Release the preview decoder while the service encodes successive parts.
                            if (pick.active && pick.uri == selectedUri && transcodeState !is TranscodeState.Processing) key(pick) {
                                QuickPostScreen(
                                    pick, qualityOption == "1080p",
                                    ClassicFraming(framingMode, rotationAngle, addRotationIntro,
                                        viewModel::setFramingMode, viewModel::toggleRotationAngle, viewModel::setAddRotationIntro),
                                    bgFrameBitmap,
                                    onResolution = { viewModel.onQualityOptionSelected(if (it) "1080p" else "720p") },
                                    onChange = {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                        )
                                    },
                                    onClose = { if (viewModel.quick.value === pick) viewModel.reset() },
                                    onOriginal = {
                                        viewModel.quick.value === pick && viewModel.startBatchCompression(context)
                                    }
                                )
                            }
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

                                // Floating Bottom Sheet. Hidden while a
                                // Saved -> Post auto-conversion runs (or
                                // its success dialog is up): already
                                // edited, no basic-edit landing. Error /
                                // cancel return to Idle and the card
                                // reappears for manual retry.
                                val hideBasicCard = autoConvertFromSaved &&
                                    transcodeState !is TranscodeState.Idle &&
                                    transcodeState !is TranscodeState.Error &&
                                    transcodeState !is TranscodeState.Cancelled
                                val isLandscapeVideo = metadata?.let { it.hasKnownDimensions && it.displayWidth > it.displayHeight } ?: false
                                if (!hideBasicCard) PureStatusEditorCard(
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
                                    onOpenEditStep = { viewModel.toggleEditStep(true) },
                                    onOpenCapCraftEditor = {
                                        val uri = selectedUri
                                        if (uri != null && !editorCopying) scope.launch { editorCopying = true; Toast.makeText(context, "Preparing editor…", Toast.LENGTH_SHORT).show(); try {
                                            val intent = Intent(
                                                context,
                                                io.github.artcraftandroid.capcraft.MainActivity::class.java
                                            ).apply {
                                                action = Intent.ACTION_SEND
                                                type = "video/*"
                                                putExtra(Intent.EXTRA_STREAM, copyForEditor(context, uri))
                                                putExtra(
                                                    com.claristatus.app.ui.MainViewModel.EXTRA_CAPCRAFT_HANDOFF,
                                                    true
                                                )
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            runCatching { capCraftLauncher.launch(intent) }
                                                .onFailure {
                                                    Toast.makeText(
                                                        context,
                                                        context.getString(R.string.capcraft_editor_failed),
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                }
                                        } finally { editorCopying = false } }
                                    },
                                    editSummary = if (isEdited) editSettings.summary() else "",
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

                        // Optional edit step (text / speed / filter)
                        // before conversion. Skipping it keeps the
                        // quick convert + post path exactly as before.
                        if (showEditStep && editSourceUri != null) {
                            EditStepDialog(
                                previewUri = editSourceUri!!,
                                previewTrimRange = editSourceTrimRange,
                                settings = editSettings,
                                isEdited = isEdited,
                                exportProgress = editExportProgress,
                                errorMessage = editError,
                                onSettingsChange = { viewModel.updateEditSettings(it) },
                                onApply = { viewModel.applyEdit() },
                                onRemoveEdit = { viewModel.removeEdit() },
                                onCancelExport = { viewModel.cancelEditExport() },
                                onDismiss = { viewModel.toggleEditStep(false) }
                            )
                        }

                        // Saved -> Post / Post HD preparation errors:
                        // visible on Home (no edit dialog is open in
                        // that flow), retry reuses the saved file.
                        if (homeError != null && !showEditStep) {
                            AlertDialog(
                                onDismissRequest = { viewModel.dismissHomeError() },
                                title = { Text("Couldn't prepare video") },
                                text = { Text(homeError!!) },
                                confirmButton = {
                                    if (homeErrorRetryable) {
                                        TextButton(onClick = { viewModel.retryCapCraftExport() }) {
                                            Text("Retry")
                                        }
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = { viewModel.dismissHomeError() }) {
                                        Text("Dismiss")
                                    }
                                }
                            )
                        }

                        if (isPreparingCapCraftExport) {
                            AlertDialog(
                                onDismissRequest = {},
                                title = { Text("Preparing video…") },
                                text = { Text("Getting your saved video ready to post. Picking another video is paused until this finishes.") },
                                confirmButton = {},
                                dismissButton = {
                                    TextButton(onClick = { viewModel.cancelCapCraftPreparation() }) {
                                        Text("Cancel")
                                    }
                                }
                            )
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
                                    onPostPartViaRust = { segment ->
                                        segment.outputFile?.let { file ->
                                            val (w, h) = com.claristatus.app.domain.TargetConfigResolver
                                                .calculateTargetDimensions(0, 0, state.preset.maxEdge)
                                            rustPostParts = listOf(
                                                RustPostPart(file, segment.trimRange.durationMs, w, h)
                                            )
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
                        onDismiss = { rustPostParts = null },
                        quick = quickPick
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

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun EmptyPickerScreen(
    onPickVideo: () -> Unit,
    onEditVideo: () -> Unit = onPickVideo,
    modifier: Modifier = Modifier,
    isLoadingMetadata: Boolean = false,
    qualityOption: String = "1080p"
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp)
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
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    text = "Quick Convert",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        com.claristatus.app.ui.components.SessionHealthCard()
        com.claristatus.app.ui.components.RecentProjectsCard()

        OutlinedButton(
            onClick = onEditVideo,
            enabled = !isLoadingMetadata,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text(text = "Edit video", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                fontSize = 11.sp,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/** Copy picked video to app cache so CapCraft timeline can seek/thumbnail
 *  a real file (picker Uris can preview but give blank timeline strips). */
suspend fun copyForEditor(context: android.content.Context, uri: android.net.Uri): android.net.Uri =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching {
        val dir = java.io.File(context.cacheDir, "editor").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val ext = android.webkit.MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(context.contentResolver.getType(uri)) ?: "mp4"
        val out = java.io.File(dir, "input-${System.currentTimeMillis()}.$ext")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { input.copyTo(it) }
            } ?: return@withContext uri
        } catch (e: Exception) { out.delete(); throw e }
        if (out.length() == 0L) { out.delete(); return@withContext uri }
        androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", out)
    }.getOrDefault(uri)
    }
