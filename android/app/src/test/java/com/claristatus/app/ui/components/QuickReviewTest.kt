package com.claristatus.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class QuickReviewTest {
    @Test fun captionOnlyGoesOnFirstPart() {
        val text = "  Loktak 🌅\nEvening  "
        assertEquals("Loktak 🌅\nEvening", captionForPart(text, 0))
        assertEquals("", captionForPart(text, 1))
        assertEquals("", captionForPart(text, 2))
        assertEquals("", captionForPart("  ", 0))
    }
}
