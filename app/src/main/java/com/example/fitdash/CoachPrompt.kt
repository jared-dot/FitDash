package com.example.fitdash

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The detail behind the coach's averages: what was eaten today and how it was measured, the last week day by day, and every walk and workout with its
 * length. It goes into the copied prompt and into what's sent when you tap Analyze.
 */

/** What the coach sees beyond the daily numbers. `minutes` is how long each day's workout took, for days that have times. */
class CoachLog(val foods: List<FoodLogEntry> = emptyList(), val pending: Int = 0, val minutes: Map<String, Int> = emptyMap(), val cardio: Boolean = false)

private val weekday = DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)

private fun Macros.exact() = "%,d kcal, P ${fmt(tenth(protein))} g, C ${fmt(tenth(carbs))} g, F ${fmt(tenth(fat))} g".format(kcal.roundToInt())

/** "786 of 1,700, 914 left" or "1,760 of 1,700, 60 over" */
private fun against(have: Int, goal: Int, unit: String): String = GoalProgress(have, goal).let { "%,d of %,d$unit, ".format(have, goal) + if (it.isOver) "%,d$unit over".format(it.over) else "%,d$unit left".format(it.left) }

/** One food as it was logged: how much, what was taken off, its numbers, and how sure they are. */
fun foodLine(e: FoodLogEntry): String {
    val served = e.served
    val size = if (served != null && e.wasteGrams > 0) wasteSum(served, e.waste) else e.amountText
    val from = listOfNotNull("AI estimate".takeIf { e.source.byAi }, when (e.basis) { WeightBasis.SCALE_GRAMS -> "weighed on a scale"; WeightBasis.REFERENCE_ESTIMATE -> "weight judged from a photo"; null -> null })
    return "- ${e.name}" + (if (e.brand.isBlank() || e.name.contains(e.brand, ignoreCase = true)) "" else " (${e.brand})") + ", $size: ${e.macros.exact()}" + if (from.isEmpty()) "" else " [${from.joinToString(", ")}]"
}

fun foodLogText(log: CoachLog, d: Day, t: Targets): String = buildString {
    appendLine("TODAY'S FOOD LOG")
    if (log.foods.isEmpty()) appendLine(if (d.kcal > 0) "The foods were logged in another app, so only today's totals are known." else "Nothing logged yet today.")
    for (meal in Meal.entries) {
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
    append("Protein window: " + proteinGauge(d.protein, t.protein, d.kcal, t.kcal).let { "${it.value}. ${it.note}" })
}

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

fun movementText(d: Day, t: Targets, sets: List<SetEntry>, today: LocalDate, now: Int?, log: CoachLog): String = buildString {
    appendLine("ACTIVITY, STEPS AND SLEEP")
    append("Steps today: ${against(d.steps, t.steps, "")}")
    if (now != null) append(". Expected by ${clock(now)}: %,d. Pace: ".format(StepPaceEvaluator.expectedSteps(t.steps, now, t.activeDay)) + when (StepPaceEvaluator.evaluate(d.steps, t.steps, now, t.activeDay)) {
        StepPace.GOAL_MET -> "goal met"; StepPace.EARLY_DAY -> "too early in the day to judge"; StepPace.ON_TRACK -> "on track"; StepPace.BEHIND_PACE -> "behind"; StepPace.LATE_WINDOW -> "behind, with the day almost over" })
    appendLine(". Average of the last 7 full days: ${d.avgSteps?.let { "%,d".format(it) } ?: "no data"}.")
    appendLine("Step goal streak: ${days(d.stepStreak)}")
    if (d.activities.isEmpty()) appendLine("Walks and workouts from a watch: " + if (log.cardio) "none in the last days" else "not read, because cardio tracking is off in the app")
    else { appendLine("Walks and workouts from a watch:"); d.activities.take(8).forEach { a -> appendLine("- ${a.name}, ${duration(a.minutes)}, ${a.start.toLocalDate().format(weekday)} at ${clock(a.start.hour * 60 + a.start.minute)}" + if (a.app.isBlank()) "" else " (${a.app})") } }
    appendLine("Strength workouts this week, from Monday: ${workoutsThisWeek(sets, today)} of ${t.gym}")
    append("Sleep last night: " + if (d.sleepMin > 0) "${hm(d.sleepMin)} of ${hm(t.sleepMin)}" + (d.sleepScore?.let { ", score $it" } ?: "") else "no data")
    append(". Sleep goal streak: ${days(d.sleepStreak)}. Average of the last 7 nights: ${d.avgSleep?.let { hm(it) } ?: "no data"}.")
}

/** How long each day's strength workout took, from its first set to its last. Days without times are left out. */
fun workoutMinutes(parts: List<WorkoutPart>): Map<String, Int> = parts.groupBy { it.date }.mapValues { (_, p) -> p.sumOf { java.time.Duration.between(it.start, it.end).toMinutes().toInt() } }.filterValues { it >= 2 }
