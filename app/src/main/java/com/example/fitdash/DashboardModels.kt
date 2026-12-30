package com.example.fitdash

import android.content.SharedPreferences
import kotlin.math.abs
import kotlin.math.min

/**
 * The *Days lists run oldest to newest and end today. A 0 means no data.
 * Sleep belongs to the day you woke up. bed and wake are average minutes after midnight.
 */
data class Day(
    val steps: Int = 0, val stepStreak: Int = 0, val sleepMin: Int = 0, val sleepScore: Int? = null,
    val sleepStreak: Int = 0, val kcal: Int = 0, val logStreak: Int = 0,
    val protein: Int = 0, val carbs: Int = 0, val fat: Int = 0,
    val bestStepStreak: Int = 0, val stepDays: List<Int> = emptyList(), val sleepDays: List<Int> = emptyList(),
    val kcalDays: List<Int> = emptyList(), val proteinDays: List<Int> = emptyList(),
    val bed: Int? = null, val wake: Int? = null, val food: FoodEntry? = null,
    val carbDays: List<Int> = emptyList(), val fatDays: List<Int> = emptyList(),
    val beds: List<Int> = emptyList(), val activities: List<Activity> = emptyList(),
    /** What each app counted today, and the one whose own count is used when Health Connect's combined total falls short. */
    val stepSources: List<StepSource> = emptyList(), val stepsFrom: String? = null, val stepsCombined: Int = 0, val stepsAllowed: Boolean = true, val stepsFailed: Boolean = false,
    /** The source with its own account that today's steps are from, or null when they're from Health Connect. */
    val stepsDirect: String? = null,
    /** Today's heart rate, and the average resting one of the seven days before, from a source that has it. */
    val heart: HeartDay? = null, val restingAvg: Int? = null,
    /** Today's night with its stages, and today's readings from a watch or ring that takes them. */
    val night: SleepNight? = null, val recovery: Recovery? = null,
    /** How many days ago Health Connect had food logged, 0 being today. Today's numbers are from the food diary when `foodFromFitDash` is set. */
    val foodDaysAgo: List<Int> = emptyList(), val foodFromFitDash: Boolean = false,
    /** What other apps logged today and on the seven days before, one by one, for the coach. */
    val sharedFoods: List<FoodLogEntry> = emptyList()
) {
    /** Today is still in progress, so these average the 7 days before it and skip days with no data. */
    val avgSteps get() = average(stepDays.dropLast(1))
    val avgKcal get() = average(kcalDays.dropLast(1))
    val avgProtein get() = average(proteinDays.dropLast(1))
    val avgCarbs get() = average(carbDays.dropLast(1))
    val avgFat get() = average(fatDays.dropLast(1))
    /** Last night is finished, so sleep covers the last 7 nights. */
    val nights get() = sleepDays.takeLast(7).filter { it > 0 }
    val avgSleep get() = average(nights)
}

/** A walk, run or workout recorded by another app. */
data class Activity(val name: String, val start: java.time.LocalDateTime, val minutes: Int, val app: String = "",
    /** Meters, kilocalories, meters climbed and beats a minute, each only when something recorded it. */
    val distance: Double? = null, val kcal: Double? = null, val climb: Double? = null, val pulse: Int? = null)

/** Newest first. When two apps record the same session, the longer one is kept. */
fun tidyActivities(all: List<Activity>): List<Activity> {
    val kept = mutableListOf<Activity>()
    for (a in all.filter { it.minutes > 0 }.sortedByDescending { it.minutes }) {
        val end = a.start.plusMinutes(a.minutes.toLong())
        val copy = kept.any { k -> a.start < k.start.plusMinutes(k.minutes.toLong()) && end > k.start }
        if (!copy) kept.add(a)
    }
    return kept.sortedByDescending { it.start }
}

/** The newest food record received, and when it arrived. */
data class FoodEntry(val app: String, val received: java.time.LocalDateTime)

private fun average(values: List<Int>): Int? = values.takeLast(7).filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()?.toInt()

/** Minutes above (+) or below (-) goal over the recorded nights. */
fun sleepBalance(d: Day, goal: Int): Int = d.nights.sumOf { it - goal }

/** Averages clock times around a pivot, so 11 pm and 1 am average to midnight instead of noon. */
fun averageClock(minutes: List<Int>, pivot: Int): Int? =
    if (minutes.isEmpty()) null else (minutes.map { (it - pivot + 1440) % 1440 }.average().toInt() + pivot) % 1440

fun clock(minutes: Int): String {
    val h = minutes / 60
    return "%d:%02d %s".format(if (h % 12 == 0) 12 else h % 12, minutes % 60, if (h < 12) "am" else "pm")
}

/** "7h 15m", "8h" or "25m". */
fun hm(minutes: Int): String {
    val h = abs(minutes) / 60
    val m = abs(minutes) % 60
    return if (h == 0) "${m}m" else if (m == 0) "${h}h" else "${h}h ${m}m"
}

private fun sampleActivities(): List<Activity> {
    val today = java.time.LocalDate.now()
    return listOf(Activity("Walk", today.minusDays(1).atTime(18, 10), 34, "Google Health"), Activity("Run", today.minusDays(3).atTime(7, 5), 26, "Google Health"),
        Activity("Strength training", today.minusDays(4).atTime(17, 30), 62, "Google Health"))
}

val samples = listOf(
    Day(6400, 5, 485, 82, 5, 1420, 12, 128, 140, 42, 9,
        listOf(7100, 5200, 5900, 6900, 7400, 6600, 8100, 6700, 6400), listOf(490, 455, 480, 500, 485, 490, 485),
        listOf(1650, 1710, 1580, 1820, 1690, 1600, 1740, 1420), listOf(131, 140, 122, 118, 135, 129, 138, 128), 1385, 410,
        carbDays = listOf(170, 165, 150, 190, 160, 155, 175, 140), fatDays = listOf(52, 55, 48, 60, 51, 50, 54, 42),
        beds = listOf(1380, 1395, 1370, 1400, 1385, 1390, 1375), activities = sampleActivities(), night = sampleNight()),
    Day(3900, 0, 330, 64, 0, 1810, 13, 110, 190, 66, 6,
        listOf(6600, 4800, 6700, 5100, 3900, 7000, 4500, 5600, 3900), listOf(400, 420, 390, 450, 410, 380, 330),
        listOf(1900, 1750, 1880, 2010, 1700, 1790, 1950, 1810), listOf(98, 110, 105, 120, 101, 96, 112, 110), 25, 435,
        carbDays = listOf(200, 180, 195, 210, 185, 190, 205, 190), fatDays = listOf(70, 62, 68, 74, 60, 66, 71, 66),
        beds = listOf(5, 60, 1420, 90, 30, 10, 20), activities = sampleActivities()),
    Day(1200, 0, 240, 48, 0, 2150, 14, 95, 230, 91, 3,
        listOf(2400, 3100, 1800, 6500, 2200, 2700, 1500, 3300, 1200), listOf(310, 350, 290, 330, 300, 280, 240),
        listOf(2300, 2150, 2450, 1980, 2210, 2380, 2120, 2150), listOf(80, 92, 75, 88, 90, 79, 85, 95), 95, 400,
        carbDays = listOf(250, 230, 270, 210, 240, 260, 235, 230), fatDays = listOf(98, 90, 105, 84, 93, 101, 89, 91),
        beds = listOf(30, 150, 60, 180, 90, 75, 110))
)

data class Targets(
    val bw: Double, val gym: Int, val steps: Int, val sleepMin: Int, val kcal: Int,
    val protein: Int, val carbs: Int, val fat: Int, val increment: Double, val restSec: Int,
    val goalWeight: Double? = null, val goalFat: Double? = null, val fatMultiplier: Double = 1.0,
    val bedTarget: Int? = null, val wakeTarget: Int? = null, val fatOffset: Double = 0.0,
    val paceLow: Double = 0.5, val paceHigh: Double = 1.0,
    val activeDay: ActiveWindow = ActiveWindow(), val smartPace: Boolean = true
) {
    val calibrated get() = fatMultiplier != 1.0 || fatOffset != 0.0
}

/**
 * Blank macro goals are split from the calorie goal: 30% protein, 40% carbs, 30% fat.
 * Strength ranks use the latest logged weight, and the typed-in bodyweight until there is one.
 */
fun targets(p: SharedPreferences, latestWeight: Double? = null): Targets {
    fun set(key: String) = p.getString(key, null)?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it > 0 }
    fun num(key: String, default: Double) = set(key) ?: default
    fun whole(key: String, default: Double) = num(key, default).toInt().coerceAtLeast(1)
    val kcal = whole("kcal", 1700.0)
    return Targets(latestWeight ?: num("bw", 170.0), whole("gym", 4.0), whole("steps", 6500.0),
        (num("sleep", 8.0) * 60).toInt().coerceAtLeast(1), kcal,
        whole("protein", kcal * 0.30 / 4), whole("carbs", kcal * 0.40 / 4), whole("fat", kcal * 0.30 / 9),
        num("inc", 5.0), whole("rest", 90.0), set("goal_weight"), set("goal_fat"), num("fatmult", 1.0),
        Bedtime.target(p), Bedtime.wake(p), p.getString("fat_offset", null)?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it in -40.0..40.0 } ?: 0.0,
        num("pace_low", 0.5).coerceAtMost(2.0), num("pace_high", 1.0).coerceAtMost(2.0),
        activeWindow(p), p.getBoolean("smart_pace", true))
}

fun statusColor(label: String) = when (label) {
    "Healthy" -> Green
    "Recovering" -> Gold
    "Fatigued" -> Red
    else -> Muted
}

/** Steps and food are judged against how far through the day it is (7 am to 10 pm). Missing data is left out. */
fun status(d: Day, t: Targets, hour: Int): String {
    val f = ((hour - 7) / 15f).coerceIn(0.1f, 1f)
    val kr = d.kcal / t.kcal.toFloat()
    val food = if (kr > 1f) (1f - (kr - 1f) * 3f).coerceAtLeast(0f) else min(1f, kr / f)
    val parts = listOfNotNull(
        if (d.steps > 0) min(1f, d.steps / (t.steps * f)) else null,
        if (d.sleepMin > 0) min(1f, d.sleepMin / t.sleepMin.toFloat()) else null,
        if (d.kcal > 0) food else null
    )
    if (parts.isEmpty()) return "No data yet"
    val score = parts.average()
    return if (score >= 0.75) "Healthy" else if (score >= 0.5) "Recovering" else "Fatigued"
}
