package com.example.fitdash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

@Composable
fun TrainingScreen(dao: SetDao, sets: List<SetEntry>, exercise: String, category: String, date: LocalDate,
    won: Set<Long>, t: Targets, back: () -> Unit) {
    val mine = remember(sets, exercise) { sets.filter { it.exercise.equals(exercise, ignoreCase = true) } }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().imePadding().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ico.Left, "Back to workout", onClick = back)
            Column(Modifier.weight(1f)) {
                Text(exercise, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(dayTitle(date), color = Muted, fontSize = 13.sp)
            }
            TextButton(onClick = { RestTimer.start(t.restSec) }) { Text("Rest") }
        }
        TabRow(selectedTabIndex = tab, containerColor = Bg, contentColor = Color.White) {
            listOf("Track", "History", "Graph").forEachIndexed { i, name ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(name) })
            }
        }
        Spacer(Modifier.height(10.dp))
        RestBanner()
        when (tab) {
            0 -> TrackTab(dao, mine, exercise, category, date.toString(), won, t)
            1 -> HistoryTab(mine, won)
            else -> GraphTab(mine)
        }
    }
}

@Composable
private fun TrackTab(dao: SetDao, mine: List<SetEntry>, exercise: String, category: String, date: String,
    won: Set<Long>, t: Targets) {
    val scope = rememberCoroutineScope()
    val today = mine.filter { it.date == date }
    val lastDate = mine.filter { it.date < date }.maxOfOrNull { it.date }
    val last = mine.filter { it.date == lastDate }
    // Like FitNotes, start from the last set logged today or the first set of the previous workout
    val start = today.lastOrNull() ?: last.firstOrNull()
    var weight by rememberSaveable { mutableStateOf(start?.let { fmt(it.weight) }.orEmpty()) }
    var reps by rememberSaveable { mutableStateOf(start?.reps?.toString().orEmpty()) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var commenting by remember { mutableStateOf<SetEntry?>(null) }
    val selected = today.firstOrNull { it.id == selectedId }
    val w = if (weight.isBlank()) 0.0 else weight.replace(',', '.').toDoubleOrNull()
    val r = reps.toIntOrNull()
    val valid = w != null && w >= 0 && r != null && r > 0

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Stepper("Weight (lbs)", weight, { weight = it }, KeyboardType.Decimal) { up ->
            weight = fmt(((w ?: 0.0) + if (up) t.increment else -t.increment).coerceAtLeast(0.0))
        }
        Stepper("Reps", reps, { reps = it }, KeyboardType.Number) { up ->
            reps = ((r ?: 0) + if (up) 1 else -1).coerceAtLeast(0).toString()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = valid, modifier = Modifier.weight(1f), onClick = {
                val target = selected
                val newWeight = w ?: 0.0
                val newReps = r ?: 0
                scope.launch {
                    if (target != null) dao.update(target.copy(weight = newWeight, reps = newReps))
                    else {
                        dao.insert(listOf(SetEntry(date = date, exercise = exercise, category = category, weight = newWeight, reps = newReps)))
                        RestTimer.start(t.restSec)
                    }
                }
                selectedId = null
            }) { Text(if (selected != null) "Update" else "Save") }
            OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                if (selected != null) { scope.launch { dao.delete(listOf(selected)) }; selectedId = null }
                else { weight = ""; reps = "" }
            }) { Text(if (selected != null) "Delete" else "Clear") }
        }
        if (last.isNotEmpty()) Text("Last time (${dayTitle(LocalDate.parse(lastDate))}): " +
            last.joinToString { "${fmt(it.weight)} × ${it.reps}" }, color = Muted, fontSize = 14.sp)
        if (today.isEmpty()) Text("No sets yet. Enter weight and reps, then tap Save.", color = Muted)
        today.forEachIndexed { i, set ->
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .background(if (set.id == selectedId) Color(0xFF4A2F3C) else CardBg)
                .clickable(onClickLabel = "Select set to edit") {
                    if (selectedId == set.id) selectedId = null
                    else { selectedId = set.id; weight = fmt(set.weight); reps = "${set.reps}" }
                }.padding(horizontal = 8.dp, vertical = 4.dp)) {
                SetLine(set, set.id in won, i + 1) { commenting = set }
            }
        }
    }
    commenting?.let { set ->
        NameDialog("Set comment", "Comment", { commenting = null }, set.notes, allowBlank = true) { text ->
            commenting = null
            scope.launch { dao.update(set.copy(notes = text)) }
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, change: (String) -> Unit, keyboard: KeyboardType, step: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(label, color = Muted, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(onClick = { step(false) }) { Text("−", fontSize = 22.sp) }
            OutlinedTextField(value = value, onValueChange = change, modifier = Modifier.weight(1f), singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 24.sp, textAlign = TextAlign.Center),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard))
            FilledTonalButton(onClick = { step(true) }) { Text("+", fontSize = 22.sp) }
        }
    }
}

@Composable
private fun HistoryTab(mine: List<SetEntry>, won: Set<Long>) {
    val days = remember(mine) { mine.groupBy { it.date }.toList().sortedByDescending { it.first } }
    if (days.isEmpty()) { Text("No history for this exercise yet.", color = Muted); return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(days) { (date, sets) ->
            Column(Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(12.dp)).padding(12.dp)) {
                Text(dayTitle(LocalDate.parse(date)), color = Pink, fontWeight = FontWeight.Medium)
                Text("Volume %,d lbs, %d reps".format(volume(sets).toLong(), sets.sumOf { it.reps }), color = Muted, fontSize = 13.sp)
                sets.forEach { SetLine(it, it.id in won) }
            }
        }
    }
}

fun volume(sets: List<SetEntry>): Double = sets.sumOf { it.weight * it.reps }

enum class Metric(val label: String) { E1rm("Est. 1RM"), Max("Max weight"), Volume("Volume") }

/** One point per workout day, oldest first. */
fun series(mine: List<SetEntry>, metric: Metric): List<Pair<LocalDate, Double>> =
    mine.filter { it.reps > 0 }.groupBy { it.date }.toList().sortedBy { it.first }.map { (date, sets) ->
        LocalDate.parse(date) to when (metric) {
            Metric.E1rm -> sets.maxOf { it.e1rm }
            Metric.Max -> sets.maxOf { it.weight }
            Metric.Volume -> volume(sets)
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GraphTab(mine: List<SetEntry>) {
    var metric by rememberSaveable { mutableStateOf(Metric.E1rm) }
    val points = remember(mine, metric) { series(mine, metric) }
    var picked by remember(points) { mutableIntStateOf(points.lastIndex) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric.entries.forEach { m -> FilterChip(selected = m == metric, onClick = { metric = m }, label = { Text(m.label) }) }
        }
        if (points.isEmpty()) Text("Log a set to start this graph.", color = Muted)
        else {
            val point = points[picked.coerceIn(0, points.lastIndex)]
            Text("%,.1f lbs".format(point.second), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            Text(dayTitle(point.first), color = Muted)
            LineChart(points, picked) { picked = it }
            if (points.size > 1) Text("Tap the graph to see any workout.", color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun LineChart(points: List<Pair<LocalDate, Double>>, picked: Int, pick: (Int) -> Unit) {
    val low = points.minOf { it.second }
    val high = points.maxOf { it.second }
    val pad = ((high - low) * 0.1).coerceAtLeast(high * 0.02).coerceAtLeast(1.0)
    val bottom = (low - pad).coerceAtLeast(0.0)
    val top = high + pad
    val first = points.first().first.toEpochDay()
    val span = (points.last().first.toEpochDay() - first).coerceAtLeast(1)
    // Horizontal position by date, so gaps between workouts show as gaps
    fun across(i: Int): Float =
        if (points.size == 1) 0.5f else (points[i].first.toEpochDay() - first).toFloat() / span
    Column(Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Row(Modifier.height(220.dp)) {
            Column(Modifier.fillMaxHeight().padding(end = 8.dp), verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End) {
                listOf(top, (top + bottom) / 2, bottom).forEach { Text("%,.0f".format(it), color = Muted, fontSize = 12.sp) }
            }
            Canvas(Modifier.weight(1f).fillMaxHeight().pointerInput(points) {
                detectTapGestures { tap ->
                    val inset = 8.dp.toPx()
                    val x = (tap.x - inset) / (size.width - 2 * inset)
                    pick(points.indices.minByOrNull { abs(across(it) - x) } ?: 0)
                }
            }) {
                val inset = 8.dp.toPx()
                fun spot(i: Int) = Offset(inset + across(i) * (size.width - 2 * inset),
                    inset + (1f - ((points[i].second - bottom) / (top - bottom)).toFloat()) * (size.height - 2 * inset))
                for (k in 0..2) {
                    val y = inset + k * (size.height - 2 * inset) / 2
                    drawLine(Track, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                val line = Path()
                points.indices.forEach { i -> val p = spot(i); if (i == 0) line.moveTo(p.x, p.y) else line.lineTo(p.x, p.y) }
                drawPath(line, Pink, style = Stroke(2.dp.toPx()))
                if (points.size <= 40) points.indices.forEach { drawCircle(Pink, 3.dp.toPx(), spot(it)) }
                val chosen = spot(picked.coerceIn(0, points.lastIndex))
                drawCircle(Color.White, 6.dp.toPx(), chosen)
                drawCircle(Pink, 4.dp.toPx(), chosen)
            }
        }
        val format = DateTimeFormatter.ofPattern("MMM d, yyyy")
        if (points.size > 1) Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(points.first().first.format(format), color = Muted, fontSize = 12.sp)
            Text(points.last().first.format(format), color = Muted, fontSize = 12.sp)
        }
    }
}
