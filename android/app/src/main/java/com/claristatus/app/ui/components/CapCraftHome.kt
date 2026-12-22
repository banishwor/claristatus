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
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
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

/** The host owns connection state and Quick Post. CapCraft owns editing and projects. */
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
    // First-open onboarding incl. the risk notice (Bani final release
    // round): shown once until acknowledged, including on the first
    // launch after updating to a build with it. The onboarding key is
    // separate from the earlier risk-only ack so existing installs see
    // the welcome once; acknowledging sets both, so neither reappears.
    val riskPrefs = remember {
        context.getSharedPreferences("first_run", android.content.Context.MODE_PRIVATE)
    }
    var showRiskNotice by remember {
        mutableStateOf(!riskPrefs.getBoolean("onboarding_ack", false))
    }
    // Two steps: welcome first, then the risk notice on its own screen
    // with its own acknowledgment, so "I understand" can never be
    // tapped before the warning itself is the visible content (Lucy
    // #101 risk: at small screens / font130 the warning sat below four
    // scrolling sections while the button was always reachable).
    var onboardingStep by rememberSaveable { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var linkOrigin by rememberSaveable { mutableStateOf<LinkOrigin?>(null) }
    val connection = homeConnection(rememberWhatsAppPhase())
    com.claristatus.app.ui.theme.SystemBarContrast(editor == null)
    // Home draws behind the bars and applies its own vertical insets once.
    // The editor and other tabs retain the original scaffold padding.
    val homeModifier = if (tab == 0) Modifier.fillMaxSize().background(Color.White)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)) else Modifier.background(Color.White).then(modifier)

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
            null -> HomeShell(header, quickPost, homeModifier) {
                CircularProgressIndicator(color = AccentCyan)
            }
            else -> r.fold(
                onSuccess = {
                    Box(homeModifier.fillMaxSize()) {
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
                            dashboard = quickPost,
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
                    HomeShell(header, quickPost, homeModifier) {
                        Text(
                            "The editor could not start. Quick Post still works.",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            )
        }
    }
    if (showRiskNotice) {
        AlertDialog(
            // Not dismissible by tapping outside or Back: the notice
            // must be acknowledged explicitly, exactly once.
            onDismissRequest = {},
            title = {
                Text(
                    if (onboardingStep == 0) "Welcome to ClariStatus"
                    else "Before you start"
                )
            },
            text = {
              if (onboardingStep == 0) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OnboardingSection(
                        "Post Status in full quality",
                        "WhatsApp normally compresses Status videos. ClariStatus " +
                            "prepares your video so it goes up sharp and clear, " +
                            "then posts it directly from your phone."
                    )
                    OnboardingSection(
                        "Quick Post or Editor",
                        "Quick Post is the fast path: pick a video, make basic " +
                            "edits if you want, and post. The Editor is for " +
                            "advanced editing before posting or exporting."
                    )
                    OnboardingSection(
                        "Link your WhatsApp",
                        "ClariStatus posts through a linked session. Link once " +
                            "from Home or Settings, choose who can see your " +
                            "Status, and pick a quality — Classic, or 4, 8 or " +
                            "12 Mbps for higher quality."
                    )
                    OnboardingSection(
                        "Everything stays on your phone",
                        "Editing and conversion happen on this device. Nothing " +
                            "is uploaded anywhere except the Status you post."
                    )
                }
              } else {
                // Risk notice alone: nothing above it to scroll past,
                // and acknowledgment exists only on this step.
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(RISK_NOTICE)
                }
              }
            },
            confirmButton = {
                if (onboardingStep == 0) {
                    TextButton(onClick = { onboardingStep = 1 }) {
                        Text("Continue")
                    }
                } else {
                    TextButton(onClick = {
                        riskPrefs.edit()
                            .putBoolean("onboarding_ack", true)
                            .putBoolean("risk_notice_ack", true)
                            .apply()
                        showRiskNotice = false
                    }) { Text("I understand") }
                }
            }
        )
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
    val dark = false // forced-light surface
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
    val muted = Color(0xFF8A8B91)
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
    val muted = Color(0xFF8A8B91)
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

/** One onboarding block: bold heading, plain explanation. */
@Composable
private fun OnboardingSection(title: String, body: String) {
    Text(title, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(4.dp))
    Text(body)
    Spacer(Modifier.height(16.dp))
}

/** Exact first-run risk notice wording (Bani-approved). Do not paraphrase. */
internal const val RISK_NOTICE =
    "Use at your own risk. ClariStatus is not affiliated with WhatsApp " +
        "or Meta. Using unofficial clients may violate WhatsApp's Terms " +
        "of Service and could lead to account restrictions or a ban. " +
        "A secondary number is strongly recommended."

/** Shell shown before the engine is ready (or if it fails): branding,
 * status and Quick Post compose immediately, body catches up. */
@Composable
private fun HomeShell(
    header: @Composable () -> Unit,
    quickPost: @Composable () -> Unit,
    modifier: Modifier,
    body: @Composable () -> Unit
) {
    Column(modifier.fillMaxSize().background(Color.White).navigationBarsPadding()) {
        Column(
            Modifier.fillMaxWidth()
                .statusBarsPadding().padding(bottom = 24.dp)
        ) { header() }
        quickPost()
        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp),
            contentAlignment = Alignment.Center) { body() }
    }
}

@Composable
private fun HomeHeader(connection: HomeConnection, onStatusTap: () -> Unit) {
    val linked = connection == HomeConnection.CONNECTED
    val label = when (connection) {
        HomeConnection.CONNECTED -> "WhatsApp linked"
        HomeConnection.UNLINKED -> connection.label
        else -> "WhatsApp · ${connection.label}"
    }
    val title: @Composable () -> Unit = {
        Text("ClariStatus", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.Black)
    }
    val status: @Composable () -> Unit = {
        Box(Modifier.heightIn(min = 48.dp).clickable(onClick = onStatusTap), contentAlignment = Alignment.Center) {
            Row(
                Modifier.background(if (linked) Color(0xffdcfbef) else Color(0xfffff3da), RoundedCornerShape(24.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(8.dp).background(if (linked) Color(0xff00954b) else Color(0xffac6100), RoundedCornerShape(4.dp)))
                Spacer(Modifier.width(7.dp))
                Text(label, color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (maxWidth.value < 320 * LocalDensity.current.fontScale || label.length > 21) {
            Column { title(); status() }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) { title(); status() }
        }
    }
}

@Composable
private fun QuickPostButton(isLoadingMetadata: Boolean, connection: HomeConnection, onClick: () -> Unit) {
    val enabled = !isLoadingMetadata && connection.action != PostAction.WAIT
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (enabled) Color(0xff47efdf) else Color(0xffcef4f0))
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 80.dp).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isLoadingMetadata) {
            CircularProgressIndicator(Modifier.size(28.dp), color = Color.Black, strokeWidth = 2.dp)
        } else {
            Canvas(Modifier.size(28.dp)) {
                val w = size.width
                val tip = Offset(.94f*w,.06f*w)
                val elbow = Offset(.36f*w,.64f*w)
                listOf(Offset(.04f*w,.39f*w), Offset(.61f*w,.96f*w), elbow).forEach {
                    drawLine(Color.Black, tip, it, 2.dp.toPx(), StrokeCap.Round)
                    if (it != elbow) drawLine(Color.Black, elbow, it, 2.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Box(Modifier.padding(horizontal = 13.dp).size(1.dp, 38.dp).background(Color.Black.copy(alpha = .2f)))
        Column(Modifier.weight(1f)) {
            Text(if (isLoadingMetadata) "Reading video…" else "Quick Post",
                color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text("Post to WhatsApp Status in HD", color = Color.Black, fontSize = 13.sp)
        }
        if (enabled) Text("→", color = Color.Black, fontSize = 24.sp)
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
    val dark = false // forced-light surface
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

/** One About paragraph, left-aligned for reading. */
@Composable
private fun AboutParagraph(text: String, muted: Color) {
    Text(
        text,
        color = muted,
        fontSize = 14.sp,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(16.dp))
}

/** About ClariStatus: what it does, how posting works, privacy, risk. */
@Composable
private fun AboutClariStatus() {
    val context = LocalContext.current
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
    }
    val dark = false // forced-light surface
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
        AboutParagraph(
            "ClariStatus posts videos to WhatsApp Status at full quality. " +
                "WhatsApp normally compresses Status videos until they look " +
                "soft and blurry; ClariStatus prepares your video first so " +
                "it goes up sharp and clear, exactly as you made it.",
            muted
        )
        AboutParagraph(
            "Quick Post is the fast path: pick a video, trim it, add text, " +
                "a filter or music if you like, then post. The Editor is " +
                "for advanced editing — multiple clips, effects and fine " +
                "control — before posting to Status or exporting a file " +
                "to keep or share elsewhere.",
            muted
        )
        AboutParagraph(
            "You choose the quality: Classic for a smaller file, or 4, 8 " +
                "or 12 Mbps for higher quality. Longer videos are split " +
                "into parts automatically, and you choose who can see " +
                "your Status before anything is posted.",
            muted
        )
        AboutParagraph(
            "Everything happens on your phone. Editing and conversion " +
                "never leave this device, and nothing is uploaded " +
                "anywhere except the Status you choose to post through " +
                "your linked WhatsApp session.",
            muted
        )
        AboutParagraph(
            "ClariStatus is free software. Its licences and notices, " +
                "including those of the built-in editor, are in " +
                "Settings → Licences.",
            muted
        )
        AboutParagraph(RISK_NOTICE, muted)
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
