package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

fun groupColor(category: String) = Look.now.hues.let { h -> when (category) {
    "Chest" -> h.pink
    "Back" -> h.blue
    "Legs" -> h.teal
    "Shoulders" -> h.gold
    "Biceps" -> h.violet
    "Triceps" -> if (Look.now.dark) Color(0xFFE08BFF) else Color(0xFF8A2FB0)
    "Forearms" -> if (Look.now.dark) Color(0xFFA3B8CC) else Color(0xFF4A6078)
    "Abs" -> h.orange
    else -> Muted
} }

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

/** Where to go on in a day's workout: the exercise you were on, or the next one with sets left. Null when nothing is planned or logged. */
fun nextExercise(day: List<SetEntry>): String? {
    val order = day.sortedWith(compareBy({ it.position }, { it.id }))
    val last = order.filter { it.done }.maxWithOrNull(compareBy({ it.at ?: 0L }, { it.position }, { it.id }))?.exercise
    val open = order.filter { !it.done }.map { it.exercise }
    return if (last != null && (last in open || open.isEmpty())) last else open.firstOrNull()
}

private enum class Sheet { None, Calendar, Copy, SaveRoutine, Finish }

@Composable
fun LogScreen(dao: SetDao, sets: List<SetEntry>, t: Targets, movements: Movements, w: World, routines: Boolean = false, routinesDone: () -> Unit = {}, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    // Each pager page is one day, counted from 1970
    val today = LocalDate.now().toEpochDay().toInt()
    val pager = rememberPagerState(initialPage = today) { today + 3650 }
    val date = LocalDate.ofEpochDay(pager.currentPage.toLong())
    val iso = date.toString()
    var training by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(routines) { if (routines) { picking = true; routinesDone() } }
    // What the running program has for each day
    val planned = rememberPlanned()
    var sheet by remember { mutableStateOf(Sheet.None) }
    var menu by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<Session?>(null) }
    var linking by remember { mutableStateOf<Session?>(null) }
    var details by remember { mutableStateOf<Session?>(null) }
    var removing by remember { mutableStateOf<Set<String>?>(null) }
    // The exercises selected with a long press. Null outside of that mode.
    var picked by rememberSaveable { mutableStateOf<List<String>?>(null) }
    // The next step of the selection: tapping the exercises that go into a superset
    var joining by rememberSaveable { mutableStateOf(false) }
    var replacing by rememberSaveable { mutableStateOf<String?>(null) }
    var swap by remember { mutableStateOf<Pair<Session, Lift>?>(null) }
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

    // Written right away and to the end, also when you leave this screen at that moment
    fun save(work: suspend () -> Unit) = scope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { work() } }
    fun arrange(order: List<Slot>) = save { dao.arrangeDay(iso, order) }
    fun replace(old: Session, lift: Lift, keep: Boolean) = save { dao.replaceExercise(iso, old.name, lift.name, lift.category, keep, previousSets(sets, lift.name, iso)) }

    val exercise = training
    if (exercise != null) {
        BackHandler { training = null }
        val lift = lifts.firstOrNull { it.name.equals(exercise, ignoreCase = true) } ?: Lift(exercise, "Other", false)
        key(exercise) {
            TrainingScreen(dao, sets, lift, saved.firstOrNull { it.name == lift.name }, date, won, t, slots, movements, { training = it }) { training = null }
        }
        return
    }
    val leaving = now.firstOrNull { it.name == replacing }
    if (leaving != null) {
        ReplacePicker(dao, leaving, lifts, saved, { replacing = null }) { lift ->
            if (now.any { it.name.equals(lift.name, ignoreCase = true) }) toast(context, "${lift.name} is already in this workout")
            else {
                replacing = null
                picked = null
                // Only what was really done is worth a question
                if (leaving.sets.any { it.done }) swap = leaving to lift else replace(leaving, lift, false)
            }
        }
        return
    }
    OnAgain { if (!picking) nextExercise(byDate[iso].orEmpty()).let { if (it != null) training = it else picking = true } }
    if (picking) {
        ExerciseHub(dao, lifts, saved, sets, book, iso, t, movements, { picking = false }, { training = it; picking = false }) { picking = false }
        return
    }

    val selected = picked?.filter { name -> now.any { it.name == name } }
    val selecting = selected != null && now.isNotEmpty()
    fun toggle(name: String) { val left = selected.orEmpty().let { if (name in it) it - name else it + name }; picked = left.ifEmpty { null } }
    if (!selecting && joining) SideEffect { joining = false }
    BackHandler(selecting) { if (joining) joining = false else picked = null }
    val group = now.filter { it.name in selected.orEmpty() }.map { it.superset }.distinct().singleOrNull()?.takeIf { it > 0 }
    /** Everything selected becomes one superset, together with the ones that are linked with any of them already. */
    fun link() {
        val names = selected.orEmpty()
        val groups = now.filter { it.name in names && it.superset > 0 }.map { it.superset }.toSet()
        val whole = names + now.filter { it.superset in groups }.map { it.name }
        if (whole.distinct().size > 1) { arrange(linkSuperset(slots, names.first(), whole.toSet() - names.first())); joining = false; picked = null }
    }
    /** Takes the selected ones out. The rest of the superset stays together, if it's still more than one. */
    fun unlink() { arrange(tidySupersets(slots.map { if (it.key in selected.orEmpty()) it.copy(superset = 0) else it })); picked = null }
    // The bar at the bottom makes room as well, so that as many exercises as possible fit
    Page({
        if (selecting) SelectionBar(selected.orEmpty().size, selected.orEmpty().size == now.size, if (joining) "Tap the others, then confirm" else dayTitle(date), { if (joining) joining = false else picked = null }, { removing = selected.orEmpty().toSet() },
            { picked = now.map { it.name } }, { replacing = selected?.singleOrNull() }, if (now.size < 2) null else ({ if (joining || selected.orEmpty().size > 1) link() else joining = true }), group != null, joining) { unlink() }
        else {
            TopBar("Workout Log", back, "Back to dashboard", root = true) {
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
            SectionTabs(Section.LOG, w.open)
            Row(Modifier.fillMaxWidth().barRow(), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Ico.Left, "Previous day") { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
                Column(Modifier.weight(1f).clip(SmallShape).clickable(onClickLabel = "Go to today") { scope.launch { pager.scrollToPage(today) } }.padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(dayTitle(date), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                    WorkoutState(workoutProgress(now))
                }
                IconBtn(Ico.Right, "Next day") { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }
            }
            WorkoutWindow(Modifier.padding(top = 12.dp))
        }
    }, Tab.WORKOUTS, main = !selecting, keyboard = false) {
        HorizontalPager(state = pager, modifier = Modifier.weight(1f), userScrollEnabled = !selecting) { page ->
            val pageDate = LocalDate.ofEpochDay(page.toLong()).toString()
            val day = remember(byDate, pageDate) { sessions(byDate[pageDate].orEmpty()) }
            // Only the day you see is being changed
            val compact = selecting && page == pager.currentPage
            val list = rememberLazyListState()
            val mover = rememberMover(list, day.map { it.name }) { order -> arrange(order.mapNotNull { name -> day.firstOrNull { it.name == name }?.let { Slot(name, it.superset) } }) }
            val shown = mover.view(day) { it.name }
            val groups = shown.map { it.superset }
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = pagePad.let { PaddingValues(top = it.top + 12.dp, bottom = it.bottom + 12.dp) }) {
                if (!compact) planned[LocalDate.ofEpochDay(page.toLong())]?.takeIf { !it.done }?.let { p -> item(key = "planned") { PlannedWorkoutCard(p, book, page <= today) { save { startPlanned(context, dao, book, p.day, sets, movements, LocalDate.ofEpochDay(page.toLong())) } } } }
                if (day.isEmpty()) item { EmptyDay(book.routines.isNotEmpty(), { picking = true }) { sheet = Sheet.Copy } }
                // An exercise is in a day once, so its name stands for the row wherever it moves
                itemsIndexed(shown, key = { _, s -> s.name }, contentType = { _, _ -> compact }) { i, session ->
                    val (first, last) = edges(groups, i)
                    val loose = mover.loose(session.name)
                    Box((if (loose) Modifier.zIndex(1f).graphicsLayer { translationY = mover.shift(session.name) } else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null))
                        .bracket(session.superset, first, last).padding(start = if (session.superset == 0) 0.dp else 14.dp, bottom = if (compact) 6.dp else 10.dp)) {
                        val role = showsRole(session, movements)
                        if (compact) CompactExercise(session, session.name in selected.orEmpty(), mover.held == session.name, role, Modifier.dragHandle(mover, session.name)) { toggle(session.name) }
                        else ExerciseCard(session, won, { training = session.name }, { picked = listOf(session.name) }, if (role) ({ scope.launch { flipRole(dao, session) } }) else null) { options = session }
                    }
                }
                if (!compact) {
                    if (page <= today && byDate[pageDate].orEmpty().any { it.done }) item { FinishCard(byDate[pageDate].orEmpty(), finishes.firstOrNull { it.date == pageDate }, page == today) { sheet = Sheet.Finish } }
                    alsoOn[pageDate]?.let { done -> item { ActivityList(done) { a -> scope.launch { sync.deleteActivity(a) } } } }
                }
            }
        }
    }

    val close = { sheet = Sheet.None }
    when (sheet) {
        Sheet.Calendar -> CalendarPanel(byDate.filterValues { day -> day.any { it.done } }.keys, date, close, planned.values.filter { !it.done }.map { "${it.date}" }.toSet()) {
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
                    it.copy(id = 0, date = iso, notes = "", done = false, rpe = null, rawName = null, at = null, position = last + 1 + order.indexOf(it.exercise),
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
            ActionRow(Ico.Trash, "Remove from this workout", Red) { options = null; removing = setOf(s.name) }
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
    removing?.let { names ->
        val count = now.filter { it.name in names }.sumOf { it.sets.size }
        ConfirmPanel(if (names.size == 1) "Remove ${names.first()}?" else "Remove ${names.size} exercises?", "This deletes $count ${if (count == 1) "set" else "sets"} from ${dayTitle(date)}.", "Remove", { removing = null }) {
            picked = null
            save { dao.removeExercises(iso, names) }
        }
    }
    swap?.let { (old, lift) ->
        val close = { swap = null }
        val count = old.sets.size
        Panel("Replace with ${lift.name}", close, listOf("Cancel" to close)) {
            Text("It takes the place of ${old.name}. What should happen to the sets you logged?", color = Muted, fontSize = 16.sp)
            ActionRow(Ico.Check, if (count == 1) "Keep the set" else "Keep the $count sets") { close(); replace(old, lift, true) }
            ActionRow(Ico.Refresh, if (count == 1) "Start over with 1 open set" else "Start over with $count open sets") { close(); replace(old, lift, false) }
        }
    }
}

/** What the program has for this day, at the top of it. */
@Composable
private fun PlannedWorkoutCard(p: PlannedWorkout, book: Book, now: Boolean, start: () -> Unit) = Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).card().padding(horizontal = 16.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(p.program.name, color = Pink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Text(book.nameOf(p.day), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    Text(p.title + if (p.day.target.isBlank()) "" else ". ${p.day.target}", color = Muted, fontSize = 13.sp)
    if (now) MainButton("Start This Workout", Modifier.fillMaxWidth(), onClick = start)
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
private fun ExerciseCard(s: Session, won: Set<Long>, open: () -> Unit, select: () -> Unit, flip: (() -> Unit)?, options: () -> Unit) {
    Column(Modifier.fillMaxWidth().card().combinedClickable(onClickLabel = "Open ${s.name}", onLongClickLabel = "Select ${s.name}", onLongClick = select, onClick = open)) {
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(s.name, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (s.superset != 0 || flip != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (flip != null) RoleChip(s, flip)
                    if (s.superset != 0) SupersetBadge(s.superset)
                }
            }
            DoneBadge(s.sets)
            IconBtn(Ico.More, "Options for ${s.name}", Muted, onClick = options)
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
            .padding(horizontal = 10.dp, vertical = 5.dp), color = onTint(color), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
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
