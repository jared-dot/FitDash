package com.example.fitdash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.Period
import java.time.format.DateTimeFormatter

private val scanDate = DateTimeFormatter.ofPattern("MMM d yyyy")
private fun number(s: String) = s.trim().replace(',', '.').toDoubleOrNull()

/** Height, sex, lifting experience and phase. Saved as you type, on this phone. */
@Composable
fun ProfileFields(dao: SetDao, p: BodyProfile) {
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    // Edits build on the last one, even if the database hasn't answered yet
    var latest by remember { mutableStateOf(p) }
    val sent = remember { mutableSetOf<BodyProfile>() }
    fun save(next: BodyProfile) { latest = next; sent += next; scope.launch { dao.saveProfile(next) } }
    var feet by remember { mutableStateOf("") }
    var inches by remember { mutableStateOf("") }
    var years by remember { mutableStateOf("") }
    var months by remember { mutableStateOf("") }
    // Fills the boxes when the profile loads or a backup is restored, but not while typing
    LaunchedEffect(p) {
        // The database echoes back what was just typed, sometimes a keystroke late
        if (p in sent) return@LaunchedEffect
        latest = p
        feet = p.height?.let { "${(it / 12).toInt()}" }.orEmpty()
        inches = p.height?.let { fmt(Math.round((it % 12) * 10) / 10.0) }.orEmpty()
        val span = p.since?.let { Period.between(LocalDate.parse(it), today) }
        years = span?.let { "${it.years}" }.orEmpty()
        months = span?.let { "${it.months}" }.orEmpty()
    }
    fun saveHeight() {
        val f = number(feet)
        val i = if (inches.isBlank()) 0.0 else number(inches)
        if (feet.isBlank() && inches.isBlank()) save(latest.copy(height = null))
        else if (f != null && i != null && i < 12 && f * 12 + i in 36.0..96.0) save(latest.copy(height = f * 12 + i))
    }
    fun saveExperience() {
        val y = if (years.isBlank()) 0 else years.trim().toIntOrNull()
        val m = if (months.isBlank()) 0 else months.trim().toIntOrNull()
        if (years.isBlank() && months.isBlank()) save(latest.copy(since = null))
        else if (y != null && m != null && y in 0..80 && m in 0..960) save(latest.copy(since = today.minusYears(y.toLong()).minusMonths(m.toLong()).toString()))
    }
    Text("Height", color = Muted, fontSize = 14.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Entry(feet, { feet = it; saveHeight() }, "Feet", Modifier.weight(1f), KeyboardType.Number)
        Entry(inches, { inches = it; saveHeight() }, "Inches", Modifier.weight(1f), KeyboardType.Decimal)
    }
    Text("Sex at birth", color = Muted, fontSize = 14.sp)
    Segments(sexes, sexes.indexOf(latest.sex)) { save(latest.copy(sex = sexes[it])) }
    Text("Lifting experience", color = Muted, fontSize = 14.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Entry(years, { years = it; saveExperience() }, "Years", Modifier.weight(1f), KeyboardType.Number)
        Entry(months, { months = it; saveExperience() }, "Months", Modifier.weight(1f), KeyboardType.Number)
    }
    Text("Current phase", color = Muted, fontSize = 14.sp)
    Segments(phases, phases.indexOf(latest.phase)) { save(latest.copy(phase = phases[it])) }
    Text("Sex picks the strength standards. The rest helps the coach fit its advice to you. Experience keeps counting from the day you enter it.", color = Muted, fontSize = 13.sp)
}

/** The latest scan, up front, with the follow-up flow and older scans. `body` is the raw scale readings. */
@Composable
fun DexaCard(dao: SetDao, me: Me, body: List<BodyEntry>) {
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    var editing by remember { mutableStateOf<BodyScan?>(null) }
    var adding by remember { mutableStateOf(false) }
    val anchor = me.anchor
    Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (anchor == null) Text("No DEXA scan yet. Log one to anchor your body fat, since scale readings are only estimates.", color = Muted, fontSize = 14.sp)
        else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("DEXA anchor", color = Muted, fontSize = 14.sp)
                    Text("%.1f%% body fat".format(anchor.fat), color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                    Text("${LocalDate.parse(anchor.date).format(scanDate)}, ${scanAge(anchor, today)}", color = Violet, fontSize = 14.sp)
                }
                IconBtn(Ico.Pencil, "Edit this scan") { editing = anchor }
            }
            anchor.weight?.let { Fact("Weight", "%.1f lbs".format(it)) }
            anchor.leanMass?.let { Fact(if (anchor.lean == null) "Lean mass, calculated" else "Lean mass", "%.1f lbs".format(it)) }
            anchor.fatMass?.let { Fact("Fat mass", "%.1f lbs".format(it)) }
            if (anchor.notes.isNotBlank()) Text(anchor.notes, color = Muted, fontSize = 14.sp)
            me.previous?.let { Text("Since ${LocalDate.parse(it.date).format(scanDate)}: ${scanChange(it, anchor)}", color = Teal, fontSize = 14.sp) }
            if (daysBetween(LocalDate.parse(anchor.date), today) >= 330) Text("It's been about a year, a good time for a rescan.", color = Gold, fontSize = 14.sp)
        }
        MainButton(if (anchor == null) "Log DEXA scan" else "Log follow-up DEXA", Modifier.fillMaxWidth()) { adding = true }
        val older = me.scans.sortedByDescending { it.date }.drop(1)
        older.forEach { s ->
            Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClickLabel = "Edit this scan") { editing = s }.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(LocalDate.parse(s.date).format(scanDate), Modifier.weight(1f), color = Color.White, fontSize = 15.sp)
                Text("%.1f%%".format(s.fat) + (s.leanMass?.let { ", %.1f lbs lean".format(it) } ?: ""), color = Muted, fontSize = 14.sp)
            }
        }
    }
    if (adding) ScanPanel(null, anchor, body.lastOrNull { it.weight != null }?.weight, { adding = false }) { s -> scope.launch { dao.saveScan(s) } }
    editing?.let { s ->
        ScanPanel(s, me.scans.filter { it.date < s.date }.maxByOrNull { it.date }, null, { editing = null }, { scope.launch { dao.deleteScan(s) } }) { scope.launch { dao.saveScan(it) } }
    }
}

/** Logs or edits a scan. With an earlier scan to compare to, the change shows as you type. */
@Composable
private fun ScanPanel(old: BodyScan?, before: BodyScan?, usualWeight: Double?, close: () -> Unit, delete: (() -> Unit)? = null, save: (BodyScan) -> Unit) {
    val today = LocalDate.now()
    val start = old?.let { LocalDate.parse(it.date) } ?: today
    val years = (today.year downTo today.year - 15).toList()
    var year by remember { mutableIntStateOf(start.year) }
    var month by remember { mutableIntStateOf(start.monthValue) }
    var day by remember { mutableIntStateOf(start.dayOfMonth) }
    var weight by remember { mutableStateOf((old?.weight)?.let { fmt(it) }.orEmpty()) }
    var fat by remember { mutableStateOf(old?.fat?.let { fmt(it) }.orEmpty()) }
    var lean by remember { mutableStateOf(old?.lean?.let { fmt(it) }.orEmpty()) }
    var notes by remember { mutableStateOf(old?.notes.orEmpty()) }
    val last = java.time.YearMonth.of(year, month).lengthOfMonth()
    val date = LocalDate.of(year, month, day.coerceAtMost(last))
    val f = number(fat)?.takeIf { it in 2.0..75.0 }
    val w = number(weight)?.takeIf { it in 50.0..900.0 }
    val l = number(lean)?.takeIf { it in 30.0..700.0 && (w == null || it < w) }
    val valid = f != null && date <= today && (weight.isBlank() || w != null) && (lean.isBlank() || l != null)
    val scan = if (f == null) null else BodyScan(old?.id ?: 0, date.toString(), w, f, l, notes.trim())
    Panel(if (old != null) "Edit DEXA scan" else if (before != null) "Follow-up DEXA" else "Log DEXA scan", close,
        listOfNotNull("Cancel" to close, delete?.let { "Delete" to { it(); close() } }, "Save" to if (!valid) null else ({ save(scan!!); close() }))) {
        Text("Scan date", color = Muted, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Picker((1..12).map { java.time.Month.of(it).name.take(3).lowercase().replaceFirstChar { c -> c.uppercase() } }, month - 1, Modifier.weight(1.1f)) { month = it + 1 }
            Picker((1..last).map { "$it" }, day.coerceAtMost(last) - 1, Modifier.weight(1f)) { day = it + 1 }
            Picker(years.map { "$it" }, years.indexOf(year).coerceAtLeast(0), Modifier.weight(1.25f)) { year = years[it] }
        }
        if (date > today) Text("That date is in the future.", color = Orange, fontSize = 13.sp)
        Entry(fat, { fat = it }, "Body fat (%)", keyboard = KeyboardType.Decimal)
        if (before != null && scan != null) Text("Since ${LocalDate.parse(before.date).format(scanDate)}: ${scanChange(before, scan)}", color = Teal, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Entry(weight, { weight = it }, "Weight (lbs), optional", keyboard = KeyboardType.Decimal, placeholder = usualWeight?.let { fmt(it) })
        Entry(lean, { lean = it }, "Lean mass (lbs), optional", keyboard = KeyboardType.Decimal, placeholder = scan?.copy(lean = null)?.leanMass?.let { "%.1f".format(it) })
        Entry(notes, { notes = it }, "Notes, optional", singleLine = false)
        Text("Copy these from the report. They're kept exactly as you enter them, and scale readings never change them.", color = Muted, fontSize = 13.sp)
    }
}

/** Corrects scale body fat towards your scans. Multiplier, offset or both. `body` is the raw scale readings. */
@Composable
fun Calibration(me: Me, body: List<BodyEntry>, t: Targets, changed: () -> Unit) {
    val p = prefs(LocalContext.current)
    fun set(mult: String, offset: String) { p.edit().putString("fatmult", mult).putString("fat_offset", offset).apply(); changed() }
    val preset = if (!t.calibrated) 0 else if (t.fatMultiplier == 1.0) 1 else 2
    var mode by remember { mutableIntStateOf(preset) }
    var points by remember { mutableStateOf(if (t.fatOffset != 0.0) fmt(t.fatOffset) else "") }
    var times by remember { mutableStateOf(if (t.fatMultiplier != 1.0) fmt(t.fatMultiplier) else "1.6") }
    val raw = body.lastOrNull { it.fat != null }
    val gap = me.anchor?.let { scaleGap(it, body) }
    Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Scale calibration, an estimate", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Segments(listOf("Off", "Offset", "Multiplier"), mode) {
            mode = it
            if (it == 0) set("1.0", "")
            if (it == 1) set("1.0", if (number(points) != null) points else "")
            if (it == 2) set(times, "")
        }
        if (mode == 1) {
            Entry(points, { points = it; if (it.isBlank() || number(it)?.let { n -> n in -40.0..40.0 } == true) set("1.0", it.trim()) }, "Points added to the scale's body fat", keyboard = KeyboardType.Text, placeholder = "11 or -3")
            if (gap != null) QuietButton("Match my DEXA: ${if (gap > 0) "+" else ""}${fmt(gap)} points", Modifier.fillMaxWidth()) { points = fmt(gap); set("1.0", fmt(gap)) }
            else if (me.anchor != null) Text("Weigh in with body fat within two weeks of a scan, and the app can work this out for you.", color = Muted, fontSize = 13.sp)
        }
        if (mode == 2) Entry(times, { v -> times = v; number(v)?.takeIf { it in 0.3..3.0 }?.let { set("$it", "") } }, "Multiplier, 0.3 to 3", keyboard = KeyboardType.Decimal)
        if (raw?.fat != null && t.calibrated) Text("%.1f%% on the scale is shown as %.1f%%, estimated".format(raw.fat, calibratedFat(raw, t)), color = Violet, fontSize = 15.sp)
        Text("Your own correction for scale readings, not a measurement. DEXA scans are never adjusted, and the scale's own numbers are kept too.", color = Muted, fontSize = 13.sp)
    }
}
