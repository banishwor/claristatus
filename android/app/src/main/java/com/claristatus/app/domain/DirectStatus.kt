package com.claristatus.app.domain

import android.content.Context
import android.opengl.GLES20
import android.os.SystemClock
import androidx.media3.common.*
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.GlUtil
import androidx.media3.effect.DefaultGlObjectsProvider
import androidx.media3.effect.DefaultVideoFrameProcessor
import androidx.media3.effect.Presentation
import androidx.media3.transformer.*
import com.claristatus.app.data.model.CompressionPreset
import io.github.artcraftandroid.capcraft.core.MobileSession
import io.github.artcraftandroid.capcraft.core.StatusConsumer
import io.github.artcraftandroid.capcraft.core.streamStatus
import kotlinx.coroutines.*
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class PreparedStatus(val file: File, val ms: Long, val width: Int, val height: Int)

private class Consumer(val stream: StatusStream, val skip: PartSkip) : StatusConsumer {
    override fun begin(width: UInt, height: UInt, frames: Long, audio: Boolean) =
        stream.offer(stream.info, TimelineInfo(width.toInt(), height.toInt(), frames, audio))
    override fun picture(index: Long, rgba: ByteArray) =
        !skip.acceptPicture(index) || stream.offer(stream.pictures, Picture(index, rgba))
    override fun samples(pcm: ByteArray): Boolean {
        val trimmed = skip.trimPcm(pcm) ?: return true
        return stream.offer(stream.pcm, trimmed)
    }
    override fun abort() { stream.stopped.set(true) }
}

internal suspend fun prepareStatus(
    context: Context, session: MobileSession, fhd: Boolean, progress: (Float) -> Unit,
    retrying: (Int?) -> Unit = {},
    // FHD quality choice (Bani 2026-12-15, ladder-proven to 12 Mbps):
    // 4/8/12 Mbps, default 8 in UI. Cap = chosen +10%. Request 0.80x
    // chosen: phone VBR overshoots request >22% (Bani r17 + 0.90x test:
    // 1 retry always), so mean lands near chosen single-go; retry loop remains.
    qualityTargetBps: Int? = null,
    quickQuality: QuickQuality = QuickQuality.CLASSIC
): List<PreparedStatus> {
    val splitMs = if (fhd) 30_000L else 60_000L
    val resolved = TargetConfigResolver.resolvePreset(durationMs = splitMs)
    val base = if (quickQuality != QuickQuality.CLASSIC) quickQuality.requestPreset(resolved)
    else if (fhd && qualityTargetBps != null) resolved.copy(
        targetBitrateBps = qualityTargetBps * 4 / 5,
        maxBitrateBps = qualityTargetBps + qualityTargetBps / 10
    ) else resolved
    var ranges: List<StatusRange>? = null
    var retryPart: Int? = null
    // Raw timeline frames can make VBR overshoot the mean cap even at the
    // preset target. Retry only the failed part at a stepped-down target
    // (dims, level and cap unchanged): passed parts are kept, the session
    // re-streams with the passed prefix skipped, and progress holds at the
    // failed part's start instead of resetting to zero.
    return encodePartsRetryingFailed<PreparedStatus>(
        baseTargetBps = base.targetBitrateBps,
        onRetry = { partIndex, attempt, next, over ->
            android.util.Log.i("DirectStatus",
                "part $partIndex mean=${over.meanBps} cap=${over.capBps} retry $attempt target $next")
            retryPart = partIndex
            retrying(partIndex)
            ranges?.let { progress(it[partIndex].start.toFloat() / it.last().end) }
        },
        discard = { it.file.delete() }
    ) { fromPart, target ->
        val known = ranges
        prepareFrom(
            context, session, splitMs, base.copy(targetBitrateBps = target),
            fromPart = fromPart,
            skipStart = if (fromPart == 0) 0L else known!![fromPart].start,
            expectedRanges = known,
            onRanges = { ranges = it },
            onPartStart = { partIndex ->
                if (retryPart != null && partIndex > retryPart!!) {
                    retryPart = null
                    retrying(null)
                }
            },
            progress = progress
        )
    }
}

/** Stream the session once, encoding parts [fromPart] onward. Parts before
 * [fromPart] were already passed and are skipped in the producer. */
private suspend fun prepareFrom(
    context: Context, session: MobileSession, splitMs: Long,
    preset: CompressionPreset, fromPart: Int, skipStart: Long,
    expectedRanges: List<StatusRange>?, onRanges: (List<StatusRange>) -> Unit,
    onPartStart: (Int) -> Unit, progress: (Float) -> Unit
): List<PreparedStatus> = coroutineScope {
    val (w, h) = TargetConfigResolver.calculateTargetDimensions(0, 0, preset.maxEdge)
    val stream = StatusStream()
    val files = mutableListOf<File>()
    val producer = launch(Dispatchers.IO) {
        try {
            streamStatus(session, w.toUInt(), Consumer(stream, PartSkip(skipStart)))
        } catch (error: Throwable) {
            stream.failure = error
        } finally {
            stream.finished = true
        }
    }
    try {
        val info = withContext(Dispatchers.IO) {
            withTimeout(60_000) {
                var value: TimelineInfo? = null
                while (value == null) {
                    ensureActive()
                    stream.checkActive()
                    value = stream.info.poll(50, TimeUnit.MILLISECONDS)
                    check(value != null || !stream.finished) { "Missing timeline" }
                }
                value
            }
        }
        val ranges = statusRanges(info.frames, splitMs)
        check(expectedRanges == null || ranges == expectedRanges) { "Timeline changed between retries" }
        onRanges(ranges)
        val audio = PcmCursor(stream)
        val results = mutableListOf<PreparedStatus>()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { gl ->
            for ((offset, part) in ranges.drop(fromPart).withIndex()) {
                val partIndex = fromPart + offset
                onPartStart(partIndex)
                val file = File.createTempFile("post_hd_", ".mp4", context.cacheDir)
                files.add(file)
                try {
                    withContext(gl) {
                        encodePart(context, stream, info, audio, part, preset, w, h, file, progress)
                        check(Mp4FastStart.process(file)) { "MP4 finalization failed" }
                        verifyStatus(file, w, h, preset, part, info.audio)
                    }
                } catch (over: BitrateCeilingExceeded) {
                    // Hand the passed parts to the retry loop; only the
                    // failed part's file is discarded here.
                    file.delete()
                    throw PartBitrateFailure(partIndex, results.toList(), over)
                }
                results.add(PreparedStatus(file, part.durationUs / 1000L, w, h))
            }
        }
        withTimeout(30_000) { producer.join() }
        stream.checkActive()
        check(stream.pictures.isEmpty()) { "Unexpected extra frames" }
        results
    } catch (error: Throwable) {
        if (error !is PartBitrateFailure) files.forEach { it.delete() }
        throw error
    } finally {
        stream.stopped.set(true)
    }
}

/** Keep the unconsumed end of a PCM block for the next part. */
private class PcmCursor(val stream: StatusStream) {
    var block = ByteBuffer.allocate(0)
    var ended = false
    fun refill() {
        if (block.hasRemaining() || ended) return
        val next = stream.pcm.poll() ?: return
        check(next.size % 4 == 0) { "Partial stereo sample" }
        ended = next.isEmpty()
        block = ByteBuffer.wrap(next)
    }
}

private suspend fun encodePart(
    context: Context, stream: StatusStream, info: TimelineInfo, audio: PcmCursor,
    part: StatusRange, preset: CompressionPreset, w: Int, h: Int, file: File, progress: (Float) -> Unit
) {
    val display = GlUtil.getDefaultEglDisplay()
    val egl = GlUtil.createEglContext(display)
    val surface = GlUtil.createFocusedPlaceholderEglSurface(egl, display)
    val free = ConcurrentLinkedQueue<Pair<Int, Long>>()
    val done = CompletableDeferred<Unit>()
    val ready = CompletableDeferred<RawAssetLoader>()
    var transformer: Transformer? = null
    try {
        val video = Format.Builder().setWidth(info.width).setHeight(info.height)
            .setFrameRate(30f).setColorInfo(ColorInfo.SDR_BT709_LIMITED).build()
        val sound = if (info.audio) Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setSampleRate(48000).setChannelCount(2).setPcmEncoding(C.ENCODING_PCM_16BIT).build() else null
        val loaderFactory = AssetLoader.Factory { item, _, listener, _ ->
            RawAssetLoader(item, listener, sound, video) { texture, fence ->
                free.add(texture to fence)
            }.also { check(ready.complete(it)) }
        }
        val layout = if (info.width.toDouble() / info.height > 0.62)
            Presentation.LAYOUT_SCALE_TO_FIT else Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
        val item = EditedMediaItem.Builder(MediaItem.fromUri("raw://claristatus/timeline"))
            .setDurationUs(part.durationUs)
            .setEffects(Effects(listOf(SonicAudioProcessor().apply { setOutputSampleRateHz(44100) }),
                listOf(Presentation.createForWidthAndHeight(w, h, layout)))).build()
        val processor = DefaultVideoFrameProcessor.Factory.Builder()
            .setGlObjectsProvider(DefaultGlObjectsProvider(egl)).build()
        val bytes = Math.multiplyExact(Math.multiplyExact(info.width, info.height), 4)
        val pixels = ByteBuffer.allocateDirect(bytes)
        repeat(3) { free.add(GlUtil.createTexture(info.width, info.height, false) to 0L) }
        withContext(Dispatchers.Main.immediate) {
            transformer = Transformer.Builder(context).setAssetLoaderFactory(loaderFactory)
                .setEncoderFactory(statusEncoderFactory(context, preset))
                .setVideoFrameProcessorFactory(processor)
                .setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setPortraitEncodingEnabled(true).addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        done.complete(Unit)
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        ready.completeExceptionally(exportException)
                        done.completeExceptionally(exportException)
                    }
                }).build()
            transformer!!.start(item, file.absolutePath)
        }
        val loader = withTimeout(30_000) { ready.await() }
        var index = part.start
        var samples = 0L
        var audioDone = !info.audio
        var pending: Int? = null
        var last = SystemClock.elapsedRealtime()
        while (index < part.end || !audioDone) {
            currentCoroutineContext().ensureActive()
            stream.checkActive()
            if (done.isCompleted) { done.await(); error("Premature encoder completion") }
            var moved = false
            if (index < part.end) {
                if (pending == null && free.isNotEmpty()) {
                    val frame = stream.pictures.poll()
                    if (frame != null) {
                        check(frame.index == index && frame.rgba.size == bytes) { "Invalid timeline frame" }
                        val (id, sync) = free.remove()
                        if (sync != 0L) {
                            GlUtil.awaitSyncObject(sync)
                            GlUtil.deleteSyncObject(sync)
                        }
                        pixels.clear()
                        val stride = info.width * 4
                        for (row in info.height - 1 downTo 0) pixels.put(frame.rgba, row * stride, stride)
                        pixels.flip()
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
                        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, info.width, info.height,
                            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
                        GLES20.glFinish()
                        GlUtil.checkGlError()
                        pending = id
                    }
                }
                val id = pending
                if (id != null && loader.queueInputTexture(id, (index - part.start) * 1_000_000L / 30)) {
                    pending = null
                    index++
                    moved = true
                    if (index % 6 == 0L) progress(index.toFloat() / info.frames)
                    if (index == part.end) loader.signalEndOfVideoInput()
                }
            }
            if (!audioDone) {
                val pts = samples * 1_000_000L / 48000
                if (samples == part.samples) {
                    audioDone = loader.queueAudioData(ByteBuffer.allocate(0), pts, true)
                    moved = moved || audioDone
                } else {
                    audio.refill()
                    val block = audio.block
                    if (audio.ended) {
                        check(part.end == info.frames && part.samples - samples <= 1600) { "Audio ended early" }
                        audio.block = ByteBuffer.allocate(((part.samples - samples) * 4).toInt())
                        audio.ended = false
                    } else if (block.hasRemaining()) {
                        val size = minOf(4096, block.remaining(), ((part.samples - samples) * 4).toInt())
                        val slice = block.slice().apply { limit(size) }
                        if (loader.queueAudioData(slice, pts, false)) {
                            block.position(block.position() + size)
                            samples += size / 4
                            moved = true
                        }
                    }
                }
            }
            if (moved) last = SystemClock.elapsedRealtime() else {
                check(SystemClock.elapsedRealtime() - last < 30_000) { "Timeline encoder stalled" }
                delay(2)
            }
        }
        withTimeout(30_000) { done.await() }
    } finally {
        withContext(NonCancellable + Dispatchers.Main.immediate) { transformer?.cancel() }
        free.forEach { if (it.second != 0L) GlUtil.deleteSyncObjectQuietly(it.second) }
        GlUtil.destroyEglSurface(display, surface)
        GlUtil.destroyEglContext(display, egl)
    }
}
