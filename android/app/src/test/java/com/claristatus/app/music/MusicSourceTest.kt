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
        assertEquals(listOf("InnerTubeX", "NewPipe"), routes)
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
}
