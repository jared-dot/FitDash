package com.example.fitdash

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

// ---- The muscle map ----

private fun iconOf(s: VolumeState) = when (s) { VolumeState.NONE -> Ico.Close; VolumeState.UNDER -> Ico.Down; VolumeState.IN -> Ico.Check; VolumeState.OVER -> Ico.Up }
private fun colorOf(s: VolumeState) = when (s) { VolumeState.NONE -> Muted; VolumeState.UNDER -> Gold; VolumeState.IN -> Green; VolumeState.OVER -> Orange }

/** What the colors mean, with a sign and a word for each, so nobody has to tell them apart by color. */
@Composable
private fun VolumeLegend(r: VolumeRules) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    listOf(VolumeState.UNDER to "Below ${r.low} sets", VolumeState.IN to "${r.low} to ${r.high} sets", VolumeState.OVER to "More than ${r.high} sets").forEach { (s, range) ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(fillOf(colorOf(s)))); Icon24(iconOf(s), null, colorOf(s), 15.dp)
            Text(s.label, Modifier.weight(1f), color = Ink, fontSize = 14.sp); Text(range, color = Muted, fontSize = 14.sp)
        }
    }
}

fun volumeRules(c: Context): VolumeRules = prefs(c).let { p -> VolumeRules(p.getString("volume_low", null)?.toIntOrNull()?.takeIf { it in 1..40 } ?: 10, p.getString("volume_high", null)?.toIntOrNull()?.takeIf { it in 2..60 } ?: 20, p.getString("volume_half", null)?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: 0.5, p.getBoolean("volume_hard", false)) }

/** How the week's training is spread, how hard it was, and what came of it. */
@Composable
fun AnalysisSection(w: World) {
    val context = LocalContext.current
    val today = LocalDate.now()
    var rules by remember { mutableStateOf(volumeRules(context)) }
    var ago by rememberSaveable { mutableIntStateOf(0) }
    var chosen by rememberSaveable { mutableStateOf<Muscle?>(null) }
    var back by rememberSaveable { mutableStateOf(false) }
    var opened by remember { mutableStateOf(false) }
    val from = startOfWeek(today).minusWeeks(ago.toLong())
    val sets = remember(w.sets, ago, rules) { muscleVolume(w.sets, from, from.plusDays(6), rules) }
    val week = if (ago == 0) "This Week" else if (ago == 1) "Last Week" else "Week of ${from.format(DateTimeFormatter.ofPattern("MMM d"))}"
    val colors = remember(sets, rules, Look.now) { volumeColors(sets, rules) }
    val rest = bodyTones(Look.now.dark)
    val sides = listOf(rememberBody(false, colors, rest), rememberBody(true, colors, rest))
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    fun words(m: Muscle) = sets.getValue(m).let { n -> "${m.label}, ${fmt(tenth(n))} ${if (n == 1.0) "set" else "sets"}, ${volumeState(n, rules).label.lowercase()}" }
    Row(Modifier.fillMaxWidth().barRow(), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ico.Left, "Week before") { ago++ }
        Text(week, Modifier.weight(1f), color = Ink, fontSize = 17.sp, textAlign = TextAlign.Center)
        IconBtn(Ico.Right, "Week after", if (ago > 0) Ink else Faint) { if (ago > 0) ago-- }
    }
    Group {
        // Tall enough to see the muscles, and on a phone low enough for what a tap brings up to show below it
        val tall = (LocalConfiguration.current.screenHeightDp * if (wide) 0.66f else 0.53f).coerceIn(380f, 760f)
        // A second tap on the same muscle opens everything about it
        val tapped = { m: Muscle -> if (chosen == m) opened = true else chosen = m }
        if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { listOf(false, true).forEach { b ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) { BodyFigure(sides[if (b) 1 else 0], b, chosen, ::words, Modifier.height(tall.dp), tapped); Caption(if (b) "Back" else "Front") } } }
        else {
            Segments(listOf("Front", "Back"), if (back) 1 else 0) { back = it == 1 }
            Crossfade(back, Modifier.fillMaxWidth().padding(top = 4.dp), tween(220), "side") { b -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { BodyFigure(sides[if (b) 1 else 0], b, chosen, ::words, Modifier.height(tall.dp), tapped) } }
        }
        val m = chosen
        val look = m?.let { sides[if (if (wide) !it.front else back && it.back || !it.front) 1 else 0] }
        if (m == null) Caption("Tap a muscle to see its sets.")
        else Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClickLabel = "Show exercises and history") { opened = true }, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            val n = sets.getValue(m); val state = volumeState(n, rules)
            if (look != null) MuscleCloseUp(look, m, Modifier.size(96.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(m.label, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("${fmt(tenth(n))} ${if (n == 1.0) "set" else "sets"}, ${if (ago == 0) "this week" else if (ago == 1) "last week" else week.replaceFirstChar { it.lowercase() }}", color = Muted, fontSize = 14.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Icon24(iconOf(state), null, colorOf(state), 16.dp); Text(state.label, color = colorOf(state), fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                Bar((n / rules.high).toFloat(), colorOf(state))
                Caption("Target ${rules.low} to ${rules.high} sets")
            }
        }
        if (m != null) QuietButton("Exercises & History", Modifier.fillMaxWidth(), icon = Ico.Trend) { opened = true }
        Rule()
        VolumeLegend(rules)
        Caption("Gray muscles, such as the neck and shins, aren't counted. Dull red ones have no sets.")
    }
    Group {
        CardHead("Sets per Muscle", Pink)
        var whole by rememberSaveable { mutableStateOf(false) }
        sets.toList().sortedByDescending { it.second }.take(if (whole) 18 else 6).forEach { (m, n) ->
            val state = volumeState(n, rules)
            Column(Modifier.clip(SmallShape).clickable(onClickLabel = "Show ${m.label}") { chosen = m; if (back && !m.back || !back && !m.front) back = !back; opened = true }.padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(m.label, Modifier.weight(1f), color = if (n == 0.0) Muted else Ink, fontSize = 15.sp); if (n > 0) Icon24(iconOf(state), state.label, colorOf(state), 15.dp); Text(fmt(tenth(n)), color = if (n == 0.0) Muted else Ink, fontSize = 15.sp) }
                Bar((n / rules.high).toFloat(), colorOf(state), Modifier.fillMaxWidth().height(4.dp))
            }
        }
        QuietButton(if (whole) "Show Less" else "Show All Muscles", Modifier.fillMaxWidth()) { whole = !whole }
    }
    val spread = remember(w.sets, ago, rules) { balance(w.sets, from, from.plusDays(6), rules) }
    if (spread.values.sum() > 0) Group {
        CardHead("Balance", Violet)
        balanceWords(spread)?.let { Text(it, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
        val most = spread.values.max()
        spread.forEach { (k, n) -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text(k.label, Modifier.width(44.dp), color = Muted, fontSize = 14.sp); Bar(n / most.toFloat(), when (k) { Work.PUSH -> Pink; Work.PULL -> Blue; Work.LEGS -> Teal; Work.CORE -> Gold }, Modifier.weight(1f).height(9.dp)); Text("$n", Modifier.width(26.dp), color = Ink, fontSize = 14.sp, textAlign = TextAlign.End) } }
        val quiet = remember(w.sets, rules) { neglected(w.sets, today, rules) }
        if (quiet.isNotEmpty()) { Rule(); Text(if (quiet.size > 6) "Most muscles got little work in the last two weeks" else "Little work in two weeks: ${quiet.joinToString { it.label.lowercase() }}", color = Orange, fontSize = 14.sp, lineHeight = 20.sp) }
        Caption("Sets that train it directly.")
    }

    val (load, advice, _) = rememberLoad(w)
    Group {
        CardHead("Load & Recovery", Pink)
        Text(loadWords(load.last().ratio), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Bars((27 downTo 0).map { d -> load.getOrNull(load.lastIndex - d)?.short?.takeIf { it > 0 } }, Pink, load.last().long.takeIf { it > 0 }, "Pounds lifted a day, over the last four weeks")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Icon24(if (advice.worthIt) Ico.Alert else Ico.Check, null, if (advice.worthIt) Orange else Green, 17.dp); Text(if (advice.worthIt) "An easier week may help: ${advice.signs.first().replaceFirstChar { it.lowercase() }}" else "No reason for a deload right now", Modifier.weight(1f), color = Ink, fontSize = 14.sp, lineHeight = 20.sp) }
        QuietButton("Open Load & Recovery", Modifier.fillMaxWidth()) { w.go(Place.LOAD) }
    }
    val steady = remember(w.sets, w.t.gym) { consistency(w.sets, w.t.gym, today) }
    Group {
        CardHead("Consistency", Teal)
        Big("${steady.thisWeek} of ${w.t.gym}", "workouts this week", if (steady.thisWeek >= w.t.gym) Green else Ink)
        val trained = remember(w.sets) { w.sets.filter { it.done }.map { it.date }.toSet() }
        Bars((11 downTo 0).map { a -> startOfWeek(today).minusWeeks(a.toLong()).let { s -> (0L..6L).count { "${s.plusDays(it)}" in trained }.toDouble().takeIf { it > 0 } } }, Teal, w.t.gym.toDouble(), "Workouts each week")
        Caption("Streak: ${if (steady.current == 1) "1 week" else "${steady.current} weeks"} at your goal, longest ${steady.longest}")
        QuietButton("Open Consistency", Modifier.fillMaxWidth()) { w.go(Place.CONSISTENCY) }
    }
    val won = remember(w.sets) { recordHistory(w.sets).sortedWith(compareByDescending<SetEntry> { it.date }.thenByDescending { it.weight }) }
    Group {
        CardHead("Latest Records", Gold)
        if (won.isEmpty()) Caption("The first day of an exercise sets the mark, so records start with the second.")
        won.distinctBy { it.exercise to it.date }.take(4).forEach { x -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) { Icon24(Ico.Trophy, null, Gold, 16.dp); Column(Modifier.weight(1f)) { Text(plainName(x.exercise).ifEmpty { x.exercise }, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); Caption(dayTitle(LocalDate.parse(x.date))) }; Text("${fmt(x.weight)} lbs × ${x.reps}", color = Ink, fontSize = 15.sp) } }
        QuietButton("All Records", Modifier.fillMaxWidth(), icon = Ico.Trophy) { w.go(Place.RECORDS) }
    }
    var counting by remember { mutableStateOf(false) }
    QuietButton("How Sets Are Counted", Modifier.fillMaxWidth(), icon = Ico.Pencil) { counting = true }
    if (counting) Panel("How Sets Are Counted", { counting = false }) {
        var low by remember { mutableStateOf("${rules.low}") }; var high by remember { mutableStateOf("${rules.high}") }
        fun save(key: String, value: String) { prefs(context).edit().putString(key, value).apply(); rules = volumeRules(context) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(low, { low = it; save("volume_low", it.trim()) }, "Target from", Modifier.weight(1f), KeyboardType.Number); Entry(high, { high = it; save("volume_high", it.trim()) }, "Target to", Modifier.weight(1f), KeyboardType.Number) }
        Text("A set for a helping muscle counts as", color = Muted, fontSize = 14.sp)
        val halves = listOf(0.0, 0.25, 0.5, 1.0)
        Segments(halves.map { fmt(it) }, halves.indexOf(rules.half), compact = true) { save("volume_half", "${halves[it]}") }
        CheckRow("Only sets of RPE 6 or harder", rules.hardOnly, "Sets without a rating still count") { prefs(context).edit().putBoolean("volume_hard", it).apply(); rules = volumeRules(context) }
        Caption("Warm-ups never count. 10 to 20 sets a week is a common range for building muscle, not a rule. Which muscles an exercise works goes by its name.")
    }
    chosen?.takeIf { opened }?.let { m ->
        val mine = remember(w.sets, m) { w.sets.filter { s -> working(s, rules) && m in musclesOf(s.exercise, s.category).all } }
        Panel(m.label, { opened = false }) {
            Caption(m.anatomy)
            volumeState(sets.getValue(m), rules).let { Fact(if (ago < 2) week.replace(" Week", " week") else week, "${fmt(tenth(sets.getValue(m)))} sets, ${it.label.lowercase()}", colorOf(it)) }
            Fact("Last trained", mine.maxOfOrNull { it.date }?.let { dayTitle(LocalDate.parse(it)) } ?: "Not yet")
            CardHead("Last 12 Weeks", Pink)
            Bars((11 downTo 0).map { a -> startOfWeek(today).minusWeeks(a.toLong()).let { s -> muscleVolume(mine, s, s.plusDays(6), rules).getValue(m).takeIf { it > 0 } } }, Pink, rules.low.toDouble(), "Weekly sets for ${m.label}")
            listOf("Works it directly" to true, "Works it along the way" to false).forEach { (title, main) ->
                val list = library(w.sets, emptyList()).filter { l -> musclesOf(l.name, l.category).let { if (main) m in it.primary else m in it.secondary } }
                if (list.isNotEmpty()) {
                    Rule(); CardHead(title)
                    list.map { l -> l to mine.filter { it.exercise == l.name } }.sortedByDescending { it.second.size }.take(8).forEach { (l, s) ->
                        val now = s.filter { it.date > "${today.minusDays(28)}" && it.weight > 0 }.maxOfOrNull { it.e1rm }; val before = s.filter { it.date <= "${today.minusDays(28)}" && it.weight > 0 }.maxOfOrNull { it.e1rm }
                        Fact(plainName(l.name), if (s.isEmpty()) "Not done yet" else if (now != null && before != null) "best 1RM ${signed(now - before, "lbs")}" else "${s.map { it.date }.distinct().size} days", if (now != null && before != null && now > before) Green else Muted)
                    }
                }
            }
        }
    }
}

// ---- Records ----

@Composable
fun RecordsPlace(w: World) {
    val all = remember(w.sets) { recordHistory(w.sets) }
    var standing by rememberSaveable { mutableStateOf(false) }
    var group by rememberSaveable { mutableIntStateOf(0) }
    var span by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var most by rememberSaveable { mutableIntStateOf(60) }
    val groups = remember(all) { listOf("All muscles") + all.map { categoryOf(it.category, it.exercise) }.distinct().sorted() }
    val spans = listOf("All time" to null, "30 days" to 30L, "90 days" to 90L, "This year" to LocalDate.now().dayOfYear - 1L)
    val shown = remember(all, standing, group, span, query) {
        val from = spans[span].second?.let { "${LocalDate.now().minusDays(it)}" }
        all.filter { s -> (group == 0 || categoryOf(s.category, s.exercise) == groups.getOrNull(group)) && (from == null || s.date >= from) && query.lowercase() in s.exercise.lowercase() }.let { if (standing) standingRecords(it) else it }
    }
    Group {
        Segments(listOf("Every record", "Current best"), if (standing) 1 else 0, compact = true) { standing = it == 1 }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Picker(groups, group, Modifier.weight(1f)) { group = it }; Picker(spans.map { it.first }, span, Modifier.weight(1f)) { span = it } }
        Entry(query, { query = it }, null, placeholder = "Search exercises")
        Caption("${shown.size} ${if (shown.size == 1) "record" else "records"}, heaviest first")
    }
    if (shown.isEmpty()) Caption("A record is more weight than ever before for that many reps or more. The first day of an exercise sets the mark, so records start with the second.")
    else Group {
        shown.take(most).forEachIndexed { i, s ->
            if (i > 0) Rule()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon24(Ico.Trophy, null, Gold, 18.dp)
                Column(Modifier.weight(1f)) { Text(plainName(s.exercise).ifEmpty { s.exercise }, color = Ink, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis); Caption(dayTitle(LocalDate.parse(s.date)) + if (s.sessionRole == SessionRole.SECONDARY) ", secondary" else "") }
                Column(horizontalAlignment = Alignment.End) { Text("${fmt(s.weight)} lbs × ${s.reps}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold); Caption("1RM about ${fmt(tenth(s.e1rm))}") }
            }
        }
        if (shown.size > most) QuietButton("Show ${minOf(60, shown.size - most)} More", Modifier.fillMaxWidth()) { most += 60 }
    }
}

// ---- Load ----

/** The load of each day, whether an easier week makes sense, and the minutes slept by day. */
@Composable
fun rememberLoad(w: World): Triple<List<Load>, DeloadAdvice, Map<LocalDate, Int>> {
    val today = LocalDate.now()
    val track = rememberTrack()
    val daily by remember { track.daily() }.collectAsState(emptyList())
    val load = remember(w.sets) { trainingLoad(w.sets, today) }
    val by = remember(daily) { daily.groupBy { it.kind }.mapValues { (_, l) -> l.map { Point(LocalDate.parse(it.date), it.value) } } }
    val sleep = (by[TrackKind.SLEEP].orEmpty().associate { it.date to it.value.roundToInt() } + (w.day.sleepDays.reversed().mapIndexed { i, m -> today.minusDays(i.toLong()) to m }.filter { it.second > 0 }))
    val advice = remember(w.sets, daily) { deloadAdvice(w.sets, today, (6 downTo 0).map { sleep[today.minusDays(it.toLong())] ?: 0 }, w.t.sleepMin, by[CheckIn.SORENESS.key].orEmpty().filter { it.date > today.minusDays(7) }.map { it.value.roundToInt() }, baseline(by[TrackKind.RESTING].orEmpty(), today)?.let { b -> b.usual?.let { b.week to it } }) }
    return Triple(load, advice, sleep)
}

@Composable
fun LoadPlace(w: World) {
    val today = LocalDate.now()
    val (load, advice, sleep) = rememberLoad(w)
    val last = load.last()
    Group {
        CardHead("Measured", Pink)
        Fact("Lifted a day, last 7 days", "%,.0f lbs".format(last.short)); Fact("Lifted a day, last 28 days", "%,.0f lbs".format(last.long))
        Fact("Training days, last 28", "${(0..27).count { d -> w.sets.any { it.done && it.date == "${today.minusDays(d.toLong())}" } }}")
        Fact("Rest days, last 7", "${(0..6).count { d -> w.sets.none { it.done && it.date == "${today.minusDays(d.toLong())}" } }}")
        Rule()
        CardHead("Estimated", Violet)
        Text(loadWords(last.ratio), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        last.ratio?.let { Fact("Last week against the last four", "${(it * 100).roundToInt()}%") }
        Caption("A rough comparison of pounds lifted. It says nothing certain about tiredness or injuries.")
    }
    Group {
        CardHead("Deload", if (advice.worthIt) Orange else Green)
        Text(if (advice.worthIt) "An easier week may help" else if (advice.signs.isEmpty()) "No signs that you need one" else "Nothing that calls for one yet", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        advice.signs.forEach { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Icon24(Ico.Alert, null, Orange, 16.dp); Text(it, Modifier.weight(1f), color = Ink, fontSize = 14.sp) } }
        if (advice.worthIt) Caption("A common way: keep the same exercises, do about half the sets, and stop 3 or 4 reps short. Nothing in your routines changes by itself.")
        else Caption("Looks at falling lifts, effort, volume, weeks without a break, sleep, soreness and resting heart rate. It speaks up from two signs on.")
    }
    Group { CardHead("Over 90 Days", Pink); TrendChart(load.filter { it.long > 0 }.map { Point(it.date, it.short) }, Pink, "Seven-day load", fromZero = true) { "%,.0f lbs a day".format(it) } }
    Group {
        CardHead("Sleep Next to Training", Violet)
        val days = (13 downTo 0).map { today.minusDays(it.toLong()) }
        val vol = remember(w.sets) { w.sets.filter { working(it) }.groupBy { it.date }.mapValues { volume(it.value) } }
        Caption("Pounds lifted"); Bars(days.map { vol["$it"] }, Pink, null, "Volume over two weeks"); Caption("Sleep in the night after"); Bars(days.map { sleep[it.plusDays(1)]?.toDouble() }, Violet, w.t.sleepMin.toDouble(), "Sleep over two weeks")
    }
}

// ---- Consistency ----

/** Days of a running program that are over without a workout. */
fun missedDays(program: Program?, days: List<ProgramDay>, trained: Set<String>, today: LocalDate): List<LocalDate> {
    val start = program?.takeIf { it.active }?.start?.let { LocalDate.parse(it) } ?: return emptyList()
    return days.filter { it.programId == program.id && it.done == null }.map { programDate(start, it) }.filter { it < today && "$it" !in trained }.sorted()
}
fun programDate(start: LocalDate, d: ProgramDay): LocalDate = start.plusWeeks(d.week - 1L).plusDays(d.weekday - 1L)

@Composable
fun ConsistencyPlace(w: World) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val track = rememberTrack()
    val details by remember { database(context).sync().details() }.collectAsState(emptyList())
    val programs by remember { track.programs() }.collectAsState(emptyList())
    val days by remember { track.programDays() }.collectAsState(emptyList())
    val minutes = remember(w.sets, details) { workoutMinutes(workoutParts(w.sets, details.associateBy { it.date }, java.time.Instant.now(), java.time.ZoneId.systemDefault())) }
    val c = remember(w.sets, minutes, w.t.gym) { consistency(w.sets, w.t.gym, today, minutes) }
    val trained = remember(w.sets) { w.sets.filter { it.done }.map { it.date }.toSet() }
    val missed = remember(programs, days, trained) { missedDays(programs.firstOrNull { it.active }, days, trained, today) }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var open by remember { mutableStateOf<LocalDate?>(null) }
    Group {
        Big("${c.thisWeek} of ${w.t.gym}", "this week", if (c.thisWeek >= w.t.gym) Green else Ink)
        Fact("Average, last 4 weeks", "${fmt(tenth(c.perWeek))} a week"); Fact("Current streak", if (c.current == 1) "1 week" else "${c.current} weeks"); Fact("Longest streak", if (c.longest == 1) "1 week" else "${c.longest} weeks")
        Fact("Training time, last 4 weeks", if (c.minutes > 0) hm(c.minutes) else "No times recorded"); Fact("Rest days, last 4 weeks", "${c.restDays}")
        Caption("A streak counts weeks that reached your ${w.t.gym} workouts, because rest days belong to training.")
    }
    Group {
        MonthGrid(month, { month = it }, { d -> if ("$d" in trained) fillOf(Pink) else if (d in missed) fillOf(Orange).copy(alpha = 0.6f) else null }) { if ("$it" in trained) open = it }
        Caption("${trained.count { it.startsWith("$month") }} workouts this month" + if (missed.isEmpty()) "" else ". Orange days were planned in your program and missed.")
    }
    Group { CardHead("Workouts a Week", Pink); Bars((15 downTo 0).map { a -> startOfWeek(today).minusWeeks(a.toLong()).let { s -> (0L..6L).count { "${s.plusDays(it)}" in trained }.toDouble().takeIf { it > 0 } } }, Pink, w.t.gym.toDouble(), "Workouts each week") }
    if (missed.isNotEmpty()) Group { CardHead("Missed Planned Workouts", Orange); missed.takeLast(8).asReversed().forEach { Fact(dayTitle(it), "Not done") } }
    open?.let { d -> DayPanel(d, w.sets, trophies(w.sets), null, w.movements, { s -> keep { flipRole(w.dao, s) } }) { open = null } }
}

// ---- Cardio ----

enum class CardioKind(val label: String, val words: String) {
    RUN("Running", "run|jog"), WALK("Walking", "walk"), CYCLE("Cycling", "cycl|bik|ride"), SWIM("Swimming", "swim"), HIKE("Hiking", "hik"), ROW("Rowing", "row"), TREADMILL("Treadmill", "treadmill"), INDOOR("Indoor Cycling", "stationary|spin|indoor"), OTHER("Other", "");
    companion object { fun of(name: String): CardioKind = name.lowercase().let { n -> listOf(TREADMILL, INDOOR).plus(entries).firstOrNull { it.words.isNotEmpty() && Regex(it.words).containsMatchIn(n) } ?: OTHER } }
}
fun miles(c: Context) = prefs(c).getString("distance_unit", "km") == "mi"
private const val MILE = 1609.344
fun distanceText(m: Double, miles: Boolean) = if (miles) "${fmt(Math.round(m / MILE * 100) / 100.0)} mi" else "${fmt(Math.round(m / 10) / 100.0)} km"
/** Minutes a kilometer on foot, minutes a hundred meters in water, and speed on wheels. */
fun paceText(kind: CardioKind, meters: Double, minutes: Int, miles: Boolean): String? {
    if (meters < 50 || minutes <= 0) return null
    fun clockOf(m: Double) = (m * 60).roundToInt().let { "%d:%02d".format(it / 60, it % 60) }
    val unit = if (miles) MILE else 1000.0
    return when (kind) { CardioKind.CYCLE, CardioKind.INDOOR -> "${fmt(tenth(meters / unit / (minutes / 60.0)))} ${if (miles) "mph" else "km/h"}"; CardioKind.SWIM -> "${clockOf(minutes / (meters / 100))} /100 m"; CardioKind.ROW -> "${clockOf(minutes / (meters / 500))} /500 m"; else -> "${clockOf(minutes / (meters / unit))} /${if (miles) "mi" else "km"}" }
}

/** Yours, and the ones other apps recorded, without counting one twice that's in both. */
fun allCardio(mine: List<PastActivity>, synced: List<Activity>): List<PastActivity> {
    val own = mine.map { it.date to it.minutes }
    return (mine + synced.filter { a -> !Regex("strength|weight|yoga|pilates|stretch").containsMatchIn(a.name.lowercase()) }.map { a -> PastActivity(date = "${a.start.toLocalDate()}", name = a.name, start = a.start.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), minutes = a.minutes, app = a.app, kcal = a.kcal, distance = a.distance, climb = a.climb, pulse = a.pulse, run = -1) }
        .filter { s -> own.none { it.first == s.date && abs(it.second - s.minutes) <= 2 } }).sortedWith(compareByDescending<PastActivity> { it.date }.thenByDescending { it.start ?: 0L })
}

@Composable
fun CardioPlace(w: World) {
    val context = LocalContext.current
    val sync = remember { database(context).sync() }
    val stored by remember { sync.activities() }.collectAsState(emptyList())
    var miles by remember { mutableStateOf(miles(context)) }
    var editing by remember { mutableStateOf<PastActivity?>(null) }
    var kind by rememberSaveable { mutableStateOf<CardioKind?>(null) }
    val today = LocalDate.now()
    val all = remember(stored, w.day.activities) { allCardio(stored, w.day.activities) }
    val shown = all.filter { kind == null || CardioKind.of(it.name) == kind }
    val week = all.filter { it.date >= "${startOfWeek(today)}" }
    MainButton("Add an Activity", Modifier.fillMaxWidth()) { editing = PastActivity(date = "$today", name = CardioKind.RUN.label, minutes = 0) }
    Group {
        CardHead("This Week", Teal)
        Big(duration(week.sumOf { it.minutes }), "in ${week.size} ${if (week.size == 1) "activity" else "activities"}")
        week.mapNotNull { it.distance }.takeIf { it.isNotEmpty() }?.let { Fact("Distance", distanceText(it.sum(), miles)) }
        Bars((11 downTo 0).map { a -> startOfWeek(today).minusWeeks(a.toLong()).let { s -> all.filter { it.date >= "$s" && it.date <= "${s.plusDays(6)}" }.sumOf { it.minutes }.toDouble().takeIf { it > 0 } } }, Teal, null, "Cardio minutes each week")
        Caption("Minutes a week, last 12 weeks")
        Segments(listOf("Kilometers", "Miles"), if (miles) 1 else 0, compact = true) { miles = it == 1; prefs(context).edit().putString("distance_unit", if (miles) "mi" else "km").apply() }
    }
    val kinds = all.map { CardioKind.of(it.name) }.distinct().sortedBy { it.ordinal }
    if (kinds.size > 1) Chips(listOf("All") + kinds.map { it.label }, { if (it == 0) kind == null else kind == kinds[it - 1] }) { kind = if (it == 0) null else kinds[it - 1] }
    kinds.filter { (kind == null || it == kind) && it != CardioKind.OTHER }.forEach { k ->
        val l = all.filter { CardioKind.of(it.name) == k }
        val far = l.filter { it.distance != null }.maxByOrNull { it.distance!! }; val long = l.maxByOrNull { it.minutes }
        // Under a kilometer says little about pace
        val fast = l.filter { (it.distance ?: 0.0) >= (if (k == CardioKind.SWIM) 200 else 1000) && it.minutes > 0 }.maxByOrNull { it.distance!! / it.minutes }
        Group {
            CardHead("${k.label} Records", Gold)
            far?.let { Fact("Longest distance", "${distanceText(it.distance!!, miles)}, ${dayTitle(LocalDate.parse(it.date))}") }; long?.let { Fact("Longest time", "${duration(it.minutes)}, ${dayTitle(LocalDate.parse(it.date))}") }
            fast?.let { Fact("Fastest average", "${paceText(k, it.distance!!, it.minutes, miles)}, ${dayTitle(LocalDate.parse(it.date))}") }; l.mapNotNull { it.climb }.maxOrNull()?.let { Fact("Most climbed", "${it.roundToInt()} m") }
        }
    }
    if (shown.isNotEmpty()) Group {
        CardHead("Activities")
        shown.take(60).forEach { a ->
            val facts = listOfNotNull(dayTitle(LocalDate.parse(a.date)), a.distance?.let { distanceText(it, miles) }, a.distance?.let { paceText(CardioKind.of(a.name), it, a.minutes, miles) }, a.pulse?.let { "$it bpm" }, a.kcal?.let { "${it.roundToInt()} kcal" }, a.climb?.let { "${it.roundToInt()} m up" }, a.app.ifBlank { null }).joinToString(", ")
            if (a.run >= 0) LogRow(a.name, facts, duration(a.minutes), Teal, { editing = a }) { keep { sync.deleteActivity(a) } }
            else Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(a.name, color = Ink, fontSize = 15.sp); Caption(facts) }; Text(duration(a.minutes), color = Teal, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
        }
    } else Caption("Nothing yet. Add one above, or turn on Show Cardio Tracking in Settings to see what your watch and other apps put into Health Connect.")
    editing?.let { a -> CardioPanel(a, miles, { editing = null }) { x -> keep { if (x.id == 0L) sync.addActivities(listOf(x)) else sync.updateActivity(x) } } }
}

@Composable
private fun CardioPanel(a: PastActivity, miles: Boolean, close: () -> Unit, save: (PastActivity) -> Unit) {
    val unit = if (miles) MILE else 1000.0
    var kind by remember { mutableStateOf(CardioKind.of(a.name)) }
    var date by remember { mutableStateOf(LocalDate.parse(a.date)) }
    var minutes by remember { mutableStateOf(if (a.minutes > 0) "${a.minutes}" else "") }
    var distance by remember { mutableStateOf(a.distance?.let { fmt(Math.round(it / unit * 100) / 100.0) }.orEmpty()) }
    var kcal by remember { mutableStateOf(a.kcal?.let { fmt(it) }.orEmpty()) }; var pulse by remember { mutableStateOf(a.pulse?.toString().orEmpty()) }; var climb by remember { mutableStateOf(a.climb?.let { fmt(it) }.orEmpty()) }; var note by remember { mutableStateOf(a.notes) }
    val time = number(minutes)?.roundToInt()?.takeIf { it in 1..1440 }
    val far = number(distance)?.takeIf { it > 0 && it < 2000 }?.times(unit)
    Panel(if (a.id == 0L) "Add an Activity" else "Edit Activity", close, listOf("Cancel" to close, "Save" to if (time == null) null else ({
        save(a.copy(date = "$date", name = if (kind == CardioKind.OTHER && a.id > 0) a.name else kind.label, minutes = time, distance = far, kcal = number(kcal)?.takeIf { it in 1.0..20_000.0 }, pulse = number(pulse)?.roundToInt()?.takeIf { it in 30..250 }, climb = number(climb)?.takeIf { it in 1.0..10_000.0 }, notes = note.trim())); close()
    }))) {
        Picker(CardioKind.entries.map { it.label }, kind.ordinal) { kind = CardioKind.entries[it] }
        DayBar(date) { date = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(minutes, { minutes = it }, "Minutes", Modifier.weight(1f), KeyboardType.Decimal); Entry(distance, { distance = it }, "Distance (${if (miles) "mi" else "km"})", Modifier.weight(1f), KeyboardType.Decimal) }
        if (time != null && far != null) paceText(kind, far, time, miles)?.let { Fact(if (kind == CardioKind.CYCLE || kind == CardioKind.INDOOR) "Speed" else "Pace", it, Teal) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(pulse, { pulse = it }, "Average bpm", Modifier.weight(1f), KeyboardType.Number); Entry(kcal, { kcal = it }, "Calories", Modifier.weight(1f), KeyboardType.Decimal) }
        Entry(climb, { climb = it }, "Climbed (m), optional", keyboard = KeyboardType.Decimal); Entry(note, { note = it.take(300) }, "Note, optional")
    }
}

// ---- Plates ----

/** `weight` is what to load, in pounds, when it's opened from a workout. */
@Composable
fun PlatesPlace(weight: Double?) {
    val context = LocalContext.current
    val p = prefs(context)
    var kilos by remember { mutableStateOf(weight == null && p.getString("plate_unit", "lb") == "kg") }
    val key = if (kilos) "plates_kg" else "plates_lb"
    val usual = if (kilos) kiloPlates else poundPlates
    var mine by remember(kilos) { mutableStateOf(readPlates(p.getString(key, null), usual)) }
    var text by remember(kilos) { mutableStateOf(weight?.let { fmt(it) } ?: fmt(mine.bar * 3)) }
    fun save(next: PlateSet) { mine = next; p.edit().putString(key, writePlates(next)).apply() }
    val unit = if (kilos) "kg" else "lbs"
    val target = number(text)?.takeIf { it in 0.0..2500.0 }
    val load = remember(target, mine) { target?.let { loadBar(it, mine) } }
    if (weight == null) Segments(listOf("Pounds", "Kilograms"), if (kilos) 1 else 0, compact = true) { kilos = it == 1; p.edit().putString("plate_unit", if (kilos) "kg" else "lb").apply() }
    Group {
        val step = if (kilos) 2.5 else 5.0
        Stepper("Weight on the bar ($unit)", text, { text = it }, KeyboardType.Decimal) { up -> text = fmt(((target ?: mine.bar) + if (up) step else -step).coerceAtLeast(0.0)) }
        if (load != null) {
            BarPicture(load.plates, mine)
            Text(if (load.plates.isEmpty()) "Just the bar" else "Each side: " + load.plates.groupingBy { it }.eachCount().entries.joinToString(" + ") { (w, n) -> if (n > 1) "$n × ${fmt(w)}" else fmt(w) }, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Fact("On the bar", "${fmt(load.total)} $unit", if (load.missing == 0.0) Green else Orange)
            if (load.total > target!!) Caption("That's less than the bar itself, which weighs ${fmt(mine.bar)} $unit.") else if (load.missing > 0) Caption("Your plates can't make the last ${fmt(load.missing)} $unit.")
        }
    }
    Group {
        CardHead("Bar")
        val bars = if (kilos) listOf(20.0, 15.0, 10.0, 7.5) else listOf(45.0, 35.0, 25.0, 15.0)
        Chips(bars.map { "${fmt(it)} $unit" }, { bars[it] == mine.bar }) { save(mine.copy(bar = bars[it])) }
        var own by remember(kilos) { mutableStateOf("") }
        Entry(own, { own = it; number(it)?.takeIf { x -> x in 0.0..200.0 }?.let { x -> save(mine.copy(bar = x)) } }, "Another bar ($unit)", keyboard = KeyboardType.Decimal, placeholder = fmt(mine.bar))
    }
    Group {
        CardHead("Your Plates")
        val sizes = (usual.counts.keys + (if (kilos) listOf(0.5, 0.25) else listOf(1.25, 0.5, 0.25)) + mine.counts.keys).distinct().sortedDescending()
        sizes.forEach { s ->
            val n = mine.counts[s] ?: 0
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${fmt(s)} $unit", Modifier.weight(1f), color = if (n > 0) Ink else Faint, fontSize = 15.sp)
                IconBtn(Ico.Left, "Fewer ${fmt(s)} plates") { save(mine.copy(counts = mine.counts + (s to (n - 2).coerceAtLeast(0)))) }
                Text("$n", Modifier.width(30.dp), color = Ink, fontSize = 16.sp, textAlign = TextAlign.Center)
                IconBtn(Ico.Right, "More ${fmt(s)} plates") { save(mine.copy(counts = mine.counts + (s to (n + 2).coerceAtMost(24)))) }
            }
        }
        Caption("How many you have in all, in pairs. The small ones are microplates.")
    }
}

/** One end of the bar, the way it looks from the front. */
@Composable
private fun BarPicture(plates: List<Double>, p: PlateSet) {
    val h = Look.now.hues; val colors = listOf(h.red, h.blue, h.gold, h.green, h.violet, h.teal, h.orange, h.pink).map { fillOf(it) }
    val sizes = p.counts.keys.sortedDescending()
    val steel = Muted
    Canvas(Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = "One side of the bar" }) {
        val mid = size.height / 2
        drawRoundRect(steel, Offset(0f, mid - 4.dp.toPx()), Size(size.width, 8.dp.toPx()), CornerRadius(3.dp.toPx()))
        drawRoundRect(steel, Offset(size.width * 0.16f, mid - 13.dp.toPx()), Size(7.dp.toPx(), 26.dp.toPx()), CornerRadius(2.dp.toPx()))
        var x = size.width * 0.16f + 10.dp.toPx()
        val most = p.counts.keys.maxOrNull() ?: 1.0
        plates.forEach { w ->
            val high = size.height * (0.34f + 0.62f * Math.sqrt(w / most).toFloat()); val wide = (6 + 9 * (w / most).toFloat()).dp.toPx()
            drawRoundRect(colors[sizes.indexOf(w).coerceAtLeast(0) % colors.size], Offset(x, mid - high / 2), Size(wide, high), CornerRadius(3.dp.toPx())); x += wide + 2.dp.toPx()
        }
    }
}

// ---- Programs ----

const val DELOAD = "Deload"
val programPhases = listOf("", "Build", "Volume", "Strength", "Peak", DELOAD)

/** A program's days: the routine's days in turn on the chosen weekdays, week after week, with an easier week every `every` weeks. */
fun programDays(routine: List<RoutineDay>, weekdays: List<Int>, weeks: Int, every: Int): List<ProgramDay> {
    if (routine.isEmpty()) return emptyList()
    var next = 0
    return (1..weeks).flatMap { week -> weekdays.sorted().map { d -> ProgramDay(programId = 0, week = week, weekday = d, routineDayId = routine[next++ % routine.size].id, phase = if (every > 0 && week % every == 0) DELOAD else "") } }
}

/** The day's sets as planned. In a deload week it's half the sets at 90% of the weight, rounded down to 5 pounds. */
fun setsForPhase(sets: List<SetEntry>, phase: String): List<SetEntry> = if (phase != DELOAD) sets else sets.groupBy { it.exercise }.flatMap { (_, l) -> l.take(ceil(l.size / 2.0).toInt()).map { it.copy(weight = if (it.weight < 25) it.weight else Math.floor(it.weight * 0.9 / 5) * 5) } }

@Composable
fun ProgramsPlace(w: World) {
    val context = LocalContext.current
    val track = rememberTrack()
    val book = rememberBook(w.dao)
    val programs by remember { track.programs() }.collectAsState(emptyList())
    val days by remember { track.programDays() }.collectAsState(emptyList())
    var making by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var editing by remember { mutableStateOf<ProgramDay?>(null) }
    var deleting by remember { mutableStateOf<Program?>(null) }
    val today = LocalDate.now()
    val trained = remember(w.sets) { w.sets.filter { it.done }.map { it.date }.toSet() }
    fun nameOf(d: ProgramDay) = book.nameOf(d)
    fun start(d: ProgramDay) { keep { startPlanned(context, w.dao, book, d, w.sets, w.movements) }; w.openLog() }

    val active = programs.firstOrNull { it.active }
    active?.start?.let { LocalDate.parse(it) }?.let { begin ->
        val mine = days.filter { it.programId == active.id }
        val week = daysBetween(begin, today) / 7 + 1
        val due = mine.filter { it.done == null && programDate(begin, it) <= today }.maxByOrNull { programDate(begin, it) }
        val next = mine.filter { it.done == null && programDate(begin, it) > today }.minByOrNull { programDate(begin, it) }
        Group {
            CardHead(active.name, Pink)
            Big(if (week < 1) "Starts ${dayTitle(begin)}" else if (week > active.weeks) "Finished" else "Week $week of ${active.weeks}")
            Bar(mine.count { it.done != null } / mine.size.coerceAtLeast(1).toFloat(), Pink); Caption("${mine.count { it.done != null }} of ${mine.size} ${if (mine.size == 1) "workout" else "workouts"} done")
            if (due != null) { Text(nameOf(due) + if (due.phase.isEmpty()) "" else " • ${due.phase}", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium); if (due.target.isNotBlank()) Caption(due.target); Caption("Planned for ${dayTitle(programDate(begin, due))}"); MainButton("Start This Workout", Modifier.fillMaxWidth(), Pink) { start(due) } }
            else if (next != null) Caption("Next: ${nameOf(next)}, ${dayTitle(programDate(begin, next))}")
        }
    }
    if (programs.isEmpty()) Group { Text("A program puts your routines on a calendar for several weeks, with phases and easier weeks. Your routines stay as they are and still work by themselves.", color = Muted, fontSize = 15.sp, lineHeight = 21.sp) }
    programs.forEach { p ->
        val mine = days.filter { it.programId == p.id }
        Group {
            ActionTitle(p.name, "${p.weeks} weeks, ${mine.size} ${if (mine.size == 1) "workout" else "workouts"}" + if (p.active) ", running" else "") { open = if (open == p.id) null else p.id }
            if (open == p.id) {
                val begin = p.start?.let { LocalDate.parse(it) }
                (1..p.weeks).forEach { week ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("W$week", Modifier.width(30.dp), color = if (mine.any { it.week == week && it.phase == DELOAD }) Orange else Muted, fontSize = 12.sp)
                        (1..7).forEach { d ->
                            val day = mine.firstOrNull { it.week == week && it.weekday == d }
                            val past = begin != null && day != null && p.active && programDate(begin, day) < today && day.done == null && "${programDate(begin, day)}" !in trained
                            Box(Modifier.weight(1f).height(38.dp).clip(SmallShape).background(if (day == null) Well else if (day.done != null) fillOf(Green) else if (past) fillOf(Orange).copy(alpha = 0.5f) else if (day.phase == DELOAD) fillOf(Gold).copy(alpha = 0.45f) else fillOf(Pink).copy(alpha = 0.45f))
                                .semantics { contentDescription = "Week $week, ${"Monday Tuesday Wednesday Thursday Friday Saturday Sunday".split(" ")[d - 1]}${if (day == null) ", rest" else ", ${nameOf(day)}"}" }.clickable { editing = day ?: ProgramDay(programId = p.id, week = week, weekday = d, routineDayId = mine.firstOrNull()?.routineDayId ?: 0) }, contentAlignment = Alignment.Center) {
                                Text("MTWTFSS"[d - 1].toString(), color = if (day == null) Faint else Ink, fontSize = 12.sp)
                            }
                        }
                    }
                }
                Caption("Tap a day to change it. Green is done, gold is a deload, orange was missed.")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MainButton(if (p.active) "Restart" else "Start", Modifier.weight(1f)) { keep { mine.filter { it.done != null }.forEach { track.updateProgramDay(it.copy(done = null)) }; track.startProgram(p, "${startOfWeek(today)}") } }
                    if (p.active) QuietButton("Stop", Modifier.weight(1f)) { keep { track.updateProgram(p.copy(active = false)) } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { QuietButton("Duplicate", Modifier.weight(1f), icon = Ico.Copy) { keep { track.createProgram(p.copy(id = 0, name = "${p.name} Copy", active = false, start = null), mine) } }; QuietButton("Delete", Modifier.weight(1f), Red, icon = Ico.Trash) { deleting = p } }
            }
        }
    }
    MainButton("New Program", Modifier.fillMaxWidth()) { if (book.days.isEmpty()) toast(context, "Make a routine first. A program repeats its days.") else making = true }
    GroupTitle("Routines")
    if (book.routines.isEmpty()) Group { Text("A routine is a set of workouts you repeat, such as push, pull and legs. Start one whenever you like, or put it into a program.", color = Muted, fontSize = 15.sp, lineHeight = 21.sp) }
    book.routines.forEach { r ->
        Group {
            CardHead(r.name)
            val mine = book.daysOf(r)
            if (mine.isEmpty()) Caption("No days yet")
            mine.forEach { day ->
                val plans = book.plansOf(day)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) { Text(day.name, color = Ink, fontSize = 15.sp); Caption(if (plans.isEmpty()) "No exercises yet" else plans.map { it.exercise }.distinct().let { l -> l.take(3).joinToString { plainName(it).ifEmpty { it } } + if (l.size > 3) " and ${l.size - 3} more" else "" }) }
                    if (plans.isNotEmpty()) QuietButton("Start") { keep { w.dao.insert(planSets(plans, w.sets, "$today", w.movements)) }; w.openLog() }
                }
            }
        }
    }
    QuietButton(if (book.routines.isEmpty()) "Create a Routine" else "Edit Routines", Modifier.fillMaxWidth(), icon = Ico.Pencil, onClick = w.openRoutines)
    if (making) NewProgramPanel(book, { making = false }) { p, d -> keep { track.createProgram(p, d) } }
    deleting?.let { p -> ConfirmPanel("Delete ${p.name}?", "Your routines and workouts stay.", "Delete", { deleting = null }) { keep { track.deleteProgram(p.id) } } }
    editing?.let { d ->
        var routine by remember(d) { mutableIntStateOf(book.days.indexOfFirst { it.id == d.routineDayId }.coerceAtLeast(0)) }
        var phase by remember(d) { mutableStateOf(d.phase) }; var target by remember(d) { mutableStateOf(d.target) }
        Panel("Week ${d.week}", { editing = null }, listOfNotNull("Cancel" to { editing = null }, if (d.id > 0) "Rest Day" to { keep { track.deleteProgramDay(d) }; editing = null } else null, "Save" to {
            book.days.getOrNull(routine)?.let { r -> d.copy(routineDayId = r.id, phase = phase, target = target.trim()).let { n -> keep { if (n.id == 0L) track.addProgramDays(listOf(n)) else track.updateProgramDay(n) } } }; editing = null })) {
            Picker(book.days.map { day -> "${book.routines.firstOrNull { it.id == day.routineId }?.name ?: "Routine"}, ${day.name}" }, routine) { routine = it }
            Text("Phase", color = Muted, fontSize = 14.sp); Picker(programPhases.map { it.ifEmpty { "None" } }, programPhases.indexOf(phase).coerceAtLeast(0)) { phase = programPhases[it] }
            Entry(target, { target = it.take(120) }, "Target, such as one more rep")
            if (phase == DELOAD) Caption("A deload plans half the sets at 90% of the weight. You can still change everything in the log.")
        }
    }
}

@Composable
private fun NewProgramPanel(book: Book, close: () -> Unit, save: (Program, List<ProgramDay>) -> Unit) {
    var name by remember { mutableStateOf("") }; var weeks by remember { mutableStateOf("8") }; var every by remember { mutableIntStateOf(1) }
    val routines = book.routines.filter { book.daysOf(it).isNotEmpty() }
    var routine by remember { mutableIntStateOf(0) }
    var on by remember { mutableStateOf(setOf(1, 3, 5)) }
    val n = weeks.trim().toIntOrNull()?.takeIf { it in 1..26 }
    val gaps = listOf(0, 4, 5, 6, 8)
    Panel("New Program", close, listOf("Cancel" to close, "Create" to if (n == null || on.isEmpty() || routines.isEmpty()) null else ({
        val r = routines[routine]; save(Program(name = name.trim().ifEmpty { r.name }, weeks = n), programDays(book.daysOf(r), on.toList(), n, gaps[every])); close()
    }))) {
        Entry(name, { name = it.take(60) }, "Name", placeholder = routines.getOrNull(routine)?.name)
        Picker(routines.map { it.name }, routine) { routine = it }
        Entry(weeks, { weeks = it }, "Weeks (1 to 26)", keyboard = KeyboardType.Number)
        Text("Training days", color = Muted, fontSize = 14.sp); Chips("Mon Tue Wed Thu Fri Sat Sun".split(" "), { it + 1 in on }) { i -> on = if (i + 1 in on) on - (i + 1) else on + (i + 1) }
        Text("Deload", color = Muted, fontSize = 14.sp); Picker(gaps.map { if (it == 0) "None" else "Every $it weeks" }, every) { every = it }
        Caption("The routine's days take turns on these weekdays. You can change every single day afterwards.")
    }
}
