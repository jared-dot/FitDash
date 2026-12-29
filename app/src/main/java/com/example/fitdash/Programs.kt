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

/** The day's sets as planned. In a deload week it's half the sets at 90% of the weight, rounded down to 5 pounds. */
fun setsForPhase(sets: List<SetEntry>, phase: String): List<SetEntry> = if (phase != DELOAD) sets else sets.groupBy { it.exercise }.flatMap { (_, l) -> l.take(ceil(l.size / 2.0).toInt()).map { it.copy(weight = if (it.weight < 25) it.weight else Math.floor(it.weight * 0.9 / 5) * 5) } }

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
    val today = LocalDate.now()
    val trained = remember(w.sets) { w.sets.filter { it.done }.map { it.date }.toSet() }
    fun nameOf(d: ProgramDay) = book.nameOf(d)
    fun start(d: ProgramDay) { keep { startPlanned(context, w.dao, book, d, w.sets, w.movements) }; w.openLog() }
    fun log(plans: List<RoutineExercise>) { keep { planSets(plans, w.sets, "$today", w.movements).let { if (it.isEmpty()) return@keep; w.dao.insert(it) } }; w.openLog() }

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
                }
            }
            if (loaded?.isEmpty() == true) Empty(Ico.Dumbbell, "Start with a routine", "A routine is a set of workouts you repeat, such as push, pull and legs. Start one of its days whenever you like, or plan it over several weeks as a program.", "Create a Routine") { naming = true }
            else {
                AreaTitle("Routines", "New") { naming = true }
                book.routines.forEach { r -> RoutineCard(r, book.daysOf(r), shapes, { routine = r.id }, { making = r }) { day -> log(book.plansOf(day)) } }
            }
            if (programs.isNotEmpty() || book.days.isNotEmpty()) AreaTitle("Programs", "New") { if (book.days.none { book.plansOf(it).isNotEmpty() }) toast(context, "Add exercises to a routine first. A program repeats its days.") else making = book.routines.first() }
            if (programs.isEmpty() && book.days.isNotEmpty()) Group { Text("A program plans a routine over several weeks, with phases and easier weeks. Its workouts show up in your log on their days.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp) }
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
    editing?.let { d ->
        var pick by remember(d) { mutableIntStateOf(book.days.indexOfFirst { it.id == d.routineDayId }.coerceAtLeast(0)) }
        var phase by remember(d) { mutableStateOf(d.phase) }; var target by remember(d) { mutableStateOf(d.target) }
        Panel("Week ${d.week}, ${weekdays[d.weekday - 1]}", { editing = null }, listOfNotNull("Cancel" to { editing = null }, if (d.id > 0) "Rest Day" to { keep { track.deleteProgramDay(d) }; editing = null } else null, "Save" to {
            book.days.getOrNull(pick)?.let { r -> d.copy(routineDayId = r.id, phase = phase, target = target.trim()).let { n -> keep { if (n.id == 0L) track.addProgramDays(listOf(n)) else track.updateProgramDay(n) } } }; editing = null })) {
            Picker(book.days.map { day -> "${book.routines.firstOrNull { it.id == day.routineId }?.name ?: "Routine"}, ${day.name}" }, pick) { pick = it }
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

@Composable
private fun NewProgramPanel(book: Book, from: Routine?, close: () -> Unit, save: (Program, List<ProgramDay>) -> Unit) {
    var name by remember { mutableStateOf("") }; var weeks by remember { mutableStateOf("8") }; var every by remember { mutableIntStateOf(1) }
    val routines = book.routines.filter { book.daysOf(it).isNotEmpty() }
    var routine by remember { mutableIntStateOf(routines.indexOfFirst { it.id == from?.id }.coerceAtLeast(0)) }
    var on by remember { mutableStateOf(setOf(1, 3, 5)) }
    val n = weeks.trim().toIntOrNull()?.takeIf { it in 1..26 }
    val gaps = listOf(0, 4, 5, 6, 8)
    Panel("New Program", close, listOf("Cancel" to close, "Create" to if (n == null || on.isEmpty() || routines.isEmpty()) null else ({
        val r = routines[routine]; save(Program(name = name.trim().ifEmpty { r.name }, weeks = n), programDays(book.daysOf(r), on.toList(), n, gaps[every])); close()
    }))) {
        Entry(name, { name = it.take(60) }, "Name", placeholder = routines.getOrNull(routine)?.name)
        Picker(routines.map { it.name }, routine) { routine = it }
        Entry(weeks, { weeks = it }, "Weeks (1 to 26)", keyboard = KeyboardType.Number)
        Text("Training days", color = Muted, fontSize = 14.sp); Chips("Mon Tue Wed Thu Fri Sat Sun".split(" "), { it + 1 in on }) { i -> on = if (i + 1 in on) on - (i + 1) else on + (i + 1) }
        Text("Deload", color = Muted, fontSize = 14.sp); Picker(gaps.map { if (it == 0) "None" else "Every $it weeks" }, every) { every = it }
        Caption("The routine's days take turns on these weekdays. You can change every single day afterwards.")
    }
}
