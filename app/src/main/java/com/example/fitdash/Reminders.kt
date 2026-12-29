package com.example.fitdash

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.launch

/** What FitDash can remind you of, each switched on by itself. `times` are where it starts, in minutes after midnight. Bedtime has its own page, and is older. */
enum class Reminder(val key: String, val label: String, val about: String, val times: List<Int>, val place: Place?) {
    WATER("water", "Water", "Until the day's target is reached", listOf(600, 780, 960, 1140), Place.WATER), WEIGHT("weight", "Weigh-in", "If you haven't weighed in that day", listOf(450), Place.OUTLOOK),
    MEALS("meals", "Meals", "If that meal has nothing in the diary", listOf(540, 780, 1170), null), WORKOUT("workout", "Workout", "If you haven't trained and the week's goal is still open", listOf(1020), null),
    CHECKIN("checkin", "Daily Check-in", "If you haven't answered anything yet", listOf(1230), Place.CHECKIN), FASTING("fasting", "Fasting Goal", "When your fast reaches its goal", emptyList(), Place.FASTING),
    MEDS("meds", "Medication & Supplements", "At the times set for each of them", emptyList(), Place.MEDS), PHOTOS("photos", "Progress Photos", "Four weeks after the last one", listOf(540), Place.PHOTOS)
}

/** One moment something is due. `med` is set for a dose. */
data class Due(val kind: Reminder, val at: Long, val minute: Int, val med: Med? = null)

/** Everything due after `from` and up to `to`. */
fun duesBetween(from: Long, to: Long, plans: Map<Reminder, List<Int>>, meds: List<Med>, fast: Fast?, zone: ZoneId): List<Due> {
    if (to <= from) return emptyList()
    fun day(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val dates = generateSequence(day(from)) { it.plusDays(1) }.takeWhile { it <= day(to) }.toList()
    fun at(d: LocalDate, minute: Int) = d.atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli()
    val daily = dates.flatMap { d -> plans.filterKeys { it != Reminder.MEDS && it != Reminder.FASTING }.flatMap { (k, l) -> l.map { Due(k, at(d, it), it) } } + if (Reminder.MEDS in plans) meds.filter { it.active }.flatMap { m -> m.minutes.map { Due(Reminder.MEDS, at(d, it), it, m) } } else emptyList() }
    val end = fast?.takeIf { it.end == null && Reminder.FASTING in plans }?.let { it.start + it.goal * 60_000L }?.let { Due(Reminder.FASTING, it, 0) }
    return (daily + listOfNotNull(end)).filter { it.at > from && it.at <= to }.sortedBy { it.at }
}

object Reminders {
    private const val CHANNEL = "reminders"
    const val FIRE = "com.example.fitdash.REMIND"
    /** One that couldn't be shown in time, because the phone was off, is worth nothing hours later. */
    private const val LATE = 45 * 60_000L

    fun on(c: Context, r: Reminder) = prefs(c).getBoolean("remind_${r.key}", false)
    fun times(c: Context, r: Reminder): List<Int> = prefs(c).getString("remind_${r.key}_at", null)?.split(";")?.mapNotNull { it.toIntOrNull() }?.filter { it in 0..1439 }?.distinct()?.sorted()?.takeIf { it.isNotEmpty() } ?: r.times
    private fun plans(c: Context) = Reminder.entries.filter { on(c, it) }.associateWith { times(c, it) }

    fun set(c: Context, r: Reminder, on: Boolean) { prefs(c).edit().putBoolean("remind_${r.key}", on).apply(); schedule(c) }
    fun setTimes(c: Context, r: Reminder, times: List<Int>) { prefs(c).edit().putString("remind_${r.key}_at", times.distinct().sorted().joinToString(";")).apply(); schedule(c) }

    /** One alarm for the next thing that's due, whatever it is. Setting it again replaces it, so there's never a second. */
    fun schedule(c: Context) { val app = c.applicationContext; HealthSync.scope.launch { attempt { set(app) } } }
    private suspend fun set(c: Context) {
        val alarms = c.getSystemService(AlarmManager::class.java) ?: return
        val intent = PendingIntent.getBroadcast(c, 40, Intent(c, RemindReceiver::class.java).setAction(FIRE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val plans = plans(c)
        if (plans.isEmpty()) { alarms.cancel(intent); return }
        val track = database(c).track()
        val now = System.currentTimeMillis()
        val next = duesBetween(now, now + 2 * 86_400_000L, plans, track.medsNow(), track.fasting(), ZoneId.systemDefault()).firstOrNull()
        if (next == null) { alarms.cancel(intent); return }
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.at, intent) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.at, intent)
    }

    /** Shows what came due since the last time, once each, and leaves out what's done already. */
    suspend fun fire(c: Context) {
        val now = System.currentTimeMillis()
        val p = prefs(c)
        val last = maxOf(p.getString("remind_last", null)?.toLongOrNull() ?: 0L, now - LATE)
        p.edit().putString("remind_last", "$now").apply()
        val track = database(c).track()
        val fast = track.fasting()
        // Two of a kind at once, after the phone was off, are one reminder. Doses stay apart.
        val due = duesBetween(last, now, plans(c), track.medsNow(), fast, ZoneId.systemDefault()).asReversed().distinctBy { it.kind to it.med?.id }
        if (due.isNotEmpty() && RestNotes.allowed(c)) due.forEach { d -> if (wanted(c, d)) show(c, d) }
        set(c)
    }

    private suspend fun wanted(c: Context, d: Due): Boolean {
        val db = database(c); val today = LocalDate.now(); val iso = "$today"
        return when (d.kind) {
            Reminder.WATER -> waterToday(c) < waterGoal(c)
            Reminder.WEIGHT -> db.sets().bodySnapshot().none { it.date == iso && it.weight != null }
            Reminder.MEALS -> db.food().entriesOf(iso, mealAt(d.minute / 60)).isEmpty()
            Reminder.WORKOUT -> db.sets().snapshot().let { all -> all.none { it.date == iso && it.done } && workoutsThisWeek(all.filter { it.done }, today) < targets(prefs(c)).gym }
            Reminder.CHECKIN -> db.track().dailySince(iso).none { r -> r.date == iso && CheckIn.entries.any { it.key == r.kind } }
            Reminder.FASTING -> db.track().fasting() != null
            Reminder.MEDS -> db.track().sinceNow(TrackKind.MED, iso).none { it.date == iso && it.second == d.med?.id?.toDouble() && it.third == d.minute.toDouble() }
            Reminder.PHOTOS -> db.openHelper.readableDatabase.query("SELECT MAX(date) FROM ProgressPhoto").use { q -> if (q.moveToFirst() && !q.isNull(0)) daysBetween(LocalDate.parse(q.getString(0)), today) >= 28 else true }
        }
    }

    private suspend fun show(c: Context, d: Due) {
        val manager = c.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val id = if (d.med != null) 3000 + (d.med.id % 1000).toInt() else 200 + d.kind.ordinal
        val cup = waterCups(c).first()
        val (title, text) = when (d.kind) {
            Reminder.WATER -> "Time for some water" to "${waterText(c, waterToday(c))} of ${waterText(c, waterGoal(c))} so far"
            Reminder.WEIGHT -> "Step on the scale" to "One weigh-in a day makes the trend reliable."; Reminder.MEALS -> "Log your ${mealAt(d.minute / 60).name.lowercase()}" to "Nothing is in the diary for it yet."
            Reminder.WORKOUT -> "Workout today?" to "Your week's goal is still open."; Reminder.CHECKIN -> "How was today?" to "Energy, stress, soreness and more, in a few taps."
            Reminder.FASTING -> "Fasting goal reached" to "Your eating window is open."; Reminder.PHOTOS -> "Time for progress photos" to "It's been four weeks or more."
            Reminder.MEDS -> d.med!!.name to listOf(d.med.dose, d.med.note).filter { it.isNotBlank() }.joinToString(", ").ifEmpty { "Planned for ${clock(d.minute)}" }
        }
        val open = when (d.kind) { Reminder.MEALS -> "food:add"; Reminder.WORKOUT -> "log"; else -> "place:${d.kind.place?.name}" }
        val b = Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setContentText(text).setContentIntent(Quick.opening(c, open, 500 + id)).setAutoCancel(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).setTimeoutAfter(4 * 3_600_000L)
        fun action(label: String, intent: Intent, code: Int) = b.addAction(Notification.Action.Builder(null, label, PendingIntent.getBroadcast(c, code, intent.putExtra(Quick.NOTE, id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
        fun to(what: String) = Intent(c, QuickReceiver::class.java).setAction(what)
        when (d.kind) {
            Reminder.WATER -> action("Add ${waterText(c, cup)}", to(Quick.WATER), 600)
            Reminder.FASTING -> action("End Fast", to(Quick.END_FAST), 601)
            Reminder.MEDS -> listOf("Taken" to true, "Skip" to false).forEachIndexed { i, (label, taken) -> action(label, to(Quick.DOSE).putExtra("med", d.med!!.id).putExtra("minute", d.minute).putExtra("date", "${LocalDate.now()}").putExtra("taken", taken), 4000 + id * 2 + i) }
            else -> {}
        }
        manager.notify(id, b.build())
    }
}

/** Fires, and sets the next one. A restart, an update of the app or a new time zone set it again too. */
class RemindReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        // The phone or the app started again, or the clock was changed: everything that waits for a time is set once more
        if (intent.action != Reminders.FIRE) { Reminders.schedule(app); HealthSync.scope.launch { try { attempt { Wake.restore(app) } } finally { pending.finish() } }; return }
        HealthSync.scope.launch { try { attempt { Reminders.fire(app) } } finally { pending.finish() } }
    }
}

@Composable
fun ReminderSettings(open: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    var edits by remember { mutableIntStateOf(0) }
    var allowed by remember { mutableStateOf(RestNotes.allowed(context)) }
    val ask = rememberNotificationRequest { allowed = it }
    var timing by remember { mutableStateOf<Reminder?>(null) }
    if (!allowed) Group { Text("Notifications are off for FitDash, so no reminder can show.", color = Orange, fontSize = 14.sp); MainButton("Allow Notifications", Modifier.fillMaxWidth()) { ask() } }
    Rows({ SettingRow("Bedtime", if (Bedtime.on(prefs(context))) "On" else "Off", detail = "Under Sleep & Bedtime") { open(SettingsPage.SLEEP) } })
    Reminder.entries.forEach { r ->
        key(r) {
            val on = remember(edits) { Reminders.on(context, r) }
            val times = remember(edits) { Reminders.times(context, r) }
            Group {
                ToggleRow(r.label, r.about, on) { Reminders.set(context, r, it); edits++; if (it && !allowed) ask() }
                if (on && r.times.isNotEmpty()) Chips(times.map { "${clock(it)}  ×" } + "Add a Time") { i -> if (i == times.size) timing = r else if (times.size > 1) { Reminders.setTimes(context, r, times - times[i]); edits++ } }
            }
        }
    }
    Caption("Each reminder checks first whether it's still needed, so nothing shows up for what you've already done. Android may delay them by a few minutes to save power.")
    timing?.let { r -> TimePanel(r.label, 12 * 60, false, { timing = null }) { timing = null; if (it != null) { Reminders.setTimes(context, r, Reminders.times(context, r) + it); edits++ } } }
}
