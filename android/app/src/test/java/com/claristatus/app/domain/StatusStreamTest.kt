package com.claristatus.app.domain

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class StatusStreamTest {
    @Test fun bothPresetsKeepTheGlobalClockAndExistingTailRule() {
        for (step in listOf(30000L, 60000L)) {
            for (count in 1L..7200L) {
                val ranges = statusRanges(count, step)
                assertEquals(0L, ranges.first().start)
                assertEquals(count, ranges.last().end)
                assertTrue(ranges.all { it.frames > 0 })
                assertTrue(ranges.zipWithNext().all { (a,b) -> a.end == b.start })
                assertEquals(count * 1600, ranges.sumOf { it.samples })
            }
        }
        assertEquals(listOf(900L, 900L, 450L), statusRanges(2250, 30000).map { it.frames })
        assertEquals(listOf(1800L, 450L), statusRanges(2250, 60000).map { it.frames })
        assertEquals(930L, statusRanges(930, 30000).single().frames)
        assertEquals(2, statusRanges(945, 30000).size)
    }

    @Test fun blockedProducersExitOnCancellation() {
        val bridge = StatusStream()
        val producers = listOf(
            thread { while (bridge.offer(bridge.pictures, Picture(0, byteArrayOf()))) Unit },
            thread { while (bridge.offer(bridge.pcm, ByteArray(4))) Unit }
        )
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while ((bridge.pictures.remainingCapacity() > 0 || bridge.pcm.remainingCapacity() > 0)
            && System.nanoTime() < until) Thread.yield()
        bridge.stopped.set(true)
        producers.forEach { it.join(1000); assertFalse(it.isAlive) }
        assertEquals(2, bridge.pictures.size)
        assertEquals(8, bridge.pcm.size)
    }

    @Test fun rollingCapDetectsBurstAcrossWholeSecondBoundary() {
        val samples = listOf(0L to 1L, 900_000L to 250_000L, 1_100_000L to 200_000L)
        assertEquals(3_600_000L, peakBitsPerSecond(samples))
        assertEquals(800L, peakBitsPerSecond(listOf(0L to 100L, 1_000_000L to 100L)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectOverFourMinutes() { statusRanges(7201, 30000) }
}
