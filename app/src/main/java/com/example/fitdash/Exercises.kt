package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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

/** A full dot for primary and a ring for secondary, so it doesn't take color to tell them apart. */
@Composable
fun RoleDot(role: SessionRole, mixed: Boolean = false) {
    val color = if (mixed) Gold else if (role == SessionRole.PRIMARY) Pink else Teal
    val said = if (mixed) "Primary and secondary sets" else role.label
    Box(Modifier.size(9.dp).then(if (role == SessionRole.PRIMARY || mixed) Modifier.background(color, CircleShape) else Modifier.border(2.dp, color, CircleShape)).semantics { contentDescription = said })
}

private const val FAVORITES = "Favorites"

/**
 * Every exercise, by muscle group, with search. It's the same page for adding to a workout, for filling a routine and for replacing an exercise. `chosen` turns on ticks for
 * picking several, and `foot` is what stays at the bottom. `start` is the group it opens with.
 */
@Composable
fun ExerciseBrowser(dao: SetDao, all: List<SetEntry>, lifts: List<Lift>, saved: List<Exercise>, title: String, about: String?, back: () -> Unit, start: String? = null, chosen: List<String>? = null, foot: (@Composable () -> Unit)? = null, pick: (Lift) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf(start) }
    var creating by remember { mutableStateOf(false) }
    BackHandler { if (query.isNotEmpty()) query = "" else back() }
    // The best set of the last day of each one
    val last = remember(all) { all.filter { it.done && it.reps > 0 }.groupBy { it.exercise }.mapValues { (_, l) -> l.maxWith(compareBy({ it.date }, { it.weight }, { it.reps })) } }
    val groups = remember(lifts) { (if (lifts.any { it.favorite }) listOf(FAVORITES) else emptyList()) + categories + lifts.map { it.category }.distinct().filter { it !in categories }.sorted() }
    val shown: List<Pair<String, List<Lift>>> = remember(lifts, query, group, last) { when {
        query.isNotBlank() -> listOf("" to search(lifts, query))
        group == FAVORITES -> listOf("" to lifts.filter { it.favorite })
        group != null -> listOf("" to lifts.filter { it.category == group })
        else -> listOf("Recent" to last.values.sortedByDescending { it.date }.mapNotNull { s -> lifts.firstOrNull { it.name == s.exercise } }.take(6)) + groups.filter { it != FAVORITES }.map { g -> g to lifts.filter { it.category == g } }
    }.filter { it.second.isNotEmpty() } }
    Page({
        TopBar(title, back, subtitle = about) { IconBtn(Ico.Plus, "Create exercise") { creating = true } }
        SearchBar(query, "Search exercises", Modifier.padding(bottom = 10.dp)) { query = it }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf<String?>(null) + groups).forEach { g -> GroupChip(g, g == group && query.isBlank()) { query = ""; group = g } }
        }
    }) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(top = pagePad.top, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (shown.isEmpty()) item { Empty(Ico.Dumbbell, if (query.isBlank()) "Nothing here yet" else "No exercise called \"${query.trim()}\"", "Create your own, and it's there from now on.", if (query.isBlank()) "Create an Exercise" else "Create \"${query.trim()}\"") { creating = true } }
            items(shown, key = { it.first }) { (name, list) -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (name.isNotEmpty()) GroupTitle(name)
                Column(Modifier.fillMaxWidth().card()) { list.forEachIndexed { i, lift ->
                    if (i > 0) Rule()
                    ExerciseRow(lift, last[lift.name], chosen?.let { lift.name in it }, { scope.launch { dao.saveExercise((saved.firstOrNull { it.name == lift.name } ?: Exercise(lift.name, lift.category)).copy(favorite = !lift.favorite)) } }) { pick(lift) }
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
        scope.launch { if (known == null) dao.saveExercise(Exercise(name, category)); pick(known ?: Lift(name, category, false)) }
    }
}

@Composable
private fun GroupChip(group: String?, on: Boolean, tap: () -> Unit) = Row(Modifier.clip(ButtonShape).background(if (on) Pick else FieldBg).border(1.dp, if (on) Pick else Line, ButtonShape).semantics { selected = on }.clickable(role = Role.Tab, onClick = tap).heightIn(min = 40.dp).padding(horizontal = 13.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    if (group == FAVORITES) Icon24(Ico.Star, null, if (on) textOn(Pick) else Gold, 14.dp) else if (group != null) Box(Modifier.size(8.dp).background(groupColor(group), CircleShape))
    Text(group ?: "All", color = if (on) textOn(Pick) else Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}

@Composable
private fun ExerciseRow(lift: Lift, last: SetEntry?, ticked: Boolean?, favorite: () -> Unit, pick: () -> Unit) = Row(Modifier.fillMaxWidth().then(if (ticked == true) Modifier.background(Accent.copy(alpha = 0.12f)) else Modifier).clickable(onClick = pick).heightIn(min = 58.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    if (ticked != null) Tick(ticked, Modifier.padding(end = 12.dp)) else Accented(lift.category, Modifier.height(30.dp))
    Column(Modifier.weight(1f).padding(start = if (ticked == null) 12.dp else 0.dp, top = 9.dp, bottom = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(lift.name, color = Ink, fontSize = 16.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val works = musclesOf(lift.name, lift.category).primary.joinToString { it.label.lowercase() }.replaceFirstChar { it.uppercase() }
        Text(listOfNotNull(works.ifEmpty { lift.category }, last?.let { "${dayTitle(LocalDate.parse(it.date))}: ${if (it.weight > 0) "${fmt(it.weight)} × " else ""}${it.reps}" }).joinToString(" • "), color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    IconBtn(if (lift.favorite) Ico.Star else Ico.StarOutline, if (lift.favorite) "Remove from favorites" else "Add to favorites", if (lift.favorite) Gold else Faint, onClick = favorite)
}
