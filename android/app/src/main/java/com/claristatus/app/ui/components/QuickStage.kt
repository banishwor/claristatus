package com.claristatus.app.ui.components

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.claristatus.app.data.model.LandscapeFramingMode
import com.claristatus.app.domain.QuickEdit
import com.claristatus.app.ui.QuickPick
import io.github.artcraftandroid.capcraft.core.Motion
import io.github.artcraftandroid.capcraft.core.isPlaying
import io.github.artcraftandroid.capcraft.core.pause
import io.github.artcraftandroid.capcraft.core.play
import io.github.artcraftandroid.capcraft.core.positionUs
import io.github.artcraftandroid.capcraft.core.setMuted
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.toBitmap
import kotlinx.coroutines.*

internal fun clockLabel(us: Long) = "%02d:%02d".format(us / 60_000_000, us / 1_000_000 % 60)

@Composable
internal fun Transport(player: Playback, duration: Long, dark: Boolean, full: Boolean, expand: () -> Unit) {
    val now = clockLabel(player.at)
    val end = clockLabel(duration)
    if (dark) Box(Modifier.fillMaxWidth().height(if (compactStage) 48.dp else 52.dp).padding(horizontal = 16.dp)) {
        Row(Modifier.align(Alignment.CenterStart)) {
            Text(now, fontSize = 12.sp)
            Text(" / $end", fontSize = 12.sp, color = quiet)
        }
        IconButton(onClick = { player.playing = !player.playing }, modifier = Modifier.align(Alignment.Center)) {
            Icon(if (player.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                if (player.playing) "Pause" else "Play")
        }
        IconButton(onClick = expand, modifier = Modifier.align(Alignment.CenterEnd)) {
            Icon(if (full) Icons.Default.FullscreenExit else Icons.Default.Fullscreen, "Full screen")
        }
    } else Row(Modifier.fillMaxWidth().height(if (compactStage) 48.dp else 60.dp).padding(start = 22.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(now, fontSize = 12.sp)
        ThinTrack("Seek", (player.at.toFloat() / duration).coerceIn(0f, 1f), Modifier.weight(1f), light = true) {
            player.scrub((it * duration).toLong().coerceAtMost(duration - 1))
        }
        Text(end, fontSize = 12.sp)
        IconButton(onClick = { player.muted = !player.muted }) {
            Icon(if (player.muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp, "Preview sound", Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun QuickStage(pick: QuickPick, player: Playback, framing: ClassicFraming, poster: Bitmap?,
                        format: String, guides: Boolean, framingClick: (() -> Unit)?) {
    val dark = pick.editing
    val edit = if (player.songDialog) pick.edit.copy(selection = null) else pick.edit
    val direct = dark || edit.changed
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var rendered by remember { mutableStateOf<QuickEdit?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { player.playing = false; resumed = false }
    }
    LaunchedEffect(direct, player.muted) {
        if (direct) withContext(Threads.commands) { setMuted(player.muted) }
    }
    DisposableEffect(direct) {
        onDispose { if (direct) runCatching { setMuted(false) } }
    }
    LaunchedEffect(edit, resumed, retry, direct) {
        failed = false
        if (!resumed || !direct) return@LaunchedEffect
        player.seek = null
        player.playing = false
        delay(120)
        try {
            pick.timeline.use(edit) { session ->
                player.at = player.at.coerceAtMost(edit.durationUs - 1)
                var running = false
                var last = -1L
                while (currentCoroutineContext().isActive) {
                    if (running != player.playing) {
                        if (player.playing && player.at >= edit.durationUs - 33_334) player.at = 0
                        running = player.playing
                        withContext(Threads.commands) { if (running) play(player.at) else pause() }
                    }
                    if (running) {
                        val (now, audible) = withContext(Threads.commands) { positionUs() to isPlaying() }
                        if (player.playing) {
                            player.at = now.coerceIn(0L, edit.durationUs - 1)
                            if (!audible || player.at >= edit.durationUs - 1) player.playing = false
                        }
                    }
                    if (player.at != last) {
                        last = player.at
                        image = withContext(Threads.preview) {
                            session.frame(last, 360u, 600u, if (running) Motion.PLAYING else Motion.STILL).toBitmap()
                        } ?: error("No frame")
                        player.frame = image
                        rendered = edit
                    }
                    delay(if (running) 16 else 50)
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true; player.playing = false; image = null }
    }

    val outer = if (dark) Modifier.padding(vertical = if (compactStage) 0.dp else 5.dp) else Modifier
        .padding(start = 16.dp, end = 16.dp, top = 5.dp).clip(RoundedCornerShape(22.dp))
        .background(Color(0xffe2e6e9)).clickable { player.playing = !player.playing }
    Box(Modifier.fillMaxSize().then(outer), contentAlignment = Alignment.Center) {
        if (!dark) (if (direct) image ?: poster else poster)?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.15f; scaleY = 1.15f }
                .blur(24.dp), contentScale = ContentScale.Crop, alpha = .62f)
        }
        // Use all available height like .pic in the reference. Keep the complete
        // 3:5 canvas in view if width is the limiting dimension.
        Box(Modifier.aspectRatio(.6f, matchHeightConstraintsFirst = true).clipToBounds().background(Color.Black)
            .pointerInput(dark, pick.tool) {
                if (dark && pick.tool == 1) detectDragGestures { change, delta ->
                    change.consume()
                    pick.edit = pick.edit.move(delta.x / size.width, delta.y / size.height)
                }
            }, contentAlignment = Alignment.Center) {
            if (!direct) OriginalVideo(pick, player, framing, resumed)
            else {
                image?.let { Image(it.asImageBitmap(), if (rendered == edit) "Edited video" else "Updating preview",
                    Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                if (guides) {
                    Guide(Modifier.align(Alignment.TopCenter).fillMaxHeight(.17f), true)
                    Guide(Modifier.align(Alignment.BottomCenter).fillMaxHeight(.21f), false)
                }
                if (image == null && !failed) CircularProgressIndicator()
            }
        }
        if (failed) TextButton(onClick = { retry++ }, colors = ButtonDefaults.textButtonColors(containerColor = Color.White)) {
            Text("Can’t preview these edits. Retry", color = ink)
        }
        if (!dark) {
            Row(Modifier.align(Alignment.TopStart).padding(12.dp).background(Color(0xcc10161a), CircleShape)
                .padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Hd, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Text(" $format", color = Color.White, fontSize = 12.sp)
            }
            if (framingClick != null) Box(Modifier.align(Alignment.TopEnd).padding(10.dp)
                .clip(CircleShape).background(Color(0xcc10161a)).clickable(onClick = framingClick)
                .heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(framing.mode.label + " ▾", color = Color.White, fontSize = 13.sp)
            }
            if (!player.playing && !failed) Box(Modifier.size(56.dp).background(Color(0x8a0a2026), CircleShape),
                contentAlignment = Alignment.Center) { Icon(Icons.Default.PlayArrow, "Play", tint = Color.White) }
        }
    }
}

@Composable
private fun Guide(modifier: Modifier, top: Boolean) {
    Box(modifier.fillMaxWidth().background(Color(0xaa111111)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val y = if (top) size.height else 0f
            drawLine(Color.White, androidx.compose.ui.geometry.Offset(0f, y),
                androidx.compose.ui.geometry.Offset(size.width, y), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)))
        }
        Text("Keep clear", color = Color.White, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1)
    }
}

@Composable
private fun OriginalVideo(pick: QuickPick, state: Playback, framing: ClassicFraming, resumed: Boolean) {
    val context = LocalContext.current
    val video = remember(pick) { ExoPlayer.Builder(context).build().apply {
        setMediaItem(MediaItem.fromUri(pick.uri))
        repeatMode = Player.REPEAT_MODE_ONE
        prepare()
    } }
    DisposableEffect(video) { onDispose { video.release() } }
    LaunchedEffect(video, state.muted) { video.volume = if (state.muted) 0f else 1f }
    LaunchedEffect(video) { video.seekTo(state.at / 1000) }
    LaunchedEffect(state.seek) {
        state.seek?.let { video.seekTo(it / 1000); state.seek = null }
    }
    LaunchedEffect(state.playing, resumed) {
        video.playWhenReady = state.playing && resumed
        while (video.playWhenReady) {
            state.at = video.currentPosition * 1000
            delay(75)
        }
    }
    val ratio = if (pick.meta.hasKnownDimensions) pick.meta.displayWidth.toFloat() / pick.meta.displayHeight else .6f
    val rotate = ratio > 1f && framing.mode == LandscapeFramingMode.ROTATE
    val crop = if (ratio > 1f) framing.mode != LandscapeFramingMode.FIT else ratio <= .62f
    AndroidView(factory = { TextureView(it).also(video::setVideoTextureView) },
        modifier = Modifier.fillMaxSize().graphicsLayer {
            val relative = (if (rotate) 1 / ratio else ratio) / .6f
            val width = if (crop) maxOf(1f, relative) else minOf(1f, relative)
            scaleX = if (rotate) width / relative / .6f else width
            scaleY = if (rotate) width * .6f else width / relative
            rotationZ = if (rotate) framing.angle.degrees else 0f
        })
}
