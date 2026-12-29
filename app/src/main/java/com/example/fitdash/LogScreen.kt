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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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

private enum class Sheet { None, Calendar, Copy, SaveRoutine, FromRoutine, Session, Rest, Finish }

@Composable
fun LogScreen(dao: SetDao, sets: List<SetEntry>, t: Targets, movements: Movements, w: World, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    // Each pager page is one day, counted from 1970
    val today = LocalDate.now().toEpochDay().toInt()
    val pager = rememberPagerState(initialPage = today) { today + 3650 }
    val date = LocalDate.ofEpochDay(pager.currentPage.toLong())
    val iso = date.toString()
    var training by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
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
    val shapes = rememberShapes(book, w)
    val upNext = remember(book, sets) { book.upNext(sets) }
    val context = LocalContext.current
    val sync = remember { database(context).sync() }
    val finishes by remember { sync.details() }.collectAsState(emptyList())
    val activities by remember { sync.activities() }.collectAsState(emptyList())
    val alsoOn = remember(activities) { activities.groupBy { it.date } }
    val importCsv = rememberCsvImport(dao)
    val exportCsv = rememberCsvExport(sets)
    val now = remember(byDate, iso) { sessions(byDate[iso].orEmpty()) }
    val slots = now.map { Slot(it.name, it.superset) }
    // Last time and the next step for each exercise of the day, in the role it has here
    val hints = remember(sets, iso, saved) { now.mapNotNull { s ->
        val own = saved.firstOrNull { it.name == s.name }; val mine = sets.filter { it.exercise.equals(s.name, ignoreCase = true) }
        val (low, high) = usualRange(mine)
        stepUp(previousSets(mine, s.name, iso, s.role), own?.repLow ?: low, maxOf(own?.repHigh ?: high, own?.repLow ?: low), own?.increment ?: t.increment)?.let { s.name to it }
    }.toMap() }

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
        ReplacePicker(dao, sets, leaving, lifts, saved, { replacing = null }) { lift ->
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
        ExerciseBrowser(dao, sets, lifts, saved, "Add Exercise", dayTitle(date), { picking = false }) { training = it.name; picking = false }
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
            SectionTop(Section.LOG, w.open, back, {
                PeriodBar(dayTitle(date), "day", reset = if (pager.currentPage != today) ({ scope.launch { pager.scrollToPage(today) } }) else null, tap = { sheet = Sheet.Calendar }) { step -> scope.launch { pager.animateScrollToPage(pager.currentPage + step) } }
            }) {
                if (RestTimer.tucked) IconBtn(Ico.Hourglass, "Show the rest timer", Accent) { RestTimer.reveal() }
                IconBtn(Ico.Plus, "Add exercise") { picking = true }
                Box {
                    IconBtn(Ico.More, "More options") { menu = true }
                    Menu(menu, { menu = false }) {
                        if (book.days.isNotEmpty()) MenuItem("Add from a routine") { menu = false; sheet = Sheet.FromRoutine }
                        MenuItem("Copy previous workout") { menu = false; sheet = Sheet.Copy }
                        if (now.isNotEmpty()) MenuItem("Save day as routine") { menu = false; sheet = Sheet.SaveRoutine }
                        MenuItem("Rest timer") { menu = false; sheet = Sheet.Rest }
                        MenuItem("Import FitNotes CSV") { menu = false; importCsv() }
                        MenuItem("Export FitNotes CSV") { menu = false; exportCsv() }
                    }
                }
            }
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
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = pagePad.let { PaddingValues(top = it.top + 2.dp, bottom = it.bottom + 16.dp) }) {
                val that = LocalDate.ofEpochDay(page.toLong())
                val due = planned[that]?.takeIf { !it.done }
                fun fill(plans: List<RoutineExercise>) = save { planSets(plans, sets, pageDate, movements).let { if (it.isNotEmpty()) dao.insert(it) } }
                if (!compact && day.isNotEmpty()) item(key = "session") { Box(Modifier.padding(bottom = 10.dp)) { SessionCard(titleOf(day, planned[that], book), day) { sheet = Sheet.Session } } }
                if (!compact && due != null) item(key = "planned") { PlannedWorkoutCard(due, book, shapes, page <= today) { save { startPlanned(context, dao, book, due.day, sets, movements, that) } } }
                if (day.isEmpty()) item(key = "empty") { EmptyDay(if (due != null) emptyList() else upNext, shapes, page == today, { picking = true }, { sheet = Sheet.Copy }, { w.open(Section.PROGRAMS) }) { fill(book.plansOf(it)) } }
                // An exercise is in a day once, so its name stands for the row wherever it moves
                itemsIndexed(shown, key = { _, s -> s.name }, contentType = { _, _ -> compact }) { i, session ->
                    val (first, last) = edges(groups, i)
                    val loose = mover.loose(session.name)
                    Box((if (loose) Modifier.zIndex(1f).graphicsLayer { translationY = mover.shift(session.name) } else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null))
                        .bracket(session.superset, first, last).padding(start = if (session.superset == 0) 0.dp else 14.dp, bottom = if (compact) 6.dp else 10.dp)) {
                        val role = showsRole(session, movements)
                        if (compact) CompactExercise(session, session.name in selected.orEmpty(), mover.held == session.name, role, Modifier.dragHandle(mover, session.name)) { toggle(session.name) }
                        else ExerciseCard(session, won, role, if (page < today) null else hints[session.name], { training = session.name }, { picked = listOf(session.name) }) { options = session }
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
        Sheet.FromRoutine -> Panel("Add from a routine", close, sheet = true) {
            book.routines.forEach { r -> val days = book.daysOf(r).filter { book.plansOf(it).isNotEmpty() }
                if (days.isNotEmpty()) { Text(r.name, color = Muted, fontSize = 14.sp); days.forEach { d -> ActionRow(Ico.Plus, d.name) { close(); save { planSets(book.plansOf(d), sets, iso, movements).let { if (it.isEmpty()) toast(context, "Already in this workout") else dao.insert(it) } } } } } }
        }
        Sheet.Session -> SessionPanel(titleOf(now, planned[date], book), date, now, close)
        Sheet.Rest -> RestPanel(t.restSec, "", {}, close)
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

/** What to call a day's workout: the routine's day it comes from, or else the muscles it's mostly for. */
fun titleOf(day: List<Session>, planned: PlannedWorkout?, book: Book): String =
    (planned?.takeIf { it.done }?.let { p -> book.days.firstOrNull { it.id == p.day.routineDayId } } ?: book.dayOf(day.map { it.name }))?.name ?: groupName(day.flatMap { it.sets })

/** What the program has for this day, at the top of it. */
@Composable
private fun PlannedWorkoutCard(p: PlannedWorkout, book: Book, shapes: Map<Long, DayShape>, now: Boolean, start: () -> Unit) = Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).card()) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        CardHead(p.program.name, Pink)
        Caption(p.title + if (p.day.target.isBlank()) "" else ". ${p.day.target}")
    }
    DayRow(book.days.firstOrNull { it.id == p.day.routineDayId }?.name ?: "Deleted routine day", shapes[p.day.routineDayId] ?: DayShape(emptyMap(), 0, 0, 0), start = null)
    if (now) MainButton("Start This Workout", Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).fillMaxWidth(), onClick = start)
}

/** A day without a workout offers the ones that come next, so most days start with one tap. */
@Composable
private fun EmptyDay(next: List<RoutineDay>, shapes: Map<Long, DayShape>, today: Boolean, pick: () -> Unit, copy: () -> Unit, routines: () -> Unit, start: (RoutineDay) -> Unit) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (next.isNotEmpty()) Column(Modifier.fillMaxWidth().card()) {
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { CardHead(if (today) "Start Today's Workout" else "Add a Workout", Pink) }; More("Routines", open = routines) }
        next.take(4).forEachIndexed { i, d -> if (i > 0) Rule(); DayRow(d.name, shapes[d.id] ?: DayShape(emptyMap(), 0, 0, 0)) { start(d) } }
    } else Empty(Ico.Dumbbell, if (today) "Nothing logged yet" else "No workout on this day", "Pick the exercises as you go, or set up a routine once and start it with one tap.", "Add an Exercise", "Set Up a Routine" to routines, pick)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (next.isNotEmpty()) QuietButton("Add Exercise", Modifier.weight(1f), icon = Ico.Plus, onClick = pick)
        QuietButton("Copy Previous", Modifier.weight(1f), icon = Ico.Copy, onClick = copy)
    }
}

/** One exercise with its sets. The line down the side is its muscle group, and the dot by the name its role. */
@Composable
private fun ExerciseCard(s: Session, won: Set<Long>, role: Boolean, hint: StepUp?, open: () -> Unit, select: () -> Unit, options: () -> Unit) {
    val line = groupColor(categoryOf(s.sets.first().category, s.name))
    Column(Modifier.fillMaxWidth().card().drawBehind { drawRect(line, size = Size(4.dp.toPx(), size.height)) }.combinedClickable(onClickLabel = "Open ${s.name}", onLongClickLabel = "Select ${s.name}", onLongClick = select, onClick = open).padding(bottom = 6.dp)) {
        Row(Modifier.padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(top = 10.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.name, Modifier.weight(1f, fill = false), color = Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (role) RoleDot(s.role, s.mixed)
                }
                if (s.superset != 0) SupersetBadge(s.superset)
            }
            DoneBadge(s.sets)
            IconBtn(Ico.More, "Options for ${s.name}", Muted, onClick = options)
        }
        if (hint != null) Box(Modifier.padding(start = 18.dp, end = 14.dp, bottom = 4.dp)) { StepUpLine(hint) }
        val planned = s.sets.any { !it.done }
        Column(Modifier.padding(start = 12.dp, end = 14.dp)) {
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
