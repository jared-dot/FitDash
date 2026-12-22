package com.example.fitdash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.ceil

/*
 * The ring on each card shows progress. The bar inside it, the in-game "Workout window", shows what's left to act on:
 * rest or training days, time to walk, time to lights out, protein to fit in, and where today's weight sits.
 */

/** `level` is 0 when all is well, 1 to hurry, 2 when it probably won't fit. */
data class Gauge(val value: String, val note: String, val fraction: Float, val level: Int = 0)

data class WeekStrip(val days: List<Boolean>, val today: Int, val gauge: Gauge)

private fun plural(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

/** Monday to Sunday: days trained, workouts still to go and days left to fit them in. */
fun weekStrip(sets: List<SetEntry>, goal: Int, today: LocalDate): WeekStrip {
    val trained = workoutDays(sets).toSet()
    val monday = startOfWeek(today)
    val days = (0L..6L).map { monday.plusDays(it) in trained }
    val index = daysBetween(monday, today)
    val done = days.take(index + 1).count { it }
    val toGo = goal - done
    // Today still counts as a chance until something has been logged
    val left = 7 - index - if (days[index]) 1 else 0
    val gauge = when {
        toGo <= 0 -> Gauge("Goal hit", "That's ${plural(done, "workout")} this week. The strip resets on Monday.", 1f)
        left == 0 -> Gauge("$toGo short", "The week is over. A new one starts on Monday.", done / goal.toFloat(), 1)
        toGo > left -> Gauge("$toGo to go", "${plural(left, "day")} left this week, enough for ${plural(left, "more workout")}.", done / goal.toFloat(), 1)
        toGo == left -> Gauge("$toGo to go", "Train ${if (left == 1) "today or tomorrow".takeIf { days[index] } ?: "today" else "every day left"} to make it.", done / goal.toFloat(), 1)
        else -> Gauge("$toGo to go", "${plural(left, "day")} left this week to fit ${if (toGo == 1) "it" else "them"} in.", done / goal.toFloat())
    }
    return WeekStrip(days, index, gauge)
}

fun duration(minutes: Int) = if (minutes < 60) "$minutes min" else hm(minutes)

/** Time left to walk today. Steps reset at midnight, so a later bedtime doesn't add time. About 100 steps is a minute of walking. */
fun stepGauge(steps: Int, goal: Int, wake: Int?, bed: Int?, now: Int): Gauge {
    if (steps >= goal) return Gauge("Done", "Goal hit. Your streak is safe until tomorrow.", 1f)
    val start = wake ?: (7 * 60)
    val end = if (bed == null) 22 * 60 else if (bed > start) bed else 1440
    val span = (end - start).coerceAtLeast(60)
    val left = (end - now).coerceIn(0, span)
    val toGo = goal - steps
    val walk = ceil(toGo / 100.0).toInt()
    val note = "%,d steps to go, about %s of walking".format(toGo, duration(walk))
    val passed = 1f - left / span.toFloat()
    return when {
        left == 0 -> Gauge("Day's over", "$note.", 0f, 2)
        walk > left -> Gauge("${duration(left)} left", "$note. That's more than the time left.", left / span.toFloat(), 2)
        steps / goal.toFloat() < passed - 0.1f -> Gauge("${duration(left)} left", "$note. You're behind today's pace.", left / span.toFloat(), 1)
        else -> Gauge("${duration(left)} left", "$note.", left / span.toFloat())
    }
}

/** Counts down to the bedtime that fits the sleep goal before the usual wake time. */
fun sleepGauge(goal: Int, wake: Int?, now: Int): Gauge {
    if (wake == null) return Gauge("No data", "Needs a night of sleep data to learn your wake time.", 0f)
    val possible = (wake - now + 1440) % 1440
    if (possible in 1 until goal) return Gauge("Bed now", "That gets you ${hm(possible)} before your usual ${clock(wake)}.",
        possible / goal.toFloat(), if (possible < goal - 90) 2 else 1)
    val until = possible - goal + if (possible == 0) 1440 else 0
    return Gauge("${duration(until)} left", "Lights out by ${clock((wake - goal + 1440) % 1440)} gets you ${hm(goal)} before your usual ${clock(wake)}.",
        until / (1440 - goal).coerceAtLeast(1).toFloat(), if (until <= 60) 1 else 0)
}

fun proteinGauge(protein: Int, goal: Int, kcal: Int, kcalGoal: Int): Gauge {
    val toGo = goal - protein
    val room = kcalGoal - kcal
    val fraction = protein / goal.toFloat()
    val have = "$protein of $goal g."
    return when {
        kcal == 0 && protein == 0 -> Gauge("$goal g to go", "Nothing logged yet today.", 0f)
        toGo <= 0 -> Gauge("Done", if (room > 0) "$have %,d kcal left for the day.".format(room) else have, 1f)
        room <= 0 -> Gauge("$toGo g to go", "$have You've reached today's calorie goal.", fraction, 1)
        toGo * 4 > room -> Gauge("$toGo g to go", "$have %,d kcal left, so lean protein fits best.".format(room), fraction, 1)
        else -> Gauge("$toGo g to go", "$have %,d kcal left to fit it in.".format(room), fraction)
    }
}

/** Where the latest weigh-in sits between the lowest and highest of the last 4 weeks. */
data class WeightRange(val low: Double, val high: Double, val at: Float)

fun weightRange(points: List<Point>, today: LocalDate): WeightRange? {
    val recent = points.filter { it.date > today.minusDays(28) && it.date <= today }
    if (recent.size < 2) return null
    val low = recent.minOf { it.value }
    val high = recent.maxOf { it.value }
    return WeightRange(low, high, if (high - low < 0.05) 0.5f else ((recent.last().value - low) / (high - low)).toFloat())
}

/** Straight-line estimate from the last four weeks. */
fun goalPace(now: Double?, change: Double?, goal: Double?): String {
    if (now == null) return "Log a weigh-in to start."
    if (goal == null) return "Set a goal weight to see how long it could take."
    if (abs(now - goal) < 0.5) return "You're at your goal weight."
    if (change == null) return "A few weeks of weigh-ins will show your pace."
    val weekly = change / 4
    return when {
        abs(weekly) < 0.1 -> "Holding steady over the last 4 weeks."
        (goal - now) * weekly < 0 -> "Moving away from your goal over the last 4 weeks."
        else -> ceil((goal - now) / weekly).toInt().let { if (it > 104) "At this pace, more than 2 years to ${fmt(goal)} lbs." else "At this pace, about ${plural(it, "week")} to ${fmt(goal)} lbs." }
    }
}

/** Minutes after midnight, refreshed as the clock moves. */
@Composable
fun rememberMinute(): Int {
    fun now() = LocalTime.now().let { it.hour * 60 + it.minute }
    var minute by remember { mutableIntStateOf(now()) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); minute = now() } }
    return minute
}

fun tinted(accent: Color) = accent.copy(alpha = 0.2f).compositeOver(CardBg)
private fun levelColor(level: Int, accent: Color) = if (level == 2) Red else if (level == 1) Orange else accent

@Composable
fun WindowBox(title: String, value: String, note: String, accent: Color, valueColor: Color = Color.White, icon: Ico = Ico.Hourglass, bar: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(SmallShape).background(tinted(accent)).padding(horizontal = 12.dp, vertical = 11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = Color.White, fontSize = 15.sp)
            Text(value, Modifier.padding(horizontal = 8.dp), color = valueColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Icon24(icon, null, Color.White, 18.dp)
        }
        Spacer(Modifier.height(9.dp))
        bar()
        Text(note, Modifier.padding(top = 8.dp), color = Color(0xFFD5D5DE), fontSize = 13.sp)
    }
}

@Composable
fun GaugeWindow(title: String, g: Gauge, accent: Color, icon: Ico = Ico.Hourglass) =
    WindowBox(title, g.value, g.note, accent, if (g.level == 0) Color.White else levelColor(g.level, accent), icon) {
        Bar(g.fraction, levelColor(g.level, accent), Modifier.fillMaxWidth().height(9.dp), WindowTrack)
    }

@Composable
fun WeekWindow(week: WeekStrip) =
    WindowBox("Workout window", week.gauge.value, week.gauge.note, Pink, if (week.gauge.level == 0) Color.White else Orange) {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "Trained ${week.days.count { it }} days this week" },
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            week.days.forEachIndexed { i, trained ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val segment = Modifier.fillMaxWidth().height(9.dp).clip(CircleShape)
                    Box(when {
                        trained -> segment.background(Color(0xFFFFD6E5))
                        i == week.today -> segment.background(WindowTrack).border(1.5.dp, Color.White, CircleShape)
                        // Days gone by without a workout fade out, and days still open stay visible
                        i < week.today -> segment.background(Color(0x1AFFFFFF))
                        else -> segment.background(Color(0x59F2A7C3))
                    })
                    Text("MTWTFSS"[i].toString(), Modifier.padding(top = 3.dp), color = if (i == week.today) Color.White else Muted, fontSize = 11.sp, textAlign = TextAlign.Center)
                }
            }
        }
    }

@Composable
fun WeightWindow(range: WeightRange?, change: Double?, note: String) =
    WindowBox("4-week trend", change?.let { signed(it, "lbs") } ?: if (range == null) "Needs 2 weigh-ins" else "", note, Blue, icon = Ico.Calendar) {
        if (range == null) Bar(0f, Blue, Modifier.fillMaxWidth().height(9.dp), WindowTrack)
        else Column {
            Canvas(Modifier.fillMaxWidth().height(16.dp).semantics { contentDescription = "Latest weigh-in, from lowest to highest" }) {
                val h = 9.dp.toPx()
                val r = size.height / 2
                drawRoundRect(WindowTrack, Offset(0f, r - h / 2), Size(size.width, h), CornerRadius(h / 2))
                val x = r + range.at * (size.width - 2 * r)
                drawCircle(Color.White, r, Offset(x, r))
                drawCircle(Blue, r - 3.dp.toPx(), Offset(x, r))
            }
            Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("%.1f low".format(range.low), color = Muted, fontSize = 12.sp)
                Text("%.1f high".format(range.high), color = Muted, fontSize = 12.sp)
            }
        }
    }
