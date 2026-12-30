package com.example.fitdash

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime
import kotlinx.coroutines.delay

/** What an alarm shows, over the lock screen. It closes by itself once the alarm is snoozed or over. */
class WakeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Wake.now == null) Wake.load(this)
        setContent { AppTheme { WakeScreen { finishAndRemoveTask() } } }
    }
    override fun onStart() { super.onStart(); Wake.seen(this, true) }
    /** Leaving it with the home button brings the notification back to the top. Switching off the screen doesn't, or it would come right back on. */
    override fun onStop() {
        super.onStop()
        if (isFinishing) Wake.seen(this, on = false, tell = false)
        else if (!isChangingConfigurations && getSystemService(PowerManager::class.java)?.isInteractive == true) Wake.seen(this, false)
    }
    /** The volume keys do nothing here, or the first sleepy press would turn it down. */
    @SuppressLint("RestrictedApi") // Meant for the library behind it, which passes on what every activity is allowed to override
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = if (event.keyCode in listOf(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_MUTE)) true else super.dispatchKeyEvent(event)
}

private const val STOP_SECONDS = 30

@Composable
private fun WakeScreen(close: () -> Unit) {
    val context = LocalContext.current
    val now = Wake.now
    LaunchedEffect(now?.phase) { if (now == null || now.phase == WakePhase.SNOOZED || now.phase == WakePhase.WAITING) close() }
    var alarm by remember { mutableStateOf(Wake.alarm) }
    LaunchedEffect(now?.id) { if (alarm == null && now != null) alarm = attempt { database(context).wake().alarm(now.id) }.getOrNull() }
    // Back does nothing while it rings. The home button still works, and the alarm goes on in the notification.
    BackHandler {}
    val a = alarm
    if (now == null || a == null) { Box(Modifier.fillMaxSize().backdrop()); return }
    var working by remember { mutableStateOf(false) }
    var stopping by remember { mutableStateOf(false) }
    var time by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); time = LocalTime.now() } }
    Column(Modifier.fillMaxSize().backdrop().background(Brush.verticalGradient(listOf(Gold.copy(alpha = 0.22f), Color.Transparent))).systemBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Spacer(Modifier.height(if (working) 4.dp else 48.dp))
        Text(clock(time.hour * 60 + time.minute), color = Ink, fontSize = if (working) 34.sp else 68.sp, lineHeight = if (working) 40.sp else 76.sp, fontWeight = FontWeight.Light)
        if (!working) Text(a.label.ifBlank { if (now.phase == WakePhase.ASKING) "Are you still up?" else "Good morning" }, color = Muted, fontSize = 20.sp, textAlign = TextAlign.Center)
        when {
            now.phase == WakePhase.ASKING -> {
                Text("Tap to show that you didn't go back to bed. Without an answer, the alarm rings again.", color = Muted, fontSize = 15.sp, textAlign = TextAlign.Center)
                MainButton("I'm Up", Modifier.fillMaxWidth()) { Wake.over(context) }
            }
            stopping -> EmergencyStop({ stopping = false }) { Wake.over(context) }
            working -> {
                WakeTaskView(a) { Wake.solved(context) }
                QuietButton("Back", Modifier.fillMaxWidth()) { working = false }
            }
            else -> {
                Spacer(Modifier.height(20.dp))
                MainButton(if (a.task == WakeTask.NONE) "Turn Off" else "Turn Off: ${a.task.label}", Modifier.fillMaxWidth()) { if (a.task == WakeTask.NONE) Wake.solved(context) else { working = true; WakeService.busy() } }
                val left = now.snoozesLeft(a)
                if (a.snoozes > 0) QuietButton(if (left == 0) "No Snoozes Left" else "Snooze ${a.snoozeMinutes} min ($left left)", Modifier.fillMaxWidth(), enabled = left > 0) { Wake.snooze(context) }
                if (a.task != WakeTask.NONE) Text("Emergency Stop", Modifier.clip(SmallShape).clickable(role = Role.Button) { stopping = true }.padding(horizontal = 18.dp, vertical = 14.dp), color = Muted, fontSize = 15.sp)
            }
        }
    }
}

/** The way out when the task can't be done. It's slow on purpose, and it takes no skill, no strength and no holding still. */
@Composable
private fun EmergencyStop(back: () -> Unit, stop: () -> Unit) {
    var left by remember { mutableIntStateOf(STOP_SECONDS) }
    LaunchedEffect(Unit) { WakeService.busy(); while (left > 0) { delay(1000); left--; WakeService.busy() } }
    Text(if (left > 0) "You can stop it without the task in $left seconds. To call someone, you don't have to wait: your phone's home button works as always." else "You can stop it now.", color = Ink, fontSize = 16.sp, lineHeight = 23.sp, textAlign = TextAlign.Center)
    Bar(1f - left / STOP_SECONDS.toFloat(), Orange, Modifier.fillMaxWidth().height(6.dp))
    MainButton("Stop the Alarm", Modifier.fillMaxWidth(), Orange, enabled = left == 0, onClick = stop)
    QuietButton("Back", Modifier.fillMaxWidth(), onClick = back)
}

/** One round after the other, until all of them are done. */
@Composable
private fun WakeTaskView(a: WakeAlarm, done: () -> Unit) {
    var round by remember { mutableIntStateOf(0) }
    // Some phones can't shake or scan, and a barcode can get lost
    var instead by remember { mutableStateOf(false) }
    val task = if (instead || (a.task == WakeTask.SCAN && a.code.isBlank())) WakeTask.MATH else a.task
    val rounds = if (task == WakeTask.SHAKE || task == WakeTask.SCAN) 1 else a.rounds.coerceIn(1, 10)
    fun next() { WakeService.busy(); if (round + 1 >= rounds) done() else round++ }
    if (rounds > 1) Text("${round + 1} of $rounds", color = Gold, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    key(round, task) {
        when (task) {
            WakeTask.MATH -> MathTask(a.level) { next() }
            WakeTask.MEMORY -> MemoryTask(a.level) { next() }
            WakeTask.TYPE -> TypeTask { next() }
            WakeTask.SHAKE -> ShakeTask(shakesFor(a.level, a.rounds), { instead = true }) { next() }
            WakeTask.SCAN -> { ScanCode("Scan the barcode you chose", { if (barcodeKey(it) == barcodeKey(a.code)) { next(); true } else false }, Modifier.fillMaxWidth().height(320.dp)); QuietButton("I Can't Scan It", Modifier.fillMaxWidth()) { instead = true } }
            WakeTask.NONE -> LaunchedEffect(Unit) { done() }
        }
    }
}

@Composable
private fun MathTask(level: Int, solved: () -> Unit) {
    val sum = remember { wakeSum(level) }
    var typed by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    Text("${sum.text} =", color = Ink, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold)
    Text(typed.ifEmpty { "?" }, color = if (wrong) Red else Accent, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold)
    listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "OK")).forEach { row -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { k ->
        Box(Modifier.weight(1f).height(58.dp).clip(ButtonShape).background(if (k == "OK") fillOf(Accent) else FieldBg).border(1.dp, Line, ButtonShape).semantics { if (k == "⌫") contentDescription = "Delete" }.clickable(role = Role.Button) {
            WakeService.busy()
            when (k) { "⌫" -> { typed = typed.dropLast(1); wrong = false }; "OK" -> if (typed.toIntOrNull() == sum.answer) solved() else { wrong = true; typed = "" }; else -> { wrong = false; if (typed.length < 5) typed += k } }
        }, contentAlignment = Alignment.Center) { Text(k, color = if (k == "OK") textOn(fillOf(Accent)) else Ink, fontSize = 21.sp, fontWeight = FontWeight.Medium) }
    } } }
}

@Composable
private fun MemoryTask(level: Int, solved: () -> Unit) {
    var game by remember { mutableStateOf(wakeTiles(level)) }
    var showing by remember { mutableStateOf(true) }
    var found by remember { mutableStateOf(emptySet<Int>()) }
    LaunchedEffect(game) { showing = true; found = emptySet(); delay(1200L + 500L * game.second.size); showing = false }
    val (side, lit) = game
    Text(if (showing) "Remember these" else "Tap them again", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    (0 until side).forEach { y -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) { (0 until side).forEach { x ->
        val i = y * side + x; val on = if (showing) i in lit else i in found
        Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(if (on) fillOf(Gold) else FieldBg).border(1.dp, Line, RoundedCornerShape(16.dp)).semantics { contentDescription = "Tile ${i + 1}" + if (on) ", lit" else "" }
            .clickable(!showing && i !in found, role = Role.Button) { WakeService.busy(); if (i in lit) { found = found + i; if (found.size == lit.size) solved() } else game = wakeTiles(level) })
    } } }
    Caption("A wrong tile starts over with new ones.")
}

@Composable
private fun TypeTask(solved: () -> Unit) {
    val wanted = remember { wakeSentences.random() }
    var typed by remember { mutableStateOf("") }
    Text(wanted, color = Ink, fontSize = 21.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    Entry(typed, { typed = it; WakeService.busy(); if (typedRight(it, wanted)) solved() }, "Type it here", singleLine = false)
}

@Composable
private fun ShakeTask(count: Int, cannot: () -> Unit, solved: () -> Unit) {
    val context = LocalContext.current
    var done by remember { mutableIntStateOf(0) }
    val finish by rememberUpdatedState(solved)
    DisposableEffect(Unit) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val counter = ShakeCounter()
        val ear = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { if (counter.force(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000)) { WakeService.busy(); done = counter.count; if (done == count) finish() } }
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
        }
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sensor == null || !sensors.registerListener(ear, sensor, SensorManager.SENSOR_DELAY_GAME)) cannot()
        onDispose { sensors.unregisterListener(ear) }
    }
    Text("Shake the phone", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    Text("$done of $count", color = Gold, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold)
    Bar(done / count.toFloat(), Gold, Modifier.fillMaxWidth().height(12.dp))
    QuietButton("I Can't Shake It", Modifier.fillMaxWidth(), onClick = cannot)
}
