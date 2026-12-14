package com.claristatus.app.domain

import com.claristatus.app.ui.components.phaseNeedsLink
import com.claristatus.app.ui.components.settingsOpensWithoutEditor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lucy finding on PR #70: the status chip and the Quick Post Link
 * path select Settings (tab 2), but Settings rendered only after
 * the editor engine started, so on editor loading/failure nothing
 * opened. Settings must open independent of editor state; once the
 * engine is ready the library Settings tab renders as before.
 */
class HomeSettingsGateTest {
    @Test fun settingsOpensWhileEditorLoadingOrFailed() {
        // editorSucceeded = false covers both loading (ready == null)
        // and failure (ready is a failure Result).
        assertTrue(settingsOpensWithoutEditor(tab = 2, editorSucceeded = false))
    }

    @Test fun readyEditorUsesLibrarySettingsTab() {
        assertFalse(settingsOpensWithoutEditor(tab = 2, editorSucceeded = true))
    }

    @Test fun otherTabsNeverOpenFallbackSettings() {
        assertFalse(settingsOpensWithoutEditor(tab = 0, editorSucceeded = false))
        assertFalse(settingsOpensWithoutEditor(tab = 1, editorSucceeded = false))
        assertFalse(settingsOpensWithoutEditor(tab = 0, editorSucceeded = true))
    }

    @Test fun unlinkedPhasesRouteQuickPostToLink() {
        for (phase in listOf(
            "logged-out", "pair-code-error", "pair-code-expired",
            "pair-error", "error"
        )) {
            assertTrue(phase, phaseNeedsLink(phase))
        }
    }

    @Test fun linkedOrTransientPhasesDoNotForceLink() {
        for (phase in listOf(
            "connected", "checking", "starting", "disconnected",
            "pair-code-pending", "not-started"
        )) {
            assertFalse(phase, phaseNeedsLink(phase))
        }
    }
}
