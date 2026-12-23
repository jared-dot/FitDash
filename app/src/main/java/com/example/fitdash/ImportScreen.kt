package com.example.fitdash

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val shortDay = DateTimeFormatter.ofPattern("MMM d, yyyy")

/** Bringing in what other apps recorded. Every way shows what it would add before anything is saved. */
@Composable
fun ImportScreen(back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pasting by remember { mutableStateOf(false) }
    if (pasting) { PasteMealScreen(remember { database(context).food() }, LocalDate.now().toString(), mealAt(LocalTime.now().hour)) { pasting = false }; return }
    BackHandler(onBack = back)
    val sync = remember { database(context).sync() }
    val runs by remember { sync.runs() }.collectAsState(emptyList())
    var undoing by remember { mutableStateOf<ImportRun?>(null) }
    // Goes up after each import, so previews are worked out again
    var saved by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().glassBackdrop().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar("Import Data", back, "Back to settings", "Nothing is saved until you tap Import")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            HistoryImport(saved) { saved++ }
            FileImport(saved) { saved++ }
            Section("New Meal from an AI") {
                Text("Copy a prompt into any AI app with a photo of your meal, then paste its answer. No API key needed.", color = Muted, fontSize = 13.sp)
                QuietButton("Copy Prompt + Paste AI Log", Modifier.fillMaxWidth(), icon = Ico.Copy) { pasting = true }
            }
            if (runs.isNotEmpty()) Section("Past Imports") {
                runs.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(r.label, color = Color.White, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("${r.summary}, ${Instant.ofEpochMilli(r.at).atZone(ZoneId.systemDefault()).format(shortDay)}", color = Muted, fontSize = 13.sp)
                        }
                        QuietButton("Undo", color = Red) { undoing = r }
                    }
                }
            }
        }
    }
    undoing?.let { r ->
        ConfirmPanel("Undo this import?", "This removes the ${r.summary} it added. Anything you logged yourself stays.", "Undo Import", { undoing = null }) {
            scope.launch { undoImport(context, r); saved++; toast(context, "Import undone") }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().glassCard().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    content()
}

private val spans = listOf("Last 30 days" to 29L, "Last 90 days" to 90L, "Last 12 months" to 365L, "Everything" to 6000L)

/** Other apps' meals and workouts from Health Connect, for the dates you choose. */
@Composable
private fun HistoryImport(saved: Int, done: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    var food by remember { mutableStateOf(true) }
    var workouts by remember { mutableStateOf(true) }
    var span by remember { mutableIntStateOf(0) }
    // Today isn't over yet, so it's left to the live numbers
    var from by remember { mutableStateOf(today.minusDays(29)) }
    var to by remember { mutableStateOf(today.minusDays(1)) }
    var picking by remember { mutableIntStateOf(0) }
    var addToTaken by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<History?>(null) }
    var have by remember { mutableStateOf<Existing?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val available = Health.available(context)
    LaunchedEffect(saved) { have = existing(context) }

    fun read(granted: Set<String>) = scope.launch {
        busy = true; problem = null; found = null
        try {
            val needed = Health.importPermissions(context, food, workouts, false)
            val old = from < today.minusDays(29)
            if (!granted.containsAll(needed)) problem = "Allow FitDash to read ${if (food && workouts) "nutrition and exercise" else if (food) "nutrition" else "exercise"} in Health Connect first."
            else {
                // Without permission for older data, Health Connect only answers for the last 30 days
                val start = if (old && Health.HISTORY !in granted) today.minusDays(29) else from
                if (start != from) problem = "Older data isn't allowed, so this starts on ${start.format(shortDay)}."
                have = existing(context)
                found = Health.history(context, start, to, food, workouts)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            problem = if ("quota" in e.message.orEmpty().lowercase()) "Health Connect is limiting how much apps can read. Wait a few minutes, or choose fewer days." else "Health Connect couldn't be read: ${e.message?.take(160) ?: e.javaClass.simpleName}"
        }
        busy = false
    }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { scope.launch { read(Health.granted(context)) } }
    val change = { found = null; problem = null }

    Section("Health Connect History") {
        Text("Meals and workouts other apps have shared, such as MyFitnessPal and Fitbit. What's been imported before is skipped, and so is anything FitDash wrote itself.", color = Muted, fontSize = 13.sp)
        CheckRow("Meals", food) { food = it; change() }
        CheckRow("Workouts and activities", workouts) { workouts = it; change() }
        Picker(spans.map { it.first } + "Choose dates", span) { i -> span = i; spans.getOrNull(i)?.let { from = today.minusDays(it.second); to = today.minusDays(1) }; change() }
        if (span == spans.size) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuietButton("From ${from.format(shortDay)}", Modifier.weight(1f)) { picking = 1 }
            QuietButton("To ${to.format(shortDay)}", Modifier.weight(1f)) { picking = 2 }
        }
        if (!available) Text("Health Connect is unavailable on this phone right now.", color = Orange, fontSize = 13.sp)
        MainButton(if (busy) "Reading…" else "Find Records", Modifier.fillMaxWidth(), enabled = available && !busy && (food || workouts) && from <= to) {
            scope.launch {
                val granted = runCatching { Health.granted(context) }.getOrDefault(emptySet())
                val need = Health.importPermissions(context, food, workouts, from < today.minusDays(29))
                if (granted.containsAll(need)) read(granted) else ask.launch(need)
            }
        }
        problem?.let { Text(it, color = Orange, fontSize = 14.sp) }
        val h = found; val e = have
        if (h != null && e != null) {
            val plan = remember(h, e, addToTaken) { planHistory(h, e, addToTaken) }
            PlanPreview(plan, addToTaken, { addToTaken = it }, if (food && plan.foods.isNotEmpty()) "Imported days count from FitDash after this, so later changes in the other app don't show. Today isn't included." else null) {
                saveImport(context, "Health Connect, ${from.format(shortDay)} to ${to.format(shortDay)}", plan); found = null; done()
            }
        }
    }
    if (picking != 0) CalendarPanel(emptySet(), if (picking == 1) from else to, { picking = 0 }) { d ->
        if (picking == 1) from = d else to = d
        picking = 0; change()
    }
}

private class Opened(val table: Table, val number: Int)

private fun nameOf(c: Context, uri: Uri): String = runCatching {
    c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull() ?: uri.lastPathSegment ?: "File"

private fun bytesOf(c: Context, uri: Uri): ByteArray = c.contentResolver.openInputStream(uri)!!.use { s ->
    val out = java.io.ByteArrayOutputStream()
    val part = ByteArray(32_768)
    while (true) { val n = s.read(part); if (n < 0) break; out.write(part, 0, n); if (out.size() > 40_000_000) throw ImportProblem("That file is over 40 MB.") }
    out.toByteArray()
}

@Composable
private fun FileImport(saved: Int, done: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tables by remember { mutableStateOf<List<Opened>>(emptyList()) }
    var have by remember { mutableStateOf<Existing?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(saved) { have = existing(context) }
    val picker = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            busy = true; problem = null; tables = emptyList()
            val problems = mutableListOf<String>()
            val all = withContext(Dispatchers.IO) { uris.flatMap { uri ->
                val name = nameOf(context, uri)
                try { readTables(name, bytesOf(context, uri)) } catch (e: ImportProblem) { problems += if (uris.size > 1) "$name: ${e.message}" else e.message!!; emptyList() }
                    catch (e: Exception) { problems += "$name couldn't be read."; emptyList() }
            } }
            tables = all.mapIndexed { i, t -> Opened(t, i) }
            problem = problems.joinToString("\n").ifEmpty { null }
            busy = false
        }
    }
    Section("CSV or JSON File") {
        Text("Food, workouts and weight, one row each. The zip file MyFitnessPal emails you works as it is. For a FitNotes export, either this or its own button is fine.", color = Muted, fontSize = 13.sp)
        MainButton(if (busy) "Reading…" else "Choose Files", Modifier.fillMaxWidth(), enabled = !busy) { picker.launch(arrayOf("*/*")) }
        problem?.let { Text(it, color = Red, fontSize = 14.sp) }
        have?.let { e -> tables.forEach { o -> key(o.number, o.table) {
            Rule()
            TableImport(o.table, e) { plan -> saveImport(context, o.table.name, plan); tables = tables - o; done() }
        } } }
    }
}

/** One table: what kind of rows it has, which column is which, and what would come in. */
@Composable
private fun ColumnScope.TableImport(t: Table, have: Existing, save: suspend (ImportPlan) -> Unit) {
    val zone = ZoneId.systemDefault()
    var kind by remember { mutableStateOf(t.kind) }
    var columns by remember { mutableStateOf(mapColumns(t.head, t.kind)) }
    var showing by remember { mutableStateOf(missingColumns(t.kind, columns) != null) }
    val dates = remember(columns) { columns[Field.DATE]?.let { i -> t.rows.map { it.getOrElse(i) { "" } } }.orEmpty() }
    val certain = remember(dates) { dayFirst(dates) }
    var options by remember { mutableStateOf(ImportOptions(dayFirst = Locale.getDefault().country !in setOf("US", "CA"))) }
    val used = options.copy(dayFirst = certain ?: options.dayFirst)
    Text(t.name, color = Pink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Segments(ImportKind.entries.map { it.label }, kind.ordinal, compact = true) { i -> kind = ImportKind.entries[i]; columns = mapColumns(t.head, kind); showing = missingColumns(kind, columns) != null }
    Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClickLabel = if (showing) "Hide columns" else "Show columns") { showing = !showing }.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Columns", Modifier.weight(1f), color = Color.White, fontSize = 15.sp)
        Text("${columns.size} matched", color = Muted, fontSize = 13.sp)
        Icon24(if (showing) Ico.Up else Ico.Down, null, Muted, 18.dp)
    }
    if (showing) {
        val choices = listOf("Not in this file") + t.head.mapIndexed { i, h -> h.ifBlank { "Column ${i + 1}" } + (t.rows.firstOrNull { it.getOrElse(i) { "" }.isNotBlank() }?.get(i)?.let { ": ${it.trim().take(24)}" } ?: "") }
        kind.fields.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(f.label, Modifier.width(108.dp), color = Muted, fontSize = 14.sp)
                Picker(choices, (columns[f] ?: -1) + 1, Modifier.weight(1f)) { i -> columns = if (i == 0) columns - f else columns + (f to i - 1) }
            }
        }
    }
    if (certain == null && hasSlashedDates(dates)) {
        Text("Dates like ${dates.first { it.isNotBlank() }.trim().take(10)} could be read two ways. Which comes first?", color = Gold, fontSize = 13.sp)
        Segments(listOf("Month", "Day"), if (options.dayFirst) 1 else 0, compact = true) { options = options.copy(dayFirst = it == 1) }
    }
    val load = if (kind == ImportKind.WEIGHT) Field.WEIGHT else if (kind == ImportKind.WORKOUT) Field.LOAD else null
    if (load != null && load in columns && headingKilograms(t.head[columns.getValue(load)]) == null) {
        Text("The file doesn't say which unit its weights are in.", color = Gold, fontSize = 13.sp)
        Segments(listOf("Pounds", "Kilograms"), if (options.kilograms) 1 else 0, compact = true) { options = options.copy(kilograms = it == 1) }
    }
    val missing = missingColumns(kind, columns)
    if (missing != null) { Text(missing, color = Orange, fontSize = 14.sp); return }
    // Large exports take a moment, so this isn't done while drawing
    val plan by produceState<ImportPlan?>(null, kind, columns, used, have) { value = null; value = withContext(Dispatchers.Default) { planTable(t, kind, columns, used, have, zone, LocalDate.now()) } }
    plan?.let { p -> PlanPreview(p, options.addToTaken, { options = options.copy(addToTaken = it) }, null) { save(p) } } ?: Text("Counting…", color = Muted, fontSize = 14.sp)
}

/** Counts, a few examples and the button that saves. */
@Composable
private fun ColumnScope.PlanPreview(p: ImportPlan, addToTaken: Boolean, setTaken: (Boolean) -> Unit, hint: String?, save: suspend () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    fun day(iso: String) = LocalDate.parse(iso).format(shortDay)
    Fact("Rows found", "%,d".format(p.rows))
    Fact("New", if (p.size == 0) "None" else p.summary, if (p.size == 0) Muted else Green)
    if (p.size > 0) Fact("Dates", p.days.let { if (it.size == 1) day(it[0]) else "${day(it.first())} to ${day(it.last())}" })
    if (p.already > 0) Fact("Already here", "%,d".format(p.already))
    p.skipped.forEach { (why, n) -> Text("%,d skipped, $why".format(n), color = if (why == TAKEN) Gold else Muted, fontSize = 13.sp) }
    val examples = p.foods.takeLast(3).map { "${day(it.date)}, ${it.meal}: ${it.name}, ${"%,.0f".format(it.kcal)} kcal" } + p.sets.takeLast(3).map { "${day(it.date)}: ${it.exercise}, ${fmt(it.weight)} lbs × ${it.reps}" } +
        p.activities.takeLast(3).map { "${day(it.date)}: ${it.name}, ${hm(it.minutes)}" } + p.weights.takeLast(3).map { "${day(it.date)}: " + listOfNotNull(it.weight?.let { w -> "${fmt(w)} lbs" }, it.fat?.let { f -> "${fmt(f)}% body fat" }).joinToString(", ") }
    if (examples.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { examples.forEach { Text(it, color = Color.White, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
    if (addToTaken || TAKEN in p.skipped) CheckRow("Also add to days that already have food", addToTaken, "Only if those days are missing meals. The same meal from two apps would count twice.", setTaken)
    if (hint != null) Text(hint, color = Muted, fontSize = 13.sp)
    MainButton(if (saving) "Importing…" else if (p.size == 0) "Nothing New to Import" else "Import ${p.summary}", Modifier.fillMaxWidth(), enabled = p.size > 0 && !saving) {
        saving = true
        scope.launch {
            try { save(); toast(context, "Imported ${p.summary}") } catch (e: CancellationException) { throw e } catch (e: Exception) { toast(context, "Nothing was imported: ${e.message}") }
            saving = false
        }
    }
}
