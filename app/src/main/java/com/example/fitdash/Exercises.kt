package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.launch

/** The color of a muscle group, down the left edge of whatever belongs to it. */
@Composable
fun Accented(category: String, modifier: Modifier = Modifier) = Box(modifier.width(4.dp).background(groupColor(category), RoundedCornerShape(2.dp)))

private const val FAVORITES = "Favorites"

/**
 * Every exercise, by muscle group, with search. It's the same page for adding to a workout, for filling a routine and for replacing an exercise. `chosen` turns on ticks for
 * picking several, and `foot` is what stays at the bottom. `start` is the group it opens with. The body map narrows the list down to a muscle, on top of the search and the group.
 */
@Composable
fun ExerciseBrowser(dao: SetDao, all: List<SetEntry>, lifts: List<Lift>, saved: List<Exercise>, title: String, about: String?, back: () -> Unit, start: String? = null, chosen: List<String>? = null, foot: (@Composable () -> Unit)? = null, pick: (Lift) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf(start) }
    var creating by remember { mutableStateOf(false) }
    var body by rememberSaveable { mutableStateOf(false) }
    // Two muscles can share a plate on the body, so it can be about both
    var plate by rememberSaveable { mutableStateOf(emptyList<Muscle>()) }
    val muscle = plate.firstOrNull()
    var options by remember { mutableStateOf<Lift?>(null) }; var details by remember { mutableStateOf<Lift?>(null) }; var mapping by remember { mutableStateOf<Lift?>(null) }; var deleting by remember { mutableStateOf<Lift?>(null) }
    BackHandler { if (query.isNotEmpty()) query = "" else if (muscle != null) plate = emptyList() else back() }
    // The best set of the last day of each one
    val last = remember(all) { all.filter { it.counts }.groupBy { it.exercise }.mapValues { (_, l) -> l.maxWith(compareBy({ it.date }, { it.weight }, { it.reps })) } }
    val groups = remember(lifts) { (if (lifts.any { it.favorite }) listOf(FAVORITES) else emptyList()) + categories + lifts.map { it.category }.distinct().filter { it !in categories }.sorted() }
    val shown: List<Pair<String, List<Lift>>> = remember(lifts, query, group, last, plate, OwnMuscles.all) { when {
        // What it's mainly for comes first, then what it helps with
        plate.isNotEmpty() -> lifts.filter { (group == null || (if (group == FAVORITES) it.favorite else it.category == group)) && (query.isBlank() || search(listOf(it), query).isNotEmpty()) }.let { l ->
            fun often(x: List<Lift>) = x.sortedByDescending { last[it.name]?.date.orEmpty() }
            val (main, other) = l.partition { x -> musclesOf(x.name, x.category).primary.any { it in plate } }
            listOf("Mainly ${plate.label}" to often(main), "${plate.label} ${if (plate.size > 1 || plate.label.endsWith("s")) "help" else "helps"}" to often(other.filter { x -> musclesOf(x.name, x.category).secondary.any { it in plate } })) }
        query.isNotBlank() -> listOf("" to search(lifts, query))
        group == FAVORITES -> listOf("" to lifts.filter { it.favorite })
        group != null -> listOf("" to lifts.filter { it.category == group })
        else -> listOf("Recent" to last.values.sortedByDescending { it.date }.mapNotNull { s -> lifts.firstOrNull { it.name == s.exercise } }.take(6)) + groups.filter { it != FAVORITES }.map { g -> g to lifts.filter { it.category == g } }
    }.filter { it.second.isNotEmpty() } }
    Page({
        TopBar(title, back, subtitle = about) { IconBtn(Ico.Plus, "Create exercise") { creating = true } }
        SearchBar(query, "Search exercises", Modifier.padding(bottom = 10.dp)) { query = it }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MuscleChip(plate.label.ifEmpty { "By Muscle" }, body || plate.isNotEmpty(), Ico.Person, if (body) "Hide the body map" else "Show the body map") { body = !body }
            if (plate.isNotEmpty()) MuscleChip("All Muscles", false, Ico.Close, "Show every muscle") { plate = emptyList() }
            (listOf<String?>(null) + groups).forEach { g -> GroupChip(g, g == group && (query.isBlank() || muscle != null)) { if (muscle == null) query = ""; group = g } }
        }
    }) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(top = pagePad.top, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (body) item(key = "body") { Group {
                Caption(if (muscle == null) "Tap a muscle to see what trains it." else "${plate.label}. Tap it again to see everything.")
                BothSides(plate.associateWith { fillOf(Accent) }, muscle, 270.dp, { "Exercises for ${it.label}" }) { plate = if (it == plate) emptyList() else it }
            } }
            if (shown.isEmpty() && muscle != null) item { Empty(Ico.Dumbbell, "Nothing for ${plate.label} here", "No exercise in this list trains it. Take off the group or the search, or create your own.", "Show Every Group") { group = null; query = "" } }
            else if (shown.isEmpty()) item { Empty(Ico.Dumbbell, if (query.isBlank()) "Nothing here yet" else "No exercise called \"${query.trim()}\"", "Create your own, and it's there from now on.", if (query.isBlank()) "Create an Exercise" else "Create \"${query.trim()}\"") { creating = true } }
            items(shown, key = { it.first }) { (name, list) -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (name.isNotEmpty()) GroupTitle(name)
                Column(Modifier.fillMaxWidth().card()) { list.forEachIndexed { i, lift ->
                    if (i > 0) Rule()
                    ExerciseRow(lift, last[lift.name], chosen?.let { lift.name in it }, { options = lift }) { pick(lift) }
                } }
            } }
        }
        foot?.invoke()
    }
    if (creating) CreateExercisePanel(query.trim(), group ?: "Chest", { creating = false }) { typed, category ->
        creating = false
        // The role belongs to the workout, so it isn't kept in the name
        val name = parseName(typed).name
        // An existing exercise is used instead of being created twice
        val known = lifts.firstOrNull { it.name.equals(name, ignoreCase = true) }
        query = ""
        scope.launch { if (known == null) dao.createExercise(Exercise(name, category)); pick(known ?: Lift(name, category, false)) }
    }
    options?.let { l -> Panel(l.name, { options = null }, sheet = true) {
        ActionRow(if (l.favorite) Ico.StarOutline else Ico.Star, if (l.favorite) "Remove from favorites" else "Add to favorites") { options = null; keep { dao.saveExercise((saved.firstOrNull { it.name == l.name } ?: Exercise(l.name, l.category)).copy(favorite = !l.favorite)) } }
        ActionRow(Ico.Person, "Muscles worked") { options = null; mapping = l }
        ActionRow(Ico.Info, "Exercise details") { options = null; details = l }
        ActionRow(Ico.Trash, "Delete exercise", Red) { options = null; deleting = l }
    } }
    mapping?.let { l -> MusclesPanel(dao, l.name, l.category) { mapping = null } }
    details?.let { l -> InfoPanel(dao, all, saved.firstOrNull { it.name == l.name } ?: Exercise(l.name, l.category), { details = null }) }
    deleting?.let { l -> DeleteExercisePanel(dao, all, l.name, l.category, { deleting = null }) }
}

@Composable
private fun GroupChip(group: String?, on: Boolean, tap: () -> Unit) = Row(Modifier.clip(ButtonShape).background(if (on) Pick else FieldBg).border(1.dp, if (on) Pick else Line, ButtonShape).semantics { selected = on }.clickable(role = Role.Tab, onClick = tap).heightIn(min = 40.dp).padding(horizontal = 13.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    if (group == FAVORITES) Icon24(Ico.Star, null, if (on) textOn(Pick) else Gold, 14.dp) else if (group != null) Box(Modifier.size(8.dp).background(groupColor(group), CircleShape))
    Text(group ?: "All", color = if (on) textOn(Pick) else Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}

/** Opens the body map, and shows the muscle that's chosen on it. */
@Composable
private fun MuscleChip(label: String, on: Boolean, icon: Ico, does: String, tap: () -> Unit) = Row(Modifier.clip(ButtonShape).background(if (on) Pick else FieldBg).border(1.dp, if (on) Pick else Line, ButtonShape).semantics { selected = on }
    .clickable(role = Role.Button, onClickLabel = does, onClick = tap).heightIn(min = 40.dp).padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    val ink = if (on) textOn(Pick) else Ink
    Icon24(icon, null, ink, if (icon == Ico.Close) 12.dp else 15.dp)
    Text(label, color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}

@Composable
private fun ExerciseRow(lift: Lift, last: SetEntry?, ticked: Boolean?, options: () -> Unit, pick: () -> Unit) = Row(Modifier.fillMaxWidth().then(if (ticked == true) Modifier.background(Accent.copy(alpha = 0.12f)) else Modifier).combinedClickable(onLongClickLabel = "Options for ${lift.name}", onLongClick = options, onClick = pick).heightIn(min = 58.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    if (ticked != null) Tick(ticked, Modifier.padding(end = 12.dp)) else Accented(lift.category, Modifier.height(30.dp))
    Column(Modifier.weight(1f).padding(start = if (ticked == null) 12.dp else 0.dp, top = 9.dp, bottom = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(lift.name, Modifier.weight(1f, fill = false), color = Ink, fontSize = 16.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (lift.favorite) Icon24(Ico.Star, "Favorite", Gold, 14.dp)
        }
        val works = musclesOf(lift.name, lift.category).primary.joinToString { it.label.lowercase() }.replaceFirstChar { it.uppercase() }
        Text(listOfNotNull(works.ifEmpty { lift.category }, last?.let { "${dayTitle(LocalDate.parse(it.date))}: ${if (it.weight > 0) "${fmt(it.weight)} × " else ""}${it.reps}" }).joinToString(" • "), color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    IconBtn(Ico.More, "Options for ${lift.name}", Muted, onClick = options)
}

/** Deleting is never the end of your log unless you say so: the sets stay by default, and either way it can be undone. */
@Composable
fun DeleteExercisePanel(dao: SetDao, all: List<SetEntry>, name: String, category: String, close: () -> Unit, gone: () -> Unit = {}) {
    val mine = remember(all, name) { all.filter { it.exercise.equals(name, ignoreCase = true) } }
    var sets by remember { mutableStateOf(false) }
    Panel("Delete $name?", close, listOf("Cancel" to close, "Delete" to {
        close()
        keep { val old = dao.deleteExercise(name, category, sets); Undo.offer(if (old.sets.isEmpty()) "$name deleted" else "$name and ${plural(old.sets.size, "set")} deleted") { dao.restoreExercise(old) } }
        gone()
    })) {
        Text("It leaves your exercise list and every routine it's in.", color = Ink, fontSize = 16.sp, lineHeight = 22.sp)
        if (mine.isNotEmpty()) {
            Text("What about the ${plural(mine.size, "set")} you logged?", color = Muted, fontSize = 15.sp)
            Choice("Keep my sets", "Your history, records and strength level stay as they are.", !sets) { sets = false }
            Choice("Delete the sets too", "${plural(mine.size, "set")} from ${plural(mine.map { it.date }.distinct().size, "workout")} go as well.", sets) { sets = true }
        }
        Caption("You can undo this right after. Exercises you deleted can also be brought back under Workout Defaults in Settings.")
    }
}

/** One of a few answers, with what it leads to. */
@Composable
fun Choice(title: String, detail: String, on: Boolean, pick: () -> Unit) = Row(Modifier.fillMaxWidth().clip(SmallShape).background(if (on) Accent.copy(alpha = 0.14f) else Color.Transparent).border(1.dp, if (on) Accent else Line, SmallShape).selectable(on, role = Role.RadioButton, onClick = pick).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) { Text(title, color = Ink, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium); if (detail.isNotEmpty()) Text(detail, color = Muted, fontSize = 13.sp, lineHeight = 18.sp) }
    if (on) Icon24(Ico.Check, null, Accent, 20.dp)
}
