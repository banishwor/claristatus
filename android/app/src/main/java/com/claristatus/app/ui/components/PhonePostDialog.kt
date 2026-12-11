package com.claristatus.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import com.claristatus.app.ui.theme.ObsidianSurface
import com.claristatus.app.ui.theme.TextPrimary
import com.claristatus.app.ui.theme.TextSecondary
import com.claristatus.spike.WaSpike
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Minimal combined convert+post route (Bani, 2026-12-11): the converted
 * file posts directly from the phone via the whatsapp-rust core. Pair
 * once by code, session persists in app-private sqlite (debug manifest
 * allowBackup=false), audience gate stays fail-closed in native.
 * Thumbnail, duration and dimensions come from the converted file —
 * nothing for the user to type except numbers.
 */
private fun nativeCall(block: () -> String): String = try {
    block()
} catch (e: UnsatisfiedLinkError) {
    "error: native lib missing in this build"
} catch (e: ExceptionInInitializerError) {
    "error: native lib missing in this build"
} catch (e: NoClassDefFoundError) {
    "error: native lib missing in this build"
} catch (e: Exception) {
    "error: ${e.message ?: e.javaClass.simpleName}"
}

private fun kv(raw: String, key: String): String? =
    raw.split(' ').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')

private data class FileFacts(val width: Int, val height: Int, val durationS: Int, val thumbPath: String)

/** Read dims/duration from the converted file and write a JPEG thumbnail. */
private fun prepareFile(context: Context, file: File): FileFacts {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.absolutePath)
        var width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        var height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rotation == 90 || rotation == 270) {
            val tmp = width; width = height; height = tmp
        }
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        require(width > 0 && height > 0) { "converted file has no readable dimensions" }
        require(durationMs > 0) { "converted file has no readable duration" }

        val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ?: retriever.frameAtTime
            ?: error("could not extract thumbnail frame")
        val thumbWidth = 320
        val thumbHeight = (thumbWidth.toFloat() * frame.height / frame.width).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(frame, thumbWidth, thumbHeight, true)
        val thumbFile = File(context.cacheDir, "phone-post-thumb.jpg")
        FileOutputStream(thumbFile).use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        }
        if (scaled !== frame) scaled.recycle()
        frame.recycle()
        return FileFacts(width, height, ((durationMs + 999) / 1000).toInt(), thumbFile.absolutePath)
    } finally {
        try { retriever.release() } catch (_: Exception) {}
    }
}

@Composable
fun PhonePostDialog(
    file: File,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("phone_post", Context.MODE_PRIVATE) }
    val dbPath = remember { File(context.filesDir, "wa-session.db").absolutePath }

    var ownPhone by remember { mutableStateOf(prefs.getString("own_phone", "") ?: "") }
    var recipients by remember { mutableStateOf(prefs.getString("recipients", "") ?: "") }
    var stateRaw by remember { mutableStateOf("") }
    var audienceRaw by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var startResult by remember { mutableStateOf("") }
    var posting by remember { mutableStateOf(false) }
    var postResult by remember { mutableStateOf("") }
    var resumeTried by remember { mutableStateOf(false) }

    val phase = kv(stateRaw, "phase") ?: "—"
    val connected = phase == "connected"
    val audienceObserved = kv(audienceRaw, "audience_observed") == "true"
    val failClosed = kv(audienceRaw, "fail_closed") == "true"

    fun start(phoneDigits: String) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                nativeCall { WaSpike.nativeStart(dbPath, phoneDigits) }
            }
            startResult = result
        }
    }

    // Resume a persisted session automatically on open; poll state.
    LaunchedEffect(Unit) {
        if (!resumeTried && File(dbPath).exists()) {
            resumeTried = true
            start("")
        }
        while (true) {
            stateRaw = withContext(Dispatchers.IO) { nativeCall { WaSpike.nativeState() } }
            pairCode = withContext(Dispatchers.IO) { nativeCall { WaSpike.nativePairCode() } }
                .takeUnless { it.startsWith("error:") } ?: ""
            audienceRaw = withContext(Dispatchers.IO) { nativeCall { WaSpike.nativeAudienceCounts() } }
            delay(1_000)
        }
    }

    Dialog(onDismissRequest = { if (!posting) onDismiss() }) {
        Surface(shape = RoundedCornerShape(24.dp), color = ObsidianSurface, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Post from phone", style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary, fontWeight = FontWeight.Bold)
                Text(
                    "Converted file posts directly to your WhatsApp status. No PC needed.",
                    color = TextSecondary, fontSize = 13.sp
                )
                Text("Phase: $phase", color = TextPrimary, fontWeight = FontWeight.Bold)
                val lastError = stateRaw.substringAfter(" error=", "")
                if (lastError.isNotEmpty()) {
                    Text("Last error: $lastError", color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                if (startResult.isNotEmpty() && startResult != "ok") {
                    Text(startResult, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }

                if (!connected) {
                    OutlinedTextField(
                        value = ownPhone,
                        onValueChange = { ownPhone = it.filter { c -> c.isDigit() } },
                        label = { Text("Your WhatsApp number, incl. country code") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                prefs.edit().putString("own_phone", ownPhone).apply()
                                start(ownPhone)
                            },
                            enabled = ownPhone.length in 11..15
                        ) { Text("Start pairing") }
                        OutlinedButton(onClick = { start("") }) { Text("Resume session") }
                    }
                    if (pairCode.isNotEmpty()) {
                        Text(pairCode, fontSize = 38.sp, fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace, color = TextPrimary)
                        Text(
                            "Enter it in WhatsApp > Linked devices > Link with phone number instead.",
                            color = TextSecondary, fontSize = 13.sp
                        )
                    }
                } else {
                    if (audienceRaw.isNotEmpty()) {
                        SelectionContainer {
                            Text(audienceRaw, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                                color = TextSecondary)
                        }
                    }
                    if (!audienceObserved || failClosed) {
                        Text(
                            "Audience not confirmed yet — posting stays blocked (fail-closed). Wait a few seconds.",
                            color = TextSecondary, fontSize = 13.sp
                        )
                    }
                    OutlinedTextField(
                        value = recipients,
                        onValueChange = { recipients = it.filter { c -> c.isDigit() || c == ',' } },
                        label = { Text("Recipient number(s), incl. country code, comma separated") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Recipients must match your WhatsApp status privacy audience; posting refuses otherwise.",
                        color = TextSecondary, fontSize = 12.sp
                    )
                    Button(
                        onClick = {
                            posting = true
                            postResult = ""
                            prefs.edit().putString("recipients", recipients).apply()
                            scope.launch {
                                postResult = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val facts = prepareFile(context, file)
                                        nativeCall {
                                            WaSpike.nativePostVideoStatus(
                                                file.absolutePath, facts.thumbPath,
                                                facts.durationS, "", recipients,
                                                facts.width, facts.height
                                            )
                                        }
                                    }.getOrElse { "error: ${it.message}" }
                                }
                                posting = false
                            }
                        },
                        enabled = !posting && audienceObserved && !failClosed && recipients.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (posting) "Posting…" else "Post status") }
                    if (postResult.isNotEmpty()) {
                        SelectionContainer {
                            Text(postResult, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                                color = TextPrimary)
                        }
                    }
                }

                TextButton(onClick = onDismiss, enabled = !posting) { Text("Close") }
            }
        }
    }
}
