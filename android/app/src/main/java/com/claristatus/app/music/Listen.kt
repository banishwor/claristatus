package com.claristatus.app.music

import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.*
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.io.File
import kotlinx.coroutines.*

/** One short audition at a time. A local file wins even with no network. */
@Composable
internal fun Listen(track: Track, dir: File, phone: Uri?, paused: Boolean, stop: () -> Unit, started: () -> Unit, progress: (Long) -> Unit, failed: () -> Unit) {
    val context = LocalContext.current
    val player = remember(track.id) {
        ExoPlayer.Builder(context).setLoadControl(DefaultLoadControl.Builder()
            .setBufferDurationsMs(1500, 4000, 500, 1000).build())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true).setHandleAudioBecomingNoisy(true).build()
    }
    var route by remember(track.id) { mutableIntStateOf(0) }
    var local by remember(track.id) { mutableStateOf(false) }
    val pauseRequested by rememberUpdatedState(paused)
    fun next() {
        if (!local && route == 0) route++ else failed()
    }
    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = next()
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) started() }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && !pauseRequested) stop()
            }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) stop() }
        })
        onDispose { player.release() }
    }
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { stop() }
    LaunchedEffect(player, paused) {
        player.playWhenReady = !paused
        while (isActive && !paused) {
            progress(player.currentPosition)
            delay(200)
        }
    }
    LaunchedEffect(player,route) {
        try {
            val file = if (phone != null) null else withContext(Dispatchers.IO) { cachedAudio(dir,track.id) { duration(it) >= 1000 } }
            local = phone != null || file != null
            val clip = MediaItem.ClippingConfiguration.Builder().setEndPositionMs(15_000).build()
            val item = MediaItem.Builder()
            if (local) player.setMediaItem(item.setClippingConfiguration(clip).setUri(phone ?: Uri.fromFile(requireNotNull(file))).build())
            else {
                val source = withContext(Dispatchers.IO) {
                    AndroidMusic.install(context.applicationContext)
                    StreamResolver.resolveForDownload(if (route == 0) "Opus" else "AAC",track.id)
                }
                val http = DefaultHttpDataSource.Factory().setUserAgent(AGENT)
                    .setDefaultRequestProperties(source.headers)
                val stream = ProgressiveMediaSource.Factory(http).createMediaSource(
                    item.setUri(source.url).setMimeType(if (source.ext == "webm") "audio/webm" else "audio/mp4").build())
                player.setMediaSource(androidx.media3.exoplayer.source.ClippingMediaSource(stream,0L,15_000_000L))
            }
            player.prepare()
            player.playWhenReady = !pauseRequested
        } catch (e: CancellationException) { throw e }
        catch (_: RestrictedTrack) { failed() }
        catch (_: Exception) { next() }
        catch (_: LinkageError) { failed() }
    }
}
