package com.claristatus.app.domain
import org.junit.Assert.*
import org.junit.Test
class UpdateCheckerTest {
    @Test fun newerOnly() {
        assertTrue(UpdateChecker.isNewer("v1.1.0-combined-20261213-r14", 10))
        assertFalse(UpdateChecker.isNewer("v1.1.0-combined-20261213-r13", 10))
        assertFalse(UpdateChecker.isNewer("junk", 10))
    }
    @Test fun assetUrlFromJson() {
        assertEquals("https://x/claristatus-capcraft-ac83122.apk",
            UpdateChecker.apkAssetUrl("{\"browser_download_url\":\"https://x/claristatus-capcraft-ac83122.apk\"}"))
        assertNull(UpdateChecker.apkAssetUrl("{}"))
        assertEquals("https://x/a.apk", UpdateChecker.apkAssetUrl("{\"browser_download_url\":\"https://x/b.apk\"},{\"browser_download_url\":\"https://x/a.apk\"}"))
    }
}
