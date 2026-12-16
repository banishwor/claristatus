package com.claristatus.app.domain

import android.content.Context
import android.media.MediaCodecInfo
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.effect.FrameDropEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.DefaultMuxer
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.common.Effect
import androidx.media3.effect.ScaleAndRotateTransformation
import com.claristatus.app.R
import com.claristatus.app.data.model.CompressionPreset
import com.claristatus.app.data.model.LandscapeFramingMode
import com.claristatus.app.data.model.RotationAngle
import com.claristatus.app.data.model.TrimRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * One finished transcode. [hasFastStartWarning] means Mp4FastStart
 * could not move the moov atom to the front: the file is still a
 * valid, sendable video, but it may not start playing progressively.
 * It is a warning, never a failure.
 */
data class TranscodeOutcome(
    val outputFile: File,
    val hasFastStartWarning: Boolean
)

/**
 * Clean-room, 100% offline video transcoding engine powered by AndroidX Media3 Transformer.
 * Uses device hardware MediaCodec for fast, battery-efficient H.264 encoding with WhatsApp Status optimizations.
 */
class Media3VideoTranscoder(private val context: Context) {

    private var activeTransformer: Transformer? = null
    private var progressPollingJob: Job? = null

    /**
     * Suspending transcode of a single segment on the Main Looper thread.
     * Guarantees safe execution with AndroidX Media3 Transformer.
     */
    suspend fun transcodeSegment(
        sourceUri: Uri,
        outputFile: File,
        trimRange: TrimRange,
        preset: CompressionPreset,
        sourceWidth: Int = 0,
        sourceHeight: Int = 0,
        framingMode: LandscapeFramingMode = LandscapeFramingMode.FIT,
        rotationAngle: RotationAngle = RotationAngle.CLOCKWISE_90,
        hasIntroAnimation: Boolean = false,
        onProgress: (Int) -> Unit = {}
    ): Result<TranscodeOutcome> = withContext(Dispatchers.Main) {
        cancelCurrentJob()

        if (outputFile.exists()) {
            outputFile.delete()
        }
        outputFile.parentFile?.mkdirs()

        suspendCancellableCoroutine { continuation ->
            var effSrcWidth = sourceWidth
            var effSrcHeight = sourceHeight
            if (effSrcWidth <= 0 || effSrcHeight <= 0) {
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, sourceUri)
                    val w = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val h = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val r = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (r == 90 || r == 270) {
                        effSrcWidth = h
                        effSrcHeight = w
                    } else {
                        effSrcWidth = w
                        effSrcHeight = h
                    }
                } catch (e: Exception) {
                    Log.w("ClariStatus", "Fallback metadata extraction failed", e)
                } finally {
                    try { retriever.release() } catch (_: Exception) {}
                }
            }

            // Always the Status canvas: calculateTargetDimensions depends
            // only on maxEdge, so unknown source dimensions (0x0 from a
            // container that omits them) still get a positive-size target.
            // The old unknown-dimensions fallback, Pair(maxEdge, maxEdge),
            // was a square canvas — and 0x0 when the preset had collapsed
            // to maxEdge 0, which Presentation rejects (width/height must
            // be positive). Presentation scales the actual decoded frames
            // into the canvas regardless of the metadata values.
            val (targetW, targetH) = TargetConfigResolver.calculateTargetDimensions(
                srcWidth = effSrcWidth,
                srcHeight = effSrcHeight,
                maxEdge = preset.maxEdge
            )

            Log.i("ClariStatus", "Configuring transcode: source=(${effSrcWidth}x${effSrcHeight}), target=(${targetW}x${targetH}), framing=$framingMode, angle=$rotationAngle, intro=$hasIntroAnimation, bitrate=${preset.effectiveBitrateBps} (target=${preset.targetBitrateBps}, max=${preset.maxBitrateBps})")

            val composition = createComposition(
                sourceUri = sourceUri,
                trimRange = trimRange,
                preset = preset,
                effSrcWidth = effSrcWidth,
                effSrcHeight = effSrcHeight,
                targetW = targetW,
                targetH = targetH,
                framingMode = framingMode,
                rotationAngle = rotationAngle,
                hasIntroAnimation = hasIntroAnimation
            )

            val encoderFactory = statusEncoderFactory(context, preset)

            // 4. Build Transformer instance
            lateinit var transformer: Transformer
            transformer = Transformer.Builder(context)
                .setMuxerFactory(DefaultMuxer.Factory())
                .setEncoderFactory(encoderFactory)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setPortraitEncodingEnabled(true)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        Log.i("ClariStatus", "Transcode complete: ${outputFile.name} (raw size: ${outputFile.length()} bytes)")
                        if (activeTransformer !== transformer) return
                        stopProgressPolling()
                        activeTransformer = null

                        // Faststart post-processing: moves moov atom to
                        // the front for WhatsApp Status fast-pass. A
                        // failure is non-blocking (Jarvis's guardrail):
                        // the export still succeeds and the video still
                        // sends; the warning is threaded to the UI so
                        // the user knows it may not stream progressively.
                        val fastStartSuccess = Mp4FastStart.process(outputFile)
                        Log.i("ClariStatus", "Mp4FastStart result: $fastStartSuccess, final size: ${outputFile.length()} bytes")

                        if (continuation.isActive) {
                            continuation.resume(
                                Result.success(
                                    TranscodeOutcome(
                                        outputFile = outputFile,
                                        hasFastStartWarning = !fastStartSuccess
                                    )
                                )
                            )
                        }
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        Log.e("ClariStatus", "Transcode export error: ${exportException.errorCodeName}", exportException)
                        if (activeTransformer !== transformer) return
                        stopProgressPolling()
                        activeTransformer = null
                        if (continuation.isActive) {
                            continuation.resume(Result.failure(exportException))
                        }
                    }
                })
                .build()

            activeTransformer = transformer

            continuation.invokeOnCancellation {
                Log.w("ClariStatus", "Transcode cancelled via coroutine cancellation")
                // Cancellation may arrive off the application looper or after
                // the next part has started. Only tear down this part.
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (activeTransformer === transformer) cancelCurrentJob()
                }
            }

            // 5. Start progress polling on Main dispatcher
            val progressHolder = ProgressHolder()
            progressPollingJob = launch(Dispatchers.Main) {
                while (isActive && activeTransformer === transformer) {
                    val state = try {
                        transformer.getProgress(progressHolder)
                    } catch (failure: RuntimeException) {
                        if (activeTransformer === transformer) {
                            activeTransformer = null
                            runCatching { transformer.cancel() }
                            if (continuation.isActive) continuation.resume(Result.failure(failure))
                        }
                        return@launch
                    }
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val progress = progressHolder.progress.coerceIn(0, 100)
                        onProgress(progress)
                    }
                    delay(250L)
                }
            }

            // 6. Launch export on main looper thread
            try {
                Log.i("ClariStatus", "Starting Transformer export to: ${outputFile.absolutePath}")
                transformer.start(composition, outputFile.absolutePath)
            } catch (e: Exception) {
                Log.e("ClariStatus", "Failed to start Transformer export", e)
                stopProgressPolling()
                activeTransformer = null
                if (continuation.isActive) {
                    continuation.resume(Result.failure(e))
                }
            }
        }
    }

    /**
     * Cancels any ongoing transcoding job and cleans up temporary resources.
     */
    fun cancelCurrentJob() {
        stopProgressPolling()
        val previous = activeTransformer
        activeTransformer = null
        runCatching { previous?.cancel() }.onFailure {
            Log.w("ClariStatus", "Could not release the previous conversion", it)
        }
    }

    private fun stopProgressPolling() {
        progressPollingJob?.cancel()
        progressPollingJob = null
    }

    /**
     * Builds an AndroidX Media3 Composition for a segment, handling rotation, aspect ratio framing,
     * HDR tone-mapping, and optional "Rotate Phone" intro concatenation.
     */
    private fun createComposition(
        sourceUri: Uri,
        trimRange: TrimRange,
        preset: CompressionPreset,
        effSrcWidth: Int,
        effSrcHeight: Int,
        targetW: Int,
        targetH: Int,
        framingMode: LandscapeFramingMode,
        rotationAngle: RotationAngle,
        hasIntroAnimation: Boolean
    ): Composition {
        val clippingBuilder = MediaItem.ClippingConfiguration.Builder()
        if (trimRange.startMs > 0) {
            clippingBuilder.setStartPositionMs(trimRange.startMs)
        }
        if (trimRange.endMs > trimRange.startMs) {
            clippingBuilder.setEndPositionMs(trimRange.endMs)
        }

        val userMediaItem = MediaItem.Builder()
            .setUri(sourceUri)
            .setClippingConfiguration(clippingBuilder.build())
            .build()

        val isLandscape = (effSrcWidth > effSrcHeight)
        val userVideoEffects = mutableListOf<Effect>()

        val layoutMode = when {
            isLandscape && framingMode == LandscapeFramingMode.ROTATE -> {
                userVideoEffects.add(
                    ScaleAndRotateTransformation.Builder()
                        .setRotationDegrees(rotationAngle.degrees)
                        .build()
                )
                // Rotated landscape fills the vertical status canvas
                Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
            }
            isLandscape && framingMode == LandscapeFramingMode.CROP -> {
                Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
            }
            isLandscape && framingMode == LandscapeFramingMode.FIT -> {
                Presentation.LAYOUT_SCALE_TO_FIT
            }
            else -> {
                // Unknown dimensions (either side 0) default to aspect 1.0,
                // i.e. SCALE_TO_FIT letterboxing — never crop a video whose
                // real framing we don't know. (0x1920 previously computed
                // aspect 0.0 and selected the crop layout.)
                val srcAspectRatio = if (effSrcWidth > 0 && effSrcHeight > 0) {
                    effSrcWidth.toFloat() / effSrcHeight.toFloat()
                } else {
                    1.0f
                }
                if (srcAspectRatio > 0.62f) Presentation.LAYOUT_SCALE_TO_FIT else Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
            }
        }

        val scaleEffect = Presentation.createForWidthAndHeight(
            targetW,
            targetH,
            layoutMode
        )
        userVideoEffects.add(scaleEffect)

        val frameDropEffect = FrameDropEffect.createDefaultFrameDropEffect(preset.frameRate)
        userVideoEffects.add(frameDropEffect)

        val audioProcessor = SonicAudioProcessor().apply {
            setOutputSampleRateHz(44100)
        }

        val userEditedItem = EditedMediaItem.Builder(userMediaItem)
            .setEffects(Effects(listOf(audioProcessor), userVideoEffects))
            .build()

        val sequenceItems = mutableListOf<EditedMediaItem>()
        if (hasIntroAnimation) {
            try {
                val introUri = Uri.parse("android.resource://${context.packageName}/${R.raw.rotation_animation}")
                val introMediaItem = MediaItem.Builder()
                    .setUri(introUri)
                    .build()
                val introScaleEffect = Presentation.createForWidthAndHeight(
                    targetW,
                    targetH,
                    Presentation.LAYOUT_SCALE_TO_FIT
                )
                val introAudioProcessor = SonicAudioProcessor().apply {
                    setOutputSampleRateHz(44100)
                }
                val introEditedItem = EditedMediaItem.Builder(introMediaItem)
                    .setEffects(Effects(listOf(introAudioProcessor), listOf(introScaleEffect, frameDropEffect)))
                    .build()
                sequenceItems.add(introEditedItem)
            } catch (e: Exception) {
                Log.e("ClariStatus", "Failed to load rotation animation template", e)
            }
        }
        sequenceItems.add(userEditedItem)

        return Composition.Builder(listOf(EditedMediaItemSequence(sequenceItems)))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }
}

/** Both file conversion and direct timeline posting use the same codec policy.
 * FHD canvas 1152x1920 is 8,640 macroblocks/frame, above Level 4.1's 8,192
 * limit, so FHD requests High 4.2; HD 768x1280 fits High 4.1. Dimensions
 * and bitrates are unchanged. */
internal fun statusEncoderFactory(context: Context, preset: CompressionPreset): DefaultEncoderFactory {
    val level = if (preset.maxEdge >= TargetConfigResolver.FHD_MAX_EDGE) {
        MediaCodecInfo.CodecProfileLevel.AVCLevel42
    } else {
        MediaCodecInfo.CodecProfileLevel.AVCLevel41
    }
    val encoderSettings = VideoEncoderSettings.Builder()
        .setBitrate(preset.effectiveBitrateBps)
        .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        .setEncodingProfileLevel(
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
            level
        )
        .setiFrameIntervalSeconds(preset.iFrameIntervalSeconds)
        .build()

    val audioEncoderSettings = AudioEncoderSettings.Builder()
        .setBitrate(128_000)
        .build()

    return  DefaultEncoderFactory.Builder(context)
        .setRequestedVideoEncoderSettings(encoderSettings)
        .setRequestedAudioEncoderSettings(audioEncoderSettings)
        .setEnableFallback(true)
        .build()
}
