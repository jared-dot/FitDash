package com.example.fitdash

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** One bar: what's in it from the bottom up, the letter under it, and the number that shows on top of it. `said` is all of that for a screen reader. */
class WeekBarData(val letter: String, val parts: List<Pair<Double, Color>>, val value: String, val said: String) { val sum get() = parts.sumOf { it.first } }

private val chartHeight = 132.dp
/** Room for the number over the tallest bar. */
private val headroom = 26.dp

/** A week of bars, each split into its parts. A tap anywhere on it puts the calories on top of every bar at once, and another one takes them away. `labels` is kept by whoever shows it. */
@Composable
fun WeekChart(bars: List<WeekBarData>, labels: Boolean, goal: Double? = null, toggle: () -> Unit) {
    val most = maxOf(bars.maxOf { it.sum }, goal ?: 0.0).coerceAtLeast(1.0).toFloat()
    val quiet = Track; val line = Muted; val ground = lerp(CardBg, Ink, if (Look.now.dark) 0.16f else 0.09f)
    val high = bars.map { smooth((it.sum / most).toFloat()) }
    val there by animateFloatAsState(if (labels) 1f else 0f, tween(FADE_MS), label = "labels")
    Box(Modifier.fillMaxWidth().clip(SmallShape).clickable(role = Role.Button, onClickLabel = if (labels) "Hide the numbers" else "Show the numbers", onClick = toggle).semantics(mergeDescendants = true) { contentDescription = bars.filter { it.sum > 0 }.joinToString { it.said }.ifEmpty { "Nothing logged" } }) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.fillMaxWidth().height(chartHeight + headroom)) {
                val slot = size.width / bars.size; val wide = slot * 0.62f; val full = size.height - headroom.toPx()
                bars.forEachIndexed { i, b ->
                    val x = slot * i + (slot - wide) / 2
                    if (b.sum <= 0) { drawCircle(quiet, 2.5.dp.toPx(), Offset(x + wide / 2, size.height - 3.dp.toPx())); return@forEachIndexed }
                    val tall = (high[i] * full).coerceAtLeast(4.dp.toPx()); var y = size.height
                    val round = CornerRadius(minOf(5.dp.toPx(), tall / 2))
                    clipPath(Path().apply { addRoundRect(RoundRect(Rect(x, size.height - tall, x + wide, size.height), topLeft = round, topRight = round)) }) {
                        b.parts.filter { it.first > 0 }.forEach { (v, c) -> val h = (v / b.sum).toFloat() * tall; y -= h; drawRect(c, Offset(x, y), Size(wide, (h - if (b.parts.size > 1) 1.dp.toPx() else 0f).coerceAtLeast(0f))) }
                    }
                }
                if (goal != null && goal > 0) { val y = size.height - (goal / most).toFloat() * full; drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))) }
            }
            Row(Modifier.fillMaxWidth()) { bars.forEach { Text(it.letter, Modifier.weight(1f), color = Muted, fontSize = 12.sp, lineHeight = 16.sp, textAlign = TextAlign.Center, maxLines = 1) } }
        }
        if (labels || there > 0f) Row(Modifier.fillMaxWidth().height(chartHeight + headroom)) {
            bars.forEachIndexed { i, b ->
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    // Right on top of the bar, and it may be a little wider than that
                    if (b.sum > 0) Text(b.value, Modifier.layout { words, room ->
                        val p = words.measure(Constraints())
                        val y = (headroom.toPx() + (1f - high[i]) * chartHeight.toPx() - p.height - 3.dp.toPx()).roundToInt().coerceAtLeast(0)
                        layout(room.maxWidth, room.maxHeight) { p.place((room.maxWidth - p.width) / 2, y) }
                    }.graphicsLayer { alpha = there; translationY = (1f - there) * 6.dp.toPx() }.clip(RoundedCornerShape(5.dp)).background(ground).padding(horizontal = 4.dp, vertical = 2.dp), color = Ink, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
