package com.claristatus.app.domain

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
}
