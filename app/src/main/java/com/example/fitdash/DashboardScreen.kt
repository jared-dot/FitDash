package com.example.fitdash

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate

/** Where the dashboard can take you. */
class Go(val log: () -> Unit, val body: () -> Unit, val settings: () -> Unit)

/** `at` is the time of the last successful read, or 0. */
class Sync(val live: Boolean, val busy: Boolean, val at: Long, val failed: Boolean, val now: () -> Unit)

fun ago(then: Long, now: Long): String {
    val minutes = ((now - then) / 60_000).coerceAtLeast(0)
    return if (minutes < 1) "just now" else if (minutes < 60) "$minutes min ago" else "${minutes / 60}h ago"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(name: String, sets: List<SetEntry>, body: List<BodyEntry>, d: Day, t: Targets, status: Pair<String, Color>,
    insight: Insight?, hasKey: Boolean, analyze: suspend () -> Unit, sync: Sync, go: Go) {
    val context = LocalContext.current
    val today = LocalDate.now()
    var open by rememberSaveable { mutableIntStateOf(0) }
    val s = remember(sets, t, today) { strength(sets, t.bw, today) }
    val b = remember(body, t, today) { BodyStats(body, t, today) }
    val minute = rememberMinute()
    val resting = RestTimer.running || RestTimer.paused
    fun toggle(i: Int) { open = if (open == i) -1 else i }

    val pull = rememberPullToRefreshState()
    PullToRefreshBox(isRefreshing = sync.busy, onRefresh = sync.now, state = pull, modifier = Modifier.fillMaxSize().background(Bg).systemBarsPadding(),
        indicator = {
            PullToRefreshDefaults.Indicator(pull, sync.busy, Modifier.align(Alignment.TopCenter), containerColor = Raised, color = Color.White)
        }) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status.first, color = status.second, fontSize = 16.sp)
                // Reading `minute` keeps "3 min ago" current
                if (sync.live) Text(when {
                    sync.busy -> "Syncing…"
                    sync.failed -> "Sync failed. Pull down to try again."
                    sync.at == 0L -> "Not synced yet"
                    else -> minute.let { "Synced ${ago(sync.at, System.currentTimeMillis())}" }
                }, color = if (sync.failed) Orange else Muted, fontSize = 13.sp)
            }
            if (sync.live) IconBtn(Ico.Refresh, "Sync now", if (sync.busy) Track else Color.White) { if (!sync.busy) sync.now() }
            Spacer(Modifier.width(6.dp))
            Avatar(name, 52.dp, Modifier.semantics { contentDescription = "Settings" }.clickable(onClick = go.settings))
        }
        CoachCard(insight, hasKey, trainingFacts(sets, t.gym, today), analyze, go.settings) { question, withBody ->
            chatPrompt(question, d, t, sets, if (withBody) b else null, today, sync.live)
        }

        SectionBar("Fitness")
        StatCard("Strength", "${s.weekSessions}/${t.gym} workouts this week",
            if (s.ranked) "${s.rank} • Level ${s.level}/4" else "No rank yet",
            Pink, s.progress, Glyph.Heart, open == 0, { toggle(0) }, go.log, always = { if (resting) WorkoutWindow(Modifier.padding(top = 14.dp)) }) {
            if (!resting) WeekWindow(remember(sets, t, today) { weekStrip(sets, t.gym, today) })
            Text(s.pr, color = Color.White, fontSize = 14.sp)
            if (!s.ranked) Text("Your rank comes from barbell bench, incline bench, squat, deadlift and overhead press. Log one to get it.", color = Muted, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MainButton("Open Workout Log", Modifier.weight(1f), onClick = go.log)
                if (!resting) QuietButton("Rest", icon = Ico.Hourglass) { if (RestTimer.recent) RestTimer.resume() else RestTimer.start(t.restSec, "") }
            }
        }
        val hit = d.steps >= t.steps
        val streak = if (d.stepStreak == 0) "No streak" else "${d.stepStreak}-day streak"
        StatCard("Steps", "%,d / %,d".format(d.steps, t.steps), if (hit) "$streak, goal hit today" else "$streak, today in progress",
            Teal, 4f * d.steps / t.steps, Glyph.Bolt, open == 1, { toggle(1) }) {
            GaugeWindow("Walk window", stepGauge(d.steps, t.steps, d.wake, d.bed, minute), Teal)
            WeekDots(d.stepDays.takeLast(7), t.steps)
            Fact("7-day average", d.avgSteps?.let { "%,d".format(it) } ?: "No data")
            Fact("Current streak", days(d.stepStreak) + if (d.stepStreak == 0) "" else if (hit) ", through today" else ", through yesterday")
            Fact("Best streak, last 30 days", days(d.bestStepStreak))
            QuietButton("Open Google Health", Modifier.fillMaxWidth(), icon = Ico.Launch) { openApp(context, GOOGLE_HEALTH) }
        }
        StatCard("Sleep", (if (d.sleepMin > 0) hm(d.sleepMin) else "No sleep recorded") + (d.sleepScore?.let { " • Score $it" } ?: ""),
            if (d.sleepStreak == 0) "No streak" else "${d.sleepStreak}-day streak",
            Violet, 4f * d.sleepMin / t.sleepMin, Glyph.Eye, open == 2, { toggle(2) }) {
            GaugeWindow("Bedtime window", sleepGauge(t.sleepMin, d.wake, minute), Violet)
            if (d.nights.isEmpty()) Fact("Last 7 nights", "No data")
            else {
                val balance = sleepBalance(d, t.sleepMin)
                Fact(if (balance < 0) "Weekly sleep debt" else "Weekly sleep surplus", hm(balance), if (balance < 0) Orange else Green)
                Fact("Nights recorded", "${d.nights.size} of 7")
                Fact("Average bedtime", d.bed?.let { clock(it) } ?: "No data")
                Fact("Average wake time", d.wake?.let { clock(it) } ?: "No data")
            }
            QuietButton("Open Google Health", Modifier.fillMaxWidth(), icon = Ico.Launch) { openApp(context, GOOGLE_HEALTH) }
        }

        SectionBar("Body & Nutrition")
        val ratio = d.kcal / t.kcal.toFloat()
        val kcalColor = if (ratio > 1.1f) Red else if (ratio > 1f) Orange else Gold
        val room = t.kcal - d.kcal
        StatCard("Nutrition", "%,d / %,d kcal".format(d.kcal, t.kcal), if (d.logStreak == 0) "No logging streak" else "${d.logStreak}-day logging streak",
            kcalColor, 4f * ratio, Glyph.Flame, open == 3, { toggle(3) }) {
            GaugeWindow("Protein window", proteinGauge(d.protein, t.protein, d.kcal, t.kcal), Gold)
            Macro("Carbs", d.carbs, t.carbs, Teal)
            Macro("Fat", d.fat, t.fat, Violet)
            Fact(if (room >= 0) "Calories left" else "Over by", "%,d kcal".format(kotlin.math.abs(room)), if (room >= 0) Color.White else kcalColor)
            Fact("7-day average", d.avgKcal?.let { "%,d kcal".format(it) } ?: "No data")
            if (sync.live) {
                Fact("Last food received", d.food?.let { "${if (it.received.toLocalDate() == today) "" else dayTitle(it.received.toLocalDate()) + ", "}${clock(it.received.hour * 60 + it.received.minute)}" } ?: "Nothing yet")
                Text(if (d.food == null) "To connect it: in MyFitnessPal, tap More, Apps & Devices, Health Connect, then Connect and allow everything."
                    else "Missing something? In MyFitnessPal, tap More, then Sync at the bottom. It decides when to share, and FitDash picks it up from there.", color = Muted, fontSize = 13.sp)
            }
            QuietButton("Open MyFitnessPal", Modifier.fillMaxWidth(), icon = Ico.Launch) { openApp(context, MYFITNESSPAL) }
        }
        val fatLine = b.fat?.let { "%.1f%% body fat".format(it.value) + if (b.rawFat?.source != DEXA && t.fatMultiplier != 1.0) " (×${fmt(t.fatMultiplier)})" else "" }
        StatCard("Weight", b.weight?.let { "%.1f lbs".format(it.value) + (t.goalWeight?.let { g -> " / ${fmt(g)} lbs" } ?: "") } ?: "No weigh-ins yet",
            fatLine ?: "No body fat yet", Blue, 4f * b.progress, Glyph.Scale, open == 4, { toggle(4) }, go.body) {
            WeightWindow(remember(b) { weightRange(b.weights, today) }, b.change, goalPace(b.average ?: b.weight?.value, b.change, t.goalWeight))
            Fact("7-day average", b.average?.let { "%.1f lbs".format(it) } ?: "No data")
            if (b.weight != null && t.goalWeight != null) Fact("To goal", signed(t.goalWeight - b.weight.value, "lbs"))
            t.goalFat?.let { Fact("Body fat goal", "${fmt(it)}%") }
            calibrationNote(b.rawFat, t.fatMultiplier)?.let { Text("$it, your own calibration", color = Muted, fontSize = 13.sp) }
            MainButton(if (b.weight == null) "Log weight" else "Open Weight & Body Fat", Modifier.fillMaxWidth(), onClick = go.body)
        }

        SectionBar("Quick launch")
        AppLaunchers()
    }
    }
}

@Composable
fun AppLaunchers() {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuietButton("MyFitnessPal", Modifier.weight(1f), icon = Ico.Launch) { openApp(context, MYFITNESSPAL) }
            QuietButton("Google Health", Modifier.weight(1f), icon = Ico.Launch) { openApp(context, GOOGLE_HEALTH) }
        }
        QuietButton("Health Connect", Modifier.fillMaxWidth(), icon = Ico.Launch) { openHealthConnect(context) }
    }
}

private fun days(n: Int) = if (n == 1) "1 day" else "$n days"

@Composable
private fun CoachCard(insight: Insight?, hasKey: Boolean, facts: String, analyze: suspend () -> Unit, openSettings: () -> Unit, prompt: (String, Boolean) -> String) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var copying by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        if (insight != null) {
            Text(insight.text, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp)
            val day = runCatching { dayTitle(LocalDate.parse(insight.date)) }.getOrDefault(insight.date)
            Text("AI Coach, $day" + if (insight.live) "" else " (from mock data)", color = Muted, fontSize = 13.sp)
        } else Text(if (hasKey) "Get a quick read on your week." else "Optional: add a free Gemini API key in Settings to use the AI Coach.", color = Muted, fontSize = 14.sp)
        Text(facts, color = Color(0xFFD5DAE3), fontSize = 13.sp)
        error?.let { Text(it, color = Orange, fontSize = 14.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MainButton(if (busy) "Analyzing…" else "Analyze My Week", Modifier.weight(1f), enabled = !busy) {
                if (!hasKey) openSettings()
                else scope.launch {
                    busy = true
                    error = null
                    try { analyze() } catch (e: IOException) { error = e.message } finally { busy = false }
                }
            }
            QuietButton("Copy prompt", icon = Ico.Copy) { copying = true }
        }
    }
    if (copying) CopyPromptPanel(prompt) { copying = false }
}

/** Packs a question and the current data into text for any AI chat. */
@Composable
private fun CopyPromptPanel(prompt: (String, Boolean) -> String, close: () -> Unit) {
    val context = LocalContext.current
    var question by rememberSaveable { mutableStateOf("") }
    var withBody by rememberSaveable { mutableStateOf(true) }
    Panel("Ask any AI", close, listOf("Cancel" to close, "Copy" to {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("FitDash prompt", prompt(question.trim(), withBody)))
        toast(context, "Copied. Paste it into any AI chat.")
        close()
    })) {
        Entry(question, { question = it }, "Your question (optional)", singleLine = false)
        CheckRow("Include weight and body fat", withBody) { withBody = it }
        Text("Copies your question with your recent workouts, averages, goals and today's numbers. It works without a Gemini key, and nothing is sent until you paste it somewhere.",
            color = Muted, fontSize = 13.sp)
    }
}

/** Filled means the goal was hit, a hollow ring means it was missed. Today has a dashed-looking gold ring until it is hit. */
@Composable
private fun WeekDots(values: List<Int>, goal: Int) {
    if (values.isEmpty()) return
    val today = LocalDate.now()
    val hits = values.count { it >= goal }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "Goal hit on $hits of the last ${values.size} days" },
        horizontalArrangement = Arrangement.SpaceBetween) {
        values.forEachIndexed { i, v ->
            val day = today.minusDays((values.size - 1 - i).toLong())
            val now = day == today
            Column(Modifier.width(36.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val dot = Modifier.size(18.dp)
                Box(if (v >= goal) dot.background(Teal, CircleShape) else dot.border(2.dp, if (now) Gold else Track, CircleShape))
                Text(if (now) "Now" else day.dayOfWeek.name.take(1), color = if (now) Color.White else Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Macro(label: String, grams: Int, goal: Int, color: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(60.dp), color = Muted, fontSize = 14.sp)
        Bar(grams / goal.toFloat(), color, Modifier.weight(1f).height(6.dp))
        Text("$grams / $goal g", Modifier.width(98.dp), color = Color.White, fontSize = 14.sp, textAlign = TextAlign.End)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StatCard(
    title: String, line1: String, line2: String, accent: Color, progress: Float, glyph: Glyph,
    selected: Boolean, onTap: () -> Unit, onDoubleTap: (() -> Unit)? = null, always: @Composable () -> Unit = {},
    detail: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxWidth().card(selected).combinedClickable(onClick = onTap, onDoubleClick = onDoubleTap).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = accent, fontSize = 19.sp, fontWeight = FontWeight.Medium)
                Text(line1, color = Color.White, fontSize = 15.sp)
                Text(line2, color = Muted, fontSize = 14.sp)
            }
            SegmentedRing(progress, accent, glyph, title)
        }
        always()
        AnimatedVisibility(selected) {
            Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(11.dp), content = detail)
        }
    }
}
