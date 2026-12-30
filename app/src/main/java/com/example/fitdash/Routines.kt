package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

fun slotsOf(plans: List<RoutineExercise>) = plans.map { Slot("${it.id}", it.superset) }

/** Writes a slot order back onto the routine rows. */
fun arranged(plans: List<RoutineExercise>, slots: List<Slot>): List<RoutineExercise> = slots.mapIndexedNotNull { i, slot ->
    plans.firstOrNull { "${it.id}" == slot.key }?.copy(position = i + 1, superset = slot.superset)
}

private sealed interface Task {
    data object Rename : Task
    data object Delete : Task
    data class RenameDay(val day: RoutineDay) : Task
    data class DeleteDay(val day: RoutineDay) : Task
    data class Options(val plan: RoutineExercise) : Task
    data class Sets(val plan: RoutineExercise) : Task
    data class Link(val plan: RoutineExercise) : Task
    data class Move(val plan: RoutineExercise) : Task
    data class Details(val plan: RoutineExercise) : Task
    data class Tag(val plan: RoutineExercise) : Task
    data object Discard : Task
}

/** What a day of a routine is for: sets for each muscle, with half of one for a muscle that helps, and about how long it takes. */
data class DayShape(val muscles: Map<Muscle, Double>, val exercises: Int, val sets: Int, val minutes: Int) {
    val text get() = "${if (exercises == 1) "1 exercise" else "$exercises exercises"}, ${if (sets == 1) "1 set" else "$sets sets"}"
}

/**
 * `rest` is how many seconds an exercise rests for. An exercise that copies its sets counts as many as last time, or three if there was none. Every set takes about 40 seconds,
 * getting to the next exercise about a minute and a half, and a superset only rests once a round.
 */
fun dayShape(plans: List<RoutineExercise>, all: List<SetEntry>, rest: (String) -> Int): DayShape {
    val sets = plans.map { p -> p to (parseSets(p.sets).size.takeIf { it > 0 } ?: previousSets(all, p.exercise, "9999").count { !it.warmup }.takeIf { it > 0 } ?: 3) }
    val muscles = HashMap<Muscle, Double>()
    var seconds = 0
    sets.forEachIndexed { i, (p, n) ->
        musclesOf(p.exercise, p.category).let { w -> w.primary.forEach { muscles.merge(it, n.toDouble(), Double::plus) }; w.secondary.forEach { muscles.merge(it, n / 2.0, Double::plus) } }
        val more = p.superset != 0 && sets.getOrNull(i + 1)?.first?.superset == p.superset
        seconds += 90 + n * (40 + if (more) 0 else rest(p.exercise))
    }
    return DayShape(muscles, plans.size, sets.sumOf { it.second }, if (plans.isEmpty()) 0 else (seconds / 300.0).let { kotlin.math.ceil(it).toInt() * 5 })
}

/** The shape of every day in the book, with the rest times that are set. */
@Composable
fun rememberShapes(book: Book, w: World): Map<Long, DayShape> {
    val saved by remember { w.dao.exercises() }.collectAsState(emptyList())
    return remember(book, w.sets, saved, w.t.restSec, OwnMuscles.all) { val own = saved.associate { it.name to it.rest }; book.days.associate { d -> d.id to dayShape(book.plansOf(d), w.sets) { own[it] ?: w.t.restSec } } }
}

/** The routine's day this workout is, if most of it matches: at least six in ten of all the exercises in either are in both. */
fun Book.dayOf(exercises: Collection<String>): RoutineDay? {
    val mine = exercises.map { it.lowercase() }.toSet()
    if (mine.isEmpty()) return null
    return days.map { d -> d to plansOf(d).map { it.exercise.lowercase() }.toSet() }.filter { it.second.isNotEmpty() }.map { (d, its) -> d to (mine intersect its).size / (mine union its).size.toDouble() }.filter { it.second >= 0.6 }.maxByOrNull { it.second }?.first
}

/** The days to train next: the one that's been waiting the longest comes first, and one that was never done before all of them. Only from the routine used last. */
fun Book.upNext(sets: List<SetEntry>): List<RoutineDay> {
    val done = sets.filter { it.done }.groupBy { it.date }.toList().sortedByDescending { it.first }.take(40).mapNotNull { (date, l) -> dayOf(l.map { it.exercise }.distinct())?.let { it to date } }
    val mine = done.firstOrNull()?.first?.routineId ?: routines.firstOrNull { r -> daysOf(r).any { plansOf(it).isNotEmpty() } }?.id ?: return emptyList()
    val last = done.groupBy { it.first.id }.mapValues { (_, l) -> l.first().second }
    return days.filter { it.routineId == mine && plansOf(it).isNotEmpty() }.sortedWith(compareBy({ last[it.id].orEmpty() }, { it.position }))
}

/** One day of a routine: the muscles it's for, how much it is, and a way to start it. */
@Composable
fun DayRow(name: String, shape: DayShape, note: String? = null, open: (() -> Unit)? = null, start: (() -> Unit)?) = Row(Modifier.fillMaxWidth().then(if (open != null) Modifier.clickable(onClickLabel = "Edit $name", onClick = open) else Modifier).padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    MiniBody(workColors(shape.muscles), 64.dp)
    Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, color = Ink, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(if (shape.exercises == 0) "No exercises yet" else shape.text, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        if (shape.exercises > 0) Text(note ?: "About ${duration(shape.minutes)}", color = Muted, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (shape.exercises > 0 && start != null) QuietButton("Start", onClick = start)
}

/** One routine with its days and exercises, all of it to change right where it is. `log` puts exercises into today's workout. */
@Composable
fun RoutineScreen(w: World, book: Book, routine: Routine, log: (List<RoutineExercise>) -> Unit, back: () -> Unit) {
    val dao = w.dao
    val scope = rememberCoroutineScope()
    val saved by remember { dao.exercises() }.collectAsState(emptyList())
    val lifts = remember(w.sets, saved) { library(w.sets, saved) }
    val shapes = rememberShapes(book, w)
    var addingTo by rememberSaveable { mutableStateOf<Long?>(null) }
    var chosen by rememberSaveable { mutableStateOf(listOf<String>()) }
    var menu by remember { mutableStateOf(false) }
    var task by remember { mutableStateOf<Task?>(null) }
    val adding = book.days.firstOrNull { it.id == addingTo }
    val close = { task = null }
    if (adding != null) {
        ExerciseBrowser(dao, w.sets, lifts, saved, if (chosen.isEmpty()) "Add Exercises" else "${chosen.size} selected", adding.name, { if (chosen.isEmpty()) addingTo = null else task = Task.Discard }, chosen = chosen,
            foot = if (chosen.isEmpty()) null else ({ MainButton("Add ${chosen.size} to ${adding.name}", Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                val start = (book.plansOf(adding).maxOfOrNull { it.position } ?: 0) + 1
                val rows = chosen.mapIndexed { i, name -> RoutineExercise(dayId = adding.id, exercise = name, category = lifts.firstOrNull { it.name == name }?.category ?: "Other", position = start + i) }
                keep { dao.addPlans(rows) }
                addingTo = null; chosen = emptyList()
            } })) { lift -> chosen = if (lift.name in chosen) chosen - lift.name else chosen + lift.name }
        if (task == Task.Discard) ConfirmPanel("Discard your picks?", "You've picked ${chosen.size} but haven't added them yet.", "Discard", close) { addingTo = null; chosen = emptyList() }
        return
    }
    BackHandler(onBack = back)
    val days = book.daysOf(routine)
    Page({
        TopBar(routine.name, back, subtitle = "${if (days.size == 1) "1 day" else "${days.size} days"}, ${days.sumOf { shapes[it.id]?.sets ?: 0 }} sets in all") {
            Box {
                IconBtn(Ico.More, "Routine options") { menu = true }
                Menu(menu, { menu = false }) {
                    MenuItem("Rename Routine") { menu = false; task = Task.Rename }
                    MenuItem("Delete Routine", color = Red) { menu = false; task = Task.Delete }
                }
            }
        }
    }, Tab.WORKOUTS, keyboard = false) {
        Column(Modifier.weight(1f).pageScroll().padding(top = 4.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            days.forEachIndexed { index, day ->
                val plans = book.plansOf(day)
                val shape = shapes[day.id] ?: DayShape(emptyMap(), 0, 0, 0)
                Column(Modifier.fillMaxWidth().card()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { DayRow(day.name, shape, start = if (plans.isEmpty()) null else ({ log(plans) })) }
                        DayMenu(index > 0, index < days.lastIndex, { task = Task.RenameDay(day) }, { task = Task.DeleteDay(day) }, {
                            scope.launch {
                                val copy = dao.addDay(RoutineDay(routineId = routine.id, name = "${day.name} copy", position = (days.maxOf { it.position }) + 1))
                                dao.addPlans(plans.map { it.copy(id = 0, dayId = copy) })
                            }
                        }) { step ->
                            val order = days.toMutableList().apply { add(index + step, removeAt(index)) }
                            scope.launch { dao.updateDays(order.mapIndexed { i, d -> d.copy(position = i + 1) }) }
                        }
                    }
                    val groups = plans.map { it.superset }
                    ReorderColumn(plans, { it.id }, { order -> scope.launch { dao.updatePlans(arranged(plans, order.map { Slot("${it.id}", it.superset) })) } }) { plan, handle ->
                        val i = plans.indexOfFirst { it.id == plan.id }.coerceAtLeast(0)
                        val (first, last) = edges(groups, i)
                        Column(Modifier.bracket(plan.superset, first, last)) {
                            Rule()
                            Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Options for ${plan.exercise}") { task = Task.Options(plan) }.heightIn(min = 58.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Accented(categoryOf(plan.category, plan.exercise), Modifier.height(30.dp))
                                Column(Modifier.weight(1f).padding(start = 12.dp, top = 9.dp, bottom = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) { Text(plan.exercise, Modifier.weight(1f, fill = false), color = Ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); }
                                    plan.role?.takeIf { it != SessionRole.NONE }?.let { r -> TagChip(r) }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        val sets = parseSets(plan.sets)
                                        if (plan.superset != 0) SupersetBadge(plan.superset)
                                        Text(if (sets.isEmpty()) "Copies your last sets" else sets.joinToString { "${fmt(it.first)} × ${it.second}" }, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Box(handle.size(48.dp).semantics { contentDescription = "Drag to move ${plan.exercise}" }, contentAlignment = Alignment.Center) { Icon24(Ico.Reorder, null, Muted, 20.dp) }
                            }
                        }
                    }
                    Rule()
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { addingTo = day.id }.semantics { contentDescription = "Add exercises to ${day.name}" }.heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon24(Ico.Plus, null, Accent, 18.dp); Text("Add Exercises", color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            QuietButton("Add a Day", Modifier.fillMaxWidth(), icon = Ico.Plus) { scope.launch { dao.addDay(RoutineDay(routineId = routine.id, name = "Day ${days.size + 1}", position = (days.maxOfOrNull { it.position } ?: 0) + 1)) } }
            Caption("Changes are saved right away. Workouts you've logged stay as they are.")
        }
    }

    when (val now = task) {
        null, Task.Discard -> {}
        Task.Rename -> NamePanel("Rename Routine", "Routine name", routine.name, close = close) { close(); scope.launch { dao.updateRoutine(routine.copy(name = it)) } }
        Task.Delete -> ConfirmPanel("Delete ${routine.name}?", "This removes the routine and its days. Logged workouts stay.", "Delete", close) {
            // Not tied to this page, which closes with it
            keep { book.daysOf(routine).forEach { dao.clearDay(it.id); dao.deleteDay(it) }; dao.deleteRoutine(routine) }
            back()
        }
        is Task.RenameDay -> NamePanel("Rename Day", "Day name", now.day.name, close = close) { close(); scope.launch { dao.updateDays(listOf(now.day.copy(name = it))) } }
        is Task.DeleteDay -> ConfirmPanel("Delete ${now.day.name}?", "This removes the day and its exercises from the routine. Logged workouts stay.", "Delete", close) {
            scope.launch { dao.clearDay(now.day.id); dao.deleteDay(now.day) }
        }
        is Task.Options -> Panel(now.plan.exercise, close, listOf("Close" to close)) {
            ActionRow(Ico.Pencil, "Edit sets") { task = Task.Sets(now.plan) }
            ActionRow(Ico.Link, if (now.plan.superset == 0) "Add to superset" else "Edit superset") { task = Task.Link(now.plan) }
            ActionRow(Ico.Label, "Main lift or done tired?") { task = Task.Tag(now.plan) }
            ActionRow(Ico.Play, "Log only this one") { close(); log(listOf(now.plan)) }
            if (book.days.size > 1) ActionRow(Ico.Right, "Move to another day") { task = Task.Move(now.plan) }
            ActionRow(Ico.Info, "Exercise details") { task = Task.Details(now.plan) }
            ActionRow(Ico.Trash, "Remove from ${book.days.firstOrNull { it.id == now.plan.dayId }?.name ?: "this day"}", Red) {
                close()
                scope.launch { dao.deletePlan(now.plan); val left = book.plans.filter { it.dayId == now.plan.dayId && it.id != now.plan.id }; dao.updatePlans(arranged(left, tidySupersets(slotsOf(left)))) }
            }
        }
        is Task.Sets -> PlanSetsPanel(now.plan, previousSets(w.sets, now.plan.exercise, "9999"), close) { scope.launch { dao.updatePlans(listOf(now.plan.copy(sets = it))) } }
        is Task.Link -> {
            val day = book.plans.filter { it.dayId == now.plan.dayId }
            val linked = day.filter { it.superset != 0 && it.superset == now.plan.superset && it.id != now.plan.id }.map { "${it.id}" }.toSet()
            SupersetPanel(now.plan.exercise, day.filter { it.id != now.plan.id }.map { "${it.id}" to it.exercise }, linked, close) { others ->
                scope.launch { dao.updatePlans(arranged(day, linkSuperset(slotsOf(day), "${now.plan.id}", others))) }
            }
        }
        is Task.Move -> Panel("Move to another day", close, listOf("Cancel" to close)) {
            book.routines.forEach { r ->
                val others = book.daysOf(r).filter { it.id != now.plan.dayId }
                if (others.isNotEmpty()) Text(r.name, color = Muted, fontSize = 14.sp)
                others.forEach { day ->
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
        }
        is Task.Details -> InfoPanel(dao, w.sets, saved.firstOrNull { it.name == now.plan.exercise } ?: Exercise(now.plan.exercise, now.plan.category), close)
        is Task.Tag -> TagPanel(now.plan.exercise, now.plan.role ?: SessionRole.NONE, close, "Every workout you start from this routine gets this tag.") { r -> keep { dao.updatePlans(listOf(now.plan.copy(role = r.takeIf { it != SessionRole.NONE }))) } }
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

/** A fixed set while it's being typed. The id only keeps it apart from the others while you move it. */
private data class PlanRow(val id: Int, val weight: String, val reps: String)

@Composable
private fun PlanSetsPanel(plan: RoutineExercise, previous: List<SetEntry>, close: () -> Unit, save: (String) -> Unit) {
    val planned = parseSets(plan.sets)
    var copying by remember { mutableStateOf(planned.isEmpty()) }
    val rows = remember {
        mutableStateListOf<PlanRow>().apply {
            // A warm-up copied into fixed sets would count from then on, so only the real ones are taken over
            addAll(planned.ifEmpty { previous.filter { !it.warmup }.map { it.weight to it.reps } }.ifEmpty { listOf(0.0 to 10) }.mapIndexed { i, s -> PlanRow(i, fmt(s.first), "${s.second}") })
        }
    }
    val sets = rows.map { (_, w, r) -> w.replace(',', '.').toDoubleOrNull() to r.toIntOrNull() }
    val valid = copying || (sets.isNotEmpty() && sets.all { (w, r) -> w != null && w >= 0 && r != null && r > 0 })
    Panel(plan.exercise, close, listOf("Cancel" to close, "Save" to if (!valid) null else ({
        save(if (copying) "" else writeSets(sets.map { (w, r) -> (w ?: 0.0) to (r ?: 0) }))
        close()
    }))) {
        Segments(listOf("Copy previous", "Fixed sets"), if (copying) 0 else 1) { copying = it == 0 }
        if (copying) {
            Text("Each time you log this day, it starts from the sets you did last time.", color = Muted, fontSize = 15.sp)
            if (previous.isNotEmpty()) Text("Last time: " + previous.filter { !it.warmup }.joinToString { "${fmt(it.weight)} × ${it.reps}" }, color = Ink, fontSize = 15.sp)
        } else {
            fun change(row: PlanRow) { val i = rows.indexOfFirst { it.id == row.id }; if (i >= 0) rows[i] = row }
            ReorderColumn(rows.toList(), { it.id }, { order -> rows.clear(); rows.addAll(order) }, 8.dp) { row, handle ->
                // The number belongs to the place, not to the set
                val i = rows.indexOfFirst { it.id == row.id }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(handle.size(30.dp, 48.dp).semantics { contentDescription = "Move set ${i + 1}" }, contentAlignment = Alignment.Center) { Icon24(Ico.Drag, null, Faint, 20.dp) }
                    Text("${i + 1}", Modifier.width(18.dp), color = Muted)
                    Entry(row.weight, { change(row.copy(weight = it)) }, "lbs", Modifier.weight(1f), KeyboardType.Decimal)
                    Entry(row.reps, { change(row.copy(reps = it)) }, "Reps", Modifier.weight(1f), KeyboardType.Number)
                    IconBtn(Ico.Close, "Remove set ${i + 1}", Muted, Modifier.size(36.dp)) { rows.removeAll { it.id == row.id } }
                }
            }
            QuietButton("Add Set", Modifier.fillMaxWidth(), icon = Ico.Plus) { rows.add((rows.lastOrNull() ?: PlanRow(0, "0", "10")).copy(id = (rows.maxOfOrNull { it.id } ?: 0) + 1)) }
        }
    }
}
