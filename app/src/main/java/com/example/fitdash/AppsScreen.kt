package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val RENPHO = "com.renpho.health"
/** Apps without a connection of their own, and what does work with each of them today. */
private val others = listOf(
    "Fitbit" to "Its data comes through Google Health, above, or through Health Connect.",
    "Samsung Health" to "In its settings, open Health Connect and allow sharing. Then FitDash reads it from there.",
    "Oura" to "If its app offers Health Connect in its settings, turn that on.", "Withings" to "If its app offers Health Connect in its settings, turn that on.", "Polar Flow" to "If its app offers Health Connect in its settings, turn that on.",
    "Garmin Connect" to "If its app offers Health Connect in its settings, turn that on. Garmin's own interface is only open to approved companies.", "COROS" to "If its app offers Health Connect in its settings, turn that on. COROS gives access to its own interface only on application.",
    "Strava" to "If its app offers Health Connect in its settings, turn that on. A direct connection needs a secret that an app without a server can't keep safe.",
    "Mealie" to "There's no direct connection. In the Food Diary, import the recipe from its original web page under Recipes, From a Link.", "Tandoor" to "There's no direct connection. In the Food Diary, import the recipe from its original web page under Recipes, From a Link.")

/** One app in the list. */
@Composable
private fun AppCard(name: String, color: Color, about: String, status: String, statusColor: Color, open: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(start = 14.dp, end = 10.dp, top = 13.dp, bottom = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        val fill = fillOf(color)
        Box(Modifier.size(44.dp).clip(SmallShape).background(fill), contentAlignment = Alignment.Center) { Text(name.take(1), color = textOn(fill), fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        Column(Modifier.weight(1f).padding(horizontal = 13.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(about, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
            Text(status, color = statusColor, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        }
        Icon24(Ico.Right, null, Faint, 18.dp)
    }

/** Everything FitDash can get data from. */
@Composable
fun AppsAndDevices(granted: Set<String>?, resumes: Int, changed: () -> Unit, open: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val updates = GoogleHealth.updates
    val renpho = renphoSeen(granted, resumes)
    val ring = ringSeen(granted, resumes)
    val available = Health.available(context)
    val missing = remember(granted) { Health.missing(context, granted.orEmpty()) }
    val localOn = available && !granted.isNullOrEmpty()
    val googleOn = remember(updates) { GoogleHealth.signedIn(context) }
    val googleError = remember(updates) { GoogleHealth.error(context) }

    Segments(listOf("All", "Connected"), tab) { tab = it }
    val all = tab == 0
    val latest = ring?.latest?.values?.maxOrNull()
    // One list, like every other list of rows in Settings
    val connections = listOfNotNull<@Composable () -> Unit>(if (all || localOn) ({ AppCard("Health Connect", Teal, "Steps, sleep, food, weight and body fat from the apps on this phone",
        when { !available -> "Unavailable"; granted == null -> "Checking…"; !localOn -> "Not connected"; missing.isEmpty() -> "Connected"; else -> "Connected, but not to ${missing.joinToString(" or ")}" },
        if (localOn && missing.isEmpty()) Green else if (granted == null) Muted else Orange) { open(SettingsPage.HEALTH) } }) else null, if (all || googleOn) ({ AppCard("Google Health", Blue, "Steps, sleep, activities, heart and recovery readings, weight and body fat straight from your Google account",
        when { GoogleHealth.running -> "Syncing…"; googleOn && googleError != null -> "Connected, with a problem"; googleOn -> "Connected"; googleError != null -> "Needs a new sign-in"; else -> "Not connected" },
        if (googleOn && googleError == null) Green else if (googleError != null) Orange else Muted) { open(SettingsPage.GOOGLE) } }) else null, if (all || renpho != null) ({ AppCard("Renpho Health", Violet, "Weight and body fat from your scale, through Health Connect",
        if (renpho != null) "Connected. Last weigh-in: ${dayTitle(renpho)}" else "Not set up", if (renpho != null) Green else Muted) { open(SettingsPage.RENPHO) } }) else null, if (all || latest != null) ({ AppCard("RingConn", Green, "Sleep, steps, heart rate and blood oxygen from your ring, through Health Connect",
        if (latest != null) "Connected. Last reading: ${dayTitle(latest.toLocalDate())}" else "Not set up", if (latest != null) Green else Muted) { open(SettingsPage.RINGCONN) } }) else null)
    if (connections.isNotEmpty()) Rows(*connections.toTypedArray())
    if (connections.isEmpty()) Text("Nothing is connected yet. Health Connect is the quickest way to start.", Modifier.padding(horizontal = 4.dp, vertical = 8.dp), color = Muted, fontSize = 14.sp)

    val apps = HealthSources.shared.filter { a -> !Health.arrived[a.id]?.latest.isNullOrEmpty() || HealthKind.entries.any { HealthSources.chosen(context, it) == a.id } }
    if (googleOn || apps.isNotEmpty()) {
        GroupTitle("What Comes First")
        SourceOrder(googleOn, apps, changed)
    }
    if (all) {
        GroupTitle("Other Apps")
        var about by remember { mutableStateOf<Pair<String, String>?>(null) }
        Rows(*others.map { o -> @Composable { SettingRow(o.first) { about = o } } }.toTypedArray())
        Text("FitDash doesn't connect to these directly. Most of them can share through Health Connect, and then their data is already here.", Modifier.padding(horizontal = 4.dp), color = Muted, fontSize = 13.sp)
        about?.let { (name, text) -> Panel(name, { about = null }) { Text(text, color = Ink, fontSize = 15.sp, lineHeight = 22.sp) } }
    }
}

/** For each kind of data, the source that counts. An app that shares through Health Connect stands next to it, and then its records come first in there. */
@Composable
private fun SourceOrder(google: Boolean, apps: List<SharedApp>, changed: () -> Unit) = Group {
    val context = LocalContext.current
    HealthKind.entries.forEach { kind ->
        val from = listOf(HealthConnectSource.id to HealthConnectSource.name) + apps.filter { kind in it.kinds }.map { it.id to it.name } + HealthSources.direct.filter { google && kind in it.kinds }.map { it.id to it.name }
        if (from.size > 1) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            var first by remember(kind) { mutableStateOf(HealthSources.chosen(context, kind) ?: HealthConnectSource.id) }
            Text(kind.label, color = Ink, fontSize = 15.sp)
            fun pick(i: Int) { first = from[i].first; HealthSources.choose(context, kind, first); changed() }
            val on = from.indexOfFirst { it.first == first }.coerceAtLeast(0)
            if (from.size == 2) Segments(from.map { it.second }, on, compact = true) { pick(it) } else Chips(from.map { it.second }, { it == on }) { pick(it) }
        }
    }
    Text("Each day counts from one source only, so nothing is added up twice. The others fill days the first has nothing for. Food comes from your diary and Health Connect.",
        color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
}

/** Signing in to Google Health with your own OAuth client, and what came of it. */
@Composable
fun GoogleHealthPage(resumes: Int, changed: () -> Unit) {
    val context = LocalContext.current
    val updates = GoogleHealth.updates
    val on = remember(updates) { GoogleHealth.signedIn(context) }
    val error = remember(updates) { GoogleHealth.error(context) }
    val at = remember(updates) { GoogleHealth.syncedAt(context) }
    var client by remember { mutableStateOf(GoogleHealth.client(context)) }
    var leaving by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(updates, resumes) { while (true) { now = System.currentTimeMillis(); delay(20_000) } }
    // The dashboard reads again once something new has arrived
    LaunchedEffect(on) { if (on) changed() }

    Group {
        Text(when { GoogleHealth.running -> "Syncing…"; on -> "Connected"; else -> "Not connected" }, color = if (on) Green else Muted, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        if (error != null) Text(error, color = Orange, fontSize = 14.sp, lineHeight = 20.sp)
        if (on) {
            Fact("Last sync", at?.let { ago(it, now) } ?: "Not yet")
            val known = remember(updates) { GoogleHealth.known(context) }
            Fact("Steps", days(known.steps.count { it.value > 0 }))
            Fact("Sleep", "${known.sleep.size} ${if (known.sleep.size == 1) "night" else "nights"}")
            Fact("Heart rate", days(known.heart.size))
            Fact("Weight and body fat", days((known.weight.keys + known.fat.keys).size))
            MainButton("Sync Now", Modifier.fillMaxWidth(), enabled = !GoogleHealth.running) { GoogleHealth.syncNow(context.applicationContext) }
            QuietButton("Disconnect", Modifier.fillMaxWidth(), Orange) { leaving = true }
            Text("Looks for new data every 15 minutes while FitDash is open. Health Connect still comes first until you change that under Apps & Devices.", color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        } else {
            Entry(client, { client = it.trim(); GoogleHealth.saveClient(context, client) }, "OAuth Client ID", keyboard = KeyboardType.Uri, placeholder = "….apps.googleusercontent.com")
            if (client.isNotEmpty() && !validClientId(client)) Text("A client ID ends in .apps.googleusercontent.com.", color = Gold, fontSize = 13.sp)
            MainButton("Connect Google Health", Modifier.fillMaxWidth(), enabled = validClientId(client) && !GoogleHealth.running) { GoogleHealth.signIn(context.applicationContext) }
            Text("Your browser asks which account to use and what FitDash may read. The sign-in is encrypted, stays on this phone and is left out of backups.", color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
    if (!on) {
        GroupTitle("One-Time Setup")
        val sha1 = remember { signingSha1(context) }
        Group {
            Text("Google only shares health data with a Google Cloud project, and your own is free.", color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
            listOf("Create a project in Google Cloud and turn on the Google Health API.",
                "Under Audience, choose External and add your own Google account as a test user.",
                "Under Data Access, add the read-only Google Health scopes for activity, sleep, and health metrics.",
                "Under Clients, create an Android client with the package name and SHA-1 below. In its Advanced Settings, turn on the custom URI scheme.",
                "Paste its client ID above and connect.").forEachIndexed { i, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text("${i + 1}.", color = Muted, fontSize = 14.sp); Text(step, Modifier.weight(1f), color = Muted, fontSize = 14.sp, lineHeight = 20.sp) }
            }
            QuietButton("Open Google Cloud", Modifier.fillMaxWidth(), icon = Ico.Launch) { openLink(context, "https://console.cloud.google.com/apis/library/health.googleapis.com") }
            Rule()
            CopyRow("Package name", context.packageName)
            CopyRow("SHA-1", sha1)
            Rule()
            Text("While the project is in Testing, Google ends the sign-in after 7 days. Publishing the project under Audience stops that. For your own use it doesn't need Google's review, so its warning about an unverified app is expected.", color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
    if (leaving) ConfirmPanel("Disconnect Google Health?", "FitDash forgets the sign-in and what it read from Google Health. Weigh-ins it already saved stay in your history. Health Connect isn't affected.", "Disconnect", { leaving = false }) {
        GoogleHealth.disconnect(context.applicationContext); changed()
    }
}

@Composable
fun CopyRow(label: String, value: String) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(label, color = Muted, fontSize = 13.sp); Text(value.ifEmpty { "Couldn't be read" }, color = Ink, fontSize = 14.sp, lineHeight = 19.sp) }
        if (value.isNotEmpty()) IconBtn(Ico.Copy, "Copy $label", Muted) { copyText(context, label, value); toast(context, "Copied") }
    }
}

/** The day of the last weigh-in a Renpho app put into Health Connect, or null. */
@Composable
private fun renphoSeen(granted: Set<String>?, resumes: Int): LocalDate? {
    val context = LocalContext.current
    LaunchedEffect(granted, resumes) { if (!granted.isNullOrEmpty()) attempt { Health.readBody(context) } }
    return Health.scales?.filterKeys { "renpho" in it.lowercase() }?.values?.maxOrNull()?.toLocalDate()
}

@Composable
fun RenphoPage(granted: Set<String>?, resumes: Int, ask: (Set<String>) -> Unit) {
    val context = LocalContext.current
    val seen = renphoSeen(granted, resumes)
    val missing = remember(granted) { Health.missing(context, granted.orEmpty()).filter { it == "weight" || it == "body fat" } }
    Group {
        Text(if (seen != null) "Connected through Health Connect" else "No Renpho weigh-ins in Health Connect yet", color = if (seen != null) Green else Muted, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        if (seen != null) Fact("Last weigh-in", dayTitle(seen))
        Text("1. In Renpho Health, tap Me, then Apps, then Health Connect. Allow weight and body fat.", color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
        MainButton("Open Renpho Health", Modifier.fillMaxWidth()) { openApp(context, RENPHO) }
        Text(if (missing.isEmpty() && granted != null) "2. FitDash may already read weight and body fat." else "2. Let FitDash read ${missing.joinToString(" and ").ifEmpty { "weight and body fat" }}.", color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
        if (missing.isNotEmpty() && Health.available(context)) QuietButton("Allow in Health Connect", Modifier.fillMaxWidth()) { ask(Health.permissions(context) + HealthSync.permissions.values) }
        else QuietButton("Open Health Connect", Modifier.fillMaxWidth(), icon = Ico.Launch) { openHealthConnect(context) }
        Text("3. Weigh yourself. It shows up with the next sync.", color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
    }
    Group { Text("Renpho has no official sign-in for other apps. The unofficial one needs your password and signs you out of Renpho Health on your phone, so FitDash doesn't use it.", color = Muted, fontSize = 13.sp, lineHeight = 18.sp) }
}

/** What RingConn put into Health Connect during the last week. Null until it was looked up. */
@Composable
private fun ringSeen(granted: Set<String>?, resumes: Int): Health.FromApp? {
    val context = LocalContext.current
    LaunchedEffect(granted, resumes) { if (!granted.isNullOrEmpty()) attempt { Health.lookFor(context, RINGCONN) } }
    return Health.arrived[RINGCONN.id]
}

private val clockTime = java.time.format.DateTimeFormatter.ofPattern("h:mm a")

/** RingConn as a source like Google Health, over the one way there is: Health Connect. It says what really arrived and when, and what never will. */
@Composable
fun RingConnPage(granted: Set<String>?, resumes: Int, changed: () -> Unit, ask: (Set<String>) -> Unit) {
    val context = LocalContext.current
    val ring = ringSeen(granted, resumes)
    val on = !ring?.latest.isNullOrEmpty()
    // Before the first look, nothing is said about it
    val known = ring != null || granted?.isEmpty() == true
    val available = remember(resumes) { Health.available(context) }
    val missing = remember(granted) { Health.missingFromRing(granted.orEmpty()) }
    var live by remember(resumes) { mutableStateOf(prefs(context).getBoolean("live", false)) }
    var typing by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    // While this page is open, new data shows within seconds of RingConn handing it over
    LaunchedEffect(granted, resumes, live) {
        while (live && !granted.isNullOrEmpty()) {
            if (!busy && attempt { Health.anythingNew(context) }.getOrDefault(false)) { attempt { Health.sync(context, "RingConn") }; attempt { Health.lookFor(context, RINGCONN) } }
            now = System.currentTimeMillis(); delay(10_000)
        }
    }
    Group {
        Text(when { !available -> "Health Connect isn't available on this phone"; busy -> "Syncing…"; !known -> "Checking…"; on -> "Connected through Health Connect"; else -> "Nothing from RingConn yet" }, color = if (on) Green else Muted, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        if (on) {
            Fact("Last synced", SyncLog.lookedAt(context)?.let { ago(it, now) } ?: "Not yet")
            ring?.sentAt?.let { Fact("RingConn last sent data", ago(it, now)) }
            Rule()
            ring?.latest?.forEach { (name, at) -> Fact(name.replaceFirstChar { it.uppercase() }, "${dayTitle(at.toLocalDate())}, ${at.format(clockTime)}") }
        } else Text("RingConn shares with Health Connect, and FitDash reads it there. You set it up once.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
        if (on && !live) { Text("FitDash is still showing sample data.", color = Orange, fontSize = 14.sp); MainButton("Use Live Data", Modifier.fillMaxWidth()) { live = true; prefs(context).edit().putBoolean("live", true).apply(); changed() } }
        else if (on) {
            MainButton("Sync Now", Modifier.fillMaxWidth(), enabled = !busy) { busy = true; scope.launch {
                val done = attempt { Health.sync(context, "Refresh", fresh = true); Health.syncBody(context); Health.lookFor(context, RINGCONN) }
                busy = false; now = System.currentTimeMillis(); changed(); if (done.isFailure) toast(context, "Health Connect couldn't be read. Try again in a moment.")
            } }
            QuietButton("Open RingConn", Modifier.fillMaxWidth(), icon = Ico.Launch) { openApp(context, RINGCONN.pkg) }
            Caption("RingConn decides when it sends something, usually when its own app syncs with the ring. If this looks old, open RingConn for a moment and come back.")
        }
    }
    if (known && !on || granted != null && missing.isNotEmpty()) {
        GroupTitle("One-Time Setup")
        Group {
            Text("1. In RingConn, tap Me, then Data Management, then Connect to Health Connect. Tap Sync to Health Connect and allow what you want to share.", color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
            if (!on) MainButton("Open RingConn", Modifier.fillMaxWidth()) { openApp(context, RINGCONN.pkg) }
            Text(if (missing.isEmpty() && granted != null) "2. FitDash may already read what the ring sends." else "2. Let FitDash read ${missing.joinToString(", ").ifEmpty { "sleep, steps and heart rate" }}.", color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
            if (missing.isNotEmpty() && available) QuietButton("Allow in Health Connect", Modifier.fillMaxWidth()) { ask(Health.permissions(context) + Health.recoveryPermissions + HealthSync.permissions.values) }
        }
    }
    if (on && live) Group { BackgroundSyncRow(resumes) }
    GroupTitle("Put RingConn First")
    Rows(*RINGCONN.kinds.map { kind -> @Composable {
        var first by remember { mutableStateOf(HealthSources.chosen(context, kind) == RINGCONN.id) }
        SettingSwitch(if (kind == HealthKind.HEART) "Heart Rate & Blood Oxygen" else kind.label, if (first) "RingConn counts. Other apps fill the days it has nothing for." else "Whichever app has the most for a day counts.", first) {
            first = it; if (it) HealthSources.choose(context, kind, RINGCONN.id) else HealthSources.unchoose(context, kind); changed() }
    } }.toTypedArray())
    Group {
        Text("Heart rate variability and RingConn's own scores stay in RingConn. What it shows there, you can type in, and it counts toward your baseline.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
        QuietButton("Type In a Reading", Modifier.fillMaxWidth(), icon = Ico.Plus) { typing = true }
    }
    if (typing) ReadingPanel { typing = false }
}
