package com.example.fitdash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** What Health Connect had for each of the last 30 days. Food is calories and protein from other apps. */
data class Month(val steps: Map<LocalDate, Int> = emptyMap(), val sleep: Map<LocalDate, Int> = emptyMap(), val food: Map<LocalDate, Pair<Int, Int>> = emptyMap())

/** The same from the sample data, which only goes back a week. */
fun Day.asMonth(today: LocalDate): Month {
    fun days(values: List<Int>) = values.reversed().mapIndexed { ago, x -> today.minusDays(ago.toLong()) to x }.toMap()
    val protein = days(proteinDays)
    return Month(days(stepDays), days(sleepDays), days(kcalDays).mapValues { (d, k) -> k to (protein[d] ?: 0) })
}

/** The food diary comes before Health Connect on every date it has something for. */
fun foodByDay(diary: List<DayFood>, month: Month): Map<LocalDate, Pair<Int, Int>> =
    month.food + diary.filter { it.items > 0 }.associate { LocalDate.parse(it.date) to (it.kcal.roundToInt() to it.protein.roundToInt()) }

/** One value over some days, against as many days before them. Days without data are left out of the averages, and null in `bars`. */
data class Stretch(val now: Double?, val before: Double?, val hit: Int, val of: Int, val bars: List<Double?>) {
    val change get() = if (now != null && before != null) now - before else null
}

/** `end` is the last day to count. `good` says whether a day met its goal. */
fun stretch(values: Map<LocalDate, Int>, end: LocalDate, days: Int, good: (Int) -> Boolean): Stretch {
    fun over(from: Int) = (days - 1 downTo 0).map { values[end.minusDays(it.toLong() + from)]?.takeIf { x -> x > 0 } }
    val now = over(0)
    val old = over(days).filterNotNull()
    // A few stray days say little about a whole stretch
    return Stretch(now.filterNotNull().takeIf { it.isNotEmpty() }?.average(), old.takeIf { it.size * 2 >= days }?.average(), now.count { it != null && good(it) }, now.count { it != null }, now.map { it?.toDouble() })
}

data class LiftGain(val name: String, val e1rm: Double, val gain: Double)

/** Lifts whose best estimated max in these days beat everything in the 90 days before them, biggest first. */
fun liftGains(sets: List<SetEntry>, today: LocalDate, days: Int): List<LiftGain> {
    val from = today.minusDays(days - 1L).toString()
    val since = today.minusDays(days + 89L).toString()
    return sets.filter { it.done && it.weight > 0 && it.reps > 0 && it.date >= since && it.date <= "$today" }.groupBy { it.exercise }.mapNotNull { (name, all) ->
        val (fresh, old) = all.partition { it.date >= from }
        val best = fresh.maxOfOrNull { it.e1rm } ?: return@mapNotNull null
        val before = old.maxOfOrNull { it.e1rm } ?: return@mapNotNull null
        if (best - before >= 0.5) LiftGain(name, best, best - before) else null
    }.sortedByDescending { it.gain }
}

/** "Best: steps, 7 of 7 days. Most room: sleep, 2 of 7 days." Null until at least two things have days to go by. */
fun highsAndLows(rates: List<Pair<String, Stretch>>): String? {
    val known = rates.filter { it.second.of >= 3 }.sortedByDescending { it.second.hit / it.second.of.toDouble() }
    if (known.size < 2) return null
    fun say(x: Pair<String, Stretch>) = "${x.first}, ${x.second.hit} of ${x.second.of} days"
    val top = known.first(); val low = known.last()
    if (top.second.hit == top.second.of && low.second.hit == low.second.of) return "Every goal hit on every day with data."
    return "Best: ${say(top)}. Most room: ${say(low)}."
}

/** How the last week or month went, against the one before. */
@Composable
fun ProgressScreen(dao: SetDao, sets: List<SetEntry>, raw: List<BodyEntry>, body: List<BodyEntry>, diary: List<DayFood>, t: Targets, day: Day, live: Boolean, syncedAt: Long, w: World, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    val yesterday = today.minusDays(1)
    var span by rememberSaveable { mutableIntStateOf(0) }
    val days = if (span == 0) 7 else 30
    val month = remember(live, syncedAt, day, Health.month) { if (live) Health.month else day.asMonth(today) }
    val food = remember(diary, month) { foodByDay(diary, month) }
    // Today isn't over, so what adds up during the day is counted until yesterday. Last night is.
    val kcal = remember(food, days, t) { stretch(food.mapValues { it.value.first }, yesterday, days) { abs(it - t.kcal) <= t.kcal * 0.1 } }
    val protein = remember(food, days, t) { stretch(food.mapValues { it.value.second }, yesterday, days) { it >= t.protein } }
    val steps = remember(month, days, t) { stretch(month.steps, yesterday, days) { it >= t.steps } }
    val sleep = remember(month, days, t) { stretch(month.sleep, today, days) { it >= t.sleepMin } }
    val done = remember(sets) { sets.filter { it.done } }
    val volumes = remember(done) { done.groupBy { LocalDate.parse(it.date) }.mapValues { (_, l) -> volume(l).roundToInt().coerceAtLeast(1) } }
    val training = remember(volumes, days) { stretch(volumes, today, days) { true } }
    val trained = remember(volumes, days) { (0 until days).count { today.minusDays(it.toLong()) in volumes } to (days until days * 2).count { today.minusDays(it.toLong()) in volumes } }
    val gains = remember(sets, days) { liftGains(sets, today, days) }
    val stats = remember(body, t, today) { BodyStats(body, t, today) }
    var weighing by remember { mutableStateOf(false) }
    val before = if (span == 0) "the week before" else "the month before"

    Page({
        TopBar("Progress", back, "Back to dashboard", root = true)
        SectionTabs(Section.OVERVIEW, w.open)
    }, Tab.PROGRESS, keyboard = false) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Segments(listOf("7 days", "30 days"), span, compact = true) { span = it }
            highsAndLows(listOf("calories" to kcal, "protein" to protein, "steps" to steps, "sleep" to sleep))?.let {
                Column(Modifier.fillMaxWidth().card().padding(16.dp)) { Text(it, color = Ink, fontSize = 15.sp, lineHeight = 21.sp) }
            }
            TrendCard("Training", Pink, if (trained.first == 0) null else "${trained.first}", if (trained.first == 1) "workout" else "workouts",
                if (trained.second == 0) null else compare((trained.first - trained.second).toDouble(), "%.0f", before), good = trained.first >= trained.second, empty = "No workouts in these days") {
                Bars(training.bars, Pink, null, "Weight lifted each day")
                Caption("%,.0f lbs lifted in all".format(training.bars.filterNotNull().sum()))
                if (gains.isNotEmpty()) {
                    Rule()
                    gains.take(3).forEach { g -> Fact(g.name, "+${fmt(tenth(g.gain))} lbs, now ${fmt(tenth(g.e1rm))}", Green) }
                    Caption("Best estimated one-rep max, against the 90 days before")
                    if (gains.size > 3) Caption("And ${gains.size - 3} more")
                } else Caption("No new bests in these days")
                QuietButton("Strength & Records", Modifier.fillMaxWidth(), icon = Ico.Trophy) { w.open(Section.STRENGTH) }
            }
            TrendCard("Calories", Gold, kcal.now?.let { "%,.0f".format(it) }, "kcal a day", kcal.change?.let { compare(it, "%,.0f", before) }, good = null, empty = "No food logged in these days") {
                Bars(kcal.bars, Gold, t.kcal.toDouble(), "Calories each day")
                Caption("Within 10%% of your %,d kcal on ${kcal.hit} of ${kcal.of} days".format(t.kcal))
            }
            TrendCard("Protein", Pink, protein.now?.let { "%.0f g".format(it) }, "a day", protein.change?.let { compare(it, "%.0f g", before) }, good = (protein.change ?: 0.0) >= 0, empty = "No food logged in these days") {
                Bars(protein.bars, Pink, t.protein.toDouble(), "Protein each day")
                Caption("${t.protein} g or more on ${protein.hit} of ${protein.of} days")
            }
            TrendCard("Weight", Blue, stats.average?.let { "%.1f lbs".format(it) } ?: stats.weight?.let { "%.1f lbs".format(it.value) }, if (stats.average != null) "average this week" else "last weigh-in",
                (if (span == 0) stats.weekChange else stats.change)?.let { compare(it, "%.1f lbs", if (span == 0) "last week" else "four weeks ago") },
                good = (if (span == 0) stats.weekChange else stats.change)?.let { c -> t.goalWeight?.let { g -> stats.average?.let { (g - it) * c >= 0 } } }, empty = "No weigh-ins yet") {
                val points = stats.weights.filter { it.date > today.minusDays(30) && it.date <= today }
                if (points.size > 1) Spark(points, Blue, t.goalWeight, today)
                t.goalWeight?.let { g -> stats.average?.let { Caption("${signed(g - it, "lbs")} to your ${fmt(g)} lbs goal") } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MainButton("Log Weight", Modifier.weight(1f)) { weighing = true }
                QuietButton("Body Details", Modifier.weight(1f)) { w.open(Section.BODY) }
            }
            TrendCard("Steps", Teal, steps.now?.let { "%,.0f".format(it) }, "a day", steps.change?.let { compare(it, "%,.0f", before) }, good = (steps.change ?: 0.0) >= 0, empty = "No steps in these days") {
                Bars(steps.bars, Teal, t.steps.toDouble(), "Steps each day")
                Caption("%,d or more on ${steps.hit} of ${steps.of} days".format(t.steps))
            }
            TrendCard("Sleep", Violet, sleep.now?.let { hm(it.roundToInt()) }, "a night", sleep.change?.let { compare(it, "%.0f min", before) }, good = (sleep.change ?: 0.0) >= 0, empty = "No sleep recorded in these days") {
                Bars(sleep.bars, Violet, t.sleepMin.toDouble(), "Sleep each night")
                Caption("${hm(t.sleepMin)} or more on ${sleep.hit} of ${sleep.of} nights")
            }
            if (!live) Caption("Steps, sleep and calories are sample data until you connect Health Connect.")
        }
    }
    if (weighing) LogBodyPanel(raw, { weighing = false }) { scope.launch { dao.saveBody(listOf(it)) } }
}

/** The level, how each lift has gone up, and the latest records. */
@Composable
fun StrengthSection(w: World) {
    val today = LocalDate.now()
    val s = remember(w.sets, w.t, w.me) { strength(w.sets, w.t.bw, today, w.me.mapping, w.me.female) }
    var standards by remember { mutableStateOf(false) }
    Group {
        CardHead("Strength Level", Pink)
        Text(if (s.ranked) "${s.rank}, level ${s.level} of $topTier" else "No level yet", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        if (s.ranked) { Bar(s.within, Pink); s.way?.let { Caption(it) } } else Caption("It comes from bench, incline bench, squat, deadlift or RDL, pulldown or row, and overhead press.")
        s.lifts.forEach { l -> Fact(l.core.label, "${tiers[l.level.coerceIn(0, topTier)]}, 1RM about ${fmt(tenth(l.raw))} lbs") }
        QuietButton("Strength Standards", Modifier.fillMaxWidth(), icon = Ico.Trophy) { standards = true }
    }
    // The lifts done most lately come first
    val lifts = remember(w.sets) { val from = "${today.minusDays(120)}"; w.sets.filter { it.done && !it.warmup && it.weight > 0 && it.reps > 0 }.groupBy { it.exercise }.filterValues { l -> l.map { it.date }.distinct().size > 1 }.toList().sortedByDescending { (_, l) -> l.count { it.date >= from } }.take(8) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    Group {
        CardHead("Progression", Violet)
        if (lifts.isEmpty()) Caption("Once an exercise has two days in the log, its line starts here.")
        else {
            val (name, l) = lifts.firstOrNull { it.first == chosen } ?: lifts.first()
            Picker(lifts.map { plainName(it.first).ifEmpty { it.first } }, lifts.indexOfFirst { it.first == name }) { chosen = lifts[it].first }
            val points = remember(l) { l.groupBy { it.date }.map { (d, x) -> Point(LocalDate.parse(d), x.maxOf { it.e1rm }) }.sortedBy { it.date } }
            val change = points.last().value - points.first().value
            Text("${signed(change, "lbs")} since ${dayTitle(points.first().date)}", color = if (change > 0) Green else Muted, fontSize = 14.sp)
            androidx.compose.runtime.key(name) { TrendChart(points, Violet, "Estimated one-rep max") { "${fmt(tenth(it))} lbs" } }
            Caption("Best estimated one-rep max of each day")
        }
    }
    val gains = remember(w.sets) { liftGains(w.sets, today, 30) }
    if (gains.isNotEmpty()) Group { CardHead("Up in 30 Days", Green); gains.take(6).forEach { g -> Fact(plainName(g.name).ifEmpty { g.name }, "+${fmt(tenth(g.gain))} lbs, now ${fmt(tenth(g.e1rm))}", Green) }; Caption("Against the 90 days before") }
    val won = remember(w.sets) { recordHistory(w.sets).sortedWith(compareByDescending<SetEntry> { it.date }.thenByDescending { it.weight }).distinctBy { it.exercise to it.date } }
    Group {
        CardHead("Latest Records", Gold)
        if (won.isEmpty()) Caption("The first day of an exercise sets the mark, so records start with the second.")
        won.take(5).forEach { x -> Fact("${plainName(x.exercise).ifEmpty { x.exercise }}, ${dayTitle(LocalDate.parse(x.date))}", "${fmt(x.weight)} lbs × ${x.reps}") }
        QuietButton("All Records", Modifier.fillMaxWidth(), icon = Ico.Trophy) { w.go(Place.RECORDS) }
    }
    if (standards) StandardsPanel(w.dao, w.sets, s, w.me) { standards = false }
}

/** "120 more than the week before", or that nothing changed. */
private fun compare(change: Double, format: String, than: String): String {
    val text = format.format(abs(change))
    return if (text.none { it in '1'..'9' }) "Same as $than" else "$text ${if (change > 0) "more" else "less"} than $than"
}

/** A big number, how it compares, and room for a chart. `good` colors the comparison, and null leaves it neutral. */
@Composable
private fun TrendCard(title: String, color: Color, value: String?, unit: String, change: String?, good: Boolean?, empty: String, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (value == null) Caption(empty)
        else {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(value, color = Ink, fontSize = 27.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold)
                Text(unit, Modifier.padding(bottom = 3.dp), color = Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (change != null) Text(change, color = if (good == null || change.startsWith("Same")) Muted else if (good) Green else Orange, fontSize = 13.sp)
            content()
        }
    }

@Composable
fun Caption(text: String) = Text(text, color = Muted, fontSize = 13.sp)

/** One bar a day, oldest first, with a dashed line for the goal. A day without data is a dot on the ground. */
@Composable
fun Bars(values: List<Double?>, tint: Color, goal: Double?, said: String) {
    val fill = fillOf(tint)
    val quiet = Track
    val line = Muted
    Canvas(Modifier.fillMaxWidth().height(74.dp).semantics { contentDescription = said }) {
        val top = maxOf(values.filterNotNull().maxOrNull() ?: 1.0, goal ?: 0.0) * 1.05
        val gap = if (values.size > 10) 2.5.dp.toPx() else 7.dp.toPx()
        val wide = (size.width - gap * (values.size - 1)) / values.size
        val round = CornerRadius(minOf(wide / 2, 4.dp.toPx()))
        values.forEachIndexed { i, v ->
            val x = i * (wide + gap)
            if (v == null) drawCircle(quiet, minOf(wide / 2, 2.5.dp.toPx()), Offset(x + wide / 2, size.height - 3.dp.toPx()))
            else { val h = (v / top * size.height).toFloat().coerceAtLeast(4.dp.toPx()); drawRoundRect(if (goal == null || v >= goal) fill else fill.copy(alpha = 0.55f), Offset(x, size.height - h), Size(wide, h), round) }
        }
        if (goal != null && goal > 0) { val y = size.height - (goal / top * size.height).toFloat(); drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))) }
    }
}

/** Weigh-ins over the last 30 days, with a dashed line for the goal when it's near enough to show. */
@Composable
private fun Spark(points: List<Point>, tint: Color, goal: Double?, today: LocalDate) {
    val fill = fillOf(tint)
    val quiet = Muted
    Canvas(Modifier.fillMaxWidth().height(74.dp).semantics { contentDescription = "Weight over the last 30 days" }) {
        val low = points.minOf { it.value }; val high = points.maxOf { it.value }
        val near = goal?.takeIf { it >= low - 3 && it <= high + 3 }
        val from = minOf(low, near ?: low) - 0.4; val to = maxOf(high, near ?: high) + 0.4
        val pad = 5.dp.toPx()
        fun at(p: Point) = Offset(pad + (30 - daysBetween(p.date, today)) / 30f * (size.width - 2 * pad), (size.height - pad - (p.value - from) / (to - from) * (size.height - 2 * pad)).toFloat())
        val path = Path().apply { points.forEachIndexed { i, p -> at(p).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }
        if (near != null) { val y = (size.height - pad - (near - from) / (to - from) * (size.height - 2 * pad)).toFloat(); drawLine(quiet, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))) }
        drawPath(path, fill, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(fill, 4.5.dp.toPx(), at(points.last()))
    }
}
