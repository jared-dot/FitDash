package com.example.fitdash

import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime

private fun openFirst(c: Context, vararg to: Intent) { for (i in to) if (runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return }

/** When the next alarm rings, or null without one. */
@Composable
fun rememberNextAlarm(): Pair<WakeAlarm, Long>? {
    val context = LocalContext.current
    val all by remember { database(context).wake().alarms() }.collectAsState(emptyList())
    return all.mapNotNull { a -> a.ringsAt(System.currentTimeMillis())?.let { a to it } }.minByOrNull { it.second }
}

/** What Android has to allow before an alarm can ring on time and show itself. */
@Composable
private fun AlarmPermits(resumes: Int, allowed: Boolean, ask: () -> Unit) {
    val context = LocalContext.current
    val exact = remember(resumes) { Wake.canRingExactly(context) }
    val shows = remember(resumes) { Wake.canShow(context) }
    if (!allowed) Group { Text("Notifications are off for FitDash, so an alarm can't show itself.", color = Orange, fontSize = 14.sp); MainButton("Allow Notifications", Modifier.fillMaxWidth()) { ask() } }
    if (!exact) Group { Text("Android doesn't let FitDash set exact alarms, so one can ring late.", color = Orange, fontSize = 14.sp); MainButton("Allow Alarms", Modifier.fillMaxWidth()) { if (Build.VERSION.SDK_INT >= 31) openFirst(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null))) } }
    if (!shows) Group { Text("Android doesn't let FitDash open the alarm over the lock screen. It still rings, but you have to tap its notification.", color = Orange, fontSize = 14.sp); MainButton("Allow Full Screen", Modifier.fillMaxWidth()) {
        if (Build.VERSION.SDK_INT >= 34) openFirst(context, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.fromParts("package", context.packageName, null)), Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) } }
}

/** The alarm that goes with the wake time, right under the bedtime. Everything about it is one tap away, and more alarms are behind the last row. */
@Composable
fun WakeCard(t: Targets, resumes: Int, changed: () -> Unit, more: () -> Unit) {
    val context = LocalContext.current
    val all by remember { database(context).wake().alarms() }.collectAsState(null)
    var allowed by remember(resumes) { mutableStateOf(RestNotes.allowed(context)) }
    val ask = rememberNotificationRequest { allowed = it }
    var timing by remember { mutableStateOf(false) }
    var part by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    val list = all ?: return
    val saved = mainAlarm(list, Wake.mainId(context))
    // Before there's one, this is what it would be
    val a = saved ?: WakeAlarm(minute = t.wakeTarget ?: (7 * 60), days = 0b0011111, active = false)
    fun save(x: WakeAlarm) { keep { Wake.keep(context, x, main = true); changed() } }
    fun on(minute: Int) { save(a.copy(active = true, minute = minute)); if (!allowed) ask() }
    val rings = a.ringsAt(System.currentTimeMillis())
    GroupTitle("Wake-Up Alarm")
    if (a.active) AlarmPermits(resumes, allowed) { ask() }
    Rows(
        { SettingSwitch("Wake-Up Alarm", if (rings != null) "${clock(a.minute)}, ${ringsIn(rings, System.currentTimeMillis())}" else if (t.wakeTarget == null && saved == null) "Rings at your wake time until a small task is done" else "Off. Rings at ${clock(t.wakeTarget ?: a.minute)} when it's on", a.active) { want ->
            if (!want) save(a.copy(active = false)) else if (t.wakeTarget == null && saved == null) timing = true else on(t.wakeTarget ?: a.minute) } },
        { Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { DayDots(a.days) { save(a.copy(days = it)) }; Caption(if (a.days == 0) "Rings once" else a.daysText) } },
        { SettingRow("Challenge", a.taskText, detail = "What turns it off") { part = "task" } },
        { SettingRow("Snooze", if (a.snoozes == 0) "Off" else "${a.snoozes}×, ${a.snoozeMinutes} min", detail = "How often at most, and for how long") { part = "snooze" } },
        { RiseRow() },
        { Box { SettingRow("Are You Still Up?", if (a.recheck == 0) "Off" else "After ${a.recheck} min", detail = "Asks later. Without a tap, it rings again") { asking = true }
            Box(Modifier.align(Alignment.BottomEnd)) { Menu(asking, { asking = false }) { listOf(0, 5, 10, 20).forEach { m -> MenuItem(if (m == 0) "Off" else "After $m minutes", m == a.recheck) { asking = false; save(a.copy(recheck = m)) } } } } } },
        { SettingRow("Alarms & Sound", if (list.size > 1) "${list.size} alarms" else null, detail = "More alarms, the sound and vibration", onClick = more) },
        { Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { QuietButton("Test Alarm", Modifier.fillMaxWidth(), icon = Ico.Play) { keep { Wake.test(context, if (a.id == 0L) Wake.keep(context, a, main = true) else a); changed() } } } },
        { Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon24(Ico.Info, null, Muted, 17.dp)
            Text("Android always wins: switching the phone off, force-stopping FitDash or uninstalling it bypasses the alarm. After a restart, it goes on once you've unlocked the phone. Emergency Stop ends it without the challenge after 30 seconds.", Modifier.weight(1f), color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        } }
    )
    if (timing) TimePanel("Wake time", 7 * 60, canClear = false, { timing = false }) { m -> timing = false; if (m != null) on(m) }
    part?.let { p ->
        var x by remember { mutableStateOf(a) }
        var scanning by remember { mutableStateOf(false) }
        Panel(if (p == "task") "Challenge" else "Snooze", { part = null }, listOf("Cancel" to { part = null }, "Save" to if (p == "task" && !x.ready) null else ({ save(x); part = null })), sheet = true) {
            if (p == "task") TaskPick(x, { scanning = true }) { x = it } else SnoozePick(x) { x = it }
        }
        if (scanning) ScanPanel({ scanning = false }) { x = x.copy(code = it) }
    }
}

/** Every alarm, with a switch each. The first visit says plainly what it does before anything is set. */
@Composable
fun AlarmSettings(resumes: Int, changed: () -> Unit) {
    val context = LocalContext.current
    val dao = remember { database(context).wake() }
    val all by remember { dao.alarms() }.collectAsState(null)
    var editing by remember { mutableStateOf<WakeAlarm?>(null) }
    var allowed by remember(resumes) { mutableStateOf(RestNotes.allowed(context)) }
    val ask = rememberNotificationRequest { allowed = it }
    val list = all ?: return
    fun save(a: WakeAlarm) = keep { Wake.keep(context, a); changed() }
    val fresh = { editing = WakeAlarm(minute = Bedtime.wake(prefs(context)) ?: (7 * 60), days = 0b0011111) }
    if (list.isEmpty()) Empty(Ico.Clock, "An alarm you can't sleep through", "It rings until you've done a small task, such as a few sums or scanning a barcode in another room. You choose the task, how often it can be snoozed, and whether it checks later that you're still up.", "Add an Alarm") { fresh() }
    else {
        AlarmPermits(resumes, allowed) { ask() }
        rememberNextAlarm()?.let { (_, at) -> Text("Rings ${ringsIn(at, System.currentTimeMillis())}", Modifier.padding(horizontal = 4.dp), color = Gold, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
        Rows(*list.map { a -> @Composable {
            Row(Modifier.clickable(role = Role.Button, onClickLabel = "Change this alarm") { editing = a }.padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(clock(a.minute), color = if (a.active) Ink else Muted, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Light)
                    Text(listOf(a.label, a.daysText, a.task.label).filter { it.isNotBlank() }.joinToString(" • "), color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
                }
                Switcher(a.active, "${clock(a.minute)} alarm") { on -> save(a.copy(active = on)) }
            }
        } }.toTypedArray())
        QuietButton("Add an Alarm", Modifier.fillMaxWidth(), icon = Ico.Plus) { fresh() }
        GroupTitle("Sound")
        SoundRows()
    }
    GroupTitle("Good to Know")
    Group {
        Help("What it does while it rings", "• It rings until the task is done, for an hour at most.\n• It gets louder, and brings your phone's alarm volume back up to two thirds if it's turned down. Afterwards, your volume is as it was.\n• It gets quiet for a moment while you work on the task.\n• Snoozing works as often as you allowed.\n• Emergency Stop turns it off without the task after 30 seconds. It's always there.")
        Help("What always beats it", "Switching off the phone, force-stopping FitDash or uninstalling it. After a restart, it can only go on ringing once you've unlocked the phone. Do Not Disturb lets alarms through on most phones, but Total Silence doesn't.\n\nFor something you really can't miss, set a second alarm in your phone's clock.")
        Help("On HONOR, Huawei and Samsung", "These phones close apps to save power, and that can hold back an alarm. On HONOR and Huawei, open Settings, Apps, App launch, find FitDash, turn off automatic management and allow all three switches. On Samsung, set Battery to Unrestricted. Then use Test Alarm once, with the phone locked.")
        QuietButton("Open App Settings", Modifier.fillMaxWidth()) { openAppSettings(context) }
    }
    editing?.let { a -> AlarmPanel(a, { editing = null }, if (a.id > 0) ({ keep { dao.delete(a); Wake.schedule(context); Undo.offer("${clock(a.minute)} alarm deleted") { dao.add(a); Wake.schedule(context) } } }) else null, if (a.id > 0) ({ keep { Wake.test(context, a) } }) else null) { save(it); if (!allowed) ask() } }
}

/** How long it takes to get to its loudest. */
@Composable
private fun RiseRow() {
    val context = LocalContext.current
    var rising by remember { mutableStateOf(false) }
    var rise by remember { mutableIntStateOf(WakeSound.rise(context)) }
    val steps = listOf(0 to "Right away", 20 to "20 seconds", 45 to "45 seconds", 90 to "90 seconds")
    Box {
        SettingRow("Gets Louder", if (rise == 0) "Loud right away" else "Over $rise seconds", detail = "Up to at least two thirds of your phone's alarm volume") { rising = true }
        Box(Modifier.align(Alignment.BottomEnd)) { Menu(rising, { rising = false }) { steps.forEach { (s, words) -> MenuItem(if (s == 0) "Loud right away" else "Over $words", s == rise) { rising = false; rise = s; prefs(context).edit().putString("wake_rise", "$s").apply() } } } }
    }
}

@Composable
private fun SoundRows() {
    val context = LocalContext.current
    val p = prefs(context)
    var edits by remember { mutableIntStateOf(0) }
    val pick = rememberLauncherForActivityResult(StartActivityForResult()) { r ->
        @Suppress("DEPRECATION") val uri = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        if (uri != null) { p.edit().putString("wake_sound", "$uri").apply(); edits++ }
    }
    var buzz by remember { mutableStateOf(WakeSound.buzzes(context)) }
    Rows(
        { SettingRow("Sound", remember(edits) { WakeSound.name(context) }) { runCatching { pick.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, WakeSound.uri(context))) }.onFailure { toast(context, "This phone has no sound picker") } } },
        { RiseRow() },
        { SettingSwitch("Vibrate", "Along with the sound", buzz) { buzz = it; p.edit().putBoolean("wake_buzz", it).apply() } }
    )
}

@Composable
private fun AlarmPanel(a: WakeAlarm, close: () -> Unit, delete: (() -> Unit)?, tryIt: (() -> Unit)?, save: (WakeAlarm) -> Unit) {
    var now by remember { mutableStateOf(a) }
    var timing by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    Panel(if (a.id > 0) "Edit Alarm" else "New Alarm", close, listOfNotNull("Cancel" to close, "Save" to if (!now.ready) null else ({ save(now.copy(active = true, label = now.label.trim())); close() })), sheet = true) {
        Text(clock(now.minute), Modifier.fillMaxWidth().clip(SmallShape).clickable(role = Role.Button, onClickLabel = "Change the time") { timing = true }.padding(vertical = 4.dp), color = Ink, fontSize = 54.sp, lineHeight = 62.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center)
        DayDots(now.days) { now = now.copy(days = it) }
        Caption(if (now.days == 0) "Rings once, ${ringsIn(now.nextTime(LocalDateTime.now()).millis(), System.currentTimeMillis())}." else now.daysText)
        Entry(now.label, { now = now.copy(label = it.take(40)) }, "Name, optional")
        CardHead("To Turn It Off", Gold)
        TaskPick(now, { scanning = true }) { now = it }
        CardHead("Snooze", Violet)
        SnoozePick(now) { now = it }
        CardHead("Are You Still Up?", Teal)
        Segments(listOf("Off", "5 min", "10 min", "20 min"), listOf(0, 5, 10, 20).indexOf(now.recheck), compact = true) { now = now.copy(recheck = listOf(0, 5, 10, 20)[it]) }
        Caption(if (now.recheck == 0) "It can ask a little later whether you stayed up." else "${now.recheck} minutes after you turned it off, it asks quietly. Without a tap within 2 minutes, it rings again.")
        if (tryIt != null && now == a) QuietButton("Test Alarm", Modifier.fillMaxWidth(), icon = Ico.Play) { close(); tryIt() }
        if (delete != null) QuietButton("Delete Alarm", Modifier.fillMaxWidth(), Red, icon = Ico.Trash) { delete(); close() }
    }
    if (timing) TimePanel("Alarm", now.minute, canClear = false, { timing = false }) { m -> timing = false; if (m != null) now = now.copy(minute = m) }
    if (scanning) ScanPanel({ scanning = false }) { now = now.copy(code = it) }
}

private val WakeAlarm.ready get() = task != WakeTask.SCAN || code.isNotBlank()

/** "Math, easy, 3 rounds" */
private val WakeAlarm.taskText get() = listOfNotNull(task.label, listOf("easy", "medium", "hard").getOrNull(level - 1).takeIf { task in listOf(WakeTask.MATH, WakeTask.MEMORY, WakeTask.SHAKE) }, "$rounds×".takeIf { task in listOf(WakeTask.MATH, WakeTask.MEMORY, WakeTask.TYPE) }).joinToString(", ")

/** Which task turns it off, how hard it is and how often it has to be done. */
@Composable
private fun ColumnScope.TaskPick(now: WakeAlarm, scan: () -> Unit, change: (WakeAlarm) -> Unit) {
    WakeTask.entries.forEach { t -> Choice(t.label, t.about, now.task == t) { change(now.copy(task = t)); if (t == WakeTask.SCAN && now.code.isBlank()) scan() } }
    if (now.task == WakeTask.SCAN) QuietButton(if (now.code.isBlank()) "Scan the Barcode Now" else "Barcode ${now.code}. Scan Another", Modifier.fillMaxWidth(), icon = Ico.Barcode) { scan() }
    if (now.task in listOf(WakeTask.MATH, WakeTask.MEMORY, WakeTask.SHAKE)) { Text("How hard", color = Muted, fontSize = 14.sp); Segments(listOf("Easy", "Medium", "Hard"), now.level - 1, compact = true) { change(now.copy(level = it + 1)) } }
    if (now.task in listOf(WakeTask.MATH, WakeTask.MEMORY, WakeTask.TYPE)) { Text("How many", color = Muted, fontSize = 14.sp); Segments((1..5).map { "$it" }, now.rounds - 1, compact = true) { change(now.copy(rounds = it + 1)) } }
}

@Composable
private fun ColumnScope.SnoozePick(now: WakeAlarm, change: (WakeAlarm) -> Unit) {
    Segments(listOf("Off", "1×", "2×", "3×", "5×"), listOf(0, 1, 2, 3, 5).indexOf(now.snoozes), compact = true) { change(now.copy(snoozes = listOf(0, 1, 2, 3, 5)[it])) }
    if (now.snoozes > 0) Segments(listOf(3, 5, 10, 15).map { "$it min" }, listOf(3, 5, 10, 15).indexOf(now.snoozeMinutes), compact = true) { change(now.copy(snoozeMinutes = listOf(3, 5, 10, 15)[it])) }
}

@Composable
private fun ScanPanel(close: () -> Unit, found: (String) -> Unit) = Panel("Scan a Barcode", close, listOf("Cancel" to close)) {
    Text("Pick something you never move, away from your bed, such as your toothpaste or a cereal box.", color = Muted, fontSize = 14.sp)
    ScanCode("It's only used to read the barcode.", { found(it); close(); true }, Modifier.fillMaxWidth().height(300.dp))
}

/** The seven days as round switches. */
@Composable
private fun DayDots(days: Int, change: (Int) -> Unit) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { (0..6).forEach { i ->
    val on = days shr i and 1 == 1
    DayDot("MTWTFSS"[i].toString(), listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")[i], on) { change(days xor (1 shl i)) }
} }

@Composable
private fun DayDot(letter: String, name: String, on: Boolean, tap: () -> Unit) = Box(Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (on) fillOf(Accent) else FieldBg).border(1.dp, if (on) fillOf(Accent) else Line, androidx.compose.foundation.shape.CircleShape)
    .toggleable(on, role = Role.Checkbox) { tap() }.semantics { contentDescription = name }, contentAlignment = Alignment.Center) { Text(letter, color = if (on) textOn(fillOf(Accent)) else Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
