// SPDX-License-Identifier: GPL-3.0-only
// Anonymous WEB_REMIX song search and bounded media ranges follow Esei e957dc9.
package com.claristatus.app.music

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal const val AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36"
internal val client = OkHttpClient.Builder().callTimeout(35, TimeUnit.SECONDS).build()
internal open class MusicError(message: String) : IOException(message)
internal class Refusal(val code: Int) : MusicError("Audio HTTP $code")
internal class RestrictedTrack(message: String) : MusicError(message)
internal data class Track(val id: String, val title: String, val artist: String, val art: String = "")
internal val idPattern = Regex("[A-Za-z0-9_-]{11}")
private const val version = "1.20250101.01.00"
private const val limit = 96L * 1024 * 1024
private val downloads = Mutex()

internal fun parseTracks(root: JSONObject): List<Track> {
    val tabs = root.optJSONObject("contents")?.optJSONObject("tabbedSearchResultsRenderer")?.optJSONArray("tabs")
        ?: throw MusicError("Unexpected search response")
    val tracks = mutableListOf<Track>()
    for (t in 0 until tabs.length()) {
        val sections = tabs.optJSONObject(t)?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents") ?: continue
        for (i in 0 until sections.length()) {
            val rows = sections.optJSONObject(i)?.optJSONObject("musicShelfRenderer")?.optJSONArray("contents") ?: continue
            for (j in 0 until rows.length()) {
                val row = rows.optJSONObject(j)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                trackFromRow(row)?.let { tracks.add(it) }
            }
        }
    }
    return tracks.distinctBy { it.id }
}

internal suspend fun searchSongs(query: String, trending: Boolean = false): List<Track> {
    val identity = JSONObject().put("clientName", "WEB_REMIX").put("clientVersion", version)
        .put("hl", "en").put("gl", "IN")
    val body = JSONObject().put("context", JSONObject().put("client", identity))
        .put("query", query.trim()).put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
    if (trending) {
        body.remove("query")
        body.remove("params")
        body.put("browseId", "FEmusic_charts")
    }
    val endpoint = if (trending) "browse" else "search"
    val request = Request.Builder().url("https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
        .header("X-YouTube-Client-Name", "67").header("X-YouTube-Client-Version", version)
        .header("User-Agent", AGENT).post(body.toString().toRequestBody("application/json".toMediaType())).build()
    val call = client.newCall(request)
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(e))
            }
            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching { response.use {
                                if (!it.isSuccessful) throw MusicError("Search HTTP ${it.code}")
                    val root = JSONObject(it.body?.string().orEmpty())
                    Visitor.observe(root.optJSONObject("responseContext")?.optString("visitorData"))
        if (trending) chartTracks(root) else parseTracks(root)
                } })
            }
        })
    }
}

internal fun Throwable.safeReason() = if (this is MusicError) message.orEmpty() else javaClass.simpleName

internal data class SongWindowMs(val duration: Long, val video: Long) {
    // Keep at least one second of music, even if the video is longer than the track.
    val lastStart get() = (duration - 1000).coerceAtLeast(0)
    fun length(start: Long) = minOf(video, duration - start.coerceIn(0, lastStart))
}

internal suspend fun fetchSong(dir: File, id: String, validate: (File) -> Boolean,
    resolve: suspend (String, String) -> Source = StreamResolver::resolveForDownload,
    download: suspend (Source, File, (Long, Long) -> Unit) -> Unit = ::transfer,
    progress: (Long, Long) -> Unit): File = downloads.withLock {
    require(idPattern.matches(id))
    dir.mkdirs()
    for (ext in listOf("m4a", "webm")) {
        val f = File(dir, "$id.$ext")
        if (f.exists() && validate(f)) return@withLock f
        f.delete()
    }
    val temp = File(dir, "$id.part")
    val failures = mutableListOf<String>()
    for (route in listOf("Opus", "AAC")) {
        currentCoroutineContext().ensureActive()
        try {
            progress(0, 0)
            // Esei Downloader.fetch renews once on a refused range. Restart in a
            // fresh file instead of splicing potentially different audio renditions.
            var source = resolve(route, id)
            try {
                download(source, temp, progress)
            } catch (refused: Refusal) {
                currentCoroutineContext().ensureActive()
                InnerTubeXResolver.onRefused(source.url)
                if (temp.exists() && !temp.delete()) throw MusicError("Cannot reset partial audio")
                progress(0, 0)
                source = resolve(route, id)
                download(source, temp, progress)
            }
            currentCoroutineContext().ensureActive()
            if (!validate(temp)) throw MusicError("Unreadable audio")
            val file = File(dir, "$id.${source.ext}")
            if (!temp.renameTo(file)) throw MusicError("Could not save audio")
            return@withLock file
        } catch (e: CancellationException) {
            throw e
        } catch (e: RestrictedTrack) {
            throw e
        } catch (e: LinkageError) {
            failures += "$route ${e.safeReason()}"
        } catch (e: Exception) {
            failures += "$route ${e.safeReason()}"
        } finally { temp.delete() }
    }
    throw MusicError(failures.joinToString(" · "))
}

private suspend fun transfer(source: Source, temp: File, progress: (Long, Long) -> Unit) {
    val url = source.url.toHttpUrl()
    if (!url.isHttps || !url.host.endsWith(".googlevideo.com")) throw MusicError("Unexpected media host")
    var done = 0L
    var total = 0L
    val buf = ByteArray(65536)
    temp.outputStream().use { out ->
        do {
            currentCoroutineContext().ensureActive()
            val end = minOf(done + PlayerClient.rangeBytesFor(source.url).coerceAtMost(1048576L) - 1, if (total > 0) total - 1 else limit - 1)
            val req = Request.Builder().url(url).header("User-Agent", AGENT)
            source.headers.forEach { (key, value) -> req.header(key, value) }
            req.header("Range", "bytes=$done-$end").header("Accept-Encoding", "identity")
            client.newCall(req.build()).execute().use { response ->
                val body = response.body ?: throw MusicError("Empty audio")
                if (response.isSuccessful && body.contentType()?.type != "audio")
                    throw MusicError("Unexpected media type")
                val expected = when (response.code) {
                    206 -> {
                        val range = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matchEntire(response.header("Content-Range").orEmpty())
                            ?.groupValues ?: throw MusicError("Missing range")
                        val size = range[3].toLong()
                        val last = range[2].toLong()
                        if (range[1].toLong() != done || last !in done..end || last >= size ||
                            (total != 0L && total != size)) throw MusicError("Incorrect media range")
                        total = size
                        last + 1
                    }
                    200 -> {
                        if (done != 0L) throw MusicError("Server ignored range")
                        total = body.contentLength()
                        total
                    }
                    403, 404, 410 -> throw Refusal(response.code)
                    else -> throw MusicError("Audio HTTP ${response.code}")
                }
                if (total !in 1..limit) throw MusicError("Unknown length or larger than 96 MB")
                val input = body.byteStream()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buf)
                    if (count < 0) break
                    done += count
                    if (done > expected) throw MusicError("Incorrect audio size")
                    out.write(buf, 0, count)
                    progress(done, total)
                }
                if (done != expected) throw MusicError("Incomplete audio")
            }
        } while (done < total)
    }
}

private fun trackFromRow(row: JSONObject): Track? {
    val id = row.optJSONObject("playlistItemData")?.optString("videoId") ?: return null
    fun column(n: Int) = row.optJSONArray("flexColumns")?.optJSONObject(n)
        ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")
        ?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
    if (idPattern.matches(id) && column(0).isNotBlank()) return Track(id, column(0), column(1),
        row.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")?.let { it.optJSONObject(it.length()-1)?.optString("url") }.orEmpty())
    return null
}

// Only display ranked songs supplied by the charts service. Never substitute search history.
internal fun chartTracks(root: JSONObject): List<Track> {
    val tracks = mutableListOf<Track>()
    fun visit(node: Any?, depth: Int) {
        if (depth > 24 || tracks.size >= 40) return
        when (node) {
            is JSONObject -> {
                val row = node.optJSONObject("musicResponsiveListItemRenderer")
                if (row != null) trackFromRow(row)?.let { tracks.add(it) }
                else node.keys().forEach { visit(node.opt(it), depth + 1) }
            }
            is org.json.JSONArray -> for (i in 0 until node.length()) visit(node.opt(i), depth + 1)
        }
    }
    visit(root.optJSONObject("contents"), 0)
    return tracks.distinctBy { it.id }
}
