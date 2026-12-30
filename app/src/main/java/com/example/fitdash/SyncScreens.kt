package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Writing meals and workouts to Health Connect: on or off, how it's going, and a button to do it now. */
@Composable
fun HealthSyncSettings(granted: Set<String>?, ask: () -> Unit, changed: () -> Unit) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(HealthSync.wanted(context)) }
    val allowed = HealthSync.allowed(granted.orEmpty())
    val counts by remember { database(context).sync().writtenCounts() }.collectAsState(emptyList())
    // Keeps "2 min ago" right
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(HealthSync.updates) { while (true) { now = System.currentTimeMillis(); delay(20_000) } }
    val error = remember(HealthSync.updates) { HealthSync.error(context) }
    val at = remember(HealthSync.updates) { HealthSync.syncedAt(context) }
    fun save(value: Boolean) { on = value; prefs(context).edit().putBoolean("hc_write", value).apply(); changed() }

    ToggleRow("Sync to Health Connect", "Shares meals and workouts you log in FitDash, so other apps can read them", on && allowed.isNotEmpty()) { want ->
        save(want)
        if (want && allowed.size < SyncKind.entries.size) ask()
    }
    if (granted == null) return
    val status = syncStatus(true, on, allowed, HealthSync.running, error, at, now)
    Text(status, color = if (allowed.isEmpty() || (on && error != null)) Orange else if (!on) Muted else Green, fontSize = 14.sp)
    if (on && allowed.size == 1) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (SyncKind.FOOD in allowed) "Workouts aren't allowed yet." else "Meals aren't allowed yet.", Modifier.weight(1f), color = Gold, fontSize = 13.sp)
        QuietButton("Allow", onClick = ask)
    }
    fun count(kind: SyncKind) = counts.firstOrNull { it.kind == kind.name }?.count ?: 0
    if (counts.isNotEmpty()) Text("In Health Connect from FitDash: ${count(SyncKind.FOOD)} foods, ${count(SyncKind.WORKOUT)} workouts.", color = Muted, fontSize = 13.sp)
    if (on && allowed.isNotEmpty()) QuietButton(if (HealthSync.running) "Syncing…" else "Sync Now", Modifier.fillMaxWidth(), enabled = !HealthSync.running, icon = Ico.Refresh) {
        HealthSync.scope.launch { HealthSync.push(context.applicationContext, check = true) }
    }
}

/** Under a day's exercises: when it was and how hard, or the button to say so. */
@Composable
fun FinishCard(day: List<SetEntry>, detail: WorkoutDetail?, today: Boolean, open: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val parts = remember(day, detail) { workoutParts(day, listOfNotNull(detail).associateBy { it.date }, Instant.now(), zone) }
    fun time(i: Instant) = i.atZone(zone).let { clock(it.hour * 60 + it.minute) }
    val when_ = parts.joinToString(", ") { "${time(it.start)} to ${time(it.end)}" }
    val more = listOfNotNull(when_.ifEmpty { null }, detail?.rpe?.let { "RPE ${fmt(it)}: ${effortWords(it).replaceFirstChar { c -> c.lowercase() }}" }, detail?.notes?.ifBlank { null }).joinToString(". ")
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (more.isNotEmpty()) Text(more, color = Muted, fontSize = 13.sp)
        // What the day trained, in sets for each muscle
        val trained = remember(day) { day.firstOrNull()?.let { java.time.LocalDate.parse(it.date) }?.let { d -> muscleVolume(day, d, d).filterValues { it >= 1 }.toList().sortedByDescending { it.second }.take(5) }.orEmpty() }
        if (trained.isNotEmpty()) Text("Sets: " + trained.joinToString(", ") { (m, n) -> "${m.label} ${fmt(tenth(n))}" }, color = Muted, fontSize = 13.sp)
        if (today && detail?.finished != true) MainButton("Finish Workout", Modifier.fillMaxWidth(), if (Look.now.signature) Teal else Accent, onClick = open) else QuietButton("Workout Details", Modifier.fillMaxWidth(), onClick = open)
    }
}

val efforts = listOf(10.0, 9.5, 9.0, 8.5, 8.0, 7.5, 7.0, 6.0, 5.0, 4.0)

/** What a rating means, by how many more reps you had in you. Nobody should have to look that up. */
fun effortWords(rpe: Double): String = when {
    rpe >= 10 -> "Gave it everything, not one more rep"
    rpe >= 9.5 -> "No more reps, but a touch more weight was possible"
    rpe >= 9 -> "1 more rep was possible"
    rpe >= 8.5 -> "1 more rep for sure, maybe 2"
    rpe >= 8 -> "2 more reps were possible"
    rpe >= 7.5 -> "2 more reps for sure, maybe 3"
    rpe >= 7 -> "3 more reps were possible"
    rpe >= 6 -> "About 4 more reps were possible"
    rpe >= 5 -> "5 or 6 more reps were possible"
    else -> "Light, could have kept going"
}
@Composable
private fun effortColor(rpe: Double) = if (rpe >= 9.5) Red else if (rpe >= 8.5) Orange else if (rpe >= 7) Gold else Green

/** The scale with a sentence for each step, hardest first. It's folded to what you picked until you tap it. */
@Composable
fun EffortPicker(rpe: Double?, pick: (Double?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    @Composable fun Step(e: Double, on: Boolean, tap: () -> Unit) = Row(Modifier.fillMaxWidth().clip(SmallShape).background(if (on) Well else Color.Transparent).semantics { selected = on }
        .clickable(role = Role.RadioButton, onClick = tap).padding(horizontal = 8.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val color = effortColor(e)
        Text(if (e == efforts.last()) "1–4" else fmt(e), Modifier.width(46.dp).clip(RoundedCornerShape(8.dp)).background(color).padding(vertical = 5.dp), color = textOn(color), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(effortWords(e), Modifier.weight(1f), color = Ink, fontSize = 14.sp)
        if (on) Icon24(Ico.Check, null, Ink, 18.dp)
    }
    Column(Modifier.fillMaxWidth().clip(SmallShape).border(1.dp, Line, SmallShape).padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (!open) {
            if (rpe != null) Step(rpe, false) { open = true }
            else Text("Tap to rate how hard it was", Modifier.fillMaxWidth().clip(SmallShape).clickable(role = Role.Button) { open = true }.padding(horizontal = 10.dp, vertical = 11.dp), color = Muted, fontSize = 14.sp)
        } else {
            Text("Think of your hardest sets. How many more reps could you have done with good form?", Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = Muted, fontSize = 13.sp)
            // A rating from before that isn't one of these keeps its place
            (efforts + listOfNotNull(rpe)).distinct().sortedDescending().forEach { e -> Step(e, e == rpe) { pick(e); open = false } }
            Text("Not rated", Modifier.fillMaxWidth().clip(SmallShape).clickable(role = Role.RadioButton) { pick(null); open = false }.padding(horizontal = 10.dp, vertical = 10.dp), color = Muted, fontSize = 14.sp)
        }
    }
}

/** Times, effort and a note for one day's workout. Times start from the ticked sets and only become fixed when you change them. */
@Composable
fun WorkoutDetailsPanel(date: String, day: List<SetEntry>, detail: WorkoutDetail?, close: () -> Unit, save: (WorkoutDetail) -> Unit) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val auto = remember(day) { workoutParts(day, emptyMap(), Instant.now(), zone) }
    fun minute(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(zone) }?.let { it.hour * 60 + it.minute }
    var start by remember { mutableStateOf(minute(detail?.start ?: auto.firstOrNull()?.start?.toEpochMilli())) }
    var end by remember { mutableStateOf(minute(detail?.end ?: auto.lastOrNull()?.end?.toEpochMilli())) }
    var typed by remember { mutableStateOf(detail?.start != null) }
    var rpe by remember { mutableStateOf(detail?.rpe) }
    var note by remember { mutableStateOf(detail?.notes.orEmpty()) }
    var picking by remember { mutableIntStateOf(0) }
    fun at(minutes: Int, after: Int? = null): Long = LocalDate.parse(date).plusDays(if (after != null && minutes <= after) 1 else 0).atTime(minutes / 60, minutes % 60).atZone(zone).toInstant().toEpochMilli()
    val halfTyped = typed && (start == null) != (end == null)
    Panel("Finish Workout", close, listOf("Cancel" to close, "Save" to if (halfTyped) null else ({
        val s = start; val e = end
        val fixed = typed && s != null && e != null
        save(WorkoutDetail(date, if (fixed) at(s) else null, if (fixed) at(e, s) else null, rpe, note.trim(), finished = true))
    }))) {
        TimeRow("Started", start, "Set") { picking = 1 }
        TimeRow("Ended", end, "Set") { picking = 2 }
        if (start == null || end == null) Text("These sets have no times, because they were imported or filled in on another day. Set both times if you want this workout in Health Connect.", color = Muted, fontSize = 13.sp)
        else if (!typed && auto.size > 1) Text("There was a break of over 2 hours, so this is kept as ${auto.size} workouts. Changing a time makes it one.", color = Muted, fontSize = 13.sp)
        Text("Effort (RPE), optional", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        EffortPicker(rpe) { rpe = it }
        Entry(note, { note = it }, "Note (optional)", singleLine = false)
        if (!HealthSync.wanted(context)) Text("Sync to Health Connect is off in Settings, so this stays in FitDash.", color = Muted, fontSize = 13.sp)
    }
    if (picking != 0) TimePanel(if (picking == 1) "Started" else "Ended", (if (picking == 1) start else end) ?: (17 * 60 + if (picking == 1) 0 else 60), canClear = false, { picking = 0 }) { m ->
        if (picking == 1) start = m else end = m
        typed = true
        picking = 0
    }
}

/** Imported walks, runs and classes from that day. */
@Composable
fun ActivityList(list: List<PastActivity>, remove: (PastActivity) -> Unit) {
    val zone = ZoneId.systemDefault()
    Column(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Also that day", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        list.forEach { a ->
            Row(Modifier.fillMaxWidth().card().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(a.name, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    val at = a.start?.let { Instant.ofEpochMilli(it).atZone(zone) }?.let { clock(it.hour * 60 + it.minute) }
                    Text(listOfNotNull(hm(a.minutes), at, a.kcal?.let { "%,.0f kcal".format(it) }, a.app.ifBlank { null }).joinToString(", "), color = Muted, fontSize = 13.sp)
                    if (a.notes.isNotBlank()) Text(a.notes, color = Muted, fontSize = 13.sp, maxLines = 3)
                }
                IconBtn(Ico.Trash, "Delete ${a.name}", Muted) { remove(a) }
            }
        }
    }
}
