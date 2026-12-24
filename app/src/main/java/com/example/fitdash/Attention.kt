package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.ceil

/** A short callout for a card that needs attention. `level` 1 is a nudge, 2 is a warning. A `calm` one only says how things are, with no mark on the ring. */
data class Flag(val label: String, val level: Int, val calm: Boolean = false)

/** What the badge on a ring shows. Only red ones look like an alarm. Orange is a heads-up: a clock for what's still to do, or a trend line for a direction. */
enum class Mark { ALARM, CLOCK, TREND }

private val directions = setOf("Off Trend", "Over Target", "Sleep Debt")
val Flag.mark: Mark? get() = if (calm) null else if (level >= 2) Mark.ALARM else if (label in directions) Mark.TREND else Mark.CLOCK

fun levelColor(level: Int, accent: Color) = if (level >= 2) Red else if (level == 1) Orange else accent

/** Compares days since the last workout with the gap the weekly goal allows. Four a week means one every two days. */
fun strengthFlag(sets: List<SetEntry>, goal: Int, today: LocalDate): Flag? {
    val last = workoutDays(sets).lastOrNull { it <= today } ?: return null
    val toGo = goal - workoutsThisWeek(sets, today)
    if (toGo <= 0) return null
    val since = daysBetween(last, today)
    val gap = ceil(7.0 / goal).toInt()
    val left = 7 - daysBetween(startOfWeek(today), today) - if (since == 0) 1 else 0
    return when {
        since > 2 * gap -> Flag("Workout Overdue", 2)
        since > gap -> Flag("Workout Due", 1)
        toGo > left -> Flag("Off Pace", 1)
        else -> null
    }
}

fun sleepFlag(d: Day, t: Targets): Flag? {
    val debt = -sleepBalance(d, t.sleepMin)
    return when {
        d.sleepMin in 1 until 6 * 60 -> Flag("Low Sleep", 2)
        debt >= 10 * 60 -> Flag("High Sleep Debt", 2)
        debt >= 5 * 60 -> Flag("Sleep Debt", 1)
        else -> null
    }
}

fun nutritionFlag(d: Day, t: Targets, now: Int): Flag? {
    val ratio = d.kcal / t.kcal.toFloat()
    return when {
        ratio > 1.1f -> Flag("Over Target", 2)
        ratio > 1f -> Flag("Over Target", 1)
        // Only worth saying once most of the day's food has been logged
        now >= 20 * 60 && d.kcal > 0 && d.protein < t.protein * 0.6 -> Flag("Low Protein", 1)
        else -> null
    }
}

fun weightFlag(b: BodyStats, goal: Double?): Flag? {
    val now = b.average ?: return null
    val change = b.change ?: return null
    if (goal == null || kotlin.math.abs(goal - now) < 0.5) return null
    return if ((goal - now) * change < 0 && kotlin.math.abs(change) >= 1.0) Flag("Off Trend", 1) else null
}

@Composable
fun Callout(flag: Flag) {
    val color = if (flag.calm) Blue else levelColor(flag.level, Orange)
    Row(Modifier.background(color.copy(alpha = if (Look.now.signature) 0.16f else 0.13f), RoundedCornerShape(6.dp)).padding(start = 6.dp, end = 9.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon24(when (flag.mark) { Mark.ALARM -> Ico.Alert; Mark.TREND -> Ico.Trend; else -> Ico.Clock }, null, onTint(color), 15.dp)
        Text(flag.label, color = onTint(color), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}
