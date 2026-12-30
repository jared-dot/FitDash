package com.example.fitdash

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** One step record as an app wrote it. */
data class StepRecord(val app: String, val start: Instant, val end: Instant, val count: Long)

/** What one app counted today. `until` is when its last record ends, in minutes after midnight. */
data class StepSource(val app: String, val steps: Int, val until: Int)

/** Totals for one app. Where its own records overlap, such as a daily summary on top of minutes, the larger account of that time counts once. */
fun stepTotal(records: List<StepRecord>): Int {
    var total = 0L
    var group = mutableListOf<StepRecord>()
    var end = Instant.MIN
    fun close() {
        if (group.isEmpty()) return
        // The most that can be added up without counting any moment twice
        var free = Instant.MIN
        var apart = 0L
        for (r in group.sortedBy { it.end }) if (r.start >= free) { apart += r.count; free = r.end }
        total += maxOf(apart, group.maxOf { it.count })
        group = mutableListOf()
    }
    for (r in records.sortedBy { it.start }) {
        if (r.start >= end) close()
        group.add(r)
        end = if (group.size == 1) r.end else maxOf(end, r.end)
    }
    close()
    return total.toInt()
}

/** Every app's steps for each day on this phone's clock. A record that crosses midnight is split by time. */
fun stepsByDay(records: List<StepRecord>, zone: ZoneId): Map<LocalDate, Map<String, Int>> {
    val pieces = records.flatMap { r ->
        val first = r.start.atZone(zone).toLocalDate()
        val midnight = first.plusDays(1).atStartOfDay(zone).toInstant()
        if (r.end <= midnight) listOf(first to r) else {
            val before = r.count * Duration.between(r.start, midnight).toMillis() / Duration.between(r.start, r.end).toMillis().coerceAtLeast(1)
            listOf(first to r.copy(end = midnight, count = before), first.plusDays(1) to r.copy(start = midnight, count = r.count - before))
        }
    }
    return pieces.groupBy({ it.first }, { it.second }).mapValues { (_, day) -> day.groupBy { it.app }.mapValues { stepTotal(it.value) } }
}

/**
 * Health Connect's combined total follows its priority list, so a phone lying on a desk can outrank the tracker on your wrist.
 * When that total misses a good part of what one app counted, that app's own count is used. The second value names the app.
 */
fun pickSteps(combined: Int, sources: Map<String, Int>, first: String? = null): Pair<Int, String?> {
    // One you put first yourself counts whatever the others say
    if (first != null) sources[first]?.takeIf { it > 0 }?.let { return it to first }
    val best = sources.maxByOrNull { it.value } ?: return combined to null
    return if (combined < best.value * 0.75) best.value to best.key else combined to null
}

/** Steps recorded by Android itself come under a name that differs per phone. */
fun isPhone(id: String) = id == "android" || id.startsWith("com.android.healthconnect.phone")

/** What the Steps card says about where the number comes from. Null when there's nothing to explain. */
fun stepsNote(d: Day): String? = when {
    d.stepsDirect != null -> "Today counts ${d.stepsDirect}'s own number, and nothing is added up across sources. You can change which one comes first in Settings, under Apps & Devices."
    !d.stepsAllowed -> "Health Connect isn't sharing steps with FitDash. Open Settings, Health Connect and tap Allow the Rest."
    d.stepsFailed -> "Steps couldn't be read just now, so this may be behind. Sync Diagnostics in Settings says why."
    d.stepsFrom != null -> "Using ${d.stepsFrom}'s own count. Health Connect's combined total is only ${"%,d".format(d.stepsCombined)}, because it ranks another source higher or leaves ${d.stepsFrom} out. " +
        "To fix that for every app, open Health Connect, then Manage data, Data sources and priority."
    d.stepSources.isEmpty() && d.steps == 0 -> "No app has sent any steps to Health Connect today. Open Google Health so it can sync."
    else -> null
}

/** A single reading, with when it was taken and which app sent it. */
data class Reading(val value: Double, val at: LocalDateTime, val app: String)

/** The newest weight and body fat in Health Connect, looked up separately because apps often send one without the other. */
data class BodySync(val weightAllowed: Boolean, val fatAllowed: Boolean, val weight: Reading?, val fat: Reading?)

fun readingText(r: Reading): String = "${dayTitle(r.at.toLocalDate())}, ${clock(r.at.hour * 60 + r.at.minute)}, from ${r.app}"

/** Why there's no recent body fat, and what to do about it. Null when there is one. */
fun fatNote(s: BodySync, today: LocalDate): String? = when {
    !s.fatAllowed -> "Health Connect isn't sharing body fat with FitDash. Open Settings, Health Connect and tap Allow the Rest."
    s.fat == null && s.weight == null -> "No weigh-ins in Health Connect for the last 30 days. Turn on Health Connect in the app your scale uses, or type them in."
    s.fat == null -> "${s.weight!!.app} sent your weight on ${dayTitle(s.weight.at.toLocalDate())}, but no app has sent body fat in the last 30 days. " +
        "In that app's Health Connect settings, turn on body fat as well as weight. If it isn't offered, log it here with your weight."
    daysBetween(s.fat.at.toLocalDate(), today) > 14 -> "The last body fat reading is ${daysBetween(s.fat.at.toLocalDate(), today)} days old."
    else -> null
}
