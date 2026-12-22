package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val dayFormat = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")

fun dayTitle(date: LocalDate): String {
    val today = LocalDate.now()
    return when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        today.plusDays(1) -> "Tomorrow"
        else -> date.format(dayFormat)
    }
}

fun groupColor(group: String) = when (group) {
    "Chest" -> Pink
    "Back" -> Color(0xFF7FB8FF)
    "Legs" -> Teal
    "Shoulders" -> Gold
    "Arms" -> Violet
    "Core" -> Color(0xFFFFA76B)
    else -> Muted
}

private enum class Sheet { None, Calendar, Copy, Routines, SaveRoutine }

@Composable
fun LogScreen(dao: SetDao, sets: List<SetEntry>, t: Targets, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    // Each pager page is one day, counted from 1970
    val today = LocalDate.now().toEpochDay().toInt()
    val pager = rememberPagerState(initialPage = today) { today + 3650 }
    val date = LocalDate.ofEpochDay(pager.currentPage.toLong())
    var training by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(Sheet.None) }
    var menu by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<List<SetEntry>>(emptyList()) }
    val exerciseFlow = remember { dao.exercises() }
    val routineFlow = remember { dao.routines() }
    val saved by exerciseFlow.collectAsState(emptyList())
    val routines by routineFlow.collectAsState(emptyList())
    val lifts = remember(sets, saved) { library(sets, saved) }
    val won = remember(sets) { trophies(sets) }
    val byDate = remember(sets) { sets.groupBy { it.date } }
    val importCsv = rememberCsvImport(dao)
    val exportCsv = rememberCsvExport(sets)
    val iso = date.toString()

    fun add(copied: List<SetEntry>) {
        scope.launch { dao.insert(copied.map { it.copy(id = 0, date = iso, notes = "") }) }
        sheet = Sheet.None
    }

    val exercise = training
    if (exercise != null) {
        BackHandler { training = null }
        val category = lifts.firstOrNull { it.name.equals(exercise, ignoreCase = true) }?.category ?: "Other"
        TrainingScreen(dao, sets, exercise, category, date, won, t) { training = null }
        return
    }
    if (picking) {
        ExercisePicker(dao, lifts, { picking = false }) { training = it; picking = false }
        return
    }

    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ico.Left, "Back to dashboard", onClick = back)
            Text("Workout Log", Modifier.weight(1f), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            IconBtn(Ico.Calendar, "Calendar") { sheet = Sheet.Calendar }
            IconBtn(Ico.Plus, "Add exercise") { picking = true }
            Box {
                IconBtn(Ico.More, "More options") { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    @Composable
                    fun item(label: String, action: () -> Unit) =
                        DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                    item("Copy previous workout") { sheet = Sheet.Copy }
                    item("Routines") { sheet = Sheet.Routines }
                    if (byDate[iso] != null) item("Save day as routine") { sheet = Sheet.SaveRoutine }
                    item("Import FitNotes CSV") { importCsv() }
                    item("Export FitNotes CSV") { exportCsv() }
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(10.dp)), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ico.Left, "Previous day") { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
            Text(dayTitle(date), Modifier.weight(1f)
                .clickable(onClickLabel = "Go to today") { scope.launch { pager.scrollToPage(today) } }
                .padding(vertical = 12.dp), color = Color.White, fontSize = 17.sp, textAlign = TextAlign.Center)
            IconBtn(Ico.Right, "Next day") { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }
        }
        Spacer(Modifier.height(10.dp))
        RestBanner()
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
            val day = byDate[LocalDate.ofEpochDay(page.toLong()).toString()].orEmpty()
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (day.isEmpty()) EmptyDay({ picking = true }, { sheet = Sheet.Copy }, { sheet = Sheet.Routines })
                day.groupBy { it.exercise }.forEach { (name, list) ->
                    ExerciseCard(name, list, won, { training = name }) { removing = list }
                }
            }
        }
    }

    when (sheet) {
        Sheet.Calendar -> CalendarDialog(byDate.keys, date, { sheet = Sheet.None }) {
            sheet = Sheet.None
            scope.launch { pager.scrollToPage(it.toEpochDay().toInt().coerceIn(0, today + 3649)) }
        }
        Sheet.Copy -> CopyDialog(byDate.filterKeys { it < iso }, { sheet = Sheet.None }) { add(it) }
        Sheet.Routines -> RoutinesDialog(routines, { sheet = Sheet.None },
            { name -> scope.launch { dao.deleteRoutine(name) } }) { chosen ->
            add(chosen.map { SetEntry(date = iso, exercise = it.exercise, category = it.category, weight = it.weight, reps = it.reps) })
        }
        Sheet.SaveRoutine -> NameDialog("Save day as routine", "Routine name", { sheet = Sheet.None }) { name ->
            val day = byDate[iso].orEmpty()
            scope.launch {
                dao.deleteRoutine(name)
                dao.insertRoutine(day.map { RoutineSet(routine = name, exercise = it.exercise, category = it.category, weight = it.weight, reps = it.reps) })
            }
            sheet = Sheet.None
        }
        Sheet.None -> {}
    }
    if (removing.isNotEmpty()) AlertDialog(
        onDismissRequest = { removing = emptyList() },
        title = { Text("Delete ${removing.first().exercise}?") },
        text = { Text("This removes ${removing.size} sets from ${dayTitle(LocalDate.parse(removing.first().date))}.") },
        confirmButton = { TextButton(onClick = {
            val gone = removing
            removing = emptyList()
            scope.launch { dao.delete(gone) }
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { removing = emptyList() }) { Text("Cancel") } }
    )
}

@Composable
private fun EmptyDay(start: () -> Unit, copy: () -> Unit, routines: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 72.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Workout log empty", color = Muted, fontSize = 17.sp)
        Button(onClick = start) { Text("Start new workout") }
        OutlinedButton(onClick = copy) { Text("Copy previous workout") }
        OutlinedButton(onClick = routines) { Text("Routines") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExerciseCard(name: String, sets: List<SetEntry>, won: Set<Long>, open: () -> Unit, remove: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardBg)
        .combinedClickable(onClick = open, onLongClick = remove, onLongClickLabel = "Delete exercise").padding(14.dp)) {
        Text(name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(2.dp).background(groupColor(groupOf(sets.first().category))))
        Spacer(Modifier.height(4.dp))
        sets.forEach { SetLine(it, it.id in won) }
    }
}

/** One set the way FitNotes lists it: comment and trophy on the left, weight and reps on the right. */
@Composable
fun SetLine(set: SetEntry, pr: Boolean, number: Int? = null, onComment: (() -> Unit)? = null) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onComment != null) IconBtn(Ico.Comment, "Comment", if (set.notes.isBlank()) Track else Color(0xFF7FB8FF), onComment)
            if (number != null) Text("$number", Modifier.width(28.dp), color = Muted, textAlign = TextAlign.Center)
            Box(Modifier.width(32.dp)) { if (pr) Icon24(Ico.Trophy, "Personal record", Gold) }
            Text("${fmt(set.weight)} lbs", Modifier.weight(1f), color = Color.White, textAlign = TextAlign.End)
            Text("${set.reps} reps", Modifier.width(88.dp), color = Color.White, textAlign = TextAlign.End)
        }
        if (set.notes.isNotBlank()) Text(set.notes, color = Muted, fontSize = 13.sp)
    }
}
