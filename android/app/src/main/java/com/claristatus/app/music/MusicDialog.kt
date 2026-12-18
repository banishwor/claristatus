package com.claristatus.app.music

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
import org.json.JSONArray
import java.io.File
import kotlinx.coroutines.*

internal fun duration(file: File): Long {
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
    val focus = LocalFocusManager.current
    val dir = remember { File(context.cacheDir,"youtube-music") }
    val prefs = remember { context.getSharedPreferences("music_search", android.content.Context.MODE_PRIVATE) }
    var recent by remember { mutableStateOf(runCatching {
        val array = JSONArray(prefs.getString("queries","[]") ?: "[]")
        List(array.length()) { array.getString(it) }
    }.getOrDefault(emptyList())) }
    var saved by remember { mutableStateOf(emptyList<Track>()) }
    var listening by remember { mutableStateOf<Track?>(null) }
    var loading by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    fun stopPreview() {
        listening = null
        loading = false
        previewError = null
    }
    LaunchedEffect(ready) {
        if (ready == null) saved = withContext(Dispatchers.IO) { savedTracks(dir) }
    }
    fun request(track: Track?) {
        if (busy != null) return
        val text = query.trim()
        if (track == null && text.isEmpty()) return
        stopPreview()
        focus.clearFocus()
        error = null
        failed = track
        fraction = 0f
        busy = track?.title ?: "Searching…"
        scope.launch {
            try {
                if (track == null) {
                    results = emptyList()
                    val found = withContext(Dispatchers.IO) { searchSongs(text) }
                    results = found
                    recent = updatedQueries(recent,text)
                    prefs.edit().putString("queries",JSONArray(recent).toString()).apply()
                    val cached = withContext(Dispatchers.IO) {
                        found.filter { cachedAudio(dir,it.id) { f -> duration(f) >= 1000 } != null }
                            .onEach { rememberTrack(dir,it) }
                    }
                    saved = (cached + saved).distinctBy { it.id }
                    if (results.isEmpty()) error = "No songs found. Try another title."
                } else {
                    ready = withContext(Dispatchers.IO) {
                        val existing = cachedAudio(dir,track.id) { duration(it) >= 1000 }
                        if (existing != null) {
                            rememberTrack(dir,track)
                            return@withContext Ready(track,existing,duration(existing))
                        }
                        AndroidMusic.install(context.applicationContext)
                        var ms = 0L
                        val file = fetchSong(dir, track.id,
                            { ms = duration(it); ms >= 1000 }) { bytes, total ->
                            fraction = if (total == 0L) 0f else bytes.toFloat() / total
                        }
                        rememberTrack(dir,track)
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
    listening?.let { track ->
        key(track.id) {
            Listen(track,dir,::stopPreview,{ loading = false }) {
                stopPreview()
                previewError = track.id
            }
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
                        OutlinedTextField(query, { stopPreview(); query = it.take(160); error = null; results = emptyList() },
                            Modifier.fillMaxWidth(), enabled = busy == null, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { request(null) }),
                            label = { Text("Song or artist") }, trailingIcon = {
                                TextButton(onClick = { request(null) }, enabled = busy == null && query.isNotBlank()) {
                                    Text("Search")
                                }
                            })
                        Text("Play a 15-second preview. Use saves new songs. Choose music you have permission to use.",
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
                            val suggestions = recent.filter { query.trim().isEmpty() || it.contains(query.trim(),true) }
                            if (results.isEmpty() && busy == null && suggestions.isNotEmpty()) {
                                item {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("Recent searches",Modifier.weight(1f))
                                        TextButton(onClick = {
                                            recent = emptyList()
                                            prefs.edit().remove("queries").apply()
                                        }) { Text("Clear") }
                                    }
                                }
                                items(suggestions.take(5)) { term ->
                                    TextButton(onClick = { query = term; request(null) },
                                        modifier = Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                                        Icon(Icons.Default.History,null)
                                        Text(term,Modifier.weight(1f).padding(start=12.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            val matches = saved.filter { it.title.contains(query.trim(),true) || it.artist.contains(query.trim(),true) }
                            val rows = if (results.isEmpty()) matches else results
                            if (results.isEmpty() && matches.isNotEmpty()) item { Text("Downloaded") }
                            items(rows, key = { it.id }) { track ->
                                val active = listening?.id == track.id
                                val cached = saved.any { it.id == track.id }
                                Row(Modifier.fillMaxWidth().heightIn(min=68.dp),verticalAlignment=Alignment.CenterVertically) {
                                    SongThumb(track)
                                    Column(Modifier.weight(1f).padding(horizontal=8.dp)) {
                                        Text(track.title,maxLines=2,overflow=TextOverflow.Ellipsis)
                                        Text(track.artist, maxLines=1,overflow=TextOverflow.Ellipsis,
                                            style=MaterialTheme.typography.bodySmall)
                                        if (cached) Text("Downloaded",color=MaterialTheme.colorScheme.primary,
                                            style=MaterialTheme.typography.labelSmall)
                                    }
                                    IconButton(enabled=busy==null,onClick={
                                        if (active) stopPreview() else {
                                            focus.clearFocus()
                                            previewError = null
                                            loading = true
                                            listening = track
                                        }
                                    }) {
                                        if (active && loading) CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
                                        else Icon(if (active) Icons.Default.Stop else Icons.Default.PlayArrow,
                                            if (active) "Stop preview" else "Preview " + track.title)
                                    }
                                    TextButton(enabled=busy==null,onClick={ request(track) },modifier=Modifier.heightIn(min=48.dp)) {
                                        Text("Use")
                                    }
                                }
                                if (previewError == track.id) Text("Preview unavailable. Tap play to retry.",
                                    color=MaterialTheme.colorScheme.error)
                            }
                        }
                }
            }
        }
    }
}
