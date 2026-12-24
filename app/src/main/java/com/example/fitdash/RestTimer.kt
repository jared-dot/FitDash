package com.example.fitdash

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    /** Shown while active and for 30 minutes after. */
    val recent get() = running || paused || clock - lastUsed < 30 * 60_000L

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
        run(total * 1000L)
    }
    fun resume() = run(if (paused) pausedLeft else total * 1000L)
    fun pause() { if (running) { tick(); pausedLeft = left; endsAt = 0L; save() } }
    fun reset() { endsAt = 0L; pausedLeft = 0L; lastUsed = System.currentTimeMillis(); save() }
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
        if (!visible) RestNotes.post(context, RestNotes.DONE, RestNotes.over(context))
        alert(context, done)
    }

    private fun run(ms: Long) {
        tick()
        pausedLeft = 0L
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

    fun alert(context: Context, done: () -> Unit = {}) {
        val p = prefs(context)
        if (p.getBoolean("rest_vibrate", true)) @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)?.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 500, 200, 500), -1),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        // ToneGenerator throws on some phones when audio is busy. A missed beep shouldn't crash the app.
        val tone = if (p.getBoolean("rest_sound", true)) runCatching {
            ToneGenerator(AudioManager.STREAM_MUSIC, p.getInt("rest_volume", 90)).also { it.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1200) }
        }.getOrNull() else null
        Handler(Looper.getMainLooper()).postDelayed({ tone?.release(); done() }, 1500)
    }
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

/** The in-game "Workout window" bar as a rest timer. After a rest it shrinks to one line, ready to start again. */
@Composable
fun WorkoutWindow(modifier: Modifier = Modifier) {
    if (!RestTimer.recent) return
    if (!RestTimer.running && !RestTimer.paused) {
        Row(modifier.fillMaxWidth().then(if (Look.now.glass) Modifier.chrome(SmallShape) else Modifier.clip(SmallShape)).background(tinted(Pink)).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon24(Ico.Hourglass, null, Ink, 18.dp)
            Text("Rest ${mmss(RestTimer.total * 1000L)}", Modifier.weight(1f).padding(start = 10.dp), color = Ink, fontSize = 15.sp)
            Text("Start", Modifier.clip(SmallShape).clickable { RestTimer.resume() }.padding(horizontal = 20.dp, vertical = 14.dp), color = PinkSoft,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        return
    }
    val left = RestTimer.left
    Column(modifier.fillMaxWidth().then(if (Look.now.glass) Modifier.chrome(SmallShape) else Modifier.clip(SmallShape)).background(tinted(Pink)).padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Workout window", color = Ink, fontSize = 15.sp)
                val state = if (RestTimer.running) "Resting" else "Paused"
                Text(if (RestTimer.label.isEmpty()) state else "$state, ${RestTimer.label}", color = Soft, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(mmss(left), Modifier.padding(horizontal = 10.dp), color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Icon24(Ico.Hourglass, null, Ink, 20.dp)
        }
        Spacer(Modifier.height(8.dp))
        Bar(left / (RestTimer.total * 1000f), PinkSoft, Modifier.fillMaxWidth().height(9.dp), WindowTrack)
        Row {
            WindowKey(if (RestTimer.running) "Pause" else "Resume") { if (RestTimer.running) RestTimer.pause() else RestTimer.resume() }
            WindowKey("Reset") { RestTimer.reset() }
            WindowKey("+30 s") { RestTimer.add(30) }
        }
    }
}

@Composable
private fun RowScope.WindowKey(label: String, onClick: () -> Unit) =
    Text(label, Modifier.weight(1f).clip(SmallShape).clickable(onClick = onClick).padding(vertical = 13.dp), color = PinkSoft,
        fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)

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

/** Rest length and alert options. `save` keeps the length for the exercise it was opened from. */
@Composable
fun RestPanel(seconds: Int, name: String, save: (Int) -> Unit, close: () -> Unit) {
    val p = prefs(LocalContext.current)
    var text by remember { mutableStateOf("$seconds") }
    var vibrate by remember { mutableStateOf(p.getBoolean("rest_vibrate", true)) }
    var sound by remember { mutableStateOf(p.getBoolean("rest_sound", true)) }
    var auto by remember { mutableStateOf(p.getBoolean("rest_auto", true)) }
    var volume by remember { mutableFloatStateOf(p.getInt("rest_volume", 90).toFloat()) }
    val value = text.toIntOrNull()?.takeIf { it in 1..3600 }
    Panel("Rest timer", close, listOf("Close" to close, "Start" to value?.let { v -> {
        if (v != seconds) save(v)
        RestTimer.start(v, name)
        close()
    } })) {
        Stepper("Seconds", text, { text = it }, KeyboardType.Number) { up -> text = "${((value ?: seconds) + if (up) 15 else -15).coerceIn(15, 3600)}" }
        CheckRow("Vibrate", vibrate) { vibrate = it; p.edit().putBoolean("rest_vibrate", it).apply() }
        CheckRow("Sound", sound) { sound = it; p.edit().putBoolean("rest_sound", it).apply() }
        CheckRow("Auto start", auto, "Starts when you save or tick off a set") { auto = it; p.edit().putBoolean("rest_auto", it).apply() }
        if (sound) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Volume", color = Muted, fontSize = 14.sp)
            Slider(value = volume, onValueChange = { volume = it }, valueRange = 0f..100f, modifier = Modifier.weight(1f).padding(start = 14.dp),
                onValueChangeFinished = { p.edit().putInt("rest_volume", volume.toInt()).apply() },
                colors = SliderDefaults.colors(thumbColor = Toggle, activeTrackColor = Toggle, inactiveTrackColor = Track))
        }
        if (sound) Text("The beep also follows your phone's media volume.", color = Muted, fontSize = 13.sp)
        NotificationNote()
    }
}
