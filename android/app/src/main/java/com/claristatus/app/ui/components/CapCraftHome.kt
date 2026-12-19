package com.claristatus.app.ui.components

import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Home to Bani's target design (14 Dec 2026, team vote 3/3): one
 * surface — light gradient at the top only with ClariStatus branding
 * and a small WhatsApp status top-right, Edit before you post cards,
 * conversions inside Recent projects, Tools grey boxes, big gradient
 * Quick Post pinned above the tab bar, tabs Home/Projects/Settings
 * with every setting inside the Settings tab. The library cannot
 * import the app, so HomeScreen exposes slots and this file supplies
 * them; no overlay is stacked on top (that was r14's failure).
 * Encode specs and the editor export handoff are untouched.
 */
@Composable
fun CapCraftHome(
    isLoadingMetadata: Boolean,
    onQuickConvert: () -> Unit,
    onEditorExported: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // Process-wide ready: activity recreation seeds from the flow
    // synchronously, so the home body never flashes the spinner again.
    val ready by EngineReady.state.collectAsState()
    var editor by remember { mutableStateOf<Triple<String, List<Uri>, String?>?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var linkOrigin by rememberSaveable { mutableStateOf<LinkOrigin?>(null) }
    val connection = homeConnection(rememberWhatsAppPhase())

    LaunchedEffect(Unit) {
        EngineReady.state.value = CapCraftEngine.init(context).await()
    }
    DisposableEffect(onEditorExported) {
        ClariStatusHandoff.update(
            android.content.Intent().putExtra(ClariStatusHandoff.EXTRA_HANDOFF, true)
        )
        ClariStatusHandoff.onExported = { path, autoConvert ->
            editor = null
            onEditorExported(path, autoConvert)
        }
        onDispose {
            ClariStatusHandoff.onExported = null
            ClariStatusHandoff.update(null)
        }
    }

    val header: @Composable () -> Unit = {
        HomeHeader(connection = connection, onStatusTap = { tab = 2 })
    }
    val quickPost: @Composable () -> Unit = {
        QuickPostButton(
            isLoadingMetadata = isLoadingMetadata,
            connection = connection,
            onClick = {
                when (connection.action) {
                    PostAction.PICK -> onQuickConvert()
                    PostAction.LINK -> linkOrigin = LinkOrigin.QUICK_POST
                    PostAction.WAIT -> Unit
                }
            }
        )
    }

    CapCraftTheme {
        val current = editor
        if (current != null && ready?.isSuccess == true) {
            Box(modifier.fillMaxSize()) {
                val picker: io.github.artcraftandroid.capcraft.ui.editor.MusicPicker = { length, scene, close, use ->
                    com.claristatus.app.music.MusicDialog(length, scene, close) { uri, choice ->
                        use(uri, choice.offsetUs, choice.png?.let { android.net.Uri.fromFile(it) })
                    }
                }
                CompositionLocalProvider(io.github.artcraftandroid.capcraft.ui.editor.LocalMusicPicker provides picker) {
                    EditorScreen(
                        path = current.first,
                        incoming = current.second,
                        then = current.third,
                        close = { editor = null }
                    )
                }
                MediaPickerHost()
            }
        } else if (settingsOpensWithoutEditor(tab, ready?.isSuccess == true)) {
            // Settings and WhatsApp linking must not depend on the editor engine:
            // render the app-side Settings surface until the engine
            // is ready, then the library Settings tab takes over.
            EditorIndependentSettings(
                connection = connection,
                editorFailed = ready?.isFailure == true,
                onLink = { linkOrigin = LinkOrigin.SETTINGS },
                onHome = { tab = 0 },
                modifier = modifier
            )
        } else when (val r = ready) {
            null -> HomeShell(header, quickPost, modifier) {
                CircularProgressIndicator(color = AccentCyan)
            }
            else -> r.fold(
                onSuccess = {
                    Box(modifier.fillMaxSize()) {
                        HomeScreen(
                            shared = emptyList(),
                            consumeShared = {},
                            open = { path, incoming, then ->
                                editor = Triple(path, incoming, then)
                            },
                            tab = tab,
                            onTabChange = { tab = it },
                            header = header,
                            conversionTiles = { ConversionTiles() },
                            homeBottom = quickPost,
                            settingsAccount = {
                                AccountSettingsRows(
                                    connection = connection,
                                    onLink = { linkOrigin = LinkOrigin.SETTINGS }
                                )
                            },
                            hasSettingsAccount = true,
                            settingsApp = { UpdateSettingsRow() },
                            aboutContent = { AboutClariStatus() }
                        )
                        MediaPickerHost()
                    }
                },
                onFailure = {
                    // Editor engine failed: Quick Post must not be
                    // blocked by editing, and Settings/Link stay
                    // reachable via the chip (tab 2 renders
                    // EditorIndependentSettings above).
                    HomeShell(header, quickPost, modifier) {
                        Text(
                            "The editor could not start. Quick Post still works.",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            )
        }
    }
    if (linkOrigin != null) {
        RustPostDialog(
            emptyList(),
            onDismiss = { linkOrigin = null },
            pairingOnly = true,
            onLinked = {
                val resume = linkOrigin.resumesQuickPost()
                linkOrigin = null
                if (resume) onQuickConvert()
            }
        )
    }
}

internal enum class PostAction { PICK, LINK, WAIT }
internal enum class LinkOrigin { SETTINGS, QUICK_POST }

internal fun LinkOrigin?.resumesQuickPost() = this == LinkOrigin.QUICK_POST

internal enum class HomeConnection(
    val label: String,
    val action: PostAction,
    val linkLabel: String? = null
) {
    CONNECTED("Connected", PostAction.PICK),
    UNLINKED("Link WhatsApp", PostAction.LINK, "Link WhatsApp"),
    PAIRING("Pairing…", PostAction.LINK, "Continue pairing"),
    RETRY("Pairing failed", PostAction.LINK, "Retry pairing"),
    EXPIRED("Code expired", PostAction.LINK, "Request new code"),
    FAILED("Connection failed", PostAction.LINK, "Reconnect WhatsApp"),
    RESUMING("Resuming…", PostAction.WAIT),
    CHECKING("Checking…", PostAction.WAIT),
    RESTRICTED("Temporarily restricted", PostAction.WAIT),
    OUTDATED("Update required", PostAction.WAIT),
    REPLACED("Session replaced", PostAction.WAIT),
    STREAM_ERROR("Stream error", PostAction.WAIT),
    UNKNOWN("Status unavailable", PostAction.WAIT);

    val canStartPairing get() = action == PostAction.LINK && this != PAIRING
    val recoveryHelp get() = when (this) {
        REPLACED -> "Another session took over. Check Linked devices on your phone, then close and reopen ClariStatus."
        STREAM_ERROR -> "Check your network and reopen ClariStatus to reconnect."
        RESUMING -> "Check your internet connection and wait for the saved session to reconnect."
        OUTDATED -> "Check for a ClariStatus update before trying again."
        RESTRICTED -> "Wait until WhatsApp lifts the restriction before trying again."
        UNKNOWN -> "Check that this build includes WhatsApp support, then reopen ClariStatus."
        else -> null
    }
    val canLogout get() = this == CONNECTED
}

internal fun homeConnection(phase: String): HomeConnection = when (phase) {
    "connected" -> HomeConnection.CONNECTED
    "logged-out", "not-started" -> HomeConnection.UNLINKED
    "pair-code-pending" -> HomeConnection.PAIRING
    "pair-code-expired" -> HomeConnection.EXPIRED
    "pair-error", "pair-code-error" -> HomeConnection.RETRY
    "error", "connect-failure" -> HomeConnection.FAILED
    "starting", "disconnected" -> HomeConnection.RESUMING
    "checking" -> HomeConnection.CHECKING
    "temporary-ban" -> HomeConnection.RESTRICTED
    "client-outdated" -> HomeConnection.OUTDATED
    "stream-replaced" -> HomeConnection.REPLACED
    "stream-error" -> HomeConnection.STREAM_ERROR
    else -> HomeConnection.UNKNOWN
}

/**
 * True when Settings is selected but the editor engine has not
 * started successfully (still loading, or failed): the app-side
 * Settings surface renders instead of the editor-gated HomeScreen,
 * so the chip always opens something.
 */
internal fun settingsOpensWithoutEditor(tab: Int, editorSucceeded: Boolean): Boolean =
    tab == 2 && !editorSucceeded

/**
 * Settings without the editor engine (Lucy finding, PR #70): the
 * same Account / App / About rows the library Settings tab hosts,
 * composed app-side so an unlinked install can link WhatsApp even
 * when the editor is still starting or failed to start. No editor
 * native calls are made here. Once the engine is ready the library
 * Settings tab (with Clear cache) replaces this surface.
 */
@Composable
private fun EditorIndependentSettings(
    connection: HomeConnection,
    editorFailed: Boolean,
    onLink: () -> Unit,
    onHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onHome)
    val dark = isSystemInDarkTheme()
    val ink = if (dark) Color(0xFFF2F2F2) else Color(0xFF161823)
    val muted = if (dark) Color(0xFF9A9BA1) else Color(0xFF8A8B91)
    Column(
        modifier.fillMaxSize()
            .background(if (dark) Color.Black else Color.White)
            .statusBarsPadding().navigationBarsPadding()
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onHome) { Text("‹ Home", color = ink) }
            Text(
                "Settings", color = ink, fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Column(
            Modifier.fillMaxWidth().weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                if (editorFailed) {
                    "The editor could not start. Quick Post and " +
                        "WhatsApp linking still work."
                } else {
                    "The editor is still starting. WhatsApp linking " +
                        "already works."
                },
                color = muted, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            SettingsSectionNative("Account")
            AccountSettingsRows(connection = connection, onLink = onLink)
            SettingsSectionNative("App")
            UpdateSettingsRow()
            SettingsSectionNative("About")
            LicencesRows()
            Box(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                AboutClariStatus()
            }
        }
    }
}

/** Muted section label matching the library Settings tab. */
@Composable
private fun SettingsSectionNative(label: String) {
    val muted = if (isSystemInDarkTheme()) Color(0xFF9A9BA1) else Color(0xFF8A8B91)
    Text(
        label, color = muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 4.dp)
    )
}

/**
 * Licences from the shipped assets, expandable in place, so the
 * AGPL notices stay reachable while the editor engine is down
 * (the library Licences page is editor-gated with the rest).
 */
@Composable
private fun LicencesRows() {
    val context = LocalContext.current
    val files = remember {
        runCatching { context.assets.list("licences")?.sorted().orEmpty() }
            .getOrDefault(emptyList())
    }
    var expanded by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<String?>(null) }
    val muted = if (isSystemInDarkTheme()) Color(0xFF9A9BA1) else Color(0xFF8A8B91)
    SettingsRowNative(label = "Licences", value = null) {
        expanded = !expanded
        if (!expanded) open = null
    }
    if (expanded) {
        if (files.isEmpty()) {
            Text(
                "No licence files found.", color = muted, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            )
        }
        files.forEach { file ->
            SettingsRowNative(label = file, value = null) {
                open = if (open == file) null else file
            }
            if (open == file) {
                val text = remember(file) {
                    runCatching {
                        context.assets.open("licences/$file")
                            .bufferedReader().readText()
                    }.getOrDefault("")
                }
                SelectionContainer {
                    Text(
                        text, color = muted, fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

/** Engine readiness for the process; survives activity recreation. */
private object EngineReady {
    val state = MutableStateFlow<Result<Unit>?>(null)
}

private val AccentCyan = Color(0xFF00CAE0)
private val HeroGradient = Brush.linearGradient(
    listOf(Color(0xFF27B9D9), Color(0xFF5C9CF0), Color(0xFF8B7CF2))
)

/** Shell shown before the engine is ready (or if it fails): branding,
 * status and Quick Post compose immediately, body catches up. */
@Composable
private fun HomeShell(
    header: @Composable () -> Unit,
    quickPost: @Composable () -> Unit,
    modifier: Modifier,
    body: @Composable () -> Unit
) {
    Column(modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().background(HeroGradient)
                .statusBarsPadding().padding(bottom = 24.dp)
        ) { header() }
        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp),
            contentAlignment = Alignment.Center) { body() }
        quickPost()
    }
}

/** Branding + badge left, WhatsApp status top-right. Two rows so
 * the chip never squeezes the title/badge at font scale 1.3. */
@Composable
private fun HomeHeader(connection: HomeConnection, onStatusTap: () -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    val showTagline = fontScale <= 1.15f
    // At font scale 1.3 the title + chip at full sp widths exceed the
    // 328dp row (run 49459994554: "ClariStat…" beside the chip), so
    // cap their effective size near the normal-scale size instead of
    // ellipsising the brand. Slightly under the normal sizes, since
    // title + chip exactly fill the row at scale 1.0.
    val titleSp = if (showTagline) 21f else 20f / fontScale
    val chipSp = if (showTagline) 13f else 12.5f / fontScale
    val badgeSp = if (showTagline) 11f else 11f / fontScale
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "ClariStatus", color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = titleSp.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            WhatsAppStatus(connection = connection, labelSp = chipSp, onClick = onStatusTap)
        }
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showTagline) {
                Text(
                    "Clear status, full quality",
                    color = Color.White.copy(alpha = 0.92f), fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
            }
            Surface(color = Color(0xFF25D366), shape = RoundedCornerShape(10.dp)) {
                // Near-black on WhatsApp green (86ec912); 8e94c52's
                // header rewrite accidentally restored white here.
                Text(
                    "1080p • Full quality", color = Color(0xFF0B141A),
                    fontSize = badgeSp.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun WhatsAppStatus(connection: HomeConnection, labelSp: Float = 13f, onClick: () -> Unit) {
    val label = when (connection) {
        HomeConnection.CONNECTED, HomeConnection.CHECKING, HomeConnection.RESUMING ->
            "WhatsApp · ${connection.label}"
        else -> connection.label
    }
    val fullLabel = if (label.contains("WhatsApp")) label else "WhatsApp $label"
    val dot = if (connection == HomeConnection.CONNECTED) Color(0xFF25D366) else Color(0xFFFFC107)
    Surface(
        color = Color.White.copy(alpha = 0.25f),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.heightIn(min = 44.dp)
            .semantics(mergeDescendants = true) { contentDescription = fullLabel }
            .clickable(onClickLabel = fullLabel, onClick = onClick)
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(color = dot, shape = RoundedCornerShape(4.dp),
                modifier = Modifier.size(8.dp)) {}
            Text(
                label, color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = labelSp.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Big gradient Quick Post, pinned above the tab bar on Home only
 * (daily driver; scroll-end would bury it). Single-line label;
 * the font-scale 1.3 screenshot is the proof it does not clip.
 * Pairing started here continues into the video picker on success.
 */
@Composable
private fun QuickPostButton(
    isLoadingMetadata: Boolean,
    connection: HomeConnection,
    onClick: () -> Unit
) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp))
            .background(HeroGradient)
            .clickable(enabled = !isLoadingMetadata && connection.action != PostAction.WAIT, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isLoadingMetadata) {
                    CircularProgressIndicator(
                        color = Color.White, strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    if (isLoadingMetadata) "Reading video…" else "Quick Post",
                    color = Color.White, fontWeight = FontWeight.Bold,
                    fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (!isLoadingMetadata) {
                Text(
                    if (connection == HomeConnection.CONNECTED) "Convert • HD status" else connection.label,
                    color = if (connection != HomeConnection.CONNECTED) Color(0xFFFFE082) else Color.White.copy(alpha = 0.92f),
                    fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1
                )
            }
        }
    }
}

/** Account section rows for the Settings tab, in CapCraft row anatomy. */
@Composable
private fun AccountSettingsRows(connection: HomeConnection, onLink: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmLogout by remember(connection) { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val dbPath = remember { File(context.filesDir, "wa-spike-session.db").absolutePath }
    if (connection != HomeConnection.UNLINKED) {
        SettingsRowNative(label = "WhatsApp", value = connection.label, onClick = null)
    }
    connection.recoveryHelp?.let { help ->
        var showHelp by remember(connection) { mutableStateOf(false) }
        SettingsRowNative(label = "Connection help", value = null) { showHelp = true }
        if (showHelp) AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text(connection.label) },
            text = { Text(help) },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text("OK") } }
        )
    }
    connection.linkLabel?.let { label ->
        SettingsRowNative(label = label, value = null, onClick = onLink)
    }
    if (connection.canLogout) {
        SettingsRowNative(label = "Logout / re-link", value = null) { confirmLogout = true }
    }
    message?.let {
        Text(it, color = Color(0xFFFF4D4F), fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
    }
    if (connection.canLogout && confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Logout / re-link WhatsApp?") },
            text = {
                Text(
                    "This clears the saved WhatsApp session on this phone. " +
                        "To post to Status again, you'll need to pair (link) " +
                        "WhatsApp again. Your projects and conversions are kept."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            DeliveryMemory.clear(context)
                            val r = nativeCall { WaSpike.nativeLogout() }
                            val deleted = listOf("", "-wal", "-shm", "-journal").all {
                                val f = File(dbPath + it); !f.exists() || f.delete()
                            }
                            r is NativeResult.Ok && deleted
                        }
                        if (ok) onLink() else message = "Logout failed"
                    }
                }) { Text("Logout", color = Color(0xFFFF4D4F)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("Cancel") }
            }
        )
    }
}

/** One Settings row matching CapCraft's SettingRow (60dp, hairline). */
@Composable
private fun SettingsRowNative(label: String, value: String?, onClick: (() -> Unit)?) {
    val dark = isSystemInDarkTheme()
    val ink = if (dark) Color(0xFFF2F2F2) else Color(0xFF161823)
    val muted = if (dark) Color(0xFF9A9BA1) else Color(0xFF8A8B91)
    val hairline = if (dark) Color(0xFF2A2A2E) else Color(0xFFECECEE)
    Column(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = ink, fontSize = 16.sp, modifier = Modifier.weight(1f))
            if (!value.isNullOrEmpty()) Text(value, color = muted, fontSize = 15.sp)
            if (onClick != null && value == null) Text("›", color = muted, fontSize = 20.sp)
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(hairline))
    }
}

/** Merged About: ClariStatus first, CapCraft credit inside. */
@Composable
private fun AboutClariStatus() {
    val context = LocalContext.current
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
    }
    val dark = isSystemInDarkTheme()
    val ink = if (dark) Color(0xFFF2F2F2) else Color(0xFF161823)
    val muted = if (dark) Color(0xFF9A9BA1) else Color(0xFF8A8B91)
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("ClariStatus", color = ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Version $version", color = muted, fontSize = 13.sp)
        Spacer(Modifier.height(24.dp))
        Text(
            "Convert videos for WhatsApp Status at full quality and post " +
                "them directly from your phone.",
            color = muted, fontSize = 14.sp
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "The video editor is CapCraft, free software under the GNU " +
                "Affero General Public License, version 3 or later. Its " +
                "licence and notices are in Settings → Licences. " +
                "CapCraft is not affiliated with or endorsed by ByteDance " +
                "or CapCut.",
            color = muted, fontSize = 13.sp
        )
    }
}

/**
 * Polls the WhatsApp session phase; resumes a saved session once.
 * A cached connection must never enable logout or bypass pairing before a fresh poll.
 */
@Composable
private fun rememberWhatsAppPhase(): String {
    val context = LocalContext.current
    val dbPath = remember { File(context.filesDir, "wa-spike-session.db").absolutePath }
    var phase by remember { mutableStateOf("checking") }
    LaunchedEffect(Unit) {
        if (com.claristatus.app.BuildConfig.CONNECTION_WALK) {
            while (true) {
                phase = withContext(Dispatchers.IO) { walkPhase(context) }
                delay(300)
            }
        }
        suspend fun poll(): String {
            val res = withContext(Dispatchers.IO) { nativeCall { WaSpike.nativeState() } }
            val raw = (res as? NativeResult.Ok)?.value ?: return "unavailable"
            return phaseAfterPoll(kv(raw, "phase"))
        }
        // Do not publish not-started before resuming a saved DB. A fresh
        // install must never create a bot without a phone number.
        withContext(Dispatchers.IO) { resumeSavedSession(dbPath) }
        // Reconnect timing is separate from status polling (Lucy
        // finding, PR #71): polls may run every 500 ms, but start
        // attempts keep the old 2 s cadence, measured from the last
        // attempt's completion (the initial resume above counts).
        // Both timers read elapsedRealtime, not the wall clock, so a
        // clock correction cannot pause retries or stretch the
        // 30 s fast-poll window (Lucy finding, PR #71).
        var lastStartAt = SystemClock.elapsedRealtime()
        val pollStartedAt = SystemClock.elapsedRealtime()
        var connectedOnce = false
        while (true) {
            phase = poll()
            if (phase == "logged-out") withContext(Dispatchers.IO) { DeliveryMemory.clear(context) }
            WhatsAppPhaseCache.lastKnown = phase
            if (phase == "connected") connectedOnce = true
            if (shouldRestartSession(
                    phase, SystemClock.elapsedRealtime() - lastStartAt
                )
            ) {
                withContext(Dispatchers.IO) {
                    SessionStartGuard.run { nativeCall { WaSpike.nativeStart(dbPath, "") } }
                }
                lastStartAt = SystemClock.elapsedRealtime()
            }
            delay(pollIntervalMs(phase, SystemClock.elapsedRealtime() - pollStartedAt, connectedOnce))
        }
    }
    return phase
}


// Emulator UI data only. Never supplies credentials, native state or a posting result.
internal fun walkPhase(context: android.content.Context): String {
    check(com.claristatus.app.BuildConfig.CONNECTION_WALK)
    val file = File(context.filesDir, "connection-walk")
    return if (file.exists()) file.readText().trim() else "not-started"
}
