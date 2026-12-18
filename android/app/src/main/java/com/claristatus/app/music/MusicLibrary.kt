package com.claristatus.app.music

import java.io.File
import org.json.JSONObject

internal fun updatedQueries(previous: List<String>, input: String): List<String> {
    val query = input.trim()
    if (query.isEmpty()) return previous
    return (listOf(query) + previous.filterNot { it.equals(query, ignoreCase = true) }).take(8)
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
