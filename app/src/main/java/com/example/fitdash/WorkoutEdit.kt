package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Every set of an exercise is ticked off. Without any set there's nothing to have finished. */
fun exerciseDone(sets: List<SetEntry>) = sets.isNotEmpty() && sets.all { it.done }

/** How many of a day's exercises are done. */
data class WorkoutProgress(val done: Int, val total: Int) { val complete get() = total > 0 && done == total }

fun workoutProgress(day: List<Session>) = WorkoutProgress(day.count { exerciseDone(it.sets) }, day.size)

/**
 * The sets of `old` as sets of another exercise. They stay the same rows, so their number, their place in the day and their superset don't change.
 * With `keep`, what was logged counts for the new exercise. Without it the sets start over, with the numbers from `last`, the last time the new one was done.
 * Null when the day has the new exercise already, since every exercise has one place per day.
 */
fun replaced(day: List<SetEntry>, old: String, name: String, category: String, keep: Boolean, last: List<SetEntry> = emptyList()): List<SetEntry>? {
    if (day.any { it.exercise.equals(name, ignoreCase = true) }) return null
    return day.filter { it.exercise == old }.sortedBy { it.id }.mapIndexed { i, s ->
        // A role you chose is about this place in the workout. Any other is worked out again for the new exercise.
        val now = s.copy(exercise = name, category = category, rawName = null, roleFrom = if (s.roleFrom == RoleFrom.YOU) s.roleFrom else RoleFrom.AUTO)
        val before = last.getOrNull(i) ?: last.lastOrNull()
        if (keep) now else now.copy(weight = before?.weight ?: 0.0, reps = before?.reps ?: s.reps, notes = "", done = false, at = null)
    }.ifEmpty { null }
}

/** Fills in once every set is ticked off. Until then a thin ring shows how far along the exercise is. */
@Composable
fun DoneBadge(sets: List<SetEntry>) {
    val done = exerciseDone(sets)
    val share by animateFloatAsState(if (sets.isEmpty()) 0f else sets.count { it.done } / sets.size.toFloat(), label = "share")
    val fill by animateFloatAsState(if (done) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow), label = "fill")
    val color = Green
    val ring = Track
    Box(Modifier.size(24.dp).semantics { contentDescription = if (done) "Exercise complete" else "${sets.count { it.done }} of ${sets.size} sets done" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(22.dp)) {
            val w = 2.dp.toPx()
            val box = Size(size.width - w, size.height - w)
            drawCircle(ring, (size.width - w) / 2, style = Stroke(w))
            if (share > 0f) drawArc(color, -90f, 360f * share, false, Offset(w / 2, w / 2), box, style = Stroke(w, cap = StrokeCap.Round))
            if (fill > 0f) drawCircle(color, size.width / 2 * fill.coerceAtMost(1.12f))
        }
        if (fill > 0f) Box(Modifier.graphicsLayer { scaleX = fill; scaleY = fill }) { Icon24(Ico.Check, null, textOn(color), 16.dp) }
    }
}

/** Under the date: how many exercises are done, and a badge once all of them are. */
@Composable
fun WorkoutState(progress: WorkoutProgress) {
    if (progress.total == 0) return
    if (!progress.complete) {
        Text("${progress.done} / ${progress.total} exercises done", color = Muted, fontSize = 13.sp)
        return
    }
    val color = Green
    Row(Modifier.padding(top = 3.dp).clip(CircleShape).background(color.copy(alpha = 0.16f)).border(1.dp, color.copy(alpha = 0.45f), CircleShape).padding(start = 5.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(16.dp).background(color, CircleShape), contentAlignment = Alignment.Center) { Icon24(Ico.Check, null, textOn(color), 12.dp) }
        Text("Workout Complete", color = onTint(color), fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Takes the place of the title bar while exercises are selected. */
@Composable
fun SelectionBar(count: Int, all: Boolean, subtitle: String, exit: () -> Unit, delete: () -> Unit, selectAll: () -> Unit, replace: () -> Unit,
    /** Null when nothing can be linked. `linked` says that everything selected is one superset already, and `joining` that the others are being picked. */
    link: (() -> Unit)? = null, linked: Boolean = false, joining: Boolean = false, unlink: () -> Unit = {}) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).then(if (Look.now.glass) Modifier.chrome(Pill) else Modifier.clip(CardShape)).background(Accent.copy(alpha = 0.16f)).heightIn(min = 60.dp).padding(horizontal = if (Look.now.glass) 6.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconBtn(if (joining) Ico.Close else Ico.Check, if (joining) "Cancel superset" else "Done selecting", onTint(Accent), onClick = exit)
        Column(Modifier.weight(1f).padding(start = 2.dp)) {
            Text(if (joining) "Superset: $count" else "$count selected", color = Ink, fontSize = 19.sp, lineHeight = 24.sp, fontFamily = TitleFont, fontWeight = Heavy, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Muted, fontSize = 13.sp, maxLines = 1)
        }
        if (joining) { if (link != null && count > 1) IconBtn(Ico.Check, "Confirm superset", Accent, onClick = link); return@Row }
        if (linked) IconBtn(Ico.Link, "Unlink superset", Accent, onClick = unlink) else if (link != null) IconBtn(Ico.Link, "Add to superset", onClick = link)
        IconBtn(Ico.Trash, "Delete selected", onClick = delete)
        IconBtn(Ico.SelectAll, "Select all", if (all) Accent else Ink, onClick = selectAll)
        Box {
            IconBtn(Ico.More, "Selection options") { menu = true }
            Menu(menu, { menu = false }) {
                if (count == 1) MenuItem("Replace Exercise") { menu = false; replace() }
                MenuItem("Select All") { menu = false; selectAll() }
            }
        }
    }
}

/** An exercise as a single line while exercises are being selected and moved, so that more of them fit on the screen. */
@Composable
fun CompactExercise(s: Session, on: Boolean, held: Boolean, showRole: Boolean, handle: Modifier, toggle: () -> Unit) {
    // Solid while it's in the hand, so the rows it passes don't show through
    val ground = if (held) Modifier.shadow(12.dp, CardShape).background(Raised, CardShape) else Modifier.card()
    val mark = if (on) Modifier.background(Accent.copy(alpha = 0.2f), CardShape).border(1.5.dp, Accent, CardShape) else if (held) Modifier.border(1.dp, Faint, CardShape) else Modifier
    Row(Modifier.fillMaxWidth().then(ground).then(mark).clip(CardShape), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).selectable(on, role = Role.Checkbox, onClick = toggle).heightIn(min = 48.dp).padding(start = 13.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                if (on) Box(Modifier.size(20.dp).background(Accent, CircleShape), contentAlignment = Alignment.Center) { Icon24(Ico.Check, null, textOn(Accent), 14.dp) }
                else Box(Modifier.size(10.dp).background(groupColor(categoryOf(s.sets.first().category, s.name)), CircleShape))
            }
            Text(s.name, Modifier.weight(1f).padding(start = 12.dp, end = 8.dp), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (s.superset != 0) { SupersetBadge(s.superset); Spacer(Modifier.width(6.dp)) }
            if (showRole) Text(if (s.mixed) "Mixed" else s.role.label, color = onTint(if (s.mixed) Gold else if (s.role == SessionRole.PRIMARY) Pink else Teal), fontSize = 12.sp, maxLines = 1)
        }
        Box(handle.size(48.dp).semantics { contentDescription = "Drag to move ${s.name}" }, contentAlignment = Alignment.Center) { Icon24(Ico.Reorder, null, if (held) onTint(Accent) else Muted) }
    }
}

/** Picks one exercise to go in the place of another. It starts in the same muscle group, and going back leads to all of them. */
@Composable
fun ReplacePicker(dao: SetDao, old: Session, lifts: List<Lift>, saved: List<Exercise>, back: () -> Unit, pick: (Lift) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf<String?>(categoryOf(old.sets.first().category, old.name).takeIf { it in categories }) }
    var creating by remember { mutableStateOf(false) }
    fun up() { if (query.isNotEmpty()) query = "" else if (group != null) group = null else back() }
    BackHandler { up() }
    Page({ TopBar("Replace Exercise", { up() }, subtitle = old.name) { IconBtn(Ico.Plus, "Create exercise") { creating = true } } }) {
        ExerciseList(lifts.filter { it.name != old.name }, query, { query = it }, group, { group = it }, null, { lift ->
            scope.launch { dao.saveExercise((saved.firstOrNull { it.name == lift.name } ?: Exercise(lift.name, lift.category)).copy(favorite = !lift.favorite)) }
        }, { creating = true }, Modifier.weight(1f), pick)
    }
    if (creating) CreateExercisePanel(query.trim(), group ?: "Chest", { creating = false }) { typed, category ->
        creating = false
        val name = parseName(typed).name
        // An existing exercise is used instead of being created twice
        val known = lifts.firstOrNull { it.name.equals(name, ignoreCase = true) }
        scope.launch {
            if (known == null) dao.saveExercise(Exercise(name, category))
            pick(known ?: Lift(name, category, false))
        }
    }
}
