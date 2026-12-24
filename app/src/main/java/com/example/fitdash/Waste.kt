package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/*
 * Bones, trimmed fat and leftovers, taken off after a food was logged. The food keeps the weight and the numbers it was logged with, and what was
 * eaten is worked out from them each time, so an adjustment can be changed or undone and nothing is ever lost to it.
 */

/** `served` is what the whole portion weighed. It's only asked for foods that were logged without a weight. */
data class Waste(val grams: Double = 0.0, val note: String? = null, val served: Double? = null)

val wasteNotes = listOf("Bones", "Fat trimmed", "Leftover")

fun netGrams(served: Double?, waste: Double): Double? = served?.let { (it - waste.coerceAtLeast(0.0)).coerceAtLeast(0.0) }

/** How much of what was served got eaten, from 0 to 1. All of it when the weight isn't known. */
fun eatenShare(served: Double?, waste: Double): Double = if (served == null || served <= 0 || waste <= 0) 1.0 else netGrams(served, waste)!! / served

/** The same sum for the database, which adds up whole days. */
const val EATEN = "(CASE WHEN wasteGrams > 0 AND COALESCE(originalGrams, grams, 0) > 0 THEN MAX(COALESCE(originalGrams, grams) - wasteGrams, 0) / COALESCE(originalGrams, grams) ELSE 1 END)"
const val DAY_TOTALS = "SELECT date, SUM(kcal * $EATEN) AS kcal, SUM(protein * $EATEN) AS protein, SUM(carbs * $EATEN) AS carbs, SUM(fat * $EATEN) AS fat, COUNT(*) AS items FROM FoodLogEntry GROUP BY date"

/** Takes this much off, or puts everything back with 0. */
fun FoodLogEntry.withWaste(grams: Double, note: String? = null): FoodLogEntry =
    copy(wasteGrams = grams.coerceAtLeast(0.0), wasteNote = note?.trim()?.take(60)?.takeIf { it.isNotEmpty() && grams > 0 })

/**
 * The entry with another amount, meal or adjustment. The numbers follow the amount at the same rate per gram, and the waste comes off again.
 * `weighed` says whether the amount is from a scale, and null leaves that as it was. Everything else about the entry stays.
 */
fun FoodLogEntry.edited(amount: Double, unit: FoodUnit, meal: Meal, waste: Waste, weighed: Boolean? = null): FoodLogEntry =
    entryOf(foodOf(this), amount, unit, date, meal, at).copy(id = id, foodId = foodId, recipeId = recipeId, run = run, confidence = confidence, localImageUri = localImageUri,
        basis = when (weighed) { null -> basis; true -> WeightBasis.SCALE_GRAMS; false -> basis.takeIf { it != WeightBasis.SCALE_GRAMS } })
        .let { it.copy(originalGrams = it.grams ?: waste.served) }.withWaste(waste.grams, waste.note)

/** "280 g − 65 g bones = 215 g eaten" */
fun wasteSum(served: Double, waste: Waste, unit: String = "g"): String =
    "${fmt(tenth(served))} $unit − ${fmt(tenth(waste.grams))} $unit ${waste.note?.trim()?.lowercase()?.ifEmpty { null } ?: "waste"} = ${fmt(tenth(netGrams(served, waste.grams)!!))} $unit eaten"

/** "−65 g waste", for a row in the diary. */
fun wasteTag(grams: Double, unit: String = "g"): String? = if (grams > 0) "−${fmt(tenth(grams))} $unit waste" else null

val versionEight = listOf(
    "ALTER TABLE `FoodLogEntry` ADD COLUMN `originalGrams` REAL",
    "ALTER TABLE `FoodLogEntry` ADD COLUMN `wasteGrams` REAL NOT NULL DEFAULT 0",
    "ALTER TABLE `FoodLogEntry` ADD COLUMN `wasteNote` TEXT",
    "ALTER TABLE `FoodLogEntry` ADD COLUMN `localImageUri` TEXT",
    "UPDATE `FoodLogEntry` SET `originalGrams` = `grams`")

/**
 * The adjustment itself, folded up until it's needed. `full` is the food as it was served. Every change shows right away, and Save Adjustment calls
 * `save`. `askServed` adds a field for the weight, for foods that have none.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WasteSection(served: Double?, full: Macros, waste: Waste, change: (Waste) -> Unit, unit: String = "g", askServed: Boolean = false, save: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val eaten = full * eatenShare(served, waste.grams)
    @Composable fun Preview() {
        if (served != null && served > 0 && waste.grams > 0) {
            Text(wasteSum(served, waste, unit), color = Teal, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(eaten.short(), color = Ink, fontSize = 13.sp)
        }
    }
    if (!open) {
        Preview()
        QuietButton("Adjust Leftovers / Bones", Modifier.fillMaxWidth()) { open = true }
        return
    }
    var text by remember { mutableStateOf(if (waste.grams > 0) fmt(tenth(waste.grams)) else "") }
    Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Adjust Leftovers / Bones", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        if (askServed) {
            var whole by remember { mutableStateOf(served?.let { fmt(tenth(it)) }.orEmpty()) }
            // Follows along when the amount changes, but not while it's being typed
            val echo = remember { Echo() }
            LaunchedEffect(served) { if (served != null && echo.isNew(tenth(served)) && number(whole)?.let { abs(it - served) < 0.06 } != true) whole = fmt(tenth(served)) }
            Entry(whole, { whole = it; change(waste.copy(served = number(it)?.takeIf { g -> g in 0.1..20_000.0 }?.also { g -> echo.type(tenth(g)) })) }, "Weight as served ($unit)", keyboard = KeyboardType.Decimal)
        }
        Entry(text, { text = it; (if (it.isBlank()) 0.0 else number(it))?.takeIf { g -> g in 0.0..20_000.0 }?.let { g -> change(waste.copy(grams = g)) } }, "Waste / Bones ($unit)", keyboard = KeyboardType.Decimal)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            wasteNotes.forEach { n ->
                val on = waste.note == n
                Text(n, Modifier.clip(SmallShape).background(if (on) Pick else Color.Transparent).border(1.dp, if (on) Pick else Line, SmallShape).semantics { selected = on }
                    .clickable(role = Role.Checkbox) { change(waste.copy(note = if (on) null else n)) }.padding(horizontal = 13.dp, vertical = 10.dp), color = if (on) textOn(Pick) else Ink, fontSize = 14.sp)
            }
        }
        Entry(waste.note.orEmpty(), { change(waste.copy(note = it.take(60).ifEmpty { null })) }, "Note, optional")
        if (waste.grams > 0 && (served == null || served <= 0)) Text("Enter what the whole portion weighed, so the right share can be taken off.", color = Gold, fontSize = 13.sp)
        Preview()
        if (served != null && served > 0 && waste.grams >= served) Text("That's all of it, so nothing counts as eaten.", color = Orange, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (waste.grams > 0) QuietButton("Reset to 0", Modifier.weight(0.8f)) { text = ""; change(waste.copy(grams = 0.0, note = null)) }
            MainButton("Save Adjustment", Modifier.weight(1.2f), enabled = waste.grams == 0.0 || (served != null && served > 0)) { open = false; save() }
        }
    }
}
