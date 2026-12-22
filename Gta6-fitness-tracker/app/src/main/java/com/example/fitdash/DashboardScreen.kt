package com.example.fitdash

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Bg = Color(0xFF121214)
val CardBg = Color(0xFF1C1C1F)
private val Pink = Color(0xFFF2A7C3)
private val Teal = Color(0xFF7FE3CF)
private val Violet = Color(0xFFB9A2FF)
private val Gold = Color(0xFFF2D36B)

fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

@Composable
fun DashboardScreen(sets: List<SetEntry>, d: Day, t: Targets, status: Pair<String, Color>,
    openLog: () -> Unit, openSettings: () -> Unit) {
    var open by rememberSaveable { mutableIntStateOf(0) }
    val s = strength(sets, t.bw)
    val goal = t.gym
    fun toggle(i: Int) { open = if (open == i) -1 else i }

    Column(
        Modifier.fillMaxSize().background(Bg).systemBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Jared", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(status.first, color = status.second)
            }
            Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0xFFE8E4DC))
                .clickable(onClickLabel = "Settings") { openSettings() }, Alignment.Center) {
                Text("J", color = Bg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text("Fitness", color = Color.LightGray)
        StatCard("Strength", "${s.weekSessions}/$goal workouts this week\n${s.rank} • Level ${s.level}/4",
            Pink, s.progress, Glyph.Heart, open == 0, { toggle(0) }, openLog) {
            Bar(s.weekSessions / goal.toFloat(), Pink)
            Text(s.pr, color = Color.White, fontSize = 14.sp)
            Button(onClick = openLog) { Text("Open Workout Log") }
        }
        StatCard("Steps", "%,d / %,d • %d-day streak".format(d.steps, t.steps, d.stepStreak),
            Teal, 4f * d.steps / t.steps, Glyph.Bolt, open == 1, { toggle(1) }) {
            Bar(d.steps / t.steps.toFloat(), Teal)
        }
        val score = d.sleepScore?.let { " • Score $it" } ?: ""
        StatCard("Sleep", "${d.sleepMin / 60}h ${d.sleepMin % 60}m$score\n${d.sleepStreak}-day streak",
            Violet, 4f * d.sleepMin / t.sleepMin, Glyph.Eye, open == 2, { toggle(2) }) {
            Bar(d.sleepMin / t.sleepMin.toFloat(), Violet)
        }
        Text("Body & Nutrition", color = Color.LightGray)
        val ratio = d.kcal / t.kcal.toFloat()
        val kcalColor = when { ratio > 1.1f -> Color(0xFFFF5D5D); ratio > 1f -> Color(0xFFFF9F45); else -> Gold }
        StatCard("Nutrition", "%,d / %,d kcal • %d-day streak".format(d.kcal, t.kcal, d.logStreak),
            Gold, 4f * ratio, Glyph.Heart, open == 3, { toggle(3) }) {
            Bar(ratio, kcalColor)
            Text("Protein ${d.protein} g   Carbs ${d.carbs} g   Fat ${d.fat} g", color = Color.White, fontSize = 14.sp)
        }
    }

}

@Composable
private fun Bar(fraction: Float, color: Color) {
    Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Color(0xFF3A3A40))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(color))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StatCard(
    title: String, subtitle: String, accent: Color, progress: Float, glyph: Glyph,
    selected: Boolean, onTap: () -> Unit, onDoubleTap: (() -> Unit)? = null,
    detail: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(CardBg)
        .border(if (selected) 2.dp else 1.dp, if (selected) Color.White else Color(0x33D0D0D6), shape)
        .combinedClickable(onClick = onTap, onDoubleClick = onDoubleTap).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = accent, fontSize = 19.sp, fontWeight = FontWeight.Medium)
                Text(subtitle, color = Color.White, fontSize = 14.sp)
            }
            SegmentedRing(progress, accent, glyph, title)
        }
        AnimatedVisibility(selected) {
            Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = detail)
        }
    }
}
