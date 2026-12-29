package com.example.fitdash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

/* The day's workout as a whole, at the top of the log: what it is, how far along, and the muscles it's for. */

/** Sets for each muscle that a day has, whether they're done or still to do. */
fun dayMuscles(day: List<SetEntry>, doneOnly: Boolean = false, half: Double = 0.5): Map<Muscle, Double> {
    val out = HashMap<Muscle, Double>()
    day.filter { !it.warmup && (it.done || !doneOnly) }.groupBy { it.exercise }.forEach { (name, l) ->
        musclesOf(name, l.first().category).let { w -> w.primary.forEach { out.merge(it, l.size.toDouble(), Double::plus) }; w.secondary.forEach { out.merge(it, l.size * half, Double::plus) } }
    }
    return out
}

/** A name for a workout that isn't from a routine, by the muscle groups with the most sets: "Chest and Triceps". */
fun groupName(day: List<SetEntry>): String {
    val groups = day.filter { !it.warmup }.groupBy { categoryOf(it.category, it.exercise) }.toList().sortedByDescending { it.second.size }.map { it.first }.filter { it in categories }
    return when (groups.size) { 0 -> "Workout"; 1 -> groups[0]; 2 -> "${groups[0]} and ${groups[1]}"; else -> "${groups[0]}, ${groups[1]} and More" }
}

/** "115 × 10, 9, 10", or each weight by itself when they differ. */
fun setsText(sets: List<SetEntry>): String {
    val runs = mutableListOf<Pair<Double, MutableList<Int>>>()
    sets.forEach { s -> if (runs.lastOrNull()?.first == s.weight) runs.last().second.add(s.reps) else runs.add(s.weight to mutableListOf(s.reps)) }
    return runs.joinToString(", ") { (w, r) -> (if (w > 0) "${fmt(w)} × " else "") + r.joinToString(", ") }
}

/** What an exercise did last time, and what would be one step up from there. */
data class StepUp(val last: String, val target: String)

/**
 * `low` and `high` are the range of reps you work in, and `step` is how much the weight goes up. Null for an exercise without a past. The target goes up to the top of
 * the range, because that's when the next weight comes: "115 × 10–12".
 */
fun stepUp(last: List<SetEntry>, low: Int, high: Int, step: Double): StepUp? {
    val work = last.filter { working(it) }.ifEmpty { return null }
    val next = nextTarget(last, low, high, step) ?: return null
    val reps = if (next.reps < high) "${next.reps}–$high" else "${next.reps}"
    return StepUp(setsText(work), (if (next.weight > 0) "${fmt(next.weight)} × " else "") + reps)
}

/** The day at a glance. A tap shows the muscles and the numbers behind it. */
@Composable
fun SessionCard(name: String, sessions: List<Session>, open: () -> Unit) {
    val sets = sessions.flatMap { it.sets }
    val progress = workoutProgress(sessions)
    val muscles = remember(sets, OwnMuscles.all) { dayMuscles(sets) }
    Row(Modifier.fillMaxWidth().card().clickable(role = Role.Button, onClickLabel = "Muscles and volume", onClick = open).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name, color = Ink, fontSize = 20.sp, lineHeight = 26.sp, fontFamily = TitleFont, fontWeight = Heavy, maxLines = 2, overflow = TextOverflow.Ellipsis)
            WorkoutState(progress)
            Bar(sets.count { it.done } / sets.size.coerceAtLeast(1).toFloat(), if (progress.complete) Green else Pink, Modifier.padding(top = 5.dp).fillMaxWidth().height(6.dp))
        }
        MiniBody(workColors(muscles), 76.dp)
    }
}

/** What the day does for each muscle, and how much weight it moves. */
@Composable
fun SessionPanel(name: String, date: LocalDate, sessions: List<Session>, close: () -> Unit) {
    val sets = sessions.flatMap { it.sets }.filter { !it.warmup }
    val done = sets.filter { it.done }
    val muscles = remember(sets, OwnMuscles.all) { dayMuscles(sets) }; val now = remember(sets, OwnMuscles.all) { dayMuscles(sets, doneOnly = true) }
    val open = done.size < sets.size
    Panel(name, close, sheet = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Caption(dayTitle(date))
                Column { Text("Total sets", color = Muted, fontSize = 13.sp); Text(if (open) "${done.size} of ${sets.size}" else "${sets.size}", color = Ink, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold) }
                Column { Text(if (open) "Projected volume" else "Volume", color = Muted, fontSize = 13.sp); Text("%,.0f lbs".format(sets.sumOf { it.weight * it.reps }), color = Ink, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
                    if (open) Caption("%,.0f lbs so far".format(done.sumOf { it.weight * it.reps })) }
            }
            MiniBody(workColors(muscles), 150.dp)
        }
        Rule()
        CardHead(if (date == LocalDate.now()) "Muscles Hit Today" else "Muscles Hit", Pink)
        val most = muscles.values.maxOrNull() ?: 1.0
        muscles.toList().sortedByDescending { it.second }.forEach { (m, n) ->
            val so = now[m] ?: 0.0
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Fact(m.label, (if (so < n) "${fmt(tenth(so))} of ${fmt(tenth(n))}" else fmt(tenth(n))) + if (n == 1.0) " set" else " sets", Ink)
                Bar((so / most).toFloat(), Pink, Modifier.fillMaxWidth().height(5.dp))
            }
        }
        Caption("A set counts as half for a muscle that only helps. Warm-ups don't count.")
    }
}

/** The line under an exercise's name. The end of it is what you need for the next set, so when it gets tight, the past is cut short and not the target. */
@Composable
fun StepUpLine(i: StepUp) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text("Last: ${i.last}", Modifier.weight(1f, fill = false), color = Muted, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text("  →  Target: ${i.target}", color = Teal, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}
