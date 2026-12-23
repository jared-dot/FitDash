package com.example.fitdash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * What was eaten against a goal. Both sides are rounded the way they're shown, so 140.3 of 140 g doesn't count as over. Without a goal there's nothing
 * to be over, and less than nothing eaten counts as nothing.
 */
data class GoalProgress(val eaten: Int, val goal: Int) {
    constructor(eaten: Double, goal: Int) : this(eaten.roundToInt(), goal)

    private val had get() = eaten.coerceAtLeast(0)
    /** What's still to go, and 0 once the goal is reached. */
    val left get() = if (goal <= 0) 0 else (goal - had).coerceAtLeast(0)
    val over get() = if (goal <= 0) 0 else (had - goal).coerceAtLeast(0)
    val isOver get() = over > 0
    /** How full the bar is, from 0 to 1. */
    val ratio get() = if (goal <= 0) 0f else (had / goal.toFloat()).coerceIn(0f, 1f)
    /** How far past the goal, as a share of the goal. 0.5 is half as much again. */
    val overRatio get() = if (goal <= 0) 0f else over / goal.toFloat()
    /** The striped part's share of the bar. True to scale, but wide enough to notice, and never so wide that it crowds out the goal. */
    val overShare get() = if (!isOver) 0f else (over / (goal + over).toFloat()).coerceIn(LEAST_OVER, MOST_OVER)
    /** "+22 g over", or null while there's room. */
    fun overText(unit: String): String? = if (isOver) "+%,d $unit over".format(over) else null
}

const val LEAST_OVER = 0.08f
const val MOST_OVER = 0.32f

/** Calories a little over are orange, and more than a tenth over are red. */
fun overColor(p: GoalProgress): Color = if (p.overRatio > 0.1f) Red else Orange

/** A progress bar that shows going past the goal: the goal itself stays full in its own color, then a gap, then a striped piece for the rest. */
@Composable
fun GoalBar(p: GoalProgress, color: Color, over: Color = Orange, modifier: Modifier = Modifier.fillMaxWidth().height(10.dp), track: Color = WindowTrack) = Canvas(modifier) {
    val round = CornerRadius(size.height / 2)
    if (!p.isOver) {
        drawRoundRect(track, cornerRadius = round)
        if (p.ratio > 0) drawRoundRect(color, size = Size((size.width * p.ratio).coerceAtLeast(size.height), size.height), cornerRadius = round)
        return@Canvas
    }
    val gap = 3.dp.toPx()
    val extra = (size.width - gap) * p.overShare
    val from = size.width - extra
    drawRoundRect(color, size = Size(from - gap, size.height), cornerRadius = round)
    clipPath(Path().apply { addRoundRect(RoundRect(Rect(from, 0f, size.width, size.height), round)) }) {
        drawRect(over.copy(alpha = 0.3f), Offset(from, 0f), Size(extra, size.height))
        val step = 5.dp.toPx()
        var x = from - size.height
        while (x < size.width) {
            drawLine(over, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 2.dp.toPx())
            x += step
        }
    }
}
