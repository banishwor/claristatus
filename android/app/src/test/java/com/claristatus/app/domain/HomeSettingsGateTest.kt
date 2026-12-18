package com.claristatus.app.domain

import com.claristatus.app.ui.components.homeConnection
import com.claristatus.app.ui.components.LinkOrigin
import com.claristatus.app.ui.components.resumesQuickPost
import com.claristatus.app.ui.components.HomeConnection
import com.claristatus.app.ui.components.PostAction
import org.junit.Assert.assertEquals
import com.claristatus.app.ui.components.settingsOpensWithoutEditor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test fun onlyConnectedCanPickOrLogOut() {
        for (state in HomeConnection.values()) {
            assertEquals(state == HomeConnection.CONNECTED, state.canLogout)
            assertEquals(state.canLogout, state.action == PostAction.PICK)
            assertEquals(state.linkLabel != null, state.action == PostAction.LINK)
        }
        assertEquals(HomeConnection.CONNECTED, homeConnection("connected"))
    }

    @Test fun pairingAndRecoveryNeverSkipToPicker() {
        for (phase in listOf(
            "logged-out", "not-started", "pair-code-pending",
            "pair-code-error", "pair-code-expired", "pair-error", "connect-failure", "error"
        )) assertEquals(phase, PostAction.LINK, homeConnection(phase).action)
        assertEquals(HomeConnection.PAIRING, homeConnection("pair-code-pending"))
        assertEquals(HomeConnection.EXPIRED, homeConnection("pair-code-expired"))
    }

    @Test fun unavailableSessionsDoNotOfferPairingOrLogout() {
        for (phase in listOf(
            "checking", "temporary-ban", "client-outdated", "stream-error", "stream-replaced", "unknown"
        )) assertEquals(phase, PostAction.WAIT, homeConnection(phase).action)
    }

    @Test fun resumingNeverStartsPairingOrOpensPicker() {
        for (phase in listOf("starting", "disconnected")) {
            val state = homeConnection(phase)
            assertEquals(HomeConnection.RESUMING, state)
            assertEquals(PostAction.WAIT, state.action)
            assertFalse(state.canStartPairing)
            assertFalse(state.canLogout)
            assertTrue(state.linkLabel == null)
        }
    }

    @Test fun recoveryIsSeparateFromLogoutAndPairing() {
        for (phase in listOf("stream-replaced", "stream-error", "temporary-ban", "client-outdated")) {
            val state = homeConnection(phase)
            assertFalse(state.recoveryHelp.isNullOrBlank())
            assertFalse(state.canLogout)
            assertFalse(state.canStartPairing)
        }
        assertTrue(homeConnection("not-started").canStartPairing)
        assertFalse(homeConnection("pair-code-pending").canStartPairing)
    }

    @Test fun onlyPendingQuickPostResumesPicker() {
        assertTrue(LinkOrigin.QUICK_POST.resumesQuickPost())
        assertFalse(LinkOrigin.SETTINGS.resumesQuickPost())
        assertFalse(null.resumesQuickPost())
    }
}
