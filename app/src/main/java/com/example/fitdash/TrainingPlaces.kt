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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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
import kotlin.math.abs
import kotlin.math.roundToInt

// ---- The muscle map ----

private fun iconOf(s: VolumeState) = when (s) { VolumeState.NONE -> Ico.Close; VolumeState.UNDER -> Ico.Down; VolumeState.IN -> Ico.Check; VolumeState.OVER -> Ico.Up }

/** What the colors mean, with a sign and the sets for each, so nobody has to tell them apart by color. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VolumeLegend(r: VolumeRules) = FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    listOf(VolumeState.UNDER to "Under ${r.low} sets", VolumeState.IN to "${r.low} to ${r.high}", VolumeState.OVER to "Over ${r.high}").forEach { (s, range) ->
        Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "${s.label}: $range" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(18.dp).clip(CircleShape).background(volumeColor(s, fill = true)), contentAlignment = Alignment.Center) { Icon24(iconOf(s), null, textOn(volumeColor(s, fill = true)), 11.dp, pen = 3f) }
            Text(range, color = Muted, fontSize = 13.sp)
        }
    }
}

fun volumeRules(c: Context): VolumeRules = prefs(c).let { p -> VolumeRules(p.getString("volume_low", null)?.toIntOrNull()?.takeIf { it in 1..40 } ?: 10, p.getString("volume_high", null)?.toIntOrNull()?.takeIf { it in 2..60 } ?: 20, p.getString("volume_half", null)?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: 0.5, p.getBoolean("volume_hard", false)) }

/** What a tap on the map leads to: the muscle, or all of them again when it was chosen already. */
fun tapped(now: Muscle?, muscle: Muscle): Muscle? = if (now == muscle) null else muscle

/** How a week's training is spread, how hard it was, and what came of it. */
@Composable
fun AnalysisSection(w: World, from: LocalDate) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val to = from.plusDays(6)
    var rules by remember { mutableStateOf(volumeRules(context)) }
    var chosen by rememberSaveable { mutableStateOf<Muscle?>(null) }
    var back by rememberSaveable { mutableStateOf(false) }
    var opened by remember { mutableStateOf(false) }
    val sets = remember(w.sets, from, rules, OwnMuscles.all) { muscleVolume(w.sets, from, to, rules) }
    val colors = remember(sets, rules, Look.now) { volumeColors(sets, rules) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    fun count(n: Double) = "${fmt(tenth(n))} ${if (n == 1.0) "set" else "sets"}"
    val light = remember(sets, rules) { lightVolume(sets, rules) }
    fun words(plate: List<Muscle>) = plate.joinToString(". ") { m -> sets.getValue(m).let { n -> "${m.label}, ${count(n)}, ${volumeState(n, rules).label.lowercase()}" } }
    val tap = { plate: List<Muscle> -> chosen = tapped(chosen, plate.toPick(chosen, colors)) }
    Group {
        // Tall enough to see the muscles, and on a phone low enough for what a tap brings up to show below it
        val tall = (LocalConfiguration.current.screenHeightDp * if (wide) 0.60f else 0.47f).coerceIn(320f, 720f).dp
        if (!wide) Segments(listOf("Front", "Back"), if (back) 1 else 0, compact = true) { back = it == 1 }
        Box(Modifier.fillMaxWidth()) {
            if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { listOf(false, true).forEach { b ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) { BodyFigure(b, colors, chosen, ::words, Modifier.height(tall), light, tap); Caption(if (b) "Back" else "Front") } } }
            else {
                Crossfade(back, Modifier.fillMaxWidth(), tween(220), "side") { b -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { BodyFigure(b, colors, chosen, ::words, Modifier.height(tall), light, tap) } }
                // The other side waits in the corner, in its colors, and a tap turns the body around
                Column(Modifier.align(Alignment.BottomEnd).clip(SmallShape).clickable(role = Role.Button) { back = !back }.semantics { contentDescription = if (back) "Show the front" else "Show the back" }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    MiniSide(!back, colors, 82.dp); Text(if (back) "Front" else "Back", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
            if (chosen != null) Row(Modifier.align(Alignment.TopStart).clip(ButtonShape).background(FieldBg).border(1.dp, Line, ButtonShape).clickable(role = Role.Button) { chosen = null }.heightIn(min = 38.dp).padding(start = 12.dp, end = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("All Muscles", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium); Icon24(Ico.Close, null, Muted, 14.dp)
            }
        }
        val m = chosen
        if (m == null) VolumeLegend(rules)
        else {
            val n = sets.getValue(m); val state = volumeState(n, rules)
            Rule()
            // Where two muscles share a plate, both are one tap away
            val plate = listOf(back, !back).firstNotNullOfOrNull { b -> BodySide.of(b).plates.firstOrNull { m in it && it.size > 1 } }
            if (plate != null) Segments(plate.map { it.label }, plate.indexOf(m), compact = true) { chosen = plate[it] }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(m.label, color = Ink, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold); Text("${count(n)} ${weekWords(from)}", color = Muted, fontSize = 14.sp) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Icon24(iconOf(state), null, volumeColor(state), 16.dp); Text(state.label, color = volumeColor(state), fontSize = 14.sp, fontWeight = FontWeight.Medium) }
            }
            Bar((n / rules.high).toFloat(), volumeColor(state, fill = true), Modifier.fillMaxWidth().height(8.dp))
            MoreRow("Exercises & History" to { opened = true })
        }
    }
    w.desk?.let { CoachCard(it, listOf(Mode.Workout)) }
    val shown = chosen
    if (shown != null) Group {
        CardHead("What Trained It", Pink)
        val mine = remember(w.sets, from, shown, rules, OwnMuscles.all) { w.sets.filter { s -> s.date >= "$from" && s.date <= "$to" && working(s, rules) && shown in musclesOf(s.exercise, s.category).all }.groupBy { it.exercise }.toList().sortedByDescending { it.second.size } }
        if (mine.isEmpty()) Caption("Nothing did ${weekWords(from)}.")
        mine.forEach { (name, l) -> Fact(plainName(name).ifEmpty { name }, "${count(l.size.toDouble())}${if (shown in musclesOf(name, l.first().category).primary) "" else ", helping"}") }
    }
    else Group {
        CardHead("Sets per Muscle", Pink)
        var whole by rememberSaveable { mutableStateOf(false) }
        sets.toList().sortedByDescending { it.second }.take(if (whole) 18 else 6).forEach { (m, n) ->
            val state = volumeState(n, rules)
            Column(Modifier.clip(SmallShape).clickable(onClickLabel = "Show ${m.label}") { chosen = m; if (back && !m.back || !back && !m.front) back = !back; opened = true }.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Text(m.label, Modifier.weight(1f), color = if (n == 0.0) Muted else Ink, fontSize = 15.sp); if (n > 0) Icon24(iconOf(state), state.label, volumeColor(state), 15.dp); Text(fmt(tenth(n)), color = if (n == 0.0) Muted else Ink, fontSize = 15.sp) }
                Bar((n / rules.high).toFloat(), volumeColor(state, fill = true), Modifier.fillMaxWidth().height(4.dp))
            }
        }
        var counting by remember { mutableStateOf(false) }
        MoreRow((if (whole) "Show Less" else "Show All Muscles") to { whole = !whole }, "How It's Counted" to { counting = true })
        if (counting) Panel("How Sets Are Counted", { counting = false }) {
            var low by remember { mutableStateOf("${rules.low}") }; var high by remember { mutableStateOf("${rules.high}") }
            fun save(key: String, value: String) { prefs(context).edit().putString(key, value).apply(); rules = volumeRules(context) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(low, { low = it; save("volume_low", it.trim()) }, "Target from", Modifier.weight(1f), KeyboardType.Number); Entry(high, { high = it; save("volume_high", it.trim()) }, "Target to", Modifier.weight(1f), KeyboardType.Number) }
            Text("A set for a helping muscle counts as", color = Muted, fontSize = 14.sp)
            val halves = listOf(0.0, 0.25, 0.5, 1.0)
            Segments(halves.map { fmt(it) }, halves.indexOf(rules.half), compact = true) { save("volume_half", "${halves[it]}") }
            CheckRow("Only sets of RPE 6 or harder", rules.hardOnly, "Sets without a rating still count") { prefs(context).edit().putBoolean("volume_hard", it).apply(); rules = volumeRules(context) }
            Caption("Warm-ups never count. 10 to 20 sets a week is a common range for building muscle, not a rule. Which muscles an exercise works goes by its name, unless you set them yourself under Exercise Muscles in Settings. The neck, shins and hands on the map aren't counted.")
        }
    }
    val spread = remember(w.sets, from, rules, OwnMuscles.all) { balance(w.sets, from, to, rules) }
    if (spread.values.sum() > 0) Group {
        CardHead("Balance", Violet)
        balanceWords(spread)?.let { Text(it, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
        val most = spread.values.max()
        spread.forEach { (k, n) -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text(k.label, Modifier.width(44.dp), color = Muted, fontSize = 14.sp); Bar(n / most.toFloat(), when (k) { Work.PUSH -> Pink; Work.PULL -> Blue; Work.LEGS -> Teal; Work.CORE -> Gold }, Modifier.weight(1f).height(9.dp)); Text("$n", Modifier.width(26.dp), color = Ink, fontSize = 14.sp, textAlign = TextAlign.End) } }
        // What's been left out lately says nothing about a week further back
        val quiet = remember(w.sets, rules, from, OwnMuscles.all) { if (from == startOfWeek(today)) neglected(w.sets, today, rules) else emptyList() }
        if (quiet.isNotEmpty()) { Rule(); Text(if (quiet.size > 6) "Most muscles got little work in the last two weeks" else "Little work in two weeks: ${quiet.joinToString { it.label.lowercase() }}", color = Orange, fontSize = 14.sp, lineHeight = 20.sp) }
    }

    // These look at the time until now, whichever week is open above
    AreaTitle("Right Now")
    val (load, advice, _) = rememberLoad(w)
    Group {
        CardHead("Load & Recovery", Pink)
        Text(loadWords(load.last().ratio), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Bars((27 downTo 0).map { d -> load.getOrNull(load.lastIndex - d)?.short?.takeIf { it > 0 } }, Pink, load.last().long.takeIf { it > 0 }, "Pounds lifted a day, over the last four weeks")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Icon24(if (advice.worthIt) Ico.Alert else Ico.Check, null, if (advice.worthIt) Orange else Green, 17.dp); Text(if (advice.worthIt) "An easier week may help: ${advice.signs.first().replaceFirstChar { it.lowercase() }}" else "No reason for a deload right now", Modifier.weight(1f), color = Ink, fontSize = 14.sp, lineHeight = 20.sp) }
        MoreRow("Open Load & Recovery" to { w.go(Place.LOAD) })
    }
    val steady = remember(w.sets, w.t.gym) { consistency(w.sets, w.t.gym, today) }
    Group {
        CardHead("Consistency", Teal)
        Big("${steady.thisWeek} of ${w.t.gym}", "workouts this week", if (steady.thisWeek >= w.t.gym) Green else Ink)
        val trained = remember(w.sets) { w.sets.filter { it.done }.map { it.date }.toSet() }
        Bars((11 downTo 0).map { a -> startOfWeek(today).minusWeeks(a.toLong()).let { s -> (0L..6L).count { "${s.plusDays(it)}" in trained }.toDouble().takeIf { it > 0 } } }, Teal, w.t.gym.toDouble(), "Workouts each week")
        Caption("Streak: ${if (steady.current == 1) "1 week" else "${steady.current} weeks"} at your goal, longest ${steady.longest}")
        MoreRow("Open Consistency" to { w.go(Place.CONSISTENCY) })
    }
    val won = remember(w.sets) { recordHistory(w.sets).sortedWith(compareByDescending<SetEntry> { it.date }.thenByDescending { it.weight }) }
    Group {
        CardHead("Latest Records", Gold)
        if (won.isEmpty()) Caption("The first day of an exercise sets the mark, so records start with the second.")
        won.distinctBy { it.exercise to it.date }.take(4).forEach { x -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) { Icon24(Ico.Trophy, null, Gold, 16.dp); Column(Modifier.weight(1f)) { Text(plainName(x.exercise).ifEmpty { x.exercise }, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); Caption(dayTitle(LocalDate.parse(x.date))) }; Text("${fmt(x.weight)} lbs × ${x.reps}", color = Ink, fontSize = 15.sp) } }
        MoreRow("All Records" to { w.go(Place.RECORDS) })
    }
    chosen?.takeIf { opened }?.let { m -> MusclePanel(w, m, sets.getValue(m), from, rules) { opened = false } }
}

/** Everything about one muscle: this week, the last twelve, and the exercises that work it. */
@Composable
private fun MusclePanel(w: World, m: Muscle, now: Double, from: LocalDate, rules: VolumeRules, close: () -> Unit) {
    val today = LocalDate.now()
    val mine = remember(w.sets, m, OwnMuscles.all) { w.sets.filter { s -> working(s, rules) && m in musclesOf(s.exercise, s.category).all } }
    val kept by remember { w.dao.exercises() }.collectAsState(emptyList())
    Panel(m.label, close, sheet = true) {
        Caption(m.anatomy)
        volumeState(now, rules).let { Fact(weekWords(from).replaceFirstChar { c -> c.uppercase() }, "${fmt(tenth(now))} sets, ${it.label.lowercase()}", volumeColor(it)) }
        Fact("Last trained", mine.maxOfOrNull { it.date }?.let { dayTitle(LocalDate.parse(it)) } ?: "Not yet")
        CardHead("Last 12 Weeks", Pink)
        Bars((11 downTo 0).map { a -> startOfWeek(today).minusWeeks(a.toLong()).let { s -> muscleVolume(mine, s, s.plusDays(6), rules).getValue(m).takeIf { it > 0 } } }, Pink, rules.low.toDouble(), "Weekly sets for ${m.label}")
        listOf("Works it directly" to true, "Works it along the way" to false).forEach { (title, main) ->
            val list = library(w.sets, kept).filter { l -> musclesOf(l.name, l.category).let { if (main) m in it.primary else m in it.secondary } }
            if (list.isNotEmpty()) {
                Rule(); CardHead(title)
                list.map { l -> l to mine.filter { it.exercise == l.name } }.sortedByDescending { it.second.size }.take(8).forEach { (l, s) ->
                    val best = s.filter { it.date > "${today.minusDays(28)}" && it.weight > 0 }.maxOfOrNull { it.e1rm }; val before = s.filter { it.date <= "${today.minusDays(28)}" && it.weight > 0 }.maxOfOrNull { it.e1rm }
                    Fact(plainName(l.name), if (s.isEmpty()) "Not done yet" else if (best != null && before != null) "best 1RM ${signed(best - before, "lbs")}" else plural(s.map { it.date }.distinct().size, "day"), if (best != null && before != null && best > before) Green else Muted)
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
                Column(Modifier.weight(1f)) { Text(plainName(s.exercise).ifEmpty { s.exercise }, color = Ink, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis); Caption(dayTitle(LocalDate.parse(s.date)) + if (s.sessionRole.tired) ", while tired" else "") }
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
    open?.let { d -> DayPanel(d, w.sets, trophies(w.sets), null, w.movements, { s, role -> keep { tag(w.dao, s, role) } }) { open = null } }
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
fun CardioPlace(w: World, monday: LocalDate, adding: Boolean, add: (Boolean) -> Unit) {
    val context = LocalContext.current
    val sync = remember { database(context).sync() }
    val stored by remember { sync.activities() }.collectAsState(emptyList())
    val miles = miles(context)
    var editing by remember { mutableStateOf<PastActivity?>(null) }
    var kind by rememberSaveable { mutableStateOf<CardioKind?>(null) }
    val today = LocalDate.now()
    val all = remember(stored, w.day.activities) { allCardio(stored, w.day.activities) }
    val sunday = monday.plusDays(6)
    val week = all.filter { it.date >= "$monday" && it.date <= "$sunday" }
    val new = { editing = PastActivity(date = "${minOf(sunday, today)}", name = CardioKind.RUN.label, minutes = 0) }
    LaunchedEffect(adding) { if (adding) { new(); add(false) } }
    if (all.isEmpty()) Empty(Ico.Bolt, "No cardio yet", "Runs, rides, swims and more, with pace and records. Add one yourself, or turn on Show Cardio Tracking in Settings to see what your watch and other apps put into Health Connect.", "Add an Activity") { new() }
    else {
        Group {
            CardHead(weekTitle(monday), Teal)
            Big(duration(week.sumOf { it.minutes }), "in ${week.size} ${if (week.size == 1) "activity" else "activities"}")
            week.mapNotNull { it.distance }.takeIf { it.isNotEmpty() }?.let { Fact("Distance", distanceText(it.sum(), miles)) }
            week.forEach { a ->
                Rule()
                val facts = listOfNotNull(dayTitle(LocalDate.parse(a.date)), a.distance?.let { distanceText(it, miles) }, a.distance?.let { paceText(CardioKind.of(a.name), it, a.minutes, miles) }, a.pulse?.let { "$it bpm" }, a.kcal?.let { "${it.roundToInt()} kcal" }, a.climb?.let { "${it.roundToInt()} m up" }, a.app.ifBlank { null }).joinToString(", ")
                if (a.run >= 0) LogRow(a.name, facts, duration(a.minutes), Teal, { editing = a }) { keep { sync.deleteActivity(a) } }
                else Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(a.name, color = Ink, fontSize = 15.sp); Caption(facts) }; Text(duration(a.minutes), color = Teal, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
            }
        }
        AreaTitle("All Time")
        Group {
            CardHead("Minutes a Week", Teal)
            Bars((11 downTo 0).map { a -> startOfWeek(today).minusWeeks(a.toLong()).let { s -> all.filter { it.date >= "$s" && it.date <= "${s.plusDays(6)}" }.sumOf { it.minutes }.toDouble().takeIf { it > 0 } } }, Teal, null, "Cardio minutes each week")
            Caption("The last 12 weeks")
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
        MoreRow((if (miles) "Shown in Miles" else "Shown in Kilometers") to { w.settings(SettingsPage.UNITS) })
    }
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
