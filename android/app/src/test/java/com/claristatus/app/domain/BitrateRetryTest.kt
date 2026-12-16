package com.claristatus.app.domain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BitrateRetryTest {
    @Test fun scalesDownByCapOverMeanWithMargin() {
        // 3.2 target, mean 3.8, cap 3.5 -> 3.2 * 3.5/3.8 * 0.97 = 2.859M
        assertEquals(2_858_947, retryTargetBps(3_200_000, 3_800_000, 3_500_000, 3_200_000))
    }

    @Test fun alwaysStepsDownAtLeastFivePercent() {
        // Mean barely over cap: scaled would be ~3.09M, 5% step wins.
        assertEquals(3_040_000, retryTargetBps(3_200_000, 3_510_000, 3_500_000, 3_200_000))
    }

    @Test fun floorIsFortyPercentOfPresetThenNull() {
        assertEquals(1_280_000, retryTargetBps(1_400_000, 9_000_000, 3_500_000, 3_200_000))
        assertNull(retryTargetBps(1_280_000, 9_000_000, 3_500_000, 3_200_000))
    }

    @Test fun noRetryWhenMeanWithinCap() {
        assertNull(retryTargetBps(3_200_000, 3_500_000, 3_500_000, 3_200_000))
    }

    @Test fun errorShowsMeanAndCap() {
        val e = BitrateCeilingExceeded(3_800_000, 3_500_000)
        assertTrue(e.message!!.contains("3.80"))
        assertTrue(e.message!!.contains("3.50"))
    }

    /** Three-part fixture (900/900/450 frames): only the final part
     * overshoots, once. Earlier parts must encode exactly once, the final
     * part retries at a lower target, and progress never resets. */
    @Test fun threePartFixtureRetriesOnlyFailedFinalPart() = runBlocking {
        val ranges = statusRanges(2250, 30000)
        assertEquals(listOf(900L, 900L, 450L), ranges.map { it.frames })
        val starts = mutableListOf<Pair<Int, Int>>()
        val progressSeen = mutableListOf<Float>()
        var finalAttempts = 0
        val result = encodePartsRetryingFailed(
            baseTargetBps = 3_200_000,
            onRetry = { part, _, _, _ -> progressSeen += ranges[part].start.toFloat() / 2250 }
        ) { from, target ->
            val passed = mutableListOf<String>()
            for (part in from until ranges.size) {
                starts += part to target
                progressSeen += ranges[part].start.toFloat() / 2250
                if (part == 2 && finalAttempts++ == 0) throw PartBitrateFailure(
                    part, passed.toList(), BitrateCeilingExceeded(3_800_000, 3_500_000)
                )
                passed += "part$part@$target"
            }
            passed
        }
        assertEquals(listOf(0, 1, 2, 2), starts.map { it.first })
        assertEquals(3_200_000, starts[2].second)
        assertTrue(starts[3].second < 3_200_000)
        assertEquals(
            listOf("part0@3200000", "part1@3200000", "part2@${starts[3].second}"), result
        )
        assertTrue(progressSeen.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(1800f / 2250f, progressSeen.last())
    }

    /** A middle part and then the final part each overshoot once: each
     * retries alone, passed parts are kept, targets keep stepping down. */
    @Test fun eachFailedPartRetriesAlone() = runBlocking {
        val starts = mutableListOf<Pair<Int, Int>>()
        val failedOnce = mutableSetOf<Int>()
        val result = encodePartsRetryingFailed(baseTargetBps = 3_200_000) { from, target ->
            val passed = mutableListOf<String>()
            for (part in from until 3) {
                starts += part to target
                if (part > 0 && failedOnce.add(part)) throw PartBitrateFailure(
                    part, passed.toList(), BitrateCeilingExceeded(3_800_000, 3_500_000)
                )
                passed += "part$part@$target"
            }
            passed
        }
        assertEquals(listOf(0, 1, 1, 2, 2), starts.map { it.first })
        assertTrue(starts.zipWithNext().all { (a, b) -> b.second <= a.second })
        assertEquals(3, result.size)
        assertEquals("part0@3200000", result[0])
    }

    /** A part that keeps overshooting stops after four attempts of that
     * part alone, and passed parts are discarded. */
    @Test fun exhaustedPartStopsAndDiscardsPassed() = runBlocking {
        val starts = mutableListOf<Int>()
        val discarded = mutableListOf<String>()
        try {
            encodePartsRetryingFailed(
                baseTargetBps = 3_200_000, discard = { discarded += it }
            ) { from, _ ->
                val passed = mutableListOf<String>()
                for (part in from until 3) {
                    starts += part
                    if (part == 2) throw PartBitrateFailure(
                        part, passed.toList(), BitrateCeilingExceeded(3_800_000, 3_500_000)
                    )
                    passed += "part$part"
                }
                passed
            }
            fail("expected BitrateCeilingExceeded")
        } catch (expected: BitrateCeilingExceeded) {
            assertEquals(listOf(0, 1, 2, 2, 2, 2), starts)
            assertEquals(listOf("part0", "part1"), discarded)
        }
    }

    @Test fun partSkipDropsPassedPrefixAndTrimsPcm() {
        val skip = PartSkip(1800)
        assertFalse(skip.acceptPicture(1799))
        assertTrue(skip.acceptPicture(1800))

        // One frame of PCM is 6400 bytes; skip lands mid-block.
        val one = PartSkip(1)
        assertNull(one.trimPcm(ByteArray(6000)))
        val block = ByteArray(1000) { (it % 251).toByte() }
        val trimmed = one.trimPcm(block)!!
        assertEquals(600, trimmed.size)
        assertEquals(block[400], trimmed[0])
        assertArrayEquals(block, one.trimPcm(block))
        assertEquals(0, one.trimPcm(ByteArray(0))!!.size)
    }
}
