package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.YearMonth
import kotlinx.coroutines.delay

/* Pieces that the trackers and reports share. */

/** The tables for water, readings, programs and the rest. */
@Composable
fun rememberTrack(): TrackDao { val c = LocalContext.current; return remember { database(c).track() } }

fun timeOf(at: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault())
fun clockOf(at: Long): String = timeOf(at).let { clock(it.hour * 60 + it.minute) }
/** Now on today, and noon on any other day. */
fun momentOn(date: LocalDate): Long = if (date == LocalDate.now()) System.currentTimeMillis() else date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** Goes up once a second while `on`. */
@Composable
fun rememberSeconds(on: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(on) { now = System.currentTimeMillis(); while (on) { delay(1000 - System.currentTimeMillis() % 1000); now = System.currentTimeMillis() } }
    return now
}

/** A number that stands for the whole card. */
@Composable
fun Big(value: String, unit: String = "", color: Color = Ink) = Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(value, color = color, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
    if (unit.isNotEmpty()) Text(unit, Modifier.padding(bottom = 4.dp), color = Muted, fontSize = 15.sp)
}

@Composable
fun CardHead(text: String, color: Color = Ink) = Text(text, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

/** A line over time with its own range. Tapping the line reads a day off it. */
@Composable
fun TrendChart(points: List<Point>, color: Color, label: String, goal: Double? = null, fromZero: Boolean = false, text: (Double) -> String) {
    if (points.size < 2) { Caption(if (points.isEmpty()) "Nothing recorded yet." else "${text(points.first().value)} ${dayTitle(points.first().date).let { if (it == "Today" || it == "Yesterday") it.lowercase() else "on $it" }}. The chart starts with the second day."); return }
    val today = LocalDate.now()
    var range by rememberSaveable(label) { mutableIntStateOf(1) }
    val shown = remember(points, range) { inRange(points, range, today).takeIf { it.size > 1 } ?: points.takeLast(2) }
    var picked by remember(shown) { mutableIntStateOf(shown.lastIndex) }
    shown.getOrNull(picked)?.let { p -> Row { Text(dayTitle(p.date), Modifier.weight(1f), color = Muted, fontSize = 14.sp); Text(text(p.value), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) } }
    LineChart(shown, picked, { picked = it }, color, label, 190.dp, showPoints = shown.size <= 45, showTrend = false, fromZero = fromZero, goal = goal)
    Segments(rangeLabels, range, compact = true) { range = it }
}

/** One of five, for how something feels. */
@Composable
fun Five(label: String, value: Int?, low: String, high: String, color: Color, pick: (Int?) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
    if (label.isNotEmpty()) Row { Text(label, Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium); Text(value?.let { "$it of 5" } ?: "Skipped", color = Muted, fontSize = 13.sp) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        (1..5).forEach { i ->
            val on = value == i
            Box(Modifier.weight(1f).height(44.dp).clip(SmallShape).background(if (on) fillOf(color) else Well).border(1.dp, if (on) color else Line, SmallShape).semantics { selected = on; contentDescription = "$label $i of 5" }
                .clickable(role = Role.RadioButton) { pick(if (on) null else i) }, contentAlignment = Alignment.Center) { Text("$i", color = if (on) textOn(fillOf(color)) else Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
    Row { Text(low, Modifier.weight(1f), color = Muted, fontSize = 12.sp); Text(high, color = Muted, fontSize = 12.sp) }
}

/** The arrows and the date over a page that's about one day. Tomorrow can't be reached, unless `ahead` allows it. */
@Composable
fun DayBar(date: LocalDate, ahead: Long = 0, change: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    var calendar by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().barRow(), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ico.Left, "Previous day") { change(date.minusDays(1)) }
        Text(dayTitle(date), Modifier.weight(1f).clip(SmallShape).clickable(onClickLabel = "Pick a day") { calendar = true }.padding(vertical = 10.dp), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (date < today.plusDays(ahead)) IconBtn(Ico.Right, "Next day") { change(date.plusDays(1)) } else Spacer(Modifier.width(48.dp))
    }
    if (calendar) CalendarPanel(emptySet(), date, { calendar = false }) { calendar = false; change(minOf(it, today.plusDays(ahead))) }
}

/** A month of days, each in a color of its own. A tap picks the day. */
@Composable
fun MonthGrid(month: YearMonth, change: (YearMonth) -> Unit, color: (LocalDate) -> Color?, pick: (LocalDate) -> Unit = {}) = Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
    val today = LocalDate.now()
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ico.Left, "Previous month") { change(month.minusMonths(1)) }
        Text(month.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy")), Modifier.weight(1f), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        IconBtn(Ico.Right, "Next month", if (month < YearMonth.from(today)) Ink else Faint) { if (month < YearMonth.from(today)) change(month.plusMonths(1)) }
    }
    Row { "MTWTFSS".forEach { Text("$it", Modifier.weight(1f), color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center) } }
    val first = month.atDay(1)
    val cells = List(first.dayOfWeek.value - 1) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
    cells.chunked(7).forEach { week ->
        Row {
            week.forEach { d ->
                Box(Modifier.weight(1f).height(38.dp), contentAlignment = Alignment.Center) {
                    if (d != null) {
                        val fill = color(d)
                        Box(Modifier.size(34.dp).clip(CircleShape).background(fill ?: Color.Transparent).then(if (d == today) Modifier.border(1.5.dp, Ink, CircleShape) else Modifier).clickable(enabled = d <= today) { pick(d) }, contentAlignment = Alignment.Center) {
                            Text("${d.dayOfMonth}", color = if (fill != null) textOn(fill) else if (d <= today) Ink else Faint, fontSize = 14.sp)
                        }
                    }
                }
            }
            repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** An entry with its time and a way to delete it. */
@Composable
fun LogRow(title: String, detail: String, value: String = "", color: Color = Ink, tap: (() -> Unit)? = null, delete: () -> Unit) = Row(Modifier.fillMaxWidth().then(if (tap != null) Modifier.clip(SmallShape).clickable(onClick = tap) else Modifier).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(title, color = Ink, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis); if (detail.isNotBlank()) Text(detail, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    if (value.isNotEmpty()) Text(value, Modifier.padding(horizontal = 6.dp), color = color, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    IconBtn(Ico.Trash, "Delete $title", Faint, onClick = delete)
}

/** Small buttons that each do one thing, as many as fit in a row. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chips(options: List<String>, chosen: (Int) -> Boolean = { false }, tap: (Int) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    options.forEachIndexed { i, o ->
        val on = chosen(i)
        Text(o, Modifier.clip(SmallShape).background(if (on) Pick else FieldBg).border(1.dp, if (on) Pick else Line, SmallShape).semantics { selected = on }.clickable(role = Role.Button) { tap(i) }.padding(horizontal = 13.dp, vertical = 11.dp),
            color = if (on) textOn(Pick) else Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** Clickable, and read out as a button. */
fun Modifier.tap(act: () -> Unit): Modifier = clickable(role = Role.Button, onClick = act)
