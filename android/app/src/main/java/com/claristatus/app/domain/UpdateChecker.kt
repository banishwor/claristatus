package com.claristatus.app.domain

/** In-app update: check GitHub releases, prompt, never silent-install. */
object UpdateChecker {
    private val tagRegex = Regex("""^v[\d.]+-combined-\d{8}-r([1-9]\d{0,5})$""")
    fun isValidTag(tag: String): Boolean = releaseNumber(tag) != null
    fun releaseNumber(tag: String): Int? =
        tagRegex.matchEntire(tag.trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it >= 4 }
    /** Highest valid rN among non-draft releases; null = unknown, fail closed. */
    fun highestRelease(tagsAndDraft: List<Pair<String, Boolean>>): Int? =
        tagsAndDraft.filter { !it.second }.mapNotNull { releaseNumber(it.first) }.maxOrNull()
    /** Actual APK vc published in release body: `versionCode: 20`. */
    fun publishedVersionCode(segment: String): Int? =
        Regex("""versionCode\s*[:=]\s*(\d{1,6})""").find(segment)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    fun isNewer(latestTag: String, currentVersionCode: Int, publishedVc: Int? = null): Boolean {
        if (currentVersionCode <= 0 || currentVersionCode == Int.MAX_VALUE) return false
        val release = releaseNumber(latestTag) ?: return false
        if (publishedVc != null) return publishedVc > currentVersionCode
        // Legacy fallback only: r18 vc17, r19 vc20 (vc18/19 test builds).
        val releaseVersionCode = when { release >= 19 -> release + 1; release >= 18 -> release - 1; else -> release - 3 }
        return releaseVersionCode > currentVersionCode
    }
    fun isDraftSegment(seg: String): Boolean = Regex(""""draft"\s*:\s*true""").containsMatchIn(seg)
    fun apkAssetUrl(assetsJson: String): String? =
        Regex(""""browser_download_url"\s*:\s*"([^"]+\.apk)"""").findAll(assetsJson).map{it.groupValues[1]}.toList().singleOrNull()
}
