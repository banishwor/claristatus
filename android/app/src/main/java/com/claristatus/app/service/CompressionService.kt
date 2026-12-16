package com.claristatus.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.claristatus.app.ClariStatusApp
import com.claristatus.app.MainActivity
import com.claristatus.app.R
import com.claristatus.app.data.model.CompressionPreset
import com.claristatus.app.data.model.LandscapeFramingMode
import com.claristatus.app.data.model.RotationAngle
import com.claristatus.app.data.model.SplitSegment
import com.claristatus.app.data.model.TrimRange
import com.claristatus.app.domain.Media3VideoTranscoder
import kotlinx.coroutines.CancellationException
import com.claristatus.app.domain.BitrateCeilingExceeded
import com.claristatus.app.domain.quickMessage
import com.claristatus.app.domain.retryTargetBps
import com.claristatus.app.domain.checkQuickMean
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.claristatus.app.domain.QuickQuality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Foreground service that owns video transcoding, so a batch survives the
 * user leaving the app. Compliant with Android 14+ FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING.
 *
 * The service is the single owner of encode work: the UI starts it with
 * [ACTION_START_BATCH] (or [ACTION_START] for a single segment) and observes
 * [transcodeState] by binding. The batch loop runs sequentially through the
 * segments on [serviceScope] using [Media3VideoTranscoder.transcodeSegment],
 * the one encode implementation. Cancellation arrives via [ACTION_CANCEL]
 * (notification action or the UI) and the service stops itself once a
 * terminal state is reached.
 */
class CompressionService : Service() {

    companion object {
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.claristatus.app.action.START"
        const val ACTION_START_BATCH = "com.claristatus.app.action.START_BATCH"
        const val ACTION_CANCEL = "com.claristatus.app.action.CANCEL"

        const val EXTRA_SOURCE_URI = "extra_source_uri"
        const val EXTRA_OUTPUT_PATH = "extra_output_path"
        const val EXTRA_START_MS = "extra_start_ms"
        const val EXTRA_END_MS = "extra_end_ms"
        const val EXTRA_SEGMENT_STARTS = "extra_segment_starts"
        const val EXTRA_SEGMENT_ENDS = "extra_segment_ends"
        const val EXTRA_SEGMENT_INTROS = "extra_segment_intros"
        const val EXTRA_MAX_EDGE = "extra_max_edge"
        const val EXTRA_TARGET_BITRATE = "extra_target_bitrate"
        const val EXTRA_MAX_BITRATE = "extra_max_bitrate"
        const val EXTRA_BADGE_LABEL = "extra_badge_label"
        const val EXTRA_SOURCE_WIDTH = "extra_source_width"
        const val EXTRA_SOURCE_HEIGHT = "extra_source_height"
        const val EXTRA_FRAMING_MODE = "extra_framing_mode"
        const val EXTRA_ROTATION_ANGLE = "extra_rotation_angle"

        fun createStartIntent(
            context: Context,
            sourceUri: Uri,
            outputFile: File,
            trimRange: TrimRange,
            preset: CompressionPreset,
            sourceWidth: Int = 0,
            sourceHeight: Int = 0
        ): Intent {
            return Intent(context, CompressionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SOURCE_URI, sourceUri.toString())
                putExtra(EXTRA_OUTPUT_PATH, outputFile.absolutePath)
                putExtra(EXTRA_START_MS, trimRange.startMs)
                putExtra(EXTRA_END_MS, trimRange.endMs)
                putExtra(EXTRA_MAX_EDGE, preset.maxEdge)
                putExtra(EXTRA_TARGET_BITRATE, preset.targetBitrateBps)
                putExtra(EXTRA_MAX_BITRATE, preset.maxBitrateBps)
                putExtra(EXTRA_BADGE_LABEL, preset.badgeLabel)
                putExtra(EXTRA_SOURCE_WIDTH, sourceWidth)
                putExtra(EXTRA_SOURCE_HEIGHT, sourceHeight)
            }
        }

        fun createStartBatchIntent(
            context: Context,
            sourceUri: Uri,
            segments: List<SplitSegment>,
            preset: CompressionPreset,
            sourceWidth: Int = 0,
            sourceHeight: Int = 0,
            framingMode: LandscapeFramingMode = LandscapeFramingMode.FIT,
            rotationAngle: RotationAngle = RotationAngle.CLOCKWISE_90
        ): Intent {
            return Intent(context, CompressionService::class.java).apply {
                action = ACTION_START_BATCH
                putExtra(EXTRA_SOURCE_URI, sourceUri.toString())
                putExtra(EXTRA_SEGMENT_STARTS, segments.map { it.trimRange.startMs }.toLongArray())
                putExtra(EXTRA_SEGMENT_ENDS, segments.map { it.trimRange.endMs }.toLongArray())
                putExtra(EXTRA_SEGMENT_INTROS, segments.map { it.hasIntroAnimation }.toBooleanArray())
                putExtra(EXTRA_MAX_EDGE, preset.maxEdge)
                putExtra(EXTRA_TARGET_BITRATE, preset.targetBitrateBps)
                putExtra(EXTRA_MAX_BITRATE, preset.maxBitrateBps)
                putExtra(EXTRA_BADGE_LABEL, preset.badgeLabel)
                putExtra(EXTRA_SOURCE_WIDTH, sourceWidth)
                putExtra(EXTRA_SOURCE_HEIGHT, sourceHeight)
                putExtra(EXTRA_FRAMING_MODE, framingMode.name)
                putExtra(EXTRA_ROTATION_ANGLE, rotationAngle.name)
            }
        }

        fun createCancelIntent(context: Context): Intent {
            return Intent(context, CompressionService::class.java).apply {
                action = ACTION_CANCEL
            }
        }
    }

    /** One segment of a batch, with the file it encodes into. */
    private data class SegmentJob(val segment: SplitSegment, val outputFile: File)

    inner class LocalBinder : Binder() {
        val service: CompressionService get() = this@CompressionService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var transcoder: Media3VideoTranscoder

    private val _transcodeState = MutableStateFlow<TranscodeState>(TranscodeState.Idle)
    val transcodeState: StateFlow<TranscodeState> = _transcodeState.asStateFlow()

    private var batchJob: Job? = null

    /** Increments on every new batch; stale batches may not emit state. */
    private var batchGeneration = 0

    override fun onCreate() {
        super.onCreate()
        transcoder = Media3VideoTranscoder(applicationContext)

        // Refresh the progress notification and stop the service on terminal states.
        serviceScope.launch {
            _transcodeState.collect { state ->
                when (state) {
                    is TranscodeState.Processing -> {
                        updateNotification(state)
                    }
                    is TranscodeState.Success,
                    is TranscodeState.BatchSuccess,
                    is TranscodeState.Error,
                    TranscodeState.Cancelled -> {
                        finishBatch()
                    }
                    TranscodeState.Idle -> {
                        // No-op
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val uriStr = intent.getStringExtra(EXTRA_SOURCE_URI) ?: return START_NOT_STICKY
                val outputPath = intent.getStringExtra(EXTRA_OUTPUT_PATH) ?: return START_NOT_STICKY
                val startMs = intent.getLongExtra(EXTRA_START_MS, 0L)
                val endMs = intent.getLongExtra(EXTRA_END_MS, 0L)
                val preset = readPreset(intent)
                val sourceWidth = intent.getIntExtra(EXTRA_SOURCE_WIDTH, 0)
                val sourceHeight = intent.getIntExtra(EXTRA_SOURCE_HEIGHT, 0)

                val segment = SplitSegment(
                    partIndex = 1,
                    totalParts = 1,
                    trimRange = TrimRange(startMs, endMs)
                )
                startForegroundWithNotification()
                startBatchJob(
                    sourceUri = Uri.parse(uriStr),
                    jobs = listOf(SegmentJob(segment, File(outputPath))),
                    preset = preset,
                    sourceWidth = sourceWidth,
                    sourceHeight = sourceHeight,
                    framingMode = LandscapeFramingMode.FIT,
                    rotationAngle = RotationAngle.CLOCKWISE_90,
                    singleResult = true
                )
            }
            ACTION_START_BATCH -> {
                val uriStr = intent.getStringExtra(EXTRA_SOURCE_URI) ?: return START_NOT_STICKY
                val starts = intent.getLongArrayExtra(EXTRA_SEGMENT_STARTS) ?: return START_NOT_STICKY
                val ends = intent.getLongArrayExtra(EXTRA_SEGMENT_ENDS) ?: return START_NOT_STICKY
                val intros = intent.getBooleanArrayExtra(EXTRA_SEGMENT_INTROS) ?: BooleanArray(starts.size)
                if (starts.isEmpty() || ends.size != starts.size) return START_NOT_STICKY
                val preset = readPreset(intent)
                val sourceWidth = intent.getIntExtra(EXTRA_SOURCE_WIDTH, 0)
                val sourceHeight = intent.getIntExtra(EXTRA_SOURCE_HEIGHT, 0)
                val framingMode = runCatching {
                    LandscapeFramingMode.valueOf(
                        intent.getStringExtra(EXTRA_FRAMING_MODE) ?: ""
                    )
                }.getOrDefault(LandscapeFramingMode.FIT)
                val rotationAngle = runCatching {
                    RotationAngle.valueOf(
                        intent.getStringExtra(EXTRA_ROTATION_ANGLE) ?: ""
                    )
                }.getOrDefault(RotationAngle.CLOCKWISE_90)

                val outputDir = File(cacheDir, "videos").apply { mkdirs() }
                val jobs = starts.indices.map { index ->
                    val segment = SplitSegment(
                        partIndex = index + 1,
                        totalParts = starts.size,
                        trimRange = TrimRange(starts[index], ends[index]),
                        hasIntroAnimation = intros.getOrElse(index) { false }
                    )
                    SegmentJob(
                        segment = segment,
                        outputFile = File(outputDir, "Story_Part${index + 1}_${System.currentTimeMillis()}.mp4")
                    )
                }

                startForegroundWithNotification()
                startBatchJob(
                    sourceUri = Uri.parse(uriStr),
                    jobs = jobs,
                    preset = preset,
                    sourceWidth = sourceWidth,
                    sourceHeight = sourceHeight,
                    framingMode = framingMode,
                    rotationAngle = rotationAngle,
                    singleResult = false
                )
            }
            ACTION_CANCEL -> {
                batchJob?.cancel()
                transcoder.cancelCurrentJob()
                _transcodeState.value = TranscodeState.Cancelled
                finishBatch()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        super.onDestroy()
        batchJob?.cancel()
        transcoder.cancelCurrentJob()
        serviceScope.cancel()
    }

    private fun readPreset(intent: Intent): CompressionPreset {
        val maxEdge = intent.getIntExtra(EXTRA_MAX_EDGE, 1920)
        val targetBitrate = intent.getIntExtra(EXTRA_TARGET_BITRATE, 3_500_000)
        val maxBitrate = intent.getIntExtra(EXTRA_MAX_BITRATE, 3_800_000)
        val badgeLabel = intent.getStringExtra(EXTRA_BADGE_LABEL) ?: "1080p FHD"
        return CompressionPreset(
            maxEdge = maxEdge,
            targetBitrateBps = targetBitrate,
            maxBitrateBps = maxBitrate,
            badgeLabel = badgeLabel,
            description = "Status optimization"
        )
    }

    /**
     * Encodes [jobs] sequentially on [serviceScope]. Emits per-part progress,
     * then [TranscodeState.BatchSuccess] — or [TranscodeState.Success] when
     * [singleResult] and there is exactly one job. A failure stops the batch
     * at the failed part; cancellation reports [TranscodeState.Cancelled].
     * The state collector stops the service once a terminal state is emitted.
     */
    private fun startBatchJob(
        sourceUri: Uri,
        jobs: List<SegmentJob>,
        preset: CompressionPreset,
        sourceWidth: Int,
        sourceHeight: Int,
        framingMode: LandscapeFramingMode,
        rotationAngle: RotationAngle,
        singleResult: Boolean
    ) {
        batchJob?.cancel()
        // Generation guard: if a superseded batch is still unwinding (its
        // transformer was just cancelled by the new batch's first segment),
        // its terminal state must not overwrite the new batch's progress or
        // stop the service underneath it.
        val generation = ++batchGeneration
        batchJob = serviceScope.launch {
            fun emit(state: TranscodeState) {
                if (generation == batchGeneration) _transcodeState.value = state
            }
            val completed = mutableListOf<SplitSegment>()
            val quality = QuickQuality.entries.firstOrNull {
                it != QuickQuality.CLASSIC && it.applyTo(preset) == preset
            }
            val initial = quality?.requestPreset(preset) ?: preset
            try {
                for ((index, job) in jobs.withIndex()) {
                    val partNumber = index + 1
                    // Let the previous Transformer callback release its codecs before opening the next part.
                    if (index > 0) kotlinx.coroutines.yield()
                    var request = initial
                    var retries = 0
                    while (true) {
                        ensureActive()
                        emit(TranscodeState.Processing(0, partNumber, jobs.size))
                        val outcome = transcoder.transcodeSegment(
                            sourceUri = sourceUri,
                            outputFile = job.outputFile,
                            trimRange = job.segment.trimRange,
                            preset = request,
                            sourceWidth = sourceWidth,
                            sourceHeight = sourceHeight,
                            framingMode = framingMode,
                            rotationAngle = rotationAngle,
                            hasIntroAnimation = job.segment.hasIntroAnimation,
                            onProgress = { progress ->
                                emit(
                                    TranscodeState.Processing(
                                        progressPercentage = progress,
                                        currentPart = partNumber,
                                        totalParts = jobs.size
                                    )
                                )
                            }
                        ).getOrThrow()
                        ensureActive()
                        if (quality != null) {
                            try {
                                withContext(Dispatchers.IO) {
                                    checkQuickMean(outcome.outputFile, preset.maxBitrateBps)
                                }
                            } catch (over: BitrateCeilingExceeded) {
                                if (retries >= 3) throw over
                                val next = retryTargetBps(request.targetBitrateBps, over.meanBps,
                                    over.capBps, initial.targetBitrateBps) ?: throw over
                                outcome.outputFile.delete()
                                request = initial.copy(targetBitrateBps = next)
                                retries++
                                continue
                            }
                        }
                        completed.add(job.segment.copy(
                            outputFile = outcome.outputFile,
                            isCompleted = true,
                            hasFastStartWarning = outcome.hasFastStartWarning
                        ))
                        break
                    }
                }

                if (singleResult && completed.size == 1) {
                    val file = completed.first().outputFile!!
                    emit(
                        TranscodeState.Success(
                            outputFile = file,
                            outputSizeBytes = file.length(),
                            durationMs = completed.first().trimRange.durationMs,
                            preset = preset,
                            hasFastStartWarning = completed.first().hasFastStartWarning
                        )
                    )
                } else {
                    emit(
                        TranscodeState.BatchSuccess(
                            completedParts = completed,
                            preset = preset
                        )
                    )
                }
            } catch (e: CancellationException) {
                emit(TranscodeState.Cancelled)
                throw e
            } catch (failure: Exception) {
                // Setup, a returned Result failure, or part verification can fail
                // between segments. Never publish a partial batch.
                val part = (completed.size + 1).coerceAtMost(jobs.size)
                val reason = if (failure is BitrateCeilingExceeded) failure.quickMessage()
                    else "Check the video and free space, then retry."
                emit(TranscodeState.Error(
                    "Couldn’t convert part $part of ${jobs.size}. $reason Nothing was posted.", failure
                ))
            } finally {
                if (completed.size != jobs.size) {
                    jobs.forEach { job -> runCatching { job.outputFile.delete() } }
                }
            }
        }
    }

    private fun startForegroundWithNotification() {
        val notification = buildNotification(TranscodeState.Processing(progressPercentage = 0))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(state: TranscodeState.Processing) {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager?.notify(NOTIFICATION_ID, buildNotification(state))
    }

    /** Removes the foreground notification and stops the service. */
    private fun finishBatch() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun buildNotification(state: TranscodeState.Processing): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelPendingIntent = PendingIntent.getService(
            this,
            1,
            createCancelIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (state.totalParts > 1) {
            "Compressing part ${state.currentPart} of ${state.totalParts}… ${state.progressPercentage}%"
        } else {
            "Compressing video… ${state.progressPercentage}%"
        }

        return NotificationCompat.Builder(this, ClariStatusApp.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(contentText)
            .setProgress(100, state.progressPercentage, false)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelPendingIntent
            )
            .build()
    }
}
