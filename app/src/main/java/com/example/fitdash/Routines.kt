package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** All routines with their days and exercises. */
data class Book(val routines: List<Routine>, val days: List<RoutineDay>, val plans: List<RoutineExercise>) {
    fun daysOf(routine: Routine) = days.filter { it.routineId == routine.id }
    fun plansOf(day: RoutineDay) = plans.filter { it.dayId == day.id }
}

@Composable
fun rememberBook(dao: SetDao): Book {
    val a = remember { dao.routines() }
    val b = remember { dao.days() }
    val c = remember { dao.plans() }
    val routines by a.collectAsState(emptyList())
    val days by b.collectAsState(emptyList())
    val plans by c.collectAsState(emptyList())
    return Book(routines, days, plans)
}

/** Draws a bracket down the left edge that joins the exercises of a superset. */
fun Modifier.bracket(group: Int, first: Boolean, last: Boolean): Modifier = if (group == 0) this else drawBehind {
    val color = supersetColor(group)
    val w = 3.dp.toPx()
    val x = w / 2 + 2.dp.toPx()
    val inset = 10.dp.toPx()
    val top = if (first) inset else 0f
    val bottom = if (last) size.height - inset else size.height
    drawLine(color, Offset(x, top), Offset(x, bottom), w, StrokeCap.Round)
    if (first) drawLine(color, Offset(x, top), Offset(x + 7.dp.toPx(), top), w, StrokeCap.Round)
    if (last) drawLine(color, Offset(x, bottom), Offset(x + 7.dp.toPx(), bottom), w, StrokeCap.Round)
}

/** Whether the item at `i` starts and ends a run of the same superset. */
fun edges(groups: List<Int>, i: Int): Pair<Boolean, Boolean> =
    (groups.getOrNull(i - 1) != groups[i]) to (groups.getOrNull(i + 1) != groups[i])

private sealed interface Task {
    data object NewRoutine : Task
    data object RenameRoutine : Task
    data object DeleteRoutine : Task
    data class RenameDay(val day: RoutineDay) : Task
    data class DeleteDay(val day: RoutineDay) : Task
    data class Options(val plan: RoutineExercise) : Task
    data class Sets(val plan: RoutineExercise) : Task
    data class Link(val plan: RoutineExercise) : Task
    data class Move(val plan: RoutineExercise) : Task
    data class Details(val plan: RoutineExercise) : Task
    data object NewExercise : Task
    data object DiscardPicks : Task
}

/** FitNotes' exercise screen: "All Exercises" or one of your routines, switched from the title. */
@Composable
fun ExerciseHub(dao: SetDao, lifts: List<Lift>, saved: List<Exercise>, all: List<SetEntry>, book: Book, date: String, t: Targets, movements: Movements,
    back: () -> Unit, open: (String) -> Unit, logged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = prefs(context)
    var routineId by rememberSaveable { mutableLongStateOf(p.getLong("routine", 0L)) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var addingTo by rememberSaveable { mutableStateOf<Long?>(null) }
    var titleMenu by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var task by remember { mutableStateOf<Task?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by rememberSaveable { mutableStateOf(listOf<String>()) }
    val routine = book.routines.firstOrNull { it.id == routineId }
    val adding = book.days.firstOrNull { it.id == addingTo }

    fun select(id: Long) { routineId = id; editing = false; query = ""; group = null; p.edit().putLong("routine", id).apply() }
    fun favorite(lift: Lift) = scope.launch {
        val now = saved.firstOrNull { it.name == lift.name } ?: Exercise(lift.name, lift.category)
        dao.saveExercise(now.copy(favorite = !lift.favorite))
    }
    fun log(plans: List<RoutineExercise>, then: () -> Unit) = scope.launch {
        val sets = planSets(plans, all, date, movements)
        if (sets.isEmpty()) toast(context, "Already in this workout") else dao.insert(sets)
        then()
    }
    fun up() {
        when {
            query.isNotEmpty() -> query = ""
            group != null -> group = null
            adding != null && chosen.isNotEmpty() -> task = Task.DiscardPicks
            adding != null -> addingTo = null
            editing -> editing = false
            else -> back()
        }
    }
    BackHandler { up() }

    Page({
        if (adding != null) TopBar(if (chosen.isEmpty()) "Add exercises" else "${chosen.size} selected", { up() }, subtitle = adding.name) {
                IconBtn(Ico.Plus, "Create exercise") { task = Task.NewExercise }
            }
        else {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                LoneBtn(Ico.Left, "Back") { up() }
                Box(Modifier.weight(1f).padding(horizontal = if (Look.now.glass) 12.dp else 0.dp)) {
                    Row(Modifier.clip(SmallShape).clickable(onClickLabel = "Switch routine") { titleMenu = true }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(routine?.name ?: group ?: "All Exercises", Modifier.weight(1f, fill = false), color = Ink, fontSize = 19.sp,
                            fontFamily = TitleFont, fontWeight = Heavy, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(6.dp))
                        Icon24(Ico.Down, null, Muted, 20.dp)
                    }
                    Menu(titleMenu, { titleMenu = false }) {
                        MenuItem("All Exercises", routine == null) { titleMenu = false; select(0L) }
                        book.routines.forEach { r -> MenuItem(r.name, r.id == routineId) { titleMenu = false; select(r.id) } }
                        MenuItem("Create New Routine", color = Accent) { titleMenu = false; task = Task.NewRoutine }
                    }
                }
                BarActions {
                    when {
                        routine == null -> IconBtn(Ico.Plus, "Create exercise") { task = Task.NewExercise }
                        !editing -> IconBtn(Ico.Pencil, "Edit routine") { editing = true }
                        else -> {
                            IconBtn(Ico.Check, "Done editing") { editing = false }
                            Box {
                                IconBtn(Ico.More, "Routine options") { menu = true }
                                Menu(menu, { menu = false }) {
                                    MenuItem("Rename routine") { menu = false; task = Task.RenameRoutine }
                                    MenuItem("Delete routine", color = Red) { menu = false; task = Task.DeleteRoutine }
                                }
                            }
                        }
                    }
                }
            }
        }
    }) {
        if (adding != null) {
            ExerciseList(lifts, query, { query = it }, group, { group = it }, chosen, { favorite(it) }, { task = Task.NewExercise }, Modifier.weight(1f)) { lift ->
                chosen = if (lift.name in chosen) chosen - lift.name else chosen + lift.name
            }
            if (chosen.isNotEmpty()) MainButton("Add ${chosen.size} to ${adding.name}", Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                val start = (book.plansOf(adding).maxOfOrNull { it.position } ?: 0) + 1
                val rows = chosen.mapIndexed { i, name ->
                    RoutineExercise(dayId = adding.id, exercise = name, category = lifts.firstOrNull { it.name == name }?.category ?: "Other", position = start + i)
                }
                scope.launch { dao.addPlans(rows) }
                addingTo = null; chosen = emptyList(); query = ""; group = null
            }
        } else {
            if (routine == null) ExerciseList(lifts, query, { query = it }, group, { group = it }, null, { favorite(it) }, { task = Task.NewExercise },
                Modifier.weight(1f)) { open(it.name) }
            else RoutineDays(dao, scope, book, routine, editing, { task = it }, { addingTo = it.id },
                { day -> log(book.plansOf(day), logged) }) { plan -> log(listOf(plan)) { open(plan.exercise) } }
        }
    }

    val close = { task = null }
    when (val now = task) {
        null -> {}
        Task.NewRoutine -> NamePanel("Create new routine", "Routine name", close = close) { name ->
            close()
            scope.launch {
                val id = dao.addRoutine(Routine(name = name, position = (book.routines.maxOfOrNull { it.position } ?: 0) + 1))
                dao.addDay(RoutineDay(routineId = id, name = "Day 1", position = 1))
                select(id)
                editing = true
            }
        }
        Task.RenameRoutine -> routine?.let { r -> NamePanel("Rename routine", "Routine name", r.name, close = close) { close(); scope.launch { dao.updateRoutine(r.copy(name = it)) } } }
        Task.DeleteRoutine -> routine?.let { r ->
            ConfirmPanel("Delete ${r.name}?", "This removes the routine and its days. Logged workouts stay.", "Delete", close) {
                scope.launch {
                    book.daysOf(r).forEach { dao.clearDay(it.id); dao.deleteDay(it) }
                    dao.deleteRoutine(r)
                    select(0L)
                }
            }
        }
        is Task.RenameDay -> NamePanel("Rename day", "Day name", now.day.name, close = close) { close(); scope.launch { dao.updateDays(listOf(now.day.copy(name = it))) } }
        is Task.DeleteDay -> ConfirmPanel("Delete ${now.day.name}?", "This removes the day and its exercises from the routine. Logged workouts stay.", "Delete", close) {
            scope.launch { dao.clearDay(now.day.id); dao.deleteDay(now.day) }
        }
        is Task.Options -> Panel(now.plan.exercise, close, listOf("Close" to close)) {
            ActionRow(Ico.Pencil, "Edit sets") { task = Task.Sets(now.plan) }
            ActionRow(Ico.Link, if (now.plan.superset == 0) "Add to superset" else "Edit superset") { task = Task.Link(now.plan) }
            val next = if (now.plan.role == SessionRole.SECONDARY) SessionRole.PRIMARY else SessionRole.SECONDARY
            ActionRow(if (next == SessionRole.PRIMARY) Ico.Up else Ico.Down, "Always log as ${next.label.lowercase()}") { close(); scope.launch { dao.updatePlans(listOf(now.plan.copy(role = next))) } }
            if (now.plan.role != null) ActionRow(Ico.Refresh, "Set role by order") { close(); scope.launch { dao.updatePlans(listOf(now.plan.copy(role = null))) } }
            ActionRow(Ico.Drag, "Move to another day") { task = Task.Move(now.plan) }
            ActionRow(Ico.Info, "Exercise details") { task = Task.Details(now.plan) }
        }
        is Task.Sets -> PlanSetsPanel(now.plan, previousSets(all, now.plan.exercise, "9999"), close) { scope.launch { dao.updatePlans(listOf(now.plan.copy(sets = it))) } }
        is Task.Link -> {
            val day = book.plans.filter { it.dayId == now.plan.dayId }
            val linked = day.filter { it.superset != 0 && it.superset == now.plan.superset && it.id != now.plan.id }.map { "${it.id}" }.toSet()
            SupersetPanel(now.plan.exercise, day.filter { it.id != now.plan.id }.map { "${it.id}" to it.exercise }, linked, close) { others ->
                scope.launch { dao.updatePlans(arranged(day, linkSuperset(slotsOf(day), "${now.plan.id}", others))) }
            }
        }
        is Task.Move -> Panel("Move to another day", close, listOf("Cancel" to close)) {
            book.routines.forEach { r ->
                val days = book.daysOf(r).filter { it.id != now.plan.dayId }
                if (days.isNotEmpty()) Text(r.name, color = Muted, fontSize = 14.sp)
                days.forEach { day ->
                    ActionRow(Ico.Right, day.name) {
                        close()
                        scope.launch {
                            val end = (book.plansOf(day).maxOfOrNull { it.position } ?: 0) + 1
                            dao.updatePlans(listOf(now.plan.copy(dayId = day.id, position = end, superset = 0)))
                            val left = book.plans.filter { it.dayId == now.plan.dayId && it.id != now.plan.id }
                            dao.updatePlans(arranged(left, tidySupersets(slotsOf(left))))
                        }
                    }
                }
            }
            if (book.days.size < 2) Text("Add another day first.", color = Muted)
        }
        is Task.Details -> {
            val name = now.plan.exercise
            InfoPanel(saved.firstOrNull { it.name == name } ?: Exercise(name, now.plan.category), t, { scope.launch { dao.saveExercise(it) } }, close)
        }
        Task.DiscardPicks -> ConfirmPanel("Discard your picks?", "You've picked ${chosen.size} but haven't added them yet.", "Discard", close) {
            addingTo = null
            chosen = emptyList()
        }
        Task.NewExercise -> CreateExercisePanel(query.trim(), group ?: "Chest", close) { typed, category ->
            close()
            // The role belongs to the workout, so it isn't kept in the name
            val name = parseName(typed).name
            // An existing exercise is used instead of being created twice
            val known = lifts.firstOrNull { it.name.equals(name, ignoreCase = true) }?.name
            scope.launch {
                if (known == null) dao.saveExercise(Exercise(name, category))
                query = ""
                if (addingTo != null) chosen = chosen + (known ?: name) else open(known ?: name)
            }
        }
    }
}

fun slotsOf(plans: List<RoutineExercise>) = plans.map { Slot("${it.id}", it.superset) }

/** Writes a slot order back onto the routine rows. */
fun arranged(plans: List<RoutineExercise>, slots: List<Slot>): List<RoutineExercise> = slots.mapIndexedNotNull { i, slot ->
    plans.firstOrNull { "${it.id}" == slot.key }?.copy(position = i + 1, superset = slot.superset)
}

@Composable
private fun ColumnScope.RoutineDays(dao: SetDao, scope: CoroutineScope, book: Book, routine: Routine, editing: Boolean, start: (Task) -> Unit,
    add: (RoutineDay) -> Unit, logDay: (RoutineDay) -> Unit, logOne: (RoutineExercise) -> Unit) {
    val days = book.daysOf(routine)
    Column(Modifier.weight(1f).pageScroll().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        days.forEachIndexed { index, day ->
            val plans = book.plansOf(day)
            val groups = plans.map { it.superset }
            Column(Modifier.fillMaxWidth().card()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(day.name, Modifier.weight(1f), color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (editing) {
                        IconBtn(Ico.Plus, "Add exercises to ${day.name}") { add(day) }
                        DayMenu(index > 0, index < days.lastIndex, { start(Task.RenameDay(day)) }, { start(Task.DeleteDay(day)) }, {
                            scope.launch {
                                val copy = dao.addDay(RoutineDay(routineId = routine.id, name = "${day.name} copy", position = (days.maxOf { it.position }) + 1))
                                dao.addPlans(plans.map { it.copy(id = 0, dayId = copy) })
                            }
                        }) { step ->
                            val order = days.toMutableList().apply { add(index + step, removeAt(index)) }
                            scope.launch { dao.updateDays(order.mapIndexed { i, d -> d.copy(position = i + 1) }) }
                        }
                    } else if (plans.isNotEmpty()) Text("Log all", Modifier.clip(SmallShape).clickable { logDay(day) }.padding(horizontal = 14.dp, vertical = 16.dp),
                        color = Pink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(Modifier.fillMaxWidth().height(2.dp).background(Track))
                if (plans.isEmpty()) Text(if (editing) "Tap + to add exercises." else "No exercises yet. Tap the pencil to edit.", Modifier.padding(16.dp), color = Muted, fontSize = 15.sp)
                ReorderColumn(plans, { it.id }, { order -> scope.launch { dao.updatePlans(arranged(plans, order.map { Slot("${it.id}", it.superset) })) } }) { plan, handle ->
                    val i = plans.indexOfFirst { it.id == plan.id }.coerceAtLeast(0)
                    val (first, last) = edges(groups, i)
                    Column(Modifier.bracket(plan.superset, first, last)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(SmallShape)
                            .clickable { if (editing) start(Task.Options(plan)) else logOne(plan) }
                            .padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(plan.exercise, color = Ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val sets = parseSets(plan.sets)
                                    if (plan.superset != 0) SupersetBadge(plan.superset)
                                    plan.role?.let { Text(it.label, color = if (it == SessionRole.PRIMARY) Pink else Teal, fontSize = 13.sp) }
                                    Text(if (sets.isEmpty()) "Copy previous sets" else sets.joinToString { "${fmt(it.first)} × ${it.second}" },
                                        color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (editing) {
                                IconBtn(Ico.Close, "Remove ${plan.exercise}", Muted) {
                                    scope.launch {
                                        dao.deletePlan(plan)
                                        val left = plans.filter { it.id != plan.id }
                                        dao.updatePlans(arranged(left, tidySupersets(slotsOf(left))))
                                    }
                                }
                                Box(handle.size(48.dp), contentAlignment = Alignment.Center) { Icon24(Ico.Drag, "Drag to reorder", Muted) }
                            } else IconBtn(Ico.More, "Options for ${plan.exercise}", Muted) { start(Task.Options(plan)) }
                        }
                        if (i < plans.lastIndex) Rule()
                    }
                }
            }
        }
        if (editing || days.isEmpty()) QuietButton("Add day", Modifier.fillMaxWidth(), icon = Ico.Plus) {
            scope.launch { dao.addDay(RoutineDay(routineId = routine.id, name = "Day ${days.size + 1}", position = (days.maxOfOrNull { it.position } ?: 0) + 1)) }
        }
    }
}

@Composable
private fun DayMenu(canUp: Boolean, canDown: Boolean, rename: () -> Unit, delete: () -> Unit, duplicate: () -> Unit, move: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconBtn(Ico.More, "Day options") { open = true }
        Menu(open, { open = false }) {
            MenuItem("Rename day") { open = false; rename() }
            if (canUp) MenuItem("Move day up") { open = false; move(-1) }
            if (canDown) MenuItem("Move day down") { open = false; move(1) }
            MenuItem("Duplicate day") { open = false; duplicate() }
            MenuItem("Delete day", color = Red) { open = false; delete() }
        }
    }
}

@Composable
private fun PlanSetsPanel(plan: RoutineExercise, previous: List<SetEntry>, close: () -> Unit, save: (String) -> Unit) {
    val planned = parseSets(plan.sets)
    var copying by remember { mutableStateOf(planned.isEmpty()) }
    val rows = remember {
        mutableStateListOf<Pair<String, String>>().apply {
            addAll(planned.ifEmpty { previous.map { it.weight to it.reps } }.ifEmpty { listOf(0.0 to 10) }.map { fmt(it.first) to "${it.second}" })
        }
    }
    val sets = rows.map { (w, r) -> w.replace(',', '.').toDoubleOrNull() to r.toIntOrNull() }
    val valid = copying || (sets.isNotEmpty() && sets.all { (w, r) -> w != null && w >= 0 && r != null && r > 0 })
    Panel(plan.exercise, close, listOf("Cancel" to close, "Save" to if (!valid) null else ({
        save(if (copying) "" else writeSets(sets.map { (w, r) -> (w ?: 0.0) to (r ?: 0) }))
        close()
    }))) {
        Segments(listOf("Copy previous", "Fixed sets"), if (copying) 0 else 1) { copying = it == 0 }
        if (copying) {
            Text("Each time you log this day, it starts from the sets you did last time.", color = Muted, fontSize = 15.sp)
            if (previous.isNotEmpty()) Text("Last time: " + previous.joinToString { "${fmt(it.weight)} × ${it.reps}" }, color = Ink, fontSize = 15.sp)
        } else {
            rows.forEachIndexed { i, (w, r) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${i + 1}", Modifier.width(18.dp), color = Muted)
                    Entry(w, { rows[i] = it to r }, "lbs", Modifier.weight(1f), KeyboardType.Decimal)
                    Entry(r, { rows[i] = w to it }, "Reps", Modifier.weight(1f), KeyboardType.Number)
                    IconBtn(Ico.Close, "Remove set ${i + 1}", Muted, Modifier.size(36.dp)) { rows.removeAt(i) }
                }
            }
            QuietButton("Add set", Modifier.fillMaxWidth(), icon = Ico.Plus) { rows.add(rows.lastOrNull() ?: ("0" to "10")) }
        }
    }
}
