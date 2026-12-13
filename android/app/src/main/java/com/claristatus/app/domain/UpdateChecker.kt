package com.claristatus.app.domain

/** In-app update: check GitHub releases, prompt, never silent-install. */
object UpdateChecker {
    fun isNewer(latestTag: String, currentVersionCode: Int): Boolean {
        val m = Regex("""r(\d+)$""").find(latestTag.trim()) ?: return false
        val release = m.groupValues[1].toIntOrNull() ?: return false
        // r13 = versionCode 10, so release n maps to versionCode n-3
        return release - 3 > currentVersionCode
    }
    /** Pick APK from release assets[].browser_download_url; never hardcode name. */
    fun apkAssetUrl(assetsJson: String): String? =
        Regex(""""browser_download_url"\s*:\s*"([^"]+\.apk)"""").findAll(assetsJson).map{it.groupValues[1]}.sorted().firstOrNull()
}
