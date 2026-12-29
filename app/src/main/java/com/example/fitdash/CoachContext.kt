package com.example.fitdash

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/*
 * Everything the coach gets to see that isn't a food, a set, a step or a night: drinks, vitamins and minerals, the volume of each muscle week by week, your routine
 * and program, cardio you logged, measurements, how you feel and what's planned to eat. It's put together once and goes along with every kind of analysis.
 *
 * Medication, blood pressure and blood glucose stay on the phone, and so do progress photos.
 */

private val dayName = DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)

/** The tables it's made from. Whatever is empty is left out of the text. */
class CoachData(
    val sets: List<SetEntry> = emptyList(), val foods: List<FoodLogEntry> = emptyList(), val water: List<Tracked> = emptyList(), val waterGoal: Double = 2000.0, val caffeine: List<Tracked> = emptyList(), val caffeineMost: Double = 400.0,
    val goals: Map<Nutrient, NutrientGoal> = emptyMap(), val rules: VolumeRules = VolumeRules(), val book: Book = Book(emptyList(), emptyList(), emptyList()), val programs: List<Program> = emptyList(), val programDays: List<ProgramDay> = emptyList(),
    val cardio: List<PastActivity> = emptyList(), val measures: List<Tracked> = emptyList(), val daily: List<DailyMetric> = emptyList(), val fasts: List<Fast> = emptyList(), val meals: List<PlannedMeal> = emptyList()
)

private fun perDay(l: List<Tracked>, today: LocalDate, unit: String) = (6L downTo 0L).map { today.minusDays(it) }.map { d -> d to l.filter { it.date == "$d" }.sumOf { it.value } }.takeIf { x -> x.any { it.second > 0 } }?.joinToString(", ") { (d, n) -> "${d.format(dayName)} " + if (n > 0) "%,d$unit".format(n.roundToInt()) else "none logged" }

private fun drinks(c: CoachData, today: LocalDate): String? {
    val had = c.water.filter { it.date == "$today" }.sumOf { it.value }
    val cups = c.caffeine.filter { it.date == "$today" }.sortedBy { it.at }
    return listOfNotNull(
        if (c.water.isEmpty()) null else "Water today: %,d of %,d ml".format(had.roundToInt(), c.waterGoal.roundToInt()), perDay(c.water, today, " ml")?.let { "Water by day: $it" },
        if (cups.isEmpty()) null else "Caffeine today: ${cups.joinToString { "${it.name.ifBlank { "a drink" }} ${it.value.roundToInt()} mg at ${clockOf(it.at)}" }}, ${cups.sumOf { it.value }.roundToInt()} mg of at most ${c.caffeineMost.roundToInt()} mg",
        perDay(c.caffeine, today, " mg")?.let { "Caffeine by day: $it" }).takeIf { it.isNotEmpty() }?.joinToString("\n", "DRINKS\n")
}

/** Only what foods really list. A nutrient that few of them list says so, because the true number is higher then. */
private fun nutrients(c: CoachData, today: LocalDate): String? {
    val days = c.foods.groupBy { it.date }.mapValues { nutrientTotals(it.value) }
    val now = days["$today"].orEmpty()
    val lines = Nutrient.entries.filter { c.goals[it]?.shown == true }.mapNotNull { n ->
        val goal = c.goals.getValue(n).text(n)
        val before = days.filterKeys { it < "$today" }.values.mapNotNull { it[n]?.value }
        if (n !in now && before.isEmpty()) null
        else "- ${n.label}: " + listOfNotNull(now[n]?.let { "today ${n.text(it.value)}" + if (it.whole) "" else " (listed by ${it.known} of ${it.of} foods)" }, before.takeIf { it.isNotEmpty() }?.let { "average of ${days(it.size)} before ${n.text(it.average())}" }, goal?.let { "goal $it" }).joinToString(", ")
    }
    return lines.takeIf { it.isNotEmpty() }?.joinToString("\n", "OTHER NUTRIENTS, from the foods that list them\n")
}

/** Four weeks for each muscle, oldest first, so a trend shows and not only one number. */
private fun volume(c: CoachData, today: LocalDate): String? {
    val weeks = (3L downTo 0L).map { startOfWeek(today).minusWeeks(it) }.map { muscleVolume(c.sets, it, it.plusDays(6), c.rules) }
    val lines = Muscle.entries.filter { m -> weeks.any { it.getValue(m) > 0 } }.map { m -> "- ${m.label}: " + weeks.joinToString(", ") { fmt(tenth(it.getValue(m))) } }
    return if (lines.isEmpty()) null else lines.joinToString("\n", "WORKING SETS PER MUSCLE, BY WEEK (Monday to Sunday). The last number is this week so far. Target ${c.rules.low} to ${c.rules.high} a week.\n") + (balanceWords(balance(c.sets, today.minusDays(27), today, c.rules))?.let { "\nBalance over four weeks: $it" } ?: "")
}

private fun plan(c: CoachData, today: LocalDate): String? {
    val planned = plannedWorkouts(c.programs, c.programDays)
    val active = c.programs.firstOrNull { it.active }
    val program = active?.start?.let { start ->
        val week = daysBetween(LocalDate.parse(start), today) / 7 + 1
        "Program: ${active.name}, " + (if (week > active.weeks) "finished" else "week ${week.coerceAtLeast(1)} of ${active.weeks}") + ". Coming up: " + planned.values.filter { !it.done && it.date >= today }.sortedBy { it.date }.take(4).joinToString { "${it.date.format(dayName)} ${c.book.nameOf(it.day)}" + (if (it.day.phase.isEmpty()) "" else " (${it.day.phase.lowercase()})") + if (it.day.target.isBlank()) "" else ", target: ${it.day.target}" }.ifEmpty { "nothing" }
    }
    val next = c.book.upNext(c.sets)
    // Only the routine in use. A shelf full of old ones would drown it.
    val routine = c.book.routines.firstOrNull { r -> r.id == next.firstOrNull()?.routineId }?.let { r -> "Routine: ${r.name}\n" + c.book.daysOf(r).joinToString("\n") { d -> "- ${d.name}: " + c.book.plansOf(d).joinToString("; ") { p -> p.exercise + parseSets(p.sets).let { s -> if (s.isEmpty()) "" else " " + s.joinToString(", ") { "${fmt(it.first)}x${it.second}" } } + if (p.superset > 0) " (superset)" else "" }.ifEmpty { "empty" } } }
    return listOfNotNull(program, routine, next.firstOrNull()?.let { "Waiting the longest: ${it.name}" }).takeIf { it.isNotEmpty() }?.joinToString("\n", "$ROUTINE\n")
}

private const val ROUTINE = "MY PROGRAM AND ROUTINE"

private fun cardio(c: CoachData, today: LocalDate): String? = c.cardio.filter { it.date > "${today.minusDays(28)}" && it.date <= "$today" }.sortedByDescending { it.date }.take(10).takeIf { it.isNotEmpty() }?.joinToString("\n", "CARDIO I LOGGED, last 4 weeks\n") { a ->
    "- ${LocalDate.parse(a.date).format(dayName)}: ${a.name}, ${a.minutes} min" + listOfNotNull(a.distance?.let { distanceText(it, false) }, a.distance?.let { paceText(CardioKind.of(a.name), it, a.minutes, false) }, a.pulse?.let { "$it bpm" }).joinToString("") { ", $it" } }

private fun body(c: CoachData): String? = c.measures.groupBy { it.name }.takeIf { it.isNotEmpty() }?.map { (name, l) -> l.sortedBy { it.date }.let { s -> "- $name: ${fmt(tenth(s.last().value))} in on ${s.last().date}" + if (s.size > 1) ", ${signed(s.last().value - s.first().value, "in")} since ${s.first().date}" else "" } }?.joinToString("\n", "MEASUREMENTS\n")

private fun today(c: CoachData, today: LocalDate): String? {
    val now = c.daily.filter { it.date == "$today" }
    val felt = CheckIn.entries.mapNotNull { q -> now.firstOrNull { it.kind == q.key }?.let { "${q.label.lowercase()} ${it.value.roundToInt()} of 5" } }
    val fast = c.fasts.lastOrNull { it.end == null }
    val past = c.fasts.filter { it.end != null && it.end > System.currentTimeMillis() - 7 * 86_400_000L }
    return listOfNotNull(
        now.firstOrNull { it.kind == TrackKind.MOOD }?.let { "Mood today: ${moods[it.value.roundToInt().coerceIn(1, 5) - 1].lowercase()}" + if (it.note.isBlank()) "" else ". Note: ${it.note.replace(Regex("\\s+"), " ").take(200)}" }, felt.takeIf { it.isNotEmpty() }?.let { "Check-in today: ${it.joinToString()}" },
        fast?.let { "Fasting since ${clockOf(it.start)}, goal ${hm(it.goal)}" }, past.takeIf { it.isNotEmpty() }?.let { l -> "Fasts over the last 7 days: ${l.size}, ${hm(l.mapNotNull { it.minutes }.average().roundToInt())} on average" },
        c.meals.filter { it.date == "$today" && !it.logged }.takeIf { it.isNotEmpty() }?.let { l -> "Planned for today and not eaten yet: " + l.joinToString("; ") { "${it.meal}: ${it.name}, ${it.macros.short()}" } }).takeIf { it.isNotEmpty() }?.joinToString("\n", "HOW TODAY FEELS AND WHAT'S PLANNED\n")
}

fun contextText(c: CoachData, today: LocalDate): String = listOfNotNull(today(c, today), drinks(c, today), nutrients(c, today), volume(c, today), plan(c, today), cardio(c, today), body(c)).joinToString("\n\n")

/** What gets sent for each kind of analysis. All of them know everything, and they differ in what comes first and in how many workouts go into detail. */
fun summaryFor(mode: Mode, d: Day, t: Targets, sets: List<SetEntry>, today: LocalDate, now: Int, body: BodyStats?, me: Me, log: CoachLog): String {
    val level = strength(sets, t.bw, today, me.mapping, me.female)
    return if (mode == Mode.Today) todaySummary(d, t, sets, today, now, body, me, log, level) else weekSummary(d, t, sets, today, body, now, me, level, log, if (mode == Mode.Workout) 12 else 6)
}

/** For an AI that takes less text at once. A workout analysis keeps its workouts and gives up the foods of earlier days, and a food analysis does it the other way around. Today always stays complete. */
fun shorter(summary: String, mode: Mode = Mode.Week): String = summary.split("\n\n").filterNot { it.startsWith(EARLIER_FOODS) && mode != Mode.Food || it.startsWith(ROUTINE) && mode != Mode.Workout }.joinToString("\n\n") { block ->
    if (!block.startsWith(WORKOUTS)) block
    else { val most = if (mode == Mode.Workout) 5 else 2; var seen = 0; block.lines().takeWhile { line -> if (Regex("""^\d{4}-\d\d-\d\d \(""") in line) seen++; seen <= most }.joinToString("\n") }
}
