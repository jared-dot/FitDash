package com.example.fitdash

import android.content.Context
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

/** What one metric shows on a widget. `bar` is 0..1, or null for no bar. With `badge`, the first note is a badge where there's room. */
data class Stat(val title: String, val value: String, val goal: String, val short: String, val notes: List<String>,
    val progress: Float, val flag: Flag? = null, val bar: Float? = null, val badge: Boolean = false)

/** The day the weekly goal points to next. Four a week means every second day, or daily once time runs short. */
fun nextWorkout(sets: List<SetEntry>, goal: Int, today: LocalDate): LocalDate {
    val last = workoutDays(sets).lastOrNull { it <= today } ?: return today
    val toGo = goal - workoutsThisWeek(sets, today)
    if (toGo <= 0) return startOfWeek(today).plusDays(7)
    val open = if (last == today) today.plusDays(1) else today
    val left = 7 - daysBetween(startOfWeek(today), open)
    return if (toGo >= left) open else maxOf(open, last.plusDays(ceil(7.0 / goal).toLong()))
}

private fun near(day: LocalDate, today: LocalDate): String = when (daysBetween(today, day)) {
    0 -> "today"; 1 -> "tomorrow"; -1 -> "yesterday"
    in -6..6 -> day.format(DateTimeFormatter.ofPattern("EEE"))
    else -> day.format(DateTimeFormatter.ofPattern("MMM d"))
}

/** Strength, Steps, Sleep and Nutrition, in that order. `d` is null when today hasn't been synced yet. `asOf` is the time of an older sync. */
fun widgetStats(sets: List<SetEntry>, d: Day?, t: Targets, today: LocalDate, now: Int, asOf: Int? = null, diary: Map<String, DayFood> = emptyMap()): List<Stat> {
    val done = workoutsThisWeek(sets, today)
    val last = workoutDays(sets).lastOrNull { it <= today }
    val strength = Stat("Strength", "$done/${t.gym}", "workouts", "", listOf(if (last == null) "No workouts yet" else "Last: ${near(last, today)}",
        "Next: ${near(nextWorkout(sets, t.gym, today), today)}"), 4f * done / t.gym, strengthFlag(sets, t.gym, today))
    fun waiting(title: String) = Stat(title, "–", "", "", listOf("Open to sync"), 0f)
    // The diary is on this phone, so it can be shown before anything has synced
    if (d == null) return listOf(strength, waiting("Steps"), waiting("Sleep"), if (diary["$today"] == null) waiting("Nutrition") else widgetStats(sets, Day(), t, today, now, null, diary)[3])
    val food = d.withDiary(diary, today)
    val late = asOf?.let { "As of ${clock(it)}" }
    val steps = "%,d".format(t.steps)
    val kcal = "%,d".format(t.kcal)
    val balance = sleepBalance(d, t.sleepMin)
    return listOf(strength,
        Stat("Steps", "%,d".format(d.steps), "of $steps", " / $steps", listOfNotNull(if (d.stepStreak == 0) "No streak" else "${d.stepStreak}-day streak", late),
            4f * d.steps / t.steps, stepsFlag(d, t, now)?.takeUnless { it.calm }, d.steps / t.steps.toFloat(), d.stepStreak > 0),
        Stat("Sleep", if (d.sleepMin > 0) hm(d.sleepMin) else "–", "of ${hm(t.sleepMin)}", " / ${hm(t.sleepMin)}",
            listOfNotNull(if (d.nights.isEmpty()) "No nights recorded" else if (balance < 0) "${hm(balance)} weekly debt" else "No sleep debt", t.bedTarget?.let { "Bed at ${clock(it)}" }),
            4f * d.sleepMin / t.sleepMin, sleepFlag(d, t)),
        Stat("Nutrition", "%,d".format(food.kcal), "of $kcal kcal", " / $kcal", listOfNotNull("Protein ${food.protein} / ${t.protein} g", late.takeIf { !food.foodFromFitDash }),
            4f * food.kcal / t.kcal, nutritionFlag(food, t, now), food.protein / t.protein.toFloat()))
}

/** The last health data read, kept so widgets can draw without asking Health Connect. Never leaves this phone. */
object HealthCache {
    private fun store(c: Context) = c.getSharedPreferences("health_cache", Context.MODE_PRIVATE)

    fun save(c: Context, d: Day, at: Long = System.currentTimeMillis()) = store(c).edit().putString("day", packDay(d)).putLong("at", at).apply()
    fun clear(c: Context) = store(c).edit().remove("day").remove("at").apply()

    /** The cached day and when it was read, if that was today. */
    fun load(c: Context, today: LocalDate): Pair<Day, LocalDateTime>? {
        val at = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(store(c).getLong("at", 0)), ZoneId.systemDefault())
        if (at.toLocalDate() != today) return null
        return store(c).getString("day", null)?.let { unpackDay(it) }?.let { it to at }
    }
}

fun packDay(d: Day): String {
    fun list(l: List<Int>) = l.joinToString(",")
    return listOf(d.steps, d.stepStreak, d.sleepMin, d.sleepScore ?: "", d.sleepStreak, d.kcal, d.logStreak, d.protein, d.carbs, d.fat,
        list(d.stepDays), list(d.sleepDays), list(d.kcalDays), list(d.proteinDays), d.bed ?: "", d.wake ?: "", list(d.carbDays), list(d.fatDays), list(d.foodDaysAgo)).joinToString(";")
}

fun unpackDay(text: String): Day? = runCatching {
    val p = text.split(";")
    fun n(i: Int) = p[i].toInt()
    fun list(i: Int) = p[i].split(",").filter { it.isNotEmpty() }.map { it.toInt() }
    Day(steps = n(0), stepStreak = n(1), sleepMin = n(2), sleepScore = p[3].toIntOrNull(), sleepStreak = n(4), kcal = n(5), logStreak = n(6),
        protein = n(7), carbs = n(8), fat = n(9), stepDays = list(10), sleepDays = list(11), kcalDays = list(12), proteinDays = list(13),
        bed = p[14].toIntOrNull(), wake = p[15].toIntOrNull(), carbDays = if (p.size > 18) list(16) else emptyList(), fatDays = if (p.size > 18) list(17) else emptyList(), foodDaysAgo = if (p.size > 18) list(18) else emptyList())
}.getOrNull()
