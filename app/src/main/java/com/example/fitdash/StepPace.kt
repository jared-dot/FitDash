package com.example.fitdash

import android.content.SharedPreferences
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

enum class StepPace {
    GOAL_MET,
    /** Too early to say anything. */
    EARLY_DAY,
    ON_TRACK,
    /** The only one that warns. */
    BEHIND_PACE,
    /** Far behind with the day nearly over, when a warning no longer helps. */
    LATE_WINDOW
}

/** The part of the day you're usually up and about, in minutes after midnight. */
data class ActiveWindow(val from: Int = 7 * 60, val to: Int = 22 * 60) {
    /** Steps start again at midnight, so a window that runs past it ends there. At least an hour long. */
    private val end get() = if (to > from) to else 1440
    private val span get() = (end - from).coerceAtLeast(60)
    /** How much of it has gone by, from 0 to 1. */
    fun progress(now: Int): Double = ((now - from) / span.toDouble()).coerceIn(0.0, 1.0)
    fun minutesLeft(now: Int): Int = (from + span - now).coerceIn(0, span)
}

/** Judges steps against how much of the active day has gone by, instead of against the whole goal from the morning on. */
object StepPaceEvaluator {
    /** Nothing is said before this much of the day has passed. */
    const val GRACE = 0.55
    const val LATE_DAY = 0.80
    const val NEARLY_OVER = 0.92
    /** This share of the expected steps is always fine. */
    const val ENOUGH = 0.75
    /** Fewer than this share is behind. Late in the day it takes ENOUGH, because there's less time to catch up. */
    const val TOO_FEW = 0.65

    fun expectedSteps(goal: Int, now: Int, window: ActiveWindow = ActiveWindow()): Int = (goal.coerceAtLeast(0) * window.progress(now)).roundToInt()

    /** `strict` keeps warning until the day is over. */
    fun evaluate(steps: Int, goal: Int, now: Int, window: ActiveWindow = ActiveWindow(), strict: Boolean = false): StepPace {
        if (steps >= goal) return StepPace.GOAL_MET
        val progress = window.progress(now)
        if (progress < GRACE) return StepPace.EARLY_DAY
        val expected = goal * progress
        if (steps >= expected * if (progress >= LATE_DAY) ENOUGH else TOO_FEW) return StepPace.ON_TRACK
        return if (progress >= NEARLY_OVER && !strict) StepPace.LATE_WINDOW else StepPace.BEHIND_PACE
    }
}

/** The steps card's callout. Without any steps on record there's nothing to judge. */
fun stepsFlag(d: Day, t: Targets, now: Int): Flag? {
    if (d.steps == 0 && d.stepDays.none { it > 0 }) return null
    return when (StepPaceEvaluator.evaluate(d.steps, t.steps, now, t.activeDay, strict = !t.smartPace)) {
        // Red once walking the rest, at about 100 steps a minute, no longer fits
        StepPace.BEHIND_PACE -> Flag("Behind Pace", if ((t.steps - d.steps) / 100.0 > t.activeDay.minutesLeft(now)) 2 else 1)
        StepPace.LATE_WINDOW -> Flag("Day Almost Over", 0, calm = true)
        else -> null
    }
}

fun activeWindow(p: SharedPreferences) = ActiveWindow(p.getInt("active_from", 7 * 60), p.getInt("active_to", 22 * 60))

@Composable
fun StepPaceSettings(t: Targets, changed: () -> Unit) {
    val p = prefs(LocalContext.current)
    var picking by remember { mutableStateOf<String?>(null) }
    TimeRow("Active day starts", t.activeDay.from, "Set") { picking = "active_from" }
    TimeRow("Active day ends", t.activeDay.to, "Set") { picking = "active_to" }
    Text("Behind Pace only shows once more than half of this time has passed and you're well short of the steps expected by then.", color = Muted, fontSize = 13.sp)
    Rule()
    ToggleRow("Smart Pace Warnings", "Ends the day with a calm note instead of a warning. Off keeps warning until the day is over.", t.smartPace) { p.edit().putBoolean("smart_pace", it).apply(); changed() }
    picking?.let { key ->
        val start = key == "active_from"
        TimePanel(if (start) "Active day starts" else "Active day ends", if (start) t.activeDay.from else t.activeDay.to, canClear = p.contains(key), { picking = null }) { minutes ->
            picking = null
            p.edit().apply { if (minutes == null) remove(key) else putInt(key, minutes) }.apply()
            changed()
        }
    }
}
