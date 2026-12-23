package com.example.fitdash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

val rangeLabels = listOf("1m", "3m", "6m", "1y", "all")
private val rangeMonths = listOf(1L, 3L, 6L, 12L, null)

fun inRange(points: List<Point>, range: Int, today: LocalDate): List<Point> {
    val from = rangeMonths[range]?.let { today.minusMonths(it) } ?: return points
    return points.filter { it.date >= from }
}

private val shortDate = DateTimeFormatter.ofPattern("d MMM")
private val longDate = DateTimeFormatter.ofPattern("MMMM d yyyy")

@Composable
fun GraphTab(all: List<SetEntry>, won: Set<Long>, mine: List<SetEntry>, movements: Movements, flip: (Session) -> Unit, defaultMetric: Metric) {
    val p = prefs(LocalContext.current)
    val today = LocalDate.now()
    var metric by rememberSaveable { mutableStateOf(defaultMetric) }
    var range by rememberSaveable { mutableIntStateOf(rangeLabels.lastIndex) }
    val usual = remember(mine) { mine.filter { it.done && it.reps > 0 }.groupingBy { it.reps }.eachCount().maxByOrNull { it.value }?.key ?: 5 }
    var reps by rememberSaveable { mutableIntStateOf(usual) }
    var menu by remember { mutableStateOf(false) }
    var dots by remember { mutableStateOf(p.getBoolean("graph_dots", true)) }
    var trend by remember { mutableStateOf(p.getBoolean("graph_trend", true)) }
    var zero by remember { mutableStateOf(p.getBoolean("graph_zero", true)) }
    val points = remember(mine, metric, range, reps) { inRange(series(mine, metric, reps), range, today) }
    val ranges = remember(mine, metric, points) { if (metric == Metric.E1rm) pointRanges(mine, points) else null }
    // Nothing is selected until a point is tapped
    var picked by remember(points) { mutableIntStateOf(-1) }
    var opened by remember { mutableStateOf<LocalDate?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Picker(Metric.entries.map { it.label }, metric.ordinal, Modifier.weight(1f)) { metric = Metric.entries[it] }
            Box {
                IconBtn(Ico.More, "Graph options") { menu = true }
                Menu(menu, { menu = false }) {
                    MenuItem(if (dots) "Hide points" else "Show points") { menu = false; dots = !dots; p.edit().putBoolean("graph_dots", dots).apply() }
                    MenuItem(if (trend) "Hide trend line" else "Show trend line") { menu = false; trend = !trend; p.edit().putBoolean("graph_trend", trend).apply() }
                    MenuItem(if (zero) "Zoom Y axis to data" else "Start Y axis at 0") { menu = false; zero = !zero; p.edit().putBoolean("graph_zero", zero).apply() }
                }
            }
        }
        if (metric.needsReps) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (metric == Metric.Records) "Best weight for at least" else "Heaviest set of exactly", Modifier.weight(1f), color = Muted, fontSize = 14.sp)
            IconBtn(Ico.Left, "Fewer reps", if (reps > 1) Color.White else Track) { if (reps > 1) reps-- }
            Text("$reps ${if (reps == 1) "rep" else "reps"}", Modifier.width(64.dp), color = Color.White, fontSize = 16.sp, textAlign = TextAlign.Center)
            IconBtn(Ico.Right, "More reps") { if (reps < 50) reps++ }
        }
        Segments(rangeLabels, range) { range = it }
        if (points.isEmpty()) Text(
            if (mine.none { it.done }) "Finish a set to start this graph." else "Nothing to show here. Try a longer time range" +
                if (metric.needsReps) " or a different rep count." else ".", Modifier.padding(vertical = 24.dp), color = Muted)
        else {
            Box(Modifier.card().padding(10.dp)) {
                LineChart(points, picked, { picked = it }, Pink, showPoints = dots, showTrend = trend, fromZero = zero,
                    label = "${metric.label}, ${points.size} workouts", groups = ranges)
            }
            if (metric == Metric.E1rm && remember(mine) { val done = mine.filter { it.done }; headline(done).size < done.size })
                Text("Primary sets only. Secondary ones are left out, because they're done tired.", color = Muted, fontSize = 13.sp)
            ranges?.let { rangeChange(points, it) { d -> d.format(shortDate) } }?.let { Text(it, color = Gold, fontSize = 13.sp) }
            val point = points.getOrNull(picked)
            Row(Modifier.fillMaxWidth().card().clickable(enabled = point != null, onClickLabel = "Open this day's workout") { opened = point?.date }
                .heightIn(min = 72.dp).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (point == null) Text("Tap a point on the graph to view more details", Modifier.fillMaxWidth(), color = Muted, fontSize = 15.sp, textAlign = TextAlign.Center)
                else {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val rough = metric == Metric.E1rm && trendSet(headline(mine).filter { it.done && it.reps > 0 && it.date == point.date.toString() })?.rough == true
                        Text(buildAnnotatedString {
                            if (rough) append("≈ ")
                            append("%,.1f ${metric.unit}".format(point.value).replace(".0 reps", " reps"))
                            withStyle(SpanStyle(Muted, 15.sp, FontWeight.Normal)) { append(" (${pointDetail(mine, metric, reps, point.date)})") }
                        }, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        Text(point.date.format(longDate) + if (rough) ", rougher estimate at 10+ reps" else "", color = Muted, fontSize = 14.sp)
                    }
                    Icon24(Ico.Right, null, Muted, 20.dp)
                }
            }
        }
    }
    opened?.let { DayPanel(it, all, won, mine.firstOrNull()?.exercise, movements, flip) { opened = null } }
}

/**
 * Dates run to scale, so gaps between workouts show as gaps. `picked` is the ringed point, or -1. With `groups`, points of different kinds are
 * joined by a faint dashed line, and the trend only follows the newest kind.
 */
@Composable
fun LineChart(points: List<Point>, picked: Int, pick: (Int) -> Unit, color: Color, label: String, height: Dp = 300.dp,
    showPoints: Boolean = true, showTrend: Boolean = true, fromZero: Boolean = true, goal: Double? = null, groups: List<Any>? = null) {
    val measure = rememberTextMeasurer()
    val style = TextStyle(color = Muted, fontSize = 12.sp)
    val least = minOf(points.minOf { it.value }, goal ?: Double.MAX_VALUE)
    val high = maxOf(points.maxOf { it.value }, goal ?: 0.0)
    val low = (least - (high - least) * 0.04).coerceAtLeast(0.0)
    val ticks = remember(points, goal, fromZero) { axisTicks(low, high, fromZero) }
    val first = points.first().date.toEpochDay()
    val span = (points.last().date.toEpochDay() - first).coerceAtLeast(1)
    fun across(i: Int): Float = if (points.size == 1) 0.5f else (points[i].date.toEpochDay() - first).toFloat() / span

    Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = "Graph: $label" }.pointerInput(points) {
        detectTapGestures { tap ->
            val left = 42.dp.toPx()
            val x = (tap.x - left) / (size.width - left - 10.dp.toPx())
            pick(points.indices.minByOrNull { abs(across(it) - x) } ?: 0)
        }
    }) {
        val left = 42.dp.toPx()
        val right = size.width - 10.dp.toPx()
        val top = 10.dp.toPx()
        val bottom = size.height - 26.dp.toPx()
        val lowest = ticks.first()
        val range = ticks.last() - lowest
        fun yOf(v: Double) = (bottom - (v - lowest) / range * (bottom - top)).toFloat()
        fun spot(i: Int) = Offset(left + across(i) * (right - left), yOf(points[i].value))

        for (t in ticks) {
            val y = yOf(t)
            drawLine(Line, Offset(left, y), Offset(right, y), 1.dp.toPx())
            val text = measure.measure(if (t >= 10_000) "%.0fk".format(t / 1000) else fmt(t), style)
            drawText(text, topLeft = Offset(left - 8.dp.toPx() - text.size.width, y - text.size.height / 2f))
        }
        val line = Path()
        points.indices.forEach { i -> val s = spot(i); if (i == 0) line.moveTo(s.x, s.y) else line.lineTo(s.x, s.y) }
        if (points.size > 1) {
            val area = Path().apply {
                addPath(line); lineTo(spot(points.lastIndex).x, bottom); lineTo(spot(0).x, bottom); close()
            }
            // A fill only makes sense when the axis starts at zero
            if (lowest == 0.0) drawPath(area, color.copy(alpha = 0.16f))
            if (groups == null || groups.distinct().size < 2) drawPath(line, color, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
            else for (i in 1..points.lastIndex) if (groups[i] == groups[i - 1]) drawLine(color, spot(i - 1), spot(i), 2.dp.toPx(), StrokeCap.Round)
                else drawLine(color.copy(alpha = 0.45f), spot(i - 1), spot(i), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())))
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx()))
        val trended = points.indices.filter { groups == null || groups[it] == groups.last() }
        if (showTrend) trendLine(trended.map { points[it] })?.let { (a, b) ->
            drawLine(Red, Offset(spot(trended.first()).x, yOf(a.coerceIn(lowest, ticks.last()))), Offset(spot(trended.last()).x, yOf(b.coerceIn(lowest, ticks.last()))), 1.5.dp.toPx(), pathEffect = dash)
        }
        if (goal != null) drawLine(Color.White, Offset(left, yOf(goal)), Offset(right, yOf(goal)), 1.5.dp.toPx(), pathEffect = dash)
        if (showPoints && points.size <= 80) points.indices.forEach { drawCircle(color, 3.5.dp.toPx(), spot(it)) }
        if (picked in points.indices) {
            val chosen = spot(picked)
            drawCircle(Color.White.copy(alpha = 0.22f), 13.dp.toPx(), chosen)
            drawCircle(Color.White, 8.dp.toPx(), chosen, style = Stroke(2.dp.toPx()))
            drawCircle(color, 4.5.dp.toPx(), chosen)
        }

        val years = points.first().date.year != points.last().date.year
        val format = if (years) DateTimeFormatter.ofPattern("MMM yyyy") else shortDate
        val dates = if (span < 2) listOf(0L to 0.5f).takeIf { points.size == 1 } ?: listOf(0L to 0f, span to 1f)
            else listOf(0L to 0f, span / 2 to 0.5f, span to 1f)
        for ((day, at) in dates) {
            val text = measure.measure(LocalDate.ofEpochDay(first + day).format(format), style)
            val x = (left + at * (right - left) - text.size.width * at).coerceAtMost(size.width - text.size.width)
            drawText(text, topLeft = Offset(x, bottom + 8.dp.toPx()))
        }
    }
}
