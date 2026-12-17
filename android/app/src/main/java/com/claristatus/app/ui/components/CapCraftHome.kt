package com.claristatus.app.ui.components

import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
 * ClariStatus supplies the dashboard through CapCraft home slots. The editor
 * and its projects remain owned by CapCraft.
 */
@Composable
fun CapCraftHome(
    isLoadingMetadata: Boolean,
    onQuickConvert: () -> Unit,
    onQuickTool: (Int) -> Unit,
    onEditorExported: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    // Process-wide ready: activity recreation seeds from the flow
    // synchronously, so the home body never flashes the spinner again.
    val ready by EngineReady.state.collectAsState()
    var editor by remember { mutableStateOf<Triple<String, List<Uri>, String?>?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showPairing by remember { mutableStateOf(false) }
    val phase = rememberWhatsAppPhase()
    val needsLink = phaseNeedsLink(phase)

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
        HomeHeader(phase = phase, onStatusTap = { tab = 2 })
    }
    val quickPost: @Composable () -> Unit = {
        QuickPostButton(
            isLoadingMetadata = isLoadingMetadata,
            needsLink = needsLink,
            onClick = { if (needsLink) tab = 2 else onQuickConvert() }
        )
    }

    CapCraftTheme {
        val homeSurface = modifier.fillMaxSize().background(Color.White)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        val current = editor
        com.claristatus.app.ui.theme.SystemBarContrast(current == null)
        if (current != null && ready?.isSuccess == true) {
            Box(modifier.fillMaxSize().background(Color.Black)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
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
            // Lucy finding (PR #70): the status chip and the Quick
            // Post Link path select Settings (tab 2), but Settings
            // lived only inside the editor-ready HomeScreen, so on
            // editor loading/failure nothing opened. Settings and
            // WhatsApp linking must not depend on the editor engine:
            // render the app-side Settings surface until the engine
            // is ready, then the library Settings tab takes over.
            EditorIndependentSettings(
                phase = phase,
                editorFailed = ready?.isFailure == true,
                onLink = { showPairing = true },
                onHome = { tab = 0 },
                modifier = homeSurface
            )
        } else when (val r = ready) {
            null -> HomeShell(header, quickPost, homeSurface) {
                CircularProgressIndicator(color = AccentCyan)
            }
            else -> r.fold(
                onSuccess = {
                    Box(homeSurface) {
                        val context = LocalContext.current
                        var copies by remember(tab) {
                            mutableStateOf(emptyList<com.claristatus.app.domain.RecentProject>())
                        }
                        LaunchedEffect(tab) {
                            if (tab == 1) copies = withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.claristatus.app.domain.RecentProjects.list(context)
                            }
                        }
                        HomeScreen(
                            shared = emptyList(),
                            consumeShared = {},
                            open = { path, incoming, then ->
                                editor = Triple(path, incoming, then)
                            },
                            tab = tab,
                            onTabChange = { tab = it },
                            header = header,
                            conversionTiles = { q -> ConversionTiles(q, copies) { copies = it } },
                            conversionNames = copies.map { it.label },
                            dashboard = { video, photo, tools ->
                                Dashboard(isLoadingMetadata, needsLink, {
                                    if (needsLink) tab = 2 else onQuickConvert()
                                }, onQuickTool, video, photo, tools)
                            },
                            settingsAccount = {
                                AccountSettingsRows(
                                    phase = phase,
                                    onLink = { showPairing = true }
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
                    HomeShell(header, quickPost, homeSurface) {
                        Text(
                            "The editor could not start. Quick Post still works.",
                            color = Color(0xff161823),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            )
        }
    }
    if (showPairing) {
        RustPostDialog(emptyList(), { showPairing = false }, pairingOnly = true)
    }
}

/** Phases where Quick Post must route to Link (Settings), not the picker. */
internal fun phaseNeedsLink(phase: String): Boolean = phase in listOf(
    "logged-out", "pair-code-error", "pair-code-expired", "pair-error", "error"
)

/**
 * True when Settings is selected but the editor engine has not
 * started successfully (still loading, or failed): the app-side
 * Settings surface renders instead of the editor-gated HomeScreen,
 * so the chip / Quick Post Link path always opens something.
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
    phase: String,
    editorFailed: Boolean,
    onLink: () -> Unit,
    onHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onHome)
    val ink = Color(0xFF161823)
    val muted = Color(0xFF616970)
    Column(
        modifier.fillMaxSize()
            .background(Color.White)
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
            AccountSettingsRows(phase = phase, onLink = onLink)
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
    val muted = Color(0xff616970)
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
    val muted = Color(0xff616970)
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
            Modifier.fillMaxWidth().background(Color.White)
                .statusBarsPadding().padding(bottom = 24.dp)
        ) { header() }
        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp),
            contentAlignment = Alignment.Center) { body() }
        quickPost()
    }
}

@Composable
private fun HomeHeader(phase: String, onStatusTap: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(buildAnnotatedString {
            append("Clari")
            withStyle(SpanStyle(color=Color(0xff00885a))) { append("Status") }
        },fontWeight=FontWeight.Bold,fontSize=22.sp,color=Color(0xff16181b),
            letterSpacing=(-.8).sp,modifier=Modifier.weight(1f))
        WhatsAppStatus(phase,12f,onStatusTap)
    }
}

@Composable
private fun Dashboard(loading: Boolean, needsLink: Boolean, post: () -> Unit, quick: (Int) -> Unit,
                      video: () -> Unit, photo: () -> Unit, all: () -> Unit) {
    val ink = Color(0xff101a19)
    Column(Modifier.fillMaxWidth().padding(horizontal=14.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            for (primary in listOf(true,false)) {
                val tint = if (primary) ink else Color.White
                Column(Modifier.weight(if (primary) 1.12f else 1f).fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp)).background(if (primary) Color(0xff00dc94) else Color(0xff212227))
                    .clickable(enabled=!loading,onClick=if (primary) post else video)
                    .padding(horizontal=13.dp,vertical=16.dp)) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        Icon(if (primary) Icons.AutoMirrored.Filled.Send else LucideIcons.Clapperboard,
                            null,Modifier.size(32.dp),tint=tint)
                        Icon(Icons.Default.NorthEast,null,Modifier.size(19.dp),tint=tint)
                    }
                    Spacer(Modifier.weight(1f).heightIn(min=16.dp))
                    Spacer(Modifier.height(14.dp))
                    Text(if (primary) "Quick Post" else "Advanced Editor",color=tint,fontSize=20.sp,
                        lineHeight=23.sp,fontWeight=FontWeight.Bold,letterSpacing=(-.5).sp)
                    Text(if (!primary) "Edit or export" else if (loading) "Reading video…" else if (needsLink) "Link WhatsApp" else "Post to WhatsApp",
                        color=tint,fontSize=13.sp,lineHeight=17.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top=12.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("Quick tools",color=ink,fontSize=19.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
            TextButton(onClick=all) { Text("View all",color=Color(0xff007b51)) }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf("Trim" to LucideIcons.Scissors, "Text" to LucideIcons.Type, "Filter" to LucideIcons.Blend,
                "Speed" to LucideIcons.Gauge, "Music" to LucideIcons.Music2).forEachIndexed { index, (name,icon) ->
                Column(Modifier.weight(1f).clickable(enabled=!loading) { quick(index) },horizontalAlignment=Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(52.dp).background(Color(0xfff0f1f3),RoundedCornerShape(15.dp)),
                        contentAlignment=Alignment.Center) { Icon(icon,null,Modifier.size(25.dp),tint=ink) }
                    Text(name,color=ink,fontSize=12.sp,modifier=Modifier.padding(top=5.dp))
                }
            }
        }
        TextButton(onClick=photo) {
            Icon(Icons.Default.Image,null,Modifier.size(18.dp),tint=ink)
            Spacer(Modifier.width(6.dp))
            Text("Edit photo",color=ink)
        }
    }
}

@Composable
private fun WhatsAppStatus(phase: String, labelSp: Float = 13f, onClick: () -> Unit) {
    val (label, fullLabel, dot) = when (phase) {
        "connected" -> Triple("WhatsApp · Connected", "WhatsApp connected", Color(0xFF25D366))
        "checking" -> Triple("WhatsApp · Checking…", "Checking connection", Color(0xFFFFC107))
        "pair-code-pending" -> Triple("Pairing…", "Pairing code waiting", Color(0xFFFFC107))
        "starting", "disconnected" -> Triple("WhatsApp · Resuming…", "WhatsApp resuming", Color(0xFFFFC107))
        else -> Triple("Link WhatsApp", "Link WhatsApp", Color(0xFFFFB300))
    }
    val linked = phase == "connected"
    Surface(color=if (linked) Color(0xffd7f9ea) else Color(0xfff1f2f4),shape=RoundedCornerShape(24.dp),
        modifier=Modifier.heightIn(min=48.dp).semantics(mergeDescendants=true) { contentDescription=fullLabel }
            .clickable(onClickLabel=fullLabel,onClick=onClick)) {
        Row(Modifier.padding(horizontal=11.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(dot,RoundedCornerShape(4.dp)))
            Spacer(Modifier.width(6.dp))
            Text(label.removePrefix("WhatsApp · "),color=Color(0xff152420),fontSize=labelSp.sp,fontWeight=FontWeight.Medium)
        }
    }
}

/**
 * Quick Post fallback during engine startup and after a startup error.
 */
@Composable
private fun QuickPostButton(
    isLoadingMetadata: Boolean,
    needsLink: Boolean,
    onClick: () -> Unit
) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp))
            .background(Color(0xff212227))
            .clickable(enabled = !isLoadingMetadata, onClick = onClick)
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
                    if (needsLink) "Link WhatsApp first" else "Convert • HD status",
                    color = if (needsLink) Color(0xFFFFE082) else Color.White.copy(alpha = 0.92f),
                    fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1
                )
            }
        }
    }
}

/** Account section rows for the Settings tab, in CapCraft row anatomy. */
@Composable
private fun AccountSettingsRows(phase: String, onLink: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmLogout by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val dbPath = remember { File(context.filesDir, "wa-spike-session.db").absolutePath }
    val connected = phase == "connected"
    val checking = phase == "checking" || phase == "starting" || phase == "disconnected"

    SettingsRowNative(
        label = if (connected || checking) "WhatsApp" else "Link WhatsApp",
        value = when {
            connected -> "● Connected"
            checking -> "Checking…"
            else -> null
        },
        onClick = if (connected || checking) null else onLink
    )
    SettingsRowNative(label = "Logout / re-link", value = null) { confirmLogout = true }
    message?.let {
        Text(it, color = Color(0xFFFF4D4F), fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
    }
    if (confirmLogout) {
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
    val ink = Color(0xFF161823)
    val muted = Color(0xFF616970)
    val hairline = Color(0xFFECECEE)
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
    val ink = Color(0xFF161823)
    val muted = Color(0xFF616970)
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(88.dp).background(Color(0xff00dc94), RoundedCornerShape(26.dp)),
            contentAlignment=Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.Send,null,Modifier.size(44.dp),tint=Color(0xff08221a))
        }
        Spacer(Modifier.height(14.dp))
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
        var credits by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick={ credits = !credits },modifier=Modifier.heightIn(min=48.dp)) {
            Text(if (credits) "Hide credits" else "Credits",color=Color(0xff007b51))
        }
        if (credits) {
            Text("ClariStatus by Bani",color=ink,fontWeight=FontWeight.Bold)
            Text("Video editor · CapCraft",color=muted)
            Spacer(Modifier.height(12.dp))
        }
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
 * Seeded from the last known phase and saveable across recreation,
 * with the first poll immediate (before the resume start), so a
 * connected session shows connected instantly on reopen while any
 * reconnect continues in the background.
 */
@Composable
private fun rememberWhatsAppPhase(): String {
    val context = LocalContext.current
    val dbPath = remember { File(context.filesDir, "wa-spike-session.db").absolutePath }
    var phase by rememberSaveable { mutableStateOf(WhatsAppPhaseCache.lastKnown) }
    LaunchedEffect(Unit) {
        suspend fun poll(): String {
            val res = withContext(Dispatchers.IO) { nativeCall { WaSpike.nativeState() } }
            val raw = (res as? NativeResult.Ok)?.value ?: ""
            return phaseAfterPoll(kv(raw, "phase"))
        }
        val first = poll()
        if (first != "not-started") {
            phase = first
            WhatsAppPhaseCache.lastKnown = first
        }
        withContext(Dispatchers.IO) {
            SessionStartGuard.run { nativeCall { WaSpike.nativeStart(dbPath, "") } }
        }
        // Reconnect timing is separate from status polling (Lucy
        // finding, PR #71): polls may run every 500 ms, but start
        // attempts keep the old 2 s cadence, measured from the last
        // attempt's completion (the initial resume above counts).
        // Both timers read elapsedRealtime, not the wall clock, so a
        // clock correction cannot pause retries or stretch the
        // 30 s fast-poll window (Lucy finding, PR #71).
        var lastStartAt = SystemClock.elapsedRealtime()
        val pollStartedAt = SystemClock.elapsedRealtime()
        var connectedOnce = phase == "connected"
        while (true) {
            phase = poll()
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

internal fun walkPhase(context: android.content.Context): String {
    check(com.claristatus.app.BuildConfig.CONNECTION_WALK)
    val file = java.io.File(context.filesDir, "connection-walk")
    return if (file.exists()) file.readText().trim() else "not-started"
}
