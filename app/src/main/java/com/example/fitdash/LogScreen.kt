package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val dayFormat = DateTimeFormatter.ofPattern("EEE, MMM d")
private val dayFormatLong = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")

fun dayTitle(date: LocalDate): String {
    val today = LocalDate.now()
    return when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        today.plusDays(1) -> "Tomorrow"
        else -> date.format(if (date.year == today.year) dayFormat else dayFormatLong)
    }
}

fun groupColor(category: String) = when (category) {
    "Chest" -> Pink
    "Back" -> Blue
    "Legs" -> Teal
    "Shoulders" -> Gold
    "Biceps" -> Violet
    "Triceps" -> Color(0xFFE08BFF)
    "Forearms" -> Color(0xFFA3B8CC)
    "Abs" -> Orange
    else -> Muted
}

/** One exercise in a day's workout. */
data class Session(val name: String, val sets: List<SetEntry>) {
    val superset get() = sets.first().superset
    /** Primary if any set was, which is also what counts for the level. */
    val role get() = if (sets.any { it.sessionRole == SessionRole.PRIMARY }) SessionRole.PRIMARY else SessionRole.SECONDARY
    val mixed get() = sets.any { it.sessionRole != sets.first().sessionRole }
    val fixed get() = sets.any { it.roleFrom != RoleFrom.AUTO }
}

fun sessions(day: List<SetEntry>): List<Session> =
    day.sortedWith(compareBy({ it.position }, { it.id })).groupBy { it.exercise }.map { (name, sets) -> Session(name, sets.sortedBy { it.id }) }

private enum class Sheet { None, Calendar, Copy, SaveRoutine, Finish }

@Composable
fun LogScreen(dao: SetDao, sets: List<SetEntry>, t: Targets, movements: Movements, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    // Each pager page is one day, counted from 1970
    val today = LocalDate.now().toEpochDay().toInt()
    val pager = rememberPagerState(initialPage = today) { today + 3650 }
    val date = LocalDate.ofEpochDay(pager.currentPage.toLong())
    val iso = date.toString()
    var training by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(Sheet.None) }
    var menu by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<Session?>(null) }
    var linking by remember { mutableStateOf<Session?>(null) }
    var details by remember { mutableStateOf<Session?>(null) }
    var removing by remember { mutableStateOf<Session?>(null) }
    val exerciseFlow = remember { dao.exercises() }
    val saved by exerciseFlow.collectAsState(emptyList())
    val book = rememberBook(dao)
    val lifts = remember(sets, saved) { library(sets, saved) }
    val won = remember(sets) { trophies(sets) }
    val byDate = remember(sets) { sets.groupBy { it.date } }
    val context = LocalContext.current
    val sync = remember { database(context).sync() }
    val finishes by remember { sync.details() }.collectAsState(emptyList())
    val activities by remember { sync.activities() }.collectAsState(emptyList())
    val alsoOn = remember(activities) { activities.groupBy { it.date } }
    val importCsv = rememberCsvImport(dao)
    val exportCsv = rememberCsvExport(sets)
    val now = remember(byDate, iso) { sessions(byDate[iso].orEmpty()) }
    val slots = now.map { Slot(it.name, it.superset) }

    fun arrange(order: List<Slot>) = scope.launch { order.forEachIndexed { i, slot -> dao.arrange(iso, slot.key, i + 1, slot.superset) } }

    val exercise = training
    if (exercise != null) {
        BackHandler { training = null }
        val lift = lifts.firstOrNull { it.name.equals(exercise, ignoreCase = true) } ?: Lift(exercise, "Other", false)
        key(exercise) {
            TrainingScreen(dao, sets, lift, saved.firstOrNull { it.name == lift.name }, date, won, t, slots, movements, { training = it }) { training = null }
        }
        return
    }
    if (picking) {
        ExerciseHub(dao, lifts, saved, sets, book, iso, t, movements, { picking = false }, { training = it; picking = false }) { picking = false }
        return
    }

    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().padding(horizontal = 14.dp)) {
        TopBar("Workout Log", back, "Back to dashboard") {
            IconBtn(Ico.Calendar, "Calendar") { sheet = Sheet.Calendar }
            IconBtn(Ico.Plus, "Add exercise") { picking = true }
            Box {
                IconBtn(Ico.More, "More options") { menu = true }
                Menu(menu, { menu = false }) {
                    MenuItem("Copy previous workout") { menu = false; sheet = Sheet.Copy }
                    if (now.isNotEmpty()) MenuItem("Save day as routine") { menu = false; sheet = Sheet.SaveRoutine }
                    MenuItem("Import FitNotes CSV") { menu = false; importCsv() }
                    MenuItem("Export FitNotes CSV") { menu = false; exportCsv() }
                }
            }
        }
        Row(Modifier.fillMaxWidth().card(), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ico.Left, "Previous day") { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
            Column(Modifier.weight(1f).clip(SmallShape).clickable(onClickLabel = "Go to today") { scope.launch { pager.scrollToPage(today) } }.padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(dayTitle(date), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                val planned = byDate[iso].orEmpty()
                if (planned.any { !it.done }) Text("${planned.count { it.done }} of ${planned.size} sets done", color = Muted, fontSize = 13.sp)
            }
            IconBtn(Ico.Right, "Next day") { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }
        }
        WorkoutWindow(Modifier.padding(top = 12.dp))
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
            val pageDate = LocalDate.ofEpochDay(page.toLong()).toString()
            val day = remember(byDate, pageDate) { sessions(byDate[pageDate].orEmpty()) }
            val groups = day.map { it.superset }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                if (day.isEmpty()) EmptyDay(book.routines.isNotEmpty(), { picking = true }) { sheet = Sheet.Copy }
                ReorderColumn(day, { it.name }, { order -> arrange(order.map { Slot(it.name, it.superset) }) }) { session, handle ->
                    val i = day.indexOfFirst { it.name == session.name }.coerceAtLeast(0)
                    val (first, last) = edges(groups, i)
                    Box(Modifier.bracket(session.superset, first, last).padding(start = if (session.superset == 0) 0.dp else 14.dp, bottom = 10.dp)) {
                        ExerciseCard(session, won, handle, { training = session.name }, if (showsRole(session, movements)) ({ scope.launch { flipRole(dao, session) } }) else null) { options = session }
                    }
                }
                if (page <= today && byDate[pageDate].orEmpty().any { it.done }) FinishCard(byDate[pageDate].orEmpty(), finishes.firstOrNull { it.date == pageDate }, page == today) { sheet = Sheet.Finish }
                alsoOn[pageDate]?.let { list -> ActivityList(list) { a -> scope.launch { sync.deleteActivity(a) } } }
            }
        }
    }

    val close = { sheet = Sheet.None }
    when (sheet) {
        Sheet.Calendar -> CalendarPanel(byDate.filterValues { day -> day.any { it.done } }.keys, date, close) {
            close()
            scope.launch { pager.scrollToPage(it.toEpochDay().toInt().coerceIn(0, today + 3649)) }
        }
        Sheet.Copy -> CopyPanel(byDate.filterKeys { it < iso }.mapValues { (_, day) -> day.filter { it.done } }.filterValues { it.isNotEmpty() }, close) { copied ->
            close()
            val last = now.maxOfOrNull { it.sets.first().position } ?: 0
            val order = copied.map { it.exercise }.distinct()
            // Supersets are kept, numbered after any already in this day
            val groupBase = slots.maxOfOrNull { it.superset } ?: 0
            scope.launch {
                dao.insert(copied.map {
                    it.copy(id = 0, date = iso, notes = "", done = false, rawName = null, at = null, position = last + 1 + order.indexOf(it.exercise),
                        superset = if (it.superset == 0) 0 else groupBase + it.superset)
                })
            }
        }
        Sheet.SaveRoutine -> SaveRoutinePanel(book, close) { target, routineName, dayName ->
            close()
            scope.launch {
                val id = target?.id ?: dao.addRoutine(Routine(name = routineName, position = (book.routines.maxOfOrNull { it.position } ?: 0) + 1))
                val position = (target?.let { r -> book.daysOf(r).maxOfOrNull { it.position } } ?: 0) + 1
                val day = dao.addDay(RoutineDay(routineId = id, name = dayName, position = position))
                dao.addPlans(now.mapIndexed { i, s ->
                    RoutineExercise(dayId = day, exercise = s.name, category = s.sets.first().category, position = i + 1, superset = s.superset, role = s.role.takeIf { s.fixed && !s.mixed })
                })
            }
        }
        Sheet.Finish -> WorkoutDetailsPanel(iso, byDate[iso].orEmpty(), finishes.firstOrNull { it.date == iso }, close) { detail ->
            close()
            // Not tied to this screen, so leaving right away doesn't stop it
            val app = context.applicationContext
            HealthSync.scope.launch { sync.saveDetail(detail); HealthSync.push(app) }
        }
        Sheet.None -> {}
    }
    options?.let { s ->
        Panel(s.name, { options = null }) {
            ActionRow(Ico.Link, if (s.superset == 0) "Add to superset" else "Edit superset") { options = null; linking = s }
            val secondary = s.role == SessionRole.SECONDARY
            ActionRow(if (secondary) Ico.Up else Ico.Down, if (secondary) "Mark as primary" else "Mark as secondary") { options = null; scope.launch { flipRole(dao, s) } }
            if (s.fixed) ActionRow(Ico.Refresh, "Set role by order") { options = null; scope.launch { dao.setRole(iso, s.name, s.role, RoleFrom.AUTO) } }
            ActionRow(Ico.Info, "Exercise details") { options = null; details = s }
            ActionRow(Ico.Trash, "Remove from this workout", Red) { options = null; removing = s }
            Text("Primary sets decide your strength level. The first exercise of a movement is primary, and later ones, such as flat bench after incline, are secondary because you're already tired.", color = Muted, fontSize = 13.sp)
        }
    }
    linking?.let { s ->
        SupersetPanel(s.name, now.filter { it.name != s.name }.map { it.name to it.name },
            now.filter { it.superset != 0 && it.superset == s.superset && it.name != s.name }.map { it.name }.toSet(), { linking = null }) {
            arrange(linkSuperset(slots, s.name, it))
        }
    }
    details?.let { s ->
        InfoPanel(saved.firstOrNull { it.name == s.name } ?: Exercise(s.name, s.sets.first().category), t, { scope.launch { dao.saveExercise(it) } }) { details = null }
    }
    removing?.let { s ->
        ConfirmPanel("Remove ${s.name}?", "This deletes ${s.sets.size} ${if (s.sets.size == 1) "set" else "sets"} from ${dayTitle(date)}.", "Remove", { removing = null }) {
            scope.launch {
                dao.delete(s.sets)
                tidySupersets(slots.filter { it.key != s.name }).forEachIndexed { i, slot -> dao.arrange(iso, slot.key, i + 1, slot.superset) }
            }
        }
    }
}

@Composable
private fun EmptyDay(hasRoutines: Boolean, start: () -> Unit, copy: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 64.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Workout log empty", color = Muted, fontSize = 17.sp)
        MainButton("Start new workout", Modifier.width(260.dp), onClick = start)
        QuietButton("Copy previous workout", Modifier.width(260.dp), onClick = copy)
        if (!hasRoutines) Text("Routines live behind Start new workout: tap the title there and choose Create New Routine.",
            Modifier.width(260.dp).padding(top = 8.dp), color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ExerciseCard(s: Session, won: Set<Long>, handle: Modifier, open: () -> Unit, flip: (() -> Unit)?, options: () -> Unit) {
    Column(Modifier.fillMaxWidth().card().clickable(onClickLabel = "Open ${s.name}", onClick = open)) {
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(s.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (s.superset != 0 || flip != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (flip != null) RoleChip(s, flip)
                    if (s.superset != 0) SupersetBadge(s.superset)
                }
            }
            IconBtn(Ico.More, "Options for ${s.name}", Muted, onClick = options)
            Box(handle.size(48.dp), contentAlignment = Alignment.Center) { Icon24(Ico.Drag, "Drag to reorder", Muted) }
        }
        val category = categoryOf(s.sets.first().category, s.name)
        Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(2.dp).background(groupColor(category), RoundedCornerShape(1.dp)))
        val planned = s.sets.any { !it.done }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            s.sets.forEachIndexed { i, set ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SetLine(set, set.id in won, i + 1) }
                    if (planned) Box(Modifier.width(30.dp), contentAlignment = Alignment.CenterEnd) { if (set.done) Icon24(Ico.Check, "Done", Green, 20.dp) }
                }
            }
        }
    }
}

/** Only lifts that can be rated show a role, and any other exercise once it's a secondary one. */
fun showsRole(s: Session, movements: Movements) = movements[s.name] != null || s.mixed || s.role == SessionRole.SECONDARY

/** The role of an exercise in one workout. A tap switches it. */
@Composable
fun RoleChip(s: Session, flip: () -> Unit) {
    val color = if (s.mixed) Gold else if (s.role == SessionRole.PRIMARY) Pink else Teal
    val other = if (s.role == SessionRole.PRIMARY) SessionRole.SECONDARY else SessionRole.PRIMARY
    Box(Modifier.clip(SmallShape).clickable(onClickLabel = "Mark as ${other.label.lowercase()}", onClick = flip).heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
        Text(if (s.mixed) "Primary + Secondary" else s.role.label, Modifier.clip(SmallShape).background(color.copy(alpha = 0.16f)).border(1.dp, color.copy(alpha = 0.45f), SmallShape)
            .padding(horizontal = 10.dp, vertical = 5.dp), color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun SaveRoutinePanel(book: Book, close: () -> Unit, save: (Routine?, String, String) -> Unit) {
    var target by remember { mutableIntStateOf(0) }
    var routineName by remember { mutableStateOf("") }
    var dayName by remember { mutableStateOf("") }
    val existing = book.routines.getOrNull(target - 1)
    val ready = dayName.isNotBlank() && (existing != null || routineName.isNotBlank())
    Panel("Save day as routine", close, listOf("Cancel" to close, "Save" to if (ready) ({ save(existing, routineName.trim(), dayName.trim()) }) else null)) {
        Picker(listOf("New routine") + book.routines.map { it.name }, target) { target = it }
        if (existing == null) Entry(routineName, { routineName = it }, "Routine name")
        Entry(dayName, { dayName = it }, "Day name", placeholder = "Upper 1")
        Text("Exercises, order, supersets and roles you set are saved. Sets copy from your previous workout each time.", color = Muted, fontSize = 14.sp)
    }
}
