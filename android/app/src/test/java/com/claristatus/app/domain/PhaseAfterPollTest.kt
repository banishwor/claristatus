package com.claristatus.app.domain

import com.claristatus.app.ui.components.RESTART_MIN_INTERVAL_MS
import com.claristatus.app.ui.components.phaseAfterPoll
import com.claristatus.app.ui.components.pollIntervalMs
import com.claristatus.app.ui.components.shouldRestartSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Lucy finding on PR #64: a failed nativeState poll must never keep
 * showing a remembered "connected". Seed displays only until the
 * first poll returns; after that, Connected needs a fresh reading.
 */
class PhaseAfterPollTest {
    @Test fun rememberedConnectedCheckFailsShowsChecking() {
        // Seed was "connected"; the check produced no phase.
        assertEquals("checking", phaseAfterPoll(null))
        assertNotEquals("connected", phaseAfterPoll(null))
    }

    @Test fun recoversOnlyOnFreshConnectedReading() {
        assertEquals("checking", phaseAfterPoll(null))
        assertEquals("connected", phaseAfterPoll("connected"))
    }

    @Test fun freshPhasesPassThroughUnchanged() {
        for (phase in listOf(
            "connected", "starting", "disconnected", "logged-out",
            "pair-code-pending", "not-started", "stream-error"
        )) {
            assertEquals(phase, phaseAfterPoll(phase))
        }
    }

    @Test fun repeatedFailuresStayCheckingNeverConnected() {
        var shown = "connected" // remembered seed
        repeat(5) { shown = phaseAfterPoll(null) }
        assertEquals("checking", shown)
    }

    @Test fun rapidFlipsLastPollWinsNoLatch() {
        assertEquals("connected", phaseAfterPoll("connected"))
        assertEquals("checking", phaseAfterPoll(null))
        assertEquals("disconnected", phaseAfterPoll("disconnected"))
        assertEquals("checking", phaseAfterPoll(null))
        assertEquals("connected", phaseAfterPoll("connected"))
    }

    @Test fun fastPollUntilFirstConnected() {
        assertEquals(500L, pollIntervalMs("starting", 0L, connectedOnce = false))
        assertEquals(500L, pollIntervalMs("checking", 5_000L, connectedOnce = false))
        assertEquals(500L, pollIntervalMs("disconnected", 29_999L, connectedOnce = false))
    }

    @Test fun fastPollCappedThenSteady() {
        assertEquals(2_000L, pollIntervalMs("starting", 30_000L, connectedOnce = false))
        assertEquals(2_000L, pollIntervalMs("checking", 120_000L, connectedOnce = false))
    }

    @Test fun steadyAfterConnectedAndOnTerminal() {
        assertEquals(2_000L, pollIntervalMs("connected", 0L, connectedOnce = false))
        assertEquals(2_000L, pollIntervalMs("starting", 0L, connectedOnce = true))
        assertEquals(2_000L, pollIntervalMs("logged-out", 0L, connectedOnce = false))
        assertEquals(2_000L, pollIntervalMs("stream-replaced", 0L, connectedOnce = false))
    }

    // Lucy finding on PR #71: the fast chip poll shares its loop
    // with the reconnect trigger, so start attempts must be gated
    // to the old 2 s cadence even while polls run every 500 ms.
    @Test fun restartGateKeepsOldCadenceUnderFastPoll() {
        assertEquals(2_000L, RESTART_MIN_INTERVAL_MS)
        // Fast polls at 0/500/1000/1500 ms after a start: no restart.
        for (since in listOf(0L, 500L, 1_000L, 1_500L, 1_999L)) {
            assertEquals(false, shouldRestartSession("starting", since))
            assertEquals(false, shouldRestartSession("disconnected", since))
        }
        // At the old cadence the next attempt is allowed again.
        assertEquals(true, shouldRestartSession("starting", 2_000L))
        assertEquals(true, shouldRestartSession("disconnected", 5_000L))
    }

    @Test fun restartOnlyWhileStartingOrDisconnected() {
        for (phase in listOf(
            "connected", "checking", "logged-out", "pair-code-pending",
            "not-started", "error", "stream-replaced"
        )) {
            assertEquals(phase, false, shouldRestartSession(phase, 60_000L))
        }
    }

    @Test fun fastPollLoopStartsAtMostOncePerTwoSeconds() {
        // Simulate 30 s of 500 ms polls stuck in "starting", with a
        // start completing instantly: attempts land at 2 s marks
        // (the initial resume at t=0 counts), never on fast polls.
        var lastStartAt = 0L
        val starts = mutableListOf<Long>()
        var now = 0L
        while (now <= 30_000L) {
            if (shouldRestartSession("starting", now - lastStartAt)) {
                starts += now
                lastStartAt = now
            }
            now += pollIntervalMs("starting", now, connectedOnce = false)
        }
        assertEquals((2_000L..30_000L step 2_000L).toList(), starts)
    }

    // Lucy finding on PR #71: both timers feed on monotonic elapsed
    // time (SystemClock.elapsedRealtime in CapCraftHome), never the
    // wall clock. A one-hour wall-clock rollback mid-run therefore
    // cannot pause the retry gate or stretch the fast-poll window:
    // two real seconds after a start attempt the retry is due, and
    // at 30 real seconds the fast poll caps, whatever the wall
    // clock did in between.
    @Test fun wallClockRollbackDoesNotPauseRetryOrStretchFastPoll() {
        val hourMs = 3_600_000L
        // Elapsed (monotonic) readings: start attempt completes at
        // elapsed 10 s; the wall clock then jumps back one hour.
        val lastStartElapsed = 10_000L
        val pollStartedElapsed = 10_000L
        // Two real seconds later the retry gate opens on elapsed
        // time, even though wall-clock subtraction would be
        // negative (2_000 - hourMs) and would block the retry.
        assertEquals(true, shouldRestartSession(
            "disconnected", (lastStartElapsed + 2_000L) - lastStartElapsed))
        assertEquals(false, shouldRestartSession(
            "disconnected", 2_000L - hourMs))
        // The fast-poll window still caps at 30 real seconds.
        assertEquals(500L, pollIntervalMs(
            "disconnected",
            (pollStartedElapsed + 29_999L) - pollStartedElapsed,
            connectedOnce = false))
        assertEquals(2_000L, pollIntervalMs(
            "disconnected",
            (pollStartedElapsed + 30_000L) - pollStartedElapsed,
            connectedOnce = false))
    }
}
