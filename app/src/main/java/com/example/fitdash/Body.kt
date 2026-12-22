package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate

/** What the dashboard and the body screen show, with the multiplier already applied to body fat. */
class BodyStats(entries: List<BodyEntry>, t: Targets, today: LocalDate) {
    val weights = bodyPoints(entries, t.fatMultiplier, fat = false)
    val fats = bodyPoints(entries, t.fatMultiplier, fat = true)
    val weight = weights.lastOrNull()
    val fat = fats.lastOrNull()
    val rawFat = entries.lastOrNull { it.fat != null }
    val average = weekAverage(weights, today)
    /** This week's average against the one four weeks earlier. */
    val change = weekAverage(weights, today.minusDays(28))?.let { old -> average?.let { it - old } }
    /** This week's average against last week's. */
    val weekChange = weekAverage(weights, today.minusDays(7))?.let { old -> average?.let { it - old } }
    val fatMass = if (weight != null && fat != null) weight.value * fat.value / 100 else null
    val progress: Float = t.goalWeight?.let { goal -> weights.firstOrNull()?.let { goalProgress(it.value, weight!!.value, goal) } } ?: 0f
}

fun signed(value: Double, unit: String) = (if (value > 0.049) "+" else if (value < -0.049) "−" else "") + "%.1f %s".format(kotlin.math.abs(value), unit)

/** "18.5% × 1.6 = 29.6%", or null when nothing is being adjusted. */
fun calibrationNote(entry: BodyEntry?, multiplier: Double): String? {
    if (entry?.fat == null || entry.source == DEXA || multiplier == 1.0) return null
    return "Scale reading %.1f%% × %s".format(entry.fat, fmt(multiplier))
}

@Composable
fun BodyScreen(dao: SetDao, entries: List<BodyEntry>, t: Targets, changed: () -> Unit, back: () -> Unit) {
    BackHandler { back() }
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    val stats = remember(entries, t) { BodyStats(entries, t, today) }
    var showFat by rememberSaveable { mutableIntStateOf(0) }
    var range by rememberSaveable { mutableIntStateOf(1) }
    var logging by remember { mutableStateOf(false) }
    var goals by remember { mutableStateOf(false) }
    val fat = showFat == 1
    val points = remember(stats, fat, range) { inRange(if (fat) stats.fats else stats.weights, range, today) }
    var picked by remember(points) { mutableIntStateOf(points.lastIndex) }

    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().padding(horizontal = 14.dp)) {
        TopBar("Weight & Body Fat", back, "Back to dashboard") { IconBtn(Ico.Plus, "Log weight") { logging = true } }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Weight", stats.weight?.let { "%.1f lbs".format(it.value) } ?: "No data", t.goalWeight?.let { "Goal ${fmt(it)} lbs" } ?: "No goal set", Modifier.weight(1f))
                Stat("Body fat", stats.fat?.let { "%.1f%%".format(it.value) } ?: "No data", t.goalFat?.let { "Goal ${fmt(it)}%" } ?: "No goal set", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MainButton("Log weight", Modifier.weight(1f)) { logging = true }
                QuietButton("Set goals", Modifier.weight(1f)) { goals = true }
            }
            Segments(listOf("Weight", "Body fat"), showFat) { showFat = it }
            Segments(rangeLabels, range) { range = it }
            if (points.isEmpty()) Text(if ((if (fat) stats.fats else stats.weights).isEmpty()) "Log a reading to start this graph." else "Nothing in this range. Try a longer one.",
                Modifier.padding(vertical = 16.dp), color = Muted)
            else {
                val goal = if (fat) t.goalFat else t.goalWeight
                Column(Modifier.card().padding(10.dp)) {
                    LineChart(points, picked, { picked = it }, if (fat) Violet else Teal, if (fat) "body fat" else "weight", 240.dp, fromZero = false, goal = goal)
                    val point = points[picked.coerceIn(0, points.lastIndex)]
                    Text("${dayTitle(point.date)}: " + (if (fat) "%.1f%%" else "%.1f lbs").format(point.value), Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
                    Text(if (goal != null) "White dashes: your goal. Red dashes: trend." else "Red dashes: trend.", Modifier.fillMaxWidth(), color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
            }
            Column(Modifier.card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Fact("7-day average", stats.average?.let { "%.1f lbs".format(it) } ?: "No data")
                Fact("Change over 4 weeks", stats.change?.let { signed(it, "lbs") } ?: "Not enough data")
                if (stats.weight != null && t.goalWeight != null) Fact("To goal", signed(t.goalWeight - stats.weight.value, "lbs"))
                stats.fatMass?.let { mass ->
                    Fact("Fat mass", "%.1f lbs".format(mass))
                    Fact("Lean mass", "%.1f lbs".format(stats.weight!!.value - mass))
                }
            }
            SectionBar("Renpho / DEXA calibration")
            Calibration(stats.rawFat, t.fatMultiplier, changed)
            SectionBar("History")
            if (entries.isEmpty()) Text("Nothing logged yet. In Live mode, weigh-ins also arrive from Health Connect.", color = Muted)
            else Column(Modifier.card()) {
                entries.reversed().take(60).forEachIndexed { i, e ->
                    if (i > 0) Rule()
                    Row(Modifier.heightIn(min = 54.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(dayTitle(LocalDate.parse(e.date)), color = Color.White, fontSize = 15.sp)
                            Text(e.source, color = Muted, fontSize = 13.sp)
                        }
                        Text(e.weight?.let { "%.1f lbs".format(it) } ?: "", Modifier.width(86.dp), color = Color.White, fontSize = 15.sp, textAlign = TextAlign.End)
                        Text(calibratedFat(e, t.fatMultiplier)?.let { "%.1f%%".format(it) } ?: "", Modifier.width(62.dp), color = Violet, fontSize = 15.sp, textAlign = TextAlign.End)
                        if (e.source == SYNCED) Spacer(Modifier.width(48.dp))
                        else IconBtn(Ico.Trash, "Delete this entry", Color(0xFF6A6A75)) { scope.launch { dao.deleteBody(e) } }
                    }
                }
            }
        }
    }
    if (logging) LogBodyPanel(entries, { logging = false }) { scope.launch { dao.saveBody(listOf(it)) } }
    if (goals) GoalsPanel(t, { goals = false }, changed)
}

@Composable
private fun Stat(label: String, value: String, detail: String, modifier: Modifier) {
    Column(modifier.fillMaxHeight().card().padding(14.dp)) {
        Text(label, color = Muted, fontSize = 14.sp)
        Text(value, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(detail, color = Muted, fontSize = 13.sp)
    }
}

@Composable
fun LogBodyPanel(entries: List<BodyEntry>, close: () -> Unit, save: (BodyEntry) -> Unit) {
    val today = LocalDate.now()
    var date by remember { mutableStateOf(today) }
    var weight by remember { mutableStateOf("") }
    var fat by remember { mutableStateOf("") }
    var dexa by remember { mutableStateOf(false) }
    fun number(s: String) = s.replace(',', '.').toDoubleOrNull()
    val w = number(weight)
    val f = number(fat)
    val valid = (w != null || f != null) && (weight.isBlank() || (w != null && w in 50.0..900.0)) && (fat.isBlank() || (f != null && f in 2.0..75.0))
    val old = entries.firstOrNull { it.date == date.toString() }
    Panel("Log weight", close, listOf("Cancel" to close, "Save" to if (!valid) null else ({
        // A blank field keeps what that day already had
        save(BodyEntry(date.toString(), w ?: old?.weight, f ?: old?.fat, if (dexa) DEXA else MANUAL))
        close()
    }))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ico.Left, "Previous day") { date = date.minusDays(1) }
            Text(dayTitle(date), Modifier.weight(1f), color = Color.White, fontSize = 16.sp, textAlign = TextAlign.Center)
            IconBtn(Ico.Right, "Next day", if (date < today) Color.White else Track) { if (date < today) date = date.plusDays(1) }
        }
        Entry(weight, { weight = it }, "Weight (lbs)", keyboard = KeyboardType.Decimal, placeholder = old?.weight?.let { fmt(it) })
        Entry(fat, { fat = it }, "Body fat (%), optional", keyboard = KeyboardType.Decimal, placeholder = old?.fat?.let { fmt(it) })
        CheckRow("From a DEXA scan", dexa, "DEXA results are used as they are, without the multiplier") { dexa = it }
        if (!dexa && fat.isNotBlank()) Text("Enter the number your scale shows. The app applies your multiplier.", color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun GoalsPanel(t: Targets, close: () -> Unit, changed: () -> Unit) {
    val p = prefs(LocalContext.current)
    var weight by remember { mutableStateOf(t.goalWeight?.let { fmt(it) }.orEmpty()) }
    var fat by remember { mutableStateOf(t.goalFat?.let { fmt(it) }.orEmpty()) }
    Panel("Body goals", close, listOf("Cancel" to close, "Save" to {
        p.edit().putString("goal_weight", weight.trim()).putString("goal_fat", fat.trim()).apply()
        changed()
        close()
    })) {
        Entry(weight, { weight = it }, "Goal weight (lbs)", keyboard = KeyboardType.Decimal)
        Entry(fat, { fat = it }, "Goal body fat (%)", keyboard = KeyboardType.Decimal)
        Text("Leave a field blank for no goal.", color = Muted, fontSize = 13.sp)
    }
}

/** The body-fat multiplier, shown on the body screen and in Settings. */
@Composable
fun Calibration(latest: BodyEntry?, multiplier: Double, changed: () -> Unit) {
    val p = prefs(LocalContext.current)
    fun set(value: String) { p.edit().putString("fatmult", value).apply(); changed() }
    val preset = when (multiplier) { 1.0 -> 0; 1.6 -> 1; else -> 2 }
    var custom by remember { mutableStateOf(preset == 2) }
    var text by remember { mutableStateOf(fmt(multiplier)) }
    Column(Modifier.card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Body fat multiplier", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Segments(listOf("1.0× (off)", "1.6×", "Custom"), if (custom) 2 else preset) {
            custom = it == 2
            if (it == 0) { text = "1"; set("1.0") }
            if (it == 1) { text = "1.6"; set("1.6") }
        }
        if (custom) Entry(text, { value ->
            text = value
            value.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.3..3.0 }?.let { set("$it") }
        }, "Multiplier, 0.3 to 3", keyboard = KeyboardType.Decimal)
        if (latest?.fat != null && latest.source != DEXA && multiplier != 1.0) Text("%.1f%% on the scale is shown as %.1f%%".format(latest.fat, latest.fat * multiplier), color = Violet, fontSize = 15.sp)
        Text("This is your own calibration formula, not a medical or DEXA measurement. It scales every scale reading by the same amount. " +
            "To set it, divide a DEXA result by what your scale said that week.", color = Muted, fontSize = 13.sp)
    }
}
