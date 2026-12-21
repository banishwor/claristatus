package com.claristatus.app.music

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import androidx.lifecycle.compose.LifecycleEventEffect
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

internal data class LocalTrack(val uri: Uri, val title: String, val artist: String, val ms: Long)

internal fun localTracks(context: android.content.Context): List<LocalTrack> {
    val out = ArrayList<LocalTrack>()
    val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION)
    context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection,
        "${MediaStore.Audio.Media.DURATION} > 0", null,
        "${MediaStore.Audio.Media.DATE_ADDED} DESC")?.use { c ->
        val id = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val title = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val dur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        while (c.moveToNext()) out.add(LocalTrack(
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(id)),
            c.getString(title)?.takeIf { it.isNotBlank() } ?: "Untitled",
            c.getString(artist)?.takeIf { it != MediaStore.UNKNOWN_STRING } ?: "",
            c.getLong(dur)))
    }
    return out
}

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
    val dir = remember { File(context.filesDir,"youtube-music") }
    // Downloaded songs used to live in cacheDir; move them on IO (temp copy,
    // validated before publish) and let saved/suggestions/download await it
    // instead of copying on the UI thread during composition.
    val migration = remember { scope.async(Dispatchers.IO) {
        runCatching { migrateDownloadedSongs(context.cacheDir, context.filesDir) }.getOrDefault(dir) } }
    val prefs = remember { context.getSharedPreferences("music_search", android.content.Context.MODE_PRIVATE) }
    var recent by remember { mutableStateOf(runCatching {
        val array = JSONArray(prefs.getString("queries","[]") ?: "[]")
        List(array.length()) { array.getString(it) }
    }.getOrDefault(emptyList())) }
    var saved by remember { mutableStateOf(emptyList<Track>()) }
    var listening by remember { mutableStateOf<Track?>(null) }
    var loading by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableIntStateOf(0) } // Search | Downloaded | Local
    var searching by remember { mutableStateOf(false) }
    var suggested by remember { mutableStateOf(false) }
    var local by remember { mutableStateOf<List<LocalTrack>?>(null) }
    var localPlaying by remember { mutableStateOf<Uri?>(null) }
    var localTimer by remember { mutableStateOf<Job?>(null) }
    val localPlayer = remember { MediaPlayer() }
    val audioManager = remember { context.getSystemService(AudioManager::class.java) }
    var focusRequest by remember { mutableStateOf<AudioFocusRequest?>(null) }
    fun abandonFocus() {
        focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        focusRequest = null
    }
    fun stopLocal() {
        localTimer?.cancel()
        localTimer = null
        runCatching { localPlayer.stop() }
        runCatching { localPlayer.setVolume(1f, 1f) }
        abandonFocus()
        localPlaying = null
    }
    // Another app taking focus (call, other music) ends the preview; a duckable
    // interruption (notification) just lowers it until focus returns.
    val focusListener = remember {
        AudioManager.OnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> stopLocal()
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                    runCatching { localPlayer.setVolume(0.2f, 0.2f) }
                AudioManager.AUDIOFOCUS_GAIN ->
                    runCatching { localPlayer.setVolume(1f, 1f) }
            }
        }
    }
    // Headphones unplugged / Bluetooth route lost: stop instead of blasting the speaker.
    DisposableEffect(localPlayer) {
        val noisy = object : BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: Intent?) { stopLocal() }
        }
        ContextCompat.registerReceiver(context, noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            runCatching { context.unregisterReceiver(noisy) }
            localTimer?.cancel()
            runCatching { localPlayer.stop() }
            abandonFocus()
            runCatching { localPlayer.release() }
        }
    }
    fun stopPreview() {
        listening = null
        loading = false
        previewError = null
        stopLocal()
    }
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { stopPreview() }
    val audioPermission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    var allowed by remember { mutableStateOf(
        ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED) }
    val askAudio = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(tab, allowed) {
        if (tab == 2 && allowed && local == null)
            local = withContext(Dispatchers.IO) { runCatching { localTracks(context) }.getOrDefault(emptyList()) }
    }
    // Suggested songs on first open, before any typing.
    LaunchedEffect(Unit) {
        if (ready != null) return@LaunchedEffect
        searching = true
        try {
            val found = withContext(Dispatchers.IO) { searchSongs("", trending = true) }
            if (query.isEmpty() && results.isEmpty()) { results = found; suggested = found.isNotEmpty() }
            migration.await()
            val cached = withContext(Dispatchers.IO) {
                found.filter { cachedAudio(dir, it.id) { f -> duration(f) >= 1000 } != null }
                    .onEach { rememberTrack(dir, it) }
            }
            saved = (cached + saved).distinctBy { it.id }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* suggestions fail quietly; search still works */ }
        finally { searching = false }
    }
    // Live suggestions: search as the user types, debounced; explicit Search saves the recent query.
    LaunchedEffect(query, tab) {
        val text = query.trim()
        if (tab != 0 || text.length < 2 || busy != null) return@LaunchedEffect
        delay(450)
        searching = true
        try {
            val found = withContext(Dispatchers.IO) { searchSongs(text) }
            if (query.trim() == text) {
                results = found
                migration.await()
                val cached = withContext(Dispatchers.IO) {
                    found.filter { cachedAudio(dir, it.id) { f -> duration(f) >= 1000 } != null }
                        .onEach { rememberTrack(dir, it) }
                }
                saved = (cached + saved).distinctBy { it.id }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* live suggestions fail quietly; explicit Search reports */ }
        finally { searching = false }
    }
    fun useLocal(track: LocalTrack) {
        if (busy != null) return
        stopPreview()
        error = null
        busy = track.title
        scope.launch {
            try {
                ready = withContext(Dispatchers.IO) {
                    val folder = File(context.cacheDir, "local-music").apply { mkdirs() }
                    val ext = context.contentResolver.getType(track.uri)?.substringAfter('/') ?: "audio"
                    val file = File(folder, "local-" + track.uri.toString().hashCode().toUInt().toString(16) + "." + ext)
                    if (!file.isFile || duration(file) < 1000) {
                        file.delete()
                        val tmp = File(folder, file.name + ".part")
                        val input = context.contentResolver.openInputStream(track.uri)
                            ?: throw IllegalStateException("Could not open file")
                        input.use { stream -> tmp.outputStream().use { stream.copyTo(it) } }
                        if (duration(tmp) < 1000 || !tmp.renameTo(file)) { tmp.delete(); throw IllegalStateException("Bad copy") }
                    }
                    val ms = duration(file).takeIf { it >= 1000 } ?: track.ms
                    Ready(Track("local" + track.uri.toString().hashCode().toUInt().toString(16),
                        track.title, track.artist), file, ms)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { error = "Couldn’t load that file. Choose another." }
            finally { busy = null }
        }
    }
    fun previewLocal(track: LocalTrack) {
        if (localPlaying == track.uri) { stopLocal(); return }
        stopPreview()
        runCatching {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(focusListener)
                .setWillPauseWhenDucked(false).build()
            check(audioManager?.requestAudioFocus(request) ==
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { "Audio focus denied" }
            focusRequest = request
            localPlayer.reset()
            localPlayer.setAudioAttributes(attributes)
            localPlayer.setVolume(1f, 1f)
            localPlayer.setDataSource(context, track.uri)
            localPlayer.setOnPreparedListener { if (localPlaying == track.uri) it.start() }
            localPlayer.setOnCompletionListener { localTimer?.cancel(); localTimer = null; abandonFocus(); localPlaying = null }
            localPlayer.setOnErrorListener { _, _, _ -> localTimer?.cancel(); localTimer = null; abandonFocus(); localPlaying = null; true }
            localPlayer.prepareAsync()
            localPlaying = track.uri
        }.onFailure { localTimer?.cancel(); localTimer = null; abandonFocus(); localPlaying = null }
    }
    // Browse files: system picker for one audio file, no storage permission needed.
    val browseFiles = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val track = withContext(Dispatchers.IO) {
                var name: String? = null
                runCatching {
                    context.contentResolver.query(uri,
                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) name = c.getString(0)
                    }
                }
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(context, uri)
                    LocalTrack(uri,
                        reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                            ?.takeIf { it.isNotBlank() }
                            ?: name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                            ?: "Audio file",
                        reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "",
                        reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L)
                } catch (_: Exception) {
                    LocalTrack(uri, name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                        ?: "Audio file", "", 0L)
                } finally { reader.release() }
            }
            useLocal(track)
        }
    }
    LaunchedEffect(ready) {
        if (ready == null) { migration.await(); saved = withContext(Dispatchers.IO) { savedTracks(dir) } }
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
                    migration.await()
                    val cached = withContext(Dispatchers.IO) {
                        found.filter { cachedAudio(dir,it.id) { f -> duration(f) >= 1000 } != null }
                            .onEach { rememberTrack(dir,it) }
                    }
                    saved = (cached + saved).distinctBy { it.id }
                    if (results.isEmpty()) error = "No songs found. Try another title."
                } else {
                    migration.await()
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
                        Text("Music", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = close) { Text(if (busy == null) "Close" else "Cancel") }
                    }
                    Row(Modifier.fillMaxWidth().selectableGroup()) {
                        listOf("Search", "Downloaded", "Local").forEachIndexed { index, label ->
                            val selected = tab == index
                            Column(Modifier.weight(1f)
                                .selectable(selected = selected, role = Role.Tab) { stopPreview(); tab = index }
                                .padding(horizontal = 2.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(label, maxLines = 1, softWrap = false, fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                Spacer(Modifier.height(4.dp))
                                Box(Modifier.height(2.dp).fillMaxWidth(0.6f)
                                    .background(if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent))
                            }
                        }
                    }
                        OutlinedTextField(query, { stopPreview(); suggested = false; query = it.take(160); if (query.trim().length < 2) results = emptyList(); error = null },
                            Modifier.fillMaxWidth(), enabled = busy == null, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { if (tab == 0) request(null) }),
                            label = { Text("Song or artist") }, trailingIcon = {
                                if (tab == 0) TextButton(onClick = { request(null) },
                                    enabled = busy == null && query.isNotBlank()) { Text("Search") }
                            })
                        Text(when (tab) {
                            1 -> "Songs already on this phone. Use reuses them, no download."
                            2 -> "Music on this phone, or browse files to pick one. Play the full preview before using."
                            else -> "Suggested songs first; more appear as you type. Play the full preview; Use saves new songs. Choose music you have permission to use."
                        }, style = MaterialTheme.typography.bodySmall)
                        if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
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
                            val suggestions = if (tab == 0) recent.filter { query.trim().isEmpty() || it.contains(query.trim(),true) } else emptyList()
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
                            if (tab == 0 && suggested && results.isNotEmpty() && query.isEmpty())
                                item { Text("Suggested songs", style = MaterialTheme.typography.titleSmall) }
                            val matches = saved.filter { it.title.contains(query.trim(),true) || it.artist.contains(query.trim(),true) }
                            val rows = when (tab) { 1 -> matches; 2 -> emptyList(); else -> results }
                            if (tab == 1 && matches.isEmpty() && busy == null)
                                item { Text("No downloaded songs yet. Search and Use a song to save it here.") }
                            if (tab == 2) {
                                item {
                                    OutlinedButton(enabled = busy == null,
                                        onClick = { stopPreview(); browseFiles.launch(arrayOf("audio/*")) },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                        Icon(Icons.Default.FolderOpen, null)
                                        Text("Browse files", Modifier.padding(start = 8.dp))
                                    }
                                }
                                if (!allowed) item {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Allow access to the music on this phone to list it here.")
                                        OutlinedButton(onClick = { askAudio.launch(audioPermission) }) { Text("Allow") }
                                    }
                                } else if (local == null) item { Text("Loading phone music…") }
                                else {
                                    val phone = local.orEmpty().filter {
                                        it.title.contains(query.trim(), true) || it.artist.contains(query.trim(), true) }
                                    if (phone.isEmpty()) item { Text("No music on this phone.") }
                                    items(phone, key = { it.uri.toString() }) { track ->
                                        val active = localPlaying == track.uri
                                        Row(Modifier.fillMaxWidth().heightIn(min=68.dp),verticalAlignment=Alignment.CenterVertically) {
                                            Icon(Icons.Default.MusicNote, null)
                                            Column(Modifier.weight(1f).padding(horizontal=8.dp)) {
                                                Text(track.title,maxLines=2,overflow=TextOverflow.Ellipsis)
                                                Text(listOf(time(track.ms), track.artist).filter { it.isNotEmpty() }.joinToString(" · "),
                                                    maxLines=1,overflow=TextOverflow.Ellipsis,
                                                    style=MaterialTheme.typography.bodySmall)
                                            }
                                            IconButton(enabled=busy==null,onClick={ previewLocal(track) }) {
                                                Icon(if (active) Icons.Default.Stop else Icons.Default.PlayArrow,
                                                    if (active) "Stop preview" else "Preview " + track.title)
                                            }
                                            TextButton(enabled=busy==null,onClick={ useLocal(track) },
                                                modifier=Modifier.heightIn(min=48.dp)) { Text("Use") }
                                        }
                                    }
                                }
                            }
                            items(rows, key = { it.id }) { track ->
                                val active = listening?.id == track.id
                                val cached = saved.any { it.id == track.id }
                                Row(Modifier.fillMaxWidth().heightIn(min=68.dp).clickable(enabled=busy==null){ if(active) stopPreview() else { focus.clearFocus(); previewError=null; loading=true; listening=track } },verticalAlignment=Alignment.CenterVertically) {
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
