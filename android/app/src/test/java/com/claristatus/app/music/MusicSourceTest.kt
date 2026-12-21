package com.claristatus.app.music

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MusicSourceTest {
    @get:Rule val temp = TemporaryFolder()
    private val id = "0123456789a"
    private val source = Source("unused", emptyMap(), "m4a")

    @Test fun waveformMovesByOneWindowAndClampsBothEdges() {
        assertEquals(30_000L, startAfterDrag(10_000, -160f, 400, 20_000, 90_000))
        assertEquals(0L, startAfterDrag(10_000, 160f, 400, 20_000, 90_000))
        assertEquals(90_000L, startAfterDrag(88_000, -160f, 400, 20_000, 90_000))
        assertEquals(0L, startAfterDrag(0, -100f, 400, 10_000, 0))
    }

    @Test fun recentSearchesAreBoundedAndDeduplicated() {
        val recent = (1..10).fold(emptyList<String>()) { list,n -> updatedQueries(list,"Song $n") }
        assertEquals(8, recent.size)
        val moved = updatedQueries(recent, " song 5 ")
        assertEquals("song 5",moved.first())
        assertEquals(1,moved.count { it.equals("song 5",true) })
        assertEquals(moved,updatedQueries(moved,"   "))
    }

    @Test fun existingAudioIgnoresPartialAndInvalidFiles() {
        File(temp.root,"$id.part").writeText("ok")
        File(temp.root,"$id.m4a").writeText("bad")
        assertNull(cachedAudio(temp.root,id) { it.readText() == "ok" })
        val opus = File(temp.root,"$id.webm").apply { writeText("ok") }
        assertEquals(opus,cachedAudio(temp.root,id) { it.readText() == "ok" })
        opus.delete()
        assertNull(cachedAudio(temp.root,id) { it.readText() == "ok" })
    }

    @Test fun migrationValidatesTempAndReplacesPartialDestination() {
        val cache = File(temp.root, "cache/youtube-music").apply { mkdirs() }
        val files = File(temp.root, "files")
        File(cache, "$id.m4a").writeText("complete audio")
        File(cache, "$id.json").writeText("complete metadata")
        File(cache, "bad.m4a").writeText("truncated")
        val dest = File(files, "youtube-music").apply { mkdirs() }
        File(dest, "$id.m4a").writeText("partial") // left by the old direct copy
        File(dest, "$id.part.m4a").writeText("stale temp")
        migrateDownloadedSongs(File(temp.root, "cache"), files) {
            it.isFile && it.readText().startsWith("complete") }
        assertEquals("complete audio", File(dest, "$id.m4a").readText())
        assertEquals("complete metadata", File(dest, "$id.json").readText())
        assertFalse(File(dest, "bad.m4a").exists()) // invalid source never publishes
        assertTrue(dest.listFiles()!!.none { ".part." in it.name })
        assertTrue(File(cache, "$id.m4a").exists()) // cache copy untouched for retry
    }

    @Test fun selectionStopsAtVideoOrSongEnd() {
        val window = SongWindowMs(90_000, 30_000)
        assertEquals(30_000L, window.length(12_345))
        assertEquals(1_000L, window.length(window.lastStart))
        assertEquals(5_000L, SongWindowMs(10_000, 60_000).length(5_000))
    }

    @Test fun fallbackThenCacheHit() = runBlocking {
        val routes = mutableListOf<String>()
        suspend fun request() = fetchSong(temp.root, id, { it.readText() == "complete" },
            resolve = { route, _ -> routes += route; source },
            download = { _, file, progress ->
                if (routes.size == 1) {
                    file.writeText("partial")
                    throw MusicError("Audio HTTP 403")
                }
                assertFalse(file.exists())
                file.writeText("complete")
                progress(8, 8)
            }) { _, _ -> }
        assertEquals("complete", request().readText())
        assertEquals(File(temp.root, "$id.m4a"), request())
        assertEquals(listOf("Opus", "AAC"), routes)
    }

    @Test fun failedValidationDoesNotPublish() = runBlocking {
        val failure = runCatching {
            fetchSong(temp.root, id, { false }, { _, _ -> source },
                { _, file, _ -> file.writeText("bad") }) { _, _ -> }
        }.exceptionOrNull()
        assertTrue(failure is MusicError)
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun cancellationDoesNotRetry() = runBlocking {
        var attempts = 0
        val failure = runCatching {
            fetchSong(temp.root, id, { true }, { _, _ -> source },
                { _, file, _ ->
                    attempts++
                    file.writeText("partial")
                    throw CancellationException()
                }) { _, _ -> }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(1, attempts)
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun rejectPathBeforeResolution() = runBlocking {
        val result = runCatching { fetchSong(temp.root, "../bad", { true }) { _, _ -> } }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun refusalRestartsWithFreshBytesOnly() = runBlocking {
        val routes = mutableListOf<String>()
        val result = fetchSong(temp.root, id, { it.readText() == "new audio" },
            resolve = { format, _ ->
                routes += format
                source.copy(url = "candidate-${routes.size}", ext = "webm")
            },
            download = { current, file, _ ->
                if (current.url == "candidate-1") {
                    file.writeText("old partial")
                    throw Refusal(403)
                }
                assertFalse(file.exists())
                file.writeText("new audio")
            }) { _, _ -> }
        assertEquals(listOf("Opus", "Opus"), routes)
        assertEquals("webm", result.extension)
        assertEquals("new audio", result.readText())
    }

    @Test fun repeatedRefusalStopsAfterOneRenewalPerFormat() = runBlocking {
        val attempts = mutableListOf<String>()
        val failure = runCatching {
            fetchSong(temp.root, id, { false }, { format, _ -> attempts += format; source },
                { _, file, _ -> file.writeText("truncated"); throw Refusal(410) }) { _, _ -> }
        }.exceptionOrNull()
        assertTrue(failure is MusicError)
        assertEquals(listOf("Opus", "Opus", "AAC", "AAC"), attempts)
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun permanentRestrictionsStopImmediately() = runBlocking {
        var attempts = 0
        val failure = runCatching {
            fetchSong(temp.root, id, { false }, { _, _ ->
                attempts++
                throw RestrictedTrack("Private")
            }) { _, _ -> }
        }.exceptionOrNull()
        assertTrue(failure is RestrictedTrack)
        assertEquals(1, attempts)
    }
}
