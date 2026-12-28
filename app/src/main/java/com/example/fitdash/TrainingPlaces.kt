package com.example.fitdash

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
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

/** One muscle on one side of a figure that's 100 wide and 190 high. The other side is the mirror image. */
private class Spot(val muscle: Muscle, val x: Float, val y: Float, val w: Float, val h: Float)
private val frontSpots = listOf(Spot(Muscle.TRAPS, 37f, 27f, 10f, 6f), Spot(Muscle.SIDE_DELTS, 21f, 34f, 6f, 13f), Spot(Muscle.FRONT_DELTS, 27.5f, 32f, 9f, 13f), Spot(Muscle.CHEST, 37f, 35f, 12.4f, 15f), Spot(Muscle.BICEPS, 20.5f, 49f, 8f, 18f),
    Spot(Muscle.FOREARMS, 16.5f, 69f, 8f, 22f), Spot(Muscle.ABS, 43.5f, 53f, 5.9f, 31f), Spot(Muscle.OBLIQUES, 35.5f, 55f, 7f, 25f), Spot(Muscle.QUADS, 31f, 92f, 11.5f, 42f), Spot(Muscle.ADDUCTORS, 43.4f, 94f, 5.4f, 25f), Spot(Muscle.CALVES, 33f, 143f, 8f, 29f))
private val backSpots = listOf(Spot(Muscle.TRAPS, 39f, 26f, 10.4f, 17f), Spot(Muscle.SIDE_DELTS, 21f, 35f, 5.5f, 12f), Spot(Muscle.REAR_DELTS, 27f, 32f, 10.5f, 11f), Spot(Muscle.TRICEPS, 20f, 49f, 9f, 18f), Spot(Muscle.FOREARMS, 16.5f, 69f, 8f, 22f),
    Spot(Muscle.UPPER_BACK, 36f, 44.5f, 13.4f, 11f), Spot(Muscle.LATS, 34f, 57f, 13f, 19f), Spot(Muscle.LOWER_BACK, 42.5f, 77f, 6.8f, 12f), Spot(Muscle.GLUTES, 34f, 91f, 15f, 17f), Spot(Muscle.HAMSTRINGS, 32f, 110f, 12.5f, 30f), Spot(Muscle.CALVES, 32.5f, 144f, 10f, 27f))

/** The muscle under a point, with a little room around the small ones. */
private fun spotAt(spots: List<Spot>, x: Float, y: Float): Muscle? { val side = if (x > 50) 100 - x else x
    return spots.filter { side >= it.x - 1.5f && side <= it.x + it.w + 1.5f && y >= it.y - 1.5f && y <= it.y + it.h + 1.5f }.minByOrNull { abs(side - it.x - it.w / 2) / it.w + abs(y - it.y - it.h / 2) / it.h }?.muscle }

@Composable
private fun Figure(back: Boolean, color: (Muscle) -> Color, chosen: Muscle?, modifier: Modifier, pick: (Muscle) -> Unit) {
    val spots = if (back) backSpots else frontSpots
    val body = Track; val edge = Ink
    val latest by rememberUpdatedState(pick)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(100f / 190f).semantics { contentDescription = if (back) "Muscles from behind" else "Muscles from the front" }
            .pointerInput(back) { detectTapGestures { p -> spotAt(spots, p.x / size.width * 100, p.y / size.width * 100)?.let { latest(it) } } }) {
            val u = size.width / 100
            fun box(x: Float, y: Float, w: Float, h: Float, c: Color, round: Float) = drawRoundRect(c, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(round * u))
            drawCircle(body, 8.5f * u, Offset(50 * u, 12 * u)); box(45.5f, 19f, 9f, 9f, body, 3f)
            box(32f, 27f, 36f, 66f, body, 9f); box(33f, 80f, 34f, 22f, body, 8f)
            for (s in listOf(false, true)) {
                fun side(x: Float, w: Float) = if (s) 100 - x - w else x
                box(side(19.5f, 11f), 31f, 11f, 38f, body, 5.5f); box(side(15.5f, 10f), 64f, 10f, 30f, body, 5f); box(side(14.5f, 8f), 92f, 8f, 11f, body, 4f)
                box(side(30f, 19f), 90f, 19f, 50f, body, 8f); box(side(31.5f, 12f), 136f, 12f, 42f, body, 6f); box(side(29f, 14f), 175f, 14f, 8f, body, 4f)
                spots.forEach { m ->
                    val at = Offset(side(m.x, m.w) * u, m.y * u); val round = CornerRadius(minOf(m.w, m.h) * 0.42f * u)
                    drawRoundRect(color(m.muscle), at, Size(m.w * u, m.h * u), round)
                    if (m.muscle == chosen) drawRoundRect(edge, at, Size(m.w * u, m.h * u), round, Stroke(1.6.dp.toPx()))
                }
            }
        }
        Text(if (back) "Back" else "Front", color = Muted, fontSize = 13.sp)
    }
}

fun volumeRules(c: Context): VolumeRules = prefs(c).let { p -> VolumeRules(p.getString("volume_low", null)?.toIntOrNull()?.takeIf { it in 1..40 } ?: 10, p.getString("volume_high", null)?.toIntOrNull()?.takeIf { it in 2..60 } ?: 20, p.getString("volume_half", null)?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: 0.5, p.getBoolean("volume_hard", false)) }

@Composable
fun MusclesPlace(w: World) {
    val context = LocalContext.current
    val today = LocalDate.now()
    var rules by remember { mutableStateOf(volumeRules(context)) }
    var ago by rememberSaveable { mutableIntStateOf(0) }
    var chosen by remember { mutableStateOf<Muscle?>(null) }
    val from = startOfWeek(today).minusWeeks(ago.toLong())
    val sets = remember(w.sets, ago, rules) { muscleVolume(w.sets, from, from.plusDays(6), rules) }
    fun tone(n: Double) = if (n <= 0) lerp(Track, CardBg, 0.35f) else if (n < rules.low) lerp(Track, fillOf(Gold), (0.35f + 0.5f * (n / rules.low).toFloat())) else if (n <= rules.high) fillOf(Green) else fillOf(Orange)
    Row(Modifier.fillMaxWidth().barRow(), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ico.Left, "Week before") { ago++ }
        Text(if (ago == 0) "This Week" else if (ago == 1) "Last Week" else "Week of ${from.format(DateTimeFormatter.ofPattern("MMM d"))}", Modifier.weight(1f), color = Ink, fontSize = 17.sp, textAlign = TextAlign.Center)
        IconBtn(Ico.Right, "Week after", if (ago > 0) Ink else Faint) { if (ago > 0) ago-- }
    }
    Group {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { listOf(false, true).forEach { back -> Figure(back, { tone(sets.getValue(it)) }, chosen, Modifier.weight(1f)) { chosen = it } } }
        Caption("Tap a muscle. Gold is under ${rules.low} sets, green is ${rules.low} to ${rules.high}, and orange is above.")
    }
    Group {
        CardHead("Sets per Muscle", Pink)
        sets.toList().sortedByDescending { it.second }.forEach { (m, n) ->
            Column(Modifier.clip(SmallShape).clickable(onClickLabel = "Show ${m.label}") { chosen = m }.padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { Fact(m.label, fmt(tenth(n)), if (n == 0.0) Muted else if (n in rules.low.toDouble()..rules.high.toDouble()) Green else Ink); Bar((n / rules.high).toFloat(), if (n > rules.high) Orange else if (n >= rules.low) Green else Gold, Modifier.fillMaxWidth().height(5.dp)) }
        }
    }
    val quiet = remember(w.sets, rules) { neglected(w.sets, today, rules) }
    if (quiet.isNotEmpty()) Group { CardHead("Little Work in Two Weeks", Orange); Text(quiet.joinToString { it.label }, color = Ink, fontSize = 15.sp) }
    Group {
        CardHead("How Sets Are Counted")
        var low by remember { mutableStateOf("${rules.low}") }; var high by remember { mutableStateOf("${rules.high}") }
        fun save(key: String, value: String) { prefs(context).edit().putString(key, value).apply(); rules = volumeRules(context) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(low, { low = it; save("volume_low", it.trim()) }, "Target from", Modifier.weight(1f), KeyboardType.Number); Entry(high, { high = it; save("volume_high", it.trim()) }, "Target to", Modifier.weight(1f), KeyboardType.Number) }
        Text("A set for a helping muscle counts as", color = Muted, fontSize = 14.sp)
        val halves = listOf(0.0, 0.25, 0.5, 1.0)
        Segments(halves.map { fmt(it) }, halves.indexOf(rules.half), compact = true) { save("volume_half", "${halves[it]}") }
        CheckRow("Only sets of RPE 6 or harder", rules.hardOnly, "Sets without a rating still count") { prefs(context).edit().putBoolean("volume_hard", it).apply(); rules = volumeRules(context) }
        Caption("Warm-ups never count. 10 to 20 sets a week is a common range for building muscle, not a rule. Which muscles an exercise works goes by its name.")
    }
    chosen?.let { m ->
        val mine = remember(w.sets, m) { w.sets.filter { s -> working(s, rules) && m in musclesOf(s.exercise, s.category).all } }
        Panel(m.label, { chosen = null }) {
            Fact("This week", "${fmt(tenth(sets.getValue(m)))} sets", if (sets.getValue(m) >= rules.low) Green else Gold)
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

@Composable
fun LoadPlace(w: World) {
    val today = LocalDate.now()
    val track = rememberTrack()
    val daily by remember { track.daily() }.collectAsState(emptyList())
    val load = remember(w.sets) { trainingLoad(w.sets, today) }
    val last = load.last()
    val by = remember(daily) { daily.groupBy { it.kind }.mapValues { (_, l) -> l.map { Point(LocalDate.parse(it.date), it.value) } } }
    val sleep = (by[TrackKind.SLEEP].orEmpty().associate { it.date to it.value.roundToInt() } + (w.day.sleepDays.reversed().mapIndexed { i, m -> today.minusDays(i.toLong()) to m }.filter { it.second > 0 }))
    val advice = remember(w.sets, daily) { deloadAdvice(w.sets, today, (6 downTo 0).map { sleep[today.minusDays(it.toLong())] ?: 0 }, w.t.sleepMin, by[CheckIn.SORENESS.key].orEmpty().filter { it.date > today.minusDays(7) }.map { it.value.roundToInt() }, baseline(by[TrackKind.RESTING].orEmpty(), today)?.let { b -> b.usual?.let { b.week to it } }) }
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
    fun nameOf(d: ProgramDay) = book.days.firstOrNull { it.id == d.routineDayId }?.let { day -> listOfNotNull(book.routines.firstOrNull { it.id == day.routineId }?.name, day.name).joinToString(", ") } ?: "Deleted routine day"
    /** Its exercises go into today's workout unticked, as when a routine is started from the log. */
    fun start(d: ProgramDay) { keep {
        val routine = book.days.firstOrNull { it.id == d.routineDayId } ?: return@keep
        w.dao.insert(setsForPhase(planSets(book.plansOf(routine), w.sets, "$today", w.movements), d.phase)); track.updateProgramDay(d.copy(done = "$today"))
    }; w.openLog() }

    val active = programs.firstOrNull { it.active }
    active?.start?.let { LocalDate.parse(it) }?.let { begin ->
        val mine = days.filter { it.programId == active.id }
        val week = daysBetween(begin, today) / 7 + 1
        val due = mine.filter { it.done == null && programDate(begin, it) <= today }.maxByOrNull { programDate(begin, it) }
        val next = mine.filter { it.done == null && programDate(begin, it) > today }.minByOrNull { programDate(begin, it) }
        Group {
            CardHead(active.name, Pink)
            Big(if (week < 1) "Starts ${dayTitle(begin)}" else if (week > active.weeks) "Finished" else "Week $week of ${active.weeks}")
            Bar(mine.count { it.done != null } / mine.size.coerceAtLeast(1).toFloat(), Pink); Caption("${mine.count { it.done != null }} of ${mine.size} workouts done")
            if (due != null) { Text(nameOf(due) + if (due.phase.isEmpty()) "" else " • ${due.phase}", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium); if (due.target.isNotBlank()) Caption(due.target); Caption("Planned for ${dayTitle(programDate(begin, due))}"); MainButton("Start This Workout", Modifier.fillMaxWidth(), Pink) { start(due) } }
            else if (next != null) Caption("Next: ${nameOf(next)}, ${dayTitle(programDate(begin, next))}")
        }
    }
    if (programs.isEmpty()) Group { Text("A program puts your routines on a calendar for several weeks, with phases and easier weeks. Your routines stay as they are and still work by themselves.", color = Muted, fontSize = 15.sp, lineHeight = 21.sp) }
    programs.forEach { p ->
        val mine = days.filter { it.programId == p.id }
        Group {
            ActionTitle(p.name, "${p.weeks} weeks, ${mine.size} workouts" + if (p.active) ", running" else "") { open = if (open == p.id) null else p.id }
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
    MainButton("New Program", Modifier.fillMaxWidth()) { if (book.days.isEmpty()) toast(context, "Make a routine in the workout log first") else making = true }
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
