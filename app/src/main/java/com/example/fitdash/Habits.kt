package com.example.fitdash

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt

/* Water, fasting, mood, the daily check-in, caffeine and medication. */

// ---- Water, stored in milliliters and shown in your unit ----

private const val OUNCE = 29.5735
fun ounces(c: Context) = prefs(c).getString("water_unit", "ml") == "oz"
fun waterText(c: Context, ml: Double): String = if (ounces(c)) "${fmt(tenth(ml / OUNCE))} fl oz" else if (ml >= 1000) "${fmt(Math.round(ml / 10) / 100.0)} L" else "${fmt(Math.round(ml).toDouble())} ml"
/** "0.5 / 2 L", as short as it gets. */
fun waterShort(c: Context, had: Double, goal: Double): String = if (ounces(c)) "${Math.round(had / OUNCE)} / ${Math.round(goal / OUNCE)} oz" else "${fmt(Math.round(had / 10) / 100.0)} / ${fmt(Math.round(goal / 10) / 100.0)} L"
fun cupShort(c: Context, ml: Double): String = if (ounces(c)) "${fmt(tenth(ml / OUNCE))} oz" else "${Math.round(ml)}"
fun waterGoal(c: Context): Double = prefs(c).getString("water_goal", null)?.toDoubleOrNull()?.takeIf { it in 200.0..10_000.0 } ?: 2000.0
/** Your glasses and bottles, smallest first. Never empty. */
fun waterCups(c: Context): List<Double> = prefs(c).getString("water_cups", null)?.split(";")?.mapNotNull { it.toDoubleOrNull() }?.filter { it in 10.0..5000.0 }?.distinct()?.sorted()?.takeIf { it.isNotEmpty() } ?: listOf(250.0, 500.0, 750.0)

suspend fun addWater(c: Context, ml: Double, date: LocalDate = LocalDate.now()) {
    if (ml !in 1.0..5000.0) return
    database(c).track().add(Tracked(kind = TrackKind.WATER, date = "$date", at = momentOn(date), value = ml))
    HabitWidgets.refresh(c)
}
suspend fun waterToday(c: Context): Double = LocalDate.now().toString().let { d -> database(c).track().sinceNow(TrackKind.WATER, d).filter { it.date == d }.sumOf { it.value } }

@Composable
fun WaterPlace(date: LocalDate) {
    val context = LocalContext.current
    val track = rememberTrack()
    val today = LocalDate.now()
    val all by remember { track.since(TrackKind.WATER, "${today.minusYears(1)}") }.collectAsState(emptyList())
    var edits by remember { mutableIntStateOf(0) }
    var custom by remember { mutableStateOf(false) }
    val goal = remember(edits) { waterGoal(context) }
    val cups = remember(edits) { waterCups(context) }
    val ounces = remember(edits) { ounces(context) }
    val mine = all.filter { it.date == "$date" }
    val sum = mine.sumOf { it.value }
    val byDay = remember(all) { all.groupBy { it.date }.mapValues { (_, l) -> l.sumOf { it.value } } }
    Group {
        Big(waterText(context, sum), "of ${waterText(context, goal)}", if (sum >= goal) Green else Ink)
        Bar((sum / goal).toFloat(), Blue)
        Caption(if (sum >= goal) "Target reached" else "${waterText(context, goal - sum)} to go")
        Chips(cups.map { "+ ${waterText(context, it)}" } + "Other") { i -> if (i == cups.size) custom = true else keep { addWater(context, cups[i], date) } }
        if (mine.isNotEmpty()) { Rule(); mine.asReversed().forEach { w -> LogRow(waterText(context, w.value), clockOf(w.at)) { keep { track.delete(w); HabitWidgets.refresh(context) } } } }
    }
    Group {
        CardHead("Last 30 Days", Blue)
        Bars((29 downTo 0).map { byDay["${today.minusDays(it.toLong())}"] }, Blue, goal, "Water each day")
        val days = (0..29).mapNotNull { byDay["${today.minusDays(it.toLong())}"] }
        Caption(if (days.isEmpty()) "Nothing logged yet." else "${waterText(context, days.average())} on an average day with water logged. Target reached on ${days.count { it >= goal }} of ${days.size}.")
    }
    Group {
        CardHead("Target & Containers")
        Segments(listOf("Milliliters", "Fluid ounces"), if (ounces) 1 else 0, compact = true) { prefs(context).edit().putString("water_unit", if (it == 1) "oz" else "ml").apply(); edits++ }
        key(ounces) {
            fun shown(ml: Double) = fmt(if (ounces) tenth(ml / OUNCE) else Math.round(ml).toDouble())
            fun ml(text: String) = number(text)?.let { if (ounces) it * OUNCE else it }
            var target by remember { mutableStateOf(shown(goal)) }
            Entry(target, { target = it; ml(it)?.takeIf { x -> x in 200.0..10_000.0 }?.let { x -> prefs(context).edit().putString("water_goal", "$x").apply(); edits++; HabitWidgets.refresh(context) } }, "Daily target (${if (ounces) "fl oz" else "ml"})", keyboard = KeyboardType.Decimal)
            var sizes by remember { mutableStateOf(cups.joinToString(", ") { shown(it) }) }
            Entry(sizes, { sizes = it; it.split(",").mapNotNull { x -> ml(x) }.filter { x -> x in 10.0..5000.0 }.takeIf { l -> l.isNotEmpty() }?.let { l -> prefs(context).edit().putString("water_cups", l.joinToString(";")).apply(); edits++; HabitWidgets.refresh(context) } }, "Quick-add sizes, with commas")
        }
        Caption("How much you need depends on your size, the weather and how active you are. The first size is what the widget, the Quick Settings tile and the reminder add.")
    }
    if (custom) {
        var text by remember { mutableStateOf("") }
        val amount = number(text)?.let { if (ounces) it * OUNCE else it }?.takeIf { it in 1.0..5000.0 }
        Panel("Add Water", { custom = false }, listOf("Cancel" to { custom = false }, "Add" to if (amount == null) null else ({ keep { addWater(context, amount, date) }; custom = false }))) { Entry(text, { text = it }, "Amount (${if (ounces) "fl oz" else "ml"})", keyboard = KeyboardType.Decimal) }
    }
}

// ---- Fasting ----

/** Hours of fasting. The rest of the day is for eating. */
val fastPlans = listOf(12, 14, 16, 18, 20)
/** Longer ones are for you and your doctor, so there's no timer for them here. */
const val LONGEST_FAST = 20
fun planned(c: Context): Int = prefs(c).getString("fast_goal", null)?.toIntOrNull()?.takeIf { it in 10 * 60..LONGEST_FAST * 60 } ?: (16 * 60)
fun planName(minutes: Int) = if (minutes % 60 == 0) "${minutes / 60}:${24 - minutes / 60}" else "${hm(minutes)} fast"

suspend fun startFast(c: Context, at: Long = System.currentTimeMillis()) { database(c).track().let { t -> if (t.fasting() == null) t.saveFast(Fast(start = at, goal = planned(c))) }; Reminders.schedule(c); HabitWidgets.refresh(c) }
suspend fun endFast(c: Context) { database(c).track().let { t -> t.fasting()?.let { t.saveFast(it.copy(end = System.currentTimeMillis())) } }; Reminders.schedule(c); HabitWidgets.refresh(c) }

@Composable
fun FastingPlace() {
    val context = LocalContext.current
    val track = rememberTrack()
    val all by remember { track.fasts() }.collectAsState(emptyList())
    val going = all.lastOrNull { it.end == null }
    val now = rememberSeconds(going != null)
    var goal by remember { mutableIntStateOf(planned(context)) }
    var editing by remember { mutableStateOf<Fast?>(null) }
    fun choose(minutes: Int) { goal = minutes; prefs(context).edit().putString("fast_goal", "$minutes").apply(); going?.let { g -> keep { track.saveFast(g.copy(goal = minutes)); Reminders.schedule(context) } } }
    Group {
        if (going == null) {
            CardHead("Not fasting", Gold)
            val last = all.lastOrNull { it.end != null }
            Text(last?.let { "Your last fast ended ${dayTitle(timeOf(it.end!!).toLocalDate()).lowercase()} at ${clockOf(it.end)}, after ${hm(it.minutes!!)}." } ?: "Pick a schedule and start when you've finished eating.", color = Muted, fontSize = 14.sp)
        } else {
            val gone = ((now - going.start) / 1000).coerceAtLeast(0)
            val left = going.goal * 60L - gone
            CardHead(if (left > 0) "Fasting" else "Eating window is open", if (left > 0) Gold else Green)
            fun hms(s: Long) = "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
            Big(hms(kotlin.math.abs(left)), if (left > 0) "to go" else "past your goal")
            Bar((gone / (going.goal * 60f)).coerceAtMost(1f), if (left > 0) Gold else Green)
            Fact("Started", "${dayTitle(timeOf(going.start).toLocalDate())} at ${clockOf(going.start)}")
            Fact("Fasting window ends", clockOf(going.start + going.goal * 60_000L)); Fact("Eating window until", clockOf(going.start + 86_400_000L))
        }
        Chips(fastPlans.map { "$it:${24 - it}" }, { fastPlans[it] * 60 == goal }) { choose(fastPlans[it] * 60) }
        Stepper("Your own goal (hours)", fmt(goal / 60.0), { t -> number(t)?.let { (it * 60).roundToInt() }?.takeIf { it in 600..LONGEST_FAST * 60 }?.let { choose(it) } }, KeyboardType.Decimal) { up -> choose((goal + if (up) 30 else -30).coerceIn(600, LONGEST_FAST * 60)) }
        if (going == null) MainButton("Start Fasting", Modifier.fillMaxWidth()) { keep { startFast(context) } }
        else { MainButton("End Fast", Modifier.fillMaxWidth()) { keep { endFast(context) } }; QuietButton("Change Start Time", Modifier.fillMaxWidth(), icon = Ico.Clock) { editing = going } }
        Caption("This is a timer, not a recommendation. Fasting isn't right for everyone, for example during pregnancy, with diabetes or after an eating disorder. Ask a doctor if you aren't sure, and stop when you feel unwell.")
    }
    val week = remember(all, now / 60_000) { fastWeek(all, System.currentTimeMillis()) }
    Group {
        CardHead("Last 7 Days", Gold)
        Fact("Fasts", "${week.count}"); Fact("Goal reached", "${week.hit} of ${week.count}"); Fact("Average", week.average?.let { hm(it) } ?: "–"); Fact("Longest", week.longest?.let { hm(it) } ?: "–")
    }
    val ended = all.filter { it.end != null }.asReversed()
    if (ended.isNotEmpty()) Group { CardHead("History"); ended.take(30).forEach { f -> LogRow("${dayTitle(timeOf(f.start).toLocalDate())}, ${clockOf(f.start)} to ${clockOf(f.end!!)}", "Goal ${planName(f.goal)}", hm(f.minutes!!), if (f.minutes!! >= f.goal) Green else Ink) { keep { track.deleteFast(f) } } } }
    editing?.let { f ->
        val start = timeOf(f.start)
        TimePanel("Started at", start.hour * 60 + start.minute, false, { editing = null }) { m ->
            editing = null
            if (m != null) {
                // The latest time today or yesterday that isn't in the future
                val at = LocalDate.now().atStartOfDay().plusMinutes(m.toLong()).let { if (it > java.time.LocalDateTime.now()) it.minusDays(1) else it }
                keep { track.saveFast(f.copy(start = at.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())); Reminders.schedule(context) }
            }
        }
    }
}

// ---- Mood and the check-in ----

val moods = listOf("Awful", "Bad", "Okay", "Good", "Great")
val moodColors get() = listOf(Red, Orange, Gold, Teal, Green)
suspend fun answer(track: TrackDao, date: LocalDate, kind: String, value: Int?, note: String = "") { if (value == null) track.clearDaily("$date", kind) else track.saveDaily(listOf(DailyMetric("$date", kind, value.toDouble(), note = note, at = System.currentTimeMillis()))) }

@Composable
fun MoodPlace(date: LocalDate, turn: (LocalDate) -> Unit) {
    val track = rememberTrack()
    val every by remember { track.daily() }.collectAsState(emptyList())
    val all = remember(every) { every.filter { it.kind == TrackKind.MOOD }.associateBy { LocalDate.parse(it.date) } }
    var month by remember { mutableStateOf(YearMonth.now()) }
    val mine = all[date]
    Group {
        CardHead(mine?.let { moods[it.value.roundToInt().coerceIn(1, 5) - 1] } ?: "How was the day?", Violet)
        MoodRow(date, mine?.value?.roundToInt())
        if (mine != null) key(date) {
            var note by remember { mutableStateOf(mine.note) }
            Entry(note, { note = it.take(500); val text = note; keep { answer(track, date, TrackKind.MOOD, mine.value.roundToInt(), text) } }, "Note, optional", singleLine = false)
        }
    }
    Group { MonthGrid(month, { month = it }, { d -> all[d]?.let { fillOf(moodColors[it.value.roundToInt().coerceIn(1, 5) - 1]) } }, turn) }
    Group { CardHead("Over Time", Violet); TrendChart(all.values.map { Point(LocalDate.parse(it.date), it.value) }, Violet, "Mood") { moods[it.roundToInt().coerceIn(1, 5) - 1] } }
    Caption("If low days keep piling up, talking to someone you trust or to a doctor can help.")
}

@Composable
fun CheckInPlace(date: LocalDate) {
    val track = rememberTrack()
    val every by remember { track.daily() }.collectAsState(emptyList())
    var shown by remember { mutableStateOf(CheckIn.ENERGY) }
    val mine = remember(every, date) { every.filter { it.date == "$date" }.associate { it.kind to it.value.roundToInt() } }
    Group {
        Caption("Answer what you like and skip the rest. A second tap takes an answer back. The AI Coach sees these when you ask it.")
        CheckIn.entries.forEach { q -> Five(q.label, mine[q.key], q.low, q.high, Teal) { v -> keep { answer(track, date, q.key, v) } } }
    }
    Group {
        CardHead("Over Time", Teal)
        Picker(CheckIn.entries.map { it.label }, shown.ordinal) { shown = CheckIn.entries[it] }
        key(shown) { TrendChart(remember(every, shown) { every.filter { it.kind == shown.key }.map { Point(LocalDate.parse(it.date), it.value) } }, Teal, shown.label) { "${fmt(it)} of 5" } }
    }
}

// ---- Caffeine ----

/** Usual amounts. A shop's own numbers beat these. */
private val drinks = listOf("Coffee" to 95.0, "Espresso" to 65.0, "Black Tea" to 47.0, "Green Tea" to 28.0, "Cola" to 34.0, "Energy Drink" to 80.0, "Pre-Workout" to 200.0)
fun halfLife(c: Context): Double = prefs(c).getString("caffeine_half", null)?.toDoubleOrNull()?.takeIf { it in 2.0..12.0 } ?: 5.0
fun caffeineMost(c: Context): Double = prefs(c).getString("caffeine_max", null)?.toDoubleOrNull()?.takeIf { it in 0.0..1000.0 } ?: 400.0

@Composable
fun CaffeinePlace(date: LocalDate) {
    val context = LocalContext.current
    val track = rememberTrack()
    val today = LocalDate.now()
    val all by remember { track.since(TrackKind.CAFFEINE, "${today.minusYears(1)}") }.collectAsState(emptyList())
    var half by remember { mutableStateOf(halfLife(context)) }
    var most by remember { mutableStateOf(fmt(caffeineMost(context))) }
    var adding by remember { mutableStateOf<Pair<String, Double>?>(null) }
    val minute = rememberMinute()
    val mine = all.filter { it.date == "$date" }
    val sum = mine.sumOf { it.value }
    val top = number(most) ?: 400.0
    Group {
        Big("${sum.roundToInt()} mg", "of at most ${fmt(top)} mg", if (sum > top) Orange else Ink)
        Bar((sum / top.coerceAtLeast(1.0)).toFloat(), if (sum > top) Orange else Gold)
        if (date == today) {
            val now = remember(minute, all) { System.currentTimeMillis() }
            val left = caffeineLeft(all, now, half)
            Fact("Still active, estimated", "about ${left.roundToInt()} mg", Gold)
            val bed = today.atTime(23, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            if (bed > now) Fact("At 11 PM, estimated", "about ${caffeineLeft(all, bed, half).roundToInt()} mg")
        }
        Chips(drinks.map { it.first } + "Other") { i -> adding = drinks.getOrNull(i) ?: ("" to 0.0) }
        if (mine.isNotEmpty()) { Rule(); mine.asReversed().forEach { d -> LogRow(d.name, clockOf(d.at), "${d.value.roundToInt()} mg") { keep { track.delete(d) } } } }
    }
    Group {
        CardHead("Last 30 Days", Gold)
        val byDay = remember(all) { all.groupBy { it.date }.mapValues { (_, l) -> l.sumOf { it.value } } }
        Bars((29 downTo 0).map { byDay["${today.minusDays(it.toLong())}"] }, Gold, null, "Caffeine each day")
    }
    Group {
        CardHead("How It's Worked Out")
        Entry(most, { most = it; number(it)?.takeIf { x -> x in 0.0..1000.0 }?.let { x -> prefs(context).edit().putString("caffeine_max", "$x").apply() } }, "Daily limit (mg)", keyboard = KeyboardType.Decimal)
        Stepper("Half-life (hours)", fmt(half), { t -> number(t)?.takeIf { it in 2.0..12.0 }?.let { half = it; prefs(context).edit().putString("caffeine_half", "$it").apply() } }, KeyboardType.Decimal) { up -> half = (half + if (up) .5 else -.5).coerceIn(2.0, 12.0); prefs(context).edit().putString("caffeine_half", "$half").apply() }
        Caption("What's still active is an estimate: half of it is taken to be gone after each half-life. In healthy adults that's about 5 hours, and it can be anywhere from 2 to 10. The FDA cites 400 mg a day as an amount not generally linked to harm in healthy adults. During pregnancy the advice is much lower, so ask your doctor.")
    }
    adding?.let { CaffeinePanel(date, it) { adding = null } }
}

/** A drink with its caffeine. Without a `start`, the usual ones are there to pick from. */
@Composable
fun CaffeinePanel(date: LocalDate, start: Pair<String, Double>? = null, close: () -> Unit) {
    val track = rememberTrack()
    var what by remember { mutableStateOf(start?.first.orEmpty()) }
    var amount by remember { mutableStateOf(start?.second?.takeIf { it > 0 }?.let { fmt(it) }.orEmpty()) }
    var at by remember { mutableIntStateOf(java.time.LocalTime.now().let { it.hour * 60 + it.minute }) }
    var timing by remember { mutableStateOf(false) }
    val x = number(amount)?.takeIf { it in 1.0..1000.0 }
    Panel("Add Caffeine", close, listOf("Cancel" to close, "Add" to if (x == null) null else ({
        val moment = date.atStartOfDay().plusMinutes(at.toLong()).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        keep { track.add(Tracked(kind = TrackKind.CAFFEINE, date = "$date", at = moment, value = x, name = what.trim().ifEmpty { "Caffeine" })) }; close()
    }))) {
        if (start == null) Chips(drinks.map { it.first }, { drinks[it].first == what }) { i -> what = drinks[i].first; amount = fmt(drinks[i].second) }
        Entry(what, { what = it.take(60) }, "Source"); Entry(amount, { amount = it }, "Caffeine (mg)", keyboard = KeyboardType.Decimal)
        TimeRow("Time", at, "Set") { timing = true }
    }
    if (timing) TimePanel("Time", at, false, { timing = false }) { timing = false; if (it != null) at = it }
}

// ---- Medication and supplements ----

/** The times of one of them on a day, each to be ticked off. One without times can still be ticked off once a day. */
@Composable
fun DoseRows(m: Med, iso: String, given: List<Tracked>) {
    val track = rememberTrack()
    m.minutes.ifEmpty { listOf(-1) }.forEach { minute ->
        val done = given.lastOrNull { it.second == m.id.toDouble() && it.third == minute.toDouble() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (minute < 0) "Any time" else clock(minute), Modifier.weight(1f), color = Muted, fontSize = 14.sp)
            Chips(listOf("Taken", "Skipped"), { done != null && (done.value == 1.0) == (it == 0) }) { i ->
                val again = done != null && (done.value == 1.0) == (i == 0)
                keep { if (again) track.forgetDose(iso, m.id.toDouble(), minute.toDouble()) else track.dose(m, iso, minute, i == 0, System.currentTimeMillis()) }
            }
        }
    }
}

@Composable
fun MedsPlace(date: LocalDate) {
    val context = LocalContext.current
    val track = rememberTrack()
    val meds by remember { track.meds() }.collectAsState(emptyList())
    val today = LocalDate.now()
    val doses by remember { track.since(TrackKind.MED, "${today.minusDays(60)}") }.collectAsState(emptyList())
    var editing by remember { mutableStateOf<Med?>(null) }
    val mine = doses.filter { it.date == "$date" }
    listOf(false to "Medication", true to "Supplements").forEach { (supplement, title) ->
        val list = meds.filter { it.supplement == supplement }
        if (list.isNotEmpty()) Group {
            CardHead(title, if (supplement) Teal else Blue)
            list.forEach { m ->
                Rule()
                ActionTitle(m.name + if (m.dose.isBlank()) "" else ", ${m.dose}", if (!m.active) "Paused" else m.note) { editing = m }
                if (m.active) DoseRows(m, "$date", mine)
            }
        }
    }
    MainButton("Add Medication or Supplement", Modifier.fillMaxWidth()) { editing = Med(name = "") }
    if (doses.isNotEmpty()) Group {
        CardHead("Last 30 Days")
        val recent = doses.filter { it.date > "${today.minusDays(30)}" }
        meds.forEach { m -> recent.filter { it.second == m.id.toDouble() }.let { l -> if (l.isNotEmpty()) Fact(m.name, "${l.count { it.value == 1.0 }} taken, ${l.count { it.value == 0.0 }} skipped") } }
    }
    Caption("This only keeps track. Always follow the label and what your doctor or pharmacist told you.")
    editing?.let { m ->
        var name by remember(m) { mutableStateOf(m.name) }; var dose by remember(m) { mutableStateOf(m.dose) }; var note by remember(m) { mutableStateOf(m.note) }
        var supplement by remember(m) { mutableStateOf(m.supplement) }; var active by remember(m) { mutableStateOf(m.active) }
        var times by remember(m) { mutableStateOf(m.minutes) }
        var timing by remember { mutableStateOf(false) }
        fun done(work: suspend () -> Unit) { editing = null; keep { work(); Reminders.schedule(context) } }
        Panel(if (m.id == 0L) "New Entry" else m.name, { editing = null }, listOfNotNull("Cancel" to { editing = null }, if (m.id > 0) "Delete" to { done { track.deleteMed(m) } } else null,
            "Save" to if (name.isBlank()) null else ({ done { track.saveMed(m.copy(name = name.trim(), dose = dose.trim(), supplement = supplement, times = times.joinToString(";"), active = active, note = note.trim())) } }))) {
            Segments(listOf("Medication", "Supplement"), if (supplement) 1 else 0, compact = true) { supplement = it == 1 }
            Entry(name, { name = it.take(80) }, "Name"); Entry(dose, { dose = it.take(60) }, "Dose, such as 500 mg"); Entry(note, { note = it.take(200) }, "Note, such as with food")
            CardHead("Times")
            Chips(times.map { "${clock(it)}  ×" } + "Add a Time") { i -> if (i == times.size) timing = true else times = times - times[i] }
            CheckRow("Active", active) { active = it }
            Caption("Reminders for these times are under Settings, Reminders.")
        }
        if (timing) TimePanel("Time", 8 * 60, false, { timing = false }) { timing = false; if (it != null) times = (times + it).distinct().sorted() }
    }
}

/** A title that opens something, with a line below it. */
@Composable
fun ActionTitle(title: String, detail: String, open: () -> Unit) = Row(Modifier.fillMaxWidth().clip(SmallShape).tap(open).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title, color = Ink, fontSize = 15.sp); if (detail.isNotBlank()) Text(detail, color = Muted, fontSize = 13.sp) }
    Icon24(Ico.Pencil, "Edit $title", Faint, 18.dp)
}

/** Five answers side by side. A second tap on the same one takes it back. */
@Composable
fun MoodRow(date: LocalDate, now: Int?) {
    val track = rememberTrack()
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        moods.forEachIndexed { i, m ->
            val on = now == i + 1
            val fill = fillOf(moodColors[i])
            Column(Modifier.weight(1f).clip(SmallShape).background(if (on) fill else Well).semantics { contentDescription = "Mood $m" }.tap { keep { answer(track, date, TrackKind.MOOD, if (on) null else i + 1) } }.padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${i + 1}", color = if (on) textOn(fill) else Ink, fontSize = 17.sp, textAlign = TextAlign.Center); Text(m, color = if (on) textOn(fill) else Muted, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}
