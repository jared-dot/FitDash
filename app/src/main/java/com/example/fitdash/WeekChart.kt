package com.example.fitdash

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** One bar: what's in it from the bottom up, the letter under it, and what it says when it's tapped. `said` is all of that for a screen reader. */
class WeekBarData(val letter: String, val parts: List<Pair<Double, Color>>, val value: String, val detail: String?, val said: String) { val sum get() = parts.sumOf { it.first } }

private val chartHeight = 132.dp
/** Room for the words over the tallest bar. */
private val headroom = 30.dp

/**
 * A week of bars, each split into its parts. The whole column of a day can be tapped: it stands out, and its exact number shows right over the bar. Another tap, or a tap on
 * another day, moves on. `of` is what the chart is about, so the choice is gone when that changes.
 */
@Composable
fun WeekChart(bars: List<WeekBarData>, of: Any, goal: Double? = null) {
    var chosen by remember(of) { mutableIntStateOf(-1) }
    // Kept for as long as the words take to fade
    var last by remember(of) { mutableIntStateOf(0) }
    val most = maxOf(bars.maxOf { it.sum }, goal ?: 0.0).coerceAtLeast(1.0).toFloat()
    val quiet = Track; val line = Muted
    val highest = bars.map { smooth((it.sum / most).toFloat()) }
    Box(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            bars.forEachIndexed { i, b ->
                val on = i == chosen
                val strength = smooth(if (chosen < 0 || on) 1f else 0.36f)
                Column(Modifier.weight(1f).clip(SmallShape).background(smooth(if (on) Ink.copy(alpha = 0.07f) else Color.Transparent)).selectable(on, role = Role.Button) { chosen = if (on) -1 else i; last = i }
                    .semantics(mergeDescendants = true) { contentDescription = b.said }.padding(bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Canvas(Modifier.fillMaxWidth().height(chartHeight + headroom)) {
                        val wide = size.width * 0.62f; val x = (size.width - wide) / 2; val full = size.height - headroom.toPx()
                        if (b.sum <= 0) { drawCircle(quiet, 2.5.dp.toPx(), Offset(size.width / 2, size.height - 3.dp.toPx())); return@Canvas }
                        val high = (highest[i] * full).coerceAtLeast(4.dp.toPx()); var y = size.height
                        val round = CornerRadius(minOf(5.dp.toPx(), high / 2))
                        clipPath(Path().apply { addRoundRect(RoundRect(Rect(x, size.height - high, x + wide, size.height), topLeft = round, topRight = round)) }) {
                            b.parts.filter { it.first > 0 }.forEachIndexed { k, (v, c) ->
                                val h = (v / b.sum).toFloat() * high; y -= h
                                drawRect(c, Offset(x, y), Size(wide, (h - if (k > 0 || b.parts.size > 1) 1.dp.toPx() else 0f).coerceAtLeast(0f)), alpha = strength)
                            }
                        }
                    }
                    Text(b.letter, color = smooth(if (on) Ink else Muted), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                }
            }
        }
        if (goal != null && goal > 0) Canvas(Modifier.fillMaxWidth().height(chartHeight + headroom)) {
            val y = size.height - (goal / most).toFloat() * (size.height - headroom.toPx())
            drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
        }
        val shown = bars.getOrNull(last)
        val there by animateFloatAsState(if (chosen >= 0) 1f else 0f, tween(140), label = "there")
        if (shown != null && (chosen >= 0 || there > 0f)) {
            // From one bar to the next it slides, and the first time it's right where it belongs
            val at by animateFloatAsState(last + 0.5f, spring(0.9f, 700f), label = "at"); val top = smooth(highest[last])
            Column(Modifier.layout { words, room ->
                val p = words.measure(room.copy(minWidth = 0, minHeight = 0))
                val x = (at / bars.size * room.maxWidth - p.width / 2f).roundToInt().coerceIn(0, (room.maxWidth - p.width).coerceAtLeast(0))
                val y = (headroom.toPx() + (1f - top) * chartHeight.toPx() - p.height - 6.dp.toPx()).roundToInt().coerceAtLeast(0)
                layout(room.maxWidth, (chartHeight + headroom).roundToPx()) { p.place(x, y) }
            }.graphicsLayer { alpha = there; val s = 0.94f + 0.06f * there; scaleX = s; scaleY = s }.clip(SmallShape).background(lerp(Raised, Ink, if (Look.now.dark) 0.10f else 0.04f)).border(1.dp, Line, SmallShape).padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(shown.value, color = Ink, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                if (shown.detail != null) Text(shown.detail, color = Muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
            }
        }
    }
}
