package com.claristatus.app.music

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import kotlinx.coroutines.*

private fun duration(file: File): Long {
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(file.path)
        reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (_: Exception) { 0L } finally { reader.release() }
}

internal data class Ready(val track: Track, val file: File, val ms: Long)
internal fun time(ms: Long) = "%d:%02d.%01d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)

@Composable
internal fun MusicDialog(lengthUs: Long, scene: io.github.artcraftandroid.capcraft.ui.editor.SongScene, close: () -> Unit, initial: Selection? = null, use: (Uri, Selection) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<Track>()) }
    var ready by remember { mutableStateOf(initial?.song) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<Track?>(null) }
    var fraction by remember { mutableFloatStateOf(0f) }
    fun request(track: Track?) {
        if (busy != null) return
        val text = query.trim()
        if (track == null && text.isEmpty()) return
        error = null
        failed = track
        fraction = 0f
        busy = track?.title ?: "Searching…"
        scope.launch {
            try {
                if (track == null) {
                    results = withContext(Dispatchers.IO) { searchSongs(text) }
                    if (results.isEmpty()) error = "No songs found. Try another title."
                } else {
                    ready = withContext(Dispatchers.IO) {
                        AndroidMusic.install(context.applicationContext)
                        var ms = 0L
                        val file = fetchSong(File(context.cacheDir, "youtube-music"), track.id,
                            { ms = duration(it); ms >= 1000 }) { bytes, total ->
                            fraction = if (total == 0L) 0f else bytes.toFloat() / total
                        }
                        Ready(track, file, ms)
                    }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: LinkageError) { error = "Music service unavailable on this device. Choose a phone file." }
            catch (e: Exception) {
                error = when {
                    e is RestrictedTrack -> e.safeReason()
                    "HTTP 403" in e.safeReason() -> "YouTube refused the audio download (HTTP 403). Try another song or choose a phone file."
                    else -> "Couldn’t load music. " + e.safeReason()
                }
            }
            finally { busy = null }
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        MaterialTheme(colorScheme = darkColorScheme(primary = androidx.compose.ui.graphics.Color(0xff00d8ed))) {
            Surface(Modifier.fillMaxSize()) {
                val song = ready
                if (song != null) {
                    SongStudio(song, lengthUs, scene, initial?.takeIf { it.song == song }, close, { ready = null }, use)
                } else Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row {
                        Text("YouTube Music", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = close) { Text(if (busy == null) "Close" else "Cancel") }
                    }
                        OutlinedTextField(query, { query = it; error = null; results = emptyList() },
                            Modifier.fillMaxWidth(), enabled = busy == null, singleLine = true,
                            label = { Text("Song or artist") }, trailingIcon = {
                                TextButton(onClick = { request(null) }, enabled = busy == null && query.isNotBlank()) {
                                    Text("Search")
                                }
                            })
                        Text("Choose music you have permission to use. Tapping a result downloads it to this device.",
                            style = MaterialTheme.typography.bodySmall)
                        if (busy != null) {
                            Text(busy.orEmpty())
                            if (fraction > 0f) {
                                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                                Text("Downloading · ${(100 * fraction).toInt()}%")
                            } else LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        error?.let {
                            Text(it, color = MaterialTheme.colorScheme.error)
                            OutlinedButton(onClick = { request(failed) }) { Text("Retry") }
                        }
                        LazyColumn(Modifier.weight(1f)) {
                            items(results, key = { it.id }) { track ->
                                TextButton(onClick = { request(track) }, enabled = busy == null,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                                    SongThumb(track)
                                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                        Text(track.title, color = androidx.compose.ui.graphics.Color.White, maxLines = 2)
                                        Text(track.artist, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                    Text("↓")
                                }
                            }
                        }
                }
            }
        }
    }
}
