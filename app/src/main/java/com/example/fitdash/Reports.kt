package com.example.fitdash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** One number a day. `sum` is for things that add up over the days, such as workouts. */
class ReportMetric(val key: String, val label: String, val unit: String, val color: () -> Color, val sum: Boolean = false, val days: Map<LocalDate, Double>) {
    fun text(x: Double) = when (unit) { "min" -> hm(x.roundToInt()); "of 5" -> "${fmt(tenth(x))} of 5"; "" -> "%,.0f".format(x); else -> (if (abs(x) >= 1000) "%,.0f".format(x) else fmt(tenth(x))) + " $unit" }
}

/** Everything that can go into a report. What has no numbers isn't offered. */
fun reportMetrics(sets: List<SetEntry>, body: List<BodyEntry>, food: List<DayFood>, t: Targets, daily: List<DailyMetric>, water: List<Tracked>, caffeine: List<Tracked>, cardio: List<PastActivity>): List<ReportMetric> {
    val done = sets.filter { working(it) }.groupBy { LocalDate.parse(it.date) }
    val by = daily.groupBy { it.kind }.mapValues { (_, l) -> l.associate { LocalDate.parse(it.date) to it.value } }
    val eaten = food.filter { it.items > 0 }.associateBy { LocalDate.parse(it.date) }
    fun points(fat: Boolean) = bodyPoints(body, t, fat).associate { it.date to it.value }
    fun perDay(l: List<Tracked>) = l.groupBy { LocalDate.parse(it.date) }.mapValues { (_, x) -> x.sumOf { it.value } }
    return (listOf(ReportMetric("kcal", "Calories", "kcal", { Gold }, days = eaten.mapValues { it.value.kcal }), ReportMetric("protein", "Protein", "g", { Pink }, days = eaten.mapValues { it.value.protein }), ReportMetric("carbs", "Carbs", "g", { Teal }, days = eaten.mapValues { it.value.carbs }), ReportMetric("fat", "Fat", "g", { Violet }, days = eaten.mapValues { it.value.fat }),
        ReportMetric("workouts", "Workouts", "", { Pink }, true, done.mapValues { 1.0 }), ReportMetric("volume", "Pounds lifted", "lbs", { Pink }, true, done.mapValues { volume(it.value) }), ReportMetric("sets", "Working sets", "", { Pink }, true, done.mapValues { it.value.size.toDouble() }),
        ReportMetric("cardio", "Cardio", "min", { Teal }, true, cardio.groupBy { LocalDate.parse(it.date) }.mapValues { (_, l) -> l.sumOf { it.minutes }.toDouble() }),
        ReportMetric("weight", "Weight", "lbs", { Blue }, days = points(false)), ReportMetric("bodyfat", "Body Fat", "%", { Blue }, days = points(true)),
        ReportMetric("water", "Water", "ml", { Blue }, days = perDay(water)), ReportMetric("caffeine", "Caffeine", "mg", { Gold }, days = perDay(caffeine))) +
        listOf(Triple(TrackKind.STEPS, "Steps", ""), Triple(TrackKind.SLEEP, "Sleep", "min"), Triple(TrackKind.DEEP, "Deep Sleep", "min"), Triple(TrackKind.REM, "REM Sleep", "min"), Triple(TrackKind.HRV, "HRV", "ms"), Triple(TrackKind.RESTING, "Resting Heart Rate", "bpm"), Triple(TrackKind.VO2, "VO2 Max", ""), Triple(TrackKind.SPO2, "Blood Oxygen", "%"), Triple(TrackKind.MOOD, "Mood", "of 5"))
            .map { (k, l, u) -> ReportMetric(k, l, u, { if (u == "min") Violet else Teal }, days = by[k].orEmpty()) } + CheckIn.entries.map { ReportMetric(it.key, it.label, "of 5", { Teal }, days = by[it.key].orEmpty()) }).filter { it.days.isNotEmpty() }
}

/** `count` is how many days have a number. `value` is their average, or the total for what adds up. */
data class Span(val value: Double, val count: Int, val low: Double, val high: Double)
fun over(m: ReportMetric, from: LocalDate, to: LocalDate): Span? = m.days.filterKeys { it in from..to }.values.takeIf { it.isNotEmpty() }?.let { Span(if (m.sum) it.sum() else it.average(), it.size, it.min(), it.max()) }

/** One row a day and one column for each number. Days without one stay empty, which isn't the same as 0. */
fun reportCsv(metrics: List<ReportMetric>, from: LocalDate, to: LocalDate): String = buildString {
    append("Date," + metrics.joinToString(",") { "\"${it.label}${if (it.unit.isEmpty()) "" else " (${it.unit})"}\"" } + "\n")
    generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.forEach { d -> if (metrics.any { d in it.days }) append("$d," + metrics.joinToString(",") { m -> m.days[d]?.let { "${Math.round(it * 100) / 100.0}" }.orEmpty() } + "\n") }
}

@Composable
private fun rememberMetrics(w: World): List<ReportMetric> {
    val context = LocalContext.current
    val track = rememberTrack()
    val daily by remember { track.daily() }.collectAsState(emptyList())
    val water by remember { track.of(TrackKind.WATER) }.collectAsState(emptyList())
    val caffeine by remember { track.of(TrackKind.CAFFEINE) }.collectAsState(emptyList())
    val cardio by remember { database(context).sync().activities() }.collectAsState(emptyList())
    return remember(w.sets, w.body, w.food, daily, water, caffeine, cardio) { reportMetrics(w.sets, w.body, w.food, w.t, daily, water, caffeine, cardio) }
}

/** Looking back: the year in a few lines, and any mix of numbers over any time. */
@Composable
fun ReviewSection(w: World) {
    val today = LocalDate.now()
    val track = rememberTrack()
    val daily by remember { track.daily() }.collectAsState(emptyList())
    val context = LocalContext.current
    val cardio by remember { database(context).sync().activities() }.collectAsState(emptyList())
    // Early in the year there's little to say about it, so January looks at the one before
    val year = if (today.dayOfYear <= 31) today.year - 1 else today.year
    val facts = remember(w.sets, w.body, w.food, daily, cardio) { yearFacts(year, w.sets, w.body, w.food, w.t, daily, cardio, today) }
    Column(Modifier.fillMaxWidth().card().clickable(onClickLabel = "Open Year in Review") { w.go(Place.YEAR) }.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Your $year", Modifier.weight(1f), color = Ink, fontSize = 22.sp, fontFamily = TitleFont, fontWeight = Heavy); Icon24(Ico.Right, null, Faint, 18.dp) }
        if (facts.isEmpty()) Caption("Nothing recorded in $year yet.")
        facts.map { it.second.first() }.take(5).forEach { (a, b) -> Fact(a, b) }
        Text("Year in Review", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
    GroupTitle("Reports")
    ReportsPlace(w)
}

@Composable
fun ReportsPlace(w: World) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val all = rememberMetrics(w)
    var chosen by remember { mutableStateOf(prefs(context).getString("report_metrics", "kcal,protein,workouts,weight").orEmpty().split(",").toSet()) }
    var start by rememberSaveable { mutableLongStateOf(today.minusDays(29).toEpochDay()) }; var end by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    var picking by remember { mutableIntStateOf(0) }
    val from = LocalDate.ofEpochDay(minOf(start, end)); val to = LocalDate.ofEpochDay(maxOf(start, end))
    val length = daysBetween(from, to) + 1L
    val shown = all.filter { it.key in chosen }
    val export = rememberSaveFile("text/csv", "FitDash_Report.csv", "Report saved") { reportCsv(shown, from, to) }
    Group {
        Chips(listOf("7 days", "30 days", "90 days", "This year"), { i -> to == today && from == listOf(today.minusDays(6), today.minusDays(29), today.minusDays(89), today.withDayOfYear(1))[i] }) { i -> end = today.toEpochDay(); start = listOf(today.minusDays(6), today.minusDays(29), today.minusDays(89), today.withDayOfYear(1))[i].toEpochDay() }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { QuietButton("From ${dayTitle(from)}", Modifier.weight(1f)) { picking = 1 }; QuietButton("To ${dayTitle(to)}", Modifier.weight(1f)) { picking = 2 } }
        Text("Numbers", color = Muted, fontSize = 14.sp)
        Chips(all.map { it.label }, { all[it].key in chosen }) { i -> all[i].key.let { k -> chosen = if (k in chosen) chosen - k else chosen + k }; prefs(context).edit().putString("report_metrics", chosen.joinToString(",")).apply() }
        if (all.isEmpty()) Caption("There's nothing recorded to report on yet.")
    }
    shown.forEach { m ->
        val now = over(m, from, to); val before = over(m, from.minusDays(length), from.minusDays(1))
        Group {
            CardHead(m.label, m.color())
            if (now == null) Caption("Nothing in these days.")
            else {
                Big(m.text(now.value), if (m.sum) "in $length days" else "on average")
                if (before != null) { val change = now.value - before.value; Fact("The $length days before", m.text(before.value)); if (change == 0.0) Fact("Change", "None") else Fact("Change", (if (change >= 0) "+" else "−") + m.text(abs(change)) + if (before.value != 0.0) " (${(change / before.value * 100).roundToInt()}%)" else "") } else Caption("Nothing to compare with in the $length days before.")
                Fact("Lowest and highest day", "${m.text(now.low)} to ${m.text(now.high)}"); Fact("Days with a number", "${now.count} of $length")
                val points = m.days.filterKeys { it in from..to }.toSortedMap().map { Point(it.key, it.value) }
                if (points.size > 1) { var picked by remember(points) { mutableIntStateOf(points.lastIndex) }; points.getOrNull(picked)?.let { Fact(dayTitle(it.date), m.text(it.value)) }; LineChart(points, picked, { picked = it }, m.color(), m.label, 170.dp, showPoints = points.size <= 45, showTrend = points.size > 6, fromZero = m.sum) }
            }
        }
    }
    if (shown.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MainButton("Export CSV", Modifier.weight(1f), onClick = export)
        QuietButton("Share Summary", Modifier.weight(1f), icon = Ico.Launch) { shareText(context, "FitDash report", "${dayTitle(from)} to ${dayTitle(to)}\n" + shown.mapNotNull { m -> over(m, from, to)?.let { "${m.label}: ${m.text(it.value)}${if (m.sum) "" else " on average"}" } }.joinToString("\n")) }
    }
    if (picking > 0) CalendarPanel(emptySet(), if (picking == 1) from else to, { picking = 0 }) { d -> val x = minOf(d, today).toEpochDay(); if (picking == 1) { start = x; end = maxOf(x, to.toEpochDay()) } else { end = x; start = minOf(x, from.toEpochDay()) }; picking = 0 }
}

// ---- The year ----

/** Label and value, grouped under headings. Only what there is. */
fun yearFacts(year: Int, sets: List<SetEntry>, body: List<BodyEntry>, food: List<DayFood>, t: Targets, daily: List<DailyMetric>, cardio: List<PastActivity>, today: LocalDate): List<Pair<String, List<Pair<String, String>>>> {
    fun inYear(d: String) = d.startsWith("$year-")
    val last = minOf(today, LocalDate.of(year, 12, 31))
    val days = last.dayOfYear
    val done = sets.filter { it.done && inYear(it.date) }
    val trained = done.map { it.date }.distinct()
    val records = trophies(sets).let { won -> done.filter { it.id in won } }
    fun change(fat: Boolean) = bodyPoints(body, t, fat).filter { it.date.year == year }.takeIf { it.size > 1 }?.let { it.first().value to it.last().value }
    fun of(kind: String) = daily.filter { it.kind == kind && inYear(it.date) }.map { it.value }
    val eaten = food.filter { it.items > 0 && inYear(it.date) }
    val best = records.filter { it.weight > 0 }.groupBy { it.exercise }.mapValues { (_, l) -> l.maxOf { it.e1rm } }.maxByOrNull { it.value }
    return listOf(
        "Training" to listOfNotNull(("Workouts" to "${trained.size}").takeIf { trained.isNotEmpty() }, ("Pounds lifted" to "%,.0f".format(volume(done))).takeIf { done.isNotEmpty() }, ("Sets" to "%,d".format(done.count { working(it) })).takeIf { done.isNotEmpty() }, ("Personal records" to "${records.size}").takeIf { records.isNotEmpty() },
            best?.let { "Strongest record" to "${plainName(it.key)}, 1RM about ${fmt(tenth(it.value))} lbs" }, done.groupingBy { it.exercise }.eachCount().maxByOrNull { it.value }?.let { "Most done" to plainName(it.key) }, trained.groupingBy { it.take(7) }.eachCount().maxByOrNull { it.value }?.let { "Busiest month" to "${java.time.YearMonth.parse(it.key).month.name.lowercase().replaceFirstChar { c -> c.uppercase() }}, ${it.value} workouts" },
            cardio.filter { inYear(it.date) }.takeIf { it.isNotEmpty() }?.let { l -> "Cardio" to "${l.size} times, ${hm(l.sumOf { it.minutes })}" }),
        "Body" to listOfNotNull(change(false)?.let { (a, b) -> "Weight" to "${fmt(tenth(a))} to ${fmt(tenth(b))} lbs, ${signed(b - a, "lbs")}" }, change(true)?.let { (a, b) -> "Body fat" to "${fmt(tenth(a))} to ${fmt(tenth(b))}%" },
            t.goalWeight?.let { g -> change(false)?.let { (a, b) -> "Way to your goal weight" to "${(goalProgress(a, b, g) * 100).roundToInt()}% of this year's distance" } }),
        "Steps & Sleep" to listOfNotNull(of(TrackKind.STEPS).takeIf { it.isNotEmpty() }?.let { "Steps" to "%,.0f in all, %,.0f a day".format(it.sum(), it.average()) }, of(TrackKind.STEPS).takeIf { it.isNotEmpty() }?.let { l -> "Step goal reached" to "${l.count { it >= t.steps }} days" }, of(TrackKind.SLEEP).takeIf { it.isNotEmpty() }?.let { "Sleep" to "${hm(it.average().roundToInt())} a night" }),
        "Food" to listOfNotNull(eaten.takeIf { it.isNotEmpty() }?.let { "Days with food logged" to "${it.size} of $days" }, eaten.takeIf { it.isNotEmpty() }?.let { l -> "Average day" to l.map { it.macros }.total().times(1.0 / l.size).short() }, eaten.takeIf { it.isNotEmpty() }?.let { l -> "Protein goal reached" to "${l.count { it.protein >= t.protein }} days" }),
        "Habits" to listOfNotNull(of(TrackKind.MOOD).takeIf { it.isNotEmpty() }?.let { "Average mood" to "${fmt(tenth(it.average()))} of 5" })).filter { it.second.isNotEmpty() }
}

@Composable
fun YearPlace(w: World) {
    val context = LocalContext.current
    val today = LocalDate.now()
    var year by rememberSaveable { mutableIntStateOf(today.year) }
    val track = rememberTrack()
    val daily by remember { track.daily() }.collectAsState(emptyList())
    val cardio by remember { database(context).sync().activities() }.collectAsState(emptyList())
    val facts = remember(year, w.sets, w.body, w.food, daily, cardio) { yearFacts(year, w.sets, w.body, w.food, w.t, daily, cardio, today) }
    Row(Modifier.fillMaxWidth().barRow(), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ico.Left, "Year before") { year-- }
        Text("$year", Modifier.weight(1f), color = Ink, fontSize = 22.sp, fontFamily = TitleFont, fontWeight = Heavy, textAlign = TextAlign.Center)
        IconBtn(Ico.Right, "Year after", if (year < today.year) Ink else Faint) { if (year < today.year) year++ }
    }
    if (facts.isEmpty()) Caption("Nothing recorded in $year.")
    val colors = mapOf("Training" to Pink, "Body" to Blue, "Steps & Sleep" to Teal, "Food" to Gold, "Habits" to Violet)
    facts.forEach { (group, l) -> Group { CardHead(group, colors[group] ?: Ink); l.forEach { (a, b) -> Fact(a, b) } } }
    val months = remember(year, w.sets) { val d = w.sets.filter { it.done }.map { it.date }.toSet(); (1..12).map { m -> d.count { it.startsWith("%d-%02d-".format(year, m)) }.toDouble().takeIf { it > 0 } } }
    if (months.any { it != null }) Group { CardHead("Workouts by Month", Pink); Bars(months, Pink, null, "Workouts each month"); Row { "JFMAMJJASOND".forEach { Text("$it", Modifier.weight(1f), color = Muted, fontSize = 11.sp, textAlign = TextAlign.Center) } } }
    if (facts.isNotEmpty()) MainButton("Share", Modifier.fillMaxWidth()) { shareText(context, "My $year in FitDash", "My $year in FitDash\n" + facts.joinToString("\n") { (g, l) -> "\n$g\n" + l.joinToString("\n") { "• ${it.first}: ${it.second}" } }) }
    Caption("Steps, sleep and heart data go back to when FitDash started keeping them.")
}
