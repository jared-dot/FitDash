package com.example.fitdash

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate

fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

@Composable
fun DashboardScreen(sets: List<SetEntry>, d: Day, t: Targets, status: Pair<String, Color>, insight: Insight?,
    hasKey: Boolean, analyze: suspend () -> Unit, openLog: () -> Unit, openSettings: () -> Unit) {
    var open by rememberSaveable { mutableIntStateOf(0) }
    val s = remember(sets, t) { strength(sets, t.bw) }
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
                .clickable(onClickLabel = "Settings") { openSettings() }, contentAlignment = Alignment.Center) {
                Text("J", color = Bg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
        CoachCard(insight, hasKey, analyze, openSettings)
        Text("Fitness", color = Color.LightGray)
        StatCard("Strength", "${s.weekSessions}/${t.gym} workouts this week\n${s.rank} • Level ${s.level}/4",
            Pink, s.progress, Glyph.Heart, open == 0, { toggle(0) }, openLog) {
            Bar(s.weekSessions / t.gym.toFloat(), Pink)
            Text(s.pr, color = Color.White, fontSize = 14.sp)
            Button(onClick = openLog) { Text("Open Workout Log") }
        }
        StatCard("Steps", "%,d / %,d • %d-day streak".format(d.steps, t.steps, d.stepStreak),
            Teal, 4f * d.steps / t.steps, Glyph.Bolt, open == 1, { toggle(1) }) {
            Bar(d.steps / t.steps.toFloat(), Teal)
            WeekDots(d.stepDays.takeLast(7), t.steps)
            Fact("7-day average", d.avgSteps?.let { "%,d".format(it) } ?: "No data")
            Fact("Current streak", days(d.stepStreak))
            Fact("Best streak, last 30 days", days(d.bestStepStreak))
        }
        val score = d.sleepScore?.let { " • Score $it" } ?: ""
        StatCard("Sleep", "${hm(d.sleepMin)}$score\n${d.sleepStreak}-day streak",
            Violet, 4f * d.sleepMin / t.sleepMin, Glyph.Eye, open == 2, { toggle(2) }) {
            Bar(d.sleepMin / t.sleepMin.toFloat(), Violet)
            if (d.nights.isEmpty()) Fact("Last 7 nights", "No data")
            else {
                val balance = sleepBalance(d, t.sleepMin)
                Fact(if (balance < 0) "Weekly sleep debt" else "Weekly sleep surplus", hm(balance),
                    if (balance < 0) Color(0xFFFF9F45) else Color(0xFF7DDC8A))
                Fact("Nights recorded", "${d.nights.size} of 7")
                Fact("Average bedtime", d.bed?.let { clock(it) } ?: "No data")
                Fact("Average wake time", d.wake?.let { clock(it) } ?: "No data")
            }
        }
        Text("Body & Nutrition", color = Color.LightGray)
        val ratio = d.kcal / t.kcal.toFloat()
        val kcalColor = when { ratio > 1.1f -> Color(0xFFFF5D5D); ratio > 1f -> Color(0xFFFF9F45); else -> Gold }
        StatCard("Nutrition", "%,d / %,d kcal • %d-day streak".format(d.kcal, t.kcal, d.logStreak),
            Gold, 4f * ratio, Glyph.Heart, open == 3, { toggle(3) }) {
            Bar(ratio, kcalColor)
            Macro("Protein", d.protein, t.protein, Pink)
            Macro("Carbs", d.carbs, t.carbs, Teal)
            Macro("Fat", d.fat, t.fat, Violet)
            Fact("7-day average", d.avgKcal?.let { "%,d kcal".format(it) } ?: "No data")
        }
    }
}

private fun days(n: Int) = if (n == 1) "1 day" else "$n days"

@Composable
private fun CoachCard(insight: Insight?, hasKey: Boolean, analyze: suspend () -> Unit, openSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().background(CardBg, shape).border(1.dp, Color(0x33D0D0D6), shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (insight != null) {
            Text(insight.text, color = Color.White, fontSize = 15.sp)
            val day = runCatching { dayTitle(LocalDate.parse(insight.date)) }.getOrDefault(insight.date)
            Text("AI Coach, $day" + if (insight.live) "" else " (from mock data)", color = Muted, fontSize = 13.sp)
        } else Text(if (hasKey) "Get a quick read on your last 7 days." else "Optional: add a free Gemini API key in Settings to use the AI Coach.",
            color = Muted, fontSize = 14.sp)
        error?.let { Text(it, color = Color(0xFFFF9F45), fontSize = 14.sp) }
        Button(enabled = !busy, onClick = {
            if (!hasKey) openSettings()
            else scope.launch {
                busy = true
                error = null
                try { analyze() } catch (e: IOException) { error = e.message } finally { busy = false }
            }
        }) { Text(if (busy) "Analyzing…" else "Analyze My Week") }
    }
}

@Composable
private fun Fact(label: String, value: String, color: Color = Color.White) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), color = Muted, fontSize = 14.sp)
        Text(value, color = color, fontSize = 14.sp)
    }
}

/** Filled means the goal was hit, a hollow ring means it was missed. The last dot is today. */
@Composable
private fun WeekDots(values: List<Int>, goal: Int) {
    if (values.isEmpty()) return
    val today = LocalDate.now()
    val hits = values.count { it >= goal }
    Row(Modifier.fillMaxWidth().semantics { contentDescription = "Goal hit on $hits of the last ${values.size} days" },
        horizontalArrangement = Arrangement.SpaceBetween) {
        values.forEachIndexed { i, v ->
            val day = today.minusDays((values.size - 1 - i).toLong())
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val dot = Modifier.size(18.dp)
                Box(if (v >= goal) dot.background(Teal, CircleShape) else dot.border(2.dp, Track, CircleShape))
                Text(day.dayOfWeek.name.take(1), color = if (day == today) Color.White else Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Macro(label: String, grams: Int, goal: Int, color: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(64.dp), color = Muted, fontSize = 14.sp)
        Bar(grams / goal.toFloat(), color, Modifier.weight(1f).height(6.dp))
        Text("$grams / $goal g", Modifier.width(96.dp), color = Color.White, fontSize = 14.sp, textAlign = TextAlign.End)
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
