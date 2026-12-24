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
}

/** Lean mass as reported, or worked out from weight and body fat. */
val BodyScan.leanMass: Double? get() = lean ?: weight?.let { it * (1 - fat / 100) }
val BodyScan.fatMass: Double? get() = weight?.let { it * fat / 100 }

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

/** "−5.5 points body fat, +3.2 lbs lean, −9.1 lbs fat" between two scans. */
fun scanChange(old: BodyScan, new: BodyScan): String = listOfNotNull(
    signed(new.fat - old.fat, "points") + " body fat",
    old.leanMass?.let { a -> new.leanMass?.let { signed(it - a, "lbs") + " lean" } },
    old.fatMass?.let { a -> new.fatMass?.let { signed(it - a, "lbs") + " fat" } }).joinToString(", ")

/** Scale readings, with each DEXA scan standing in for that day's reading. */
fun timeline(body: List<BodyEntry>, scans: List<BodyScan>): List<BodyEntry> {
    val days = body.associateBy { it.date }
    return (days + scans.associate { it.date to BodyEntry(it.date, it.weight ?: days[it.date]?.weight, it.fat, DEXA) }).values.sortedBy { it.date }
}

/** How far the scale was from a scan, going by its readings within two weeks of it. */
fun scaleGap(scan: BodyScan, body: List<BodyEntry>): Double? {
    val day = LocalDate.parse(scan.date)
    return body.filter { it.source != DEXA && it.fat != null && abs(daysBetween(day, LocalDate.parse(it.date))) <= 14 }.mapNotNull { it.fat }
        .takeIf { it.isNotEmpty() }?.average()?.let { Math.round((scan.fat - it) * 10) / 10.0 }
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
    fun line(s: BodyScan) = "%.1f%% body fat".format(s.fat) + (s.weight?.let { ", %.1f lbs".format(it) } ?: "") + (s.leanMass?.let { ", %.1f lbs lean mass".format(it) } ?: "") + " on ${s.date} (${scanAge(s, today)})"
    val anchor = me.anchor
    appendLine("dexaAnchor (GROUND TRUTH): ${anchor?.let { line(it) } ?: "no scan yet"}")
    me.previous?.let { appendLine("previousDexa (GROUND TRUTH): ${line(it)}. Change since: ${scanChange(it, anchor!!)}") }
    if (body?.weight != null) {
        appendLine("scaleWeight: %.1f lbs on ${body.weight.date}".format(body.weight.value) + (t.goalWeight?.let { ", ${signed(it - body.weight.value, "lbs")} to goal" } ?: ""))
        if (body.weights.size > 1) appendLine("latestWeighIns: " + body.weights.takeLast(7).joinToString { "%.1f on ${it.date}".format(it.value) })
        body.rate?.takeIf { body.enoughWeighIns }?.let { appendLine("rate: ${signed(it, "lbs")} a week over the last two weeks") }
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
