package com.example.fitdash

import kotlin.math.abs
import kotlin.math.roundToInt

const val INCREASE = "Increase"
const val HOLD = "Hold"
const val DECREASE = "Decrease"

/** `delta` is blank for a hold. `clear` means the trend is well outside the band, not just touching it. */
data class CalorieCall(val call: String, val delta: String, val why: String, val note: String = "", val clear: Boolean = false)

/** Weekly weight change to aim for, in pounds. Losing is negative. */
data class Pace(val low: Double, val high: Double, val phase: String) {
    val mid get() = (low + high) / 2
    val text get() = "${signed(low, "").trim()} to ${signed(high, "lb/wk")}"
}

/** Your pace setting is for a cut. A recomp aims to stay level, and a lean bulk to gain slowly. */
fun paceBand(t: Targets, me: Me, weight: Double?): Pace? {
    val phase = me.profile.phase ?: if (t.goalWeight == null || weight == null || abs(t.goalWeight - weight) < 1) null else if (t.goalWeight < weight) "Cut" else "Lean bulk"
    return when (phase) {
        "Cut" -> Pace(-maxOf(t.paceLow, t.paceHigh), -minOf(t.paceLow, t.paceHigh), "cut")
        "Recomp" -> Pace(-0.5, 0.25, "recomp")
        "Lean bulk" -> Pace(0.25, 0.5, "lean bulk")
        else -> null
    }
}

/** Days with food logged out of the last 7 full days. */
fun loggedDays(d: Day): Int = d.kcalDays.dropLast(1).takeLast(7).count { it > 0 }
private const val ENOUGH_LOGGED = 5

/** Health bodies advise against going lower than this without supervision. */
fun calorieFloor(me: Me) = if (me.female) 1200 else 1500

/**
 * Whether the daily calorie target should change, from the two-week weight trend. A pound a week is about 500 kcal a day.
 * It never cuts on a gappy food log, on a target that isn't being hit, or below the floor.
 */
fun calorieCall(d: Day, t: Targets, body: BodyStats?, me: Me): CalorieCall {
    val logged = loggedDays(d)
    val average = d.avgKcal
    val note = if (logged >= ENOUGH_LOGGED) "" else "Food is logged on $logged of the last 7 days. Fill the gaps before cutting any further."
    val protein = d.avgProtein?.takeIf { it < t.protein * 0.9 }?.let { " Protein first: you're ${t.protein - it} g a day short." }.orEmpty()
    fun hold(why: String) = CalorieCall(HOLD, "", why + protein, note)
    fun near(kcal: Double) = (kcal / 50).roundToInt() * 50

    val band = paceBand(t, me, body?.average) ?: return hold("Set your phase under Body Profile to get a call.")
    val rate = body?.rate
    if (rate == null || !body.enoughWeighIns) return hold("There aren't enough weigh-ins for a two-week trend yet. Two or more a week will do it.")
    val pace = "%.1f lb/wk".format(abs(rate))
    if (rate in band.low..band.high) return hold(if (abs(rate) < 0.05) "On track, holding steady." else "On track, ${if (rate < 0) "losing" else "gaining"} $pace.")
    if (band.phase == "cut" && t.goalWeight != null && body.average != null && body.average <= t.goalWeight) return hold("You're at your goal weight, so there's nothing left to cut.")

    if (rate < band.low) {
        val clear = band.low - rate >= 0.25
        val why = if (rate < -0.05) "Losing $pace, faster than your band, which risks muscle." else "Gaining too slowly at $pace."
        if (average != null && logged >= ENOUGH_LOGGED && average < t.kcal * 0.92)
            return CalorieCall(INCREASE, "~+${near((t.kcal - average).toDouble()).coerceAtLeast(100)} kcal", "$why You average %,d, so start by eating your full %,d.".format(average, t.kcal) + protein, note, clear)
        val from = near((band.low - rate) * 500).coerceIn(100, 250)
        return CalorieCall(INCREASE, "~+$from–${near((band.mid - rate) * 500).coerceIn(from + 50, 300)} kcal", why + protein, note, clear)
    }
    val why = if (abs(rate) < 0.1) "Weight has been flat for two weeks." else if (rate > 0) "Gaining $pace, faster than your band." else "Losing $pace, slower than your band."
    if (logged < ENOUGH_LOGGED) return hold("$why The food log has gaps, so your real intake isn't known yet.")
    if (average != null && average > t.kcal * 1.05) return hold("$why You average %,d against a target of %,d, so hit the current target first.".format(average, t.kcal))
    val room = (t.kcal - calorieFloor(me)) / 50 * 50
    if (room < 100) return hold("$why Your target is already close to the %,d kcal floor, so add steps instead of cutting food.".format(calorieFloor(me)))
    val to = near((rate - band.mid) * 500).coerceIn(150, 250).coerceAtMost(room)
    val from = near((rate - band.high) * 500).coerceIn(50, (to - 50).coerceAtLeast(50))
    return CalorieCall(DECREASE, "~−$from–$to kcal", why + protein, note, rate - band.high >= 0.25)
}

private const val CALL = "calorieCall (computed by the app, final): "

/** The inputs and the result, for the Week prompt. */
fun callSummary(d: Day, t: Targets, body: BodyStats?, me: Me): String = buildString {
    val c = calorieCall(d, t, body, me)
    appendLine("CALORIE CALL")
    append(callInputs(d, t, body, me))
    append(CALL + c.call + (if (c.delta.isEmpty()) "" else ", ${c.delta}") + " | ${c.why}" + if (c.note.isEmpty()) "" else " | ${c.note}")
}

private fun callInputs(d: Day, t: Targets, body: BodyStats?, me: Me): String = buildString {
    val logged = loggedDays(d)
    val band = paceBand(t, me, body?.average)
    appendLine("dailyCalorieTarget: ${t.kcal}")
    appendLine("averageIntakeLast7FullDays: ${d.avgKcal ?: "no data"}")
    appendLine("averageProteinLast7FullDays: ${d.avgProtein?.let { "$it g" } ?: "no data"} (goal ${t.protein} g)")
    appendLine("loggingCompleteness: $logged of 7 days${if (logged < ENOUGH_LOGGED) " (LOW)" else ""}")
    appendLine("weightChangeRate: " + (body?.rate?.takeIf { body.enoughWeighIns }?.let { signed(it, "lb/wk") + ", this week's average against two weeks earlier" } ?: "not enough weigh-ins"))
    appendLine("targetPaceBand: ${band?.text ?: "not set"}")
    appendLine("activePhase: ${band?.phase ?: "not set"}")
}

/** For the Today prompt: a change is only worth a mention once the two-week trend is clearly off. */
fun pendingCall(d: Day, t: Targets, body: BodyStats?, me: Me): String = buildString {
    val c = calorieCall(d, t, body, me)
    appendLine("TREND BACKGROUND (don't quote these)")
    append(callInputs(d, t, body, me))
    append("pendingCalorieAdjustment: " + if (c.call == HOLD || !c.clear) "none" else "${c.call} ${c.delta}, to confirm in the Week check-in")
}

/** Reads the app's own call back out of the text that was sent, so the shown call never depends on Gemini. */
fun callFrom(summary: String): CalorieCall? {
    val parts = (summary.lines().firstOrNull { it.startsWith(CALL) } ?: return null).removePrefix(CALL).split(" | ")
    return CalorieCall(parts[0].substringBefore(","), parts[0].substringAfter(", ", ""), parts.getOrElse(1) { "" }, parts.getOrElse(2) { "" })
}
