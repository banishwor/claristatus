package com.claristatus.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
 * width/height probed from the converted file. The one manual field
 * left is recipients: the harness API takes an explicit list and does
 * not expose the synced audience, so the last-used list is persisted
 * and prefilled. Audience evidence stays counts-only; native refuses
 * the post itself when the audience is unobserved or unresolved.
 */
@Composable
fun RustPostDialog(
    parts: List<RustPostPart>,
    onDismiss: () -> Unit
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
    var recipientsCsv by remember {
        mutableStateOf(prefs.getString("recipients", "") ?: "")
    }
    var startResult by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var stateRaw by remember { mutableStateOf("") }
    var audienceRaw by remember { mutableStateOf("") }
    var posting by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<String>>(emptyList()) }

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
            nativeCall { WaSpike.nativeStart(dbPath, "") }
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
    val audienceObserved = kv(audienceRaw, "audience_observed") == "true"
    val failClosed = kv(audienceRaw, "fail_closed") != "false"
    val audienceMode = kv(audienceRaw, "audience_mode") ?: "unknown"
    val audienceCount = kv(audienceRaw, "audience_user_count") ?: "?"
    val canPost = !libMissing && !posting && connected &&
        audienceObserved && !failClosed && recipientsCsv.isNotBlank()

    Dialog(onDismissRequest = { if (!posting) onDismiss() }) {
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
                    "Post to WhatsApp Status",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (parts.size == 1) "Converted file posts as-is."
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
                                    nativeCall { WaSpike.nativeStart(dbPath, phone) }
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
                    // Connected: audience guard, fail-closed, counts only.
                    Text(
                        "Connected. Audience: $audienceMode, $audienceCount people",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    if (!audienceObserved || failClosed) {
                        Text(
                            "Audience not confirmed yet — posting stays " +
                                "blocked until it is (fail-closed).",
                            color = WarningYellow,
                            fontSize = 13.sp
                        )
                    }
                    OutlinedTextField(
                        value = recipientsCsv,
                        onValueChange = { recipientsCsv = it },
                        label = { Text("Recipients CSV (phone digits)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            posting = true
                            results = emptyList()
                            prefs.edit()
                                .putString("recipients", recipientsCsv).apply()
                            scope.launch {
                                val out = mutableListOf<String>()
                                // Sequential, in part order; stop at the
                                // first failure so a retry never duplicates
                                // a part that already landed.
                                for ((index, part) in parts.withIndex()) {
                                    val evidence = postPart(
                                        context, part, recipientsCsv
                                    )
                                    out += "Part ${index + 1}/${parts.size}: $evidence"
                                    results = out.toList()
                                    if (evidence.startsWith("error")) break
                                }
                                posting = false
                            }
                        },
                        enabled = canPost,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldPrimary,
                            contentColor = ObsidianBackground
                        )
                    ) {
                        Text(
                            if (posting) "Posting…" else "Post to Status",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                results.forEach { MonoText(it) }

                TextButton(
                    onClick = onDismiss,
                    enabled = !posting,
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
private suspend fun postPart(
    context: Context,
    part: RustPostPart,
    recipientsCsv: String
): String {
    val thumbFile = File(context.cacheDir, "rust-post-thumb.jpg")
    val thumbOk = writeThumbnail(context, part.file, thumbFile)
    if (!thumbOk) return "error: could not extract thumbnail"

    val probed = probeVideo(part.file)
    val width = probed?.first ?: part.width
    val height = probed?.second ?: part.height
    val durationS = ((probed?.third ?: part.durationMs) / 1000L)
        .toInt().coerceAtLeast(1)

    val result = withContext(Dispatchers.IO) {
        nativeCall {
            WaSpike.nativePostVideoStatus(
                part.file.absolutePath,
                thumbFile.absolutePath,
                durationS,
                "",
                recipientsCsv,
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

/** (width, height, durationMs) from the converted file, or null. */
private suspend fun probeVideo(file: File): Triple<Int, Int, Long>? =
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
