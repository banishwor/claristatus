package com.claristatus.app.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.claristatus.app.domain.QuickQuality
import com.claristatus.app.domain.statusRanges
import io.github.artcraftandroid.capcraft.engine.Threads
import kotlinx.coroutines.withContext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.claristatus.app.domain.PreparedStatus
import com.claristatus.app.domain.prepareStatus
import io.github.artcraftandroid.capcraft.core.MobileSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch

/** Stays inside the editor, including on failure. Only verified final parts
 * can reach the existing audience/recipient confirmation UI. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PostHdDialog(session: MobileSession, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var cancelling by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var retryPart by remember { mutableStateOf<Int?>(null) }
    var qualityMbps by remember { mutableIntStateOf(8) }
    var result by remember { mutableStateOf<List<PreparedStatus>?>(null) }
    DisposableEffect(Unit) {
        onDispose { result?.forEach { it.file.delete() } }
    }
    result?.let { parts ->
        RustPostDialog(parts.map { RustPostPart(it.file, it.ms, it.width, it.height) }, close, dark=true)
        return
    }

    fun prepare(fhd: Boolean, qualityTargetBps: Int? = null) {
        if (job != null) return
        progress = 0f
        retryPart = null
        error = null
        job = scope.launch {
            try {
                result = prepareStatus(
                    context, session, fhd, { progress = it }, { retryPart = it }, qualityTargetBps
                )
            } catch (_: TimeoutCancellationException) {
                error = "Preparation timed out. No video was posted."
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = failure.message ?: "Preparation failed. No video was posted."
            } finally {
                job = null
                if (cancelling) close()
            }
        }
    }
    fun dismiss() {
        val running = job
        if (running == null) close() else {
            cancelling = true
            running.cancel()
        }
    }
    val duration by produceState<Long?>(null, session) {
        value = withContext(Threads.commands) { runCatching { session.view().durationUs }.getOrNull() }
    }
    var fhd by remember { mutableStateOf(true) }
    val split = if (fhd) 30_000L else 60_000L
    val us = duration ?: 0L
    val frames = (us * 30 + 500_000) / 1_000_000
    val parts = if (frames in 1..7200L) statusRanges(frames, split).size else 0
    val busy = job != null || cancelling
    val accent = Color(0xff00d4ea)
    val panel = Color(0xff1b1c1e)
    val muted = Color(0xffb9bfc5)
    val shape = RoundedCornerShape(14.dp)
    ModalBottomSheet(onDismissRequest = { dismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = panel, contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        dragHandle = { Box(Modifier.padding(vertical = 10.dp).size(38.dp,4.dp).background(muted,shape)) }) {
        Column(Modifier.fillMaxWidth().weight(1f,fill=false).verticalScroll(rememberScrollState()).padding(horizontal=20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (busy) "Preparing video" else "Post HD",Modifier.weight(1f),fontSize=22.sp,fontWeight=FontWeight.Bold)
                if (!busy) IconButton(onClick = close) { Icon(Icons.Default.Close,"Close") }
            }
            if (busy) {
                Text(when {
                    cancelling -> "Cancelling…"
                    retryPart != null -> "Retrying part ${retryPart!! + 1} at a lower bitrate"
                    else -> "Preparing · ${(progress.coerceIn(0f,1f)*100).toInt()}%"
                })
                LinearProgressIndicator(progress = { progress.coerceIn(0f,1f) }, modifier = Modifier.fillMaxWidth(),
                    color = accent, trackColor = Color.DarkGray)
                Text("You’ll choose where to send the video next.",color=muted)
            } else {
                Row(Modifier.fillMaxWidth().background(Color(0xff303236),shape).padding(3.dp)) {
                    listOf(true,false).forEach { option ->
                        val on = fhd == option
                        Box(Modifier.weight(1f).background(if (on) accent else Color.Transparent,shape)
                            .selectable(on,role=Role.Tab,onClick={ fhd = option })
                            .heightIn(min=48.dp).padding(6.dp),contentAlignment=Alignment.Center) {
                            Text(if (option) "FHD · 30 s" else "HD · 60 s", color=if (on) Color.Black else Color.White,
                                fontWeight=FontWeight.Bold,fontSize=14.sp)
                        }
                    }
                }
                if (fhd) {
                    listOf(QuickQuality.STANDARD,QuickQuality.HIGH,QuickQuality.MAXIMUM).forEach { level ->
                        val chosen = qualityMbps == level.mbps
                        Row(Modifier.fillMaxWidth().background(if (chosen) Color(0xff15383c) else Color(0xff282a2c),shape)
                            .selectable(chosen,role=Role.RadioButton,onClick={ qualityMbps=level.mbps })
                            .heightIn(min=62.dp).padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(level.label,fontWeight=FontWeight.Bold,fontSize=15.sp)
                                Text("${level.mbps} Mbps",color=muted,fontSize=13.sp)
                            }
                            if (us > 0) Text(estimate(level,split,us),color=if (chosen) accent else muted,fontSize=13.sp)
                            Spacer(Modifier.width(10.dp))
                            RadioButton(selected=chosen,onClick=null,colors=RadioButtonDefaults.colors(selectedColor=accent,unselectedColor=muted))
                        }
                    }
                } else {
                    Text("HD · 768 × 1280 · 2.2 Mbps")
                    if (us > 0) Text(estimate(QuickQuality.CLASSIC,split,us),color=muted)
                }
                if (parts > 0) Text("${clockLabel(us)} · $parts ${if (parts == 1) "part" else "parts"} · up to ${split/1000} s each",
                    color=muted,fontSize=14.sp)
                if (frames > 7200) Text("Trim to four minutes or less to post.",color=Color(0xffffaea8))
                error?.let { Text(it,color=Color(0xffffaea8)) }
            }
        }
        Button(onClick = { if (busy) dismiss() else prepare(fhd,if (fhd) qualityMbps*1_000_000 else null) },
            enabled = !cancelling && (busy || frames <= 7200),
            modifier = Modifier.padding(16.dp).fillMaxWidth().heightIn(min=52.dp),shape=shape,
            colors=ButtonDefaults.buttonColors(containerColor=if (busy) Color.DarkGray else accent,
                contentColor=if (busy) Color.White else Color.Black)) {
            Text(if (busy) "Cancel" else if (error == null) "Prepare video" else "Retry",fontWeight=FontWeight.Bold)
        }
    }
}
