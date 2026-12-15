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
