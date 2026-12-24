package com.example.fitdash

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Marks an entry that was typed in as plain numbers, so a tap opens those numbers again. */
const val QUICK = "Quick Add"

val FoodLogEntry.isQuick get() = amountText == QUICK && source == FoodSource.LOCAL && foodId == null && recipeId == null

private fun typed(text: String): Double? = number(text)?.takeIf { it.isFinite() && it >= 0 }

/**
 * What Quick Add logs. The calories are the ones you typed, or what the macros come to when you left them out. Null while there's nothing to log, or
 * while a field has something in it that isn't a number.
 */
fun quickEntry(kcal: String, protein: String, carbs: String, fat: String, name: String, date: String, meal: Meal, now: Long): FoodLogEntry? {
    val fields = listOf(kcal, protein, carbs, fat)
    if (fields.any { it.isNotBlank() && typed(it) == null }) return null
    val (p, c, f) = fields.drop(1).map { typed(it) ?: 0.0 }
    val energy = typed(kcal) ?: Macros(0.0, p, c, f).fromMacros
    if (energy <= 0 || energy > 20_000 || listOf(p, c, f).any { it > 5_000 }) return null
    return FoodLogEntry(date = date, meal = meal, name = name.trim().ifEmpty { QUICK }, source = FoodSource.LOCAL, amount = 1.0, unit = FoodUnit.SERVING, amountText = QUICK, kcal = energy, protein = p, carbs = c, fat = f, at = now)
}

/** The line under a quick entry's name: its macros, if it has any. */
fun quickLine(e: FoodLogEntry): String = listOf("P" to e.protein, "C" to e.carbs, "F" to e.fat).filter { it.second > 0 }.joinToString(", ") { "${it.first} ${fmt(tenth(it.second))} g" }.ifEmpty { if (e.name == QUICK) "Calories only" else QUICK }

/** Calories and macros without a food. `old` is set when an entry from before is being changed. */
@Composable
fun QuickAddPanel(date: String, meal: Meal, old: FoodLogEntry?, close: () -> Unit, delete: (() -> Unit)?, save: (FoodLogEntry) -> Unit) {
    fun shown(x: Double?) = x?.takeIf { it > 0 }?.let { fmt(tenth(it)) }.orEmpty()
    var kcal by remember { mutableStateOf(shown(old?.kcal)) }
    var protein by remember { mutableStateOf(shown(old?.protein)) }
    var carbs by remember { mutableStateOf(shown(old?.carbs)) }
    var fat by remember { mutableStateOf(shown(old?.fat)) }
    var name by remember { mutableStateOf(old?.name?.takeIf { it != QUICK }.orEmpty()) }
    var into by remember { mutableStateOf(meal) }
    val entry = quickEntry(kcal, protein, carbs, fat, name, date, into, old?.at ?: 0L)
    val first = remember { FocusRequester() }
    Panel(if (old == null) QUICK else "Edit $QUICK", close, listOfNotNull("Cancel" to close, delete?.let { "Delete" to { close(); it() } },
        (if (old == null) "Add" else "Save") to entry?.let { e -> { close(); save(if (old == null) e.copy(at = System.currentTimeMillis()) else e.copy(id = old.id, run = old.run, note = old.note)) } })) {
        Entry(kcal, { kcal = it }, "Calories", Modifier.fillMaxWidth().focusRequester(first), KeyboardType.Decimal)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Entry(protein, { protein = it }, "Protein (g)", Modifier.weight(1f), KeyboardType.Decimal)
            Entry(carbs, { carbs = it }, "Carbs (g)", Modifier.weight(1f), KeyboardType.Decimal)
            Entry(fat, { fat = it }, "Fat (g)", Modifier.weight(1f), KeyboardType.Decimal)
        }
        Entry(name, { name = it }, "Name (optional)")
        Picker(Meal.entries.map { it.name }, into.ordinal) { into = Meal.entries[it] }
        Text(if (kcal.isBlank() && entry != null) "Your macros come to ${"%,.0f".format(entry.kcal)} kcal." else "Macros are optional. Without calories, they're worked out from the macros.", color = Muted, fontSize = 13.sp)
    }
    LaunchedEffect(Unit) { if (old == null) runCatching { first.requestFocus() } }
}
