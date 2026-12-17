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

private data class Ready(val track: Track, val file: File, val ms: Long)
private fun time(ms: Long) = "%d:%02d.%01d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)

@Composable
internal fun MusicDialog(lengthUs: Long, close: () -> Unit, use: (Uri, Long, String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<Track>()) }
    var ready by remember { mutableStateOf<Ready?>(null) }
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
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MaterialTheme(colorScheme = darkColorScheme(primary = androidx.compose.ui.graphics.Color(0xff00d8ed))) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row {
                        Text("YouTube Music", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = close) { Text(if (busy == null) "Close" else "Cancel") }
                    }
                    val song = ready
                    if (song != null) {
                        SongWindow(song, lengthUs, { ready = null }, use)
                    } else {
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
                                    Column(Modifier.weight(1f)) {
                                        Text(track.title)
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
}

@Composable
private fun SongWindow(song: Ready, lengthUs: Long, back: () -> Unit, use: (Uri, Long, String) -> Unit) {
    val context = LocalContext.current
    val window = SongWindowMs(song.ms, lengthUs / 1000)
    val max = window.lastStart
    var start by remember(song, lengthUs) { mutableLongStateOf(0) }
    val length = window.length(start)
    var playing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val uri = Uri.fromFile(song.file)
    val player = remember(song) { ExoPlayer.Builder(context).build() }
    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { playing = playWhenReady }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) player.pause() }
            override fun onPlayerError(failure: PlaybackException) { error = true; player.pause() }
        })
        onDispose { player.release() }
    }
    LifecycleResumeEffect(player) { onPauseOrDispose { player.pause() } }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(song.track.title, style = MaterialTheme.typography.titleLarge)
        Text(song.track.artist)
        Text("Start ${time(start)}   ·   End ${time(start + length)}")
        if (max > 0) {
            Slider(value = start.toFloat(), valueRange = 0f..max.toFloat(), onValueChange = {
                player.pause()
                start = it.toLong().coerceIn(0, max)
            })
            Row {
                for (step in listOf(-100L, 100L)) {
                    OutlinedButton(onClick = { player.pause(); start = (start + step).coerceIn(0, max) },
                        modifier = Modifier.weight(1f)) { Text(if (step < 0) "−0.1 s" else "+0.1 s") }
                }
            }
        }
        if (length < window.video) Text("Music ends before the video. It won’t loop.")
        if (error) Text("Preview failed. Try again or choose another song.")
        OutlinedButton(onClick = {
            if (playing) player.pause() else {
                error = false
                player.setMediaItem(MediaItem.Builder().setUri(uri).setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start)
                        .setEndPositionMs(start + length).build()).build())
                player.prepare()
                player.play()
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (playing) "Pause" else "Preview selection") }
        Button(onClick = {
            player.pause()
            if (song.file.exists()) use(uri, start * 1000, song.track.title) else error = true
        }, enabled = length >= 100, modifier = Modifier.fillMaxWidth()) { Text("Use music") }
        TextButton(onClick = back) { Text("Choose another song") }
    }
}
