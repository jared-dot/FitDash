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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import java.time.LocalDate
import kotlinx.coroutines.delay

/** Where the dashboard can take you. */
class Go(val log: () -> Unit, val body: () -> Unit, val settings: () -> Unit, val food: () -> Unit)

/** `at` is the time of the last successful read, or 0. */
class Sync(val live: Boolean, val busy: Boolean, val at: Long, val failed: Boolean, val now: () -> Unit)

fun ago(then: Long, now: Long): String {
    val minutes = ((now - then) / 60_000).coerceAtLeast(0)
    return if (minutes < 1) "just now" else if (minutes < 60) "$minutes min ago" else "${minutes / 60}h ago"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DashboardScreen(dao: SetDao, name: String, sets: List<SetEntry>, body: List<BodyEntry>, me: Me, bodySync: BodySync?, d: Day, t: Targets, status: Pair<String, Color>,
    insights: Map<Mode, Insight>, hasKey: Boolean, cardio: Boolean, analyze: (Mode) -> String?, sync: Sync, changed: () -> Unit, jump: Int?, landed: () -> Unit, go: Go) {
    val context = LocalContext.current
    val today = LocalDate.now()
    var open by rememberSaveable { mutableIntStateOf(0) }
    val s = remember(sets, t, today, me) { strength(sets, t.bw, today, me.mapping, me.female) }
    var standards by remember { mutableStateOf(false) }
    val b = remember(body, t, today) { BodyStats(body, t, today) }
    val minute = rememberMinute()
    val resting = RestTimer.running || RestTimer.paused
    var bedtime by remember { mutableStateOf(false) }
    fun toggle(i: Int) { open = if (open == i) -1 else i }
    val spots = remember { List(5) { BringIntoViewRequester() } }
    LaunchedEffect(jump) {
        if (jump == null) return@LaunchedEffect
        open = jump
        // Once the card has finished opening, so all of it can be scrolled to
        delay(450)
        spots.getOrNull(jump)?.bringIntoView()
        landed()
    }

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
                Text(headline(name, minute / 60), color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            OnLight { Avatar(name, 52.dp, Modifier.semantics { contentDescription = "Settings" }.clip(CircleShape).clickable(onClick = go.settings)) }
        }
        UpdateBanner()
        CoachCard(insights, hasKey, { if (it == Mode.Today) todayFacts(d, t) else trainingFacts(sets, t.gym, today) }, today, analyze, go.settings) { question, withBody ->
            chatPrompt(question, d, t, sets, if (withBody) b else null, today, sync.live, minute, me.takeIf { withBody }, s)
        }

        SectionBar("Fitness")
        StatCard("Strength", "${s.weekSessions}/${t.gym} workouts this week",
            if (s.ranked) "${s.rank} • Level ${s.level}/$topTier" else s.rank,
            Pink, s.progress, Glyph.Heart, strengthFlag(sets, t.gym, today).takeIf { !resting }, open == 0, spots[0], { toggle(0) }, go.log, always = { if (resting) WorkoutWindow(Modifier.padding(top = 14.dp)) }, info = { standards = true }, segments = topTier) {
            if (!resting) WeekWindow(remember(sets, t, today) { weekStrip(sets, t.gym, today) })
            Text(s.pr, color = Color.White, fontSize = 14.sp)
            Text(if (s.ranked) s.basis + if (s.unmapped.isEmpty()) "." else ". ${s.unmapped.size} exercise${if (s.unmapped.size == 1) " isn't" else "s aren't"} matched to a lift yet."
                else if (s.secondary.isNotEmpty()) "Only secondary sets so far. Your level comes from primary ones. To change a role, tap it in the workout log."
                else "Your level comes from bench, incline bench, squat, deadlift or RDL, pulldown or row, and overhead press. Log one to get it.", color = Muted, fontSize = 13.sp)
            QuietButton("Strength Standards", Modifier.fillMaxWidth(), icon = Ico.Trophy) { standards = true }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MainButton("Open Workout Log", Modifier.weight(1f), onClick = go.log)
                if (!resting) QuietButton("Rest", icon = Ico.Hourglass) { if (RestTimer.recent) RestTimer.resume() else RestTimer.start(t.restSec, "") }
            }
        }
        val hit = d.steps >= t.steps
        val streak = if (d.stepStreak == 0) "No streak" else "${d.stepStreak}-day streak"
        StatCard("Steps", "%,d / %,d".format(d.steps, t.steps), if (hit) "$streak, goal hit today" else "$streak, today in progress",
            Teal, 4f * d.steps / t.steps, Glyph.Bolt, stepsFlag(d, t, minute), open == 1, spots[1], { toggle(1) }) {
            WeekDots(d.stepDays.takeLast(7), t.steps)
            if (!hit) Fact("Left today", "%,d".format(t.steps - d.steps) + ", about ${duration(((t.steps - d.steps) / 100).coerceAtLeast(1))} of walking")
            Fact("7-day average", d.avgSteps?.let { "%,d".format(it) } ?: "No data")
            Fact("Current streak", days(d.stepStreak) + if (d.stepStreak == 0) "" else if (hit) ", through today" else ", through yesterday")
            Fact("Best streak, last 30 days", days(d.bestStepStreak))
            if (sync.live) {
                Rule()
                d.stepSources.forEach { Fact(it.app, "%,d until ${clock(it.until)}".format(it.steps), if (it.app == d.stepsFrom) Teal else Color.White) }
                stepsNote(d)?.let { note ->
                    Text(note, color = if (d.stepsAllowed) Muted else Orange, fontSize = 13.sp)
                    if (!d.stepsAllowed || d.stepsFrom != null) QuietButton(if (d.stepsAllowed) "Open Health Connect" else "Open Settings", Modifier.fillMaxWidth(), icon = Ico.Link) {
                        if (d.stepsAllowed) openHealthConnect(context) else go.settings()
                    }
                }
            }
            if (cardio) Activities(d.activities, today)
            QuietButton("Open Google Health", Modifier.fillMaxWidth(), icon = Ico.Launch) { openApp(context, GOOGLE_HEALTH) }
        }
        StatCard("Sleep", (if (d.sleepMin > 0) hm(d.sleepMin) else "No sleep recorded") + (d.sleepScore?.let { " • Score $it" } ?: ""),
            if (d.sleepStreak == 0) "No streak" else "${d.sleepStreak}-day streak",
            Violet, 4f * d.sleepMin / t.sleepMin, Glyph.Eye, sleepFlag(d, t), open == 2, spots[2], { toggle(2) }) {
            GaugeWindow("Bedtime window", sleepGauge(t.sleepMin, t.bedTarget, t.wakeTarget, minute), Violet)
            QuietButton(if (t.bedTarget == null) "Set bedtime" else "Bedtime and reminder", Modifier.fillMaxWidth(), icon = Ico.Clock) { bedtime = true }
            if (d.nights.isEmpty()) Fact("Last 7 nights", "No data")
            else {
                val balance = sleepBalance(d, t.sleepMin)
                Fact(if (balance < 0) "Weekly sleep debt" else "Weekly sleep surplus", hm(balance), if (balance < 0) Orange else Green)
                Fact("Nights recorded", "${d.nights.size} of 7")
                val late = bedtimeGap(d.bed, t.bedTarget)
                Fact("Average bedtime", (d.bed?.let { clock(it) } ?: "No data") + when {
                    late == null -> ""
                    late > 10 -> ", ${duration(late)} late"
                    late < -10 -> ", ${duration(-late)} early"
                    else -> ", on target"
                }, if (late != null && late > 30) Orange else Color.White)
                Fact("Average wake time", d.wake?.let { clock(it) } ?: "No data")
            }
            QuietButton("Open Google Health", Modifier.fillMaxWidth(), icon = Ico.Launch) { openApp(context, GOOGLE_HEALTH) }
        }

        SectionBar("Body & Nutrition")
        val ratio = d.kcal / t.kcal.toFloat()
        val kcalColor = if (ratio > 1.1f) Red else if (ratio > 1f) Orange else Gold
        val room = t.kcal - d.kcal
        StatCard("Nutrition", "%,d / %,d kcal".format(d.kcal, t.kcal), if (d.logStreak == 0) "No logging streak" else "${d.logStreak}-day logging streak",
            Gold, 4f * ratio, Glyph.Flame, nutritionFlag(d, t, minute), open == 3, spots[3], { toggle(3) }) {
            val pending by remember { database(context).food().draftCount() }.collectAsState(0)
            GaugeWindow("Protein window", proteinGauge(d.protein, t.protein, d.kcal, t.kcal), Gold, goal = GoalProgress(d.protein, t.protein))
            Macro("Carbs", d.carbs, t.carbs, Teal)
            Macro("Fat", d.fat, t.fat, Violet)
            Fact(if (room >= 0) "Calories left" else "Over by", "%,d kcal".format(kotlin.math.abs(room)), if (room >= 0) Color.White else kcalColor)
            Fact("7-day average", d.avgKcal?.let { "%,d kcal".format(it) } ?: "No data")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Today's source", Modifier.weight(1f), color = Muted, fontSize = 14.sp)
                if (d.foodFromFitDash) Badge("FitDash", Pink) else Badge(if (sync.live) "Health Connect" else "Sample data", Blue)
            }
            if (sync.live && !d.foodFromFitDash) {
                Fact("Last food received", d.food?.let { "${if (it.received.toLocalDate() == today) "" else dayTitle(it.received.toLocalDate()) + ", "}${clock(it.received.hour * 60 + it.received.minute)}" } ?: "Nothing yet")
                Text(if (d.food == null) "Using MyFitnessPal as well? There, tap More, Apps & Devices, Health Connect, then Connect and allow everything."
                    else "Missing something? In MyFitnessPal, tap More, then Sync at the bottom. It decides when to share, and FitDash picks it up from there.", color = Muted, fontSize = 13.sp)
            }
            if (pending > 0) Text(if (pending == 1) "1 meal is waiting for an estimate and isn't counted yet." else "$pending meals are waiting for an estimate and aren't counted yet.", color = Gold, fontSize = 13.sp)
            // Last, like the main button of every other card
            MainButton("Open Food Diary", Modifier.fillMaxWidth(), onClick = go.food)
        }
        val fatLine = b.fat?.let {
            val old = daysBetween(it.date, today) > 14
            "%.1f%% body fat".format(it.value) + if (b.rawFat?.source == DEXA) " (DEXA)" else if (old) " (${dayTitle(it.date)})" else " (estimate)"
        }
        StatCard("Weight", b.weight?.let { "%.1f lbs".format(it.value) + (t.goalWeight?.let { g -> " / ${fmt(g)} lbs" } ?: "") } ?: "No weigh-ins yet",
            fatLine ?: if (bodySync?.fatAllowed == false) "Body fat isn't allowed yet" else if (bodySync?.weight != null) "No body fat synced" else "No body fat yet", Blue, 4f * b.progress, Glyph.Scale, weightFlag(b, t.goalWeight), open == 4, spots[4], { toggle(4) }, go.body) {
            WeightWindow(remember(b) { weightRange(b.weights, today) }, b.change, goalPace(b.average ?: b.weight?.value, b.change, t.goalWeight))
            Fact("7-day average", b.average?.let { "%.1f lbs".format(it) } ?: "No data")
            if (b.weight != null && t.goalWeight != null) Fact("To goal", signed(t.goalWeight - b.weight.value, "lbs"))
            t.goalFat?.let { Fact("Body fat goal", "${fmt(it)}%") }
            me.anchor?.let { Fact("DEXA anchor", "%.1f%%, ${scanAge(it, today)}".format(it.fat)) }
            bodySync?.let { BodySyncLines(it, today) }
            calibrationNote(b.rawFat, t)?.let { Text("$it, your own calibration", color = Muted, fontSize = 13.sp) }
            MainButton(if (b.weight == null) "Log weight" else "Open Weight & Body Fat", Modifier.fillMaxWidth(), onClick = go.body)
        }

        SectionBar("Quick launch")
        AppLaunchers()
    }
    }
    if (standards) StandardsPanel(dao, sets, s, me) { standards = false }
    if (bedtime) Panel("Bedtime", { bedtime = false }) { BedtimeSettings(t, changed) }
}

/** Walks, runs and workouts other apps recorded, newest first. */
@Composable
private fun Activities(all: List<Activity>, today: LocalDate) {
    Rule()
    Text("Recent activities", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    if (all.isEmpty()) Text("Nothing in the last 14 days. Allow activities under Connected Apps in Settings if you haven't yet.", color = Muted, fontSize = 13.sp)
    all.take(5).forEach { a ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 3.dp, height = 30.dp).background(Teal, CircleShape))
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(a.name, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val day = a.start.toLocalDate()
                Text("${dayTitle(day)}, ${clock(a.start.hour * 60 + a.start.minute)}", color = Muted, fontSize = 13.sp)
            }
            Text(duration(a.minutes), color = Teal, fontSize = 15.sp, fontWeight = FontWeight.Medium)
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

/** One line until it's opened: an Analyze button and a chevron. The status is already under the name above. */
@Composable
private fun CoachCard(insights: Map<Mode, Insight>, hasKey: Boolean, facts: (Mode) -> String, today: LocalDate, analyze: (Mode) -> String?, openSettings: () -> Unit, prompt: (String, Boolean) -> String) {
    val busy = CoachJob.running != null
    var open by rememberSaveable { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(Mode.Today) }
    val insight = insights[mode]
    var problem by remember { mutableStateOf<String?>(null) }
    val error = problem ?: CoachJob.error?.takeIf { it.first == mode }?.second
    var copying by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().card(open)) {
        Row(Modifier.fillMaxWidth().clip(CardShape).clickable(onClickLabel = if (open) "Collapse" else "Expand") { open = !open }.heightIn(min = 58.dp).padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("AI Coach", Modifier.weight(1f), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            OnLight {
                Text(if (busy) "Analyzing…" else "Analyze", Modifier.clip(SmallShape).background(if (busy) Track else Pink).clickable(enabled = !busy) {
                    open = true
                    problem = null
                    if (hasKey) problem = analyze(mode)
                }.padding(horizontal = 13.dp, vertical = 8.dp), color = if (busy) Muted else Bg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(8.dp))
            Icon24(if (open) Ico.Up else Ico.Down, if (open) "Collapse coach" else "Expand coach", Muted, 22.dp)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Rule()
                Segments(Mode.entries.map { it.name }, mode.ordinal, Modifier.width(196.dp), compact = true) { mode = Mode.entries[it]; problem = null }
                error?.let { Text(it, color = Orange, fontSize = 14.sp) }
                CoachJob.running?.let { Text("Reading your ${it.name.lowercase().replace("today", "day")}. You can leave this screen, and it keeps going.", color = Muted, fontSize = 14.sp) }
                if (insight != null) {
                    Text(if (insight.date == today.toString()) "From " + (if (insight.at == 0L) "today" else clock(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(insight.at), java.time.ZoneId.systemDefault()).let { it.hour * 60 + it.minute }))
                        else "From ${runCatching { dayTitle(LocalDate.parse(insight.date)).replace("Yesterday", "yesterday") }.getOrDefault(insight.date)}", color = Muted, fontSize = 13.sp)
                    insight.call?.let { c ->
                        val tone = when (c.call) { INCREASE -> Teal; DECREASE -> Orange; else -> Green }
                        Column(Modifier.fillMaxWidth().clip(SmallShape).background(tone.copy(alpha = 0.12f)).border(1.dp, tone.copy(alpha = 0.5f), SmallShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Calorie Call", color = Muted, fontSize = 13.sp)
                            Text(c.call + if (c.delta.isEmpty()) "" else " ${c.delta}", color = tone, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Text(c.why, color = Color.White, fontSize = 14.sp, lineHeight = 20.sp)
                            if (c.note.isNotEmpty()) Text(c.note, color = Gold, fontSize = 13.sp)
                        }
                    }
                    insight.plain?.let { Text(it, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp) }
                    Bullets("On track", insight.good, Ico.Check, Green)
                    if (mode == Mode.Today) Bullets("Next wins", insight.fixes, Ico.Star, Teal) else Bullets("Adjust", insight.fixes, Ico.Alert, Orange)
                    if (!insight.live) Text("Steps, sleep and food were mock data.", color = Muted, fontSize = 13.sp)
                } else if (!busy) Text(if (hasKey) if (mode == Mode.Today) "Tap Analyze for what you can still hit today." else "Tap Analyze for your trends and what to adjust next week."
                    else "Add a free Gemini API key in Settings to use the coach. Copy prompt works without one.", color = Muted, fontSize = 14.sp)
                Text(facts(mode), color = Muted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!hasKey) MainButton("Add key", Modifier.weight(1f), onClick = openSettings)
                    QuietButton("Copy prompt", Modifier.weight(1f), icon = Ico.Copy) { copying = true }
                }
            }
        }
    }
    if (copying) CopyPromptPanel(prompt) { copying = false }
}

@Composable
private fun Bullets(title: String, lines: List<String>, icon: Ico, color: Color) {
    if (lines.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        lines.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(top = 2.dp)) { Icon24(icon, null, color, 17.dp) }
                Text(line, Modifier.weight(1f), color = Color.White, fontSize = 15.sp, lineHeight = 21.sp)
            }
        }
    }
}

/** Packs a question and the current data into text for any AI chat. */
@Composable
private fun CopyPromptPanel(prompt: (String, Boolean) -> String, close: () -> Unit) {
    val context = LocalContext.current
    var question by rememberSaveable { mutableStateOf("") }
    var withBody by rememberSaveable { mutableStateOf(true) }
    Panel("Ask any AI", close, listOf("Cancel" to close, "Copy" to {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("FitDash prompt", prompt(question.trim(), withBody)))
        // Android 13 and later show their own confirmation
        if (android.os.Build.VERSION.SDK_INT < 33) toast(context, "Copied. Paste it into any AI chat.")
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
        val p = GoalProgress(grams, goal)
        GoalBar(p, color, modifier = Modifier.weight(1f).height(7.dp), track = Track)
        Column(Modifier.width(98.dp), horizontalAlignment = Alignment.End) {
            Text("$grams / $goal g", color = Color.White, fontSize = 14.sp)
            p.overText("g")?.let { Text(it, color = Orange, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StatCard(
    title: String, line1: String, line2: String, accent: Color, progress: Float, glyph: Glyph, flag: Flag?,
    selected: Boolean, spot: BringIntoViewRequester, onTap: () -> Unit, onDoubleTap: (() -> Unit)? = null, always: @Composable () -> Unit = {}, info: (() -> Unit)? = null, segments: Int = 4,
    detail: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.bringIntoViewRequester(spot).fillMaxWidth().card(selected).combinedClickable(onClick = onTap, onDoubleClick = onDoubleTap).padding(horizontal = 18.dp, vertical = 20.dp)) {
        Row(Modifier.heightIn(min = 96.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = accent, fontSize = 21.sp, fontWeight = FontWeight.Medium)
                if (flag != null) Callout(flag)
                Text(line1, color = Color.White, fontSize = 16.sp)
                if (info == null) Text(line2, color = Muted, fontSize = 14.sp)
                else Row(Modifier.padding(top = 3.dp).clip(SmallShape).background(accent.copy(alpha = 0.14f)).clickable(onClickLabel = "Strength Standards", onClick = info).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(line2, color = Color.White, fontSize = 14.sp)
                    Icon24(Ico.Info, "Strength Standards", accent, 17.dp)
                }
            }
            // The title keeps the card's own color, and the ring carries the warning
            SegmentedRing(progress, if (flag == null) accent else levelColor(flag.level, accent), glyph, title, alert = flag?.calm == false, segments = segments)
        }
        always()
        AnimatedVisibility(selected) {
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = detail)
        }
    }
}
