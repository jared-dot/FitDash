package com.example.fitdash

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

private val presets = mapOf(
    "Chest" to listOf("Flat Barbell Bench Press", "Incline Dumbbell Bench Press"),
    "Back" to listOf("Deadlift", "Barbell Row", "Lat Pulldown"),
    "Legs" to listOf("Barbell Squat", "Leg Press", "Romanian Deadlift"),
    "Shoulders" to listOf("Overhead Press", "Lateral Dumbbell Raise"),
    "Arms" to listOf("Barbell Curl", "Cable Triceps Pushdown"),
    "Core" to listOf("Cable Crunch", "Hanging Leg Raise")
)

@Composable
fun LogScreen(dao: SetDao, sets: List<SetEntry>, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var exercise by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("Chest") }
    var picking by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf("") }
    var weight by rememberSaveable { mutableStateOf("") }
    var reps by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    var rest by remember { mutableIntStateOf(0) }
    LaunchedEffect(rest) { if (rest > 0) { delay(1000); rest-- } }

    fun shift(days: Long) { date = LocalDate.parse(date).plusDays(days).toString() }

    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().imePadding()
        .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = back) { Text("Back to dashboard") }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton(onClick = { shift(-1) }) { Text("Previous") }
            Text(date, color = Color.White, fontSize = 18.sp)
            TextButton(onClick = { shift(1) }) { Text("Next") }
        }
        if (rest > 0) Row(Modifier.fillMaxWidth().background(Color(0xFF4A2F3C)).padding(horizontal = 12.dp),
            Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Rest %d:%02d".format(rest / 60, rest % 60), color = Color.White)
            TextButton(onClick = { rest = 0 }) { Text("Skip") }
        }
        Button(onClick = { picking = true }) { Text(exercise.ifEmpty { "Add Exercise" }) }
        if (exercise.isNotEmpty()) {
            val past = sets.filter { it.exercise == exercise && it.date < date }
            val last = past.maxOfOrNull { it.date }
            if (last != null) Text("Last ($last): " + past.filter { it.date == last }
                .joinToString { "${it.weight} × ${it.reps}" }, color = Color.LightGray)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(weight, { weight = it }, Modifier.weight(1f), label = { Text("Weight (lbs)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(reps, { reps = it }, Modifier.weight(1f), label = { Text("Reps") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("Notes (optional)") })
            val w = weight.toDoubleOrNull()
            val r = reps.toIntOrNull()
            Button(enabled = w != null && w >= 0 && r != null && r > 0, onClick = {
                val entry = SetEntry(date = date, exercise = exercise, category = category,
                    weight = w!!, reps = r!!, notes = notes.trim())
                scope.launch { dao.insert(listOf(entry)); rest = 90; notes = "" }
            }) { Text("Save set") }
        }
        sets.filter { it.date == date }.forEach { set ->
            Row(Modifier.fillMaxWidth().background(CardBg).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(set.exercise, color = Color.White)
                    Text("${set.weight} lbs × ${set.reps}  ${set.notes}", color = Color.LightGray)
                }
                TextButton(onClick = { scope.launch { dao.delete(set) } }) { Text("Delete") }
            }
        }
        ImportButton(dao)
    }

    if (picking) AlertDialog(
        onDismissRequest = { picking = false },
        confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
        title = { Text("Add Exercise") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            presets.keys.chunked(3).forEach { row -> Row {
                row.forEach { c -> TextButton(onClick = { category = c }) {
                    Text(c, color = if (c == category) Color.White else Color.Gray)
                } }
            } }
            val names = (presets.getValue(category) +
                sets.filter { it.category == category }.map { it.exercise }).distinct()
            names.forEach { name ->
                TextButton(onClick = { exercise = name; picking = false }) { Text(name) }
            }
            OutlinedTextField(custom, { custom = it }, label = { Text("Custom $category exercise") })
            TextButton(enabled = custom.isNotBlank(), onClick = {
                exercise = custom.trim(); custom = ""; picking = false
            }) { Text("Use custom exercise") }
        } }
    )
}
