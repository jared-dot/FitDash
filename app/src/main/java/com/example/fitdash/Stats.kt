package com.example.fitdash

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs

/**
 * Consecutive days that hit the goal. `days` runs oldest to newest and ends today.
 * An unfinished today never adds to the streak, and while `todayOpen` is true it doesn't break it either.
 */
fun currentStreak(days: List<Boolean>, todayOpen: Boolean = true): Int {
    val counted = if (days.lastOrNull() == false && todayOpen) days.dropLast(1) else days
    return counted.takeLastWhile { it }.size
}

fun longestStreak(days: List<Boolean>): Int {
    var best = 0
    var run = 0
    for (hit in days) { run = if (hit) run + 1 else 0; if (run > best) best = run }
    return best
}

fun startOfWeek(today: LocalDate): LocalDate = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** Drops color squares and tags, so "🟥 Lat Pulldown (Primary)" matches "Lat Pulldown". */
fun plainName(name: String): String =
    name.replace(Regex("\\([^)]*\\)"), " ").replace(Regex("[^\\p{L}\\p{N} /&'.-]"), " ").replace(Regex("\\s+"), " ").trim()

// Bodyweight multiples for Beginner, Novice, Intermediate, Advanced
private val standards = listOf(
    setOf("flat barbell bench press", "bench press", "barbell bench press") to listOf(0.5, 0.75, 1.25, 1.75),
    setOf("incline barbell bench press", "incline bench press") to listOf(0.4, 0.6, 1.0, 1.4),
    setOf("barbell squat", "squat", "back squat", "barbell back squat") to listOf(0.75, 1.25, 1.5, 2.25),
    setOf("deadlift", "barbell deadlift", "sumo deadlift") to listOf(1.0, 1.5, 2.0, 2.5),
    setOf("overhead press", "barbell overhead press", "military press") to listOf(0.35, 0.55, 0.8, 1.05)
)

data class Strength(val rank: String, val progress: Float, val level: Int, val weekSessions: Int, val pr: String) {
    val ranked get() = rank != UNRANKED
}
const val UNRANKED = "Unranked"

/** Days with at least one finished set, oldest first. */
fun workoutDays(sets: List<SetEntry>): List<LocalDate> =
    sets.filter { it.done }.map { it.date }.distinct().sorted().map { LocalDate.parse(it) }

fun workoutsThisWeek(sets: List<SetEntry>, today: LocalDate): Int =
    workoutDays(sets).count { it >= startOfWeek(today) && it <= today }

fun strength(all: List<SetEntry>, bodyweight: Double, today: LocalDate = LocalDate.now()): Strength {
    val sets = all.filter { it.done && it.reps > 0 }
    val weekAgo = today.minusDays(6).toString()
    val byLift = sets.groupBy { plainName(it.exercise).lowercase() }
    val scores = standards.mapNotNull { (names, t) ->
        val best = names.flatMap { byLift[it].orEmpty() }.maxOfOrNull { it.e1rm } ?: return@mapNotNull null
        val ratio = best / bodyweight
        val k = t.count { ratio >= it }
        val lower = if (k == 0) 0.0 else t[k - 1]
        if (k == 4) 4.0 else k + (ratio - lower) / (t[k] - lower)
    }
    var pr = "No new e1RM PR in the last 7 days"
    var bestGain = 0.0
    for (lift in sets.groupBy { it.exercise.lowercase() }.values) {
        val (recent, older) = lift.partition { it.date >= weekAgo }
        val best = recent.maxByOrNull { it.e1rm } ?: continue
        val previous = older.maxOfOrNull { it.e1rm } ?: continue
        val gain = best.e1rm - previous
        if (gain > bestGain) { bestGain = gain; pr = "+%.1f lbs e1RM on %s in the last 7 days".format(gain, plainName(best.exercise)) }
    }
    val p = if (scores.isEmpty()) 0.0 else scores.average()
    val rank = if (scores.isEmpty()) UNRANKED
        else listOf("Untrained", "Beginner", "Novice", "Intermediate", "Advanced")[p.toInt()]
    return Strength(rank, p.toFloat(), p.toInt(), workoutsThisWeek(all, today), pr)
}

/**
 * Ids of sets that were a personal record when performed: more weight than any earlier set of that exercise
 * with the same reps or more. The first day an exercise is logged sets the baseline and earns nothing.
 */
fun trophies(sets: List<SetEntry>): Set<Long> {
    val won = mutableSetOf<Long>()
    for (lift in sets.filter { it.done && it.reps > 0 }.groupBy { it.exercise.lowercase() }.values) {
        val ordered = lift.sortedWith(compareBy({ it.date }, { it.id }))
        val best = DoubleArray(101)
        for (s in ordered) {
            val r = s.reps.coerceAtMost(100)
            var record = 0.0
            for (i in r..100) if (best[i] > record) record = best[i]
            if (s.date > ordered.first().date && s.weight > record) won.add(s.id)
            if (s.weight > best[r]) best[r] = s.weight
        }
    }
    return won
}

/** A rep-max record. `own` is false when a heavier or equal set at more reps covers this rep count. */
data class RepMax(val reps: Int, val weight: Double, val date: String, val own: Boolean)

fun repMaxes(mine: List<SetEntry>): List<RepMax> {
    val sets = mine.filter { it.done && it.reps > 0 && it.weight > 0 }
    val top = sets.maxOfOrNull { it.reps }?.coerceAtMost(20) ?: return emptyList()
    return (1..top).mapNotNull { r ->
        val best = sets.filter { it.reps >= r }.maxWithOrNull(compareBy({ it.weight }, { it.reps })) ?: return@mapNotNull null
        val first = sets.filter { it.reps == best.reps && it.weight == best.weight }.minOf { it.date }
        RepMax(r, best.weight, first, best.reps == r)
    }
}

fun volume(sets: List<SetEntry>): Double = sets.sumOf { it.weight * it.reps }

enum class Metric(val label: String, val unit: String, val needsReps: Boolean = false) {
    E1rm("Estimated 1RM", "lbs"), MaxWeight("Max Weight", "lbs"), MaxReps("Max Reps", "reps"),
    MaxVolume("Max Volume", "lbs"), WeightForReps("Max Weight for Reps", "lbs", true),
    WorkoutVolume("Workout Volume", "lbs"), WorkoutReps("Workout Reps", "reps"),
    Records("Personal Records", "lbs", true)
}

data class Point(val date: LocalDate, val value: Double)

/** One point per workout day, oldest first. `reps` is used by the two metrics that ask for a rep count. */
fun series(mine: List<SetEntry>, metric: Metric, reps: Int = 1): List<Point> {
    val days = mine.filter { it.done && it.reps > 0 }.groupBy { it.date }.toList().sortedBy { it.first }
    var record = 0.0
    return days.mapNotNull { (date, sets) ->
        val value: Double? = when (metric) {
            Metric.E1rm -> sets.maxOf { it.e1rm }
            Metric.MaxWeight -> sets.maxOf { it.weight }
            Metric.MaxReps -> sets.maxOf { it.reps }.toDouble()
            Metric.MaxVolume -> sets.maxOf { it.weight * it.reps }
            Metric.WeightForReps -> sets.filter { it.reps == reps }.maxOfOrNull { it.weight }
            Metric.WorkoutVolume -> volume(sets)
            Metric.WorkoutReps -> sets.sumOf { it.reps }.toDouble()
            // Only the days the record at this rep count went up
            Metric.Records -> sets.filter { it.reps >= reps }.maxOfOrNull { it.weight }?.takeIf { it > record }?.also { record = it }
        }
        value?.let { Point(LocalDate.parse(date), it) }
    }
}

/** The set behind a point on the graph, such as "105.0 lbs × 10 reps", or how many sets a total adds up. */
fun pointDetail(mine: List<SetEntry>, metric: Metric, reps: Int, date: LocalDate): String {
    val sets = mine.filter { it.done && it.reps > 0 && it.date == date.toString() }
    val heaviest = compareBy<SetEntry> { it.weight }.thenBy { it.reps }
    val set = when (metric) {
        Metric.E1rm -> sets.maxByOrNull { it.e1rm }
        Metric.MaxWeight -> sets.maxWithOrNull(heaviest)
        Metric.MaxReps -> sets.maxWithOrNull(compareBy({ it.reps }, { it.weight }))
        Metric.MaxVolume -> sets.maxByOrNull { it.weight * it.reps }
        Metric.WeightForReps -> sets.filter { it.reps == reps }.maxWithOrNull(heaviest)
        Metric.Records -> sets.filter { it.reps >= reps }.maxWithOrNull(heaviest)
        Metric.WorkoutVolume, Metric.WorkoutReps -> null
    }
    return if (set == null) "${sets.size} ${if (sets.size == 1) "set" else "sets"}" else "%.1f lbs × %d %s".format(set.weight, set.reps, if (set.reps == 1) "rep" else "reps")
}

/** Least-squares line through the points, as values at the first and last date. */
fun trendLine(points: List<Point>): Pair<Double, Double>? {
    if (points.size < 2) return null
    val x0 = points.first().date.toEpochDay()
    val xs = points.map { (it.date.toEpochDay() - x0).toDouble() }
    val mx = xs.average()
    val my = points.map { it.value }.average()
    val sxx = xs.sumOf { (it - mx) * (it - mx) }
    if (sxx == 0.0) return null
    val slope = points.indices.sumOf { (xs[it] - mx) * (points[it].value - my) } / sxx
    return (my - slope * mx) to (my + slope * (xs.last() - mx))
}

/** Round gridline values that cover the range. */
fun axisTicks(low: Double, high: Double, fromZero: Boolean): List<Double> {
    val bottom = if (fromZero) 0.0 else low
    val range = (high - bottom).takeIf { it > 0 } ?: maxOf(abs(high) * 0.1, 1.0)
    val rough = range / 5
    val power = Math.pow(10.0, Math.floor(Math.log10(rough)))
    val step = listOf(1.0, 2.0, 5.0, 10.0).first { it * power >= rough } * power
    val start = Math.floor(bottom / step) * step
    val ticks = mutableListOf(start)
    while (ticks.last() < high) ticks.add(ticks.last() + step)
    if (ticks.size == 1) ticks.add(start + step)
    return ticks
}

/** An exercise's place in a day, for reordering and supersets. */
data class Slot(val key: String, val superset: Int)

/** Dissolves supersets of one and renumbers the rest 1, 2, 3 from the top. */
fun tidySupersets(slots: List<Slot>): List<Slot> {
    val real = slots.filter { it.superset != 0 }.groupBy { it.superset }.filterValues { it.size > 1 }.keys.toList()
    return slots.map { it.copy(superset = real.indexOf(it.superset) + 1) }
}

/** Links `anchor` with `others`, or unlinks it when `others` is empty. Linked exercises are moved next to each other. */
fun linkSuperset(slots: List<Slot>, anchor: String, others: Set<String>): List<Slot> {
    val chosen = others + anchor
    val old = slots.firstOrNull { it.key == anchor }?.superset ?: 0
    var list = slots.map { if (it.key in chosen || (old != 0 && it.superset == old)) it.copy(superset = 0) else it }
    if (chosen.size > 1) {
        val fresh = (list.maxOfOrNull { it.superset } ?: 0) + 1
        val first = list.indexOfFirst { it.key in chosen }
        val (linked, rest) = list.partition { it.key in chosen }
        list = rest.take(first) + linked.map { it.copy(superset = fresh) } + rest.drop(first)
    }
    return tidySupersets(list)
}

/** The exercise after `name` in its superset, wrapping round. Null when it isn't in one. */
fun nextInSuperset(slots: List<Slot>, name: String): String? {
    val group = slots.firstOrNull { it.key == name }?.superset?.takeIf { it != 0 } ?: return null
    val members = slots.filter { it.superset == group }.map { it.key }
    return members[(members.indexOf(name) + 1) % members.size].takeIf { it != name }
}

fun parseSets(text: String): List<Pair<Double, Int>> = text.split(";").mapNotNull { part ->
    val (w, r) = part.split("x").takeIf { it.size == 2 } ?: return@mapNotNull null
    (w.trim().toDoubleOrNull() ?: return@mapNotNull null) to (r.trim().toIntOrNull() ?: return@mapNotNull null)
}

fun writeSets(sets: List<Pair<Double, Int>>): String = sets.joinToString(";") { "${it.first}x${it.second}" }

/** The finished sets from the last workout before `date` that included this exercise. */
fun previousSets(all: List<SetEntry>, exercise: String, date: String): List<SetEntry> {
    val mine = all.filter { it.done && it.reps > 0 && it.date < date && it.exercise.equals(exercise, ignoreCase = true) }
    val last = mine.maxOfOrNull { it.date } ?: return emptyList()
    return mine.filter { it.date == last }
}

/** Turns routine exercises into unticked sets for a day. Exercises already in that day are left alone. */
fun planSets(plans: List<RoutineExercise>, all: List<SetEntry>, date: String): List<SetEntry> {
    val today = all.filter { it.date == date }
    val present = today.map { it.exercise.lowercase() }.toSet()
    val lastPosition = today.maxOfOrNull { it.position } ?: 0
    val lastSuperset = today.maxOfOrNull { it.superset } ?: 0
    return plans.filter { it.exercise.lowercase() !in present }.flatMapIndexed { i, plan ->
        val sets = parseSets(plan.sets).ifEmpty { previousSets(all, plan.exercise, date).map { it.weight to it.reps } }
            .ifEmpty { listOf(0.0 to 0) }
        sets.map { (w, r) ->
            SetEntry(date = date, exercise = plan.exercise, category = plan.category, weight = w, reps = r,
                position = lastPosition + i + 1, superset = if (plan.superset == 0) 0 else lastSuperset + plan.superset, done = false)
        }
    }
}

/** Raw scale reading times the personal multiplier. DEXA results are used as they are. */
fun calibratedFat(entry: BodyEntry, multiplier: Double): Double? =
    entry.fat?.let { if (entry.source == DEXA) it else it * multiplier }

const val DEXA = "DEXA scan"
const val MANUAL = "Manual"
const val SYNCED = "Health Connect"

/** How far from the first recorded value to the goal, 0 to 1. Works for losing and gaining. */
fun goalProgress(start: Double, now: Double, goal: Double): Float {
    if (abs(now - goal) < 0.05) return 1f
    if (abs(start - goal) < 0.05) return 0f
    return ((start - now) / (start - goal)).toFloat().coerceIn(0f, 1f)
}

fun daysBetween(from: LocalDate, to: LocalDate): Int = ChronoUnit.DAYS.between(from, to).toInt()

fun bodyPoints(body: List<BodyEntry>, multiplier: Double, fat: Boolean): List<Point> = body.mapNotNull { e ->
    (if (fat) calibratedFat(e, multiplier) else e.weight)?.let { Point(LocalDate.parse(e.date), it) }
}

/** Average over the 7 days up to and including `end`. */
fun weekAverage(points: List<Point>, end: LocalDate): Double? =
    points.filter { it.date > end.minusDays(7) && it.date <= end }.map { it.value }.takeIf { it.isNotEmpty() }?.average()
