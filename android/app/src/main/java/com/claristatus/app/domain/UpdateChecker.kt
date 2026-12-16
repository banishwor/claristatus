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
    fun isNewer(latestTag: String, currentVersionCode: Int): Boolean {
        if (currentVersionCode <= 0 || currentVersionCode == Int.MAX_VALUE) return false
        val release = releaseNumber(latestTag) ?: return false
        // Test builds consumed vc15/16, so r18 ships vc17: offset changes from r-3 to r-1.
        val releaseVersionCode = if (release >= 18) release - 1 else release - 3
        return releaseVersionCode > currentVersionCode
    }
    fun isDraftSegment(seg: String): Boolean = Regex(""""draft"\s*:\s*true""").containsMatchIn(seg)
    fun apkAssetUrl(assetsJson: String): String? =
        Regex(""""browser_download_url"\s*:\s*"([^"]+\.apk)"""").findAll(assetsJson).map{it.groupValues[1]}.toList().singleOrNull()
}
