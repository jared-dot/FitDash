package com.example.fitdash

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the dashboard can take you. */
class Go(val log: () -> Unit, val body: () -> Unit, val settings: (SettingsPage) -> Unit, val food: () -> Unit, val coach: (Mode) -> Unit)

/** `at` is the time of the last successful read, or 0. `trouble` says why the latest one failed, or is null. */
class Sync(val live: Boolean, val busy: Boolean, val at: Long, val trouble: String?, val now: () -> Unit)

fun ago(then: Long, now: Long): String {
    val minutes = ((now - then) / 60_000).coerceAtLeast(0)
    return if (minutes < 1) "just now" else if (minutes < 60) "$minutes min ago" else "${minutes / 60}h ago"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(dao: SetDao, name: String, sets: List<SetEntry>, body: List<BodyEntry>, me: Me, bodySync: BodySync?, d: Day, t: Targets, status: Pair<String, Color>,
    cardio: Boolean, desk: CoachDesk, sync: Sync, changed: () -> Unit, jump: Int?, landed: () -> Unit, go: Go, w: World) {
    val context = LocalContext.current
    val today = LocalDate.now()
    // With a bar at the bottom, the other tabs are on it. Without one, they're at the end of this page.
    val barred = !Look.now.signature
    val s = remember(sets, t, today, me) { strength(sets, t.bw, today, me.mapping, me.female) }
    var standards by remember { mutableStateOf(false) }
    val b = remember(body, t, today) { BodyStats(body, t, today) }
    val minute = rememberMinute()
    val resting = RestTimer.running || RestTimer.paused
    var bedtime by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    // The cards that are folded up. They stay that way until they're opened again.
    var folded by remember { mutableStateOf(foldedCards(prefs(context).getString("folded", null))) }
    fun fold(card: Int, shut: Boolean) {
        folded = if (shut) folded + card else folded - card
        prefs(context).edit().putString("folded", folded.sorted().joinToString(",")).apply()
    }
    fun foldOf(card: Int): Fold? = Fold(card !in folded) { fold(card, card !in folded) }
    // How far down each card starts, kept up to date as the cards grow and shrink
    val tops = remember { IntArray(DashCard.entries.size) }
    val cards = dashCards(context)
    val extra = rememberCardFacts(cards, today)
    var quick by remember { mutableStateOf(false) }
    // Going to a card also opens it
    suspend fun show(card: Int) { if (cards.none { it.id == card }) return; if (card in folded) fold(card, false); scroll.animateScrollTo(tops[card], tween(520, easing = FastOutSlowInEasing)) }
    LaunchedEffect(jump) {
        if (jump == null) return@LaunchedEffect
        if (cards.none { it.id == jump }) { landed(); return@LaunchedEffect }
        delay(450)
        show(jump)
        // Opened from a widget, the cards above may still be filling up and push this one down
        val was = tops[jump]
        delay(800)
        if (tops[jump] != was) show(jump)
        landed()
    }

    val pull = rememberPullToRefreshState()
    Page(null, Tab.HOME, keyboard = false, side = 0.dp) {
    val pad = pagePad
    PullToRefreshBox(isRefreshing = sync.busy, onRefresh = sync.now, state = pull, modifier = Modifier.weight(1f),
        indicator = {
            PullToRefreshDefaults.Indicator(pull, sync.busy, Modifier.align(Alignment.TopCenter).padding(top = pad.top), containerColor = Raised, color = Accent.takeIf { !Look.now.signature } ?: Ink)
        }) {
    Column(
        Modifier.fillMaxSize().pageScroll(scroll).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val greeting = headline(name, minute / 60)
                Text(greeting, color = Ink, fontSize = if (Look.now.signature) 25.sp else if (greeting.length > 10) 26.sp else fontSp(30, 34), lineHeight = if (Look.now.signature) TextUnit.Unspecified else fontSp(36, 41), fontFamily = TitleFont, fontWeight = Heavy, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status.first, color = status.second, fontSize = 16.sp)
                // Reading `minute` keeps "3 min ago" current. A sync that failed has its own banner below. A tap reads again, as pulling down does.
                if (sync.live) Row(Modifier.clip(SmallShape).clickable(enabled = !sync.busy, onClickLabel = "Sync now", role = Role.Button, onClick = sync.now).semantics { contentDescription = "Sync now" }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(when {
                        sync.busy -> "Syncing…"
                        sync.at == 0L -> "Not synced yet"
                        else -> minute.let { "Synced ${ago(sync.at, System.currentTimeMillis())}" }
                    }, color = Muted, fontSize = 13.sp)
                    Icon24(Ico.Refresh, null, if (sync.busy) Faint else Muted, 13.dp)
                }
            }
            LoneBtn(Ico.Search, "Search everything", Ink) { w.go(Place.SEARCH) }
            Spacer(Modifier.width(6.dp))
            LoneBtn(Ico.Plus, "Quick actions", Ink) { quick = true }
            Spacer(Modifier.width(6.dp))
            OnLight {
                Avatar(name, 52.dp, Modifier.semantics { contentDescription = "Settings" }.clip(CircleShape).clickable { go.settings(SettingsPage.MAIN) }) }
        }
        val glances = mapOf(
            DashCard.STRENGTH to Glance("Strength", if (s.ranked) "Level ${s.level}" else "${s.weekSessions}/${t.gym}", s.within, Pink, Glyph.Heart, strengthFlag(sets, t.gym, today).takeIf { !resting }),
            DashCard.STEPS to Glance("Steps", "%,d".format(d.steps), d.steps / t.steps.toFloat(), Teal, Glyph.Bolt, stepsFlag(d, t, minute)),
            DashCard.SLEEP to Glance("Sleep", if (d.sleepMin > 0) hm(d.sleepMin) else "–", d.sleepMin / t.sleepMin.toFloat(), Violet, Glyph.Eye, sleepFlag(d, t)),
            DashCard.NUTRITION to Glance("Nutrition", "%,d".format(d.kcal), d.kcal / t.kcal.toFloat(), Gold, Glyph.Flame, nutritionFlag(d, t, minute)),
            DashCard.WEIGHT to Glance("Weight", b.weight?.let { "%.1f".format(it.value) } ?: "–", b.progress, Blue, Glyph.Scale, weightFlag(b, t.goalWeight)))
        AtAGlance(cards.map { card -> glances[card] ?: glanceOf(card, extra, d, t, context).let { (value, share) -> Glance(if (card == DashCard.NUTRIENTS) "Micros" else card.title, value, share,
            when (card) { DashCard.WATER -> Blue; DashCard.MACROS -> Pink; DashCard.HABITS -> Teal; DashCard.RECOVERY -> Violet; else -> Gold }, when (card) { DashCard.WATER -> Glyph.Drop; DashCard.MACROS -> Glyph.Bolt; DashCard.RECOVERY -> Glyph.Heart; DashCard.FASTING -> Glyph.Clock; else -> Glyph.Leaf }, null) } }) { i -> scope.launch { show(cards[i].id) } }
        SyncBanner(sync)
        UpdateBanner()
        CoachCard(desk, Mode.entries.filter { it.general }, whole = go.coach)

        cards.forEachIndexed { at, card ->
        // A heading wherever the next cards are about something else
        if (at == 0 || cards[at - 1].section != card.section) SectionBar(card.section)
        when (card) {
        DashCard.STRENGTH -> StatCard("Strength", "${s.weekSessions}/${t.gym} workouts this week",
            if (s.ranked) "${s.rank} • Level ${s.level}/$topTier" else s.rank,
            Pink, s.within * 4, Glyph.Heart, strengthFlag(sets, t.gym, today).takeIf { !resting }, { tops[0] = it }, foldOf(0), go.log, info = { standards = true }, chip = true, way = s.way) {
            WeekWindow(remember(sets, t, today) { weekStrip(sets, t.gym, today) })
            Text(s.pr, color = Ink, fontSize = 14.sp)
            Text(if (s.ranked) s.basis + if (s.unmapped.isEmpty()) "." else ". ${s.unmapped.size} exercise${if (s.unmapped.size == 1) " isn't" else "s aren't"} matched to a lift yet."
                else if (s.secondary.isNotEmpty()) "Only sets tagged Secondary, done while tired, so far. They stay out of your level. To change a tag, open the exercise's menu in the workout log."
                else "Your level comes from bench, incline bench, squat, deadlift or RDL, pulldown or row, and overhead press. Log one to get it.", color = Muted, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuietButton("Analysis", Modifier.weight(1f), icon = Ico.Person) { w.open(Section.ANALYSIS) }
                QuietButton("Standards", Modifier.weight(1f), icon = Ico.Trophy) { standards = true }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MainButton("Open Workout Log", Modifier.weight(1f), onClick = go.log)
                if (RestTimer.tucked) QuietButton(mmss(RestTimer.left), Modifier.semantics { contentDescription = "Show the rest timer" }, icon = Ico.Hourglass) { RestTimer.reveal() }
                else if (!resting) QuietButton("Rest", icon = Ico.Hourglass) { if (RestTimer.recent) RestTimer.resume() else RestTimer.start(t.restSec, "") }
            }
        }
        DashCard.STEPS -> {
        val hit = d.steps >= t.steps
        val streak = if (d.stepStreak == 0) "No streak" else "${d.stepStreak}-day streak"
        StatCard("Steps", "%,d / %,d".format(d.steps, t.steps), if (hit) "$streak, goal hit today" else "$streak, today in progress",
            Teal, 4f * d.steps / t.steps, Glyph.Bolt, stepsFlag(d, t, minute), { tops[1] = it }, foldOf(1)) {
            WeekDots(d.stepDays.takeLast(7), t.steps)
            if (!hit) Fact("Left today", "%,d".format(t.steps - d.steps) + ", about ${duration(((t.steps - d.steps) / 100).coerceAtLeast(1))} of walking")
            Fact("7-day average", d.avgSteps?.let { "%,d".format(it) } ?: "No data")
            Fact("Current streak", days(d.stepStreak) + if (d.stepStreak == 0) "" else if (hit) ", through today" else ", through yesterday")
            Fact("Best streak, last 30 days", days(d.bestStepStreak))
            if (sync.live) {
                Rule()
                d.stepSources.forEach { Fact(it.app, "%,d until ${clock(it.until)}".format(it.steps), if (it.app == d.stepsFrom) Teal else Ink) }
                stepsNote(d)?.let { note ->
                    Text(note, color = if (d.stepsAllowed) Muted else Orange, fontSize = 13.sp)
                    if (!d.stepsAllowed || d.stepsFrom != null) QuietButton(if (d.stepsAllowed) "Open Health Connect" else "Open Settings", Modifier.fillMaxWidth(), icon = Ico.Link) {
                        if (d.stepsAllowed) openHealthConnect(context) else go.settings(SettingsPage.HEALTH)
                    }
                }
            }
            if (cardio) Activities(d.activities, today)
        }
        }
        DashCard.SLEEP -> StatCard("Sleep", (if (d.sleepMin > 0) hm(d.sleepMin) else "No sleep recorded") + (d.sleepScore?.let { " • Score $it" } ?: ""),
            if (d.sleepStreak == 0) "No streak" else "${d.sleepStreak}-day streak",
            Violet, 4f * d.sleepMin / t.sleepMin, Glyph.Eye, sleepFlag(d, t), { tops[2] = it }, foldOf(2)) {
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
                }, if (late != null && late > 30) Orange else Ink)
                Fact("Average wake time", d.wake?.let { clock(it) } ?: "No data")
            }
            recoveryFacts(d).forEach { (name, value) -> if (name != STAGES) Fact(name, value) }
            d.night?.let { SleepStages(it) }
            d.heart?.let { h ->
                if (h.low != null && h.high != null) Fact("Heart rate today", "${h.low} to ${h.high} bpm")
            }
            MainButton("Sleep Details", Modifier.fillMaxWidth()) { w.open(Section.SLEEP) }
        }
        DashCard.NUTRITION -> {
        val ratio = d.kcal / t.kcal.toFloat()
        val room = t.kcal - d.kcal
        StatCard("Nutrition", "%,d / %,d kcal".format(d.kcal, t.kcal), if (d.logStreak == 0) "No logging streak" else "${d.logStreak}-day logging streak",
            Gold, 4f * ratio, Glyph.Flame, nutritionFlag(d, t, minute), { tops[3] = it }, foldOf(3)) {
            val iso = LocalDate.now().toString()
            val pending by remember(iso) { database(context).food().draftCount(iso) }.collectAsState(0)
            GaugeWindow("Protein window", proteinGauge(d.protein, t.protein, d.kcal, t.kcal), Gold, goal = GoalProgress(d.protein, t.protein))
            MacroSection(d.protein.toDouble(), d.carbs.toDouble(), d.fat.toDouble(), t, wide = true)
            Fact(if (room >= 0) "Calories left" else "Over by", "%,d kcal".format(kotlin.math.abs(room)), if (room >= 0) Ink else Gold)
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
            QuietButton("Nutrition Details", Modifier.fillMaxWidth()) { w.open(Section.NUTRITION) }
            MainButton("Open Food Diary", Modifier.fillMaxWidth(), onClick = go.food)
        }
        }
        DashCard.WEIGHT -> {
        val fatLine = b.fat?.let {
            val old = daysBetween(it.date, today) > 14
            "%.1f%% body fat".format(it.value) + if (b.rawFat?.source == DEXA) " (DEXA)" else if (old) " (${dayTitle(it.date)})" else " (estimate)"
        }
        StatCard("Weight", b.weight?.let { "%.1f lbs".format(it.value) + (t.goalWeight?.let { g -> " / ${fmt(g)} lbs" } ?: "") } ?: "No weigh-ins yet",
            fatLine ?: if (bodySync?.fatAllowed == false) "Body fat isn't allowed yet" else if (bodySync?.weight != null) "No body fat synced" else "No body fat yet", Blue, 4f * b.progress, Glyph.Scale, weightFlag(b, t.goalWeight), { tops[4] = it }, foldOf(4), go.body) {
            WeightWindow(remember(b) { weightRange(b.weights, today) }, b.change, goalPace(b.average ?: b.weight?.value, b.change, t.goalWeight))
            Fact("7-day average", b.average?.let { "%.1f lbs".format(it) } ?: "No data")
            if (b.weight != null && t.goalWeight != null) Fact("To goal", signed(t.goalWeight - b.weight.value, "lbs"))
            t.goalFat?.let { Fact("Body fat goal", "${fmt(it)}%") }
            me.anchor?.let { Fact("DEXA anchor", "%.1f%%, ${scanAge(it, today)}".format(it.fat)) }
            bodySync?.let { BodySyncLines(it, today) }
            calibrationNote(b.rawFat, t)?.let { Text("$it, your own calibration", color = Muted, fontSize = 13.sp) }
            MainButton(if (b.weight == null) "Log Weight" else "Open Weight & Body", Modifier.fillMaxWidth(), onClick = go.body)
        }
        }
        else -> ExtraCard(card, extra, d, t, w, { tops[card.id] = it }, foldOf(card.id))
        }
        }

        if (!barred) {
            // The other looks have these on their bar
            SectionBar("More")
            NavCard(Ico.Trend, "Progress", "Trends & Body Composition") { w.open(Section.OVERVIEW) }
            NavCard(Ico.Heart, "Health", "Recovery, Sleep & Vitals") { w.open(Section.RECOVERY) }
            AppLaunchers()
        }
    }
    }
    }
    if (quick) QuickActionsPanel(w) { quick = false }
    if (standards) StandardsPanel(dao, sets, s, me) { standards = false }
    if (bedtime) Panel("Bedtime", { bedtime = false }) { BedtimeSettings(t, changed) }
}

/** Walks, runs and workouts other apps recorded, newest first. */
@Composable
private fun Activities(all: List<Activity>, today: LocalDate) {
    Rule()
    Text("Recent activities", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    if (all.isEmpty()) Text("Nothing in the last 14 days. Allow activities under Health Connect in Settings if you haven't yet.", color = Muted, fontSize = 13.sp)
    all.take(5).forEach { a ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 3.dp, height = 30.dp).background(Teal, CircleShape))
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(a.name, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    QuietButton("Health Connect", Modifier.fillMaxWidth(), icon = Ico.Launch) { openHealthConnect(context) }
}

fun days(n: Int) = if (n == 1) "1 day" else "$n days"

/** Everything the coach needs, for its card and its page alike. */
class CoachDesk(val insights: Map<Mode, Insight>, val hasKey: Boolean, private val d: Day, private val t: Targets, private val sets: List<SetEntry>, private val body: List<BodyEntry>, private val me: Me, private val log: CoachLog,
    private val live: Boolean, val analyze: (Mode) -> String?, val changed: () -> Unit, val openSettings: () -> Unit) {
    val targets get() = t
    fun facts(mode: Mode, today: LocalDate) = if (mode == Mode.Today || mode == Mode.Food) todayFacts(d, t) else trainingFacts(sets, t.gym, today)
    /** The question with the current data, for any AI chat. */
    fun prompt(question: String, withBody: Boolean): String {
        val today = LocalDate.now()
        val now = java.time.LocalTime.now().let { it.hour * 60 + it.minute }
        return chatPrompt(question, d, t, sets, if (withBody) BodyStats(body, t, today) else null, today, live, now, me.takeIf { withBody }, strength(sets, t.bw, today, me.mapping, me.female), log)
    }
}

/** What the coach has said about today or the week, and how to ask it again. `problem` is why the last try didn't start. */
@Composable
private fun ColumnScope.CoachAnswer(desk: CoachDesk, mode: Mode, problem: String?) {
    val today = LocalDate.now()
    val busy = CoachJob.running != null
    val insight = desk.insights[mode]
    val error = problem ?: CoachJob.error?.takeIf { it.first == mode }?.second
    var copying by remember { mutableStateOf(false) }
    error?.let { Text(it, color = Orange, fontSize = 14.sp) }
    CoachJob.running?.let { Text("Reading your ${when (it) { Mode.Today -> "day"; Mode.Week -> "week"; Mode.Workout -> "workouts"; Mode.Food -> "food" }}. You can leave this screen, and it keeps going.", color = Muted, fontSize = 14.sp) }
    if (insight != null) {
        Text(if (insight.date == today.toString()) "From " + (if (insight.at == 0L) "today" else clock(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(insight.at), java.time.ZoneId.systemDefault()).let { it.hour * 60 + it.minute }))
            else "From ${runCatching { dayTitle(LocalDate.parse(insight.date)).replace("Yesterday", "yesterday") }.getOrDefault(insight.date)}", color = Muted, fontSize = 13.sp)
        insight.head?.let { Text(it, color = Ink, fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold) }
        insight.call?.let { c ->
            val tone = when (c.call) { INCREASE -> Teal; DECREASE -> Orange; else -> Green }
            Column(Modifier.fillMaxWidth().clip(SmallShape).background(tone.copy(alpha = 0.12f)).border(1.dp, tone.copy(alpha = 0.5f), SmallShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Calorie Call", color = Muted, fontSize = 13.sp)
                Text(c.call + if (c.delta.isEmpty()) "" else " ${c.delta}", color = tone, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(c.why, color = Ink, fontSize = 14.sp, lineHeight = 20.sp)
                if (c.note.isNotEmpty()) Text(c.note, color = Gold, fontSize = 13.sp)
            }
        }
        insight.plain?.let { Text(it, color = Ink, fontSize = 15.sp, lineHeight = 22.sp) }
        Bullets("On track", insight.good, Ico.Check, Green)
        if (mode == Mode.Today) Bullets("Next wins", insight.fixes, Ico.Star, Teal) else Bullets("Adjust", insight.fixes, Ico.Alert, Orange)
        Bullets(if (mode == Mode.Food) "What to eat next" else "Next workout", insight.next, if (mode == Mode.Food) Ico.Fork else Ico.Dumbbell, Teal)
        remember(insight, desk.targets) { (listOfNotNull(insight.call?.goalChange(desk.targets)) + insight.changes(desk.targets)).distinctBy { it.goal } }.let { if (it.isNotEmpty() && insight.date >= "${today.minusDays(7)}") ChangeCard(it, desk.targets, desk.changed) }
        if (!insight.live) Text("Steps, sleep and food were mock data.", color = Muted, fontSize = 13.sp)
    } else if (!busy) Text(if (desk.hasKey) when (mode) { Mode.Today -> "Tap Analyze for what you can still hit today."; Mode.Week -> "Tap Analyze for your trends and what to adjust next week."
            Mode.Workout -> "Tap Analyze for what's moving, what's stuck, and your next workout with weights and reps."; Mode.Food -> "Tap Analyze for what works in your diary, what to change, and what to eat next." }
        else "Set up a free AI in Settings, and the coach, meals and food estimates all use it. Copy Prompt works without one.", color = Muted, fontSize = 14.sp)
    Text(desk.facts(mode, today), color = Muted, fontSize = 13.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!desk.hasKey) MainButton("Set Up AI", Modifier.weight(1f), onClick = desk.openSettings)
        QuietButton("Copy Prompt", Modifier.weight(1f), icon = Ico.Copy) { copying = true }
    }
    if (copying) CopyPromptPanel(usualQuestion(mode), desk::prompt) { copying = false }
}

/**
 * One line until it's opened: an Analyze button and a chevron. On the dashboard it's about the day and the week as a whole. In Workouts and Food it's the one that belongs there, with its answer kept
 * open once there is one from today. `whole` opens the coach's own page.
 */
@Composable
fun CoachCard(desk: CoachDesk, modes: List<Mode> = Mode.entries, whole: ((Mode) -> Unit)? = null, start: Boolean = false) {
    val busy = CoachJob.running != null
    val title = if (modes.size == 1) modes[0].title else "AI Coach"
    val short = if (modes.size == 1) title else "coach"
    var open by rememberSaveable { mutableStateOf(start || modes.size == 1 && desk.insights[modes[0]]?.date == "${LocalDate.now()}") }
    var mode by rememberSaveable { mutableStateOf(modes[0]) }
    var problem by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().card(open && modes.size > 1)) {
        Row(Modifier.fillMaxWidth().clip(CardShape).clickable(onClickLabel = if (open) "Collapse" else "Expand") { open = !open }.heightIn(min = 58.dp).padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            OnLight {
                Text(if (busy) "Analyzing…" else "Analyze", Modifier.clip(ButtonShape).background(smooth(if (busy) Track else buttonFill(Accent))).clickable(enabled = !busy) {
                    open = true
                    problem = null
                    if (desk.hasKey) problem = desk.analyze(mode)
                }.padding(horizontal = 13.dp, vertical = 8.dp), color = if (busy) Muted else textOnButton(buttonFill(Accent)), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.rotate(smooth(if (open) 180f else 0f))) { Icon24(Ico.Down, if (open) "Collapse $short" else "Expand $short", Muted, 22.dp) }
        }
        Unfold(open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Rule()
                if (modes.size > 1) Segments(modes.map { it.label }, modes.indexOf(mode), compact = true) { mode = modes[it]; problem = null }
                CoachAnswer(desk, mode, problem)
                if (whole != null) MoreRow("Open Full Page" to { whole(mode) })
            }
        }
    }
}

/** The coach's own page, behind its card on the dashboard and behind its notifications. */
@Composable
fun CoachScreen(desk: CoachDesk, mode: Mode, pick: (Mode) -> Unit, back: () -> Unit) {
    val busy = CoachJob.running != null
    var problem by remember(mode) { mutableStateOf<String?>(null) }
    Page({
        TopBar(if (mode.general) "AI Coach" else mode.title, back, "Back to dashboard")
        // Workouts and food have their own analysis on their own pages. This one only shows them when a notification leads here.
        val general = Mode.entries.filter { it.general }
        if (mode.general) Segments(general.map { it.label }, general.indexOf(mode), Modifier.padding(bottom = 10.dp), compact = true) { pick(general[it]) }
    }, Tab.HOME, keyboard = false) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (desk.hasKey) MainButton(if (busy) "Analyzing…" else when (mode) { Mode.Today -> "Analyze Today"; Mode.Week -> "Analyze the Week"; Mode.Workout -> "Analyze My Workouts"; Mode.Food -> "Analyze My Food" }, Modifier.fillMaxWidth(), enabled = !busy) { problem = desk.analyze(mode) }
            Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { CoachAnswer(desk, mode, problem) }
        }
    }
}

@Composable
private fun Bullets(title: String, lines: List<String>, icon: Ico, color: Color) {
    if (lines.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        lines.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(top = 2.dp)) { Icon24(icon, null, color, 17.dp) }
                Text(line, Modifier.weight(1f), color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
            }
        }
    }
}

/** Packs a question and the current data into text for any AI chat. */
@Composable
private fun CopyPromptPanel(usual: String, prompt: (String, Boolean) -> String, close: () -> Unit) {
    val context = LocalContext.current
    var question by rememberSaveable { mutableStateOf(usual) }
    var withBody by rememberSaveable { mutableStateOf(true) }
    Panel("Ask any AI", close, listOf("Cancel" to close, "Copy" to {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("FitDash prompt", prompt(question.trim(), withBody)))
        // Android 13 and later show their own confirmation
        if (android.os.Build.VERSION.SDK_INT < 33) toast(context, "Copied. Paste it into any AI chat.")
        close()
    })) {
        Entry(question, { question = it }, "Your question (optional)", singleLine = false)
        CheckRow("Include weight and body fat", withBody) { withBody = it }
        Text("Copies your question with everything the coach sees: the foods and drinks of today and the last 7 days, your workouts with effort and notes, your routine, walks, sleep, how you feel and your goals. It works without an API key, and nothing is sent until you paste it somewhere.",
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
                Box(if (v >= goal) dot.background(fillOf(Teal), CircleShape) else dot.border(2.dp, if (now) Gold else Track, CircleShape))
                Text(if (now) "Now" else day.dayOfWeek.name.take(1), color = if (now) Ink else Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

/** On the dashboard after a sync that didn't work. The app goes on as usual, with the numbers from before. */
@Composable
private fun SyncBanner(sync: Sync) {
    val why = sync.trouble ?: return
    Row(Modifier.fillMaxWidth().card().clickable(enabled = !sync.busy, onClickLabel = "Sync again", onClick = sync.now).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon24(Ico.Alert, null, Orange, 20.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Sync failed", color = Orange, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(why + if (sync.at > 0) " These are the last numbers that came through." else "", color = Muted, fontSize = 13.sp)
        }
        Text(if (sync.busy) "Trying…" else "Try Again", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** One small tile. `share` is how much of the goal is reached, where 1 is all of it. */
private class Glance(val title: String, val value: String, val share: Float, val color: Color, val glyph: Glyph, val flag: Flag?)

/** Everything on this page in one row, at the very top. A tap goes down to the card with the rest. */
@Composable
private fun AtAGlance(all: List<Glance>, open: (Int) -> Unit) {
    // Large text needs more room than a fifth of the screen
    val across = if (LocalDensity.current.fontScale > 1.15f) 3 else if (all.size > 5) (all.size + 1) / 2 else all.size
    Column(Modifier.fillMaxWidth().card().padding(horizontal = 4.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        all.withIndex().chunked(across).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { (i, g) ->
                    val color = g.flag?.takeUnless { it.calm }?.let { levelColor(it.level, g.color) }
                    Column(Modifier.weight(1f).clip(SmallShape).clickable(onClickLabel = "Go to ${g.title}", role = Role.Button) { open(i) }.padding(horizontal = 2.dp, vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        SmallRing(g.share, color ?: g.color, g.glyph)
                        Text(g.value, Modifier.padding(top = 6.dp), color = color ?: Ink, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(g.title, color = Muted, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** The numbers of the cards that are folded, from how they're saved: "1,3". */
fun foldedCards(saved: String?): Set<Int> = saved.orEmpty().split(",").mapNotNull { it.trim().toIntOrNull() }.filter { DashCard.of(it) != null }.toSet()

private const val FOLD_MS = 220

/** Whether a card is open, and what turns that around. */
class Fold(val open: Boolean, val flip: () -> Unit)

/** At the end of the signature look's dashboard: a flat row that opens a whole tab. */
@Composable
fun NavCard(icon: Ico, title: String, about: String, open: () -> Unit) = Row(
    Modifier.fillMaxWidth().card().clickable(onClickLabel = "Open $title", role = Role.Button, onClick = open).heightIn(min = 68.dp).padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    Icon24(icon, null, Ink)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Text(about, color = Muted, fontSize = 13.sp)
    }
    Icon24(Ico.Right, null, Muted, 20.dp)
}

/**
 * A card of the dashboard. With a `fold`, a tap on its top part, down to the ring, folds it up or opens it. Everything below only reacts to its own
 * buttons. Without one it's always open. `placed` is told how far down the page it starts. `way` says what the ring stands for when the lines above don't.
 */
@Composable
fun StatCard(
    title: String, line1: String, line2: String, accent: Color, progress: Float, glyph: Glyph, flag: Flag?,
    placed: (Int) -> Unit, fold: Fold? = null, onDoubleTap: (() -> Unit)? = null, always: @Composable () -> Unit = {}, info: (() -> Unit)? = null, chip: Boolean = false, segments: Int = 4, way: String? = null,
    detail: @Composable ColumnScope.() -> Unit
) {
    // Twice on the card itself opens the page behind it, in the signature look
    val twice = onDoubleTap?.takeIf { Look.now.signature }
    val open = fold?.open ?: true
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(FOLD_MS), label = "chevron")
    // The top part folds right away. A second tap just after it is a double tap, which takes the fold back and opens the page.
    val tapped = remember { longArrayOf(-1_000L) }
    fun tapTop() {
        val now = android.os.SystemClock.uptimeMillis()
        val again = twice != null && now - tapped[0] < 300
        tapped[0] = if (again) -1_000L else now
        fold?.flip?.invoke()
        if (again) twice?.invoke()
    }
    Column(Modifier.onGloballyPositioned { placed(it.positionInParent().y.roundToInt()) }.fillMaxWidth().card()
        .then(if (twice != null) Modifier.pointerInput(Unit) { detectTapGestures(onDoubleTap = { twice() }) } else Modifier).padding(vertical = if (Look.now.signature) 8.dp else 17.dp)) {
        val side = 18.dp
        val color = if (flag == null) accent else levelColor(flag.level, accent)
        // The part that can be tapped reaches to the card's edges
        Row(Modifier.then(if (fold != null) Modifier.clip(CardShape).clickable(onClickLabel = if (open) "Collapse" else "Expand", role = Role.Button) { tapTop() } else Modifier)
            .padding(horizontal = side, vertical = if (Look.now.signature) 12.dp else 0.dp).heightIn(min = if (Look.now.signature) 96.dp else 60.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (fold == null) CardTitle(title, accent)
                else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CardTitle(title, accent)
                    Box(Modifier.rotate(turn)) { Icon24(Ico.Down, if (open) "Collapse $title" else "Expand $title", Muted, 20.dp) }
                }
                if (flag != null) Callout(flag)
                Lead(line1)
                if (!chip) Text(line2, color = Muted, fontSize = 14.sp)
                else Row(Modifier.padding(top = 3.dp).clip(SmallShape).background(accent.copy(alpha = 0.14f)).then(if (info != null) Modifier.clickable(onClickLabel = "Strength Standards", onClick = info) else Modifier).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(line2, color = Ink, fontSize = 14.sp)
                    if (info != null) Icon24(Ico.Info, "Strength Standards", accent, 17.dp)
                }
                if (way != null) Text(way, color = Muted, fontSize = 13.sp)
            }
            // The title keeps the card's own color, and the ring carries the warning
            SegmentedRing(progress, color, glyph, title, mark = flag?.mark, segments = segments, words = way)
        }
        if (Look.now.template == AppTemplate.SWISS) Box(Modifier.padding(start = side, end = side, top = 14.dp).fillMaxWidth().height(6.dp).background(Track)) {
            Box(Modifier.fillMaxWidth((progress / segments).coerceIn(0f, 1f)).fillMaxHeight().background(fillOf(color)))
        }
        Column(Modifier.padding(horizontal = side)) { always() }
        AnimatedVisibility(open, enter = expandVertically(tween(FOLD_MS, easing = FastOutSlowInEasing), Alignment.Top) + fadeIn(tween(FOLD_MS)), exit = shrinkVertically(tween(FOLD_MS, easing = FastOutSlowInEasing), Alignment.Top) + fadeOut(tween(FOLD_MS / 2))) {
            Column(Modifier.padding(start = side, end = side, top = if (Look.now.signature) 6.dp else 16.dp, bottom = if (Look.now.signature) 12.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = detail)
        }
    }
}

@Composable
private fun CardTitle(title: String, accent: Color) = when (Look.now.template) {
    AppTemplate.GTA6 -> Text(title, color = accent, fontSize = 21.sp, fontWeight = FontWeight.Medium)
    AppTemplate.LIQUID_GLASS -> Text(title, color = accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    AppTemplate.SWISS -> Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    AppTemplate.WARM_PAPER -> Text(title, color = accent, fontSize = 19.sp, fontFamily = TitleFont, fontWeight = FontWeight.SemiBold)
    AppTemplate.MATERIAL_YOU -> Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
}

private val leading = Regex("""^\d[\d,.]*(?:h \d+m|h|m| min| lbs|/\d+)?(?= |$)""")

/** The number a line starts with, and the rest. Nothing for a line that starts with a word. */
fun leadOf(line: String): Pair<String, String>? = leading.find(line)?.value?.let { it to line.removePrefix(it) }

/** A card's main line. Outside the signature look, the number in it is what you see first. */
@Composable
private fun Lead(line: String) {
    val parts = if (Look.now.signature) null else leadOf(line)
    if (parts == null) { Text(line, color = Ink, fontSize = if (Look.now.signature) 16.sp else 17.sp, fontWeight = if (Look.now.signature) null else FontWeight.Medium); return }
    val big = if (Look.now.template == AppTemplate.SWISS) 36.sp else 27.sp
    Text(buildAnnotatedString {
        withStyle(SpanStyle(fontSize = big, fontWeight = FontWeight.Bold, letterSpacing = if (Look.now.template == AppTemplate.SWISS) (-1.2).sp else (-0.4).sp)) { append(parts.first) }
        withStyle(SpanStyle(color = Muted, fontSize = 15.sp)) { append(parts.second) }
    }, color = Ink, lineHeight = big * 1.15f)
}
