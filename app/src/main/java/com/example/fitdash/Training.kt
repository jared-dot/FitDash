package com.example.fitdash

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * What the workout log says about your training, worked out without anything from Android, so it can be tested by itself and used anywhere.
 * Everything here only reads. Nothing changes a routine or a workout until you say so.
 */

// ---- Muscles ----

enum class Muscle(val label: String, val front: Boolean, val back: Boolean) {
    CHEST("Chest", true, false), FRONT_DELTS("Front Delts", true, false), SIDE_DELTS("Side Delts", true, false), REAR_DELTS("Rear Delts", false, true), BICEPS("Biceps", true, false), TRICEPS("Triceps", false, true),
    FOREARMS("Forearms", true, true), ABS("Abs", true, false), OBLIQUES("Obliques", true, true), TRAPS("Traps", true, true), UPPER_BACK("Upper Back", false, true), LATS("Lats", false, true), LOWER_BACK("Lower Back", false, true),
    GLUTES("Glutes", false, true), QUADS("Quads", true, false), HAMSTRINGS("Hamstrings", false, true), ADDUCTORS("Adductors", true, false), CALVES("Calves", true, true)
}

/** The group of exercises it belongs to. */
val Muscle.group: String get() = when (this) {
    Muscle.CHEST -> "Chest"; Muscle.FRONT_DELTS, Muscle.SIDE_DELTS, Muscle.REAR_DELTS -> "Shoulders"; Muscle.BICEPS -> "Biceps"; Muscle.TRICEPS -> "Triceps"; Muscle.FOREARMS -> "Forearms"
    Muscle.ABS, Muscle.OBLIQUES -> "Abs"; Muscle.TRAPS, Muscle.UPPER_BACK, Muscle.LATS, Muscle.LOWER_BACK -> "Back"; Muscle.GLUTES, Muscle.QUADS, Muscle.HAMSTRINGS, Muscle.ADDUCTORS, Muscle.CALVES -> "Legs"
}
fun musclesIn(group: String?): List<Muscle> = Muscle.entries.filter { it.group == group }

/**
 * What the exercise list is narrowed down to, for the chips and the body alike. A chip is a whole group. A tap on the body is one plate of a group, or all of it where
 * there's only that one. Tapping what's chosen already lets go of it.
 */
data class Narrow(val group: String? = null, val plate: List<Muscle> = emptyList()) {
    val muscles: List<Muscle> get() = plate.ifEmpty { musclesIn(group) }
    val label: String get() = if (plate.isNotEmpty()) plate.label else group ?: "All Muscles"
    fun chip(tapped: String?) = if (tapped == group) Narrow() else Narrow(tapped)
    fun tap(tapped: List<Muscle>): Narrow { val g = tapped.first().group; val next = if (tapped.containsAll(musclesIn(g))) Narrow(g) else Narrow(g, tapped); return if (next == this) Narrow() else next }

    /** The group's own exercises and what's mainly for these muscles, then what they help with. */
    fun of(lifts: List<Lift>): Pair<List<Lift>, List<Lift>> {
        val main = lifts.filter { x -> plate.isEmpty() && x.category == group || musclesOf(x.name, x.category).primary.any { it in muscles } }
        val taken = main.toSet()
        return main to lifts.filter { x -> x !in taken && musclesOf(x.name, x.category).secondary.any { it in muscles } }
    }
}

data class Worked(val primary: Set<Muscle>, val secondary: Set<Muscle> = emptySet()) { val all get() = primary + secondary }

private class MuscleRule(words: String, val worked: Worked) { val find = Regex(words) }
private fun rule(words: String, primary: List<Muscle>, vararg secondary: Muscle) = MuscleRule(words, Worked(primary.toSet(), secondary.toSet()))

/** Read from the top, and the first that fits counts, so the special cases come before the general ones. */
private val rules = listOf(
    rule("pull.?over|straight.?arm", listOf(Muscle.LATS), Muscle.CHEST),
    rule("close.?grip.*(bench|press)", listOf(Muscle.TRICEPS), Muscle.CHEST, Muscle.FRONT_DELTS),
    rule("(rear|reverse).*(delt|fly|raise)|face pull|reverse pec", listOf(Muscle.REAR_DELTS), Muscle.UPPER_BACK),
    rule("lateral|side raise|side delt", listOf(Muscle.SIDE_DELTS), Muscle.TRAPS),
    rule("front.*raise", listOf(Muscle.FRONT_DELTS), Muscle.SIDE_DELTS),
    rule("incline.*(press|bench)", listOf(Muscle.CHEST, Muscle.FRONT_DELTS), Muscle.TRICEPS),
    rule("overhead.*tricep|tricep|push.?down|skull|kickback|french press", listOf(Muscle.TRICEPS)),
    rule("\\bdips?\\b", listOf(Muscle.CHEST, Muscle.TRICEPS), Muscle.FRONT_DELTS),
    rule("shoulder press|overhead press|military|\\bohp\\b|arnold|push press|landmine press", listOf(Muscle.FRONT_DELTS), Muscle.SIDE_DELTS, Muscle.TRICEPS),
    rule("leg press|hack squat", listOf(Muscle.QUADS), Muscle.GLUTES, Muscle.ADDUCTORS),
    rule("bulgarian|split squat|lunge|step.?up", listOf(Muscle.QUADS, Muscle.GLUTES), Muscle.HAMSTRINGS, Muscle.ADDUCTORS),
    rule("front squat|goblet", listOf(Muscle.QUADS), Muscle.GLUTES, Muscle.ABS),
    rule("squat", listOf(Muscle.QUADS, Muscle.GLUTES), Muscle.ADDUCTORS, Muscle.LOWER_BACK),
    rule("leg extension", listOf(Muscle.QUADS)), rule("leg curl|hamstring|nordic", listOf(Muscle.HAMSTRINGS)),
    rule("romanian|\\brdl\\b|stiff|good morning", listOf(Muscle.HAMSTRINGS, Muscle.GLUTES), Muscle.LOWER_BACK),
    rule("sumo.*dead", listOf(Muscle.GLUTES, Muscle.QUADS), Muscle.ADDUCTORS, Muscle.HAMSTRINGS, Muscle.LOWER_BACK, Muscle.TRAPS),
    rule("dead.?lift|rack pull", listOf(Muscle.GLUTES, Muscle.HAMSTRINGS, Muscle.LOWER_BACK), Muscle.QUADS, Muscle.TRAPS, Muscle.LATS, Muscle.FOREARMS),
    rule("hip thrust|glute|abduct", listOf(Muscle.GLUTES), Muscle.HAMSTRINGS), rule("adduct", listOf(Muscle.ADDUCTORS)),
    rule("calf|calves", listOf(Muscle.CALVES)),
    rule("back extension|hyperextension", listOf(Muscle.LOWER_BACK), Muscle.GLUTES, Muscle.HAMSTRINGS),
    rule("shrug", listOf(Muscle.TRAPS), Muscle.FOREARMS), rule("upright row", listOf(Muscle.SIDE_DELTS, Muscle.TRAPS), Muscle.BICEPS),
    rule("chin.?up", listOf(Muscle.LATS, Muscle.BICEPS), Muscle.UPPER_BACK), rule("pull.?up|pull.?down|lat pull", listOf(Muscle.LATS), Muscle.UPPER_BACK, Muscle.BICEPS),
    rule("\\brows?\\b|\\bt.?bar\\b", listOf(Muscle.UPPER_BACK, Muscle.LATS), Muscle.BICEPS, Muscle.REAR_DELTS),
    rule("wrist|forearm|farmer|grip", listOf(Muscle.FOREARMS)), rule("reverse.*curl|hammer", listOf(Muscle.BICEPS, Muscle.FOREARMS)), rule("curl", listOf(Muscle.BICEPS), Muscle.FOREARMS),
    rule("oblique|side bend|twist|woodchop|side plank", listOf(Muscle.OBLIQUES), Muscle.ABS), rule("crunch|sit.?up|plank|leg raise|knee raise|ab wheel|rollout|\\babs?\\b", listOf(Muscle.ABS), Muscle.OBLIQUES),
    rule("fly|flye|pec|crossover", listOf(Muscle.CHEST), Muscle.FRONT_DELTS), rule("bench|chest|push.?up", listOf(Muscle.CHEST), Muscle.FRONT_DELTS, Muscle.TRICEPS))

/** What a muscle is for, to see whether a week leans to one side. */
enum class Work(val label: String, val muscles: Set<Muscle>) {
    PUSH("Push", setOf(Muscle.CHEST, Muscle.FRONT_DELTS, Muscle.SIDE_DELTS, Muscle.TRICEPS)), PULL("Pull", setOf(Muscle.LATS, Muscle.UPPER_BACK, Muscle.REAR_DELTS, Muscle.TRAPS, Muscle.BICEPS, Muscle.FOREARMS)),
    LEGS("Legs", setOf(Muscle.QUADS, Muscle.HAMSTRINGS, Muscle.GLUTES, Muscle.ADDUCTORS, Muscle.CALVES)), CORE("Core", setOf(Muscle.ABS, Muscle.OBLIQUES, Muscle.LOWER_BACK))
}

/** Sets that trained each kind of work directly, helpers left out, because every row also bends the arms. */
fun balance(sets: List<SetEntry>, from: LocalDate, to: LocalDate, r: VolumeRules = VolumeRules()): Map<Work, Int> {
    val mine = sets.filter { it.date >= "$from" && it.date <= "$to" && working(it, r) }.groupBy { it.exercise to it.category }.map { (e, l) -> musclesOf(e.first, e.second).primary to l.size }
    return Work.entries.associateWith { w -> mine.sumOf { (m, n) -> if (m.any { it in w.muscles }) n else 0 } }
}

/** One line about pushing against pulling and the upper body against the legs. Null until there's enough to compare. */
fun balanceWords(b: Map<Work, Int>): String? {
    val push = b.getValue(Work.PUSH); val pull = b.getValue(Work.PULL); val legs = b.getValue(Work.LEGS)
    if (push + pull + legs < 10) return null
    return when {
        legs == 0 -> "No direct leg work"; push == 0 -> "Nothing that pushes"; pull == 0 -> "Nothing that pulls"
        push > pull * 1.4 -> "Leans toward pushing"; pull > push * 1.6 -> "Leans toward pulling"; legs * 4 < push + pull -> "Light on legs"; else -> "Evenly spread"
    }
}

/** The muscles you set yourself, by mappingKey. It's a state, so every page that shows them follows a change right away. */
object OwnMuscles {
    var all by mutableStateOf<Map<String, Worked>>(emptyMap())
    fun load(rows: List<MuscleMap>) { rows.associate { it.name to it.worked }.let { if (it != all) all = it } }
}
val MuscleMap.worked: Worked get() {
    fun read(text: String) = text.split(",").mapNotNull { n -> Muscle.entries.firstOrNull { it.name == n } }.toSet()
    return read(main).let { Worked(it, read(helps) - it) }
}
fun Worked.map(name: String, source: String) = MuscleMap(mappingKey(name), primary.joinToString(",") { it.name }, secondary.joinToString(",") { it.name }, source)

/** What an exercise trains: what you set, or else what its name says, or else its category. */
fun musclesOf(name: String, category: String): Worked = OwnMuscles.all.let { own -> if (own.isEmpty()) null else own[mappingKey(name)] } ?: usualMuscles(name, category)

/** By its name, and by its category when the name says nothing. */
fun usualMuscles(name: String, category: String): Worked {
    val n = plainName(name).ifEmpty { name }.lowercase()
    rules.firstOrNull { it.find.containsMatchIn(n) }?.let { return it.worked }
    return Worked(when (categoryOf(category, name)) {
        "Chest" -> setOf(Muscle.CHEST); "Back" -> setOf(Muscle.UPPER_BACK, Muscle.LATS); "Legs" -> setOf(Muscle.QUADS, Muscle.GLUTES); "Shoulders" -> setOf(Muscle.FRONT_DELTS, Muscle.SIDE_DELTS)
        "Biceps" -> setOf(Muscle.BICEPS); "Triceps" -> setOf(Muscle.TRICEPS); "Forearms" -> setOf(Muscle.FOREARMS); "Abs" -> setOf(Muscle.ABS); else -> emptySet() })
}

/** `half` is what a set counts for a muscle that only helps. With `hardOnly`, sets rated easier than RPE 6 don't count, and unrated ones do. */
data class VolumeRules(val low: Int = 10, val high: Int = 20, val half: Double = 0.5, val hardOnly: Boolean = false)

fun working(s: SetEntry, r: VolumeRules = VolumeRules()) = s.done && !s.warmup && s.reps > 0 && (!r.hardOnly || s.rpe == null || s.rpe >= 6)

/** How a week's sets compare with the target. */
enum class VolumeState(val label: String) { NONE("No sets"), UNDER("Under target"), IN("On target"), OVER("Over target") }
fun volumeState(sets: Double, r: VolumeRules) = if (sets <= 0) VolumeState.NONE else if (sets < r.low) VolumeState.UNDER else if (sets <= r.high) VolumeState.IN else VolumeState.OVER

/** Sets per muscle from `from` to `to`, both included. */
fun muscleVolume(sets: List<SetEntry>, from: LocalDate, to: LocalDate, r: VolumeRules = VolumeRules()): Map<Muscle, Double> {
    val total = Muscle.entries.associateWith { 0.0 }.toMutableMap()
    sets.filter { it.date >= "$from" && it.date <= "$to" && working(it, r) }.groupBy { it.exercise to it.category }.forEach { (e, l) ->
        val w = musclesOf(e.first, e.second)
        w.primary.forEach { total[it] = total.getValue(it) + l.size }
        w.secondary.forEach { total[it] = total.getValue(it) + l.size * r.half }
    }
    return total
}

/** Muscles that got less than half of the lower target over the last two weeks, although you trained. */
fun neglected(sets: List<SetEntry>, today: LocalDate, r: VolumeRules = VolumeRules()): List<Muscle> {
    if (sets.none { it.date > "${today.minusDays(14)}" && working(it, r) }) return emptyList()
    return muscleVolume(sets, today.minusDays(13), today, r).filterValues { it / 2 < r.low * 0.5 }.keys.filter { it !in setOf(Muscle.OBLIQUES, Muscle.ADDUCTORS, Muscle.FOREARMS, Muscle.LOWER_BACK) }
}

// ---- Effort ----

/** "RPE 8" or "2 RIR", whichever way you count. */
fun effortText(rpe: Double, inReserve: Boolean) = if (inReserve) "${fmt(10 - rpe)} RIR" else "RPE ${fmt(rpe)}"

// ---- Getting stronger ----

/** `why` is what it goes by. */
data class NextTarget(val weight: Double, val reps: Int, val sets: Int, val why: String)

/**
 * Double progression: the same weight with more reps until every working set reaches the top of the range, then the next weight from the bottom of it.
 * After a very hard session or one that fell short of the range, the weight stays or goes down a step.
 */
fun nextTarget(last: List<SetEntry>, low: Int, high: Int, step: Double): NextTarget? {
    val work = last.filter { working(it) }.takeIf { it.isNotEmpty() && low in 1..high } ?: return null
    val weight = work.maxOf { it.weight }
    val top = work.filter { it.weight == weight }
    val fewest = top.minOf { it.reps }
    val effort = top.mapNotNull { it.rpe }.takeIf { it.isNotEmpty() }?.average()
    return when {
        weight == 0.0 -> NextTarget(0.0, (fewest + 1).coerceAtMost(maxOf(high, fewest + 1)), work.size, "One more rep than last time")
        fewest >= high && (effort == null || effort < 9.75) -> NextTarget(weight + step, low, work.size, "Every set reached $high reps last time, so the weight goes up ${fmt(step)}")
        fewest < low && effort != null && effort >= 9.5 -> NextTarget((weight - step).coerceAtLeast(0.0), low, work.size, "Last time was all out and under $low reps, so take a step back")
        fewest < low -> NextTarget(weight, low, work.size, "Get every set to $low reps before adding weight")
        else -> NextTarget(weight, (fewest + 1).coerceAtMost(high), work.size, "Same weight, one more rep, until every set reaches $high")
    }
}

/** What the usual rep count suggests, for an exercise without a range of its own. */
fun usualRange(mine: List<SetEntry>): Pair<Int, Int> {
    val reps = mine.filter { working(it) }.sortedByDescending { it.date }.take(20).map { it.reps }.sorted()
    val mid = reps.getOrNull(reps.size / 2) ?: 8
    return if (mid <= 5) 3 to 5 else if (mid <= 8) 5 to 8 else if (mid <= 12) 8 to 12 else 12 to 15
}

// ---- Easing off ----

/** `signs` are what was seen, each in one sentence. */
data class DeloadAdvice(val signs: List<String>) { val worthIt get() = signs.size >= 2 }

/**
 * Looks for signs of tiredness building up. One alone is an off week, and two or more together are worth an easier one.
 * `sleep` is the last nights in minutes, newest last. `resting` is this week's resting heart rate against the usual one.
 */
fun deloadAdvice(all: List<SetEntry>, today: LocalDate, sleep: List<Int> = emptyList(), sleepGoal: Int = 480, soreness: List<Int> = emptyList(), resting: Pair<Double, Double>? = null): DeloadAdvice {
    val sets = all.filter { working(it) && it.date <= "$today" }
    fun week(ago: Int) = today.minusDays(7L * ago + 6).toString()..today.minusDays(7L * ago).toString()
    fun within(ago: Int) = week(ago).let { w -> sets.filter { it.date >= w.start && it.date <= w.endInclusive } }
    val recent = within(0) + within(1)
    val earlier = within(2) + within(3)
    val signs = mutableListOf<String>()
    // Lifts done in both halves whose best estimated max dropped
    val falling = recent.filter { it.weight > 0 }.groupBy { it.exercise }.mapNotNull { (name, l) -> earlier.filter { it.exercise == name && it.weight > 0 }.maxOfOrNull { it.e1rm }?.let { before -> l.maxOf { it.e1rm } / before - 1 } }
    if (falling.size >= 2 && falling.count { it < -0.02 } * 2 > falling.size) signs += "${falling.count { it < -0.02 }} of ${falling.size} lifts are down from two weeks ago"
    val hard = recent.mapNotNull { it.rpe }; val before = earlier.mapNotNull { it.rpe }
    if (hard.size >= 6 && hard.average() >= 9) signs += "Your sets average RPE ${fmt(tenth(hard.average()))}"
    else if (hard.size >= 6 && before.size >= 6 && hard.average() - before.average() >= 1) signs += "Sets feel ${fmt(tenth(hard.average() - before.average()))} RPE harder than two weeks ago"
    val load = within(0).size; val usual = listOf(1, 2, 3).map { within(it).size }.average()
    if (usual >= 8 && load > usual * 1.4) signs += "This week has $load working sets, against ${usual.roundToInt()} in a usual one"
    val weeks = (0..7).takeWhile { within(it).size >= 5 }.size
    if (weeks >= 7) signs += "$weeks weeks of training in a row without an easy one"
    sleep.filter { it > 0 }.takeLast(7).let { if (it.size >= 4 && it.average() < sleepGoal * 0.85) signs += "Sleep averages ${hm(it.average().roundToInt())} a night" }
    if (soreness.size >= 3 && soreness.takeLast(5).average() >= 4) signs += "You've been very sore on most days"
    if (resting != null && resting.first - resting.second >= 5) signs += "Your resting heart rate is ${(resting.first - resting.second).roundToInt()} bpm above your usual"
    return DeloadAdvice(signs)
}

// ---- Plates ----

/** `counts` is how many of each plate you own in all. They go on in pairs. */
data class PlateSet(val bar: Double, val counts: Map<Double, Int>)
/** `plates` is one side, from the inside out. `missing` is what your plates can't make up, over both sides. */
data class Loaded(val plates: List<Double>, val total: Double, val missing: Double)

val poundPlates = PlateSet(45.0, linkedMapOf(45.0 to 8, 35.0 to 2, 25.0 to 2, 10.0 to 4, 5.0 to 2, 2.5 to 2))
val kiloPlates = PlateSet(20.0, linkedMapOf(25.0 to 2, 20.0 to 6, 15.0 to 2, 10.0 to 2, 5.0 to 2, 2.5 to 2, 1.25 to 2))

/**
 * The plates for one side that come closest to `target` without going over it. The largest ones go on first, the way people load a bar. Only when that
 * misses the exact weight does it look at every sum the plates can make, and takes the one with the fewest plates.
 */
fun loadBar(target: Double, p: PlateSet): Loaded {
    val side = ((target - p.bar) / 2 * 1000).roundToInt()
    if (side <= 0) return Loaded(emptyList(), p.bar, (target - p.bar).coerceAtLeast(0.0))
    var left = side
    val usual = p.counts.toList().filter { it.first > 0 }.sortedByDescending { it.first }.flatMap { (plate, count) ->
        val heavy = (plate * 1000).roundToInt()
        List((left / heavy).coerceAtMost(count / 2)) { plate }.also { left -= it.size * heavy }
    }
    if (left == 0) return Loaded(usual, target, 0.0)
    var sums = mapOf(0 to emptyList<Double>())
    p.counts.toList().filter { it.first > 0 }.sortedByDescending { it.first }.forEach { (plate, count) ->
        val heavy = (plate * 1000).roundToInt()
        val next = HashMap(sums)
        sums.forEach { (sum, used) -> for (n in 1..(count / 2).coerceAtMost(12)) { val s = sum + heavy * n; if (s > side) break; val plates = used + List(n) { plate }; if ((next[s]?.size ?: Int.MAX_VALUE) > plates.size) next[s] = plates } }
        sums = next
    }
    val best = sums.maxByOrNull { it.key }!!
    return Loaded(best.value, p.bar + best.key * 2 / 1000.0, (side - best.key) * 2 / 1000.0)
}

fun writePlates(p: PlateSet) = "${fmt(p.bar)};" + p.counts.entries.joinToString(";") { "${it.key}x${it.value}" }
fun readPlates(text: String?, usual: PlateSet): PlateSet = runCatching {
    val parts = text!!.split(";")
    PlateSet(parts.first().toDouble(), parts.drop(1).associate { s -> s.split("x").let { it[0].toDouble() to it[1].toInt() } }.toSortedMap(compareByDescending { it }))
}.getOrDefault(usual)

// ---- How often ----

data class Consistency(val thisWeek: Int, val perWeek: Double, val current: Int, val longest: Int, val restDays: Int, val minutes: Int)

/** Streaks are in weeks that reached `goal`, because nobody should train every day. This week only counts once it's there, and doesn't break anything before. */
fun consistency(sets: List<SetEntry>, goal: Int, today: LocalDate, minutes: Map<String, Int> = emptyMap(), days: Int = 28): Consistency {
    val trained = workoutDays(sets).filter { it <= today }.toSet()
    val first = trained.minOrNull() ?: return Consistency(0, 0.0, 0, 0, 0, 0)
    val monday = startOfWeek(today)
    val weeks = generateSequence(startOfWeek(first)) { it.plusWeeks(1) }.takeWhile { it <= monday }.map { w -> (0L..6L).count { w.plusDays(it) in trained } >= goal }.toList()
    val span = minOf(days, daysBetween(first, today) + 1).coerceAtLeast(1)
    val recent = trained.count { it > today.minusDays(span.toLong()) }
    return Consistency((0L..6L).count { monday.plusDays(it) in trained }, recent / (maxOf(span, 7) / 7.0), currentStreak(weeks), longestStreak(weeks), span - recent, minutes.filterKeys { it > "${today.minusDays(days.toLong())}" }.values.sum())
}

// ---- Load ----

/** `short` is the average of the last 7 days and `long` of the last 28, in pounds lifted a day. */
data class Load(val date: LocalDate, val short: Double, val long: Double) { val ratio get() = if (long > 0) short / long else null }

fun trainingLoad(sets: List<SetEntry>, today: LocalDate, days: Int = 90): List<Load> {
    val daily = sets.filter { working(it) }.groupBy { it.date }.mapValues { volume(it.value) }
    fun mean(end: LocalDate, n: Int) = (0 until n).sumOf { daily["${end.minusDays(it.toLong())}"] ?: 0.0 } / n
    return (days - 1 downTo 0).map { today.minusDays(it.toLong()).let { d -> Load(d, mean(d, 7), mean(d, 28)) } }
}

fun loadWords(ratio: Double?): String = when {
    ratio == null -> "Not enough training yet to compare"
    ratio < 0.6 -> "Much lighter than your last four weeks"
    ratio < 0.85 -> "A little lighter than your last four weeks"
    ratio <= 1.25 -> "In line with your last four weeks"
    ratio <= 1.5 -> "Heavier than your last four weeks"
    else -> "Much heavier than your last four weeks"
}

// ---- Records ----

/** Every set that was a record when it was done, heaviest first. */
fun recordHistory(sets: List<SetEntry>, won: Set<Long> = trophies(sets)): List<SetEntry> = sets.filter { it.id in won }.sortedWith(compareByDescending<SetEntry> { it.weight }.thenByDescending { it.reps }.thenByDescending { it.date })
/** Only the best one of each exercise. */
fun standingRecords(records: List<SetEntry>): List<SetEntry> = records.groupBy { it.exercise.lowercase() }.map { (_, l) -> l.maxWith(compareBy({ it.weight }, { it.reps }, { it.date })) }.sortedByDescending { it.weight }

// ---- Weight ----

/** `trend` is the smoothed line. `perWeek` is its slope over the last four weeks. */
data class WeightOutlook(val trend: List<Point>, val perWeek: Double, val goalDate: LocalDate?, val inFourWeeks: Double, val plateau: Int?) { val now get() = trend.last().value }

/** Smooths single days away: each weigh-in moves the line by a tenth of the difference for every day since the one before. */
fun smoothed(points: List<Point>): List<Point> {
    var level = points.firstOrNull()?.value ?: return emptyList()
    var last = points.first().date
    return points.map { p -> val share = 1 - Math.pow(0.9, daysBetween(last, p.date).coerceAtLeast(1).toDouble()); level += (p.value - level) * share; last = p.date; Point(p.date, level) }
}

/** Null until there are two weeks of weigh-ins to go by. A plateau is its length in days, from three weeks on. */
fun weightOutlook(points: List<Point>, goal: Double?, today: LocalDate): WeightOutlook? {
    val recent = points.filter { it.date > today.minusDays(28) && it.date <= today }
    if (recent.size < 5 || daysBetween(recent.first().date, recent.last().date) < 13) return null
    val trend = smoothed(points.filter { it.date <= today })
    // The slope of a straight line through the raw readings, because a smoothed line lags behind
    val x = recent.map { daysBetween(recent.first().date, it.date).toDouble() }; val y = recent.map { it.value }
    val mx = x.average(); val my = y.average()
    val slope = x.indices.sumOf { (x[it] - mx) * (y[it] - my) } / x.sumOf { (it - mx) * (it - mx) } * 7
    val now = trend.last().value
    val weeks = goal?.let { (it - now) / slope }?.takeIf { abs(slope) >= 0.1 && it > 0 && it <= 156 }
    // How far back the weekly averages stay within a pound of today's
    val level = weekAverage(points, today)
    val still = if (level == null) 0 else (7..180 step 7).takeWhile { ago -> weekAverage(points, today.minusDays(ago.toLong()))?.let { abs(it - level) <= 1.0 } == true }.lastOrNull() ?: 0
    return WeightOutlook(trend, slope, weeks?.let { today.plusDays((it * 7).roundToInt().toLong()) }, now + slope * 4, still.takeIf { it >= 21 })
}

/** The weight at which you'd have the body fat you aim for, if your lean mass stays the same. */
fun weightAtFat(weight: Double, fat: Double, goalFat: Double): Double? = if (fat !in 3.0..70.0 || goalFat !in 3.0..60.0) null else weight * (1 - fat / 100) / (1 - goalFat / 100)

// ---- Water, caffeine and fasting ----

/** What's left of each drink in milligrams, halving every `halfLife` hours. It's a simple model, and people differ a lot. */
fun caffeineLeft(drinks: List<Tracked>, now: Long, halfLife: Double): Double = drinks.filter { it.at <= now }.sumOf { it.value * Math.pow(0.5, (now - it.at) / 3_600_000.0 / halfLife.coerceAtLeast(0.5)) }

val Fast.minutes: Int? get() = end?.let { ((it - start) / 60_000).toInt() }
data class FastWeek(val count: Int, val hit: Int, val average: Int?, val longest: Int?)
fun fastWeek(all: List<Fast>, now: Long): FastWeek = all.filter { it.end != null && it.end > now - 7 * 86_400_000L }.let { l -> FastWeek(l.size, l.count { it.minutes!! >= it.goal }, l.mapNotNull { it.minutes }.takeIf { it.isNotEmpty() }?.average()?.roundToInt(), l.mapNotNull { it.minutes }.maxOrNull()) }

// ---- Baselines ----

/** Today's or the latest reading, the week's average, and what's usual over up to 60 days before that week. */
data class Baseline(val latest: Point, val week: Double, val usual: Double?, val spread: Double?) {
    /** How far the week is from the usual, in its ordinary ups and downs. Null until there are two weeks to compare with. */
    val off get() = if (usual == null || spread == null || spread < 0.01) null else (week - usual) / spread
}
fun baseline(points: List<Point>, today: LocalDate): Baseline? {
    val sorted = points.filter { it.date <= today }.sortedBy { it.date }
    val latest = sorted.lastOrNull() ?: return null
    val week = sorted.filter { it.date > latest.date.minusDays(7) }.map { it.value }
    val before = sorted.filter { it.date <= latest.date.minusDays(7) && it.date > latest.date.minusDays(67) }.map { it.value }
    val usual = before.takeIf { it.size >= 14 }?.average()
    return Baseline(latest, week.average(), usual, usual?.let { m -> Math.sqrt(before.sumOf { (it - m) * (it - m) } / before.size) })
}

// ---- What still fits today ----

/** Your own foods and recipes that fit what's left of the day, best first. One that goes over the calories is left out. */
fun fitting(left: Macros, foods: List<Pair<FoodItem, Macros>>, count: Int = 6): List<Pair<FoodItem, Macros>> = if (left.kcal < 80) emptyList() else foods.filter { it.second.kcal in 60.0..left.kcal * 1.03 }.map { (f, m) ->
    fun part(x: Double, room: Double) = if (room <= 0) (if (x > 5) 1.0 else 0.0) else (x - room).coerceAtLeast(0.0) / room
    // Protein that's still missing counts most, then going over on carbs or fat
    val protein = if (left.protein <= 0) 0.0 else minOf(m.protein / left.protein, 1.0)
    (f to m) to protein * 2 + minOf(m.protein * 4 / m.kcal, 0.5) - part(m.carbs, left.carbs) - part(m.fat, left.fat)
}.sortedByDescending { it.second }.map { it.first }.distinctBy { it.first.name.lowercase() }.take(count)
