package com.example.fitdash

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* What a rest looks like on every screen, and how its end is noticed: a buzz, a chime and a flash. RestTimer does the counting. */

private const val FLASH_MS = 8_000L

/** How far down the pill has to be pulled before letting go dismisses it. Less than that is a slip, and it springs back. */
val dismissAt = 26.dp

/**
 * The time that's left, right above the bar at the bottom on every tab and in every look. When it's up, the whole pill lights up for a few seconds. Swiping it down puts
 * it away, while the rest goes on: the time then shows on the Workouts tab, and the log, the exercise and the Strength card bring the pill back.
 */
@Composable
fun RestPill(modifier: Modifier = Modifier, page: HazeState? = null, open: () -> Unit) {
    val p = Look.now
    val over = RestTimer.overAt
    LaunchedEffect(over) { if (over != 0L) { delay((over + FLASH_MS - System.currentTimeMillis()).coerceIn(0L, FLASH_MS)); RestTimer.seen() } }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // Set right where the finger is, and never from a coroutine: one that came late used to stop the animation halfway, and the timer hung there
    var drop by remember { mutableFloatStateOf(0f) }
    val far = with(density) { 96.dp.toPx() }
    fun away() { scope.launch { animate(drop, far, animationSpec = tween(150)) { x, _ -> drop = x }; if (RestTimer.overAt != 0L) RestTimer.seen() else RestTimer.hide(); drop = 0f } }
    val base = modifier.fillMaxWidth().height(capsuleHeight).offset { IntOffset(0, drop.roundToInt()) }
        .draggable(rememberDraggableState { by -> drop = (drop + by).coerceIn(0f, far) }, Orientation.Vertical, onDragStopped = { speed ->
            if (drop > with(density) { dismissAt.toPx() } || drop > 0f && speed > with(density) { 700.dp.toPx() }) away() else animate(drop, 0f, animationSpec = spring(0.7f, 500f)) { x, _ -> drop = x }
        }).semantics { dismiss("Hide the rest timer") { away(); true } }
    if (over != 0L) {
        // Three beats, like the buzz
        val beat = rememberInfiniteTransition(label = "over").animateFloat(0f, 1f, infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "beat")
        val fill = fillOf(Accent)
        val ink = textOn(fill)
        Row(base.then(if (page != null) Modifier.floating(Pill) else Modifier).clip(Pill).background(lerp(fill, ink, beat.value * 0.22f)).semantics { liveRegion = LiveRegionMode.Assertive }.clickable(onClickLabel = "Open the workout") { RestTimer.seen(); open() }.padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon24(Ico.Dumbbell, null, ink, 22.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Rest is over", color = ink, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(RestTimer.label.ifEmpty { "Time for your next set" }, color = ink, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconBtn(Ico.Refresh, "Rest again", ink) { RestTimer.resume() }
            IconBtn(Ico.Close, "Close", ink) { RestTimer.seen() }
        }
        return
    }
    val share = (RestTimer.left / (RestTimer.total * 1000f)).coerceIn(0f, 1f)
    val surface = if (page != null) base.floating(Pill).glass(page, Pill, p.frost(if (p.dark) 0.50f else 0.54f), blur = 6.dp, bend = 44.dp, edge = 20.dp, shine = 0.6f)
        else base.clip(Pill).background(p.raised).border(1.dp, if (p.signature) p.ink.copy(alpha = 0.35f) else p.line, Pill)
    Row(surface.clickable(onClickLabel = "Open the workout", onClick = open).padding(start = 9.dp, end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = fillOf(Pink); val track = p.track
        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val pen = 3.dp.toPx(); val at = Offset(pen / 2, pen / 2); val box = Size(size.width - pen, size.height - pen)
                drawArc(track, 0f, 360f, false, at, box, style = Stroke(pen))
                drawArc(color, -90f, 360f * share, false, at, box, style = Stroke(pen, cap = StrokeCap.Round))
            }
            Icon24(Ico.Hourglass, null, p.ink, 17.dp)
        }
        Column(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp)) {
            Text(mmss(RestTimer.left), color = p.ink, fontSize = 19.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            val state = if (RestTimer.running) "Resting" else "Paused"
            Text(if (RestTimer.label.isEmpty()) state else if (RestTimer.running) RestTimer.label else "$state, ${RestTimer.label}", color = p.muted, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("+30", Modifier.clip(Pill).clickable(onClickLabel = "Rest 30 seconds longer") { RestTimer.add(30) }.padding(horizontal = 11.dp, vertical = 14.dp).semantics { contentDescription = "+30 s" }, color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        IconBtn(if (RestTimer.running) Ico.Pause else Ico.Play, if (RestTimer.running) "Pause the rest" else "Go on resting") { if (RestTimer.running) RestTimer.pause() else RestTimer.resume() }
        IconBtn(Ico.Skip, "Skip the rest") { RestTimer.reset() }
    }
}

// ---- The alert ----

/** Off and on in turns: three strong buzzes, and with `twice` the same again for a phone that's in a pocket. */
fun buzz(twice: Boolean): LongArray = longArrayOf(0, 250, 130, 250, 130, 250).let { if (twice) it + longArrayOf(620, 250, 130, 250, 130, 250) else it }

const val CHIME_RATE = 44_100
/** Two bells, twice: each note starts at once and rings out. Made here, so it sounds the same on every phone. */
fun chime(): ShortArray {
    val notes = listOf(0.0 to 880.0, 0.17 to 1318.5, 0.72 to 880.0, 0.89 to 1318.5)
    val out = DoubleArray((CHIME_RATE * 1.9).toInt())
    notes.forEach { (from, tone) -> for (i in (from * CHIME_RATE).toInt() until out.size) {
        val t = i / CHIME_RATE.toDouble() - from
        out[i] += (t / 0.006).coerceIn(0.0, 1.0) * exp(-t * 6.0) * (sin(2 * PI * tone * t) + 0.45 * sin(4 * PI * tone * t) * exp(-t * 5) + 0.2 * sin(6 * PI * tone * t) * exp(-t * 9))
    } }
    val most = out.maxOf { kotlin.math.abs(it) }
    return ShortArray(out.size) { (out[it] / most * 0.95 * Short.MAX_VALUE).roundToInt().toShort() }
}

object RestAlarm {
    private val asAlarm: AudioAttributes get() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    /** As an alarm, both get through with the screen off, media muted or headphones in. `done` comes once they've stopped. */
    fun go(context: Context, p: SharedPreferences, twice: Boolean, done: () -> Unit = {}) {
        if (p.getBoolean("rest_vibrate", true)) runCatching { shake(context, twice) }.onFailure { Log.w("FitDash", "Couldn't buzz", it) }
        // Sound can fail on a phone that's busy with other audio, and a missed chime shouldn't crash the app
        val stop = if (p.getBoolean("rest_sound", true)) runCatching { ring(context, p.getInt("rest_volume", 90)) }.getOrElse { Log.w("FitDash", "No chime", it); beep(p.getInt("rest_volume", 90)) } else ({})
        Handler(Looper.getMainLooper()).postDelayed({ stop(); done() }, 2_600)
    }

    private fun shake(context: Context, twice: Boolean) {
        val times = buzz(twice)
        val effect = VibrationEffect.createWaveform(times, IntArray(times.size) { if (it % 2 == 1) 255 else 0 }, -1)
        val motor = context.getSystemService(Vibrator::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 33) motor.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)) else @Suppress("DEPRECATION") motor.vibrate(effect, asAlarm)
    }

    /** Whatever else is playing gets quieter for a moment. */
    private fun ring(context: Context, volume: Int): () -> Unit {
        val sound = chime()
        val track = AudioTrack.Builder().setAudioAttributes(asAlarm).setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(CHIME_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(sound.size * 2).build()
        track.write(sound, 0, sound.size)
        track.setVolume(volume.coerceIn(0, 100) / 100f)
        val audio = context.getSystemService(AudioManager::class.java)
        val ask = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(asAlarm).build()
        audio?.requestAudioFocus(ask)
        track.play()
        return { runCatching { track.release() }; audio?.abandonAudioFocusRequest(ask) }
    }

    /** The phone's own beep, when the chime can't be played. */
    private fun beep(volume: Int): () -> Unit {
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, volume.coerceIn(0, 100)).also { it.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1200) } }.getOrNull()
        return { tone?.release() }
    }
}

/** How the end of a rest is announced. The same choices are in Settings and behind the timer itself. */
@Composable
fun RestAlerts() {
    val context = LocalContext.current
    val p = prefs(context)
    var vibrate by remember { mutableStateOf(p.getBoolean("rest_vibrate", true)) }
    var sound by remember { mutableStateOf(p.getBoolean("rest_sound", true)) }
    var volume by remember { mutableFloatStateOf(p.getInt("rest_volume", 90).toFloat()) }
    CheckRow("Vibrate", vibrate, "Three strong buzzes, also with the screen off") { vibrate = it; p.edit().putBoolean("rest_vibrate", it).apply() }
    CheckRow("Chime", sound, "At your alarm volume, so it plays with media muted too") { sound = it; p.edit().putBoolean("rest_sound", it).apply() }
    if (sound) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Volume", color = Muted, fontSize = 14.sp)
        Slider(value = volume, onValueChange = { volume = it }, valueRange = 0f..100f, modifier = Modifier.weight(1f).padding(start = 14.dp),
            onValueChangeFinished = { p.edit().putInt("rest_volume", volume.toInt()).apply() },
            colors = SliderDefaults.colors(thumbColor = Toggle, activeTrackColor = Toggle, inactiveTrackColor = Track))
    }
    if (vibrate || sound) QuietButton("Try It", Modifier.fillMaxWidth(), icon = Ico.Play) { RestAlarm.go(context, p, twice = false) }
}

/** Rest length and alert options. `save` keeps the length for the exercise it was opened from. */
@Composable
fun RestPanel(seconds: Int, name: String, save: (Int) -> Unit, close: () -> Unit) {
    val p = prefs(LocalContext.current)
    var text by remember { mutableStateOf("$seconds") }
    var auto by remember { mutableStateOf(p.getBoolean("rest_auto", true)) }
    val value = text.toIntOrNull()?.takeIf { it in 1..3600 }
    Panel("Rest timer", close, listOf("Close" to close, "Start" to value?.let { v -> {
        if (v != seconds) save(v)
        RestTimer.start(v, name)
        close()
    } })) {
        Stepper("Seconds", text, { text = it }, KeyboardType.Number) { up -> text = "${((value ?: seconds) + if (up) 15 else -15).coerceIn(15, 3600)}" }
        CheckRow("Auto start", auto, "Starts when you save or tick off a set") { auto = it; p.edit().putBoolean("rest_auto", it).apply() }
        Rule()
        RestAlerts()
        NotificationNote()
    }
}

// ---- A screen that stays on ----

const val AWAKE = "stay_awake"
/** Half a rest between two sets is short, but the talk with a friend after one isn't. After this long without a set, the phone may sleep again. */
private const val STILL_TRAINING = 12 * 60_000L

/** In the middle of a workout: resting, or a set was finished a moment ago and there are more to do. */
fun training(sets: List<SetEntry>, today: String, now: Long, resting: Boolean): Boolean = resting || sets.filter { it.date == today }.let { day -> day.any { !it.done } && day.any { it.done && now - (it.at ?: 0L) in 0..STILL_TRAINING } }

@Composable
fun StayAwake(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on) { view.keepScreenOn = on; onDispose { view.keepScreenOn = false } }
}

/** Follows the setting, which is off to begin with because it costs battery. */
@Composable
fun AwakeWhileTraining(sets: List<SetEntry>) {
    val p = prefs(LocalContext.current)
    val minute = rememberMinute()
    val resting = RestTimer.running || RestTimer.paused
    StayAwake(remember(minute, sets, resting) { p.getBoolean(AWAKE, false) && training(sets, "${java.time.LocalDate.now()}", System.currentTimeMillis(), resting) })
}
