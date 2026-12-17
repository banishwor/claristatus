package com.claristatus.app.music

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.*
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
    val dir = remember { File(context.cacheDir,"youtube-music") }
    val prefs = remember { context.getSharedPreferences("music_search", android.content.Context.MODE_PRIVATE) }
    var recent by remember { mutableStateOf(runCatching {
        val array = JSONArray(prefs.getString("queries","[]") ?: "[]")
        List(array.length()) { array.getString(it) }
    }.getOrDefault(emptyList())) }
    var saved by remember { mutableStateOf(emptyList<Track>()) }
    var tab by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<Track?>(null) }
    var playing by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var previewFailed by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf<Pair<Track,Uri>?>(null) }
    var history by remember { mutableStateOf(runCatching {
        val rows = JSONArray(prefs.getString("played","[]") ?: "[]")
        List(rows.length()) { i ->
            val a = rows.getJSONArray(i)
            Track(a.getString(0),a.getString(1),a.getString(2),a.getString(3))
        }.filter { idPattern.matches(it.id) }
    }.getOrDefault(emptyList<Track>())) }
    fun rememberQueries(values: List<String>) {
        recent = values
        prefs.edit().putString("queries",JSONArray(values).toString()).apply()
    }
    fun stop() {
        playing = false
        paused = false
        loading = false
        position = 0
    }
    fun preview(track: Track) {
        if (busy != null) return
        if (playing && selected == track) {
            if (loading) stop() else paused = !paused
            return
        }
        stop()
        selected = track
        previewFailed = false
        loading = true
        playing = true
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val title = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                }.getOrNull() ?: "Phone audio"
            }
            if (busy == null) {
                val track = Track("phone-" + java.util.UUID.randomUUID(), title, "On this phone")
                phone = track to uri
                preview(track)
            }
        }
    }
    LaunchedEffect(ready) {
        if (ready == null) saved = withContext(Dispatchers.IO) { savedTracks(dir) }
    }
    val text = query.trim()
    val charts = text.isEmpty() && tab == 1
    LaunchedEffect(text, tab, retry, busy, ready) {
        searching = false
        if (ready != null || busy != null || failed != null) return@LaunchedEffect
        results = emptyList()
        error = null
        if (!charts && text.isEmpty()) return@LaunchedEffect
        searching = true
        try {
            if (!charts) delay(350)
            val found = searchSongs(text,charts)
            ensureActive()
            results = found
            if (found.isEmpty()) error = if (charts) "Charts unavailable. Try searching." else "No songs found."
            else if (!charts) {
                val cached = withContext(Dispatchers.IO) {
                    found.filter { cachedAudio(dir,it.id) { f -> duration(f) >= 1000 } != null }
                        .onEach { rememberTrack(dir,it) }
                }
                saved = (cached + saved).distinctBy { it.id }
                delay(900)
                rememberQueries(updatedQueries(recent,text))
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) {
            error = (if (charts) "Charts unavailable. " else "Search unavailable. ") + e.safeReason()
        } finally { searching = false }
    }
    fun request(track: Track) {
        if (busy != null) return
        stop()
        previewFailed = false
        error = null
        failed = track
        fraction = 0f
        busy = track.title
        val local = phone?.takeIf { it.first == track }?.second
        scope.launch {
            try {
                ready = withContext(Dispatchers.IO) {
                    if (local != null) return@withContext importPhone(context,local,track)
                    val existing = cachedAudio(dir,track.id) { duration(it) >= 1000 }
                    if (existing != null) {
                        rememberTrack(dir,track)
                        return@withContext Ready(track,existing,duration(existing))
                    }
                    AndroidMusic.install(context.applicationContext)
                    val file = fetchSong(dir,track.id,{ duration(it) >= 1000 }) { bytes,total ->
                        fraction = if (total == 0L) 0f else bytes.toFloat()/total
                    }
                    rememberTrack(dir,track)
                    Ready(track,file,duration(file))
                }
                failed = null
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: LinkageError) { error = "Music service unavailable. Choose a phone file." }
            catch (e: Exception) { error = "Couldn’t open this song. " + e.safeReason() }
            finally { busy = null }
        }
    }
    val active = selected
    if (playing && active != null) key(active.id) {
        Listen(active,dir,phone?.takeIf { it.first == active }?.second,paused,::stop,{
            loading = false
            if (idPattern.matches(active.id)) {
                history = (listOf(active) + history.filterNot { it.id == active.id }).take(12)
                val rows = JSONArray()
                history.forEach { rows.put(JSONArray(listOf(it.id,it.title,it.artist,it.art))) }
                prefs.edit().putString("played",rows.toString()).apply()
            }
        },{ position = it },{ stop(); previewFailed = true })
    }
    val mint = Color(0xff75ead8)
    val muted = Color(0xffb3b6bf)
    val card = RoundedCornerShape(16.dp)
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        MaterialTheme(colorScheme = darkColorScheme(primary = mint, surface = Color(0xff191a1e))) {
            Surface(Modifier.fillMaxSize()) {
                val song = ready
                val keyboard = LocalFocusManager.current
                if (song != null) {
                    SongStudio(song,lengthUs,scene,initial?.takeIf { it.song == song },close,{ ready = null },use)
                } else Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 460
                    if (!compact) Row(Modifier.fillMaxWidth().background(Color(0xff0d0e10)).padding(horizontal=10.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        IconButton(onClick=close) { Icon(Icons.Default.Close,"Close music") }
                        Text("Music",Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=18.sp)
                        Text("YouTube Music",color=muted,style=MaterialTheme.typography.labelMedium)
                    }
                    if (busy != null) {
                        Column(Modifier.padding(18.dp).verticalScroll(rememberScrollState())) {
                            Text("Preparing music",fontWeight=FontWeight.Bold)
                            Text(busy.orEmpty(),Modifier.padding(vertical=12.dp),maxLines=2,overflow=TextOverflow.Ellipsis)
                            if (fraction > 0f) LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth())
                            else LinearProgressIndicator(Modifier.fillMaxWidth())
                            TextButton(onClick=close) { Text("Cancel") }
                        }
                        return@Column
                    }
                    fun change(value: String) {
                        query = value.take(160)
                        failed = null
                        error = null
                        if (text != query.trim()) results = emptyList()
                        if (query.isBlank() && tab == 1) retry++
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=6.dp).clip(card)
                        .background(Color(0xff292b31)),verticalAlignment=Alignment.CenterVertically) {
                        if (compact) IconButton(onClick=close) { Icon(Icons.Default.Close,"Close music") }
                        else Icon(Icons.Default.Search,null,Modifier.padding(horizontal=12.dp),tint=muted)
                        androidx.compose.foundation.text.BasicTextField(query,::change,
                            modifier=Modifier.weight(1f).heightIn(min=48.dp),singleLine=true,
                            textStyle=MaterialTheme.typography.bodyLarge.copy(color=Color.White),
                            cursorBrush=androidx.compose.ui.graphics.SolidColor(mint),
                            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
                            keyboardActions=KeyboardActions(onSearch={ keyboard.clearFocus() }),
                            decorationBox={ inner -> Box(contentAlignment=Alignment.CenterStart) {
                                if (query.isEmpty()) Text("Song or artist",color=muted)
                                inner()
                            } })
                        if (query.isNotEmpty()) IconButton(onClick={ change("") }) { Icon(Icons.Default.Close,"Clear search") }
                    }
                    if (text.isEmpty()) BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=12.dp)) {
                        val names = listOf("Recent","Trending","Downloaded","Phone")
                        val wrap = maxWidth.value < 350 * androidx.compose.ui.platform.LocalDensity.current.fontScale
                        Column {
                            names.indices.chunked(if (wrap) 2 else 4).forEach { indices ->
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                    indices.forEach { index ->
                                        val name = names[index]
                                        Box(Modifier.weight(if (wrap) 1f else listOf(1f,1.15f,1.55f,.95f)[index]).heightIn(min=48.dp).clickable {
                                            keyboard.clearFocus()
                                            change("")
                                            tab = index
                                            if (index == 3) {
                                                stop()
                                                picker.launch(arrayOf("audio/*"))
                                            }
                                        },contentAlignment=Alignment.Center) {
                                            Text(name,Modifier.fillMaxWidth().background(if (tab == index) Color.White else Color(0xff292b31),
                                                RoundedCornerShape(11.dp)).padding(horizontal=2.dp,vertical=8.dp),
                                                color=if (tab == index) Color.Black else Color.White,textAlign=androidx.compose.ui.text.style.TextAlign.Center,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val rows = when {
                        text.isNotEmpty() || charts -> results
                        tab == 2 -> saved
                        tab == 3 -> listOfNotNull(phone?.first)
                        else -> history
                    }
                    if (searching && rows.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    LazyColumn(Modifier.weight(1f)) {
                        if (error != null) item {
                            Row(Modifier.padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically) {
                                Text(error.orEmpty(),Modifier.weight(1f),color=MaterialTheme.colorScheme.error)
                                TextButton(onClick={ failed?.let { request(it) } ?: run { retry++ } }) { Text("Retry") }
                            }
                        }
                        if (text.isEmpty() && tab == 0 && recent.isNotEmpty()) item {
                            Row(Modifier.padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically) {
                                Text("Recent searches",Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                                TextButton(onClick={ rememberQueries(emptyList()) }) { Text("Clear all") }
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=14.dp),
                                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                recent.forEach { term ->
                                    Row(Modifier.background(Color(0xff292b31),card),verticalAlignment=Alignment.CenterVertically) {
                                        TextButton(onClick={ change(term) }) { Text(term,maxLines=1) }
                                        IconButton(onClick={ rememberQueries(recent - term) }) {
                                            Icon(Icons.Default.Close,"Remove $term",Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                        if (rows.isEmpty() && !searching && error == null) item {
                            Text(when(tab) {
                                2 -> "Songs you download will appear here."
                                3 -> "Tap Phone to choose an audio file."
                                else -> "Search for a song or artist. Tap a result to hear 15 seconds before adding it."
                            },Modifier.padding(18.dp),color=muted)
                        }
                        if (rows.isNotEmpty()) item {
                            Text(when {
                                text.isNotEmpty() -> "Search results"
                                charts -> "YouTube Music charts · India"
                                tab == 0 -> "Recently played"
                                tab == 2 -> "Downloaded songs"
                                else -> "Phone audio"
                            },Modifier.padding(14.dp),fontWeight=FontWeight.Bold)
                        }
                        items(rows,key={ it.id }) { track ->
                            val chosen = active == track
                            val audible = chosen && playing && !paused
                            Row(Modifier.fillMaxWidth().background(if (chosen) Color(0xff223538) else Color.Transparent)
                                .clickable {
                                    keyboard.clearFocus()
                                    if (text.isNotEmpty()) rememberQueries(updatedQueries(recent,text))
                                    preview(track)
                                }.padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                                SongThumb(track)
                                Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                                    Row(verticalAlignment=Alignment.CenterVertically) {
                                        if (audible && !loading) Equalizer(mint)
                                        Text(track.title,maxLines=1,overflow=TextOverflow.Ellipsis,
                                            color=if (chosen) mint else Color.White,fontWeight=FontWeight.SemiBold)
                                    }
                                    Text(listOfNotNull(track.artist.takeIf { it.isNotBlank() },
                                        "Downloaded".takeIf { saved.any { s -> s.id == track.id } }).joinToString(" · "),
                                        color=muted,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=13.sp)
                                }
                                if (chosen && loading) CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
                                else Icon(if (audible) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    if (audible) "Pause preview" else "Preview " + track.title)
                            }
                        }
                    }
                    if (active != null) {
                        Surface(Modifier.padding(10.dp),shape=card,color=Color(0xff154541)) {
                            Column {
                                Row(Modifier.padding(8.dp),verticalAlignment=Alignment.CenterVertically) {
                                    SongThumb(active)
                                    Column(Modifier.weight(1f).padding(horizontal=8.dp)) {
                                        Text(active.title,Modifier.basicMarquee(),maxLines=1,fontWeight=FontWeight.Bold)
                                        Text(when {
                                            previewFailed -> "Preview failed · Retry"
                                            loading -> "Loading preview…"
                                            else -> "0:"+ (position/1000).toString().padStart(2,'0')+" / 0:15 · Preview"
                                        },fontSize=12.sp,color=mint)
                                    }
                                    IconButton(onClick={ preview(active) }) {
                                        Icon(when {
                                            previewFailed -> Icons.Default.Refresh
                                            loading -> Icons.Default.Close
                                            playing && !paused -> Icons.Default.Pause
                                            else -> Icons.Default.PlayArrow
                                        },"Toggle preview")
                                    }
                                    FilledIconButton(onClick={ keyboard.clearFocus(); request(active) },
                                        colors=IconButtonDefaults.filledIconButtonColors(containerColor=Color.White,contentColor=Color.Black)) {
                                        Icon(Icons.Default.ArrowForward,"Choose song section")
                                    }
                                }
                                LinearProgressIndicator(progress={ (position/15000f).coerceIn(0f,1f) },
                                    modifier=Modifier.fillMaxWidth().height(3.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Equalizer(color: Color) {
    val animation = rememberInfiniteTransition(label="Preview")
    Row(Modifier.padding(end=6.dp),verticalAlignment=Alignment.CenterVertically) {
        repeat(3) { i ->
            val height by animation.animateFloat(4f,16f,infiniteRepeatable(tween(260+i*90),RepeatMode.Reverse),label="Level")
            Box(Modifier.padding(end=2.dp).width(3.dp).height(height.dp).background(color))
        }
    }
}

private suspend fun importPhone(context: android.content.Context, uri: Uri, track: Track): Ready {
    val file = File.createTempFile("audio-", ".audio", context.cacheDir)
    try {
        val input = context.contentResolver.openInputStream(uri) ?: throw MusicError("File unavailable")
        input.use { src ->
            file.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var size = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = src.read(buffer)
                    if (n < 0) break
                    size += n
                    if (size > 96L*1024*1024) throw MusicError("Choose audio under 96 MB.")
                    out.write(buffer,0,n)
                }
            }
        }
        val length = duration(file)
        if (length < 1000) throw MusicError("Choose a playable audio file.")
        return Ready(track,file,length)
    } catch (e: Exception) {
        file.delete()
        throw e
    }
}
