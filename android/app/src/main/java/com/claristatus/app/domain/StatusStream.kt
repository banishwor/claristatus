package com.claristatus.app.domain

import com.claristatus.app.data.model.TrimRange
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Global timeline indices. The clock is rebased only at the final encoder. */
internal data class StatusRange(val start: Long, val end: Long) {
    val frames get() = end - start
    val samples get() = frames * 1600L // 48 kHz stereo sample frames / 30 fps
    val durationUs get() = frames * 1_000_000L / 30
}

internal fun statusRanges(frames: Long, splitMs: Long): List<StatusRange> {
    require(frames in 1L..7200L) { "Status supports up to four minutes" }
    val ms = (frames * 1000 + 29) / 30
    return VideoSplitter.calculateSplitsForRange(TrimRange(0L, ms), splitMs).map {
        StatusRange(it.trimRange.startMs * 30 / 1000, it.trimRange.endMs * 30 / 1000)
    }
}

internal data class TimelineInfo(val width: Int, val height: Int, val frames: Long, val audio: Boolean)
internal data class Picture(val index: Long, val rgba: ByteArray)

/** Producer callbacks block only on bounded queues. Cancellation releases both producers. */
internal class StatusStream {
    val info = ArrayBlockingQueue<TimelineInfo>(1)
    val pictures = ArrayBlockingQueue<Picture>(2)
    val pcm = ArrayBlockingQueue<ByteArray>(8)
    val stopped = AtomicBoolean()
    @Volatile var failure: Throwable? = null
    @Volatile var finished = false

    fun <T> offer(queue: ArrayBlockingQueue<T>, item: T): Boolean {
        while (!stopped.get()) {
            try {
                if (queue.offer(item, 50, TimeUnit.MILLISECONDS)) return true
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return false
    }

    fun checkActive() {
        failure?.let { throw it }
        check(!stopped.get()) { "Timeline production stopped" }
    }
}

/**
 * Discards the already-passed prefix of a re-streamed timeline so a retry
 * encodes only the failed part onward. Applied in the producer callback, so
 * skipped frames/PCM never fill the bounded queues. PCM is 48 kHz stereo
 * 16-bit: 1600 sample frames (6400 bytes) per timeline frame.
 */
internal class PartSkip(private val startFrame: Long) {
    private var pcmBytesToSkip = startFrame * 1600L * 4L

    fun acceptPicture(index: Long): Boolean = index >= startFrame

    /** Null drops the block entirely; the empty end-of-audio marker passes. */
    fun trimPcm(block: ByteArray): ByteArray? {
        if (block.isEmpty() || pcmBytesToSkip == 0L) return block
        if (block.size <= pcmBytesToSkip) {
            pcmBytesToSkip -= block.size
            return null
        }
        val trimmed = block.copyOfRange(pcmBytesToSkip.toInt(), block.size)
        pcmBytesToSkip = 0L
        return trimmed
    }
}

/** One streamed pass passed [passed] parts, then part [partIndex] overshot
 * the mean bitrate cap. Ownership of [passed] moves to the retry loop. */
// Not generic: Throwable subclasses cannot have type parameters. The
// retry loop casts [passed] back to its part type.
internal class PartBitrateFailure(
    val partIndex: Int, val passed: List<*>, val over: BitrateCeilingExceeded
) : Exception(over.message, over)

/**
 * Encode parts in order, retrying only the part that overshoots the mean
 * cap, at a stepped-down target (at most three retries per part). Passed
 * parts are kept and never re-encoded. [encodeFrom] streams once, encoding
 * every part from the given index onward at the given target, returning
 * them all or throwing [PartBitrateFailure] with the parts passed in that
 * pass. On final failure [discard] releases every passed part.
 */
internal suspend fun <T> encodePartsRetryingFailed(
    baseTargetBps: Int,
    onRetry: (partIndex: Int, attempt: Int, nextTargetBps: Int, over: BitrateCeilingExceeded) -> Unit =
        { _, _, _, _ -> },
    discard: (T) -> Unit = {},
    encodeFrom: suspend (fromIndex: Int, targetBps: Int) -> List<T>
): List<T> {
    val passed = mutableListOf<T>()
    var target = baseTargetBps
    var failedPart = -1
    var retriesForPart = 0
    try {
        while (true) {
            try {
                val rest = encodeFrom(passed.size, target)
                check(rest.isNotEmpty()) { "No Status parts encoded" }
                passed += rest
                return passed
            } catch (failure: PartBitrateFailure) {
                @Suppress("UNCHECKED_CAST")
                passed += failure.passed as List<T>
                check(failure.partIndex == passed.size) {
                    "Failed part ${failure.partIndex}, expected ${passed.size}"
                }
                if (failure.partIndex != failedPart) {
                    failedPart = failure.partIndex
                    retriesForPart = 0
                }
                if (retriesForPart >= 3) throw failure.over
                val next = retryTargetBps(target, failure.over.meanBps, failure.over.capBps, baseTargetBps)
                    ?: throw failure.over
                retriesForPart++
                target = next
                onRetry(failure.partIndex, retriesForPart, next, failure.over)
            }
        }
    } catch (error: Throwable) {
        passed.forEach(discard)
        throw error
    }
}

/** Maximum compressed video bits in a rolling second, independent of MP4 overhead. */
internal fun peakBitsPerSecond(samples: List<Pair<Long, Long>>): Long {
    var left = 0
    var window = 0L
    var peak = 0L
    for ((time, size) in samples) {
        window += size * 8
        while (time - samples[left].first >= 1_000_000L) window -= samples[left++].second * 8
        peak = maxOf(peak, window)
    }
    return peak
}
