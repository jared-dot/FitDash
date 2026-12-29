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

/** Every alarm, with a switch each. The first visit says plainly what it does before anything is set. */
@Composable
fun AlarmSettings(resumes: Int) {
    val context = LocalContext.current
    val dao = remember { database(context).wake() }
    val all by remember { dao.alarms() }.collectAsState(null)
    var editing by remember { mutableStateOf<WakeAlarm?>(null) }
    var allowed by remember(resumes) { mutableStateOf(RestNotes.allowed(context)) }
    val ask = rememberNotificationRequest { allowed = it }
    val exact = remember(resumes) { Wake.canRingExactly(context) }
    val shows = remember(resumes) { Wake.canShow(context) }
    val list = all ?: return
    fun save(a: WakeAlarm) = keep {
        val fresh = a.copy(nextAt = if (a.days == 0) a.nextTime(LocalDateTime.now()).millis() else null)
        if (a.id == 0L) dao.add(fresh) else dao.update(fresh)
        Wake.schedule(context)
    }
    val fresh = { editing = WakeAlarm(minute = Bedtime.wake(prefs(context)) ?: (7 * 60), days = 0b0011111) }
    if (list.isEmpty()) Empty(Ico.Clock, "An alarm you can't sleep through", "It rings until you've done a small task, such as a few sums or scanning a barcode in another room. You choose the task, how often it can be snoozed, and whether it checks later that you're still up.", "Add an Alarm") { fresh() }
    else {
        if (!allowed) Group { Text("Notifications are off for FitDash, so an alarm can't show itself.", color = Orange, fontSize = 14.sp); MainButton("Allow Notifications", Modifier.fillMaxWidth()) { ask() } }
        if (!exact) Group { Text("Android doesn't let FitDash set exact alarms, so one can ring late.", color = Orange, fontSize = 14.sp); MainButton("Allow Alarms", Modifier.fillMaxWidth()) { if (Build.VERSION.SDK_INT >= 31) openFirst(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null))) } }
        if (!shows) Group { Text("Android doesn't let FitDash open the alarm over the lock screen. It still rings, but you have to tap its notification.", color = Orange, fontSize = 14.sp); MainButton("Allow Full Screen", Modifier.fillMaxWidth()) {
            if (Build.VERSION.SDK_INT >= 34) openFirst(context, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.fromParts("package", context.packageName, null)), Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) } }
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
        Help("On HONOR, Huawei and Samsung", "These phones close apps to save power, and that can hold back an alarm. On HONOR and Huawei, open Settings, Apps, App launch, find FitDash, turn off automatic management and allow all three switches. On Samsung, set Battery to Unrestricted. Then use Try It on an alarm once, with the phone locked.")
        QuietButton("Open App Settings", Modifier.fillMaxWidth()) { openAppSettings(context) }
    }
    editing?.let { a -> AlarmPanel(a, { editing = null }, if (a.id > 0) ({ keep { dao.delete(a); Wake.schedule(context); Undo.offer("${clock(a.minute)} alarm deleted") { dao.add(a); Wake.schedule(context) } } }) else null, if (a.id > 0) ({ keep { Wake.test(context, a) } }) else null) { save(it); if (!allowed) ask() } }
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
    var rising by remember { mutableStateOf(false) }
    val rise = remember(edits) { WakeSound.rise(context) }
    var buzz by remember { mutableStateOf(WakeSound.buzzes(context)) }
    val steps = listOf(0 to "Right away", 20 to "20 seconds", 45 to "45 seconds", 90 to "90 seconds")
    Rows(
        { SettingRow("Sound", remember(edits) { WakeSound.name(context) }) { runCatching { pick.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, WakeSound.uri(context))) }.onFailure { toast(context, "This phone has no sound picker") } } },
        { Box { SettingRow("Loudest After", steps.firstOrNull { it.first == rise }?.second ?: "$rise seconds") { rising = true }; Box(Modifier.align(Alignment.BottomEnd)) { Menu(rising, { rising = false }) { steps.forEach { (s, words) -> MenuItem(words, s == rise) { rising = false; p.edit().putString("wake_rise", "$s").apply(); edits++ } } } } } },
        { SettingSwitch("Vibrate", "Along with the sound", buzz) { buzz = it; p.edit().putBoolean("wake_buzz", it).apply() } }
    )
}

@Composable
private fun AlarmPanel(a: WakeAlarm, close: () -> Unit, delete: (() -> Unit)?, tryIt: (() -> Unit)?, save: (WakeAlarm) -> Unit) {
    var now by remember { mutableStateOf(a) }
    var timing by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    val ready = now.task != WakeTask.SCAN || now.code.isNotBlank()
    Panel(if (a.id > 0) "Edit Alarm" else "New Alarm", close, listOfNotNull("Cancel" to close, "Save" to if (!ready) null else ({ save(now.copy(active = true, label = now.label.trim())); close() })), sheet = true) {
        Text(clock(now.minute), Modifier.fillMaxWidth().clip(SmallShape).clickable(role = Role.Button, onClickLabel = "Change the time") { timing = true }.padding(vertical = 4.dp), color = Ink, fontSize = 54.sp, lineHeight = 62.sp, fontWeight = FontWeight.Light, textAlign = TextAlign.Center)
        DayDots(now.days) { now = now.copy(days = it) }
        Caption(if (now.days == 0) "Rings once, ${ringsIn(now.nextTime(LocalDateTime.now()).millis(), System.currentTimeMillis())}." else now.daysText)
        Entry(now.label, { now = now.copy(label = it.take(40)) }, "Name, optional")
        CardHead("To Turn It Off", Gold)
        WakeTask.entries.forEach { t -> Choice(t.label, t.about, now.task == t) { now = now.copy(task = t); if (t == WakeTask.SCAN && now.code.isBlank()) scanning = true } }
        if (now.task == WakeTask.SCAN) QuietButton(if (now.code.isBlank()) "Scan the Barcode Now" else "Barcode ${now.code}. Scan Another", Modifier.fillMaxWidth(), icon = Ico.Barcode) { scanning = true }
        if (now.task in listOf(WakeTask.MATH, WakeTask.MEMORY, WakeTask.SHAKE)) { Text("How hard", color = Muted, fontSize = 14.sp); Segments(listOf("Easy", "Medium", "Hard"), now.level - 1, compact = true) { now = now.copy(level = it + 1) } }
        if (now.task in listOf(WakeTask.MATH, WakeTask.MEMORY, WakeTask.TYPE)) { Text("How many", color = Muted, fontSize = 14.sp); Segments((1..5).map { "$it" }, now.rounds - 1, compact = true) { now = now.copy(rounds = it + 1) } }
        CardHead("Snooze", Violet)
        Segments(listOf("Off", "1×", "2×", "3×", "5×"), listOf(0, 1, 2, 3, 5).indexOf(now.snoozes), compact = true) { now = now.copy(snoozes = listOf(0, 1, 2, 3, 5)[it]) }
        if (now.snoozes > 0) Segments(listOf(3, 5, 10, 15).map { "$it min" }, listOf(3, 5, 10, 15).indexOf(now.snoozeMinutes), compact = true) { now = now.copy(snoozeMinutes = listOf(3, 5, 10, 15)[it]) }
        CardHead("Are You Still Up?", Teal)
        Segments(listOf("Off", "5 min", "10 min", "20 min"), listOf(0, 5, 10, 20).indexOf(now.recheck), compact = true) { now = now.copy(recheck = listOf(0, 5, 10, 20)[it]) }
        Caption(if (now.recheck == 0) "It can ask a little later whether you stayed up." else "${now.recheck} minutes after you turned it off, it asks quietly. Without a tap within 2 minutes, it rings again.")
        if (tryIt != null && now == a) QuietButton("Try It Now", Modifier.fillMaxWidth(), icon = Ico.Play) { close(); tryIt() }
        if (delete != null) QuietButton("Delete Alarm", Modifier.fillMaxWidth(), Red, icon = Ico.Trash) { delete(); close() }
    }
    if (timing) TimePanel("Alarm", now.minute, canClear = false, { timing = false }) { m -> timing = false; if (m != null) now = now.copy(minute = m) }
    if (scanning) Panel("Scan a Barcode", { scanning = false }, listOf("Cancel" to { scanning = false })) {
        Text("Pick something you never move, away from your bed, such as your toothpaste or a cereal box.", color = Muted, fontSize = 14.sp)
        ScanCode("It's only used to read the barcode.", { now = now.copy(code = it); scanning = false; true }, Modifier.fillMaxWidth().height(300.dp))
    }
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
