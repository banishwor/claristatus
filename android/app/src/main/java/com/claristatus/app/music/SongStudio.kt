package com.claristatus.app.music

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import com.claristatus.app.ui.components.ThinTrack
import io.github.artcraftandroid.capcraft.ui.editor.SongScene
import kotlinx.coroutines.*
import kotlin.math.*

private val cyan = Color(0xff00d4ea)

@Composable
private fun cover(track: Track): Bitmap? {
    val dir = LocalContext.current.cacheDir
    return produceState<Bitmap?>(null, track) {
        value = withContext(Dispatchers.IO) { artwork(track, dir) }
    }.value
}

@Composable
internal fun SongThumb(track: Track) {
    val art = cover(track)
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xff174852)),contentAlignment = Alignment.Center) {
        if (art == null) Icon(Icons.Default.MusicNote,null,tint = cyan)
        else Image(art.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale = ContentScale.Crop)
    }
}

@Composable
internal fun Peaks(song: Ready, start: Long, length: Long, progress: Float, modifier: Modifier,
                   drag: ((Long) -> Unit)? = null) {
    var failed by remember(song) { mutableStateOf(false) }
    val peaks by produceState<FloatArray?>(null,song) {
        try { value = decodePeaks(song) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val current by rememberUpdatedState(start)
    val change by rememberUpdatedState(drag)
    val full = drag != null
    val input = if (full) Modifier.pointerInput(song,length) {
        var origin = 0L
        var moved = 0f
        detectDragGestures(onDragStart = { origin = current; moved = 0f }) { event, delta ->
            event.consume()
            moved += delta.x
            change?.invoke(startAfterDrag(origin,moved,size.width,length,song.ms-length))
        }
    } else Modifier
    Box(modifier.then(input),contentAlignment = Alignment.Center) {
        val samples = peaks
        if (samples == null) Text(if (failed) "Waveform unavailable" else "Reading audio…",fontSize=12.sp)
        else Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val left = if (full) w*.3f else 0f
            val span = w-2*left
            val count = (w/4.dp.toPx()).toInt().coerceAtLeast(1)
            val cursor = left+span*progress.coerceIn(0f,1f)
            val region = androidx.compose.ui.geometry.Size(span,h)
            drawRoundRect(cyan.copy(alpha=.11f),Offset(left,0f),region,androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()))
            for (i in 0 until count) {
                val x = (i+.5f)*w/count
                val at = start+(x-left)*length/span
                if (at < 0 || at >= song.ms) continue
                val index = (at/song.ms*samples.size).toInt().coerceIn(samples.indices)
                val height = (sqrt(samples[index].coerceIn(0f,1f))*.36f+.04f)*h
                val color = if (x < left || x > left+span) Color.White.copy(alpha=.32f) else if (x < cursor) cyan else Color.White
                drawLine(color,Offset(x,h/2-height),Offset(x,h/2+height),2.dp.toPx(),StrokeCap.Round)
            }
            if (full) drawRoundRect(cyan,Offset(left,0f),region,androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()),
                style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            drawLine(Color.White,Offset(cursor,0f),Offset(cursor,h),2.dp.toPx())
        }
    }
}

@Composable
internal fun SongStudio(song: Ready, lengthUs: Long, scene: SongScene, initial: Selection?,
                        close: () -> Unit, change: () -> Unit, use: (Uri,Selection) -> Unit) {
    val context = LocalContext.current
    val uri = Uri.fromFile(song.file)
    val length = minOf(song.ms,lengthUs/1000).coerceAtLeast(1)
    val max = song.ms-length
    var start by remember(song) { mutableLongStateOf(((initial?.offsetUs ?: 0L)/1000).coerceIn(0,max)) }
    var label by remember(song) { mutableStateOf(initial?.label ?: Label()) }
    val art = cover(song.track)
    val badge = remember(art,label.style) {
        if (label.style == Badge.Hidden) null else badgeBitmap(song.track,label.style,art)
    }
    val player = remember(song) { ExoPlayer.Builder(context).setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC).build(), true).setHandleAudioBecomingNoisy(true).build().apply { repeatMode = Player.REPEAT_MODE_ONE } }
    var playing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var failure by remember { mutableStateOf<String?>(null) }
    var frame by remember { mutableStateOf(scene.frame()) }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    fun move(ms: Long) {
        player.pause()
        playing = false
        progress = 0f
        start = ms.coerceIn(0,max)
    }
    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying && playing) playing = false }
            override fun onPlayerError(error: PlaybackException) {
                failure = "Preview failed. Try again or change the song."
                playing = false
            }
        })
        onDispose { player.release() }
    }
    LifecycleResumeEffect(player) { onPauseOrDispose { playing = false; player.pause() } }
    LaunchedEffect(playing,start) {
        if (playing) {
            failure = null
            player.setMediaItem(MediaItem.Builder().setUri(uri).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(start+length).build()).build())
            player.prepare()
            player.play()
        } else player.pause()
        var previous = -1L
        while (isActive) {
            val now = if (playing) player.currentPosition.coerceIn(0,length) else (length*progress).toLong()
            if (now != previous) {
                scene.seek(now*1000)
                progress = now.toFloat()/length
                previous = now
            }
            frame = scene.frame()
            delay(if (playing) 50 else 120)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        val portrait = scene.aspect < 1f
        val height = minOf(if (portrait) maxHeight else maxHeight*.45f,maxWidth/scene.aspect)
        val width = height*scene.aspect
        Box(Modifier.align(if (portrait) Alignment.Center else Alignment.TopCenter)
            .then(if (portrait) Modifier else Modifier.padding(top=50.dp)).size(width,height)) {
            frame?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.FillBounds) }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(.42f),Color.Transparent,Color.Black.copy(.72f)))))
            var guiding by remember { mutableStateOf(false) }
            if (badge != null) {
                val r = label.bounds(scene.aspect)
                Image(badge.asImageBitmap(),null,Modifier.offset(width*r.left,height*r.top)
                    .size(width*r.width(), height*r.height()),contentScale=ContentScale.FillBounds)
                if (guiding) Canvas(Modifier.fillMaxSize()) {
                    for (y in listOf(.18f,.82f)) drawLine(cyan,Offset(0f,y*size.height),Offset(size.width,y*size.height),2f)
                }
                Box(Modifier.fillMaxSize().pointerInput(scene.aspect) {
                    try {
                        detectTransformGestures { _,pan,zoom,_ ->
                            guiding = true
                            val old = label.bounds(scene.aspect)
                            val adjusted = label.copy(x=old.centerX()+pan.x/size.width,y=old.centerY()+pan.y/size.height,
                                zoom=(label.zoom*zoom).coerceIn(.5f,1.7f))
                            val bounds = adjusted.bounds(scene.aspect)
                            label = adjusted.copy(x=bounds.centerX(),y=bounds.centerY())
                        }
                    } finally { guiding = false }
                }.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) if (awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final).changes.none { it.pressed }) guiding=false
                    }
                })
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),horizontalArrangement=Arrangement.SpaceBetween) {
            TextButton(onClick=close) { Text("Cancel",color=Color.White) }
            TextButton(enabled=!saving,onClick={
                playing = false
                saving = true
                val snapshot = label
                val at = start
                scope.launch {
                    try {
                        check(song.file.exists())
                        val png = withContext(Dispatchers.IO) { badge?.let { saveBadge(context.cacheDir,it,snapshot,scene.aspect) } }
                        ensureActive()
                        use(uri,Selection(song,snapshot,png,at*1000))
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failure = "Couldn’t apply music. Retry or choose another song." }
                    finally { saving = false }
                }
            }) { Text(if (saving) "Saving…" else "Done") }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max=maxHeight*.48f)
            .background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(.88f),Color.Black)))
            .verticalScroll(rememberScrollState()).padding(bottom=8.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=8.dp)) {
                Badge.values().forEach { mode ->
                    val selected = label.style == mode
                    val tint = if (selected) cyan else Color.White
                    Column(Modifier.widthIn(min=68.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (selected) Color(0xcc26383c) else Color.Transparent)
                        .clickable { label = label.copy(style=mode) }.padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Icon(when (mode) {
                            Badge.Hidden -> Icons.Default.VisibilityOff
                            Badge.Card -> Icons.Default.CreditCard
                            Badge.Cover -> Icons.Default.Image
                            Badge.Text -> Icons.Default.Title
                            Badge.Record -> Icons.Default.Album
                        },null,tint=tint)
                        Text(mode.name,fontSize=12.sp,color=tint)
                    }
                }
            }
            Row(Modifier.padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                SongThumb(song.track)
                Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                    Text(song.track.title,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=14.sp)
                    Text(song.track.artist,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=12.sp,color=Color.LightGray)
                }
                TextButton(onClick=change) { Text("Change") }
            }
            Row(Modifier.padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick={ move(start-100) }) { Text("−.1",fontSize=13.sp) }
                ThinTrack("Song position",start.toFloat()/max.coerceAtLeast(1),Modifier.weight(1f)) { move((it*max).toLong()) }
                IconButton(onClick={ move(start+100) }) { Text("+.1",fontSize=13.sp) }
                TextButton(onClick = { playing = !playing }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (playing) "Pause" else "Loop section", Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Song only", fontSize = 12.sp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                Text(time(start)+" – "+time(start+length),fontSize=13.sp)
                Text(time(length),color=cyan,fontSize=13.sp)
            }
            Peaks(song,start,length,progress,Modifier.fillMaxWidth().height(76.dp).padding(vertical=5.dp),::move)
            Text(failure ?: if (max == 0L) "Full song selected · no looping in output" else "Drag music to choose the start",
                Modifier.align(Alignment.CenterHorizontally),fontSize=12.sp,color=if (failure == null) Color.LightGray else Color.Red)
        }
    }
}
