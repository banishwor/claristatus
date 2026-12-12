package com.claristatus.app.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.claristatus.app.ui.theme.*
import com.claristatus.spike.NativeResult
import com.claristatus.spike.WaSpike
import com.claristatus.spike.kv
import com.claristatus.spike.nativeCall
import io.github.artcraftandroid.capcraft.CapCraftEngine
import io.github.artcraftandroid.capcraft.ClariStatusHandoff
import io.github.artcraftandroid.capcraft.ui.CapCraftTheme
import io.github.artcraftandroid.capcraft.ui.common.MediaPickerHost
import io.github.artcraftandroid.capcraft.ui.editor.EditorScreen
import io.github.artcraftandroid.capcraft.ui.home.HomeScreen
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Approved UI spec (Bani, 12 Dec 2026): CapCraft's existing home screen
 * kept as-is underneath (projects, tools, editor unchanged), with our
 * needed buttons added on top — a big prominent Quick Convert button
 * and a WhatsApp status chip beside it — plus a Settings entry carrying
 * WhatsApp linking / logout-re-link and licences/about. Visible
 * branding is ClariStatus; the editor's own licence attribution stays
 * in Licences/About as AGPL requires.
 *
 * This is app-side only: the CapCraft library composables are embedded
 * unchanged, no submodule code is modified. Editor export keeps the
 * existing handoff: a finished export is delivered to
 * [onEditorExported] and feeds the existing convert pipeline, exactly
 * as the previous Edit flow did. Encode specs are untouched.
 */
@Composable
fun CapCraftHome(
    isLoadingMetadata: Boolean,
    onQuickConvert: () -> Unit,
    onEditorExported: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var ready by remember { mutableStateOf<Result<Unit>?>(null) }
    var editor by remember { mutableStateOf<Triple<String, List<Uri>, String?>?>(null) }

    LaunchedEffect(Unit) {
        ready = CapCraftEngine.init(context).await()
    }
    // Editor export handoff, same contract as the library activity:
    // deliver the exported cache file to the convert pipeline once.
    DisposableEffect(onEditorExported) {
        ClariStatusHandoff.update(
            Intent().putExtra(ClariStatusHandoff.EXTRA_HANDOFF, true)
        )
        ClariStatusHandoff.onExported = { path ->
            editor = null
            onEditorExported(path)
        }
        onDispose {
            ClariStatusHandoff.onExported = null
            ClariStatusHandoff.update(null)
        }
    }

    CapCraftTheme {
        Box(modifier.fillMaxSize()) {
            when (val r = ready) {
                null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = AccentCyan)
                }
                else -> r.fold(
                    onSuccess = {
                        val current = editor
                        if (current == null) {
                            // The top bar is in-flow, not an overlay: its
                            // space is reserved above every tab, so it can
                            // never cover the Projects filters or the Me
                            // tab's first row. HomeScreen does not expose
                            // its tab, so reserving space on all tabs is
                            // the app-side way to keep them uncovered.
                            Column(Modifier.fillMaxSize()) {
                                HomeTopBar(
                                    isLoadingMetadata = isLoadingMetadata,
                                    onQuickConvert = onQuickConvert
                                )
                                Box(
                                    Modifier.weight(1f).fillMaxWidth()
                                        .consumeWindowInsets(WindowInsets.statusBars)
                                ) {
                                    HomeScreen(
                                        shared = emptyList(),
                                        consumeShared = {},
                                        open = { path, incoming, then ->
                                            editor = Triple(path, incoming, then)
                                        }
                                    )
                                    MediaPickerHost()
                                }
                            }
                        } else {
                            EditorScreen(
                                path = current.first,
                                incoming = current.second,
                                then = current.third,
                                close = { editor = null }
                            )
                            MediaPickerHost()
                        }
                    },
                    onFailure = {
                        // Editor engine failed: Quick Convert must not be
                        // blocked by editing, and Settings (linking,
                        // licences) stays reachable too — the same top
                        // bar carries both.
                        Column(Modifier.fillMaxSize()) {
                            HomeTopBar(
                                isLoadingMetadata = isLoadingMetadata,
                                onQuickConvert = onQuickConvert
                            )
                            Box(
                                Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "The editor could not start. Quick Convert still works.",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                )
            }
        }
    }
}

private val AccentCyan = Color(0xFF00CAE0)

@Composable
private fun QuickConvertButton(
    isLoadingMetadata: Boolean,
    onQuickConvert: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onQuickConvert,
        enabled = !isLoadingMetadata,
        modifier = modifier.height(56.dp),
        // Slimmer than the default 24dp sides so the label keeps room
        // in a weighted slot on a 360dp screen at font-scale 1.3.
        contentPadding = PaddingValues(horizontal = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = AccentCyan,
            contentColor = Color.Black
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        if (isLoadingMetadata) {
            CircularProgressIndicator(
                color = Color.Black,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "Reading video…",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                "Quick Convert",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Quick Convert + WhatsApp chip + Settings, added on top of the home. */
@Composable
private fun HomeTopBar(
    isLoadingMetadata: Boolean,
    onQuickConvert: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showSettings by remember { mutableStateOf(false) }
    var showPairing by remember { mutableStateOf(false) }
    val phase = rememberWhatsAppPhase()

    // Weighted slots + single-line ellipsis: Quick Convert, the chip
    // and the gear all stay fully on screen and tappable at 360dp
    // wide and font-scale 1.3; only label text may ellipsize.
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        QuickConvertButton(
            isLoadingMetadata,
            onQuickConvert,
            modifier = Modifier.weight(1.3f)
        )
        WhatsAppChip(
            phase = phase,
            modifier = Modifier.weight(1f),
            onClick = {
                // Connected: linking/logout lives in Settings.
                // Anything else: straight to linking.
                if (phase == "connected") showSettings = true else showPairing = true
            }
        )
        Surface(
            color = ObsidianCard,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, ObsidianBorder),
            modifier = Modifier.size(56.dp).clickable { showSettings = true }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.Settings,
                    contentDescription = "Settings",
                    tint = TextPrimary,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }

    if (showPairing) {
        RustPostDialog(emptyList(), { showPairing = false }, pairingOnly = true)
    }
    if (showSettings) {
        ClariStatusSettingsDialog(
            phase = phase,
            onDismiss = { showSettings = false },
            onLinkWhatsApp = {
                showSettings = false
                showPairing = true
            }
        )
    }
}

@Composable
private fun WhatsAppChip(phase: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // Short visible labels so the chip fits its weighted slot; the
    // full state stays as the accessibility description.
    val (label, fullLabel, dot) = when (phase) {
        "connected" -> Triple("Connected", "WhatsApp connected", EmeraldPrimary)
        "pair-code-pending" -> Triple("Pairing…", "Pairing code waiting", WarningYellow)
        "starting", "disconnected" -> Triple("Resuming…", "WhatsApp resuming", WarningYellow)
        "logged-out", "pair-code-error", "pair-code-expired", "pair-error", "error" ->
            Triple("Link WhatsApp", "Link WhatsApp", ErrorRed)
        else -> Triple("Link WhatsApp", "Link WhatsApp", TextSecondary)
    }
    Surface(
        color = ObsidianCard,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = modifier.height(56.dp)
            .clickable(onClickLabel = fullLabel, onClick = onClick)
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(color = dot, shape = RoundedCornerShape(4.dp), modifier = Modifier.size(8.dp)) {}
            Text(
                label,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Polls the WhatsApp session phase; resumes a saved session once. */
@Composable
private fun rememberWhatsAppPhase(): String {
    val context = LocalContext.current
    val dbPath = remember { File(context.filesDir, "wa-spike-session.db").absolutePath }
    var phase by remember { mutableStateOf("starting") }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            SessionStartGuard.run { nativeCall { WaSpike.nativeStart(dbPath, "") } }
        }
        while (true) {
            val res = withContext(Dispatchers.IO) { nativeCall { WaSpike.nativeState() } }
            val raw = (res as? NativeResult.Ok)?.value ?: ""
            phase = kv(raw, "phase") ?: "unknown"
            if (phase in listOf("starting", "disconnected")) {
                // Bounded trigger: native decides stuck by phase-age,
                // attempt cap and backoff; reuse is a no-op before that.
                withContext(Dispatchers.IO) {
                    SessionStartGuard.run { nativeCall { WaSpike.nativeStart(dbPath, "") } }
                }
            }
            delay(2_000)
        }
    }
    return phase
}

/**
 * Settings: WhatsApp linking, logout/re-link, licences, about.
 * Share and PC Companion routes are demoted, not removed: they stay
 * reachable from the success dialogs as secondary actions.
 */
@Composable
private fun ClariStatusSettingsDialog(
    phase: String,
    onDismiss: () -> Unit,
    onLinkWhatsApp: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val dbPath = remember { File(context.filesDir, "wa-spike-session.db").absolutePath }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = ObsidianSurface,
            border = BorderStroke(1.dp, ObsidianBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Settings", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, color = TextPrimary)
                when (page) {
                    "licences" -> LicencesPage { page = null }
                    "about" -> AboutPage(context) { page = null }
                    else -> {
                        SettingsRow(
                            if (phase == "connected") "WhatsApp connected" else "Link WhatsApp",
                            "Pair this phone for direct Status posting"
                        ) { onLinkWhatsApp() }
                        SettingsRow("Logout / re-link WhatsApp", "Clear the saved session and pair again") {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    val r = nativeCall { WaSpike.nativeLogout() }
                                    val deleted = listOf("", "-wal", "-shm", "-journal").all {
                                        val f = File(dbPath + it); !f.exists() || f.delete()
                                    }
                                    r is NativeResult.Ok && deleted
                                }
                                if (ok) onLinkWhatsApp() else message = "Logout failed"
                            }
                        }
                        SettingsRow("Licences", "Open-source licences and notices") { page = "licences" }
                        SettingsRow("About ClariStatus", "Version and credits") { page = "about" }
                        message?.let { Text(it, color = ErrorRed) }
                        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                            Text("Close", color = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsRow(title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        color = ObsidianCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ObsidianBorder),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(title, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(subtitle, color = TextSecondary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun LicencesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val files = remember {
        runCatching { context.assets.list("licences")?.sorted().orEmpty() }
            .getOrDefault(emptyList())
    }
    var selected by remember { mutableStateOf<String?>(null) }
    val text = remember(selected) {
        selected?.let { name ->
            runCatching {
                context.assets.open("licences/$name").bufferedReader().use { it.readText() }
            }.getOrDefault("Could not read $name")
        }
    }
    Text("Licences", fontWeight = FontWeight.Bold, color = TextPrimary)
    if (selected == null) {
        if (files.isEmpty()) Text("No licence files found.", color = TextSecondary)
        files.forEach { name ->
            Text(
                name,
                color = AccentCyan,
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { selected = name }
                    .padding(vertical = 12.dp)
                    .wrapContentHeight(Alignment.CenterVertically)
            )
        }
    } else {
        Text(selected!!, fontWeight = FontWeight.Bold, color = TextPrimary)
        Text(text.orEmpty(), color = TextSecondary, fontSize = 12.sp)
    }
    TextButton(onClick = { if (selected != null) selected = null else onBack() }) {
        Text("Back", color = TextSecondary)
    }
}

@Composable
private fun AboutPage(context: Context, onBack: () -> Unit) {
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
    }
    Text("About ClariStatus", fontWeight = FontWeight.Bold, color = TextPrimary)
    Text(
        "ClariStatus $version\n\n" +
            "Convert videos for WhatsApp Status at full quality and post " +
            "them directly from your phone.\n\n" +
            "The video editor is CapCraft (AGPL-3.0); its licence and " +
            "notices are in Settings → Licences.",
        color = TextSecondary
    )
    TextButton(onClick = onBack) { Text("Back", color = TextSecondary) }
}
