package com.example.fitdash

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The detail behind the coach's averages: every food with its amount and what's left of the day, every set with its effort and notes, and each night's
 * sleep and day's steps. It goes into the copied prompt and into what's sent when you tap Analyze.
 */

/** What the coach is told to do with it. The same words go into the copied prompt. */
const val BUDGET_RULE = "Respect the user's remaining calorie budget and already-logged foods when suggesting meals or snacks (do not tell the user to add protein without accounting for remaining calories)."

/**
 * What the coach sees beyond the daily numbers. `foods` is today and `earlier` the seven days before it. `minutes` is how long each day's workout took,
 * for days that have times. `details` has each workout's effort and note by date, and `exerciseNotes` the note kept with an exercise, by its name.
 */
class CoachLog(
    val foods: List<FoodLogEntry> = emptyList(), val pending: Int = 0, val minutes: Map<String, Int> = emptyMap(), val cardio: Boolean = false,
    val earlier: List<FoodLogEntry> = emptyList(), val details: Map<String, WorkoutDetail> = emptyMap(), val exerciseNotes: Map<String, String> = emptyMap(),
    /** What the trackers know, ready to go along. Empty when none of them is used. */
    val tracked: String = ""
)

/** Every food by day, chosen the way the day's totals are: from the food diary where it has something, and otherwise from what other apps shared. */
fun foodItems(diary: List<FoodLogEntry>, shared: List<FoodLogEntry>): List<FoodLogEntry> {
    val own = diary.map { it.date }.toSet()
    return diary + shared.filter { it.date !in own }
}

private val weekday = DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)

private fun Macros.exact() = "%,d kcal, P ${fmt(tenth(protein))} g, C ${fmt(tenth(carbs))} g, F ${fmt(tenth(fat))} g".format(kcal.roundToInt())

/** "786 of 1,700, 914 left" or "1,760 of 1,700, 60 over" */
private fun against(have: Int, goal: Int, unit: String): String = GoalProgress(have, goal).let { "%,d of %,d$unit, ".format(have, goal) + if (it.isOver) "%,d$unit over".format(it.over) else "%,d$unit left".format(it.left) }

/** What's typed in a note can have any length and line breaks. Here it's one line. */
private fun oneLine(note: String, most: Int = 400) = note.replace(Regex("\\s+"), " ").trim().let { if (it.length > most) it.take(most).trimEnd() + "…" else it }

/** "250 g", "1 cup (240 g)" or "280 g − 70 g bones = 210 g eaten" */
private fun amountOf(e: FoodLogEntry): String {
    val served = e.served
    if (served != null && e.wasteGrams > 0) return wasteSum(served, e.waste)
    if (e.waste.bones >= 1) return "${e.amountText} with ${fmt(Math.round(e.waste.bones).toDouble())} g of bones, which the numbers leave out"
    return e.amountText + if (e.grams == null || Regex("""\d ?g\b""") in e.amountText) "" else " (${fmt(tenth(e.grams))} g)"
}

/** One food as it was logged: how much, what was taken off, its numbers, and how sure they are. */
fun foodLine(e: FoodLogEntry): String {
    val size = amountOf(e)
    val from = listOfNotNull("AI estimate".takeIf { e.source.byAi }, when (e.basis) { WeightBasis.SCALE_GRAMS -> "weighed on a scale"; WeightBasis.REFERENCE_ESTIMATE -> "weight judged from a photo"; null -> null })
    return "- ${e.name}" + (if (e.brand.isBlank() || e.name.contains(e.brand, ignoreCase = true)) "" else " (${e.brand})") + ", $size: ${e.macros.exact()}" + if (from.isEmpty()) "" else " [${from.joinToString(", ")}]"
}

fun foodLogText(log: CoachLog, d: Day, t: Targets): String = buildString {
    appendLine("TODAY'S FOOD LOG")
    if (log.foods.isEmpty()) appendLine(if (d.kcal > 0) "The foods were logged in another app, so only today's totals are known." else "Nothing logged yet today.")
    for (meal in Meals.and(log.foods.map { it.meal })) {
        val eaten = log.foods.filter { it.meal == meal }
        if (eaten.isEmpty()) continue
        appendLine("$meal (${eaten.map { it.macros }.total().exact()})")
        eaten.forEach { appendLine(foodLine(it)) }
    }
    if (log.pending > 0) appendLine("Not counted yet: ${log.pending} ${if (log.pending == 1) "meal" else "meals"} waiting for an estimate.")
    appendLine("Totals so far against today's goals:")
    appendLine("- calories: ${against(d.kcal, t.kcal, " kcal")}")
    appendLine("- protein: ${against(d.protein, t.protein, " g")}")
    appendLine("- carbs: ${against(d.carbs, t.carbs, " g")}")
    appendLine("- fat: ${against(d.fat, t.fat, " g")}")
    appendLine("Protein window: " + proteinGauge(d.protein, t.protein, d.kcal, t.kcal).let { "${it.value}. ${it.note}" })
    Meal.entries.filter { m -> log.foods.none { it.meal == m } }.takeIf { it.isNotEmpty() && log.foods.isNotEmpty() }?.let { appendLine("Meals with nothing logged yet: ${it.joinToString()}") }
    append(budgetText(d, t))
}

/** What the rest of the day has room for, in one line, so no suggestion needs any adding up. */
fun budgetText(d: Day, t: Targets): String {
    fun room(name: String, have: Int, goal: Int, unit: String) = GoalProgress(have, goal).let { "$name " + if (it.isOver) "%,d$unit OVER".format(it.over) else "%,d$unit left".format(it.left) }
    val kcal = t.kcal - d.kcal; val protein = t.protein - d.protein
    return "REMAINING TODAY: " + listOf(room("calories", d.kcal, t.kcal, " kcal"), room("protein", d.protein, t.protein, " g"), room("carbs", d.carbs, t.carbs, " g"), room("fat", d.fat, t.fat, " g")).joinToString(", ") + "." +
        (if (protein <= 0) "" else if (kcal <= 0) " There's no calorie room left for the missing protein." else if (protein * 4 > kcal) " The missing protein alone is %,d kcal, more than what's left, so the protein goal no longer fits today.".format(protein * 4)
        else " The missing protein alone is %,d of those kcal.".format(protein * 4))
}

/** Everything eaten on the days before today, newest first and one line per meal. */
fun earlierFoodsText(foods: List<FoodLogEntry>, today: LocalDate): String = buildString {
    append(EARLIER_FOODS)
    foods.filter { it.date < "$today" }.groupBy { it.date }.toList().sortedByDescending { it.first }.forEach { (date, day) ->
        append("\n${LocalDate.parse(date).format(weekday)}")
        for (meal in Meals.and(day.map { it.meal })) {
            val eaten = day.filter { it.meal == meal }
            if (eaten.isNotEmpty()) append("\n- $meal: " + eaten.joinToString("; ") { e -> "${e.name}, ${amountOf(e)} (${e.macros.exact()})" })
        }
    }
}

private const val EARLIER_FOODS = "WHAT I ATE ON THOSE DAYS"
private const val WORKOUTS = "WORKOUTS IN DETAIL"

/** The seven full days before today, and where the weight is heading. Without `body`, weight stays out of it. */
fun weekByDayText(d: Day, t: Targets, body: BodyStats?, today: LocalDate): String = buildString {
    appendLine("LAST 7 FULL DAYS OF FOOD${if (body != null) " AND WEIGHT TREND" else ""}")
    fun at(list: List<Int>, ago: Int) = list.getOrNull(list.lastIndex - ago)
    for (ago in 7 downTo 1) {
        val kcal = at(d.kcalDays, ago) ?: 0
        appendLine("- ${today.minusDays(ago.toLong()).format(weekday)}: " + if (kcal == 0) "nothing logged" else "%,d kcal".format(kcal) + listOf("P" to d.proteinDays, "C" to d.carbDays, "F" to d.fatDays).mapNotNull { (n, l) -> at(l, ago)?.let { ", $n $it g" } }.joinToString(""))
    }
    append("Average of the days with food: " + (d.avgKcal?.let { "%,d kcal, P ${d.avgProtein ?: 0} g, C ${d.avgCarbs ?: 0} g, F ${d.avgFat ?: 0} g".format(it) } ?: "no data") + ". Goal: %,d kcal, P ${t.protein} g, C ${t.carbs} g, F ${t.fat} g.".format(t.kcal))
    if (body?.weight != null) {
        val goal = t.goalWeight
        append("\nWeight: %.1f lbs on ${body.weight.date}".format(body.weight.value) + (goal?.let { ", goal ${fmt(it)} lbs, ${signed(it - body.weight.value, "lbs")} to go" } ?: ", no goal set"))
        body.change?.let { c ->
            append("\nDirection over 4 weeks: " + if (abs(c) < 0.5) "level (${signed(c, "lbs")})" else (if (c < 0) "down" else "up") + " %.1f lbs".format(abs(c)) +
                (if (goal == null || abs(goal - body.weight.value) < 0.5) "" else if ((goal - body.weight.value) * c > 0) ", towards the goal" else ", away from the goal"))
        }
    }
}

fun movementText(d: Day, t: Targets, today: LocalDate, now: Int?, log: CoachLog): String = buildString {
    appendLine("ACTIVITY, STEPS AND SLEEP")
    append("Steps today: ${against(d.steps, t.steps, "")}")
    if (now != null) append(". Expected by ${clock(now)}: %,d. Pace: ".format(StepPaceEvaluator.expectedSteps(t.steps, now, t.activeDay)) + when (StepPaceEvaluator.evaluate(d.steps, t.steps, now, t.activeDay)) {
        StepPace.GOAL_MET -> "goal met"; StepPace.EARLY_DAY -> "too early in the day to judge"; StepPace.ON_TRACK -> "on track"; StepPace.BEHIND_PACE -> "behind"; StepPace.LATE_WINDOW -> "behind, with the day almost over" })
    appendLine(". Average of the last 7 full days: ${d.avgSteps?.let { "%,d".format(it) } ?: "no data"}.")
    appendLine("Step goal streak: ${days(d.stepStreak)}")
    if (d.activities.isEmpty()) appendLine("Walks and workouts from a watch: " + if (log.cardio) "none in the last days" else "not read, because cardio tracking is off in the app")
    else { appendLine("Walks and workouts from a watch:"); d.activities.take(8).forEach { a -> appendLine("- ${a.name}, ${duration(a.minutes)}, ${a.start.toLocalDate().format(weekday)} at ${clock(a.start.hour * 60 + a.start.minute)}" + if (a.app.isBlank()) "" else " (${a.app})") } }
    d.stepDays.dropLast(1).takeLast(7).let { l -> if (l.any { it > 0 }) appendLine("Steps on the days before today: " + l.mapIndexed { i, n -> "${today.minusDays((l.size - i).toLong()).format(weekday)} ${if (n > 0) "%,d".format(n) else "no data"}" }.joinToString(", ")) }
    append("Sleep last night: " + if (d.sleepMin > 0) "${hm(d.sleepMin)} of ${hm(t.sleepMin)}" + (d.sleepScore?.let { ", score $it" } ?: "") else "no data")
    append(". Sleep goal streak: ${days(d.sleepStreak)}. Average of the last 7 nights: ${d.avgSleep?.let { hm(it) } ?: "no data"}.")
    recoveryFacts(d).takeIf { it.isNotEmpty() }?.let { facts -> append("\nRecovery readings today: " + facts.joinToString("; ") { "${it.first.lowercase()} ${it.second}" } + ".") }
    d.sleepDays.takeLast(7).let { l -> if (l.any { it > 0 }) append("\nNights, by the day I woke up: " + l.mapIndexed { i, n -> "${today.minusDays((l.lastIndex - i).toLong()).format(weekday)} ${if (n > 0) hm(n) else "no data"}" }.joinToString(", ")) }
    if (log.tracked.isNotEmpty()) append("\n\nWHAT I TRACK MYSELF\n" + log.tracked)
}

private fun daysAgo(date: LocalDate, today: LocalDate) = when (val n = daysBetween(date, today)) { 0 -> "today"; 1 -> "yesterday"; else -> "$n days ago" }

/** How the training week is going, and what says whether it's time to push or to ease off. */
fun trainingText(d: Day, t: Targets, all: List<SetEntry>, today: LocalDate, now: Int?, log: CoachLog): String = buildString {
    val done = all.filter { it.done && it.reps > 0 && it.date <= "$today" }
    val week = weekStrip(done, t.gym, today).gauge
    appendLine("WORKOUT WEEK AND RECOVERY")
    appendLine("Workouts this week, from Monday: ${workoutsThisWeek(done, today)} of ${t.gym}. Days left in the week, today included: ${7 - daysBetween(startOfWeek(today), today)}. ${week.value}: ${week.note}")
    val last = workoutDays(done).lastOrNull()
    appendLine("Last workout: " + (last?.let { daysAgo(it, today) + (log.details["$it"]?.rpe?.let { r -> ", RPE ${fmt(r)} of 10" } ?: ", no RPE logged") } ?: "never"))
    log.details.values.filter { it.rpe != null && it.date <= "$today" && it.date > "${today.minusDays(28)}" }.sortedByDescending { it.date }.take(6).let { l ->
        if (l.isNotEmpty()) appendLine("Effort of the latest rated workouts (RPE, 10 is nothing left): " + l.joinToString { "${it.date} ${fmt(it.rpe!!)}" })
    }
    done.filter { it.date > "${today.minusDays(14)}" }.groupBy { categoryOf(it.category, it.exercise) }.mapValues { (_, l) -> LocalDate.parse(l.maxOf { it.date }) }.toList().sortedByDescending { it.second }.let { l ->
        if (l.isNotEmpty()) appendLine("Muscle groups last trained: " + l.joinToString { "${it.first} ${daysAgo(it.second, today)}" })
    }
    if (d.nights.isNotEmpty()) appendLine("Sleep ${if (sleepBalance(d, t.sleepMin) < 0) "debt" else "surplus"} over the last ${d.nights.size} nights: ${hm(sleepBalance(d, t.sleepMin))}")
    append("Recovery status worked out by the app from today's steps, sleep and food: ${if (now == null) "not known" else status(d, t, now / 60)}")
}

/**
 * The latest workouts, newest first. Every set with whether it's done, what was written next to it and whether it was a record, how each lift's best
 * estimated max compares with the time before, how hard the workout was and the note that goes with it.
 */
fun workoutsText(all: List<SetEntry>, today: LocalDate, log: CoachLog, count: Int = 6): String {
    val sets = all.filter { it.date <= "$today" && !(it.done && it.reps <= 0) }
    val done = sets.filter { it.done }
    val records = trophies(done)
    val best = done.filter { it.weight > 0 }.groupBy { it.exercise to it.sessionRole }.mapValues { (_, l) -> l.groupBy { it.date }.mapValues { (_, day) -> day.maxOf { it.e1rm } } }
    val told = mutableSetOf<String>()
    return "$WORKOUTS, newest first. Sets are weight in lbs x reps.\n" + sets.groupBy { it.date }.toList().sortedByDescending { it.first }.take(count).joinToString("\n") { (date, day) ->
        val detail = log.details[date]
        val ticked = day.count { it.done }
        val state = if (ticked == day.size) "${plural(day.size, "set")} done" else if (ticked == 0) "${plural(day.size, "set")} planned, none done" + (if (date == "$today") " yet" else "")
            else "$ticked of ${day.size} sets done" + (if (date == "$today" && detail?.finished != true) ", still under way" else "")
        val on = LocalDate.parse(date)
        val head = "$date (${on.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }}, ${daysAgo(on, today)}): " +
            listOfNotNull(state, log.minutes[date]?.let { duration(it) }, detail?.rpe?.let { "RPE ${fmt(it)} of 10" } ?: "no RPE logged").joinToString(", ")
        val note = detail?.notes?.takeIf { it.isNotBlank() }?.let { "\n  Workout note: ${oneLine(it)}" }.orEmpty()
        head + note + sessions(day).joinToString("") { s ->
            val lift = best[s.name to s.role]
            val now = lift?.get(date)
            val before = lift?.keys?.filter { it < date }?.maxOrNull()
            "\n- ${plainName(s.name).ifEmpty { s.name }} (${listOfNotNull(categoryOf(s.sets.first().category, s.name), "secondary".takeIf { s.role == SessionRole.SECONDARY }, "superset".takeIf { s.superset > 0 }).joinToString()}): " +
                s.sets.joinToString(", ") { x -> (if (x.weight > 0) "${fmt(x.weight)}x${x.reps}" else "bodyweight x ${x.reps}") + (if (x.id in records) " PR" else "") + (if (x.done) "" else " not done") + (if (x.notes.isBlank()) "" else " [note: ${oneLine(x.notes)}]") } +
                (if (now == null) "" else ". Best e1RM %.1f lbs, ".format(now) + (before?.let { "${signed(now - lift.getValue(it), "lbs")} since $it" } ?: "the first time it's logged")) +
                (log.exerciseNotes[s.name]?.takeIf { it.isNotBlank() && told.add(s.name) }?.let { ". My note on this exercise: ${oneLine(it)}" } ?: "")
        }
    }.ifEmpty { "none" }
}

/** For an AI that takes less text at once: without the foods of earlier days, and only the two latest workouts. Today stays complete. */
fun shorter(summary: String): String = summary.split("\n\n").filterNot { it.startsWith(EARLIER_FOODS) }.joinToString("\n\n") { block ->
    if (!block.startsWith(WORKOUTS)) block
    else { var seen = 0; block.lines().takeWhile { line -> if (Regex("""^\d{4}-\d\d-\d\d \(""") in line) seen++; seen <= 2 }.joinToString("\n") }
}

/** How long each day's strength workout took, from its first set to its last. Days without times are left out. */
fun workoutMinutes(parts: List<WorkoutPart>): Map<String, Int> = parts.groupBy { it.date }.mapValues { (_, p) -> p.sumOf { java.time.Duration.between(it.start, it.end).toMinutes().toInt() } }.filterValues { it >= 2 }

/**
 * The trackers in a few lines for the coach: check-ins, mood, water, caffeine, nutrients that keep coming up short, how each muscle was trained and what the
 * app itself makes of the load. Only numbers that are really stored, and nothing for what isn't tracked. Medication stays out of it.
 */
fun trackedText(sets: List<SetEntry>, daily: List<DailyMetric>, water: List<Tracked>, waterGoal: Double, caffeine: List<Tracked>, foods: List<FoodLogEntry>, goals: Map<Nutrient, NutrientGoal>, rules: VolumeRules, t: Targets, today: LocalDate): String {
    val week = daily.filter { it.date > "${today.minusDays(7)}" && it.date <= "$today" }
    fun average(kind: String) = week.filter { it.kind == kind }.map { it.value }.takeIf { it.isNotEmpty() }?.let { "${fmt(tenth(it.average()))} of 5 (${it.size} days)" }
    val answers = CheckIn.entries.mapNotNull { q -> average(q.key)?.let { "${q.label.lowercase()} $it" } }
    fun perDay(l: List<Tracked>) = l.filter { it.date > "${today.minusDays(7)}" && it.date <= "$today" }.groupBy { it.date }.mapValues { (_, x) -> x.sumOf { it.value } }.values
    val volume = muscleVolume(sets, today.minusDays(6), today, rules).filterValues { it > 0 }
    val quiet = neglected(sets, today, rules)
    val signs = deloadAdvice(sets, today, daily.filter { it.kind == TrackKind.SLEEP }.takeLast(7).map { it.value.toInt() }, t.sleepMin).signs
    fun trend(kind: String, name: String, unit: String) = baseline(daily.filter { it.kind == kind }.map { Point(LocalDate.parse(it.date), it.value) }, today)?.let { b -> "$name this week ${fmt(tenth(b.week))} $unit" + (b.usual?.let { ", usually ${fmt(tenth(it))}" } ?: "") }
    val low = lowPatterns(foods.groupBy { it.date }, goals)
    return listOfNotNull(
        average(TrackKind.MOOD)?.let { "Mood over the last 7 days: $it" }, answers.takeIf { it.isNotEmpty() }?.let { "Check-ins over the last 7 days, 5 is most: ${it.joinToString(", ")}" },
        perDay(water).takeIf { it.isNotEmpty() }?.let { "Water: %,.0f ml on an average day with some logged, target %,.0f ml".format(it.average(), waterGoal) }, perDay(caffeine).takeIf { it.isNotEmpty() }?.let { "Caffeine: %.0f mg on an average day with some logged".format(it.average()) },
        listOfNotNull(trend(TrackKind.HRV, "HRV", "ms"), trend(TrackKind.RESTING, "resting heart rate", "bpm")).takeIf { it.isNotEmpty() }?.let { "Recovery trend: ${it.joinToString("; ")}" },
        volume.takeIf { it.isNotEmpty() }?.let { v -> "Working sets per muscle over the last 7 days (helping muscles count ${fmt(rules.half)}, target ${rules.low} to ${rules.high}): " + v.toList().sortedByDescending { it.second }.joinToString(", ") { "${it.first.label} ${fmt(tenth(it.second))}" } },
        quiet.takeIf { it.isNotEmpty() }?.let { "Muscles with little work in two weeks: ${it.joinToString { m -> m.label }}" }, signs.takeIf { it.isNotEmpty() }?.let { "Signs of tiredness the app sees: ${it.joinToString("; ")}" },
        low.takeIf { it.isNotEmpty() }?.let { l -> "Nutrients often under my goal in the foods that list them (a pattern in the diary, not a diagnosis): ${l.take(5).joinToString { "${it.first.label} on ${it.second.first} of ${it.second.second} days" }}" }).joinToString("\n")
}
