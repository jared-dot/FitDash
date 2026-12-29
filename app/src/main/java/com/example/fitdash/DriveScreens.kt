package com.example.fitdash

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The whole way in: Google's account sheet, its question about the folder the first time, and then the first look at both sides. `after` gets what's to be done.
 * The sheet belongs to an activity, so the context is unwrapped to the real one first. Inside a dialog or a theme it's only a wrapper, and Android refuses that.
 */
@Composable
private fun rememberDriveSignIn(after: (DriveStep) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(after)
    val ask = remember { mutableStateOf<((androidx.activity.result.IntentSenderRequest) -> Unit)?>(null) }
    fun look() { scope.launch { attempt { DriveSync.sync(context.applicationContext) }.onSuccess { done(it) }.onFailure { e -> if (e is NeedsYou && e.ask != null) ask.value?.invoke(e.ask) } } }
    val consent = rememberLauncherForActivityResult(StartIntentSenderForResult()) { r -> if (DriveSync.allowed(context, r.data)) look() else toast(context, "Without that permission, FitDash can't keep a backup in Google Drive.") }
    SideEffect { ask.value = { consent.launch(it) } }
    return {
        val activity = context.activity()
        if (activity == null) toast(context, "Google's sign-in couldn't open. Try again from Settings.")
        else scope.launch {
            if (DriveSync.connected(context)) look()
            else attempt { DriveSync.signIn(activity) }.onSuccess { email -> if (email != null) { DriveSync.connect(context, email); look() } }.onFailure { toast(context, (it as? SourceTrouble)?.message ?: unexpected(it)) }
        }
    }
}

/** Google Drive in Settings: connecting, how fresh the backup is, and what to do when both sides have something. */
@Composable
fun DriveCard(resumes: Int, restored: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(resumes) { DriveSync.load(context) }
    val now = DriveSync.now
    var edits by remember { mutableIntStateOf(0) }
    val ready = remember(edits, resumes) { DriveSync.clientId(context) != null }
    var guide by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val signIn = rememberDriveSignIn { if (it == DriveStep.ASK || it == DriveStep.OFFER_RESTORE) choosing = true else if (it == DriveStep.UPLOAD) toast(context, "Backed up to Google Drive") }
    var minute by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(now.syncedAt) { while (true) { minute = System.currentTimeMillis(); delay(30_000) } }
    Group {
        if (now.email == null) {
            Text("Keeps a compressed copy of your data in a hidden folder of your own Google Drive that only FitDash can open. It's free, there's no FitDash server, and on a new phone everything comes back with one tap.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
            MainButton("Continue with Google", Modifier.fillMaxWidth(), enabled = ready && now.busy == null, onClick = signIn)
            if (!ready) { Text(NOT_SET_UP, color = Gold, fontSize = 13.sp, lineHeight = 18.sp); QuietButton("Setup Guide", Modifier.fillMaxWidth(), icon = Ico.Info) { guide = true } }
            else More("Setup Guide") { guide = true }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(now.email, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium); Text(now.busy ?: if (now.syncedAt > 0) "Last synced ${syncedAgo(now.syncedAt, minute)}" else "Not backed up yet", color = if (now.syncedAt > 0) Green else Muted, fontSize = 14.sp) }
            }
            now.problem?.let { Text(it, color = Orange, fontSize = 14.sp, lineHeight = 20.sp) }
            when (now.step) {
                DriveStep.ASK, DriveStep.OFFER_RESTORE -> { Text(if (now.step == DriveStep.ASK) "This phone and Google Drive have different data. Nothing is changed until you choose." else "There's a backup in Google Drive.", color = Gold, fontSize = 14.sp, lineHeight = 20.sp); MainButton(if (now.step == DriveStep.ASK) "Choose What to Keep" else "Restore From Google Drive", Modifier.fillMaxWidth()) { choosing = true } }
                DriveStep.UPDATE_FIRST -> Text("The backup in Google Drive was made by a later version of FitDash. Update this one first. Until then, it's left alone.", color = Gold, fontSize = 14.sp, lineHeight = 20.sp)
                else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { MainButton(now.busy ?: "Back Up Now", Modifier.weight(1f), enabled = now.busy == null, onClick = signIn); QuietButton("Restore", Modifier.weight(1f), enabled = now.busy == null) { choosing = true } }
            }
            ToggleRow("Back Up Automatically", "A few minutes after you log or change something, when there's a connection", now.auto) { DriveSync.setAuto(context, it) }
            Rule()
            MoreRow("Sign Out" to { leaving = true }, "Delete the Backup" to { deleting = true })
        }
    }
    if (now.email != null) Caption("Removing FitDash under Google Drive's settings, Manage Apps, deletes the hidden folder and this backup for good. If you ever plan to, save a backup file on this phone first. Google encrypts the file on the way and in Drive. Your API keys, sign-ins and photos are never in it.")
    if (guide) DriveGuide({ guide = false }) { edits++ }
    if (choosing) DriveChoice({ choosing = false }, restored)
    if (leaving) SignOutPanel({ leaving = false }, restored)
    if (deleting) ConfirmPanel("Delete the backup in Google Drive?", "Every FitDash backup in your Drive is deleted, and automatic backup is turned off. What's on this phone stays.", "Delete", { deleting = false }) { scope.launch { attempt { DriveSync.deleteAll(context.applicationContext) }.onSuccess { toast(context, "The backup was deleted") } } }
}

/** Both sides next to each other, and three clear ways on. Nothing is preselected, because only you know which one you want. */
@Composable
fun DriveChoice(close: () -> Unit, restored: () -> Unit) {
    val context = LocalContext.current
    val now = DriveSync.now
    val scope = rememberCoroutineScope()
    var mine by remember { mutableStateOf<DataInfo?>(null) }
    LaunchedEffect(Unit) { mine = attempt { DriveSync.mine(context) }.getOrNull(); if (DriveSync.now.there == null) attempt { DriveSync.sync(context.applicationContext) } }
    val here = mine; val there = now.there
    fun restore() = scope.launch { attempt { DriveSync.restore(context.applicationContext) }.onSuccess { toast(context, it); restored(); close() } }
    Panel(if (here?.empty == true) "Restore From Google Drive" else "Which Data Do You Want?", close, listOf("Cancel" to close), sheet = true) {
        if (now.busy != null) Text(now.busy, color = Muted, fontSize = 15.sp)
        now.problem?.let { Text(it, color = Orange, fontSize = 14.sp) }
        if (here != null && !here.empty) DataCard("This Phone", here, there?.let { newerSide(here, it) == false } == true)
        if (there != null) DataCard("Google Drive", there, here != null && !here.empty && newerSide(here, there) == true)
        val able = now.busy == null
        if (here?.empty == true) MainButton("Restore From Google Drive", Modifier.fillMaxWidth(), enabled = able) { restore() }
        else {
            MainButton("Use the Google Drive Backup", Modifier.fillMaxWidth(), enabled = able) { restore() }
            Caption("Replaces what's on this phone. You can undo it right after.")
            QuietButton("Upload This Phone's Data", Modifier.fillMaxWidth(), enabled = able) { scope.launch { attempt { DriveSync.uploadAnyway(context.applicationContext) }.onSuccess { toast(context, "Backed up to Google Drive"); close() } } }
            Caption("Becomes the newest backup. The one from before stays in Drive as an older copy for now.")
            if (now.step == DriveStep.ASK) { QuietButton("Keep Both as They Are", Modifier.fillMaxWidth(), enabled = able) { DriveSync.keepApart(context); close() }; Caption("Keeps this phone's data only here, and turns automatic backup off.") }
        }
    }
}

@Composable
private fun DataCard(title: String, d: DataInfo, newer: Boolean) = Group {
    Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { CardHead(title, if (newer) Green else Ink) }; if (newer) Badge("Changed last", Green) }
    if (d.updatedAt > 0) Fact("Last change", java.time.Instant.ofEpochMilli(d.updatedAt).atZone(java.time.ZoneId.systemDefault()).let { "${dayTitle(it.toLocalDate())}, ${clock(it.hour * 60 + it.minute)}" })
    if (d.device.isNotBlank()) Fact("Phone", d.device)
    Fact("Workout sets", "%,d".format(d.sets)); Fact("Foods in the diary", "%,d".format(d.foods)); Fact("Weigh-ins", "%,d".format(d.weighIns))
    d.lastDay?.let { day -> runCatching { LocalDate.parse(day) }.getOrNull()?.let { Fact("Last day logged", dayTitle(it)) } }
}

@Composable
private fun SignOutPanel(close: () -> Unit, changed: () -> Unit) {
    val context = LocalContext.current
    var erase by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    fun leave() = keep {
        // Only what's safely in Drive may go
        val safe = !erase || attempt { DriveSync.sync(context) }.getOrNull().let { it == DriveStep.UPLOAD || it == DriveStep.NOTHING }
        if (!safe) { toast(context, "The last backup didn't work, so nothing was erased and you're still signed in."); return@keep }
        DriveSync.signOut(context)
        if (erase) { val before = writeBackup(context); eraseEverything(context); Undo.offer("Erased from this phone") { restoreBackup(context, before) }; changed() }
        toast(context, "Signed out")
    }
    Panel("Sign Out of Google?", close, listOf("Cancel" to close, "Sign Out" to if (erase && !sure) null else ({ leave(); close() }))) {
        Choice("Keep my data on this phone", "FitDash goes on as before, only without the backup", !erase) { erase = false }
        Choice("Erase it from this phone", "After one last backup, such as before you give the phone away", erase) { erase = true }
        if (erase) CheckRow("Yes, erase my workouts, food and weigh-ins here", sure) { sure = it }
        Caption("Either way, the backup stays in your Google Drive.")
    }
}

/** The one-time setup in Google Cloud, with this copy's own values ready to copy. */
@Composable
fun DriveGuide(close: () -> Unit, changed: () -> Unit) {
    val context = LocalContext.current
    var id by remember { mutableStateOf(DriveSync.typedClient(context)) }
    val sha1 = remember { signingSha1(context) }
    Panel("Setup Guide", close, listOf("Close" to close), sheet = true) {
        Text("Google only opens its sign-in for apps it knows. This takes about ten minutes, once, and it's free.", color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
        @Composable fun Step(n: Int, title: String, text: String, link: Pair<String, String>? = null) = Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("$n. $title", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold); Text(text, color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
            if (link != null) QuietButton(link.first, Modifier.fillMaxWidth(), icon = Ico.Launch) { openLink(context, link.second) }
        }
        Step(1, "Project", "Create a project in Google Cloud, or pick one you have.", "Google Cloud Console" to "https://console.cloud.google.com/apis/credentials")
        Step(2, "Drive API", "Turn on the Google Drive API for it.", "Enable the Drive API" to "https://console.cloud.google.com/apis/library/drive.googleapis.com")
        Step(3, "Consent Screen", "Choose External, fill in the name and your email address, and add your own Google account as a test user.", "Consent Screen & Test Users" to "https://console.cloud.google.com/apis/credentials/consent")
        Step(4, "Android Client", "Under Credentials, create an OAuth client ID of type Android with these two values.")
        CopyRow("Package name", context.packageName); CopyRow("SHA-1", sha1)
        Step(5, "Web Client", "Create another one of type Web application. Leave its other fields empty, and paste its client ID here.")
        Entry(id, { id = it.trim(); DriveSync.setClient(context, id); changed() }, "Web client ID", keyboard = KeyboardType.Uri, placeholder = "….apps.googleusercontent.com")
        if (id.isNotEmpty() && !validClientId(id)) Text("A client ID ends in .apps.googleusercontent.com.", color = Gold, fontSize = 13.sp) else if (id.isNotEmpty()) Text("That works. Continue with Google is on now.", color = Green, fontSize = 13.sp)
        Caption("A client ID isn't a secret. It stays on this phone, and a build can also come with one.")
        More("About the hidden folder") { openLink(context, "https://developers.google.com/workspace/drive/api/guides/appdata") }
    }
}

/** The setup guide's own step, first of all: bring everything back, or start here. */
@Composable
fun BackupStep(resumes: Int, changed: () -> Unit, next: () -> Unit, finish: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(resumes) { DriveSync.load(context) }
    val now = DriveSync.now
    var edits by remember { mutableIntStateOf(0) }
    val ready = remember(edits, resumes) { DriveSync.clientId(context) != null }
    var guide by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val signIn = rememberDriveSignIn { if (it == DriveStep.ASK || it == DriveStep.OFFER_RESTORE) choosing = true else next() }
    val restore = rememberOpen { text -> restoreBackup(context, text).also { changed(); finish() } }
    Text("Welcome to FitDash", color = Ink, fontSize = 25.sp, lineHeight = 31.sp, fontFamily = TitleFont, fontWeight = Heavy)
    Text("Backup & Sync comes first, in case you already have data. FitDash works without any account, and nothing leaves this phone unless you choose it here.", color = Muted, fontSize = 15.sp, lineHeight = 21.sp)
    Group {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Box(Modifier.weight(1f)) { CardHead("Continue with Google", Accent) }; Badge("Recommended for sync", Accent) }
        Text("Compressed backups go into a hidden folder of your own Google Drive that only FitDash can open. It's free and automatic, there's no FitDash server, and a new phone gets everything back.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
        if (now.email != null) { Fact("Connected", now.email, Green); if (now.step == DriveStep.ASK || now.step == DriveStep.OFFER_RESTORE) MainButton("Choose What to Keep", Modifier.fillMaxWidth()) { choosing = true } }
        else MainButton(now.busy ?: "Continue with Google", Modifier.fillMaxWidth(), enabled = ready && now.busy == null, onClick = signIn)
        now.problem?.let { Text(it, color = Orange, fontSize = 13.sp) }
        if (!ready && now.email == null) { Text(NOT_SET_UP, color = Gold, fontSize = 13.sp, lineHeight = 18.sp); More("Setup Guide") { guide = true } }
    }
    Group {
        CardHead("Stay Local")
        Text("Everything stays on this phone. You can save and open backup files yourself at any time.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { QuietButton("Import Backup", Modifier.weight(1f), onClick = restore); MainButton("Start Fresh", Modifier.weight(1f), onClick = next) }
    }
    if (guide) DriveGuide({ guide = false }) { edits++ }
    if (choosing) DriveChoice({ choosing = false }) { changed(); finish() }
}
