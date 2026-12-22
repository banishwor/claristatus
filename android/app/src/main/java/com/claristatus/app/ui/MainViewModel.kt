package com.claristatus.app.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.net.Uri
import android.os.IBinder
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.claristatus.app.data.model.CompressionPreset
import com.claristatus.app.data.model.EditSettings
import com.claristatus.app.data.model.LandscapeFramingMode
import com.claristatus.app.data.model.RotationAngle
import com.claristatus.app.data.model.SplitSegment
import com.claristatus.app.data.model.TrimRange
import com.claristatus.app.data.model.VideoMetadata
import com.claristatus.app.domain.Media3EditExporter
import com.claristatus.app.domain.ShareManager
import com.claristatus.app.domain.TargetConfigResolver
import com.claristatus.app.domain.ThumbnailExtractor
import com.claristatus.app.domain.VideoMetadataExtractor
import com.claristatus.app.domain.VideoSplitter
import com.claristatus.app.service.CompressionService
import com.claristatus.app.service.TranscodeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        /**
         * Handoff contract with the CapCraft editor library (fork
         * banishwor/capcraft-android, ClariStatusHandoff): MainActivity sends
         * the selected video with ACTION_SEND + EXTRA_STREAM +
         * [EXTRA_CAPCRAFT_HANDOFF] = true; CapCraft presets export to
         * 1440 short side / 50 Mbps and, instead of publishing to
         * Movies/ClariStatus, returns RESULT_OK with the exported cache file's
         * path (String) in [EXTRA_CAPCRAFT_EXPORT_PATH].
         */
        const val EXTRA_CAPCRAFT_HANDOFF = "claristatus_handoff"
        const val EXTRA_CAPCRAFT_EXPORT_PATH = "claristatus_export_path"
        const val EXTRA_CAPCRAFT_AUTO_CONVERT = "claristatus_auto_convert"
    }

    private val metadataExtractor = VideoMetadataExtractor(application)

    // Bound CompressionService: the service owns encode work; this ViewModel
    // only mirrors the service's state into _transcodeState for the UI.
    private var compressionService: CompressionService? = null
    private var serviceBound = false
    private var serviceStateJob: Job? = null

    /** True while a batch started from this ViewModel is in flight. */
    private var batchActive = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            compressionService = (binder as CompressionService.LocalBinder).service
            serviceBound = true
            serviceStateJob?.cancel()
            serviceStateJob = viewModelScope.launch {
                compressionService?.transcodeState?.collect { state ->
                    if (state is TranscodeState.Processing) {
                        // A fresh ViewModel re-attached to a running batch
                        // learns it is active, so Cancel works after
                        // process death (PR 1 review).
                        batchActive = true
                    }
                    if (state is TranscodeState.Success ||
                        state is TranscodeState.BatchSuccess ||
                        state is TranscodeState.Error ||
                        state is TranscodeState.Cancelled
                    ) {
                        batchActive = false
                    }
                    _transcodeState.value = state
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            compressionService = null
            serviceBound = false
            serviceStateJob?.cancel()
        }
    }

    init {
        // Re-attach to a batch that is still running in the service after this
        // process was recreated (e.g. the user left the app mid-encode).
        // No BIND_AUTO_CREATE: binds only if the service is already running.
        val intent = Intent(getApplication(), CompressionService::class.java)
        getApplication<Application>().bindService(intent, serviceConnection, 0)
    }

    private val _selectedUri = MutableStateFlow<Uri?>(null)
    val selectedUri: StateFlow<Uri?> = _selectedUri.asStateFlow()

    private val _metadata = MutableStateFlow<VideoMetadata?>(null)
    val metadata: StateFlow<VideoMetadata?> = _metadata.asStateFlow()

    // Landscape framing mode (Fit, Crop, Rotate)
    private val _framingMode = MutableStateFlow(LandscapeFramingMode.FIT)
    val framingMode: StateFlow<LandscapeFramingMode> = _framingMode.asStateFlow()

    // Rotation angle for Rotate mode (90° Clockwise vs 270° Counter-Clockwise)
    private val _rotationAngle = MutableStateFlow(RotationAngle.CLOCKWISE_90)
    val rotationAngle: StateFlow<RotationAngle> = _rotationAngle.asStateFlow()

    // Toggle "Rotate Phone" animated intro (5s) for Part 1
    private val _addRotationIntro = MutableStateFlow(false)
    val addRotationIntro: StateFlow<Boolean> = _addRotationIntro.asStateFlow()

    // Static blurred background frame
    private val _bgFrameBitmap = MutableStateFlow<Bitmap?>(null)
    val bgFrameBitmap: StateFlow<Bitmap?> = _bgFrameBitmap.asStateFlow()

    // Split Duration (30s vs 60s)
    private val _splitDurationMs = MutableStateFlow(30_000L)
    val splitDurationMs: StateFlow<Long> = _splitDurationMs.asStateFlow()

    // Quality (1080p vs 720p)
    private val _qualityOption = MutableStateFlow("1080p")
    val qualityOption: StateFlow<String> = _qualityOption.asStateFlow()

    // Overall Trim Range across whole video
    private val _overallTrimRange = MutableStateFlow(TrimRange(0L, 0L))
    val overallTrimRange: StateFlow<TrimRange> = _overallTrimRange.asStateFlow()

    private val _splitSegments = MutableStateFlow<List<SplitSegment>>(emptyList())
    val splitSegments: StateFlow<List<SplitSegment>> = _splitSegments.asStateFlow()

    private val _selectedPartIndex = MutableStateFlow(1)
    val selectedPartIndex: StateFlow<Int> = _selectedPartIndex.asStateFlow()

    private val _currentPreset = MutableStateFlow(TargetConfigResolver.resolvePreset(0L))
    val currentPreset: StateFlow<CompressionPreset> = _currentPreset.asStateFlow()

    private val _transcodeState = MutableStateFlow<TranscodeState>(TranscodeState.Idle)
    val transcodeState: StateFlow<TranscodeState> = _transcodeState.asStateFlow()

    // True when the current selection arrived from the editor Saved page
    // "Post to WhatsApp": already edited, so conversion auto-starts and
    // the basic-edit card stays hidden while it runs / on success.
    // Cancel/error clear it (via Idle) so manual Compress is reachable.
    private val _autoConvertFromSaved = MutableStateFlow(false)
    val autoConvertFromSaved: StateFlow<Boolean> = _autoConvertFromSaved.asStateFlow()

    private val _isLoadingMetadata = MutableStateFlow(false)
    val isLoadingMetadata: StateFlow<Boolean> = _isLoadingMetadata.asStateFlow()

    private val _durationError = MutableStateFlow<String?>(null)
    val durationError: StateFlow<String?> = _durationError.asStateFlow()

    // Set when metadata extraction fails (corrupt/unsupported video), so the
    // pick surfaces an error instead of silently doing nothing (UI pack A2).
    private val _metadataError = MutableStateFlow<String?>(null)
    val metadataError: StateFlow<String?> = _metadataError.asStateFlow()

    // Controls manual "Edit Video" trimmer bottom modal
    private val _showTrimEditor = MutableStateFlow(false)
    val showTrimEditor: StateFlow<Boolean> = _showTrimEditor.asStateFlow()

    // Optional edit step (text / speed / filter) before conversion.
    // Applying it exports a high-bitrate intermediate file and points
    // the existing pipeline at that file; the picked original is kept
    // in preEditUri/preEditMetadata so re-editing always starts from
    // the original (edits never stack) and Remove edit restores it.
    // Skipping the edit step leaves every existing path untouched.
    private val _showEditStep = MutableStateFlow(false)
    val showEditStep: StateFlow<Boolean> = _showEditStep.asStateFlow()

    private val _editSettings = MutableStateFlow(EditSettings())
    val editSettings: StateFlow<EditSettings> = _editSettings.asStateFlow()

    private val _isEdited = MutableStateFlow(false)
    val isEdited: StateFlow<Boolean> = _isEdited.asStateFlow()

    // Null when idle; 0..100 while the intermediate is exporting.
    private val _editExportProgress = MutableStateFlow<Int?>(null)
    val editExportProgress: StateFlow<Int?> = _editExportProgress.asStateFlow()

    private val _editError = MutableStateFlow<String?>(null)
    val editError: StateFlow<String?> = _editError.asStateFlow()

    // Preparation failures from the CapCraft handoff (Saved -> Post /
    // Post HD) happen with no edit dialog open, so they surface on Home
    // instead of only setting editError (Lucy PR #80 silent failure).
    private val _homeError = MutableStateFlow<String?>(null)
    val homeError: StateFlow<String?> = _homeError.asStateFlow()
    private val _homeErrorRetryable = MutableStateFlow(false)
    val homeErrorRetryable: StateFlow<Boolean> = _homeErrorRetryable.asStateFlow()
    private var lastCapCraftExport: Pair<String, Boolean>? = null

    // Race guard (Lucy, PR #80 follow-up): Saved -> Post preparation
    // copies + reads clip A asynchronously. Without a busy state a
    // Quick Post pick of clip B in that window could be overwritten
    // when A lands and auto-converts. Preparing is set synchronously
    // before the copy, picks/re-entry are blocked while it is set,
    // and a generation token discards any stale completion (cancel).
    private val _isPreparingCapCraftExport = MutableStateFlow(false)
    val isPreparingCapCraftExport: StateFlow<Boolean> =
        _isPreparingCapCraftExport.asStateFlow()
    private var selectionGeneration = 0
    private var preparingGeneration = 0
    private var prepareJob: Job? = null

    fun cancelCapCraftPreparation() {
        if (!_isPreparingCapCraftExport.value) return
        selectionGeneration++
        preparingGeneration = selectionGeneration
        _isPreparingCapCraftExport.value = false
        prepareJob?.cancel()
        prepareJob = null
    }

    private fun showHomeError(message: String, retryable: Boolean) {
        _editError.value = message
        _homeError.value = message
        _homeErrorRetryable.value = retryable
    }

    fun dismissHomeError() { _homeError.value = null }

    /** Re-runs preparation from the same saved/exported file. */
    fun retryCapCraftExport() {
        val (path, autoConvert) = lastCapCraftExport ?: run { dismissHomeError(); return }
        _homeError.value = null
        onCapCraftExported(path, autoConvert)
    }

    // What the edit dialog previews: the original, even after an edit
    // has been applied, because a re-edit starts from the original.
    private val _editSourceUri = MutableStateFlow<Uri?>(null)
    val editSourceUri: StateFlow<Uri?> = _editSourceUri.asStateFlow()

    private val _editSourceTrimRange = MutableStateFlow(TrimRange(0L, 0L))
    val editSourceTrimRange: StateFlow<TrimRange> = _editSourceTrimRange.asStateFlow()

    private var preEditUri: Uri? = null
    private var preEditMetadata: VideoMetadata? = null
    private var intermediateFile: File? = null
    private var editExportJob: Job? = null

    private var thumbnailJob: Job? = null

    private val pickGeneration = com.claristatus.app.domain.PickGeneration()
    private val _quick = MutableStateFlow<QuickPick?>(null)
    internal val quick = _quick.asStateFlow()
    private var picking: Job? = null

    private fun invalidatePick(): Long {
        val token = pickGeneration.advance()
        picking?.cancel()
        _isLoadingMetadata.value = false
        _quick.value?.release()
        _quick.value = null
        return token
    }

    fun onVideoPicked(uri: Uri, initialTool: Int? = null) {
        // Blocked while Saved -> Post is preparing: the preparing
        // clip must not be overwritten, nor overwrite this pick.
        if (_isPreparingCapCraftExport.value || batchActive) return
        val generation = ++selectionGeneration
        val token = invalidatePick()
        _selectedUri.value = null
        _metadata.value = null
        _bgFrameBitmap.value = null
        _autoConvertFromSaved.value = false
        thumbnailJob?.cancel()
        clearEditState()
        picking = viewModelScope.launch {
            _isLoadingMetadata.value = true
            _durationError.value = null
            _metadataError.value = null
            // finally, not just after extract: if this coroutine is
            // cancelled mid-read the spinner must not stick on (A3).
            val result = try {
                metadataExtractor.extract(uri)
            } finally {
                if (pickGeneration.current(token)) _isLoadingMetadata.value = false
            }
            if (!pickGeneration.current(token)) return@launch

            if (generation != selectionGeneration) return@launch
            result.onFailure { error ->
                android.util.Log.w("ClariStatus", "Metadata extraction failed for picked video", error)
                _metadataError.value = "This video couldn't be read. It may be damaged or in a format ClariStatus doesn't support. Please choose another video."
                _selectedUri.value = null
                _metadata.value = null
            }

            result.onSuccess { meta ->
                if (!VideoSplitter.isDurationSupported(meta.durationMs)) {
                    val durationMin = meta.durationMs / 60_000.0f
                    _durationError.value = "Selected video is ${"%.1f".format(durationMin)} mins long. Videos longer than 4 minutes are not supported for Status. Please select a shorter video."
                    _selectedUri.value = null
                    _metadata.value = null
                    return@onSuccess
                }

                // Framing belongs to this pick. A previous landscape intro must not
                // shift split boundaries on a new portrait clip.
                _framingMode.value = LandscapeFramingMode.FIT
                _rotationAngle.value = RotationAngle.CLOCKWISE_90
                _addRotationIntro.value = false
                _quick.value = QuickPick(getApplication<Application>(), uri, meta).apply {
                    if (initialTool != null && initialTool in 0..4) {
                        tool = initialTool
                        editing = true
                    }
                }
                _selectedUri.value = uri
                _metadata.value = meta
                _selectedPartIndex.value = 1
                _overallTrimRange.value = TrimRange(0L, meta.durationMs)
                android.util.Log.i("ClariStatus", "Video picked: ${meta.displayWidth}x${meta.displayHeight}, raw=${meta.rawWidth}x${meta.rawHeight}, rotation=${meta.rotationDegrees}, duration=${meta.durationMs}ms")

                // 1. Extract static background frame for blurred backdrop
                launch {
                    val frame = ThumbnailExtractor.extractFrame(
                        context = getApplication(),
                        videoUri = uri,
                        timeMs = 0L,
                        targetWidth = 480,
                        targetHeight = 640
                    )
                    if (pickGeneration.current(token)) _bgFrameBitmap.value = frame
                }

                // 2. Calculate initial split segments
                recalculateSplits(uri, _overallTrimRange.value, _splitDurationMs.value)
            }
        }
    }

    fun onSplitDurationSelected(durationMs: Long) {
        _splitDurationMs.value = durationMs
        if (durationMs > 30_000L) {
            _qualityOption.value = "720p"
        }
        updatePreset()
        val uri = _selectedUri.value ?: return
        _selectedPartIndex.value = 1
        recalculateSplits(uri, _overallTrimRange.value, durationMs)
    }

    fun onQualityOptionSelected(quality: String) {
        // Bani's rule: FHD splits into <=30s parts; HD is a single
        // file up to 60s. Selecting quality sets the split length.
        _qualityOption.value = quality
        _splitDurationMs.value = if (quality == "1080p") 30_000L else 60_000L
        updatePreset()
        val uri = _selectedUri.value ?: return
        _selectedPartIndex.value = 1
        recalculateSplits(uri, _overallTrimRange.value, _splitDurationMs.value)
    }

    fun onOverallTrimRangeChanged(newRange: TrimRange) {
        _overallTrimRange.value = newRange
        val uri = _selectedUri.value ?: return
        _selectedPartIndex.value = 1
        recalculateSplits(uri, newRange, _splitDurationMs.value)
    }

    fun setFramingMode(mode: LandscapeFramingMode) {
        _framingMode.value = mode
        val uri = _selectedUri.value ?: return
        _selectedPartIndex.value = 1
        recalculateSplits(uri, _overallTrimRange.value, _splitDurationMs.value)
    }

    fun toggleRotationAngle() {
        _rotationAngle.value = _rotationAngle.value.flipped()
    }

    fun setAddRotationIntro(enabled: Boolean) {
        _addRotationIntro.value = enabled
        val uri = _selectedUri.value ?: return
        _selectedPartIndex.value = 1
        recalculateSplits(uri, _overallTrimRange.value, _splitDurationMs.value)
    }

    private fun recalculateSplits(uri: Uri, range: TrimRange, sliceMs: Long) {
        val introDurationMs = if (_framingMode.value == LandscapeFramingMode.ROTATE && _addRotationIntro.value) 5_000L else 0L
        val rawSplits = VideoSplitter.calculateSplitsForRange(range, sliceMs, introDurationMs)
        _splitSegments.value = rawSplits
        updatePreset()

        thumbnailJob?.cancel()
        // Quick Post has its own filmstrip. Avoid decoding unused part thumbnails.
        if (_quick.value != null) return
        thumbnailJob = viewModelScope.launch {
            // Short debounce to prevent disk thrashing while dragging slider
            kotlinx.coroutines.delay(100L)
            val updated = rawSplits.map { segment ->
                if (!isActive) return@launch
                val thumb = ThumbnailExtractor.extractFrame(
                    context = getApplication(),
                    videoUri = uri,
                    timeMs = segment.trimRange.startMs
                )
                segment.copy(thumbnail = thumb)
            }
            if (isActive) {
                _splitSegments.value = updated
            }
        }
    }

    private fun updatePreset() {
        val meta = _metadata.value ?: return
        val isFhd = _qualityOption.value == "1080p"
        // Unknown dimensions (container omitted them, retriever gave 0) must
        // not collapse maxEdge to 0 — that produced a 0x0 transcode target.
        // Fall back to the quality ceiling; the decoder sees the real size.
        val maxSourceEdge = if (meta.hasKnownDimensions) {
            maxOf(meta.displayWidth, meta.displayHeight)
        } else {
            Int.MAX_VALUE
        }

        _currentPreset.value = if (isFhd) {
            val edge = minOf(TargetConfigResolver.FHD_MAX_EDGE, maxSourceEdge)
            CompressionPreset(
                maxEdge = edge,
                targetBitrateBps = TargetConfigResolver.FHD_TARGET_BITRATE,
                maxBitrateBps = TargetConfigResolver.FHD_MAX_BITRATE,
                frameRate = 30.0f,
                iFrameIntervalSeconds = 1.0f,
                badgeLabel = "Full HD (1080p)",
                description = "Maximum clarity for WhatsApp Status"
            )
        } else {
            val edge = minOf(TargetConfigResolver.HD_MAX_EDGE, maxSourceEdge)
            CompressionPreset(
                maxEdge = edge,
                targetBitrateBps = TargetConfigResolver.HD_TARGET_BITRATE,
                maxBitrateBps = TargetConfigResolver.HD_MAX_BITRATE,
                frameRate = 30.0f,
                iFrameIntervalSeconds = 1.0f,
                badgeLabel = "HD (720p)",
                description = "Status-safe balanced compression"
            )
        }
    }

    fun selectPart(segment: SplitSegment) {
        _selectedPartIndex.value = segment.partIndex
    }

    fun toggleTrimEditor(open: Boolean) {
        _showTrimEditor.value = open
    }

    fun toggleEditStep(open: Boolean) {
        if (open) {
            _editError.value = null
            _editSourceUri.value = preEditUri ?: _selectedUri.value
            val sourceDurationMs = (preEditMetadata ?: _metadata.value)?.durationMs ?: 0L
            _editSourceTrimRange.value = TrimRange(0L, sourceDurationMs)
        }
        _showEditStep.value = open
    }

    fun updateEditSettings(settings: EditSettings) {
        _editSettings.value = settings
        _editError.value = null
    }

    /**
     * Applies the edit step: exports a high-bitrate intermediate from
     * the original video, then points the existing conversion
     * pipeline (splits, preset, framing) at that
     * intermediate. Encode specs are not touched here. On any failure
     * the original selection is left exactly as it was, so the quick
     * convert + post path still works.
     */
    fun applyEdit() {
        if (editExportJob?.isActive == true) return
        if (batchActive) {
            _editError.value = "Conversion is in progress. Wait for it to finish before editing."
            return
        }
        val settings = _editSettings.value
        if (settings.isIdentity) {
            // Nothing to apply; if an edit was active, identity
            // settings mean the user cleared every tool, so restore
            // the original instead of exporting a pointless copy.
            if (_isEdited.value) removeEdit() else _showEditStep.value = false
            return
        }
        val sourceUri = preEditUri ?: _selectedUri.value ?: return
        val sourceMetadata = preEditMetadata ?: _metadata.value ?: return
        val effectiveDurationMs = settings.effectiveDurationMs(sourceMetadata.durationMs)
        if (!VideoSplitter.isDurationSupported(effectiveDurationMs)) {
            _editError.value =
                "At ${EditSettings.speedLabel(settings.speed)} this video would be " +
                    "${"%.1f".format(effectiveDurationMs / 60_000.0f)} mins long. " +
                    "Videos longer than 4 minutes are not supported for Status."
            return
        }

        editExportJob = viewModelScope.launch {
            _editExportProgress.value = 0
            _editError.value = null
            val outputFile = File(
                getApplication<Application>().cacheDir,
                "edit_intermediate_${System.currentTimeMillis()}.mp4"
            )
            try {
                val result = Media3EditExporter(getApplication()).export(
                    sourceUri = sourceUri,
                    outputFile = outputFile,
                    settings = settings,
                    sourceWidth = sourceMetadata.displayWidth,
                    sourceHeight = sourceMetadata.displayHeight,
                    onProgress = { progress -> _editExportProgress.value = progress }
                )
                result.onSuccess {
                    val metaResult = metadataExtractor.extract(Uri.fromFile(outputFile))
                    metaResult.onSuccess { meta ->
                        if (preEditUri == null) {
                            preEditUri = _selectedUri.value
                            preEditMetadata = _metadata.value
                        }
                        val oldIntermediate = intermediateFile
                        intermediateFile = outputFile
                        _selectedUri.value = Uri.fromFile(outputFile)
                        _metadata.value = meta
                        _selectedPartIndex.value = 1
                        _overallTrimRange.value = TrimRange(0L, meta.durationMs)
                        _isEdited.value = true
                        _showEditStep.value = false
                        recalculateSplits(
                            Uri.fromFile(outputFile),
                            _overallTrimRange.value,
                            _splitDurationMs.value
                        )
                        launch {
                            _bgFrameBitmap.value = ThumbnailExtractor.extractFrame(
                                context = getApplication(),
                                videoUri = Uri.fromFile(outputFile),
                                timeMs = 0L,
                                targetWidth = 480,
                                targetHeight = 640
                            )
                        }
                        if (oldIntermediate != null && oldIntermediate != outputFile) {
                            oldIntermediate.delete()
                        }
                        android.util.Log.i(
                            "ClariStatus",
                            "Edit applied: ${settings.summary()}, intermediate ${meta.durationMs}ms"
                        )
                    }.onFailure { error ->
                        android.util.Log.w("ClariStatus", "Edited intermediate unreadable", error)
                        outputFile.delete()
                        _editError.value =
                            "The edited video couldn't be read back. Your original video is unchanged — you can convert it as usual."
                    }
                }.onFailure { error ->
                    android.util.Log.w("ClariStatus", "Edit export failed", error)
                    outputFile.delete()
                    _editError.value =
                        "Edit export failed on this video. Your original video is unchanged — you can convert it as usual."
                }
            } finally {
                _editExportProgress.value = null
            }
        }
    }

    /**
     * CapCraft editor result: copy the exported file into cache as the edit
     * intermediate and point the existing conversion pipeline at it, exactly
     * like applyEdit() does for the Media3 edit step. Encode specs are NOT
     * touched: conversion still produces 1152x1920 @ 3.2 Mbps (cap 3.5) via
     * TargetConfigResolver. On any failure the original selection is left
     * exactly as it was. The CapCraft export is an intermediate only — for
     * best quality the handoff presets CapCraft export to 1440 short
     * side / 50 Mbps; the final exact-spec encode happens here.
     */
    fun onCapCraftExported(exportedPath: String, autoConvert: Boolean = false) {
        if (_isPreparingCapCraftExport.value) return
        lastCapCraftExport = exportedPath to autoConvert
        if (batchActive) {
            showHomeError("Conversion is in progress. Wait for it to finish, then tap Retry.", retryable = true)
            return
        }
        invalidatePick()
        // No selection is the home-editor case (approved UI spec):
        // the export itself becomes the selection for conversion.
        val generation = ++selectionGeneration
        preparingGeneration = generation
        // Superseding an in-flight pick: its finally now skips
        // clearing the metadata spinner (generation mismatch), so
        // clear it here or "Reading video" sticks until restart.
        _isLoadingMetadata.value = false
        _isPreparingCapCraftExport.value = true
        prepareJob = viewModelScope.launch {
          try {
            val app = getApplication<Application>()
            val outputFile = File(
                app.cacheDir,
                "capcraft_intermediate_${System.currentTimeMillis()}.mp4"
            )
            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    // The export lives in the shared app cache; copy it
                    // promptly into our own intermediate before it can be
                    // evicted. The original CapCraft cache file is left
                    // for CapCraft to manage.
                    // Post HD hands a cache file path; Export's Saved
                    // page hands the saved MediaStore uri. Either way
                    // the same file feeds conversion, no re-export.
                    val input = if (exportedPath.startsWith("content://")) {
                        app.contentResolver.openInputStream(Uri.parse(exportedPath))
                            ?: error("saved file unreadable")
                    } else File(exportedPath).inputStream()
                    input.use { ins ->
                        outputFile.outputStream().use { outs -> ins.copyTo(outs, 1 shl 16) }
                    }
                    check(outputFile.length() > 0L) { "exported file empty" }
                }
            }
            if (generation != selectionGeneration) {
                outputFile.delete()
                return@launch
            }
            if (copied.isFailure) {
                outputFile.delete()
                showHomeError(
                    "The saved video couldn't be read. Your saved file is unchanged — tap Retry to try again.",
                    retryable = true
                )
                return@launch
            }
            metadataExtractor.extract(Uri.fromFile(outputFile)).onSuccess { meta ->
                if (generation != selectionGeneration) {
                    outputFile.delete()
                    return@onSuccess
                }
                if (!VideoSplitter.isDurationSupported(meta.durationMs)) {
                    outputFile.delete()
                    showHomeError(
                        "This video is longer than 4 minutes and is not supported for Status. Your saved file is unchanged — trim it in the editor, then post.",
                        retryable = false
                    )
                    return@onSuccess
                }
                if (preEditUri == null) {
                    preEditUri = _selectedUri.value
                    preEditMetadata = _metadata.value
                }
                val oldIntermediate = intermediateFile
                intermediateFile = outputFile
                _selectedUri.value = Uri.fromFile(outputFile)
                _metadata.value = meta
                _selectedPartIndex.value = 1
                _overallTrimRange.value = TrimRange(0L, meta.durationMs)
                _isEdited.value = true
                _editSettings.value = EditSettings()
                _showEditStep.value = false
                _editError.value = null
                _homeError.value = null
                _autoConvertFromSaved.value = autoConvert
                recalculateSplits(
                    Uri.fromFile(outputFile),
                    _overallTrimRange.value,
                    _splitDurationMs.value
                )
                if (autoConvert) {
                    // Saved -> Post: reuse the saved file, convert now,
                    // no basic-edit landing. Same preset/encode as the
                    // manual Compress tap; failure leaves the card
                    // reachable for retry (flag cleared on Idle below).
                    if (!startBatchCompression(app)) {
                        _autoConvertFromSaved.value = false
                        showHomeError(
                            "Couldn't start conversion. Tap Compress to convert as usual.",
                            retryable = false
                        )
                    }
                }
                launch {
                    _bgFrameBitmap.value = ThumbnailExtractor.extractFrame(
                        context = getApplication(),
                        videoUri = Uri.fromFile(outputFile),
                        timeMs = 0L,
                        targetWidth = 480,
                        targetHeight = 640
                    )
                }
                if (oldIntermediate != null && oldIntermediate != outputFile) {
                    oldIntermediate.delete()
                }
                android.util.Log.i(
                    "ClariStatus",
                    "CapCraft edit applied: intermediate ${meta.displayWidth}x${meta.displayHeight}, ${meta.durationMs}ms"
                )
            }.onFailure { error ->
                if (generation != selectionGeneration) { outputFile.delete(); return@onFailure }
                android.util.Log.w("ClariStatus", "CapCraft intermediate unreadable", error)
                outputFile.delete()
                showHomeError(
                    "The saved video couldn't be read. Your saved file is unchanged — tap Retry to try again.",
                    retryable = true
                )
            }
          } finally {
            if (preparingGeneration == generation) {
                _isPreparingCapCraftExport.value = false
                prepareJob = null
            }
          }
        }
    }

    fun cancelEditExport() {
        editExportJob?.cancel()
        editExportJob = null
        _editExportProgress.value = null
    }

    /** Restores the picked original and drops the intermediate. */
    fun removeEdit() {
        if (batchActive) {
            _editError.value = "Conversion is in progress. Wait for it to finish before removing the edit."
            return
        }
        val originalUri = preEditUri ?: return
        val originalMetadata = preEditMetadata ?: return
        _selectedUri.value = originalUri
        _metadata.value = originalMetadata
        _selectedPartIndex.value = 1
        _overallTrimRange.value = TrimRange(0L, originalMetadata.durationMs)
        _isEdited.value = false
        _editSettings.value = EditSettings()
        _showEditStep.value = false
        recalculateSplits(originalUri, _overallTrimRange.value, _splitDurationMs.value)
        viewModelScope.launch {
            _bgFrameBitmap.value = ThumbnailExtractor.extractFrame(
                context = getApplication(),
                videoUri = originalUri,
                timeMs = 0L,
                targetWidth = 480,
                targetHeight = 640
            )
        }
        intermediateFile?.delete()
        intermediateFile = null
        preEditUri = null
        preEditMetadata = null
    }

    private fun clearEditState() {
        cancelEditExport()
        intermediateFile?.delete()
        intermediateFile = null
        preEditUri = null
        preEditMetadata = null
        _isEdited.value = false
        _editSettings.value = EditSettings()
        _showEditStep.value = false
        _editError.value = null
        _editSourceUri.value = null
    }

    /**
     * Compresses all split parts in one go sequentially.
     *
     * The encode work runs in the foreground [CompressionService], not in
     * viewModelScope, so it survives the user leaving the app. This method
     * starts the service and binds to it; the service's state is mirrored
     * into [transcodeState] by [serviceConnection].
     */
    fun startBatchCompression(context: Context): Boolean {
        val uri = _selectedUri.value ?: return false
        val segments = _splitSegments.value
        if (segments.isEmpty()) return false

        val intent = CompressionService.createStartBatchIntent(
            context = context,
            sourceUri = uri,
            segments = segments,
            preset = _quick.value?.quality?.applyTo(_currentPreset.value) ?: _currentPreset.value,
            sourceWidth = _metadata.value?.displayWidth ?: 0,
            sourceHeight = _metadata.value?.displayHeight ?: 0,
            framingMode = _framingMode.value,
            // Quick Post labels and Compose use clockwise degrees. The service
            // forwards this angle to Media3, where positive means counterclockwise.
            rotationAngle = if (_quick.value != null && _framingMode.value == LandscapeFramingMode.ROTATE) {
                _rotationAngle.value.flipped()
            } else _rotationAngle.value
        )
        batchActive = true
        _transcodeState.value = TranscodeState.Processing(
            progressPercentage = 0,
            currentPart = 1,
            totalParts = segments.size
        )
        try {
            ContextCompat.startForegroundService(context, intent)
            bindToService(context)
        } catch (failure: RuntimeException) {
            batchActive = false
            _transcodeState.value = TranscodeState.Idle
            return false
        }
        return true
    }

    private fun bindToService(context: Context) {
        if (serviceBound) return
        val intent = Intent(context, CompressionService::class.java)
        context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    fun cancelCompression() {
        _autoConvertFromSaved.value = false
        if (batchActive) {
            batchActive = false
            val app = getApplication<Application>()
            app.startService(CompressionService.createCancelIntent(app))
        }
        _transcodeState.value = TranscodeState.Idle
    }

    override fun onCleared() {
        invalidatePick()
        super.onCleared()
        serviceStateJob?.cancel()
        if (serviceBound) {
            try {
                getApplication<Application>().unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
                // Already unbound.
            }
            serviceBound = false
        }
    }



    fun shareSinglePart(context: android.content.Context, file: File) {
        ShareManager.shareVideo(context, file, targetWhatsAppDirectly = true)
    }

    fun shareAllParts(context: android.content.Context, files: List<File>) {
        ShareManager.shareMultipleVideos(context, files, targetWhatsAppDirectly = true)
    }

    fun dismissDurationError() {
        _durationError.value = null
    }

    fun dismissMetadataError() {
        _metadataError.value = null
    }

    fun reset() {
        invalidatePick()
        cancelCompression()
        clearEditState()
        _selectedUri.value = null
        _metadata.value = null
        _bgFrameBitmap.value = null
        _overallTrimRange.value = TrimRange(0L, 0L)
        _splitSegments.value = emptyList()
        _selectedPartIndex.value = 1
        _transcodeState.value = TranscodeState.Idle
        _autoConvertFromSaved.value = false
        _durationError.value = null
        _metadataError.value = null
        _showTrimEditor.value = false
    }
}
