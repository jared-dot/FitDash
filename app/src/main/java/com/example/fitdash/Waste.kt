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
 * What was left on the plate, taken off after a food was logged. The food keeps the weight and the numbers it was logged with, and what was eaten is
 * worked out from them each time, so an adjustment can be changed or undone and nothing is ever lost to it.
 *
 * An estimate for a food with bones is for the part that can be eaten, so its numbers already leave the bones out. `inedible` remembers how much that
 * was. Weighing the bones afterwards then only corrects the guess, instead of taking the same bones off a second time:
 *
 *     eaten = numbers × (served − everything left) ÷ (served − bones the numbers already leave out)
 */

/** What was on the scale after eating. */
enum class WasteKind(val label: String, val said: String) { BONES("Bones / Skin / Shells", "bones"), FOOD("Uneaten Food", "leftovers"), BOTH("Both", "bones and leftovers") }

/**
 * `grams` is what was left, and `kind` what it was. `served` is what the whole portion weighed, which is only asked for foods that were logged without a
 * weight. `inedible` is how much of the portion is bones that its numbers already leave out, and null when nobody said.
 */
data class Waste(val grams: Double = 0.0, val note: String? = null, val served: Double? = null, val kind: WasteKind? = null, val inedible: Double? = null) {
    val bones get() = (inedible ?: 0.0).coerceAtLeast(0.0)
    /** Everything that wasn't eaten. Bones that weren't on the scale with the leftovers weren't eaten either. */
    val uneaten get() = if (grams <= 0) bones else if (kind == WasteKind.FOOD) grams + bones else grams
    /** For another size of the same portion, which has more or fewer bones in it. */
    fun sized(from: Double?, to: Double?) = if (inedible == null || from == null || to == null || from <= 0) this else copy(inedible = inedible * to / from)
}

/** What adjustments were marked with before there were kinds. */
private fun kindOf(note: String?) = when (note) { "Bones" -> WasteKind.BONES; "Fat trimmed", "Leftover" -> WasteKind.FOOD; else -> null }

private val bonesSaid = Regex("""\b(bones?|skin|shells?|pits?|inedible|edible)\b""", RegexOption.IGNORE_CASE)
private val bonesLikely = Regex("""\b(wings?|ribs?|drumsticks?|shrimps?|prawns?|crabs?|mussels|clams|cob)\b""", RegexOption.IGNORE_CASE)
/** Whether a note or an estimate's own words talk about bones, so the numbers most likely leave them out. */
fun mentionsBones(text: String) = bonesSaid.containsMatchIn(text)

fun netGrams(served: Double?, w: Waste): Double? = served?.let { (it - w.uneaten).coerceAtLeast(0.0) }

/** How much of what the numbers stand for got eaten. All of it when the weight isn't known. A bit over 1 when the bones weigh less than was guessed. */
fun eatenShare(served: Double?, w: Waste): Double = if (served == null || served <= 0 || w.grams <= 0) 1.0 else if (served <= w.bones) 0.0 else netGrams(served, w)!! / (served - w.bones)

/** The same sum for the database, which adds up whole days. */
const val EATEN = "(CASE WHEN wasteGrams > 0 AND COALESCE(originalGrams, grams, 0) > 0 THEN COALESCE(MAX(COALESCE(originalGrams, grams) - wasteGrams - (CASE WHEN wasteKind = 'FOOD' THEN COALESCE(inedibleGrams, 0) ELSE 0 END), 0)" +
    " / NULLIF(COALESCE(originalGrams, grams) - COALESCE(inedibleGrams, 0), 0), 0) ELSE 1 END)"
const val DAY_TOTALS = "SELECT date, SUM(kcal * $EATEN) AS kcal, SUM(protein * $EATEN) AS protein, SUM(carbs * $EATEN) AS carbs, SUM(fat * $EATEN) AS fat, COUNT(*) AS items FROM FoodLogEntry GROUP BY date"

/** Takes this off, or puts everything back when it's 0. What the numbers leave out from the start stays known. */
fun FoodLogEntry.withWaste(w: Waste): FoodLogEntry = w.grams.coerceAtLeast(0.0).let { g ->
    copy(wasteGrams = g, wasteNote = w.note?.trim()?.take(60)?.takeIf { it.isNotEmpty() && g > 0 }, wasteKind = w.kind.takeIf { g > 0 }, inedibleGrams = w.inedible?.coerceIn(0.0, served?.coerceAtLeast(0.0) ?: 0.0)) }
fun FoodLogEntry.withWaste(grams: Double, note: String? = null, kind: WasteKind? = null): FoodLogEntry = withWaste(waste.copy(grams = grams, note = note, kind = kind))

/**
 * The entry with another amount, meal or adjustment. The numbers follow the amount at the same rate per gram, and the waste comes off again. `waste` has the
 * bones for the new amount. `weighed` says whether the amount is from a scale, and null leaves that as it was. `food` is the entry's own with the unit that was
 * picked. Everything else about the entry stays.
 */
fun FoodLogEntry.edited(amount: Double, unit: FoodUnit, meal: Meal, waste: Waste, weighed: Boolean? = null, food: FoodItem = foodOf(this)): FoodLogEntry =
    entryOf(food, amount, unit, date, meal, at).copy(id = id, foodId = foodId, recipeId = recipeId, run = run, confidence = confidence, localImageUri = localImageUri, mealNote = mealNote, scan = scan,
        basis = when (weighed) { null -> basis; true -> WeightBasis.SCALE_GRAMS; false -> basis.takeIf { it != WeightBasis.SCALE_GRAMS } })
        .let { it.copy(originalGrams = it.grams ?: waste.served) }.withWaste(waste)

/** "280 g − 65 g bones = 215 g eaten", or "280 g − 65 g bones − 30 g leftovers = 185 g eaten" when only the food was weighed. */
fun wasteSum(served: Double, w: Waste, unit: String = "g"): String {
    fun g(x: Double) = "${fmt(tenth(x))} $unit"
    val left = w.note?.trim()?.lowercase()?.ifEmpty { null } ?: w.kind?.said ?: "waste"
    return "${g(served)} − " + (if (w.kind == WasteKind.FOOD && w.bones >= 0.05) "${g(w.bones)} bones − " else "") + "${g(w.grams)} $left = ${g(netGrams(served, w)!!)} eaten"
}

/** "−65 g bones", for a row in the diary. */
fun wasteTag(w: Waste, unit: String = "g"): String? = if (w.grams > 0) "−${fmt(tenth(w.grams))} $unit ${when (w.kind) { WasteKind.BONES -> "bones"; null -> "waste"; else -> "left" }}"
    else if (w.bones >= 1) "${fmt(Math.round(w.bones).toDouble())} $unit bones left out" else null

val versionEight = listOf(
    "ALTER TABLE `FoodLogEntry` ADD COLUMN `originalGrams` REAL",
    "ALTER TABLE `FoodLogEntry` ADD COLUMN `wasteGrams` REAL NOT NULL DEFAULT 0",
    "ALTER TABLE `FoodLogEntry` ADD COLUMN `wasteNote` TEXT",
    "ALTER TABLE `FoodLogEntry` ADD COLUMN `localImageUri` TEXT",
    "UPDATE `FoodLogEntry` SET `originalGrams` = `grams`")

/**
 * Version 11 knows which part of a portion its numbers already leave out, what was left on the plate, and the note a meal was estimated with. A waiting
 * meal can also be another estimate for a food in the diary, and remembers that the AI was asked. Each is a table, a column and its type.
 */
val versionEleven = listOf(Triple("FoodLogEntry", "inedibleGrams", "REAL"), Triple("FoodLogEntry", "wasteKind", "TEXT"), Triple("FoodLogEntry", "mealNote", "TEXT"),
    Triple("MealDraft", "asked", "INTEGER"), Triple("MealDraft", "entryId", "INTEGER"), Triple("MealDraft", "food", "TEXT"), Triple("MealDraft", "leftover", "TEXT"), Triple("MealDraft", "afterPhoto", "TEXT"))
fun addColumn(c: Triple<String, String, String>) = "ALTER TABLE `${c.first}` ADD COLUMN `${c.second}` ${c.third}"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KindChips(kind: WasteKind?, pick: (WasteKind) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    WasteKind.entries.forEach { k ->
        val on = kind == k
        Text(k.label, Modifier.clip(SmallShape).background(if (on) Pick else Color.Transparent).border(1.dp, if (on) Pick else Line, SmallShape).semantics { selected = on }
            .clickable(role = Role.RadioButton) { pick(k) }.padding(horizontal = 13.dp, vertical = 10.dp), color = if (on) textOn(Pick) else Ink, fontSize = 14.sp)
    }
}

/**
 * The adjustment itself, folded up until it's needed. `full` is the food as it was served. Every change shows right away, and Save Adjustment calls
 * `save`. `askServed` adds a field for the weight, for foods that have none. `said` is the food's name and notes, and `ai` whether its numbers are an
 * estimate. `again` hands what's typed here to another estimate.
 */
@Composable
fun WasteSection(served: Double?, full: Macros, waste: Waste, change: (Waste) -> Unit, unit: String = "g", askServed: Boolean = false, ai: Boolean = false, said: String = "", again: ((Waste) -> Unit)? = null, save: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val eaten = full * eatenShare(served, waste)
    @Composable fun Preview() {
        if (served != null && served > 0 && waste.grams > 0) {
            Text(wasteSum(served, waste, unit), color = Teal, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(eaten.short(), color = Ink, fontSize = 13.sp)
        }
    }
    // An estimate from before this was asked, or an AI that didn't answer it. Then only you can say whether the bones are in the numbers.
    val unsure = remember { ai && waste.inedible == null }
    var out by remember { mutableStateOf(waste.grams <= 0 && mentionsBones(said)) }
    var part by remember { mutableStateOf("") }
    val kind = waste.kind ?: kindOf(waste.note) ?: if (waste.bones >= 1 || mentionsBones(said) || bonesLikely.containsMatchIn(said)) WasteKind.BONES else WasteKind.FOOD
    fun put(w: Waste) = change(if (!unsure) w else w.copy(inedible = if (!out || w.grams <= 0) null else when (w.kind) { WasteKind.BONES -> w.grams; WasteKind.BOTH -> number(part)?.coerceIn(0.0, w.grams); else -> null }))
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
        Entry(text, { text = it; (if (it.isBlank()) 0.0 else number(it))?.takeIf { g -> g in 0.0..20_000.0 }?.let { g -> put(waste.copy(grams = g, kind = kind)) } }, "Left on the plate ($unit)", keyboard = KeyboardType.Decimal)
        KindChips(kind) { put(waste.copy(kind = it, note = waste.note?.takeIf { n -> kindOf(n) == null })) }
        if (waste.bones >= 1 && !unsure) Text(when {
            kind == WasteKind.FOOD -> "The calories already leave out about ${fmt(Math.round(waste.bones).toDouble())} $unit of bones. Weigh only the food you didn't eat."
            waste.grams > 0 && waste.grams < waste.bones - 0.5 -> "The calories already leave out about ${fmt(Math.round(waste.bones).toDouble())} $unit of bones. Less than that was left, so you ate a bit more."
            else -> "The calories already leave out about ${fmt(Math.round(waste.bones).toDouble())} $unit of bones, so those don't come off twice."
        }, color = Muted, fontSize = 13.sp)
        if (unsure && kind != WasteKind.FOOD) {
            CheckRow("The calories already leave the bones out", out, "Usual when your note mentioned them") { out = it; put(waste.copy(kind = kind)) }
            if (out && kind == WasteKind.BOTH) Entry(part, { part = it; put(waste.copy(kind = kind)) }, "About how much of it is bones ($unit)", keyboard = KeyboardType.Decimal)
        }
        Entry(waste.note.orEmpty(), { put(waste.copy(note = it.take(60).ifEmpty { null })) }, "What it was, optional", placeholder = "Trimmed fat, half the skin")
        if (waste.grams > 0 && (served == null || served <= 0)) Text("Enter what the whole portion weighed, so the right share can be taken off.", color = Gold, fontSize = 13.sp)
        Preview()
        if (served != null && served > 0 && netGrams(served, waste) == 0.0 && waste.grams > 0) Text("That's all of it, so nothing counts as eaten.", color = Orange, fontSize = 13.sp)
        if (again != null && waste.grams > 0) {
            Text(if (kind == WasteKind.BOTH) "This counts every gram you ate alike. For a mix, the AI can judge better what it was." else "Left mostly fat or skin? Then the AI can judge it better than a share by weight.", color = Muted, fontSize = 13.sp)
            QuietButton("Re-estimate with AI", Modifier.fillMaxWidth()) { again(waste.copy(kind = kind)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (waste.grams > 0) QuietButton("Reset to 0", Modifier.weight(0.8f)) { text = ""; put(waste.copy(grams = 0.0, note = null, kind = null)) }
            MainButton("Save Adjustment", Modifier.weight(1.2f), enabled = waste.grams == 0.0 || (served != null && served > 0)) { open = false; save() }
        }
    }
}
