package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.ceil

/*
 * Programs and routines on one page. A routine is the days you repeat, such as push, pull and legs. A program puts a routine's days on the calendar for some weeks.
 * It holds no exercises of its own, so changing a routine changes its program as well.
 */

const val DELOAD = "Deload"
val programPhases = listOf("", "Build", "Volume", "Strength", "Peak", DELOAD)

/** A program's days: the routine's days in turn on the chosen weekdays, week after week, with an easier week every `every` weeks. */
fun programDays(routine: List<RoutineDay>, weekdays: List<Int>, weeks: Int, every: Int): List<ProgramDay> {
    if (routine.isEmpty()) return emptyList()
    var next = 0
    return (1..weeks).flatMap { week -> weekdays.sorted().map { d -> ProgramDay(programId = 0, week = week, weekday = d, routineDayId = routine[next++ % routine.size].id, phase = if (every > 0 && week % every == 0) DELOAD else "") } }
}

/** The same workout on the same weekday, every week. `week` has a routine's day for each weekday from Monday on, and null for a rest day. */
fun weekProgram(week: List<Long?>, weeks: Int, every: Int): List<ProgramDay> = (1..weeks).flatMap { w -> week.mapIndexedNotNull { d, id -> id?.let { ProgramDay(programId = 0, week = w, weekday = d + 1, routineDayId = it, phase = if (every > 0 && w % every == 0) DELOAD else "") } } }

/** A start for the week: the routine's days in order, on the weekdays people usually pick for that many workouts. */
fun usualWeek(days: List<Long>): List<Long?> {
    val on = when (days.size) { 0 -> emptyList(); 1 -> listOf(1); 2 -> listOf(1, 4); 3 -> listOf(1, 3, 5); 4 -> listOf(1, 2, 4, 5); 5 -> listOf(1, 2, 3, 5, 6); 6 -> (1..6).toList(); else -> (1..7).toList() }
    return (1..7).map { d -> on.indexOf(d).let { if (it < 0) null else days[it] } }
}

/** What each weekday has in a program, taken from `week` or the first week after it that has workouts. */
fun weekOf(mine: List<ProgramDay>, week: Int): List<Long?> { val w = mine.map { it.week }.filter { it >= week }.minOrNull() ?: mine.maxOfOrNull { it.week } ?: 1; return (1..7).map { d -> mine.firstOrNull { it.week == w && it.weekday == d }?.routineDayId } }

/**
 * Gives the rest of a program another week, from `week` and `weekday` on. What's done and what's over stays. Weeks keep their phase, and a day that doesn't change keeps
 * its target. First the days to take out, then the ones to add.
 */
fun reweek(mine: List<ProgramDay>, new: List<Long?>, weeks: Int, programId: Long, week: Int, weekday: Int): Pair<List<ProgramDay>, List<ProgramDay>> {
    fun ahead(w: Int, d: Int) = w > week || w == week && d >= weekday
    val open = mine.filter { it.done == null && ahead(it.week, it.weekday) }
    val done = mine.filter { it.done != null }.map { it.week to it.weekday }.toSet()
    val phases = mine.groupBy { it.week }.mapValues { (_, l) -> l.map { it.phase }.distinct().singleOrNull().orEmpty() }
    val wanted = (week..weeks).flatMap { w -> new.mapIndexedNotNull { i, id -> id?.takeIf { ahead(w, i + 1) && (w to i + 1) !in done }?.let { ProgramDay(programId = programId, week = w, weekday = i + 1, routineDayId = it, phase = phases[w].orEmpty()) } } }
    fun same(a: ProgramDay, b: ProgramDay) = a.week == b.week && a.weekday == b.weekday && a.routineDayId == b.routineDayId
    return open.filter { o -> wanted.none { same(it, o) } } to wanted.filter { n -> open.none { same(it, n) } }
}

/** The day's sets as planned. In a deload week it's half the sets at 90% of the weight, rounded down to 5 pounds. */
fun setsForPhase(sets: List<SetEntry>, phase: String): List<SetEntry> = if (phase != DELOAD) sets else sets.groupBy { it.exercise }.flatMap { (_, l) -> l.take(ceil(l.size / 2.0).toInt()).map { it.copy(weight = if (it.weight < 25) it.weight else Math.floor(it.weight * 0.9 / 5) * 5) } }

private val shortDays = "Mon Tue Wed Thu Fri Sat Sun".split(" ")
private val weekdays = "Monday Tuesday Wednesday Thursday Friday Saturday Sunday".split(" ")

@Composable
fun ProgramsScreen(w: World, back: () -> Unit) {
    val context = LocalContext.current
    val track = rememberTrack()
    val book = rememberBook(w.dao)
    val shapes = rememberShapes(book, w)
    // Null until they're loaded, so nobody with routines sees the page for someone without
    val loaded by remember { w.dao.routines() }.collectAsState(null)
    val programs by remember { track.programs() }.collectAsState(emptyList())
    val days by remember { track.programDays() }.collectAsState(emptyList())
    var routine by rememberSaveable { mutableStateOf<Long?>(null) }
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var naming by remember { mutableStateOf(false) }
    // The routine a new program starts with
    var making by remember { mutableStateOf<Routine?>(null) }
    var editing by remember { mutableStateOf<ProgramDay?>(null) }
    var deleting by remember { mutableStateOf<Program?>(null) }
    var weekFor by remember { mutableStateOf<Program?>(null) }
    val today = LocalDate.now()
    val trained = remember(w.sets) { w.sets.filter { it.done }.map { it.date }.toSet() }
    fun nameOf(d: ProgramDay) = book.nameOf(d)
    fun start(d: ProgramDay) { keep { startPlanned(context, w.dao, book, d, w.sets) }; w.openLog() }
    fun log(plans: List<RoutineExercise>) { keep { planSets(plans, w.sets, "$today").let { if (it.isEmpty()) return@keep; w.dao.insert(it) } }; w.openLog() }

    book.routines.firstOrNull { it.id == routine }?.let { r -> RoutineScreen(w, book, r, ::log) { routine = null }; return }
    Page({ SectionTop(Section.PROGRAMS, w.open, back) }, Tab.WORKOUTS, keyboard = false) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val active = programs.firstOrNull { it.active }
            active?.start?.let { LocalDate.parse(it) }?.let { begin ->
                val mine = days.filter { it.programId == active.id }
                val week = daysBetween(begin, today).let { if (it < 0) 0 else it / 7 + 1 }
                val due = mine.filter { it.done == null && programDate(begin, it) <= today }.maxByOrNull { programDate(begin, it) }
                val next = mine.filter { it.done == null && programDate(begin, it) > today }.minByOrNull { programDate(begin, it) }
                Column(Modifier.fillMaxWidth().card()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CardHead(active.name, Pink)
                        Big(if (week < 1) "Starts ${dayTitle(begin)}" else if (week > active.weeks) "Finished" else "Week $week of ${active.weeks}")
                        Bar(mine.count { it.done != null } / mine.size.coerceAtLeast(1).toFloat(), Pink)
                        Caption("${mine.count { it.done != null }} of ${mine.size} ${if (mine.size == 1) "workout" else "workouts"} done")
                    }
                    val now = due ?: next
                    val day = now?.let { n -> book.days.firstOrNull { it.id == n.routineDayId } }
                    if (now != null && day != null) {
                        Rule()
                        val date = programDate(begin, now)
                        DayRow(day.name + if (now.phase.isEmpty()) "" else ", ${now.phase.lowercase()}", shapes[day.id] ?: DayShape(emptyMap(), 0, 0, 0), (if (date == today) "Planned for today" else if (date < today) "Was planned for ${dayTitle(date).let { if (it == "Yesterday") "yesterday" else it }}" else "Next, ${dayTitle(date).let { if (it == "Tomorrow") "tomorrow" else it }}") + if (now.target.isBlank()) "" else ". ${now.target}",
                            start = if (due == null) null else ({ start(due) }))
                    }
                    val at = week.coerceIn(1, active.weeks)
                    val rows = mine.filter { it.week == at }.sortedBy { it.weekday }
                    if (week <= active.weeks && rows.isNotEmpty()) {
                        Rule()
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(if (week < 1) "First Week" else "This Week", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            rows.forEach { d ->
                                val date = programDate(begin, d); val missed = d.done == null && date < today && "$date" !in trained
                                Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(role = Role.Button, onClickLabel = "Change this day") { editing = d }.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(shortDays[d.weekday - 1], Modifier.width(46.dp), color = if (date == today) Accent else Muted, fontSize = 15.sp, fontWeight = if (date == today) FontWeight.SemiBold else FontWeight.Normal)
                                    Text(book.days.firstOrNull { it.id == d.routineDayId }?.name ?: "Deleted routine day", Modifier.weight(1f), color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (d.done != null) Icon24(Ico.Check, "Done", Green, 18.dp) else if (missed) Text("Missed", color = Orange, fontSize = 13.sp) else if (date == today) Text("Today", color = Accent, fontSize = 13.sp)
                                }
                            }
                            (1..7).filter { d -> rows.none { it.weekday == d } }.let { r -> if (r.isNotEmpty()) Caption("Rest on ${r.joinToString { shortDays[it - 1] }}") }
                            MoreRow("Change the Week" to { weekFor = active }, (if (open == active.id) "Hide All Weeks" else "All Weeks") to { open = if (open == active.id) null else active.id })
                        }
                    }
                }
            }
            if (loaded?.isEmpty() == true) Empty(Ico.Dumbbell, "Start with a routine", "A routine is a set of workouts you repeat, such as push, pull and legs. Start one of its days whenever you like, or plan it over several weeks as a program.", "Create a Routine") { naming = true }
            // Nothing yet while they're still being read, or the page would jump from one to the other
            else if (loaded != null) {
                AreaTitle("Routines", "New") { naming = true }
                book.routines.forEach { r -> RoutineCard(r, book.daysOf(r), shapes, { routine = r.id }, { making = r }) { day -> log(book.plansOf(day)) } }
            }
            if (programs.isNotEmpty() || book.days.isNotEmpty()) AreaTitle("Programs", "New") { if (book.days.none { book.plansOf(it).isNotEmpty() }) toast(context, "Add exercises to a routine first. A program repeats its days.") else making = book.routines.first() }
            if (programs.isEmpty() && book.days.isNotEmpty()) Group { Text("A program puts your workouts on weekdays, such as Upper on Monday and Lower on Tuesday, for as many weeks as you like. They show up in your log on their days.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp) }
            programs.forEach { p ->
                val mine = days.filter { it.programId == p.id }
                Group {
                    ActionTitle(p.name, "${p.weeks} weeks, ${mine.size} ${if (mine.size == 1) "workout" else "workouts"}" + if (p.active) ", running" else "") { open = if (open == p.id) null else p.id }
                    if (open == p.id) {
                        val begin = p.start?.let { LocalDate.parse(it) }
                        (1..p.weeks).forEach { week ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("W$week", Modifier.width(30.dp), color = if (mine.any { it.week == week && it.phase == DELOAD }) Orange else Muted, fontSize = 12.sp)
                                (1..7).forEach { d ->
                                    val day = mine.firstOrNull { it.week == week && it.weekday == d }
                                    val past = begin != null && day != null && p.active && programDate(begin, day) < today && day.done == null && "${programDate(begin, day)}" !in trained
                                    Box(Modifier.weight(1f).height(38.dp).clip(SmallShape).background(if (day == null) Well else if (day.done != null) fillOf(Green) else if (past) fillOf(Orange).copy(alpha = 0.5f) else if (day.phase == DELOAD) fillOf(Gold).copy(alpha = 0.45f) else fillOf(Pink).copy(alpha = 0.45f))
                                        .semantics { contentDescription = "Week $week, ${weekdays[d - 1]}${if (day == null) ", rest" else ", ${nameOf(day)}"}" }.clickable { editing = day ?: ProgramDay(programId = p.id, week = week, weekday = d, routineDayId = mine.firstOrNull()?.routineDayId ?: 0) }, contentAlignment = Alignment.Center) {
                                        Text("MTWTFSS"[d - 1].toString(), color = if (day == null) Faint else Ink, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        Caption("Tap a day to change it. Green is done, gold is a deload, orange was missed.")
                        QuietButton("Change the Week", Modifier.fillMaxWidth(), icon = Ico.Calendar) { weekFor = p }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MainButton(if (p.active) "Restart" else "Start", Modifier.weight(1f)) { keep { mine.filter { it.done != null }.forEach { track.updateProgramDay(it.copy(done = null)) }; track.startProgram(p, "${startOfWeek(today)}") } }
                            if (p.active) QuietButton("Stop", Modifier.weight(1f)) { keep { track.updateProgram(p.copy(active = false)) } }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { QuietButton("Duplicate", Modifier.weight(1f), icon = Ico.Copy) { keep { track.createProgram(p.copy(id = 0, name = "${p.name} Copy", active = false, start = null), mine) } }; QuietButton("Delete", Modifier.weight(1f), Red, icon = Ico.Trash) { deleting = p } }
                    }
                }
            }
        }
    }
    if (naming) NamePanel("New Routine", "Routine name", close = { naming = false }) { name ->
        naming = false
        // Opens right away, with a first day to fill
        keep { val id = w.dao.addRoutine(Routine(name = name, position = (book.routines.maxOfOrNull { it.position } ?: 0) + 1)); w.dao.addDay(RoutineDay(routineId = id, name = "Day 1", position = 1)); routine = id }
    }
    making?.let { r -> NewProgramPanel(book, r, { making = null }) { p, d -> keep { track.createProgram(p, d) } } }
    deleting?.let { p -> ConfirmPanel("Delete ${p.name}?", "Your routines and workouts stay.", "Delete", { deleting = null }) { keep { track.deleteProgram(p.id) } } }
    weekFor?.let { p ->
        val mine = days.filter { it.programId == p.id }
        val begin = p.start?.takeIf { p.active }?.let { LocalDate.parse(it) }
        val now = begin?.let { daysBetween(it, today).coerceAtLeast(0) } ?: 0
        val at = (now / 7 + 1).coerceIn(1, p.weeks)
        WeekPanel(book, p, weekOf(mine, at), begin != null, { weekFor = null }) { new -> keep {
            val (out, add) = reweek(mine, new, p.weeks, p.id, at, if (begin == null) 1 else now % 7 + 1)
            out.forEach { track.deleteProgramDay(it) }; track.addProgramDays(add)
        } }
    }
    editing?.let { d ->
        var pick by remember(d) { mutableIntStateOf(book.days.indexOfFirst { it.id == d.routineDayId }.coerceAtLeast(0)) }
        var weekday by remember(d) { mutableIntStateOf(d.weekday) }
        var phase by remember(d) { mutableStateOf(d.phase) }; var target by remember(d) { mutableStateOf(d.target) }
        val other = days.firstOrNull { it.programId == d.programId && it.week == d.week && it.weekday == weekday && it.id != d.id }
        Panel("Week ${d.week}, ${weekdays[d.weekday - 1]}", { editing = null }, listOfNotNull("Cancel" to { editing = null }, if (d.id > 0) "Rest Day" to { keep { track.deleteProgramDay(d) }; editing = null } else null, "Save" to {
            book.days.getOrNull(pick)?.let { r -> d.copy(routineDayId = r.id, weekday = weekday, phase = phase, target = target.trim()).let { n -> keep {
                // A day that's taken trades places
                if (other != null) track.updateProgramDay(other.copy(weekday = d.weekday))
                if (n.id == 0L) track.addProgramDays(listOf(n)) else track.updateProgramDay(n)
            } } }; editing = null }), sheet = true) {
            Text("Workout", color = Muted, fontSize = 14.sp); Picker(book.days.map { day -> "${book.routines.firstOrNull { it.id == day.routineId }?.name ?: "Routine"}, ${day.name}" }, pick) { pick = it }
            Text("Weekday", color = Muted, fontSize = 14.sp); Chips(shortDays, { it + 1 == weekday }) { weekday = it + 1 }
            if (other != null) Caption("Trades places with ${book.days.firstOrNull { it.id == other.routineDayId }?.name ?: "the workout there"}, which moves to ${weekdays[d.weekday - 1]}.")
            Text("Phase", color = Muted, fontSize = 14.sp); Picker(programPhases.map { it.ifEmpty { "None" } }, programPhases.indexOf(phase).coerceAtLeast(0)) { phase = programPhases[it] }
            Entry(target, { target = it.take(120) }, "Target, such as one more rep")
            if (phase == DELOAD) Caption("A deload plans half the sets at 90% of the weight. You can still change everything in the log.")
        }
    }
}

/** A routine with its days, each ready to start. A tap on anything else opens it for changes. */
@Composable
private fun RoutineCard(r: Routine, days: List<RoutineDay>, shapes: Map<Long, DayShape>, edit: () -> Unit, plan: () -> Unit, start: (RoutineDay) -> Unit) = Column(Modifier.fillMaxWidth().card()) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Edit ${r.name}", onClick = edit).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) { Text(r.name, color = Ink, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); Caption(if (days.size == 1) "1 day" else "${days.size} days") }
        Box {
            IconBtn(Ico.More, "Options for ${r.name}", Muted) { menu = true }
            Menu(menu, { menu = false }) { MenuItem("Edit Routine") { menu = false; edit() }; if (days.isNotEmpty()) MenuItem("Plan as a Program") { menu = false; plan() } }
        }
    }
    days.forEach { d -> Rule(); DayRow(d.name, shapes[d.id] ?: DayShape(emptyMap(), 0, 0, 0), open = edit) { start(d) } }
}

/**
 * Monday to Sunday with what's on each of them. A tap picks another workout or a rest day, and dragging swaps days around. The weekdays stay where they are, only what's
 * on them moves.
 */
@Composable
private fun WeekPlanner(book: Book, routine: Long?, week: List<Long?>, change: (List<Long?>) -> Unit) = Row(Modifier.fillMaxWidth()) {
    val row = 52.dp
    // The chosen routine's days come first, the others after them
    val choices = remember(book, routine) { book.days.filter { it.routineId == routine } + book.days.filter { d -> d.routineId != routine && book.plansOf(d).isNotEmpty() } }
    fun nameOf(d: RoutineDay) = if (d.routineId == routine) d.name else "${d.name} (${book.routines.firstOrNull { it.id == d.routineId }?.name ?: "Routine"})"
    Column { shortDays.forEach { Box(Modifier.width(46.dp).height(row), contentAlignment = Alignment.CenterStart) { Text(it, color = Muted, fontSize = 15.sp, fontWeight = FontWeight.Medium) } } }
    Box(Modifier.weight(1f)) { ReorderColumn(week.mapIndexed { i, id -> i to id }, { it.first }, { order -> change(order.map { it.second }) }) { (i, id), handle ->
        var open by remember { mutableStateOf(false) }
        val day = id?.let { x -> book.days.firstOrNull { it.id == x } }
        Row(Modifier.fillMaxWidth().height(row).padding(vertical = 3.dp).clip(SmallShape).background(if (day == null) Well else Accent.copy(alpha = 0.14f)), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClickLabel = "Pick a workout") { open = true }.semantics { contentDescription = "${weekdays[i]}: ${day?.let { nameOf(it) } ?: "Rest"}" }.padding(horizontal = 13.dp), contentAlignment = Alignment.CenterStart) {
                Text(day?.let { nameOf(it) } ?: "Rest", color = if (day == null) Muted else Ink, fontSize = 15.sp, fontWeight = if (day == null) FontWeight.Normal else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Menu(open, { open = false }) {
                    fun set(x: Long?) { open = false; change(week.mapIndexed { n, old -> if (n == i) x else old }) }
                    MenuItem("Rest", day == null) { set(null) }
                    choices.forEach { c -> MenuItem(nameOf(c), c.id == id) { set(c.id) } }
                }
            }
            Box(handle.size(46.dp).semantics { contentDescription = "Drag to move ${weekdays[i]}'s workout" }, contentAlignment = Alignment.Center) { Icon24(Ico.Reorder, null, Muted, 18.dp) }
        }
    } }
}

private fun weekWords(week: List<Long?>) = week.count { it != null }.let { n -> "${plural(n, "workout")} and ${plural(7 - n, "rest day")} a week. Tap a day to change it, or drag one onto another day." }

/** The week of a program that's there already. */
@Composable
private fun WeekPanel(book: Book, p: Program, start: List<Long?>, running: Boolean, close: () -> Unit, save: (List<Long?>) -> Unit) {
    var week by remember { mutableStateOf(start) }
    val routine = start.firstNotNullOfOrNull { id -> book.days.firstOrNull { it.id == id }?.routineId }
    Panel("${p.name}: Your Week", close, listOf("Cancel" to close, "Save" to if (week.all { it == null }) null else ({ save(week); close() })), sheet = true) {
        WeekPlanner(book, routine, week) { week = it }
        Caption(weekWords(week))
        Caption(if (running) "Changes count from today on. Workouts you've done and earlier days stay as they are, and every week after this one gets the same days." else "Every week gets the same days. A program whose workouts took turns has fixed days from then on.")
    }
}

@Composable
private fun NewProgramPanel(book: Book, from: Routine?, close: () -> Unit, save: (Program, List<ProgramDay>) -> Unit) {
    var name by remember { mutableStateOf("") }; var weeks by remember { mutableStateOf("8") }; var every by remember { mutableIntStateOf(1) }
    val routines = book.routines.filter { book.daysOf(it).isNotEmpty() }
    var routine by remember { mutableIntStateOf(routines.indexOfFirst { it.id == from?.id }.coerceAtLeast(0)) }
    fun daysOf(i: Int) = routines.getOrNull(i)?.let { r -> book.daysOf(r).filter { book.plansOf(it).isNotEmpty() }.ifEmpty { book.daysOf(r) }.map { it.id } }.orEmpty()
    var turns by remember { mutableStateOf(false) }
    var week by remember(routine) { mutableStateOf(usualWeek(daysOf(routine))) }
    var on by remember { mutableStateOf(setOf(1, 3, 5)) }
    val n = weeks.trim().toIntOrNull()?.takeIf { it in 1..26 }
    val gaps = listOf(0, 4, 5, 6, 8)
    Panel("New Program", close, listOf("Cancel" to close, "Create" to if (n == null || routines.isEmpty() || (if (turns) on.isEmpty() else week.all { it == null })) null else ({
        val r = routines[routine]; save(Program(name = name.trim().ifEmpty { r.name }, weeks = n), if (turns) programDays(book.daysOf(r), on.toList(), n, gaps[every]) else weekProgram(week, n, gaps[every])); close()
    })), sheet = true) {
        Entry(name, { name = it.take(60) }, "Name", placeholder = routines.getOrNull(routine)?.name)
        if (routines.size > 1) Picker(routines.map { it.name }, routine) { routine = it }
        Segments(listOf("Set Weekdays", "Take Turns"), if (turns) 1 else 0, compact = true) { turns = it == 1 }
        if (!turns) { WeekPlanner(book, routines.getOrNull(routine)?.id, week) { week = it }; Caption(weekWords(week)) }
        else { Chips(shortDays, { it + 1 in on }) { i -> on = if (i + 1 in on) on - (i + 1) else on + (i + 1) }; Caption("The routine's days follow each other on these weekdays, so the same weekday can have a different workout next week. Good if you have more workouts than days.") }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Entry(weeks, { weeks = it }, "Weeks (1 to 26)", Modifier.weight(1f), KeyboardType.Number)
            Picker(gaps.map { if (it == 0) "No deload" else "Deload every $it" }, every, Modifier.weight(1.2f)) { every = it }
        }
        Caption("A deload is an easier week with half the sets. You can change every single day later.")
    }
}
