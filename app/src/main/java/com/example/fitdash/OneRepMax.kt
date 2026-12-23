package com.example.fitdash

import kotlin.math.exp

/** From here on a set says less about a true max, because its reps depend more on stamina. */
const val ROUGH_REPS = 10

val SetEntry.rough get() = reps >= ROUGH_REPS

/**
 * What to multiply a set's weight by for its estimated one-rep max. One rep is itself, and up to 9 it's Epley, 1 + reps / 30.
 * From 10 it's the average of Epley and Wathan, damped by up to 6%, because both run high on longer sets: Wathan by about 5% in
 * tests of up to 30 reps. That keeps 10 to 15 reps within 1% of Mayhew's formula, which did best in the same tests.
 */
fun repFactor(reps: Int): Double {
    if (reps <= 1) return 1.0
    val epley = 1 + reps / 30.0
    if (!isRough(reps)) return epley
    val wathan = 1 / (0.488 + 0.538 * exp(-0.075 * reps))
    val damping = 1 - 0.06 * (1 - exp(-(reps - 9) / 3.0))
    return (epley + wathan) / 2 * damping
}

private fun isRough(reps: Int) = reps >= ROUGH_REPS

/** The usual miss, as a share of the estimate: 4 to 6% predicting from a 5-rep max and 8 to 10% from a 10-rep max. A single is the max. */
fun errorShare(reps: Int): Double = if (reps <= 1) 0.0 else if (isRough(reps)) 0.09 else 0.05

/** Estimates from different kinds of sets miss in different ways, so a change only means something within one of these. */
enum class RepRange(val label: String) { LOW("1-2 reps"), STRENGTH("3-6 reps"), HIGH("7+ reps") }

fun repRange(reps: Int): RepRange = if (reps < 3) RepRange.LOW else if (reps <= 6) RepRange.STRENGTH else RepRange.HIGH

/** The set that stands for a period in a trend: the best one of 3 to 6 reps if there is any, otherwise the best of what's there. */
fun trendSet(sets: List<SetEntry>): SetEntry? = sets.filter { repRange(it.reps) == RepRange.STRENGTH }.maxByOrNull { it.e1rm } ?: sets.maxByOrNull { it.e1rm }

/** One period against another, for the coach. It's only up, down or a plateau when both come from the same rep range. */
fun e1rmChange(before: SetEntry, after: SetEntry): String {
    fun one(s: SetEntry) = "%.1f lbs".format(s.e1rm) + if (s.rough) " rough" else ""
    val (old, new) = repRange(before.reps) to repRange(after.reps)
    if (old != new) return "${one(before)} from ${before.reps} reps -> ${one(after)} from ${after.reps} reps (rep range changed from ${old.label} to ${new.label}, so this isn't a gain or a loss)"
    val change = (after.e1rm - before.e1rm) / before.e1rm.coerceAtLeast(1.0)
    return "${one(before)} -> ${one(after)} (${if (change < -0.02) "down" else if (change < 0.01) "plateau" else "up"}, both from ${new.label})"
}

/** "178.8 lbs ± 9", with ≈ in front when it comes from a long set. */
fun e1rmText(set: SetEntry): String =
    (if (set.rough) "≈ " else "") + "%.1f lbs".format(set.e1rm) + (Math.round(set.e1rm * errorShare(set.reps)).takeIf { it > 0 }?.let { " ± $it" } ?: "")

const val ROUGH_NOTE = "From 10 or more reps, so the error bar is wider: about ±9%, against ±5% for a set of 5."
const val SAME_WAY_NOTE = "Log each lift the same way every time. Either always count the bar or sled, such as a 45 lb barbell or a 105 lb hack squat sled, or never do. Switching looks like a change in strength."
