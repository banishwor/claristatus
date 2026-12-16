package com.claristatus.app.domain

import org.junit.Assert.*
import org.junit.Test

class QuickEditTest {
    @Test fun classicKeepsBothPresetsAndOptionsStayLocal() {
        for (split in listOf(30_000L, 60_000L)) {
            val original = TargetConfigResolver.resolvePreset(split)
            assertSame(original, QuickQuality.CLASSIC.applyTo(original))
            for (quality in QuickQuality.entries.drop(1)) {
                val chosen = quality.applyTo(original)
                assertEquals(quality.mbps * 800_000, chosen.targetBitrateBps // 0.80x request single-go)
                assertEquals(quality.mbps * 1_100_000, chosen.maxBitrateBps)
                assertEquals(original.maxEdge, chosen.maxEdge)
                assertEquals(original.frameRate, chosen.frameRate)
            }
        }
    }

    @Test fun trimBeforeSpeedUsesOutputClockAndExistingTailRule() {
        val edit = QuickEdit(36_000).trim(3000, 33000)
        assertEquals(20_000_000L, edit.copy(speed = 1.5).durationUs)
        assertEquals(450L, edit.copy(speed = 2.0).frames)
        val slow = edit.copy(speed = .5)
        assertEquals(2, statusRanges(slow.frames, 30000).size)
        assertEquals(1, statusRanges(slow.frames, 60000).size)
        assertEquals(1, statusRanges(QuickEdit(31_480).frames, 30000).size)
        assertEquals(2, statusRanges(QuickEdit(31_500).frames, 30000).size)
        assertEquals(900L, QuickEdit(30_001).frames)
        assertEquals(1_000_000L, edit.trim(35999, 36000).durationUs)
        assertEquals(500_000L, QuickEdit(500).trim(480, 490).durationUs)
    }

    @Test fun filterNoneAndZeroIntensitySkipLayer() {
        val original = QuickEdit(5000)
        assertFalse(original.changed)
        assertNull(original.effect)
        assertFalse(original.copy(filter = QuickFilter.WARM, intensity = 0f).changed)
        assertEquals("concat.mono", original.copy(filter = QuickFilter.MONO).effect)
        assertTrue(original.copy(music = "content://sample").changed)
        assertFalse(original.copy(musicVolume = .2f).changed)
    }

    @Test fun textOffsetsStayInsideGuideBand() {
        val moved = QuickEdit(3000, text = "Lake", size = .1f).move(2f, -1f)
        assertEquals(.42f, moved.x, .0001f)
        assertEquals(-.22f, moved.y, .0001f)
        assertTrue(moved.changed)
        val title = safeTitle(moved, 1.88, .20, .51, .52)
        assertEquals(.5, title.scale, .0001)
        assertEquals(-.005, title.x, .0001)
        assertEquals(-.23, title.y, .0001)
    }

    @Test fun latePickAndResetRejectOldResults() {
        val generation = PickGeneration()
        val first = generation.advance()
        val second = generation.advance()
        assertFalse(generation.current(first))
        assertTrue(generation.current(second))
        generation.advance()
        assertFalse(generation.current(second))
    }
}
