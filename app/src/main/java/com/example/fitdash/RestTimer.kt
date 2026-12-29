package com.example.fitdash

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay

/**
 * Counts by end time and is saved to disk, so it stays right between screens, in the background and after a restart.
 * The alert comes from a system alarm, which also fires while the phone is locked. RestService shows the countdown in the notification shade.
 */
object RestTimer {
    var total by mutableIntStateOf(90)
        private set
    var endsAt by mutableLongStateOf(0L)
        private set
    var pausedLeft by mutableLongStateOf(0L)
        private set
    var label by mutableStateOf("")
        private set
    private var lastUsed by mutableLongStateOf(0L)
    var clock by mutableLongStateOf(System.currentTimeMillis())
    private var app: Context? = null
    private var alarmSet = false
    /** The countdown that has already been announced, by when it ended. */
    private var rang = 0L
    /** Whether FitDash is on screen right now. Then the end of a rest needs no pop-up over it. */
    var visible = false

    val running get() = endsAt != 0L
    val paused get() = pausedLeft > 0L
    val left get() = if (running) (endsAt - clock).coerceAtLeast(0L) else pausedLeft
    /** When the last rest ran out with the app open. The pill says so for a few seconds, and then this goes back to nothing. */
    var overAt by mutableLongStateOf(0L)
        private set
    /** The pill was swiped away. The countdown goes on, and the next rest brings the pill back. */
    var hidden by mutableStateOf(false)
        private set
    /** Counting or paused, without a pill to say so. Then the screens that belong to it offer to bring it back. */
    val tucked get() = hidden && (running || paused)
    /** Whether there's anything to show above the tabs. */
    val showing get() = (running || paused) && !hidden || overAt != 0L
    /** For half an hour after a rest, another one starts with one tap. */
    val recent get() = running || paused || clock - lastUsed < 30 * 60_000L
    fun seen() { overAt = 0L }
    fun hide() { hidden = true }
    fun reveal() { hidden = false }

    fun init(context: Context) {
        val first = app == null
        app = context.applicationContext
        clock = System.currentTimeMillis()
        if (!first) return
        val p = prefs(context)
        total = p.getInt("rest_total", 90)
        label = p.getString("rest_label", null).orEmpty()
        lastUsed = p.getLong("rest_used", 0L)
        pausedLeft = p.getLong("rest_paused", 0L)
        endsAt = p.getLong("rest_ends", 0L).takeIf { it > clock } ?: 0L
        alarmSet = endsAt != 0L
    }

    fun start(seconds: Int, name: String = label) {
        total = seconds.coerceAtLeast(1)
        label = name
        hidden = false
        run(total * 1000L)
    }
    fun resume() = run(if (paused) pausedLeft else total * 1000L)
    fun pause() { if (running) { tick(); pausedLeft = left; endsAt = 0L; save() } }
    fun reset() { endsAt = 0L; pausedLeft = 0L; overAt = 0L; lastUsed = System.currentTimeMillis(); save() }
    fun add(seconds: Int) {
        tick()
        val next = left + seconds * 1000L
        total = maxOf(total, ((next + 999) / 1000).toInt())
        if (running) run(next) else { pausedLeft = next; save() }
    }
    fun tick() { clock = System.currentTimeMillis() }

    /** Called when the countdown reaches zero with the app open. */
    fun finish() {
        val context = app
        val end = endsAt
        val alone = !alarmSet
        endsAt = 0L
        lastUsed = clock
        store()
        if (context == null) return
        RestService.sync(context)
        if (alone) ring(context, end)
    }

    /** The countdown that ends at `end` is over. Whoever notices first says so, the alarm, the service or the app, and only once. */
    fun ring(context: Context, end: Long, done: () -> Unit = {}) {
        // Paused, stopped or made longer since that alarm was set
        if (end == rang || pausedLeft > 0L || (running && endsAt > end + 100)) return done()
        rang = end
        if (running) { endsAt = 0L; lastUsed = System.currentTimeMillis(); store() }
        RestService.sync(context)
        if (visible) overAt = System.currentTimeMillis() else RestNotes.post(context, RestNotes.DONE, RestNotes.over(context))
        alert(context, done)
    }

    private fun run(ms: Long) {
        tick()
        pausedLeft = 0L
        overAt = 0L
        endsAt = clock + ms
        lastUsed = clock
        save()
    }

    private fun save() { store(); schedule(); app?.let { RestService.sync(it) } }

    private fun store() {
        val context = app ?: return
        prefs(context).edit().putInt("rest_total", total).putString("rest_label", label).putLong("rest_used", lastUsed)
            .putLong("rest_paused", pausedLeft).putLong("rest_ends", endsAt).apply()
    }

    private fun schedule() {
        val context = app ?: return
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = PendingIntent.getBroadcast(context, 1, Intent(context, RestReceiver::class.java).putExtra(RestReceiver.END, endsAt),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarms.cancel(intent)
        alarmSet = false
        if (running && (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endsAt, intent)
            alarmSet = true
        }
    }

    fun alert(context: Context, done: () -> Unit = {}) { RestAlarm.go(context, prefs(context), twice = !visible, done) }
}

/** The alarm at the end of a rest, and the buttons in the notification. */
class RestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The app may have been closed since, and then this wakes it
        RestTimer.init(context)
        RestTimer.tick()
        when (intent.action) {
            ADD -> if (RestTimer.running || RestTimer.paused) RestTimer.add(30)
            PAUSE -> RestTimer.pause()
            RESUME -> RestTimer.resume()
            STOP -> RestTimer.reset()
            else -> { val pending = goAsync(); RestTimer.ring(context.applicationContext, intent.getLongExtra(END, 0L)) { pending.finish() } }
        }
    }

    companion object {
        const val ADD = "com.example.fitdash.REST_ADD"
        const val PAUSE = "com.example.fitdash.REST_PAUSE"
        const val RESUME = "com.example.fitdash.REST_RESUME"
        const val STOP = "com.example.fitdash.REST_STOP"
        const val END = "end"
    }
}

/** Keeps the countdown moving on every screen. */
@Composable
fun RestTicker() {
    val end = RestTimer.endsAt
    LaunchedEffect(end) {
        RestTimer.tick()
        if (end != 0L) {
            while (RestTimer.left > 0) { delay(200); RestTimer.tick() }
            RestTimer.finish()
        }
    }
}

fun mmss(ms: Long): String = ((ms + 999) / 1000).let { "%d:%02d".format(it / 60, it % 60) }

/** Only there while notifications are off: why the countdown isn't in the shade, and a button for it. */
@Composable
fun NotificationNote() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(RestNotes.allowed(context)) }
    LifecycleResumeEffect(Unit) { allowed = RestNotes.allowed(context); onPauseOrDispose { } }
    val ask = rememberNotificationRequest { allowed = it }
    if (allowed) return
    Text("Notifications are off, so the countdown can't show outside FitDash.", color = Orange, fontSize = 13.sp)
    QuietButton("Allow Notifications", Modifier.fillMaxWidth(), onClick = ask)
}
