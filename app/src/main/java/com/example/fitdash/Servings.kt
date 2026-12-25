package com.example.fitdash

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/*
 * What a food is counted in. Grams always work, and an AI can add units that fit the food, such as a "pc" of 18 g. A food's numbers are kept per gram
 * whatever it's counted in, so a unit only says how many grams an amount stands for. Changing the unit never changes the food.
 */

/** A unit and what one of them weighs, such as a "pc" of 18 g. `label` is always for one. */
data class Serving(val label: String, val grams: Double) {
    /** A cup stays a cup. When the scale disagrees there are more or fewer of them, while a piece simply is heavier than it looked. */
    val measure get() = label.split(Regex("[^a-z]+")).any { it in MEASURES }
}

/** One line in the list of units: one of the food's own, 100 g, or 1 g. */
data class Size(val unit: FoodUnit, val serving: Serving? = null) {
    val label get() = if (serving != null) "1 ${serving.label} (~${fmt(tenth(serving.grams))} g)" else if (unit == FoodUnit.HUNDRED) "100 g" else "1 g"
    val grams get() = serving?.grams ?: if (unit == FoodUnit.HUNDRED) 100.0 else 1.0
}

/** The food's own units first, and after them the two that work for everything. */
fun sizesOf(own: List<Serving>): List<Size> = own.map { Size(FoodUnit.SERVING, it) } + Size(FoodUnit.HUNDRED) + Size(FoodUnit.GRAM)

private val MEASURES = setOf("tbsp", "tsp", "cup", "scoop", "oz", "tablespoon", "teaspoon", "ladle", "pint", "shot")
private val PLAIN = setOf("tbsp", "tsp", "oz", "lb")
private val PIECES = setOf("pc", "pcs", "pce", "pces", "piece", "pieces")
private val NOT_UNITS = setOf("g", "gr", "gm", "gms", "gram", "grams", "kg", "mg", "ml", "milliliter", "milliliters", "millilitre", "millilitres", "none", "null", "n/a", "na", "weight", "unit", "units")
const val MOST_SERVINGS = 4

private fun singular(w: String): String = when {
    w.length < 4 || w.endsWith("ss") || w.endsWith("us") -> w
    listOf("rries", "tties", "fries").any { w.endsWith(it) } -> w.dropLast(3) + "y"
    listOf("sses", "ches", "shes", "xes").any { w.endsWith(it) } -> w.dropLast(2)
    w.endsWith("s") -> w.dropLast(1)
    else -> w
}

/** "1 Pcs." and "piece" are both a "pc". Null for a weight, or anything else that isn't something to count. */
fun unitName(said: String): String? {
    val s = said.lowercase().substringBefore('(').replace(Regex("\\s+"), " ").trim().replace(Regex("^(?:(?:1|one|an?|per) )+"), "").trim(' ', '.', ',', ':', '"').take(24).trim()
    if (s.isEmpty() || !s.first().isLetter() || s in NOT_UNITS) return null
    if (s in PIECES) return "pc"
    val head = s.substringBefore(" of ").substringBefore(',')
    return head.substringBeforeLast(' ', "").let { if (it.isEmpty()) "" else "$it " } + singular(head.substringAfterLast(' ')) + s.drop(head.length)
}

/** "pc" for one or less, "pcs" for more, and "tbsp" however many there are. */
fun units(label: String, count: Double): String {
    val head = label.substringBefore(" of ").substringBefore(',')
    val w = head.substringAfterLast(' ')
    if (count <= 1.0 || w in PLAIN) return label
    val many = when {
        listOf("s", "x", "ch", "sh").any { w.endsWith(it) } -> w + "es"
        w.endsWith("y") && w.dropLast(1).lastOrNull()?.let { it !in "aeiou" } == true -> w.dropLast(1) + "ies"
        w.endsWith("loaf") || w.endsWith("half") -> w.dropLast(1) + "ves"
        else -> w + "s"
    }
    return head.dropLast(w.length) + many + label.drop(head.length)
}

/** "5 pcs (90 g)" */
fun countText(count: Double, of: Serving): String = "${fmt(count)} ${units(of.label, count)} (${fmt(tenth(count * of.grams))} g)"

fun servingsJson(list: List<Serving>): String? = if (list.isEmpty()) null else JSONArray(list.map { JSONObject().put("label", it.label).put("grams", it.grams) }).toString()
fun readServings(text: String?): List<Serving> = if (text == null) emptyList() else runCatching { JSONArray(text) }.getOrNull()?.let { servingsIn(it) } ?: emptyList()
private fun servingsIn(a: JSONArray): List<Serving> = (0 until a.length()).mapNotNull { i ->
    a.optJSONObject(i)?.let { o -> Serving(o.optString("label"), o.optDouble("grams", 0.0)).takeIf { it.label.isNotBlank() && it.grams in 0.01..20_000.0 } } }

// ---- What an AI says about them ----

private fun JSONObject.lenient(key: String, range: ClosedFloatingPointRange<Double>): Double? = if (!has(key) || isNull(key)) null else
    ((get(key) as? Number)?.toDouble() ?: Regex("^\\s*~?(\\d+(?:[.,]\\d+)?)").find(optString(key))?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull())?.takeIf { it in range }

/** "plate = 216 g", or the same as an object, which some AIs prefer. */
private fun otherUnits(x: JSONObject): List<Serving> = x.optJSONArray("otherUnits")?.let { a -> (0 until a.length()).mapNotNull { i ->
    val o = a.optJSONObject(i)
    val said = if (o != null) o.optString("unitLabel") to o.lenient("gramsPerUnit", 0.1..5000.0)
        else Regex("^(.+?)\\s*[=:≈~(-]+\\s*(\\d+(?:[.,]\\d+)?)\\s*(?:g|grams?)?\\)?\\s*$", RegexOption.IGNORE_CASE).find(a.optString(i).trim())?.let { it.groupValues[1] to it.groupValues[2].replace(',', '.').toDoubleOrNull()?.takeIf { g -> g in 0.1..5000.0 } }
    said?.second?.let { g -> unitName(said.first)?.let { Serving(it, g) } }
} }.orEmpty()

/** Close enough to be the same number after rounding. `slack` is for small ones, where rounding makes a big share. */
private fun near(a: Double, b: Double, slack: Double = 0.0) = abs(a - b) <= maxOf(maxOf(a, b) * 0.15, slack)

/**
 * The food with the units from its answer. They're a help and never a condition, so anything unusable is left out and the food is kept in grams.
 *
 * An answer says how many there are, what one is, and what they come to. When those don't fit together, one unit and the count are believed over the sum,
 * because multiplying is where AIs slip, or they give the numbers of a single one as the total.
 */
fun MealItem.counting(x: JSONObject): MealItem {
    // Only this app writes these, for meals waiting to be checked
    x.optJSONArray("servings")?.let { own ->
        val list = servingsIn(own)
        val label = x.optString("counted").takeIf { c -> list.any { it.label == c } }
        val unit = FoodUnit.entries.firstOrNull { it.name == x.optString("unit") } ?: FoodUnit.GRAM
        return copy(servings = list, unit = if (unit == FoodUnit.SERVING && label == null) FoodUnit.GRAM else unit, counted = label.takeIf { unit == FoodUnit.SERVING }, whole = x.lenient("whole", 0.1..20_000.0))
    }
    val others = otherUnits(x)
    val label = unitName(x.optString("unitLabel"))
    val each = x.lenient("gramsPerUnit", 0.1..5000.0)
    val said = x.lenient("estimatedCount", 0.05..500.0)
    if (label == null || (each == null && said == null)) return copy(servings = others.distinctBy { it.label }.take(MOST_SERVINGS))
    val n = said ?: (grams / each!!)
    val sum = n * (each ?: (grams / n))
    val per = listOf("caloriesPerUnit", "proteinPerUnit", "carbsPerUnit", "fatPerUnit").map { x.lenient(it, 0.0..5000.0) }.let { v -> if (v.any { it == null } || v[0]!! <= 0) null else Macros(v[0]!!, v[1]!!, v[2]!!, v[3]!!) }
    fun sized(g: Double, m: Macros) = copy(grams = g, macros = m, inedible = inedible?.times(g / grams))
    val all = when {
        per != null && !near(per.kcal * n, macros.kcal, 10.0) -> sized(if (near(sum, grams)) grams else sum, per * n)
        near(sum, grams) -> this
        // The calories are right, so only the weight is in question. No food has more than 9 kcal in a gram.
        per != null -> if (macros.kcal / grams > 9.1) sized(sum, macros) else this
        // One "unit" that weighs as much as everything is everything
        each != null && near(each, grams) && n >= 1.5 -> this
        else -> sized(sum, macros * (sum / grams))
    }
    val one = Serving(label, all.grams / n)
    if (one.grams !in 0.05..5000.0) return copy(servings = others.distinctBy { it.label }.take(MOST_SERVINGS))
    val counted = all.copy(servings = (listOf(one) + others).distinctBy { it.label }.take(MOST_SERVINGS), unit = FoodUnit.SERVING, counted = label)
    return x.lenient("countToLog", 0.05..500.0)?.takeIf { abs(it - n) > 0.01 }?.let { counted.amounting(it) } ?: counted
}

// ---- What your note says about them ----

/** `portion` is for "My portion was 5 pcs", which is what the whole weight belongs to. Otherwise it's how many to log out of what's there. */
data class Asked(val count: Double, val unit: String, val portion: Boolean = false)

private const val AMOUNT = "(\\d+(?:[.,]\\d+)?) ?([a-z]+)"
private val portionSaid = Regex("^\\s*my portion was $AMOUNT[^.]*\\.?\\s*", RegexOption.IGNORE_CASE)
private val eatenSaid = Regex("\\b(?:ate|had|log) (?:only |just |about )?$AMOUNT", RegexOption.IGNORE_CASE)
private val onlySaid = Regex("^\\s*$AMOUNT\\s*\\.?\\s*$", RegexOption.IGNORE_CASE)
private val perSaid = Regex("\\bper (?:1 ?|one |single |each )?([a-z]+)", RegexOption.IGNORE_CASE)
private val oneSaid = Regex("\\b(?:of|for|only|just) (?:1 ?|one |a single )([a-z]+)", RegexOption.IGNORE_CASE)

/** What a note such as "estimate per 1 pc", "per slice" or "I ate 3 pcs" asks for. The AI is told as well. This is for when it doesn't listen. */
fun amountAsked(note: String): Asked? {
    fun Regex.amount(portion: Boolean) = find(note)?.let { m -> unitName(m.groupValues[2])?.let { u -> m.groupValues[1].replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.05..500.0 }?.let { Asked(it, u, portion) } } }
    return portionSaid.amount(true) ?: eatenSaid.amount(false) ?: onlySaid.amount(false) ?: (perSaid.find(note) ?: oneSaid.find(note))?.let { m -> unitName(m.groupValues[1])?.let { Asked(1.0, it) } }
}

/** The unit the note means, if the food has it. "pc" is good for anything that comes in pieces. */
private fun MealItem.unitFor(name: String): Serving? = servings.firstOrNull { it.label == name } ?: if (name == "pc") servings.firstOrNull { !it.measure && it.label == counted } else null

fun MealItem.asAsked(note: String, weighed: Boolean = false): MealItem {
    val a = amountAsked(note) ?: return this
    val s = unitFor(a.unit) ?: return this
    val x = copy(unit = FoodUnit.SERVING, counted = s.label)
    // The weight is for exactly this many, so it says what one weighs
    if (a.portion && weighed) return x.copy(servings = servings.map { if (it.label == s.label) it.copy(grams = grams / a.count) else it })
    return if (abs(x.amount - a.count) < 0.01) x else x.amounting(a.count)
}
/** With several foods only the AI can tell which one the note is about. */
fun MealReading.asAsked(note: String): MealReading = if (items.size == 1) copy(items = items.map { it.asAsked(note) }) else this

/** For another estimate of a food that was counted, so the AI knows it isn't about everything in the photo. */
fun portionNote(e: FoodLogEntry): String = withoutPortion(e.mealNote ?: e.note).let { note -> if (e.unit != FoodUnit.SERVING || e.counted == null) note else "My portion was ${fmt(e.amount)} ${units(e.counted, e.amount)}. $note".trim() }
fun withoutPortion(note: String): String = note.replace(portionSaid, "")

// ---- Foods and entries ----

/** The food with this unit picked. */
fun FoodItem.having(s: Size): FoodItem = if (s.serving == null) this else copy(servingText = "1 ${s.serving.label}", servingGrams = s.serving.grams)
/** The one that's picked, for a food that has units of its own. */
val FoodItem.counted: Serving? get() = if (servings == null) null else readServings(servings).firstOrNull { "1 ${it.label}" == servingText }
/** You know better what one weighs. The food stays the same per gram. */
fun FoodItem.oneWeighs(g: Double): FoodItem = counted?.let { c -> copy(servings = servingsJson(readServings(servings).map { if (it.label == c.label) it.copy(grams = g) else it }), servingGrams = g) } ?: this
/** With its serving changed by hand. Its units follow, as long as it's still something to count. */
fun FoodItem.served(text: String, grams: Double?): FoodItem {
    val name = unitName(text)
    val old = counted?.label
    return if (servings == null || grams == null || name == null) copy(servingText = text, servingGrams = grams, servings = null)
        else copy(servingText = "1 $name", servingGrams = grams, servings = servingsJson(listOf(Serving(name, grams)) + readServings(servings).filter { it.label != name && it.label != old }))
}

/** Version 12 knows what else a food can be counted in, and which of those an entry was logged with. */
val versionTwelve = listOf(Triple("FoodItem", "servings", "TEXT"), Triple("FoodLogEntry", "servings", "TEXT"), Triple("FoodLogEntry", "counted", "TEXT"))
