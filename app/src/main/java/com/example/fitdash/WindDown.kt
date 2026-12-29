package com.example.fitdash

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime
import kotlinx.coroutines.delay

/** What the bedtime screen says: how long until lights out, and what the night still gives you. */
fun windDownWords(target: Int, wake: Int?, now: Int): Pair<String, String> {
    // Six hours past it, the next one is what counts
    val until = (target - now + 360 + 1440) % 1440 - 360
    val head = if (until > 1) "Bedtime in ${duration(until)}" else if (until >= -5) "Time for bed" else "${duration(-until)} past bedtime"
    val from = if (until >= -5) target else now
    return head to if (wake == null) "Lights out at ${clock(target)}." else "${if (from == target) "Lights out at ${clock(target)}" else "Asleep now"} gives you ${hm((wake - from + 1440) % 1440)} before ${clock(wake)}."
}

/** A calm screen at bedtime, over the lock screen or over FitDash. In another app, the notification is all there is, so it never gets in the way of something. */
class WindDownActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true) else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        setContent { AppTheme { WindDownScreen({ Bedtime.snooze(this); finishAndRemoveTask() }) { Bedtime.clear(this); finishAndRemoveTask() } } }
    }
    companion object { fun intent(c: Context) = Intent(c, WindDownActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP) }
}

@Composable
private fun WindDownScreen(later: () -> Unit, done: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val p = prefs(context)
    val target = Bedtime.target(p)
    BackHandler(onBack = done)
    var time by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(5000); time = LocalTime.now() } }
    LaunchedEffect(target) { if (target == null) done() }
    val alarm = rememberNextAlarm()
    val (head, text) = windDownWords(target ?: 0, Bedtime.wake(p), time.hour * 60 + time.minute)
    // Night, whatever look the app has. A white screen is the last thing anyone needs now.
    val ink = Color(0xFFECE9F7); val soft = Color(0xFFA9A3C4)
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF151129), Color(0xFF07060F)))).pointerInput(Unit) { var down = 0f; detectVerticalDragGestures({ down = 0f }, { if (down > 120.dp.toPx()) done() }) { _, by -> down += by } }.systemBarsPadding().padding(horizontal = 26.dp, vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(38.dp, 5.dp).background(soft.copy(alpha = 0.35f), androidx.compose.foundation.shape.RoundedCornerShape(3.dp)))
        Spacer(Modifier.weight(1f))
        Canvas(Modifier.size(92.dp)) {
            val r = size.minDimension * 0.42f; val full = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, r)) }; val bite = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center + Offset(r * 0.5f, -r * 0.28f), r * 0.86f)) }
            drawPath(Path().apply { op(full, bite, PathOperation.Difference) }, Color(0xFFB9A2FF))
            listOf(Offset(0.80f, 0.20f) to 2.4f, Offset(0.92f, 0.46f) to 1.7f, Offset(0.70f, 0.04f) to 1.5f).forEach { (at, big) -> drawCircle(ink.copy(alpha = 0.8f), big.dp.toPx(), Offset(at.x * size.width, at.y * size.height)) }
        }
        Spacer(Modifier.height(26.dp))
        Text(head, color = ink, fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(text, color = soft, fontSize = 17.sp, lineHeight = 25.sp, textAlign = TextAlign.Center)
        if (alarm != null) { Spacer(Modifier.height(10.dp)); Text("Your alarm is set for ${clock(alarm.first.minute)}.", color = soft, fontSize = 15.sp, textAlign = TextAlign.Center) }
        Spacer(Modifier.weight(1.4f))
        NightButton("I'm Winding Down", Color(0xFFB9A2FF), Color(0xFF17122B), done)
        Spacer(Modifier.height(10.dp))
        NightButton("Remind Me in $BED_SNOOZE Minutes", Color(0x24FFFFFF), ink, later)
    }
}

@Composable
private fun NightButton(text: String, ground: Color, ink: Color, act: () -> Unit) = Box(Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(ButtonShape).background(ground).clickable(role = Role.Button, onClick = act), contentAlignment = Alignment.Center) { Text(text, color = ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
