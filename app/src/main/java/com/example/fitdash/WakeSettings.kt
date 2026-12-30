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

/** "5:45 am", with the day in front when it isn't within the next 24 hours. */
fun nextRing(at: Long, now: Long): String = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).let { t -> (if (at - now < 24 * 3_600_000L) "" else t.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() } + " ") + clock(t.hour * 60 + t.minute) }

/** On the Sleep card: when the next alarm rings, or just the way to them. */
@Composable
fun AlarmPill(open: () -> Unit) {
    val next = rememberNextAlarm()?.second
    val time = next?.let { nextRing(it, System.currentTimeMillis()) }
    Row(Modifier.padding(top = 5.dp).clip(Pill).background(Ink.copy(alpha = if (Look.now.dark) 0.10f else 0.06f)).clickable(role = Role.Button, onClickLabel = "Open alarms", onClick = open).semantics(mergeDescendants = true) { contentDescription = if (time != null) "Alarm at $time" else "Alarms, none is on" }
        .heightIn(min = 40.dp).padding(start = 11.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon24(Ico.Clock, null, if (time != null) Violet else Muted, 18.dp)
        Text(time ?: "Alarm", color = if (time != null) Ink else Muted, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = if (time != null) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}

/** Under the bedtime: the one way from there to the alarms. */
@Composable
fun AlarmsRow(open: () -> Unit) {
    val next = rememberNextAlarm()
    Rows({ SettingRow("Alarms", next?.let { nextRing(it.second, System.currentTimeMillis()) } ?: "Off", detail = next?.let { "Rings ${ringsIn(it.second, System.currentTimeMillis())}" } ?: "Ring until a small task is done", onClick = open) })
}

/** Every alarm, with a switch each. A tap opens everything about one of them, and a swipe to the left deletes it. `adding` is on while a new one is made, which the plus at the top starts. */
@Composable
fun AlarmSettings(resumes: Int, adding: Boolean, add: (Boolean) -> Unit, changed: () -> Unit) {
    val context = LocalContext.current
    val dao = remember { database(context).wake() }
    val all by remember { dao.alarms() }.collectAsState(null)
    var editing by remember { mutableStateOf<WakeAlarm?>(null) }
    var allowed by remember(resumes) { mutableStateOf(RestNotes.allowed(context)) }
    val ask = rememberNotificationRequest { allowed = it }
    val list = all ?: return
    fun remove(a: WakeAlarm) { keep { dao.delete(a); Wake.schedule(context) }; Undo.offer("${clock(a.minute)} alarm deleted") { dao.add(a); Wake.schedule(context) } }
    if (list.isEmpty()) Empty(Ico.Clock, "An alarm you can't sleep through", "It rings until you've done a small task, such as a few sums or scanning a barcode in another room. You choose the task, how often it can be snoozed, and whether it checks later that you're still up.", "Add an Alarm") { add(true) }
    else {
        if (list.any { it.active }) AlarmPermits(resumes, allowed) { ask() }
        rememberNextAlarm()?.let { (_, at) -> Text("Rings ${ringsIn(at, System.currentTimeMillis())}", Modifier.padding(horizontal = 16.dp), color = Muted, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
        Rows(*list.map { a -> @Composable { key(a.id) {
            SwipeAway("the ${clock(a.minute)} alarm", delete = { remove(a) }) {
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Change this alarm") { editing = a }.padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(clock(a.minute), color = smooth(if (a.active) Ink else Muted), fontSize = 38.sp, lineHeight = 46.sp, fontWeight = FontWeight.Light, maxLines = 1)
                        Text(listOf(a.label, a.daysText, a.task.label).filter { it.isNotBlank() }.joinToString(", "), color = Muted, fontSize = 14.sp, lineHeight = 19.sp)
                    }
                    Switcher(a.active, "${clock(a.minute)} alarm") { on -> keep { Wake.keep(context, a.copy(active = on)); changed() }; if (on && !allowed) ask() }
                }
            }
        } } }.toTypedArray())
    }
    GroupTitle("Good to Know")
    Group {
        Help("What It Does While It Rings", "• It rings until the task is done, for an hour at most.\n• It gets louder, and brings your phone's alarm volume back up to two thirds if it's turned down. Afterwards, your volume is as it was.\n• It gets quiet for a moment while you work on the task.\n• Snoozing works as often as you allowed, and not once more.\n• Emergency Stop ends it without the task, after 30 seconds of waiting.")
        Help("What Always Beats It", "Switching off the phone, force-stopping FitDash or uninstalling it. After a restart, it can only go on ringing once you've unlocked the phone. Do Not Disturb lets alarms through on most phones, but Total Silence doesn't.\n\nFor something you really can't miss, set a second alarm in your phone's own clock.")
        Help("On HONOR, Huawei and Samsung", "These phones close apps to save power, and that can hold back an alarm. On HONOR and Huawei, open Settings, Apps, App launch, find FitDash, turn off automatic management and allow all three switches. On Samsung, set Battery to Unrestricted. Then use Test Alarm once, with the phone locked.")
        QuietButton("Open App Settings", Modifier.fillMaxWidth()) { openAppSettings(context) }
    }
    val a = editing ?: if (adding) remember { WakeAlarm(minute = Bedtime.wake(prefs(context)) ?: (7 * 60), days = 0b0011111) } else null
    if (a != null) AlarmPanel(a, WakeSound.of(context, a.id), { editing = null; add(false) }, if (a.id > 0) ({ remove(a) }) else null) { x, tone, tryIt ->
        keep { val kept = Wake.keep(context, x); WakeSound.save(context, kept.id, tone); changed(); if (tryIt) Wake.test(context, kept) }
        if (!allowed) ask()
    }
}

/** Everything about one alarm on one sheet: the time, the days, how it sounds, and what it takes to turn it off. The longer choices open under their own row. */
@Composable
private fun AlarmPanel(a: WakeAlarm, was: AlarmTone, close: () -> Unit, delete: (() -> Unit)?, save: (WakeAlarm, AlarmTone, Boolean) -> Unit) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(a) }
    var tone by remember { mutableStateOf(was) }
    var open by remember { mutableStateOf("") }
    var timing by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(StartActivityForResult()) { r ->
        @Suppress("DEPRECATION") val uri = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        if (uri != null) tone = tone.copy(sound = "$uri")
    }
    fun done(tryIt: Boolean) { save(now.copy(active = true, label = now.label.trim()), tone, tryIt); close() }
    @Composable fun More(name: String, value: String, detail: String, content: @Composable ColumnScope.() -> Unit) = Column {
        SettingRow(name, value, detail = detail) { open = if (open == name) "" else name }
        Unfold(open == name) { Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
    }
    Panel(if (a.id > 0) "Edit Alarm" else "New Alarm", close, listOf("Cancel" to close, "Save" to if (!now.ready) null else ({ done(false) })), sheet = true) {
        if (Look.now.glass) TimeWheels(now.minute) { now = now.copy(minute = it) }
        else Text(clock(now.minute), Modifier.fillMaxWidth().clip(SmallShape).clickable(role = Role.Button, onClickLabel = "Change the time") { timing = true }.padding(vertical = 4.dp), color = Ink, fontSize = 54.sp, lineHeight = 62.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center)
        DayDots(now.days) { now = now.copy(days = it) }
        Text(if (now.days == 0) "Rings once, ${ringsIn(now.nextTime(LocalDateTime.now()).millis(), System.currentTimeMillis())}" else now.daysText, Modifier.fillMaxWidth(), color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
        Entry(now.label, { now = now.copy(label = it.take(40)) }, "Name, optional")
        Rows(
            { More("Challenge", now.taskText, "What turns it off") { TaskPick(now, { scanning = true }) { now = it } } },
            { More("Snooze", if (now.snoozes == 0) "Off" else "${now.snoozes}×, ${now.snoozeMinutes} min", "How often at most, and for how long") { SnoozePick(now) { now = it } } },
            { More("Are You Still Up?", if (now.recheck == 0) "Off" else "After ${now.recheck} min", "Asks later. Without a tap, it rings again") {
                Segments(listOf("Off", "5 min", "10 min", "20 min"), listOf(0, 5, 10, 20).indexOf(now.recheck), compact = true) { now = now.copy(recheck = listOf(0, 5, 10, 20)[it]) }
            } })
        Rows(
            { SettingRow("Sound", remember(tone.sound) { WakeSound.name(context, tone.sound) }) { runCatching { pick.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true).putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, WakeSound.uri(context, tone.sound))) }.onFailure { toast(context, "This phone has no sound picker") } } },
            { SettingSwitch("Vibration", "Along with the sound", tone.buzz) { tone = tone.copy(buzz = it) } },
            { More("Gets Louder", if (tone.rise == 0) "Loud right away" else "Over ${tone.rise} seconds", "Up to at least two thirds of your phone's alarm volume") {
                Segments(listOf("At once", "20 s", "45 s", "90 s"), rises.indexOf(tone.rise), compact = true) { tone = tone.copy(rise = rises[it]) }
            } })
        QuietButton(if (now == a && tone == was && a.id > 0) "Test Alarm" else "Save and Test", Modifier.fillMaxWidth(), enabled = now.ready, icon = Ico.Play) { done(true) }
        if (delete != null) QuietButton("Delete Alarm", Modifier.fillMaxWidth(), Red, icon = Ico.Trash) { delete(); close() }
    }
    if (timing) TimePanel("Alarm", now.minute, canClear = false, { timing = false }) { m -> timing = false; if (m != null) now = now.copy(minute = m) }
    if (scanning) ScanPanel({ scanning = false }) { now = now.copy(code = it) }
}

/** Seconds until it's at its loudest. */
private val rises = listOf(0, 20, 45, 90)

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
