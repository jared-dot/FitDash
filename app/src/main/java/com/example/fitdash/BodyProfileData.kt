package com.example.fitdash

import java.time.LocalDate
import java.time.Period
import kotlin.math.abs

val phases = listOf("Cut", "Recomp", "Lean bulk")
val sexes = listOf("Male", "Female")

/** Everything about you that isn't a daily number, as the coach and the strength level use it. */
class Me(val profile: BodyProfile = BodyProfile(), val scans: List<BodyScan> = emptyList(), val mapping: Map<String, ExerciseMapping> = emptyMap()) {
    val female get() = profile.sex == "Female"
    /** The most recent scan. Scale readings are compared with it and never change it. */
    val anchor get() = scans.maxByOrNull { it.date }
    val previous get() = scans.sortedByDescending { it.date }.getOrNull(1)
    /** From the latest scan: what the goal check is worked out from. */
    val fatFreeMassLbs get() = anchor?.fatFreeMassLbs
}

fun heightText(inches: Double): String = "${(inches / 12).toInt()} ft ${fmt(Math.round((inches % 12) * 10) / 10.0)} in"

fun lengthOfTime(from: LocalDate, to: LocalDate): String {
    val p = Period.between(from, to)
    fun count(n: Int, word: String) = "$n $word${if (n == 1) "" else "s"}"
    return when {
        p.years > 0 -> count(p.years, "year") + if (p.months > 0) " " + count(p.months, "month") else ""
        p.months > 0 -> count(p.months, "month")
        else -> count(daysBetween(from, to), "day")
    }
}

fun scanAge(scan: BodyScan, today: LocalDate): String = LocalDate.parse(scan.date).let { if (it >= today) "today" else lengthOfTime(it, today) + " ago" }

/** "−5.5 points body fat, +3.2 lbs fat-free mass, −9.1 lbs fat" between two scans. Lean soft tissue joins in once both scans have it. */
fun scanChange(old: BodyScan, new: BodyScan): String = listOfNotNull(
    old.fatPercent?.let { a -> new.fatPercent?.let { signed(it - a, "points") + " body fat" } },
    usableLean(old)?.let { a -> usableLean(new)?.let { signed(it - a, "lbs") + " lean soft tissue" } },
    old.fatFreeMassLbs?.let { a -> new.fatFreeMassLbs?.let { signed(it - a, "lbs") + " fat-free mass" } },
    old.fatLbs?.let { a -> new.fatLbs?.let { signed(it - a, "lbs") + " fat" } }).joinToString(", ")

private fun usableLean(s: BodyScan) = s.leanSoftTissueLbs?.takeIf { scanProblem(s) == null }

/** Scale readings, with each DEXA scan standing in for that day's body fat. Its weight is calculated, not weighed, so it never joins the scale's. */
fun timeline(body: List<BodyEntry>, scans: List<BodyScan>): List<BodyEntry> {
    val days = body.associateBy { it.date }
    return (days + scans.filter { it.fatPercent != null }.associate { it.date to BodyEntry(it.date, days[it.date]?.weight, it.fatPercent, DEXA) }).values.sortedBy { it.date }
}

/** How far the scale was from a scan, going by its readings within two weeks of it. */
fun scaleGap(scan: BodyScan, body: List<BodyEntry>): Double? {
    val day = LocalDate.parse(scan.date)
    return body.filter { it.source != DEXA && it.fat != null && abs(daysBetween(day, LocalDate.parse(it.date))) <= 14 }.mapNotNull { it.fat }
        .takeIf { it.isNotEmpty() }?.average()?.let { scale -> scan.fatPercent?.let { Math.round((it - scale) * 10) / 10.0 } }
}

/** The profile lines both coach prompts start with. */
fun aboutMe(me: Me, t: Targets, body: BodyStats?, today: LocalDate): String = buildString {
    val p = me.profile
    appendLine("ABOUT ME")
    appendLine("height: ${p.height?.let { heightText(it) } ?: "not given"}")
    appendLine("sex: ${p.sex?.lowercase() ?: "not given"}")
    appendLine("liftingExperience: ${p.since?.let { lengthOfTime(LocalDate.parse(it), today) } ?: "not given"}")
    appendLine("currentPhase: ${p.phase?.lowercase() ?: "not given"}")
    appendLine("goalWeight: ${t.goalWeight?.let { "${fmt(it)} lbs" } ?: "not set"}" + (t.goalFat?.let { ", goal body fat ${fmt(it)}%" } ?: ""))
    fun line(s: BodyScan) = "${scanExport(s)}, on ${s.date} (${scanAge(s, today)})"
    val anchor = me.anchor
    appendLine("dexaAnchor (GROUND TRUTH): ${anchor?.let { line(it) } ?: "no scan yet"}")
    me.previous?.let { appendLine("previousDexa (GROUND TRUTH): ${line(it)}. Change since: ${scanChange(it, anchor!!)}") }
    if (body?.weight != null) {
        appendLine("scaleWeight: %.1f lbs on ${body.weight.date}".format(body.weight.value) + (t.goalWeight?.let { ", ${signed(it - body.weight.value, "lbs")} to goal" } ?: ""))
        body.weekChange?.let { appendLine("weeklyTrend: ${signed(it, "lbs")} against last week's average") }
        body.change?.let { appendLine("changeOver4Weeks: ${signed(it, "lbs")}") }
        val raw = body.rawFat
        if (raw?.fat != null && raw.source != DEXA) appendLine("scaleBodyFat (ESTIMATE): %.1f%% on ${raw.date}".format(calibratedFat(raw, t)) +
            if (t.calibrated) " (scale reading ${calibration(raw.fat, t)}, my own calibration)" else " (uncorrected scale reading)")
        body.fatChange?.let { appendLine("scaleBodyFatChangeOver4Weeks (ESTIMATE): ${signed(it, "points")}") }
    }
}.trimEnd()

/** "18.5% × 1.6 + 2" */
fun calibration(raw: Double, t: Targets): String = "%.1f%%".format(raw) + (if (t.fatMultiplier != 1.0) " × ${fmt(t.fatMultiplier)}" else "") +
    (if (t.fatOffset > 0) " + ${fmt(t.fatOffset)}" else if (t.fatOffset < 0) " − ${fmt(-t.fatOffset)}" else "")
