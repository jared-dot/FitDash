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
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * A wake-up alarm that's hard to switch off half asleep. You set one up yourself, and it says what it does. It rings until its task is done, it can only be snoozed as
 * often as you allowed, and it can ask later whether you stayed up. There's always a slow way out, and an alarm never keeps anyone from switching the phone off.
 */

enum class WakeTask(val label: String, val about: String) {
    NONE("Just a Button", "Tap once and it's off"),
    MATH("Math", "Solve a few sums"),
    MEMORY("Memory", "Remember which tiles lit up"),
    TYPE("Type a Sentence", "Copy a sentence without a mistake"),
    SHAKE("Shake the Phone", "Until the bar is full"),
    SCAN("Scan a Barcode", "Of something in another room, such as your toothpaste")
}

/** `days` has a bit for each day of the week, Monday first. Without any it rings once, at `nextAt`. */
@Entity
data class WakeAlarm(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val minute: Int, val days: Int = 0, val active: Boolean = true, val label: String = "", val task: WakeTask = WakeTask.MATH, val level: Int = 1, val rounds: Int = 3,
    val snoozes: Int = 2, val snoozeMinutes: Int = 5, val recheck: Int = 0, val code: String = "", val nextAt: Long? = null
) {
    fun on(day: Int) = days shr (day - 1) and 1 == 1
    val daysText: String get() = when (days) {
        0 -> "Once"; 0b1111111 -> "Every day"; 0b0011111 -> "Weekdays"; 0b1100000 -> "Weekends"
        else -> (1..7).filter { on(it) }.joinToString(", ") { listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")[it - 1] }
    }
}

@Dao
interface WakeDao {
    @Query("SELECT * FROM WakeAlarm ORDER BY minute, id") fun alarms(): Flow<List<WakeAlarm>>
    @Query("SELECT * FROM WakeAlarm") suspend fun alarmsNow(): List<WakeAlarm>
    @Query("SELECT * FROM WakeAlarm WHERE id = :id") suspend fun alarm(id: Long): WakeAlarm?
    @Insert suspend fun add(a: WakeAlarm): Long
    @Update suspend fun update(a: WakeAlarm)
    @Delete suspend fun delete(a: WakeAlarm)
}

/** The alarm that goes with the wake time under Sleep & Bedtime. Before one was picked, that's the first there is. */
fun mainAlarm(all: List<WakeAlarm>, id: Long?): WakeAlarm? = if (id == null) all.minByOrNull { it.id } else all.firstOrNull { it.id == id }

/** When this time of day comes next on one of the alarm's days, or at all when it has none. */
fun WakeAlarm.nextTime(now: LocalDateTime): LocalDateTime = (0L..7L).map { now.toLocalDate().plusDays(it) }.filter { days == 0 || on(it.dayOfWeek.value) }.map { it.atStartOfDay().plusMinutes(minute.toLong()) }.first { it > now }

fun LocalDateTime.millis(zone: ZoneId = ZoneId.systemDefault()) = atZone(zone).toInstant().toEpochMilli()

/** When it rings next, or null when it's off or its one time has passed. */
fun WakeAlarm.ringsAt(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? = if (!active) null else if (days == 0) nextAt?.takeIf { it > now } else nextTime(java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()).millis(zone)

/** "in 7h 40m" */
fun ringsIn(at: Long, now: Long): String = ((at - now + 59_999) / 60_000).toInt().coerceAtLeast(1).let { "in " + if (it >= 1440) plural(it / 1440, "day") + (if (it % 1440 >= 60) " ${it % 1440 / 60}h" else "") else duration(it) }

// ---- What's going on right now ----

enum class WakePhase { RINGING, SNOOZED, WAITING, ASKING }

/**
 * An alarm that went off and isn't over yet. It's kept in the settings, so a restart of the phone or the app picks it up again. SNOOZED rings again at `at`. WAITING asks
 * at `at` whether you stayed up, and ASKING rings again at `at` without an answer. A `test` leaves the alarm itself alone.
 */
data class WakeNow(val id: Long, val phase: WakePhase, val since: Long, val at: Long = 0, val snoozed: Int = 0, val test: Boolean = false) {
    fun text() = listOf(id, phase.name, since, at, snoozed, test).joinToString("|")
    companion object { fun read(s: String?): WakeNow? = s?.split("|")?.takeIf { it.size == 6 }?.let { l -> runCatching { WakeNow(l[0].toLong(), WakePhase.valueOf(l[1]), l[2].toLong(), l[3].toLong(), l[4].toInt(), l[5].toBoolean()) }.getOrNull() } }
}

/** How long the question whether you're up waits for an answer before it rings again. */
const val STILL_UP_MS = 120_000L
/** Nobody hears it any more by then, so it stops to spare the battery. */
const val RINGS_FOR_MS = 60 * 60_000L

/** What comes next for an alarm that's under way, once `at` has come. After more than an hour, such as with the phone switched off meanwhile, it's over. */
fun WakeNow.due(now: Long): WakeNow? = when {
    now - since > RINGS_FOR_MS && phase == WakePhase.RINGING -> null
    now - maxOf(at, since) > RINGS_FOR_MS -> null
    phase == WakePhase.WAITING && now >= at -> copy(phase = WakePhase.ASKING, at = now + STILL_UP_MS)
    (phase == WakePhase.SNOOZED || phase == WakePhase.ASKING) && now >= at -> copy(phase = WakePhase.RINGING, since = now, at = 0)
    else -> this
}

fun WakeNow.snoozesLeft(a: WakeAlarm) = (a.snoozes - snoozed).coerceAtLeast(0)

object Wake {
    const val FIRE = "com.example.fitdash.WAKE"
    private const val KEY = "wake_now"
    private const val RINGING = "wake_ringing"
    private const val QUIET = "wake_quiet"
    const val NOTE = 40
    private const val AFTER = 41

    /** Watched by the ringing screen, so it closes or changes with it. */
    var now by mutableStateOf<WakeNow?>(null)
        private set
    var alarm by mutableStateOf<WakeAlarm?>(null)
        private set

    fun load(c: Context): WakeNow? = WakeNow.read(prefs(c).getString(KEY, null)).also { now = it }
    /** Written right away, because the phone could be switched off a moment later. */
    private fun save(c: Context, x: WakeNow?) { now = x; prefs(c).edit().apply { if (x == null) remove(KEY) else putString(KEY, x.text()) }.commit() }

    fun canRingExactly(c: Context) = Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    /** Without it, an alarm on a locked phone is only a notification with sound. */
    fun canShow(c: Context) = Build.VERSION.SDK_INT < 34 || c.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true

    private fun fire(c: Context, id: Long) = PendingIntent.getBroadcast(c, 40, Intent(c, WakeReceiver::class.java).setAction(FIRE).putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** Sets the one thing that comes next: the alarm that's under way, or else the earliest of the others. Safe to call any time. */
    suspend fun schedule(c: Context) {
        val alarms = c.getSystemService(AlarmManager::class.java) ?: return
        val at = System.currentTimeMillis()
        val under = load(c)?.takeIf { it.phase != WakePhase.RINGING }?.let { it.id to maxOf(it.at, at + 1_000) }
        val next = listOfNotNull(under, database(c).wake().alarmsNow().filter { it.id != under?.first }.mapNotNull { a -> a.ringsAt(at)?.let { a.id to it } }.minByOrNull { it.second }).minByOrNull { it.second }
        if (next == null) { alarms.cancel(fire(c, 0)); return }
        val show = PendingIntent.getActivity(c, 42, Intent(c, MainActivity::class.java).putExtra(Quick.OPEN, "settings:ALARM"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (canRingExactly(c)) alarms.setAlarmClock(AlarmManager.AlarmClockInfo(next.second, show), fire(c, next.first)) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.second, fire(c, next.first))
    }

    private const val MAIN = "wake_main"
    private val saving = Mutex()
    fun mainId(c: Context): Long? = prefs(c).let { p -> if (p.contains(MAIN)) p.getLong(MAIN, 0) else null }

    /** Saves an alarm, new or changed, and sets what rings next. The wake time and the alarm that goes with it always say the same. */
    suspend fun keep(c: Context, a: WakeAlarm, main: Boolean = false): WakeAlarm = saving.withLock {
        val dao = database(c).wake()
        // Two quick taps before the first was saved are still one alarm
        val id = if (a.id == 0L && main) mainAlarm(dao.alarmsNow(), mainId(c))?.id ?: 0 else a.id
        val fresh = a.copy(id = id, nextAt = if (a.days == 0) a.nextTime(LocalDateTime.now()).millis() else null)
        val kept = if (id == 0L) fresh.copy(id = dao.add(fresh)) else fresh.also { dao.update(it) }
        if (main || kept.id == mainId(c)) prefs(c).edit().putLong(MAIN, kept.id).putInt("wake_target", kept.minute).apply()
        schedule(c)
        kept
    }

    /** The wake time was changed, and its alarm goes along. True when that alarm is on. */
    suspend fun follow(c: Context, minute: Int): Boolean {
        val a = mainAlarm(database(c).wake().alarmsNow(), mainId(c)) ?: return false
        if (a.minute != minute) keep(c, a.copy(minute = minute), main = true)
        return a.active
    }

    /** Whether the ringing screen is open. Then its notification stays in the list, instead of lying over the screen. */
    private var seen = false
    fun seen(c: Context, on: Boolean, tell: Boolean = true) {
        if (seen == on) return
        seen = on
        if (tell && now?.phase == WakePhase.RINGING) post(c, NOTE, ringing(c))
    }

    /** After a restart, an update or a crash: what was ringing goes on, and everything else is set again. */
    suspend fun restore(c: Context) {
        val at = System.currentTimeMillis()
        load(c)?.let { x ->
            val then = x.due(at)
            save(c, then)
            if (then?.phase == WakePhase.RINGING) { ring(c, then); return }
            if (then?.phase == WakePhase.ASKING) ask(c)
        }
        schedule(c)
    }

    /** The clock says it's time for this one. */
    suspend fun fired(c: Context, id: Long) {
        val at = System.currentTimeMillis()
        val under = load(c)?.takeIf { it.due(at) != null }
        // Two alarms at once are one ringing
        if (under?.phase == WakePhase.RINGING && at - under.since < RINGS_FOR_MS) { ring(c, under); return }
        val next = if (under != null && under.id == id && at >= under.at - 1_500) under.copy(at = minOf(under.at, at)).due(at) else database(c).wake().alarm(id)?.takeIf { it.active }?.let { WakeNow(id, WakePhase.RINGING, at) }
        save(c, next)
        when (next?.phase) { WakePhase.RINGING -> ring(c, next); WakePhase.ASKING -> { ask(c); schedule(c) }; else -> schedule(c) }
    }

    suspend fun test(c: Context, a: WakeAlarm) { val x = WakeNow(a.id, WakePhase.RINGING, System.currentTimeMillis(), test = true); save(c, x); ring(c, x) }

    private suspend fun ring(c: Context, x: WakeNow) {
        alarm = database(c).wake().alarm(x.id)
        if (alarm == null) { over(c); return }
        cancel(c, AFTER)
        try { ContextCompat.startForegroundService(c, Intent(c, WakeService::class.java)) }
        catch (e: RuntimeException) { Log.w("FitDash", "The alarm's service couldn't start", e); post(c, NOTE, ringing(c)) }
        // Over whatever is open, if that's FitDash itself. Otherwise the notification brings up the screen.
        if (Front.visible) runCatching { c.startActivity(screen(c)) }
    }

    /** FitDash came to the screen. An alarm that's ringing or asking is what to see then, also when it was brought back a moment before the app's own window. */
    fun front(c: Context) { if (now?.phase == WakePhase.RINGING || now?.phase == WakePhase.ASKING) runCatching { c.startActivity(screen(c)) } }

    fun snooze(c: Context) { val x = now ?: return; val a = alarm ?: return
        if (x.snoozesLeft(a) == 0) return
        val at = System.currentTimeMillis() + a.snoozeMinutes * 60_000L
        save(c, x.copy(phase = WakePhase.SNOOZED, at = at, snoozed = x.snoozed + 1))
        WakeService.stop(c)
        post(c, AFTER, note(c, QUIET).setContentTitle("Snoozed until ${clockOf(at)}").setContentText(if (x.snoozesLeft(a) == 1) "That was the last snooze." else "${x.snoozesLeft(a) - 1} left").setOngoing(true).build())
        HealthSync.scope.launch { schedule(c) }
    }

    /** The task is done. */
    fun solved(c: Context) { val x = now ?: return; val a = alarm
        if (a == null || a.recheck == 0 || x.test) { over(c); return }
        val at = System.currentTimeMillis() + a.recheck * 60_000L
        save(c, x.copy(phase = WakePhase.WAITING, at = at))
        WakeService.stop(c)
        post(c, AFTER, note(c, QUIET).setContentTitle("Good morning").setContentText("FitDash asks at ${clockOf(at)} whether you're still up.").build())
        HealthSync.scope.launch { schedule(c) }
    }

    /** Asks quietly whether you stayed up. */
    private suspend fun ask(c: Context) {
        alarm = now?.let { database(c).wake().alarm(it.id) }
        if (alarm == null) { over(c); return }
        cancel(c, AFTER)
        post(c, NOTE, note(c, RINGING).setContentTitle("Are you still up?").setContentText("Tap within 2 minutes, or the alarm rings again.").setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_MAX)
            .setFullScreenIntent(open(c), true).setContentIntent(open(c)).setOngoing(true).addAction(0, "I'm Up", PendingIntent.getBroadcast(c, 43, Intent(c, WakeReceiver::class.java).setAction(UP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
        if (Front.visible) runCatching { c.startActivity(screen(c)) }
    }
    const val UP = "com.example.fitdash.WAKE_UP"

    /** Done for today, by the task, by the emergency stop or because an hour is up. `missed` leaves a note about it. */
    fun over(c: Context, missed: Boolean = false) {
        val x = now; val a = alarm
        save(c, null)
        WakeService.stop(c)
        cancel(c, NOTE); cancel(c, AFTER)
        if (missed && a != null) post(c, AFTER, note(c, QUIET).setContentTitle("Your ${clock(a.minute)} alarm rang for an hour").setContentText("Nobody turned it off, so it stopped by itself.").setAutoCancel(true).build())
        HealthSync.scope.launch {
            // One that's for a single day is used up
            if (x != null && !x.test) database(c).wake().alarm(x.id)?.takeIf { it.days == 0 && (it.nextAt ?: 0) <= System.currentTimeMillis() }?.let { database(c).wake().update(it.copy(active = false)) }
            schedule(c)
        }
    }

    // ---- Notifications ----

    private fun clockOf(at: Long) = java.time.Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).let { clock(it.hour * 60 + it.minute) }
    private fun screen(c: Context) = Intent(c, WakeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    private fun open(c: Context) = PendingIntent.getActivity(c, 41, screen(c), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun note(c: Context, channel: String) = NotificationCompat.Builder(c, channel).setSmallIcon(R.drawable.ic_notify).setColor(0xFFFFD166.toInt()).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    fun channels(c: Context) {
        val manager = c.getSystemService(NotificationManager::class.java) ?: return
        // The alarm plays its own sound, which gets louder, so the channel has none
        manager.createNotificationChannel(NotificationChannel(RINGING, "Wake-up alarm", NotificationManager.IMPORTANCE_HIGH).apply { description = "While an alarm rings"; setSound(null, null); enableVibration(false); setBypassDnd(true) })
        manager.createNotificationChannel(NotificationChannel(QUIET, "Snoozed alarm", NotificationManager.IMPORTANCE_LOW).apply { description = "When it rings again" })
    }
    fun ringing(c: Context): Notification = note(c, if (seen) QUIET else RINGING).setContentTitle(alarm?.label?.ifBlank { null } ?: "Good morning").setContentText("Tap to turn off the alarm").setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(if (seen) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_MAX)
        .setOngoing(true).apply { if (!seen) setFullScreenIntent(open(c), true) }.setContentIntent(open(c)).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()
    private fun post(c: Context, id: Int, n: Notification) { channels(c); if (RestNotes.allowed(c)) try { c.getSystemService(NotificationManager::class.java)?.notify(id, n) } catch (e: SecurityException) { Log.w("FitDash", "Couldn't post the alarm", e) } }
    private fun cancel(c: Context, id: Int) { c.getSystemService(NotificationManager::class.java)?.cancel(id) }
}

class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (intent.action == Wake.UP) { Wake.load(app); Wake.over(app); return }
        val id = intent.getLongExtra("id", 0)
        val pending = goAsync()
        HealthSync.scope.launch { try { attempt { Wake.fired(app, id) } } finally { pending.finish() } }
    }
}

// ---- The tasks ----

data class Sum(val text: String, val answer: Int)

/** Harder with each level, and never below zero. */
fun wakeSum(level: Int, random: Random = Random): Sum = when (level) {
    1 -> { val a = random.nextInt(12, 60); val b = random.nextInt(12, 40); Sum("$a + $b", a + b) }
    2 -> { val a = random.nextInt(3, 10); val b = random.nextInt(6, 15); val c = random.nextInt(11, 50); Sum("$a × $b + $c", a * b + c) }
    else -> { val a = random.nextInt(6, 15); val b = random.nextInt(6, 15); val c = random.nextInt(4, 10); val d = random.nextInt(4, 10); if (a * b >= c * d) Sum("$a × $b − $c × $d", a * b - c * d) else Sum("$c × $d − $a × $b", c * d - a * b) }
}

/** How many tiles there are to a side, and which of them light up. */
fun wakeTiles(level: Int, random: Random = Random): Pair<Int, Set<Int>> { val side = if (level == 1) 3 else 4; return side to (0 until side * side).shuffled(random).take(level + 3).toSet() }

val wakeSentences = listOf("Today starts with my feet on the floor.", "Water first, then everything else.", "I set this alarm for a good reason.", "Strong legs carry good mornings.", "The bed will still be there tonight.", "Light on, curtains open, here I go.", "One good hour now makes the whole day easier.",
    "I am awake, and I am staying awake.")
/** Capitals and extra spaces don't matter at that hour. The words do. */
fun typedRight(typed: String, wanted: String): Boolean {
    fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.trim().replace(Regex(" +"), " ")
    return plain(typed) == plain(wanted)
}

fun shakesFor(level: Int, rounds: Int) = 10 * level * rounds.coerceAtLeast(1)

/** Counts firm shakes from the force on the phone, with the pull of the earth in it, in m/s². Two in a row need a moment between them. */
class ShakeCounter(private val firm: Double = 21.0, private val gapMs: Long = 220) {
    var count = 0
        private set
    private var last = Long.MIN_VALUE / 2
    fun force(x: Float, y: Float, z: Float, at: Long): Boolean {
        val f = kotlin.math.sqrt((x * x + y * y + z * z).toDouble())
        if (f < firm || at - last < gapMs) return false
        last = at; count++
        return true
    }
}
