package com.example.fitdash

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import java.time.LocalDate

/** What the running program has on a date. */
class PlannedWorkout(val program: Program, val day: ProgramDay, val date: LocalDate) {
    val done get() = day.done != null
    val title get() = "Week ${day.week} of ${program.weeks}" + if (day.phase.isEmpty()) "" else ", ${day.phase.lowercase()}"
}

/** Every workout of the running program by its date. */
fun plannedWorkouts(programs: List<Program>, days: List<ProgramDay>): Map<LocalDate, PlannedWorkout> {
    val p = programs.firstOrNull { it.active } ?: return emptyMap()
    val start = p.start?.let { LocalDate.parse(it) } ?: return emptyMap()
    return days.filter { it.programId == p.id }.map { PlannedWorkout(p, it, programDate(start, it)) }.associateBy { it.date }
}

/** The name of a routine's day, such as "Upper Lower, Upper 1". */
fun Book.nameOf(d: ProgramDay): String = days.firstOrNull { it.id == d.routineDayId }?.let { day -> listOfNotNull(routines.firstOrNull { it.id == day.routineId }?.name, day.name).joinToString(", ") } ?: "Deleted routine day"

/** Its exercises go into the day's workout unticked, as when a routine is started from the log. */
suspend fun startPlanned(c: Context, dao: SetDao, book: Book, d: ProgramDay, sets: List<SetEntry>, movements: Movements, date: LocalDate = LocalDate.now()) {
    val routine = book.days.firstOrNull { it.id == d.routineDayId } ?: return
    dao.insert(setsForPhase(planSets(book.plansOf(routine), sets, "$date", movements), d.phase)); database(c).track().updateProgramDay(d.copy(done = "$date"))
}

/** The running program next to the routines it's made of, for the log, the calendar and the dashboard. */
@Composable
fun rememberPlanned(): Map<LocalDate, PlannedWorkout> {
    val track = rememberTrack()
    val programs by remember { track.programs() }.collectAsState(emptyList())
    val days by remember { track.programDays() }.collectAsState(emptyList())
    return remember(programs, days) { plannedWorkouts(programs, days) }
}
