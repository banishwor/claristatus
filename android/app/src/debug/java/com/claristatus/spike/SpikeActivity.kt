package com.claristatus.spike

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.claristatus.app.ui.theme.ClariStatusTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Debug-only whatsapp-rust spike screen (src/debug — never in release).
 *
 * Wires Friday's WaSpike JNI surface for Bani's phone test: pair by
 * 8-digit code, watch phase/audience counts, post one video status and
 * read the evidence string back. No feature behaviour beyond harness
 * wiring; the audience gate stays fail-closed in native.
 *
 * The native .so is built locally and dropped into
 * src/debug/jniLibs/arm64-v8a/ (never committed). Without it this screen
 * shows a "native lib missing" state instead of crashing.
 */
class SpikeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ClariStatusTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    SpikeScreen()
                }
            }
        }
    }
}

/** Result of one guarded native call: value, or why it could not run. */
private sealed interface NativeResult {
    data class Ok(val value: String) : NativeResult
    data object LibMissing : NativeResult
    data class Failed(val message: String) : NativeResult
}

/**
 * WaSpike's init block calls System.loadLibrary, so a missing .so surfaces
 * as ExceptionInInitializerError on first touch and NoClassDefFoundError
 * after that. Catch both (plus UnsatisfiedLinkError for safety) so the
 * screen degrades to a message instead of a crash. Once init has failed
 * it cannot succeed again in this process — hence "restart the app".
 */
private fun nativeCall(block: () -> String): NativeResult = try {
    NativeResult.Ok(block())
} catch (e: UnsatisfiedLinkError) {
    NativeResult.LibMissing
} catch (e: ExceptionInInitializerError) {
    if (e.cause is UnsatisfiedLinkError) NativeResult.LibMissing
    else NativeResult.Failed("init failed: ${e.cause?.message ?: e.message}")
} catch (e: NoClassDefFoundError) {
    NativeResult.LibMissing
} catch (e: Exception) {
    NativeResult.Failed(e.message ?: e.javaClass.simpleName)
}

/** Pull one key out of a native "k=v k=v" string; null when absent. */
private fun kv(raw: String, key: String): String? =
    raw.split(' ').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')

@Composable
private fun SpikeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var libMissing by remember { mutableStateOf(false) }
    var version by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var startResult by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var stateRaw by remember { mutableStateOf("") }
    var audienceRaw by remember { mutableStateOf("") }

    var videoPath by remember { mutableStateOf("") }
    var thumbPath by remember { mutableStateOf("") }
    var thumbInfo by remember { mutableStateOf("") }
    var recipientsCsv by remember { mutableStateOf("") }
    var width by remember { mutableStateOf("1152") }
    var height by remember { mutableStateOf("1920") }
    var durationS by remember { mutableStateOf("") }
    var caption by remember { mutableStateOf("") }
    var posting by remember { mutableStateOf(false) }
    var postResult by remember { mutableStateOf("") }

    fun apply(result: NativeResult, onOk: (String) -> Unit) {
        when (result) {
            is NativeResult.Ok -> onOk(result.value)
            NativeResult.LibMissing -> libMissing = true
            is NativeResult.Failed -> onOk("error: ${result.message}")
        }
    }

    // Session DB: app-private filesDir; debug manifest sets
    // allowBackup=false so it (and its -wal/-shm sidecars) never leaves
    // the device via backup or transfer.
    val dbPath = remember {
        File(context.filesDir, "wa-spike-session.db").absolutePath
    }

    // Poll phase / pair code / audience counts once a second while the
    // screen is open. All native calls run off the main thread.
    LaunchedEffect(Unit) {
        apply(withContext(Dispatchers.IO) { nativeCall { WaSpike.nativeVersion() } }) {
            version = it
        }
        while (true) {
            val state = withContext(Dispatchers.IO) { nativeCall { WaSpike.nativeState() } }
            apply(state) { stateRaw = it }
            val code = withContext(Dispatchers.IO) { nativeCall { WaSpike.nativePairCode() } }
            apply(code) { pairCode = it }
            val audience =
                withContext(Dispatchers.IO) { nativeCall { WaSpike.nativeAudienceCounts() } }
            apply(audience) { audienceRaw = it }
            delay(1_000)
        }
    }

    fun start(phoneDigits: String) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                nativeCall { WaSpike.nativeStart(dbPath, phoneDigits) }
            }
            apply(result) { startResult = it }
        }
    }

    // Native needs real file paths, so picked content is copied into
    // cacheDir first. Paths stay editable for adb-pushed test files.
    fun copyPicked(uri: Uri, destName: String, onDone: (String) -> Unit) {
        scope.launch {
            // On failure the path stays empty (Post stays disabled) and the
            // error surfaces in the evidence area instead of posing as a path.
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dest = File(context.cacheDir, destName)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("could not open picked file")
                    dest.absolutePath
                }
            }
            result.onSuccess(onDone)
                .onFailure { onDone(""); postResult = "error: pick copy failed: ${it.message}" }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) copyPicked(uri, "spike-video.mp4") { videoPath = it } }

    val thumbPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) copyPicked(uri, "spike-thumb.jpg") { thumbPath = it } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("WhatsApp Rust Spike", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            "Debug only. Pair, watch the counts, post one status, " +
                "read the evidence. Quality verdict needs the received " +
                "file's numbers, not this screen.",
            fontSize = 13.sp
        )

        if (libMissing) {
            Text(
                "Native lib missing: libclaristatus_wa_spike.so is not in " +
                    "this build. Build it from spike/whatsapp-rust-harness/" +
                    "harness (cargo-ndk, arm64-v8a, API 26), drop it in " +
                    "android/app/src/debug/jniLibs/arm64-v8a/, rebuild, " +
                    "and restart the app.",
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold
            )
        } else if (version.isNotEmpty()) {
            MonoText("version: $version")
        }

        SectionTitle("1. Pair / resume")
        OutlinedTextField(
            value = phone,
            onValueChange = { phone = it.filter { c -> c.isDigit() } },
            label = { Text("Phone, digits incl. country code") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (phone.isNotEmpty() && phone.length !in 11..15) {
            Text(
                "Enter full international format, e.g. 91 + 10-digit number " +
                    "(11-15 digits). National format never yields a pair code."
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { start(phone) },
                // Full international format only: a national-format number
                // silently never yields a pair code (phase stuck starting).
                enabled = !libMissing && phone.length in 11..15
            ) { Text("Start pairing") }
            OutlinedButton(
                onClick = { start("") },
                enabled = !libMissing
            ) { Text("Resume session") }
        }
        if (startResult.isNotEmpty()) MonoText("start: $startResult")

        SectionTitle("2. State")
        val phase = kv(stateRaw, "phase") ?: "—"
        val remaining = kv(stateRaw, "pair_code_remaining_s")
        Text("Phase: $phase", fontWeight = FontWeight.Bold)
        if (pairCode.isNotEmpty()) {
            Text(
                "Pair code: $pairCode" +
                    (remaining?.let { "  (expires in ${it}s)" } ?: ""),
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                "Enter it in WhatsApp > Linked devices > Link with " +
                    "phone number instead.",
                fontSize = 13.sp
            )
        }
        if (stateRaw.isNotEmpty()) MonoText(stateRaw)

        SectionTitle("3. Audience (counts only, fail-closed)")
        if (audienceRaw.isNotEmpty()) MonoText(audienceRaw)
        Text(
            "Posting refuses in native while the audience is unobserved " +
                "or the mode is none/unknown/custom_list/close_friends.",
            fontSize = 13.sp
        )

        SectionTitle("4. Post video status")
        OutlinedTextField(
            value = videoPath,
            onValueChange = { videoPath = it },
            label = { Text("Video path (converted file)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedButton(onClick = { videoPicker.launch(arrayOf("video/*")) }) {
            Text("Pick video")
        }
        OutlinedTextField(
            value = thumbPath,
            onValueChange = { thumbPath = it },
            label = { Text("Thumbnail JPEG path (required)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { thumbPicker.launch(arrayOf("image/jpeg")) }) {
                Text("Pick thumbnail")
            }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            nativeCall { WaSpike.nativeThumbnailInfo(thumbPath) }
                        }
                        apply(result) { thumbInfo = it }
                    }
                },
                enabled = !libMissing && thumbPath.isNotEmpty()
            ) { Text("Check thumbnail") }
        }
        if (thumbInfo.isNotEmpty()) MonoText("thumbnail: $thumbInfo")

        OutlinedTextField(
            value = recipientsCsv,
            onValueChange = { recipientsCsv = it },
            label = { Text("Recipients CSV (phone digits, explicit list)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(width, { width = it }, "Width", Modifier.weight(1f))
            NumberField(height, { height = it }, "Height", Modifier.weight(1f))
            NumberField(durationS, { durationS = it }, "Duration s", Modifier.weight(1f))
        }
        OutlinedTextField(
            value = caption,
            onValueChange = { caption = it },
            label = { Text("Caption (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                posting = true
                postResult = ""
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        nativeCall {
                            WaSpike.nativePostVideoStatus(
                                videoPath,
                                thumbPath,
                                durationS.toIntOrNull() ?: 0,
                                caption,
                                recipientsCsv,
                                width.toIntOrNull() ?: 0,
                                height.toIntOrNull() ?: 0
                            )
                        }
                    }
                    apply(result) { postResult = it }
                    posting = false
                }
            },
            enabled = !libMissing && !posting &&
                videoPath.isNotEmpty() && thumbPath.isNotEmpty() &&
                recipientsCsv.isNotEmpty() &&
                (durationS.toIntOrNull() ?: 0) > 0 &&
                (width.toIntOrNull() ?: 0) > 0 &&
                (height.toIntOrNull() ?: 0) > 0
        ) { Text(if (posting) "Posting…" else "Post status") }
        if (postResult.isNotEmpty()) {
            SectionTitle("Evidence")
            MonoText(postResult)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun MonoText(text: String) {
    SelectionContainer {
        Text(text, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun NumberField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter { c -> c.isDigit() }) },
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = modifier
    )
}
