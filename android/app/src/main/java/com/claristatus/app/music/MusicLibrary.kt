package com.claristatus.app.music

import java.io.File
import org.json.JSONObject

internal fun updatedQueries(previous: List<String>, input: String): List<String> {
    val query = input.trim()
    if (query.isEmpty()) return previous
    return (listOf(query) + previous.filterNot { it.equals(query, ignoreCase = true) }).take(8)
}

private val migrationLock = Any()

internal fun validDownloadedFile(file: File): Boolean = file.isFile && file.length() > 0 && when (file.extension) {
    "json" -> runCatching { JSONObject(file.readText()).getString("title").isNotBlank() }.getOrDefault(false)
    "m4a", "webm" -> duration(file) >= 1000
    else -> false
}

/**
 * One-time move of downloaded songs from the evictable cache to filesDir.
 * Blocking file IO: callers must run this off the UI thread. Each file is
 * copied to a .part sibling and validated there before it is renamed over
 * the destination, so an interrupted copy never publishes a partial file
 * and the next open can retry from the untouched cache copy. A destination
 * that already validates (including one left by a newer download) is kept;
 * an invalid destination from the old direct copy is replaced.
 */
internal fun migrateDownloadedSongs(cacheDir: File, filesDir: File,
        validate: (File) -> Boolean = ::validDownloadedFile): File = synchronized(migrationLock) {
    val destDir = File(filesDir, "youtube-music").apply { mkdirs() }
    File(cacheDir, "youtube-music").listFiles().orEmpty()
        .filter { it.isFile && !it.name.endsWith(".part") && ".part." !in it.name }
        .forEach { source ->
            val dest = File(destDir, source.name)
            if (validate(dest) || !validate(source)) return@forEach
            // Keep the real extension last so validation sees the file type;
            // the .part infix keeps it invisible to cachedAudio/savedTracks.
            val tmp = File(destDir, dest.nameWithoutExtension + ".part." + dest.extension)
            runCatching {
                tmp.delete()
                source.inputStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
                check(tmp.length() == source.length() && validate(tmp)) { "Bad migration copy" }
                if (dest.exists()) check(dest.delete()) { "Could not replace partial download" }
                check(tmp.renameTo(dest)) { "Could not publish migrated download" }
            }.onFailure { tmp.delete() }
        }
    destDir
}

internal fun cachedAudio(dir: File, id: String, validate: (File) -> Boolean): File? {
    require(idPattern.matches(id))
    return listOf("m4a", "webm").asSequence().map { File(dir, "$id.$it") }
        .firstOrNull { it.isFile && it.length() > 0 && validate(it) }
}

// Store display metadata alongside the evictable audio. Never persist stream URLs.
internal fun rememberTrack(dir: File, track: Track) {
    if (!idPattern.matches(track.id)) return
    runCatching {
        File(dir, track.id + ".json").writeText(JSONObject().put("title",track.title)
            .put("artist",track.artist).put("art",track.art).toString())
    }
}

internal fun savedTracks(dir: File): List<Track> = dir.listFiles().orEmpty()
    .filter { it.extension == "json" && idPattern.matches(it.nameWithoutExtension) }
    .sortedByDescending { it.lastModified() }.mapNotNull { file ->
        runCatching {
            val id = file.nameWithoutExtension
            if (cachedAudio(dir, id) { duration(it) >= 1000 } == null) return@runCatching null
            val data = JSONObject(file.readText())
            Track(id, data.getString("title"), data.optString("artist"), data.optString("art"))
        }.getOrNull()
    }
