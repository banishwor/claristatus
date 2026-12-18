package com.claristatus.app.ui.components


import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.claristatus.app.domain.ThumbnailExtractor
import com.claristatus.app.ui.theme.*
import com.claristatus.spike.NativeResult
import com.claristatus.spike.WaSpike
import com.claristatus.spike.kv
import com.claristatus.spike.nativeCall
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One converted file ready to post, with encode-result dimensions. */
data class RustPostPart(
    val file: File,
    val durationMs: Long,
    val width: Int,
    val height: Int
)

/**
 * Combined-build post route: pair once (8-digit code), audience guard
 * fail-closed, then post the converted file(s) directly via the
 * on-phone Rust core. The PC companion route is untouched and remains
 * available alongside this.
 *
 * Everything the native post call needs is supplied by the app: path,
 * thumbnail JPEG (extracted + size-capped here), duration and
 * width/height probed from the converted file. Recipients are derived
 * natively from the observed audience (allow_list only; every other
 * mode refuses fail-closed) — no recipients field. Audience evidence
 * stays counts-only; native re-checks the guard at post time.
 */
@Composable
fun RustPostDialog(
    parts: List<RustPostPart>,
    onDismiss: () -> Unit,
    pairingOnly: Boolean = false,
    onDeliveredClose: (() -> Unit)? = null,
    dark: Boolean = false,
    valid: () -> Boolean = { true }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences("rust_post", Context.MODE_PRIVATE)
    }
    // Session DB: app-private filesDir, excluded from backup/transfer
    // via res/xml backup rules (a restored session is a cloned identity).
    val dbPath = remember {
        File(context.filesDir, "wa-spike-session.db").absolutePath
    }

    var libMissing by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf(prefs.getString("phone", "") ?: "") }
    var startResult by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var stateRaw by remember { mutableStateOf("") }
    var audienceRaw by remember { mutableStateOf("") }
    fun apply(result: NativeResult, onOk: (String) -> Unit) {
        when (result) {
            is NativeResult.Ok -> onOk(result.value)
            NativeResult.LibMissing -> libMissing = true
            is NativeResult.Failed -> onOk("error: ${result.message}")
        }
    }

    // Resume any persisted session on open, then poll phase / pair code /
    // audience counts once a second. All native calls off the main thread.
    LaunchedEffect(Unit) {
        apply(withContext(Dispatchers.IO) {
            SessionStartGuard.run { nativeCall { WaSpike.nativeStart(dbPath, "") } }
        }) { startResult = it }
        while (true) {
            apply(withContext(Dispatchers.IO) {
                nativeCall { WaSpike.nativeState() }
            }) { stateRaw = it }
            apply(withContext(Dispatchers.IO) {
                nativeCall { WaSpike.nativePairCode() }
            }) { pairCode = it }
            apply(withContext(Dispatchers.IO) {
                nativeCall { WaSpike.nativeAudienceCounts() }
            }) { audienceRaw = it }
            delay(1_000)
        }
    }

    val phase = kv(stateRaw, "phase") ?: "—"
    val connected = phase == "connected"
    LaunchedEffect(connected) {
        if (connected && phone.length in 11..15) {
            prefs.edit().putString("phone", phone).apply()
        }
    }
    val audienceObserved = kv(audienceRaw, "audience_observed") == "true"
    val failClosed = kv(audienceRaw, "fail_closed") != "false"
    val audienceMode = kv(audienceRaw, "audience_mode") ?: "unknown"
    val audienceCount = kv(audienceRaw, "audience_user_count") ?: "?"
    LaunchedEffect(phase) {
        if (phase == "logged-out") withContext(Dispatchers.IO) { DeliveryMemory.clear(context) }
    }
    var opened by remember { mutableStateOf(false) }
    if (!pairingOnly && parts.isNotEmpty() && (opened || connected)) {
        LaunchedEffect(Unit) { opened = true }
        DeliveryReview(parts,dark,connected && !libMissing,
            audienceCount.toIntOrNull()?.takeIf { audienceObserved && !failClosed && audienceMode == "allow_list" && it > 0 },
            onDismiss,onDeliveredClose ?: onDismiss,valid)
        return
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = ObsidianSurface,
            border = BorderStroke(1.dp, ObsidianBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    if (pairingOnly) "Link WhatsApp" else "Post to WhatsApp Status",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (pairingOnly) "Pair this phone with WhatsApp."
                    else if (parts.size == 1) "Converted file posts as-is."
                    else "${parts.size} parts post in order, as converted.",
                    color = TextSecondary,
                    fontSize = 13.sp
                )

                if (libMissing) {
                    Text(
                        "On-phone posting is not in this build (native lib " +
                            "missing). The PC route still works.",
                        color = ErrorRed,
                        fontWeight = FontWeight.Bold
                    )
                } else if (!pairingOnly && !connected && phone.length in 11..15 &&
                    phase !in listOf(
                        "logged-out", "pair-error", "pair-code-error",
                        "pair-code-expired", "connect-failure", "error"
                    )
                ) {
                    // Saved session resuming: never ask number again.
                    Text("Resuming saved session…", color = TextPrimary, fontWeight = FontWeight.Bold)
                    Text("Phase: $phase", color = TextSecondary, fontSize = 13.sp)
                } else if (!connected) {
                    // Pairing: once, then the session persists.
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it.filter { c -> c.isDigit() } },
                        label = { Text("Phone, digits incl. country code") },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Phone
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (phone.isNotEmpty() && phone.length !in 11..15) {
                        Text(
                            "Full international format, e.g. 91 + 10-digit " +
                                "number. National format never yields a code.",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Button(
                        onClick = {
                            prefs.edit().putString("phone", phone).apply()
                            scope.launch {
                                apply(withContext(Dispatchers.IO) {
                                    DeliveryMemory.clear(context)
                                    SessionStartGuard.run { nativeCall { WaSpike.nativeStart(dbPath, phone) } }
                                }) { startResult = it }
                            }
                        },
                        enabled = phone.length in 11..15,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldPrimary,
                            contentColor = ObsidianBackground
                        )
                    ) { Text("Start pairing", fontWeight = FontWeight.Bold) }

                    Text("Phase: $phase", color = TextPrimary, fontWeight = FontWeight.Bold)
                    if (pairCode.isNotEmpty()) {
                        val remaining = kv(stateRaw, "pair_code_remaining_s")
                        Text(
                            "Pair code: $pairCode" +
                                (remaining?.let { "  (expires in ${it}s)" } ?: ""),
                            color = TextPrimary,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            "Enter it in WhatsApp > Linked devices > Link " +
                                "with phone number instead.",
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                    if (startResult.isNotEmpty() && startResult != "ok") {
                        MonoText("start: $startResult")
                    }
                } else {
                    Text("WhatsApp connected", color=TextPrimary)
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Close", color = TextSecondary) }
            }
        }
    }
}

@Composable
private fun MonoText(text: String) {
    SelectionContainer {
        Text(
            text,
            color = TextSecondary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

/**
 * Post one converted part: probe real dimensions/duration from the file,
 * extract a size-capped JPEG thumbnail, then the blocking native call.
 * Returns the native evidence string, or "error: ..." — never throws.
 */
internal suspend fun postPart(
    context: Context,
    part: RustPostPart, caption: String
): String {
    val thumbFile = File(context.cacheDir, "rust-post-thumb.jpg")
    val thumbOk = writeThumbnail(context, part.file, thumbFile)
    if (!thumbOk) return "error: could not extract thumbnail"

    // Refuse rather than guess: preset dims/duration could misdescribe
    // the actual file. Ceil duration so a part never under-reports.
    val probed = probeVideo(part.file)
        ?: return "error: could not probe converted file dimensions/duration"
    val (width, height, durationMs) = probed
    if (durationMs <= 0) return "error: converted file duration is zero"
    val durationS = ((durationMs + 999L) / 1000L).toInt().coerceAtLeast(1)

    val result = withContext(Dispatchers.IO) {
        nativeCall {
            WaSpike.nativePostVideoStatus(
                part.file.absolutePath,
                thumbFile.absolutePath,
                durationS,
                caption,
                width,
                height
            )
        }
    }
    return when (result) {
        is NativeResult.Ok -> result.value
        NativeResult.LibMissing -> "error: native lib missing"
        is NativeResult.Failed -> "error: ${result.message}"
    }
}

internal suspend fun sendPartToContact(
    context: Context, part: RustPostPart, handle: String, caption: String
): String {
    val thumbFile = File(context.cacheDir, "rust-post-thumb.jpg")
    if (!writeThumbnail(context, part.file, thumbFile)) {
        return "error: could not extract thumbnail"
    }
    val probed = probeVideo(part.file)
        ?: return "error: could not probe converted file dimensions/duration"
    val (width, height, durationMs) = probed
    if (durationMs <= 0) return "error: converted file duration is zero"
    val durationS = ((durationMs + 999L) / 1000L).toInt().coerceAtLeast(1)
    val result = withContext(Dispatchers.IO) {
        nativeCall {
            WaSpike.nativeSendVideoToContact(
                handle, part.file.absolutePath, thumbFile.absolutePath,
                durationS, caption, width, height
            )
        }
    }
    return when (result) {
        is NativeResult.Ok -> result.value
        NativeResult.LibMissing -> "error: native lib missing"
        is NativeResult.Failed -> "error: ${result.message}"
    }
}

/** (width, height, durationMs) from the converted file, or null. */
internal suspend fun probeVideo(file: File): Triple<Int, Int, Long>? =
    withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val w = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
            )?.toIntOrNull()
            val h = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
            )?.toIntOrNull()
            val rotation = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
            )?.toIntOrNull() ?: 0
            val duration = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull()
            if (w == null || h == null || duration == null || w <= 0 || h <= 0) {
                null
            } else if (rotation == 90 || rotation == 270) {
                Triple(h, w, duration)
            } else {
                Triple(w, h, duration)
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

/**
 * First-frame JPEG at 288x512, quality stepped down until under the
 * harness 512 KiB thumbnail cap. False when no frame could be read.
 */
private suspend fun writeThumbnail(
    context: Context,
    videoFile: File,
    outFile: File
): Boolean {
    val bitmap = ThumbnailExtractor.extractFrame(
        context, Uri.fromFile(videoFile), 0L,
        targetWidth = 288, targetHeight = 512
    ) ?: return false
    return withContext(Dispatchers.IO) {
        try {
            var quality = 80
            var bytes: ByteArray
            do {
                val stream = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
                bytes = stream.toByteArray()
                quality -= 15
            } while (bytes.size > 512 * 1024 && quality >= 20)
            if (bytes.size > 512 * 1024) {
                false
            } else {
                outFile.writeBytes(bytes)
                true
            }
        } catch (_: Exception) {
            false
        } finally {
            bitmap.recycle()
        }
    }
}

/** Parse native "handle\tName" lines; malformed/blank rows dropped. */
internal fun parseContacts(raw: String): List<Pair<String, String>> =
    raw.lines().mapNotNull { line ->
        val t = line.split("\t", limit = 2)
        if (t.size == 2 && t[0].isNotBlank() && t[1].isNotBlank()) t[0] to t[1] else null
    }.sortedBy { it.second.lowercase() }

/**
 * Last known WhatsApp phase, process-wide. Seeds the chip/health card
 * on recreation so a connected session shows connected instantly
 * instead of flashing Resuming until the first poll returns
 * (reopen-lag slice, Jarvis 13 Dec 2026).
 */
object WhatsAppPhaseCache {
    @Volatile var lastKnown: String = "starting"
}

/**
 * Phase to display after one nativeState poll. A failed or
 * phase-less poll is "checking", never the previous phase: a seeded
 * or remembered "connected" must not survive a check that produced
 * no live reading (Lucy finding, PR #64). Connected is shown again
 * only when a fresh poll actually returns it. The reopen seed is
 * untouched — it displays only until the first poll returns.
 */
internal fun phaseAfterPoll(polledPhase: String?): String = polledPhase ?: "checking"

/**
 * Chip poll interval (reopen slice 1): bounded-fast (500 ms) until the
 * first connected reading, capped at 30 s, then the steady 2 s.
 * Terminal phases never fast-poll. Display timing only: reconnect
 * starts are gated separately by [shouldRestartSession] so the fast
 * poll cannot speed them up (Lucy finding, PR #71), and
 * phaseAfterPoll still forbids stale Connected.
 */
internal fun pollIntervalMs(phase: String, elapsedMs: Long, connectedOnce: Boolean): Long {
    if (connectedOnce || phase == "connected") return 2_000L
    if (phase in listOf(
            "logged-out", "pair-code-error", "pair-code-expired",
            "pair-error", "error", "stream-replaced", "temporary-ban",
            "client-outdated"
        )
    ) return 2_000L
    return if (elapsedMs < 30_000L) 500L else 2_000L
}

/**
 * Reconnect-start gate (Lucy finding, PR #71): the fast 500 ms chip
 * poll shares its loop with the reconnect trigger, so without this
 * gate nativeStart attempts would run four times as often as the
 * old steady 2 s loop. Status checks stay fast; a start attempt is
 * allowed at most once per [RESTART_MIN_INTERVAL_MS] (the pre-fast-
 * poll cadence), and only while the session is starting/disconnected.
 * [msSinceLastStart] is measured from the last attempt's completion.
 */
internal const val RESTART_MIN_INTERVAL_MS: Long = 2_000L

internal fun shouldRestartSession(phase: String, msSinceLastStart: Long): Boolean =
    phase in listOf("starting", "disconnected") &&
        msSinceLastStart >= RESTART_MIN_INTERVAL_MS

/** Session health card: connected/resuming/terminal, no phone shown. */
@Composable
fun SessionHealthCard() {
    val context = LocalContext.current
    val dbPath = remember { File(context.filesDir, "wa-spike-session.db").absolutePath }
    var phase by rememberSaveable { mutableStateOf(WhatsAppPhaseCache.lastKnown) }
    var diag by remember { mutableStateOf("") }
    var attempts by remember { mutableStateOf(0) }
    var showPairing by remember { mutableStateOf(false) }
    var startError by remember { mutableStateOf<String?>(null) }
    val prefs = remember { context.getSharedPreferences("rust_post", Context.MODE_PRIVATE) }
    var lastConnected by remember { mutableStateOf(prefs.getString("last_connected", null)) }
    LaunchedEffect(Unit) {
        val sr = withContext(Dispatchers.IO) { SessionStartGuard.run { nativeCall { WaSpike.nativeStart(dbPath, "") } } }
        startError = when (sr) {
            NativeResult.LibMissing -> "WhatsApp library missing"
            is NativeResult.Failed -> "WhatsApp start failed"
            is NativeResult.Ok -> null
        }
        while (true) {
            val res = withContext(Dispatchers.IO) { nativeCall { WaSpike.nativeState() } }
            if (res is NativeResult.LibMissing) startError = "WhatsApp library missing"
            val raw = (res as? NativeResult.Ok)?.value ?: ""
            phase = phaseAfterPoll(kv(raw, "phase"))
            WhatsAppPhaseCache.lastKnown = phase
            if (res is NativeResult.Ok) {
                attempts = kv(raw, "restart_attempts")?.toIntOrNull() ?: 0
                diag = "age=${kv(raw, "phase_age_s") ?: "?"}s attempts=${kv(raw, "restart_attempts") ?: "?"} connect=${kv(raw, "connect_attempts") ?: "?"} disc=${kv(raw, "disconnect_count") ?: "?"} recon=${kv(raw, "reconnect_count") ?: "?"} reason=${kv(raw, "last_disconnect_reason") ?: ""} next=${kv(raw, "next_restart_s") ?: "?"} err=${kv(raw, "error") ?: ""}"
            }
            if (phase in listOf("starting", "disconnected")) {
                // Bounded trigger: native decides stuck by phase-age,
                // attempt cap and backoff; reuse is a no-op before that.
                withContext(Dispatchers.IO) {
                    SessionStartGuard.run { nativeCall { WaSpike.nativeStart(dbPath, "") } }
                }
            }
            if (phase == "connected") { startError = null
                lastConnected = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())
                prefs.edit().putString("last_connected", lastConnected).apply()
            }
            delay(2_000)
        }
    }
    val label = startError ?: when (phase) {
        "connected" -> "WhatsApp connected"
        "checking" -> "Checking connection"
        "pair-code-pending" -> "Pairing code waiting"
        "stream-replaced" -> "Session replaced on another device"
        "stream-error" -> "WhatsApp stream error"
        "connect-failure" -> "WhatsApp connection failed"
        "temporary-ban" -> "WhatsApp temporarily restricted"
        "client-outdated" -> "WhatsApp client outdated"
        "logged-out", "pair-code-error", "pair-code-expired", "pair-error", "error" -> "WhatsApp needs pairing"
        "starting", "disconnected" -> "WhatsApp resuming…"
        else -> "WhatsApp status unknown"
    }
    Surface(color = ObsidianCard, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(label, color = TextPrimary, fontWeight = FontWeight.Bold)
            if ((phase in listOf("starting", "disconnected") && attempts >= 1) || phase in listOf("logged-out","pair-error","pair-code-error","pair-code-expired","connect-failure","error","not-started")) {
                TextButton(onClick = { showPairing = true }) { Text("Link WhatsApp") }
            }
            val scope = rememberCoroutineScope()
            TextButton(onClick = {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        DeliveryMemory.clear(context)
                        val r = nativeCall { WaSpike.nativeLogout() }
                        val deleted = listOf("", "-wal", "-shm", "-journal").all {
                            val f = java.io.File(dbPath + it); !f.exists() || f.delete()
                        }
                        r is NativeResult.Ok && deleted
                    }
                    startError = if (ok) null else "Logout failed"
                    if (ok) showPairing = true
                }
            }) { Text("Logout / re-link") }
            if (showPairing) RustPostDialog(emptyList(), { showPairing = false }, pairingOnly = true)
            Text(
                "Phase: $phase · $diag" + if (lastConnected != null) " · Last connected $lastConnected" else "",
                color = TextSecondary, fontSize = 13.sp
            )
        }
    }
}

object SessionStartGuard {
    private val mutex = Mutex()
    suspend fun <T> run(block: suspend () -> T): T = mutex.withLock { block() }
}

/**
 * Check-for-updates as an inline Settings row (Account/App/About
 * sections, updates inline — Friday's call, Jarvis accepted): same
 * release check as the old dialog card, status/download expand under
 * the row, no sub-page. Colours mirror CapCraft's Settings rows.
 */
@Composable
fun UpdateSettingsRow() {
    val context = LocalContext.current
    var status by remember { mutableStateOf<String?>(null) }
    var apkUrl by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val ink = Color(0xFF161823)
    val muted = Color(0xff606970)
    val hairline = Color(0xFFECECEE)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp)
                .clickable(onClick = {
                    apkUrl = null; generation++; val gen = generation
                    scope.launch {
                        status = "Checking for updates…"
                        val json = withContext(Dispatchers.IO) {
                            runCatching { val c = java.net.URL("https://api.github.com/repos/banishwor/claristatus/releases?per_page=20").openConnection() as java.net.HttpURLConnection; c.connectTimeout=8000; c.readTimeout=8000; c.setRequestProperty("User-Agent","ClariStatus"); c.inputStream.bufferedReader().readText() }.getOrNull()
                        }
                        if (gen != generation) return@launch
                        if (json == null) { status = "Update check failed — try manual download"; return@launch }
                        val segs = Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").findAll(json).toList()
                        val releases = segs.mapIndexed { i, m -> Triple(m.groupValues[1], json.substring(m.range.first, segs.getOrNull(i+1)?.range?.first ?: json.length).let { com.claristatus.app.domain.UpdateChecker.isDraftSegment(it) }, json.substring(m.range.first, segs.getOrNull(i+1)?.range?.first ?: json.length)) }
                        val best = releases.filter { !it.second }.maxByOrNull { com.claristatus.app.domain.UpdateChecker.releaseNumber(it.first) ?: -1 }
                        val tag = best?.first ?: ""
                        val vc = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }.getOrNull()?.takeIf { it in 1 until Int.MAX_VALUE.toLong() }?.toInt()
                        if (best != null && vc != null && com.claristatus.app.domain.UpdateChecker.isNewer(tag, vc)) {
                            apkUrl = com.claristatus.app.domain.UpdateChecker.apkAssetUrl(best.third)
                            status = if (apkUrl != null) "Update available: $tag" else "Update found but download unavailable — try manual download"
                        } else status = if (best != null && vc != null && com.claristatus.app.domain.UpdateChecker.isValidTag(tag)) "Up to date" else "Update check failed — unrecognised release"
                    }
                })
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Check for updates", color = ink, fontSize = 16.sp)
                status?.let { Text(it, color = muted, fontSize = 13.sp) }
            }
            Text(if (status?.startsWith("Update check failed") == true) "Retry" else "›",
                color=Color(0xff007b51),fontSize=16.sp)
        }
        if (status?.startsWith("Update found but download unavailable") == true) {
            TextButton(onClick = {
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/banishwor/claristatus/releases"))) }
                    .onFailure { status = "Update check failed — no browser available" }
            },modifier=Modifier.padding(start=12.dp)) { Text("View releases",color=Color(0xff007b51)) }
        }
        apkUrl?.let { url ->
            TextButton(onClick = {
                // Browser download + system installer prompt; never silent.
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
                    .onFailure { status = "Update check failed — no browser available" }
            }, modifier = Modifier.padding(start = 12.dp)) { Text("Download update") }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(hairline))
    }
}

/** Converted copies can be reposted but cannot reopen an editing timeline. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConversionTiles(
    query: String,
    items: List<com.claristatus.app.domain.RecentProject>,
    onChange: (List<com.claristatus.app.domain.RecentProject>) -> Unit
) {
    val context = LocalContext.current
    var repost by remember { mutableStateOf<com.claristatus.app.domain.RecentProject?>(null) }
    var deleting by remember { mutableStateOf<com.claristatus.app.domain.RecentProject?>(null) }
    if (items.isEmpty()) return
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=16.dp)) {
        items.filter { it.label.contains(query,true) }.forEach { copy ->
            item(key=copy.id) {
                val file = remember(copy) { File(copy.convertedPath) }
                val thumb by produceState<Bitmap?>(null,copy.convertedPath) {
                    value = runCatching { ThumbnailExtractor.extractFrame(context,Uri.fromFile(file),0L,320,240) }.getOrNull()
                }
                val info by produceState<Triple<Int,Int,Long>?>(null,file) { value = probeVideo(file) }
                Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.width(104.dp).height(88.dp).clip(RoundedCornerShape(12.dp))
                        .background(Color(0xff25282c)).clickable { repost = copy }) {
                        thumb?.let { Image(it.asImageBitmap(),"Preview video",Modifier.fillMaxSize(),contentScale=ContentScale.Crop) }
                        info?.let {
                            Text(clockLabel(it.third*1000),color=Color.White,fontSize=12.sp,
                                modifier=Modifier.align(Alignment.BottomEnd).padding(5.dp)
                                    .background(Color(0xb3000000),RoundedCornerShape(5.dp)).padding(3.dp))
                        }
                    }
                    Column(Modifier.weight(1f).padding(start=12.dp)) {
                        Text(copy.label,color=Color(0xff191b20),fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(videoSummary(info,copy.sizeBytes ?: file.length()),color=Color(0xff62666e),fontSize=13.sp)
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Button(onClick={ repost=copy },modifier=Modifier.weight(1f).heightIn(min=48.dp),
                                contentPadding=PaddingValues(6.dp),shape=RoundedCornerShape(14.dp),
                                colors=ButtonDefaults.buttonColors(containerColor=Color(0xffb7f7d5),contentColor=Color.Black)) {
                                Text("Repost")
                            }
                            IconButton(onClick={ deleting=copy }) {
                                Icon(Icons.Default.Delete,"Delete converted video",tint=Color(0xffca2626))
                            }
                        }
                    }
                }
                HorizontalDivider(color=Color(0xffeeeeee))
            }
        }
    }
    repost?.let { item ->
        RustPostDialog(parts = listOf(RustPostPart(File(item.convertedPath), 0L, 0, 0)),
            onDismiss = { repost = null })
    }
    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete conversion?") },
            text = { Text("Deletes the converted copy of ${item.label}. The original is kept.") },
            confirmButton = {
                TextButton(onClick = {
                    com.claristatus.app.domain.RecentProjects.delete(context, item.id)
                    onChange(com.claristatus.app.domain.RecentProjects.list(context))
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
}
