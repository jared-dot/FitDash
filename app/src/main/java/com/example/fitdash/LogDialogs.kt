package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** Month view with workout days filled in. */
@Composable
fun CalendarPanel(workoutDays: Set<String>, selected: LocalDate, close: () -> Unit, planned: Set<String> = emptySet(), pick: (LocalDate) -> Unit) {
    var month by remember { mutableStateOf(YearMonth.from(selected)) }
    val today = LocalDate.now()
    Panel("Calendar", close, listOf("Close" to close, "Today" to { pick(today) })) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ico.Left, "Previous month") { month = month.minusMonths(1) }
            Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), Modifier.weight(1f), color = Ink, fontSize = 17.sp,
                fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
            IconBtn(Ico.Right, "Next month") { month = month.plusMonths(1) }
        }
        Column {
            Row { "SMTWTFS".forEach { Text("$it", Modifier.weight(1f), color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center) } }
            val blanks = month.atDay(1).dayOfWeek.value % 7
            val cells = List<Int?>(blanks) { null } + (1..month.lengthOfMonth()).toList()
            cells.chunked(7).forEach { week ->
                Row {
                    for (i in 0 until 7) {
                        val n = week.getOrNull(i)
                        if (n == null) Spacer(Modifier.weight(1f)) else {
                            val day = month.atDay(n)
                            val worked = day.toString() in workoutDays
                            val due = !worked && "$day" in planned
                            val ring = if (day == selected) Ink else if (due) Gold else if (day == today) Muted else Color.Transparent
                            Box(Modifier.weight(1f).aspectRatio(1f).padding(3.dp).clip(CircleShape)
                                .background(if (worked) Pink else Color.Transparent).border(2.dp, ring, CircleShape)
                                .clickable(onClickLabel = if (worked) "Open workout" else if (due) "Open planned day" else "Open day") { pick(day) },
                                contentAlignment = Alignment.Center) {
                                Text("$n", color = if (worked) textOn(Pink) else if (due) Gold else Ink, fontSize = 15.sp, fontWeight = if (worked || due) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
        }
        if (planned.isNotEmpty()) Text("Days in gold are planned in your program.", color = Muted, fontSize = 13.sp)
    }
}

/** Starts on the most recent earlier workout. Arrows step through older ones, and exercises can be unticked. */
@Composable
fun CopyPanel(earlier: Map<String, List<SetEntry>>, close: () -> Unit, copy: (List<SetEntry>) -> Unit) {
    val dates = remember { earlier.keys.sortedDescending() }
    var index by remember { mutableIntStateOf(0) }
    val day = dates.getOrNull(index)?.let { earlier[it] }.orEmpty()
    var skipped by remember(index) { mutableStateOf(emptySet<String>()) }
    val chosen = day.filter { it.exercise !in skipped }
    Panel("Copy previous workout", close, listOf("Cancel" to close,
        "Copy ${chosen.size} sets" to if (chosen.isEmpty()) null else ({ copy(chosen) }))) {
        if (dates.isEmpty()) Text("No earlier workouts yet.", color = Muted)
        else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Ico.Left, "Older workout", if (index < dates.lastIndex) Ink else Track) { if (index < dates.lastIndex) index++ }
                Text(dayTitle(LocalDate.parse(dates[index])), Modifier.weight(1f), color = Ink, textAlign = TextAlign.Center)
                IconBtn(Ico.Right, "Newer workout", if (index > 0) Ink else Track) { if (index > 0) index-- }
            }
            day.groupBy { it.exercise }.forEach { (name, sets) ->
                CheckRow(name, name !in skipped, sets.joinToString { "${fmt(it.weight)} × ${it.reps}" }) { on ->
                    skipped = if (on) skipped - name else skipped + name
                }
            }
        }
    }
}

@Composable
fun NamePanel(title: String, label: String, initial: String = "", allowBlank: Boolean = false, close: () -> Unit, save: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    Panel(title, close, listOf("Cancel" to close, "Save" to if (allowBlank || text.isNotBlank()) ({ save(text.trim()) }) else null)) {
        Entry(text, { text = it }, label)
    }
}

@Composable
fun ConfirmPanel(title: String, text: String, action: String, close: () -> Unit, confirm: () -> Unit) =
    Panel(title, close, listOf("Cancel" to close, action to { close(); confirm() })) { Text(text, color = Muted, fontSize = 16.sp) }

/** Categories first, then exercises, with search across everything. `chosen` turns on ticks for picking several. */
@Composable
fun ExerciseList(lifts: List<Lift>, query: String, type: (String) -> Unit, group: String?, openGroup: (String) -> Unit,
    chosen: List<String>?, favorite: (Lift) -> Unit, create: () -> Unit, modifier: Modifier = Modifier, pick: (Lift) -> Unit) {
    val extra = lifts.map { it.category }.distinct().filter { it !in categories }.sorted()
    val names = (if (lifts.any { it.favorite }) listOf("Favorites") else emptyList()) + categories + extra
    val browsing = query.isBlank() && group == null
    val shown = when {
        query.isNotBlank() -> search(lifts, query)
        group == "Favorites" -> lifts.filter { it.favorite }
        else -> lifts.filter { it.category == group }
    }
    Column(modifier.padding(top = pagePad.top)) {
        Entry(query, type, "Search exercises")
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (browsing) items(names) { name ->
                Column {
                    Row(Modifier.fillMaxWidth().clip(SmallShape).clickable { openGroup(name) }.padding(vertical = 16.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(width = 4.dp, height = 22.dp).background(groupColor(name), RoundedCornerShape(2.dp)))
                        Text(name, Modifier.weight(1f).padding(start = 14.dp), color = Ink, fontSize = 17.sp)
                        Icon24(Ico.Right, null, Muted, 20.dp)
                    }
                    Rule()
                }
            } else items(shown) { lift ->
                Column {
                    Row(Modifier.fillMaxWidth().clip(SmallShape).clickable { pick(lift) }.heightIn(min = 56.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (chosen != null) Tick(lift.name in chosen, Modifier.padding(end = 14.dp).size(24.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Text(lift.name, color = Ink, fontSize = 16.sp)
                            if (query.isNotBlank() || group == "Favorites") Text(lift.category, color = Muted, fontSize = 13.sp)
                        }
                        IconBtn(if (lift.favorite) Ico.Star else Ico.StarOutline, if (lift.favorite) "Remove from favorites" else "Add to favorites",
                            if (lift.favorite) Gold else Faint) { favorite(lift) }
                    }
                    Rule()
                }
            }
            if (!browsing && shown.isEmpty()) item {
                QuietButton(if (query.isBlank()) "Create an exercise" else "Create \"${query.trim()}\"", Modifier.padding(top = 16.dp), icon = Ico.Plus) { create() }
            }
        }
    }
}

@Composable
fun CreateExercisePanel(initial: String, startCategory: String, close: () -> Unit, save: (String, String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    var category by remember { mutableIntStateOf(categories.indexOf(startCategory).coerceAtLeast(0)) }
    Panel("Create exercise", close, listOf("Cancel" to close, "Create" to if (name.isBlank()) null else ({ save(name.trim(), categories[category]) }))) {
        Entry(name, { name = it }, "Name")
        Text("Category", color = Muted, fontSize = 14.sp)
        Picker(categories, category) { category = it }
    }
}

/** Ticks which other exercises share a superset. Unticking all of them unlinks. */
@Composable
fun SupersetPanel(name: String, others: List<Pair<String, String>>, linked: Set<String>, close: () -> Unit, save: (Set<String>) -> Unit) {
    var chosen by remember { mutableStateOf(linked) }
    Panel("Superset", close, listOf("Cancel" to close, (if (chosen.isEmpty() && linked.isNotEmpty()) "Unlink" else "Save") to { save(chosen); close() })) {
        if (others.isEmpty()) Text("Add another exercise to this day first.", color = Muted)
        else {
            Text("Do $name back to back with:", color = Muted, fontSize = 15.sp)
            others.forEach { (key, label) -> CheckRow(label, key in chosen) { on -> chosen = if (on) chosen + key else chosen - key } }
        }
    }
}
