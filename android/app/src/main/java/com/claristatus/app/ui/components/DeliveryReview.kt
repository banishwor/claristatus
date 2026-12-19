package com.claristatus.app.ui.components

import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.claristatus.app.data.model.TrimRange
import com.claristatus.app.domain.NormalisedPhone
import com.claristatus.app.domain.PhoneNormaliser
import com.claristatus.spike.NativeResult
import com.claristatus.spike.WaSpike
import com.claristatus.spike.nativeCall
import kotlinx.coroutines.*

internal fun videoSummary(info: Triple<Int,Int,Long>?, bytes: Long): String {
    val format = info?.let {
        when (maxOf(it.first,it.second)) {
            1920 -> "FHD"
            1280 -> "HD"
            else -> "${it.first} × ${it.second}"
        }
    }
    val dur = info?.third?.let { val sec=(it/1000).toInt(); "%d:%02d".format(sec/60,sec%60) }
    return listOfNotNull(format,dur,"%.1f MB".format(bytes/1e6)).joinToString(" · ")
}


@Composable
internal fun DeliveryReview(
    parts: List<RustPostPart>, dark: Boolean, connected: Boolean, audience: Int?,
    close: () -> Unit, delivered: () -> Unit, valid: () -> Boolean,
    quick: com.claristatus.app.ui.QuickPick?, link: (() -> Unit)?
) {
    val context = LocalContext.current
    val walk = com.claristatus.app.BuildConfig.CONNECTION_WALK
    val scope = rememberCoroutineScope()
    var directory by remember { mutableStateOf<Directory?>(null) }
    var choice by remember { mutableStateOf(DeliveryChoice("")) }
    var refresh by remember { mutableIntStateOf(0) }
    var fetching by remember { mutableStateOf(true) }
    var picking by remember { mutableStateOf(false) }
    var caption by remember { mutableStateOf(quick?.caption.orEmpty()) }
    var confirmed by remember { mutableStateOf(emptySet<Int>()) }
    val sent = confirmed.size
    val pager = rememberPagerState(pageCount={parts.size})
    var single by remember { mutableStateOf(false) }
    val only = if (single) pager.currentPage else null
    val pending = pendingParts(parts.size,confirmed,only)
    val share = { files: List<java.io.File> ->
        if (valid() && !walk) com.claristatus.app.domain.ShareManager.shareMultipleVideos(context,files,false)
    }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var changedAccount by remember { mutableStateOf(false) }
    val live by rememberUpdatedState(connected)
    val audienceNow by rememberUpdatedState(audience)
    val current by rememberUpdatedState(valid)
    val complete = sent == parts.size
    val selected = directory?.resolve(choice.selected)
    val direct = choice.direct
    val canAct = !busy && !saving && connected && directory != null && !fetching && !changedAccount
    val ink = if (dark) Color.White else Color(0xff141b1a)
    val green = Color(0xff39ef9a)
    val surface = if (dark) Color(0xff1c1e22) else Color.White
    val theme = if (dark) darkColorScheme(surface=surface,primary=green,onSurface=ink)
        else lightColorScheme(surface=surface,primary=Color(0xff007951),onSurface=ink)
    LaunchedEffect(connected,refresh) {
        fetching = true
        directory = null
        if (connected) {
            val data = if (walk) {
                // Synthetic reference cannot resolve to a native handle. No persistence or send in this build.
                val examples = if (dark) listOf(Recipient("sample","Example contact")) else emptyList()
                Directory("fixture",examples) to DeliveryChoice("fixture")
            } else withContext(Dispatchers.IO) {
                runCatching {
                    DeliveryMemory.directory(context)?.let { it to DeliveryMemory.read(context,it.owner) }
                }.getOrNull()
            }
            if (data != null) {
                if (choice.owner.isNotEmpty() && choice.owner != data.first.owner) {
                    changedAccount = true
                    picking = false
                } else {
                    directory = data.first
                    if (choice.owner.isEmpty()) choice = data.second
                }
            }
        }
        fetching = false
    }
    fun change(next: DeliveryChoice) {
        if (saving || busy || sent > 0) return
        choice = next
        failed = false
        notice = ""
        if (walk) return
        saving = true
        scope.launch {
            try {
                if (!withContext(Dispatchers.IO) { DeliveryMemory.save(context,next) }) {
                    notice = "Couldn’t save this preference on your phone. Please retry."
                }
            } finally { saving = false }
        }
    }
    fun back() {
        if (busy || saving) return
        when {
            picking -> picking = false
            complete -> delivered()
            else -> close()
        }
    }
    fun send(to: Recipient?) {
        if (walk || !canAct || busy || saving || !current() || complete || pending.isEmpty()) return
        if (direct != (to != null) || (direct && choice.selected != to?.ref)) return
        if (to == null && audience == null) return
        if (sent > 0 && direct != (to != null)) return
        val target = choice.copy(direct=to != null)
        choice = target
        busy = true
        notice = ""
        failed = false
        val requested = pending
        var attempting = requested.first()
        scope.launch {
            try {
                val persisted = withContext(Dispatchers.IO) { DeliveryMemory.save(context,target) }
                for (i in requested) {
                    attempting = i
                    check(live && current())
                    val fresh = withContext(Dispatchers.IO) { DeliveryMemory.directory(context) }
                    check(fresh != null && fresh.owner == target.owner)
                    val evidence = if (to == null) {
                        check(audience != null && audienceNow == audience)
                        postPart(context,parts[i],captionForPart(caption,i))
                    } else {
                        val resolved = fresh.resolve(to.ref)
                        check(resolved != null && resolved.label == to.label)
                        val handle = if (to.ref.startsWith("n")) {
                            val raw = withContext(Dispatchers.IO) {
                                nativeCall { WaSpike.nativeRegisterManualContact(to.ref.drop(1)) }
                            }
                            (raw as? NativeResult.Ok)?.value?.takeIf { it.matches(Regex("c[0-9a-f]{16}")) }
                                ?: error("Recipient unavailable")
                        } else resolved.handle
                        check(live && current())
                        sendPartToContact(context,parts[i],handle,captionForPart(caption,i))
                    }
                    check(evidence.startsWith("ok "))
                    confirmed = confirmed + i
                }
                single = false
                if (!persisted) notice = "Delivery preference couldn’t be saved."
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                failed = true
                notice = "Part ${attempting+1} wasn’t confirmed. Check WhatsApp before retrying."
            } finally { busy = false }
        }
    }
    Dialog(onDismissRequest=::back,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                WindowCompat.getInsetsController(window,view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
        MaterialTheme(colorScheme=theme) {
            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.BottomCenter) {
                val sheet = dark && !picking && LocalConfiguration.current.screenHeightDp > 440
                Surface(if (sheet) Modifier.fillMaxWidth().statusBarsPadding() else Modifier.fillMaxSize(),
                    shape=if (sheet) RoundedCornerShape(topStart=24.dp,topEnd=24.dp) else RoundedCornerShape(0.dp),
                    color=surface,contentColor=ink) {
                    Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal=16.dp)) {
                        Row(Modifier.fillMaxWidth().heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically) {
                            IconButton(onClick=::back,enabled=!busy && !saving) {
                                Icon(if (sheet) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,"Back")
                            }
                            Text(when {
                                picking -> "Send HD"
                                complete -> if (direct) "Sent in HD" else "Posted to Status"
                                busy -> if (direct) "Sending…" else "Posting…"
                                else -> "Ready to post"
                            },modifier=Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=21.sp)
                            if (!busy && !complete && !picking) IconButton(onClick={share(parts.map { it.file })},enabled=!walk) {
                                Icon(Icons.Default.Share,if (parts.size==1) "Share converted video" else "Share converted parts")
                            }
                        }
                        if (picking && directory != null) {
                            RecipientPicker(requireNotNull(directory),choice,canAct,parts[pager.currentPage],
                                { change(choice.choose(it)); picking=false },
                                { change(choice.forget(it)) },{ refresh++ })
                        } else {
                            Column(Modifier.fillMaxWidth().weight(1f,fill=!sheet).verticalScroll(rememberScrollState()),
                                verticalArrangement=Arrangement.spacedBy(10.dp)) {
                                if (!busy && !complete) {
                                    PartPreview(parts,sheet,pager,confirmed)
                                    if (parts.size > 1) {
                                        Row(verticalAlignment=Alignment.CenterVertically) {
                                            Checkbox(single,{single=it;failed=false})
                                            Text("Only part ${pager.currentPage+1}",Modifier.weight(1f))
                                            TextButton(onClick={share(listOf(parts[pager.currentPage].file))}) { Text("Share part") }
                                        }
                                    }
                                }
                                if (busy || complete || sent > 0) {
                                    Text("$sent of ${parts.size} confirmed")
                                    LinearProgressIndicator(progress={sent.toFloat()/parts.size},modifier=Modifier.fillMaxWidth())
                                }
                                if (notice.isNotBlank()) Text(notice,color=MaterialTheme.colorScheme.error)
                                if (!complete && !busy) {
                                    TextField(caption,{ caption=it; quick?.caption=it },enabled=0 !in confirmed,maxLines=3,
                                        placeholder={ Text("Add a caption…") },modifier=Modifier.fillMaxWidth(),
                                        shape=RoundedCornerShape(14.dp),colors=TextFieldDefaults.colors(
                                            focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,
                                            focusedContainerColor=ink.copy(alpha=.07f),unfocusedContainerColor=ink.copy(alpha=.07f)))
                                    if (parts.size>1) Text("Caption appears on the first part only.",fontSize=13.sp)
                                    if (!direct) Row(verticalAlignment=Alignment.CenterVertically) {
                                        Icon(Icons.Default.Visibility,null)
                                        Text("Status audience",Modifier.weight(1f).padding(8.dp))
                                        Text(when (audience) {
                                            null -> "Unconfirmed"
                                            1 -> "Only 1 person"
                                            else -> "Only $audience people"
                                        })
                                    }
                                    if (changedAccount) Text("Account changed. Close this review and start again.")
                                    else if (!connected || (!fetching && directory == null)) {
                                        if (link != null) TextButton(onClick=link) { Text("Link WhatsApp") }
                                        else {
                                            Text("Checking WhatsApp connection…")
                                            TextButton(onClick={refresh++}) { Text("Retry") }
                                        }
                                    } else if (fetching) Text("Checking account…")
                                    else if (!direct && audience == null) Text("Status posting is paused until WhatsApp confirms the audience.",fontSize=13.sp)
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                            val shape = RoundedCornerShape(16.dp)
                            if (!busy) Column(Modifier.padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                if (direct && !complete) Row(verticalAlignment=Alignment.CenterVertically) {
                                    Text(selected?.label ?: "No recipient chosen",Modifier.weight(1f),
                                        fontWeight=FontWeight.SemiBold,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    if (sent==0 && choice.selected.isNotBlank()) {
                                        TextButton(onClick={picking=true},enabled=canAct) { Text("Change") }
                                        IconButton(enabled=canAct,onClick={change(choice.forget(choice.selected))}) {
                                            Icon(Icons.Default.Close,"Remove recipient")
                                        }
                                    }
                                }
                                Button(onClick={
                                    when {
                                        complete -> delivered()
                                        direct && selected == null -> picking=true
                                        else -> send(if (direct) selected else null)
                                    }
                                },enabled=complete || (!walk && canAct && pending.isNotEmpty() && if (direct) selected!=null || sent==0 else audience!=null),
                                    modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=shape,
                                    colors=ButtonDefaults.buttonColors(containerColor=green,contentColor=Color.Black)) {
                                    Text(when {
                                        complete -> "Done"
                                        direct && selected == null -> "Choose recipient"
                                        pending.isEmpty() -> "Already confirmed"
                                        failed -> "Retry from part ${pending.first()+1}"
                                        single -> if (direct) "Confirm send part ${pager.currentPage+1}" else "Post part ${pager.currentPage+1} to Status"
                                        direct -> "Confirm send HD"
                                        else -> "Post to Status"
                                    },fontWeight=FontWeight.Bold)
                                }
                                if (!complete && sent==0) OutlinedButton(
                                    onClick={ if (direct) change(choice.copy(direct=false)) else picking=true },
                                    enabled=canAct,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=shape) {
                                    Text(if (direct) "Switch to Status" else "Send HD to contact",color=ink)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PartPreview(parts: List<RustPostPart>,compact: Boolean,
    pager: androidx.compose.foundation.pager.PagerState, confirmed: Set<Int>) {
    val scope = rememberCoroutineScope()
    val height = LocalConfiguration.current.screenHeightDp
    val total = remember(parts) { parts.sumOf { it.file.length() } }
    HorizontalPager(pager,modifier=Modifier.fillMaxWidth().height((height * if (compact) .19f else .40f).dp)) { i ->
        val part=parts[i]
        var loaded by remember(part.file) { mutableStateOf(false) }
        val info by produceState<Triple<Int,Int,Long>?>(null,part.file) {
            value=probeVideo(part.file)
            loaded=true
        }
        if (pager.currentPage==i && info!=null) {
            VideoPlayerView(Uri.fromFile(part.file),TrimRange(0L,requireNotNull(info).third.coerceAtLeast(1)),
                modifier=Modifier.fillMaxSize(),isPlaying=false)
        } else Text(if (loaded && info==null) "Video unavailable. Prepare it again." else "Video preview loading…")
    }
    val file = parts[pager.currentPage].file
    val meta by produceState<Triple<Int,Int,Long>?>(null,file) { value=null; value=probeVideo(file) }
    Text((if(parts.size==1) "1 part" else "${parts.size} parts") + " · " + videoSummary(meta,total),
        modifier=Modifier.fillMaxWidth(),textAlign=androidx.compose.ui.text.style.TextAlign.Center,fontSize=14.sp)
    if (parts.size>1) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        parts.indices.forEach { i ->
            FilterChip(selected=pager.currentPage==i,onClick={ scope.launch { pager.animateScrollToPage(i) } },
                label={ Text("Part ${i+1}" + if (i in confirmed) " ✓" else "") })
        }
    }
}

@Composable
private fun RecipientPicker(directory: Directory,choice: DeliveryChoice,enabled: Boolean,part: RustPostPart,
    choose: (String)->Unit, remove: (String)->Unit, refresh: ()->Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var number by remember { mutableStateOf(if(choice.selected.startsWith("n")) "+"+choice.selected.drop(1) else "+91") }
    val digits = (PhoneNormaliser.normalise(number) as? NormalisedPhone.Ok)?.e164Digits?.takeIf { n -> n.all { it in '0'..'9' } }
    val recent = choice.recent.mapNotNull(directory::resolve)
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        item {
            val info by produceState<Triple<Int,Int,Long>?>(null,part.file) { value=probeVideo(part.file) }
            val thumb by produceState<android.graphics.Bitmap?>(null,part.file) {
                value = runCatching { com.claristatus.app.domain.ThumbnailExtractor.extractFrame(
                    context,Uri.fromFile(part.file),0L,160,160) }.getOrNull()
            }
            Row(Modifier.padding(bottom=12.dp),verticalAlignment=Alignment.CenterVertically) {
                thumb?.let { Image(it.asImageBitmap(),null,Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)),
                    contentScale=androidx.compose.ui.layout.ContentScale.Crop) }
                Text(videoSummary(info,part.file.length()),Modifier.padding(start=12.dp))
            }
            OutlinedTextField(number,{number=it},label={Text("Phone number with country code")},
                singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone),
                modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp))
            Button(onClick={digits?.let { choose("n"+it) }},enabled=enabled && digits!=null,
                modifier=Modifier.fillMaxWidth().padding(top=8.dp).heightIn(min=48.dp)) { Text("Review recipient") }
        }
        if (recent.isNotEmpty()) item { Text("Recent recipients",fontWeight=FontWeight.Bold) }
        recent.forEach { person ->
            item {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton(enabled=enabled,onClick={choose(person.ref)},modifier=Modifier.weight(1f)) { Text(person.label) }
                    IconButton(enabled=enabled,onClick={ if (person.ref==choice.selected) number="+91"; remove(person.ref) }) { Icon(Icons.Default.Close,"Remove recent recipient") }
                }
            }
        }
        item {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Contacts",Modifier.weight(1f),fontWeight=FontWeight.Bold)
                TextButton(onClick=refresh,enabled=enabled) { Text("Refresh contacts") }
            }
            if (directory.contacts.isEmpty()) Text("No synced contacts yet. Enter a number above or try again.")
            else OutlinedTextField(query,{query=it},placeholder={Text("Search contacts")},singleLine=true,
                modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp))
        }
        directory.contacts.filter { it.label.contains(query.trim(),true) }.forEach { person ->
            item(key=person.ref) {
                Text(person.label,Modifier.fillMaxWidth().clickable(enabled=enabled) { choose(person.ref) }
                    .heightIn(min=48.dp).padding(10.dp))
            }
        }
    }
}
