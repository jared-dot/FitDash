package com.example.fitdash

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val DEFAULT_LEAD = 30
/** Minutes until a reminder that was put off comes back. */
const val BED_SNOOZE = 10

/** Counts down to the target bedtime. Once it has passed, it says what going to bed now still gets you. */
fun sleepGauge(goal: Int, target: Int?, wake: Int?, now: Int): Gauge {
    if (target == null) return Gauge("Not set", "Set a target bedtime to get a countdown and a reminder.", 0f)
    val night = if (wake == null) goal else (wake - target + 1440) % 1440
    val since = (now - target + 1440) % 1440
    if (since in 1 until night) {
        val note = if (wake == null) "Your target was ${clock(target)}, ${duration(since)} ago."
            else "Bed now still gets you ${hm(night - since)} before ${clock(wake)}."
        return Gauge("Past bedtime", note, 1f - since / night.toFloat(), if (since > 60) 2 else 1)
    }
    val until = (target - now + 1440) % 1440
    val short = goal - night
    val note = "Lights out at ${clock(target)}" + when {
        wake == null -> "."
        short > 10 -> " gives you ${hm(night)} before ${clock(wake)}, ${hm(short)} short of your ${hm(goal)} goal."
        else -> " gives you ${hm(night)} before ${clock(wake)}."
    }
    return Gauge(if (until == 0) "Now" else "${duration(until)} left", note, until / (1440 - night).coerceAtLeast(1).toFloat(), if (until <= 60) 1 else 0)
}

/** "1h 48m later than your target", or null when there's nothing to compare. */
fun bedtimeGap(average: Int?, target: Int?): Int? {
    if (average == null || target == null) return null
    return (average - target + 720 + 1440) % 1440 - 720
}

/** Average minutes either side of the usual bedtime. */
fun bedtimeSpread(beds: List<Int>): Int? {
    if (beds.size < 2) return null
    val shifted = beds.map { (it - 720 + 1440) % 1440 }
    val mean = shifted.average()
    return shifted.map { kotlin.math.abs(it - mean) }.average().toInt()
}

fun nextReminder(target: Int, lead: Int, now: LocalDateTime): LocalDateTime {
    val minute = (target - lead + 1440) % 1440
    val today = now.toLocalDate().atStartOfDay().plusMinutes(minute.toLong())
    return if (today > now) today else today.plusDays(1)
}

object Bedtime {
    private const val CHANNEL = "bedtime"
    const val FIRE = "com.example.fitdash.BEDTIME"
    const val LATER = "com.example.fitdash.BEDTIME_LATER"
    const val DONE = "com.example.fitdash.BEDTIME_DONE"
    private const val NOTE = 1

    fun target(p: android.content.SharedPreferences): Int? = if (p.contains("bed_target")) p.getInt("bed_target", 0) else null
    fun wake(p: android.content.SharedPreferences): Int? = if (p.contains("wake_target")) p.getInt("wake_target", 0) else null
    fun lead(p: android.content.SharedPreferences) = p.getInt("bed_lead", DEFAULT_LEAD)
    fun on(p: android.content.SharedPreferences) = p.getBoolean("bed_remind", false)
    /** The full screen on top of the notification. */
    fun screen(p: android.content.SharedPreferences) = p.getBoolean("bed_screen", true)

    fun allowed(c: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            c.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    /** Sets the next reminder, or clears it when the reminder is off. Safe to call any time. */
    fun schedule(c: Context) {
        val alarms = c.getSystemService(AlarmManager::class.java) ?: return
        val intent = PendingIntent.getBroadcast(c, 2, Intent(c, BedReceiver::class.java).setAction(FIRE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarms.cancel(intent)
        val p = prefs(c)
        val target = target(p)
        if (!on(p) || target == null) return
        val at = nextReminder(target, lead(p), LocalDateTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
    }

    private fun tell(c: Context, action: String, code: Int) = PendingIntent.getBroadcast(c, code, Intent(c, BedReceiver::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun clear(c: Context) { c.getSystemService(NotificationManager::class.java)?.cancel(NOTE) }
    /** Comes back in a few minutes, with the time that's left by then. */
    fun snooze(c: Context) {
        clear(c)
        val at = System.currentTimeMillis() + BED_SNOOZE * 60_000L
        val alarms = c.getSystemService(AlarmManager::class.java) ?: return
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tell(c, FIRE, 5)) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tell(c, FIRE, 5))
    }

    fun notify(c: Context) {
        val p = prefs(c)
        val target = target(p) ?: return
        if (!on(p) || !allowed(c)) return
        // Over FitDash itself there's no need for a notification first
        if (screen(p) && Front.visible && runCatching { c.startActivity(WindDownActivity.intent(c)) }.isSuccess) return
        val manager = c.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Bedtime reminder", NotificationManager.IMPORTANCE_HIGH))
        val now = LocalDateTime.now()
        val (head, text) = windDownWords(target, wake(p), now.hour * 60 + now.minute)
        val open = PendingIntent.getActivity(c, 3, if (screen(p)) WindDownActivity.intent(c) else Intent(c, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(NOTE, Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_notify).setColor(0xFFB9A2FF.toInt())
            .setContentTitle(head).setContentText(text).setContentIntent(open).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER)
            // On a locked phone it opens as a screen. While you're using the phone, Android shows it at the top instead.
            .apply { if (screen(p)) setFullScreenIntent(open, true) }
            .addAction(Notification.Action.Builder(null, "In $BED_SNOOZE min", tell(c, LATER, 6)).build()).addAction(Notification.Action.Builder(null, "Got It", tell(c, DONE, 7)).build())
            // Gone by itself once bedtime is well past
            .setTimeoutAfter((lead(p) + 60) * 60_000L).build())
    }
}

/** Shows the reminder and sets the next one. Restarts, app updates and clock changes also set it again. */
class BedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) { Bedtime.FIRE -> Bedtime.notify(context); Bedtime.LATER -> { Bedtime.snooze(context); return }; Bedtime.DONE -> { Bedtime.clear(context); return } }
        Bedtime.schedule(context)
    }
}

/** Target bedtime, wake time and reminder. Shown in Settings and from the Sleep card. */
@Composable
fun ColumnScope.BedtimeSettings(t: Targets, changed: () -> Unit) {
    val context = LocalContext.current
    val p = prefs(context)
    var picking by remember { mutableStateOf<String?>(null) }
    var on by remember { mutableStateOf(Bedtime.on(p)) }
    var lead by remember { mutableIntStateOf(Bedtime.lead(p)) }
    var refused by remember { mutableStateOf(false) }
    // Checked again on returning from Android's notification settings
    var allowed by remember { mutableStateOf(Bedtime.allowed(context)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) { allowed = Bedtime.allowed(context); if (allowed) refused = false } }
        owner.lifecycle.addObserver(watcher)
        onDispose { owner.lifecycle.removeObserver(watcher) }
    }
    fun save(value: Boolean) { on = value; p.edit().putBoolean("bed_remind", value).apply(); changed() }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { granted -> refused = !granted; save(granted) }

    TimeRow("Target bedtime", t.bedTarget, "Set") { picking = "bed_target" }
    TimeRow("Wake time (optional)", t.wakeTarget, "Set") { picking = "wake_target" }
    Rule()
    ToggleRow("Bedtime reminder", if (t.bedTarget == null) "Set a target bedtime first" else "A notification ${duration(lead)} before ${clock(t.bedTarget)}",
        on && t.bedTarget != null, t.bedTarget != null) { want ->
        refused = false
        if (want && !Bedtime.allowed(context) && Build.VERSION.SDK_INT >= 33) ask.go(context, Manifest.permission.POST_NOTIFICATIONS) else save(want)
    }
    if (on && t.bedTarget != null) {
        val leads = listOf(15, 30, 45, 60)
        Segments(leads.map { "$it min" }, leads.indexOf(lead)) { lead = leads[it]; p.edit().putInt("bed_lead", lead).apply(); changed() }
        var screen by remember { mutableStateOf(Bedtime.screen(p)) }
        ToggleRow("Wind-Down Screen", "A calm full screen when the phone is locked, with Remind Me in $BED_SNOOZE Minutes. In another app, it stays a notification.", screen) { screen = it; p.edit().putBoolean("bed_screen", it).apply() }
        QuietButton("See It", Modifier.fillMaxWidth(), icon = Ico.Eye) { context.go(WindDownActivity.intent(context)) }
    }
    if (refused || (on && !allowed)) {
        Text("Android is blocking notifications for FitDash, so the reminder can't show.", color = Orange, fontSize = 13.sp)
        QuietButton("Open Notification Settings", Modifier.fillMaxWidth(), icon = Ico.Launch) {
            context.go(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }
    picking?.let { key ->
        val bed = key == "bed_target"
        TimePanel(if (bed) "Target bedtime" else "Wake time", (if (bed) t.bedTarget else t.wakeTarget) ?: if (bed) 23 * 60 else 7 * 60,
            canClear = (if (bed) t.bedTarget else t.wakeTarget) != null, { picking = null }) { minutes ->
            picking = null
            p.edit().apply { if (minutes == null) remove(key) else putInt(key, minutes) }.apply()
            changed()
            // The alarm says the same time as the wake time
            if (!bed && minutes != null) keep { if (Wake.follow(context, minutes)) withContext(Dispatchers.Main) { toast(context.applicationContext, "Your alarm now rings at ${clock(minutes)}") } }
        }
    }
}

@Composable
fun TimeRow(label: String, minutes: Int?, empty: String, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClick = open).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Ink, fontSize = 16.sp)
        Text(minutes?.let { clock(it) } ?: empty, color = if (minutes == null) Accent else Violet, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(8.dp))
        Icon24(Ico.Right, null, Muted, 18.dp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePanel(title: String, start: Int, canClear: Boolean, close: () -> Unit, save: (Int?) -> Unit) {
    // The wheels of an iPhone, or Android's clock
    if (Look.now.glass) { var at by remember { mutableIntStateOf(start) }
        Panel(title, close, listOfNotNull("Cancel" to close, if (canClear) "Clear" to { save(null) } else null, "Save" to { save(at) })) { TimeWheels(start) { at = it } }
        return }
    val state = rememberTimePickerState(start / 60, start % 60, false)
    Panel(title, close, listOfNotNull("Cancel" to close, if (canClear) "Clear" to { save(null) } else null, "Save" to { save(state.hour * 60 + state.minute) })) {
        TimePicker(state, Modifier.align(Alignment.CenterHorizontally), colors = TimePickerDefaults.colors(
            clockDialColor = FieldBg, clockDialSelectedContentColor = textOn(Toggle), clockDialUnselectedContentColor = Ink, selectorColor = Toggle,
            periodSelectorBorderColor = Track, periodSelectorSelectedContainerColor = Toggle, periodSelectorSelectedContentColor = textOn(Toggle),
            periodSelectorUnselectedContainerColor = Color.Transparent, periodSelectorUnselectedContentColor = Muted,
            timeSelectorSelectedContainerColor = Toggle, timeSelectorSelectedContentColor = textOn(Toggle),
            timeSelectorUnselectedContainerColor = FieldBg, timeSelectorUnselectedContentColor = Ink))
    }
}
