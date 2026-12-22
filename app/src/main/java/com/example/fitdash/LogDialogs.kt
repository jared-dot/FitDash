package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** Month view with workout days filled in. */
@Composable
fun CalendarDialog(workoutDays: Set<String>, selected: LocalDate, close: () -> Unit, pick: (LocalDate) -> Unit) {
    var month by remember { mutableStateOf(YearMonth.from(selected)) }
    val today = LocalDate.now()
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(onClick = { pick(today) }) { Text("Today") } },
        dismissButton = { TextButton(onClick = close) { Text("Close") } },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Ico.Left, "Previous month") { month = month.minusMonths(1) }
                Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), Modifier.weight(1f), fontSize = 18.sp, textAlign = TextAlign.Center)
                IconBtn(Ico.Right, "Next month") { month = month.plusMonths(1) }
            }
        },
        text = {
            Column {
                Row { "SMTWTFS".forEach { Text("$it", Modifier.weight(1f), color = Muted, textAlign = TextAlign.Center) } }
                val blanks = month.atDay(1).dayOfWeek.value % 7
                val cells = List<Int?>(blanks) { null } + (1..month.lengthOfMonth()).toList()
                cells.chunked(7).forEach { week ->
                    Row {
                        for (i in 0 until 7) {
                            val n = week.getOrNull(i)
                            if (n == null) Box(Modifier.weight(1f)) else {
                                val day = month.atDay(n)
                                val worked = day.toString() in workoutDays
                                val ring = if (day == selected) Color.White else if (day == today) Muted else Color.Transparent
                                Box(Modifier.weight(1f).aspectRatio(1f).padding(3.dp).clip(CircleShape)
                                    .background(if (worked) Pink else Color.Transparent).border(2.dp, ring, CircleShape)
                                    .clickable(onClickLabel = if (worked) "Open workout" else "Open day") { pick(day) },
                                    contentAlignment = Alignment.Center) {
                                    Text("$n", color = if (worked) Bg else Color.White, fontSize = 14.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    )
}

/** Starts on the most recent earlier workout. Arrows step through older ones, and exercises can be unticked. */
@Composable
fun CopyDialog(earlier: Map<String, List<SetEntry>>, close: () -> Unit, copy: (List<SetEntry>) -> Unit) {
    val dates = remember { earlier.keys.sortedDescending() }
    var index by remember { mutableIntStateOf(0) }
    val day = dates.getOrNull(index)?.let { earlier[it] }.orEmpty()
    var skipped by remember(index) { mutableStateOf(emptySet<String>()) }
    val chosen = day.filter { it.exercise !in skipped }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Copy previous workout") },
        confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = { copy(chosen) }) { Text("Copy ${chosen.size} sets") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        text = {
            if (dates.isEmpty()) Text("No earlier workouts yet.")
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Ico.Left, "Older workout", if (index < dates.lastIndex) Color.White else Track) { if (index < dates.lastIndex) index++ }
                    Text(dayTitle(LocalDate.parse(dates[index])), Modifier.weight(1f), textAlign = TextAlign.Center)
                    IconBtn(Ico.Right, "Newer workout", if (index > 0) Color.White else Track) { if (index > 0) index-- }
                }
                day.groupBy { it.exercise }.forEach { (name, sets) ->
                    val on = name !in skipped
                    Row(Modifier.fillMaxWidth().clickable { skipped = if (on) skipped + name else skipped - name },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = on, onCheckedChange = { skipped = if (on) skipped + name else skipped - name })
                        Column {
                            Text(name, color = Color.White)
                            Text(sets.joinToString { "${fmt(it.weight)} × ${it.reps}" }, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    )
}

@Composable
fun RoutinesDialog(all: List<RoutineSet>, close: () -> Unit, delete: (String) -> Unit, load: (List<RoutineSet>) -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Routines") },
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
        text = {
            if (all.isEmpty()) Text("No routines yet. Log a workout, then choose Save day as routine from the menu.")
            else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                all.groupBy { it.routine }.forEach { (name, sets) ->
                    Column {
                        Text(name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text(sets.groupBy { it.exercise }.entries.joinToString { "${it.key} (${it.value.size})" }, fontSize = 13.sp)
                        Row {
                            TextButton(onClick = { load(sets) }) { Text("Log all") }
                            TextButton(onClick = { delete(name) }) { Text("Delete", color = Muted) }
                        }
                    }
                }
            }
        }
    )
}

@Composable
fun NameDialog(title: String, label: String, close: () -> Unit, initial: String = "", allowBlank: Boolean = false, save: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }) },
        confirmButton = { TextButton(enabled = allowBlank || text.isNotBlank(), onClick = { save(text.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } }
    )
}

/** Categories first, then exercises, with search across everything. */
@Composable
fun ExercisePicker(dao: SetDao, lifts: List<Lift>, back: () -> Unit, pick: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    val categories = (if (lifts.any { it.favorite }) listOf("Favorites") else emptyList()) + groups +
        (if (lifts.any { it.group == "Other" }) listOf("Other") else emptyList())
    val shown = when {
        query.isNotBlank() -> search(lifts, query)
        group == "Favorites" -> lifts.filter { it.favorite }
        else -> lifts.filter { it.group == group }
    }
    val browsing = query.isBlank() && group == null

    fun up() { if (browsing) back() else { query = ""; group = null } }
    BackHandler { up() }

    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().imePadding().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ico.Left, "Back") { up() }
            Text(if (query.isBlank()) group ?: "All exercises" else "Search", Modifier.weight(1f), color = Color.White,
                fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            IconBtn(Ico.Plus, "Create exercise") { creating = true }
        }
        OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
            label = { Text("Search exercises") }, singleLine = true)
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f)) {
            if (browsing) items(categories) { name ->
                Row(Modifier.fillMaxWidth().clickable { group = name }.padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 4.dp, height = 22.dp).background(groupColor(name)))
                    Text(name, Modifier.weight(1f).padding(start = 12.dp), color = Color.White, fontSize = 17.sp)
                    Icon24(Ico.Right, "Open", Muted)
                }
            } else items(shown) { lift ->
                Row(Modifier.fillMaxWidth().clickable { pick(lift.name) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                        Text(lift.name, color = Color.White, fontSize = 16.sp)
                        if (query.isNotBlank()) Text(lift.group, color = Muted, fontSize = 13.sp)
                    }
                    IconBtn(if (lift.favorite) Ico.Star else Ico.StarOutline,
                        if (lift.favorite) "Remove from favorites" else "Add to favorites", if (lift.favorite) Gold else Muted) {
                        scope.launch { dao.saveExercise(Exercise(lift.name, lift.category, !lift.favorite)) }
                    }
                }
            }
            if (!browsing && shown.isEmpty()) item {
                TextButton(onClick = { creating = true }) {
                    Text(if (query.isBlank()) "No exercises here yet. Create one" else "Nothing found. Create \"$query\"")
                }
            }
        }
    }
    if (creating) CreateExercise(query.trim(), group?.takeIf { it in groups } ?: "Chest", { creating = false }) { name, category ->
        creating = false
        // An existing exercise is opened instead of being created twice
        val known = lifts.firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (known != null) pick(known.name) else scope.launch { dao.saveExercise(Exercise(name, category)); pick(name) }
    }
}

@Composable
private fun CreateExercise(initial: String, startGroup: String, close: () -> Unit, save: (String, String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    var group by remember { mutableStateOf(startGroup) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Create exercise") },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                groups.chunked(2).forEach { pair ->
                    Row {
                        pair.forEach { g ->
                            Row(Modifier.weight(1f).clickable { group = g }, verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = g == group, onClick = { group = g })
                                Text(g)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { save(name.trim(), group) }) { Text("Create") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } }
    )
}
