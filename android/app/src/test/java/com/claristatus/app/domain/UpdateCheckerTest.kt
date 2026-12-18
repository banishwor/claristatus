package com.claristatus.app.domain
import org.junit.Assert.*
import org.junit.Test
class UpdateCheckerTest {
    @Test fun newerOnly() {
        assertTrue(UpdateChecker.isNewer("v1.1.0-combined-20261213-r14", 10))
        assertFalse(UpdateChecker.isNewer("v1.1.0-combined-20261213-r13", 10))
        assertFalse(UpdateChecker.isNewer("junk", 10))
        assertTrue(UpdateChecker.isNewer("v1.1.0-combined-20261216-r18", 16))
        assertFalse(UpdateChecker.isNewer("v1.1.0-combined-20261216-r18", 17))
        assertTrue(UpdateChecker.isNewer("v1.1.0-combined-20261217-r19", 17))
        // Regression: vc19 test build must see r19 vc20 as newer.
        assertTrue(UpdateChecker.isNewer("v1.1.0-combined-20261216-r19", 19))
        assertFalse(UpdateChecker.isNewer("v1.1.0-combined-20261216-r19", 20))
        assertEquals(20, UpdateChecker.publishedVersionCode("notes versionCode: 20"))
        assertTrue(UpdateChecker.isNewer("v1.1.0-combined-20261216-r19", 19, 20))
    }
    @Test fun assetUrlFromJson() {
        assertEquals("https://x/claristatus-capcraft-ac83122.apk",
            UpdateChecker.apkAssetUrl("{\"browser_download_url\":\"https://x/claristatus-capcraft-ac83122.apk\"}"))
        assertNull(UpdateChecker.apkAssetUrl("{}"))
        assertNull(UpdateChecker.apkAssetUrl("{\"browser_download_url\":\"https://x/b.apk\"},{\"browser_download_url\":\"https://x/a.apk\"}"))
    }
    @Test fun adversarial() {
        assertFalse(UpdateChecker.isValidTag("v1.1.0-combined-20261213-r9999999"))
        assertFalse(UpdateChecker.isNewer("v1.1.0-combined-20261213-r14", Int.MAX_VALUE))
        assertFalse(UpdateChecker.isNewer("", 10))
        assertEquals(14, UpdateChecker.highestRelease(listOf("v1.1.0-combined-20261213-r13" to false, "junk" to false, "v1.1.0-combined-20261213-r15" to true, "v1.1.0-combined-20261213-r14" to false)))
        assertNull(UpdateChecker.highestRelease(listOf("junk" to false)))
    }
    @Test fun matrix() {
        assertFalse(UpdateChecker.isValidTag("v1.1.0-combined-20261213-r0"))
        assertFalse(UpdateChecker.isValidTag("v1.1.0-combined-20261213-r3"))
        assertTrue(UpdateChecker.isValidTag("v1.1.0-combined-20261213-r999999"))
        assertFalse(UpdateChecker.isValidTag("v1.1.0-combined-20261213-r1000000"))
        assertFalse(UpdateChecker.isValidTag("xv1.1.0-combined-20261213-r14"))
        assertFalse(UpdateChecker.isValidTag("v1.1.0-combined-20261213-r14x"))
        assertFalse(UpdateChecker.isNewer("v1.1.0-combined-20261213-r14", 0))
        assertFalse(UpdateChecker.isNewer("v1.1.0-combined-20261213-r12", 10))
        assertEquals(14, UpdateChecker.highestRelease(listOf("v1.1.0-combined-20261213-r14" to false, "v1.1.0-combined-20261213-r13" to false)))
        assertNull(UpdateChecker.highestRelease(listOf("v1.1.0-combined-20261213-r14" to true)))
        assertNull(UpdateChecker.highestRelease(emptyList()))
    }
    @Test fun draftForms() {
        assertTrue(UpdateChecker.isDraftSegment("{\"draft\":true}"))
        assertTrue(UpdateChecker.isDraftSegment("{\"draft\": true}"))
        assertFalse(UpdateChecker.isDraftSegment("{\"draft\":false}"))
    }
}
