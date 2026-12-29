package com.example.fitdash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

/** Two ways to log a meal from a photo share everything here: an AI asked by the app, and a prompt copied to any AI app with the answer pasted back. */

enum class MealPart(val key: String, val label: String, val said: String) {
    MEAT("meat", "Cooked meat", "cooked meat"), VEG("veg", "Vegetables", "vegetables"), SAUCE("sauce", "Soup / sauce", "soup or sauce"), OTHER("other", "Other", "other food")
}

/** What went on the scale, each on its own. Anything not weighed is left out. `reference` is what to measure the rest by. */
data class MealWeights(val meat: Double? = null, val veg: Double? = null, val sauce: Double? = null, val note: String = "", val reference: MealReference? = null) {
    val known: Map<MealPart, Double> get() = listOf(MealPart.MEAT to meat, MealPart.VEG to veg, MealPart.SAUCE to sauce).mapNotNull { (p, g) -> g?.takeIf { it > 0 }?.let { p to it } }.toMap()
    /** How the meal was measured as a whole. One reference is enough to make it an estimate, even if something else was weighed. */
    val basis: WeightBasis? get() = if (reference != null) WeightBasis.REFERENCE_ESTIMATE else if (known.isNotEmpty()) WeightBasis.SCALE_GRAMS else null
}

object MealPromptBuilder {
    /** The rules, and the exact JSON to answer with. `meal` is null when the app already knows it. `eachAssumes` asks for assumptions per item. */
    fun build(weights: MealWeights, meal: Meal?, eachAssumes: Boolean = false, photo: Boolean = true, angles: Int = 0): String = buildString {
        // Each food says how its size was read when there was no scale to settle it
        val assumes = eachAssumes || weights.reference != null
        appendLine(if (photo && angles > 0) "Look at the ${angles + 1} attached photos of my meal and estimate its nutrition." else if (photo) "Look at the attached photo of my meal and estimate its nutrition." else "I have no photo of this meal. Estimate its nutrition from what I weighed and my note.")
        if (photo && angles > 0) appendLine(sameMeal(angles + 1))
        appendLine()
        append(weighed(weights, photo))
        appendLine()
        append(rules(photo, assumes, angles = angles))
        appendLine()
        appendLine("Return ONLY valid JSON in exactly this form, with no other text:")
        append("{" + (if (meal != null) """"meal":"${meal.name}",""" else "") + """"assumptions":"...","items":[${item(assumes)}]}""")
    }

    /** Several pictures of one meal, taken for its depth. */
    fun sameMeal(photos: Int) = "They show the same meal at the same time. The first one is the main view, usually from above, and the other${if (photos > 2) "s are" else " is"} from lower down, to show how deep and how high it is."

    /** What went on the scale and what didn't, and the note. */
    fun weighed(weights: MealWeights, photo: Boolean): String = buildString {
        if (weights.known.isEmpty()) { if (weights.reference == null) appendLine("I didn't weigh anything, so judge every weight ${if (photo) "from the photo" else "from my note"}.") }
        else {
            appendLine("I weighed these parts on a kitchen scale, cooked${if (photo) ", as they are in the photo" else ""}:")
            weights.known.forEach { (part, g) -> appendLine("- ${part.said.replaceFirstChar { it.uppercase() }}: ${fmt(g)} g") }
            appendLine("These weights are exact. Use them instead of judging by eye, even if the photo looks different. If a part has several items, split its weight between them so they add up to exactly that number.")
            val rest = MealPart.entries.filter { it != MealPart.OTHER && it !in weights.known }
            if (rest.isNotEmpty() && photo && weights.reference == null) appendLine("I didn't weigh any ${rest.joinToString(" or ") { it.said }}. If you see some, judge its weight from the photo and set its confidence to low or medium.")
        }
        weights.reference?.let { append(referencePrompt(it, weights.known.keys, photo)) }
        if (weights.note.isNotBlank()) appendLine("My note, which counts over what you see: ${weights.note.trim().replace(Regex("\\s+"), " ")}")
    }

    /**
     * For one food that's in the diary already, out of whatever else was on the plate. Its weight, if there is one, is in `meat`. With something in `left`
     * the question is about what was eaten, so the answer needs nothing taken off. `after` says there's a photo of what was left as well.
     */
    fun one(name: String, w: MealWeights, photo: Boolean, left: Waste = Waste(), after: Boolean = false, angles: Int = 0): String = buildString {
        val several = photo && angles > 0
        appendLine(if (several) "Look at the attached photos of my meal and estimate the nutrition of only this food in them: $name." else if (photo) "Look at the attached photo of my meal and estimate the nutrition of only this food in it: $name." else "I have no photo${if (after) " of it before I ate" else ""}. Estimate the nutrition of this food: $name.")
        if (several && after) appendLine("The first ${angles + 1} photos are from before I ate, and the last one shows what was left.")
        if (several) appendLine(sameMeal(angles + 1).let { if (after) it.replaceFirst("They", "The ones from before I ate") else it })
        else if (after) appendLine(if (photo) "The first photo is from before I ate, and the second one shows what was left." else "The attached photo shows what was left after I ate.")
        appendLine()
        val grams = w.meat?.takeIf { it > 0 }
        if (grams != null) appendLine("I weighed it on a kitchen scale, cooked${if (left.grams > 0) " and before I ate, with any bones in it" else ""}: ${fmt(grams)} g. That weight is exact, so use it instead of judging by eye.")
        else if (w.reference == null) appendLine("I didn't weigh it, so judge its weight ${if (photo) "from the photo" else "from what's usual and my note"}.")
        w.reference?.let { append(referencePrompt(it, if (grams != null) setOf(MealPart.MEAT) else emptySet(), photo, name)) }
        if (w.note.isNotBlank()) appendLine("My note, which counts over what you see: ${w.note.trim().replace(Regex("\\s+"), " ")}")
        if (left.grams > 0) {
            appendLine(when (left.kind) {
                WasteKind.BONES -> "After I ate, ${fmt(tenth(left.grams))} g was left: only bones, skin or shells that I didn't eat."
                WasteKind.FOOD -> "After I ate, ${fmt(tenth(left.grams))} g of food was left. Any bones are not in that weight."
                else -> "After I ate, everything left on the plate weighed ${fmt(tenth(left.grams))} g: bones, skin or shells together with food I didn't eat."
            })
            left.note?.takeIf { it.isNotBlank() }?.let { appendLine("What was left, in my words: ${it.trim().replace(Regex("\\s+"), " ")}") }
        }
        appendLine()
        append(rules(photo, true, only = true, left = left, served = grams, angles = angles))
        appendLine()
        appendLine("Return ONLY valid JSON in exactly this form, with no other text:")
        append("""{"assumptions":"...","items":[${item(true)}]}""")
    }

    fun rules(photo: Boolean, eachAssumes: Boolean, only: Boolean = false, left: Waste = Waste(), served: Double? = null, angles: Int = 0): String = buildString {
        appendLine("Rules:")
        if (only) {
            appendLine("- Answer with exactly one item, for this food. Leave out everything else on the plate.")
            if (photo) appendLine("- Look for visible fat, skin, breading, frying oil, and how thick or oily the sauce is, and count them.")
        } else if (photo) {
            appendLine("- List each separate food in the photo as its own item. Don't add food you can't see, unless my note says it's there.")
            appendLine("- Look for visible fat, skin, breading, frying oil, and how thick or oily the sauce or broth is, and count them.")
        } else appendLine("- List each separate food in my note as its own item, and add nothing that isn't in it.")
        // From straight above, a deep bowl and a flat plate look the same
        if (photo && served == null) appendLine(if (angles > 0) "- For what I didn't weigh, work out the volume before the weight: use the photos from lower down to see how deep the bowl or plate is, how full it is and how high the food is piled. Count each food once, even if it's in every photo."
            else "- For what I didn't weigh, think about how deep the bowl or plate is and how high the food is piled before you judge the weight. If the photo doesn't show that, use what's usual for that kind of dish and set the confidence to low.")
        // The bones get a number of their own, so weighing them later can't take them off a second time
        if (left.grams > 0) {
            val exactly = if (served == null || left.kind == WasteKind.FOOD) "" else ", exactly ${fmt(tenth((served - left.grams).coerceAtLeast(0.0)))}"
            appendLine("- grams is only what I ate$exactly. calories are kcal, and protein, carbs and fat are grams, all for just that. What was left is already off by then, so don't take it off again. Calories have to agree with the macros.")
            appendLine("- inedible is how many grams of the portion before I ate were bones, shells or skin I don't eat, and 0 if there were none.")
        } else {
            appendLine("- grams is the whole cooked weight, with any bones, shells or pits in it. inedible is how many of those grams are bones, shells, pits or anything my note says I don't eat, and 0 if there's none. Skin is food unless my note says I don't eat it.")
            appendLine("- calories are kcal, and protein, carbs and fat are grams, all only for the part that can be eaten, which is grams minus inedible. Calories have to agree with the macros.")
        }
        // Counted first and multiplied after, because a single dumpling is easier to know than a plate of them
        val all = if (left.grams > 0) "what I ate" else "the whole portion"
        appendLine("- $AI_NUTRIENT_RULE")
        appendLine("- unitLabel is what I'd count this food in, for one of them: \"pc\" for things that come in pieces, such as dumplings, nuggets, cookies or spring rolls, or their own word if they have one, such as \"slice\", \"wing\", \"egg\" or \"taco\". For what's poured, spooned or scooped it's \"tbsp\", \"cup\", \"scoop\" or \"bowl\". Never grams or ml, and \"\" if nothing fits.")
        appendLine("- estimatedCount is how many of those there are in $all, and gramsPerUnit what one weighs on average. Together they make up grams. caloriesPerUnit, proteinPerUnit, carbsPerUnit and fatPerUnit are for one, to one decimal. Work out one first, and then $all.")
        appendLine("- countToLog is how many to write down. That's estimatedCount, unless my note says something else: \"per 1 pc\" or \"per slice\" means 1, and \"3 pcs\" or \"I ate 3 pcs\" means 3. If my note names a unit, use that one. Every other number stays for $all.")
        appendLine("- otherUnits is up to 2 more units that make sense, each with the grams of one, such as \"plate = 216\" and \"cup = 140\". Leave that list empty if there are none.")
        appendLine(if (eachAssumes) "- assumptions: for each item, under 15 words on what you assumed, such as \"Braised pork shoulder, fat trimmed\"."
            else "- assumptions: one or two short sentences on what you assumed, such as \"Braised pork shoulder, fat trimmed. Broth is thin.\"")
        appendLine("- If ${if (photo) "the photo is missing or shows" else "my note names"} no food, return an empty items list and say why in assumptions.")
    }

    fun item(eachAssumes: Boolean) = """{"name":"","category":"meat|veg|sauce|other","unitLabel":"","estimatedCount":0,"gramsPerUnit":0,"caloriesPerUnit":0,"proteinPerUnit":0,"carbsPerUnit":0,"fatPerUnit":0,"grams":0,"inedible":0,"calories":0,"protein":0,"carbs":0,"fat":0,$AI_NUTRIENT_FORM,"countToLog":0,"otherUnits":[],"confidence":"high|medium|low"""" + (if (eachAssumes) ""","assumptions":""""" else "") + "}"

    /** For an answer that couldn't be read. It goes in the same chat, so the photo isn't needed again. */
    fun repair(problem: String): String = "Your last answer couldn't be used: $problem\n" +
        "Send the same meal again as ONLY valid JSON, with no other text, no comments, plain numbers without units, and every bracket closed, in exactly this form:\n" +
        """{"meal":"Lunch","assumptions":"...","items":[${item(false)}]}"""
}

/** The same shape as a schema, so an AI that knows schemas can't answer with anything else. */
fun mealSchema(): JSONObject {
    fun type(name: String) = JSONObject().put("type", name)
    fun oneOf(vararg names: String) = type("string").put("enum", JSONArray(names.toList()))
    val item = JSONObject().put("name", type("string")).put("category", oneOf("meat", "veg", "sauce", "other")).put("unitLabel", type("string"))
    listOf("estimatedCount", "gramsPerUnit", "caloriesPerUnit", "proteinPerUnit", "carbsPerUnit", "fatPerUnit", "grams", "inedible", "calories", "protein", "carbs", "fat", "countToLog").forEach { item.put(it, type("number").put("minimum", 0)) }
    // As text, because a list with objects in it looks like a finished food when an answer stops partway
    item.put("otherUnits", type("array").put("items", type("string")))
    val more = JSONObject().also { o -> AI_NUTRIENTS.forEach { o.put(it.key, type("number")) } }
    item.put("nutrients", type("object").put("properties", more).put("required", JSONArray(AI_NUTRIENTS.map { it.key })))
    item.put("confidence", oneOf("high", "medium", "low")).put("assumptions", type("string"))
    return type("object").put("properties", JSONObject().put("assumptions", type("string"))
        .put("items", type("array").put("items", type("object").put("properties", item).put("required", JSONArray(item.keys().asSequence().toList()))))).put("required", JSONArray(listOf("assumptions", "items")))
}

enum class Confidence { High, Medium, Low }

/** One food in a photographed meal. `basis` says how its weight came about, and `typed` marks a row you added yourself. */
data class MealItem(val key: Int, val name: String, val part: MealPart, val grams: Double, val macros: Macros, val confidence: Confidence, val assumptions: String = "", val basis: WeightBasis? = null, val typed: Boolean = false,
    /** What was left of `grams` after eating, and what that was. */
    val waste: Double = 0.0, val wasteNote: String? = null, val wasteKind: WasteKind? = null,
    /** How much of `grams` is bones that `macros` already leave out. Null when the AI didn't say. */
    val inedible: Double? = null,
    /** What it can be counted in, and which of those it is. Without one it's in grams. */
    val servings: List<Serving> = emptyList(), val unit: FoodUnit = FoodUnit.GRAM, val counted: String? = null,
    /** What everything in the photo weighs, when only some of it is logged. That's what a weight from the scale is for. */
    val whole: Double? = null,
    /** The AI's estimate of other nutrients for one gram that can be eaten, so they follow the weight like everything else. */
    val each: Nutrition = emptyMap()) {
    /** For the whole portion, bones left out. */
    val nutrition: Nutrition get() = each.scaledBy((grams - (inedible ?: 0.0)).coerceAtLeast(0.0))
    val serving get() = if (unit == FoodUnit.SERVING) servings.firstOrNull { it.label == counted } else null
    val size get() = Size(if (serving == null && unit == FoodUnit.SERVING) FoodUnit.GRAM else unit, serving)
    val amount get() = grams / size.grams
    /** The numbers of one piece, slice or cup. */
    val one: Macros? get() = serving?.let { if (grams > 0) macros * (it.grams / grams) else null }
    /** The same food in another unit, and still as much of it. */
    fun inUnit(s: Size) = copy(unit = s.unit, counted = s.serving?.label)
    /** More or fewer of them. What one is stays as it was. */
    fun amounting(count: Double): MealItem = (count * size.grams).let { g -> if (g <= 0) this else if (grams <= 0) copy(grams = g) else copy(grams = g, macros = macros * (g / grams), inedible = inedible?.times(g / grams), whole = whole ?: grams) }
    val left get() = Waste(waste, wasteNote, grams, wasteKind, inedible)
    val net get() = netGrams(grams, left)!!
    val eaten get() = macros * eatenShare(grams, left)
    fun leaving(w: Waste) = copy(waste = w.grams, wasteNote = w.note, wasteKind = w.kind, inedible = w.inedible)
    /** Judged by eye, with neither a scale nor a reference. */
    val guessed get() = basis == null && !typed
    /** The same pieces, weighing something else. There are as many as before, so each one weighs more or less. */
    private fun heavier(g: Double): MealItem = (g / grams).let { x -> copy(grams = g, whole = whole?.times(x), servings = servings.map { if (it.measure) it else it.copy(grams = it.grams * x) }) }
    /** A better weight for what's there. Everything follows it in proportion. */
    fun withGrams(g: Double): MealItem = if (g <= 0) this else if (grams <= 0) copy(grams = g) else heavier(g).copy(macros = macros * (g / grams), inedible = inedible?.times(g / grams))
    fun plusBones(): MealItem = heavier(grams + (inedible ?: 0.0))
    /** Some answers put the bones next to the weight instead of in it. */
    fun withBonesIn(): MealItem = if (inedible != null && inedible >= grams) plusBones() else this
    /** Held to the scale. When the answer only fits with its bones added, they're added, and numbers that never covered them stay as they are. */
    fun weighed(g: Double): MealItem = if (bonesBeside(grams, inedible ?: 0.0, g)) plusBones().withGrams(g) else withGrams(g)
    /** The calories and the macros tell different stories. */
    val odd get() = abs(macros.kcal - macros.fromMacros) > maxOf(40.0, macros.kcal * 0.3) || (grams > left.bones && macros.kcal / (grams - left.bones) > 9.1)
}

/** Whether a weight from the scale is what the AI said plus the bones, and not what it said. */
private fun bonesBeside(grams: Double, bones: Double, weighed: Double) = bones > 0 && abs(grams + bones - weighed) <= weighed * 0.03 && abs(grams - weighed) > weighed * 0.03

data class MealReading(val items: List<MealItem>, val meal: Meal? = null, val assumptions: String = "", val warnings: List<String> = emptyList(), val cutOff: Boolean = false,
    /** Something this app has to say about how the answer came about, such as that only one of the photos could be used. */
    val notice: String? = null)

/** Reads an answer in the agreed form. Throws MealProblem rather than filling in anything that's missing. */
fun readMeal(text: String): MealReading = mealObject(text).let { o -> readMealObject(o.optJSONArray("meals")?.takeIf { !o.has("items") && it.length() == 1 }?.optJSONObject(0) ?: o) }

fun readMealObject(o: JSONObject): MealReading {
    val list = o.optJSONArray("items") ?: throw MealProblem("It has no \"items\" list.")
    val said = o.optString("assumptions").trim().take(300)
    if (list.length() == 0) throw NoFood("No food was found in the photo." + if (said.isEmpty()) "" else " It said: $said")
    val items = (0 until list.length()).map { i ->
        val x = list.optJSONObject(i) ?: throw MealProblem("Item ${i + 1} isn't in the right form.")
        val name = x.optString("name").trim().take(80)
        if (name.isEmpty()) throw MealProblem("Item ${i + 1} has no name.")
        fun number(key: String): Double {
            if (!x.has(key) || x.isNull(key)) throw MealProblem("$name has no $key.")
            // "120 g" is close enough, "about a cup" isn't
            val v = (x.get(key) as? Number)?.toDouble() ?: Regex("^\\s*(\\d+(?:[.,]\\d+)?)\\s*(?:g|grams|kcal|cal)?\\s*$").find(x.optString(key))?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
            if (v == null || v.isNaN() || v < 0 || v > 20_000) throw MealProblem("$name has $key that isn't a usable number.")
            return v
        }
        val grams = number("grams")
        val macros = Macros(number("calories"), number("protein"), number("carbs"), number("fat"))
        if (grams <= 0) throw MealProblem("$name has no weight.")
        if (macros.kcal == 0.0 && macros.fromMacros > 20) throw MealProblem("$name has macros but no calories.")
        MealItem(i, name, partOf(x.optString("category")), grams, macros, when (x.optString("confidence").lowercase()) { "high" -> Confidence.High; "low" -> Confidence.Low; else -> Confidence.Medium }, x.optString("assumptions").trim().take(160),
            // Only this app writes these, for meals waiting to be checked
            basis = WeightBasis.entries.firstOrNull { it.name == x.optString("basis") }, typed = x.optBoolean("typed"),
            waste = x.optDouble("waste", 0.0).takeIf { it in 0.0..20_000.0 } ?: 0.0, wasteNote = if (x.isNull("wasteNote")) null else x.optString("wasteNote").trim().take(60).ifEmpty { null },
            wasteKind = WasteKind.entries.firstOrNull { it.name == x.optString("wasteKind") },
            // Answers to older prompts don't have it. That isn't the same as no bones.
            inedible = if (!x.has("inedible") || x.isNull("inedible")) null else try { number("inedible") } catch (e: MealProblem) { null }).let { item ->
            val eatable = (grams - (item.inedible ?: 0.0)).let { if (it > 0) it else grams }
            item.copy(each = saidNutrients(x.optJSONObject("nutrients"), eatable).scaledBy(1 / eatable)) }.counting(x)
    }
    val notice = if (o.isNull("appNotice")) null else o.optString("appNotice").trim().take(300).ifEmpty { null }
    return MealReading(items, Meal.entries.firstOrNull { it.name.equals(o.optString("meal").trim(), ignoreCase = true) || it.name.dropLast(1).equals(o.optString("meal").trim(), ignoreCase = true) }, said,
        listOfNotNull(CUT_OFF.takeIf { o.optBoolean("cutOff") }, notice), o.optBoolean("cutOff"), notice)
}

const val CUT_OFF = "The answer stopped partway, so only the foods before that are here. Add what's missing."

private fun partOf(text: String): MealPart = text.lowercase().let { t -> when {
    "meat" in t || "protein" in t || "fish" in t -> MealPart.MEAT
    "veg" in t -> MealPart.VEG
    "sauce" in t || "soup" in t || "broth" in t -> MealPart.SAUCE
    else -> MealPart.OTHER
} }

/** Holds the answer to the scale: each weighed part is scaled to add up to exactly what was weighed, macros included. Says so when a weighed part is missing. */
fun holdToScale(reading: MealReading, weights: MealWeights): MealReading {
    val said = reading.items.map { it.withBonesIn() }
    // The scale had everything on it, also when only one piece of it is logged
    fun MealItem.all() = whole ?: grams
    fun List<MealItem>.bones() = sumOf { (it.inedible ?: 0.0) * it.all() / it.grams }
    val beside = weights.known.filter { (part, g) -> said.filter { it.part == part }.let { l -> bonesBeside(l.sumOf { it.all() }, l.bones(), g) } }.keys
    val whole = said.map { if (it.part in beside) it.plusBones() else it }
    val sums = whole.groupBy { it.part }.mapValues { (_, items) -> items.sumOf { it.all() } }
    val items = whole.map { item ->
        val weighed = weights.known[item.part] ?: return@map item
        val sum = sums.getValue(item.part)
        if (abs(sum - weighed) < 0.5) item else item.withGrams(item.grams * weighed / sum)
    }
    return reading.copy(items = withBasis(items, weights), warnings = reading.warnings + missingParts(items, weights))
}

/** Marks how each weight came about. Nothing that wasn't on a scale is ever more than medium confidence, whatever the AI says. */
fun withBasis(items: List<MealItem>, weights: MealWeights): List<MealItem> = items.map { x ->
    if (x.typed) x else if (x.part in weights.known) x.copy(basis = WeightBasis.SCALE_GRAMS)
    else x.copy(basis = WeightBasis.REFERENCE_ESTIMATE.takeIf { weights.reference != null }, confidence = if (x.confidence == Confidence.High) Confidence.Medium else x.confidence)
}

fun missingParts(items: List<MealItem>, weights: MealWeights): List<String> =
    weights.known.filter { (part, _) -> items.none { it.part == part } }.map { (part, g) -> "Your ${fmt(g)} g of ${part.said} isn't in the answer. Add it by hand, or try again." }

/** The items in the same form an answer comes in, so a meal can be put aside and read again. */
fun mealJson(items: List<MealItem>, assumptions: String, cutOff: Boolean = false, notice: String? = null): String = JSONObject().put("assumptions", assumptions).put("cutOff", cutOff).put("appNotice", notice).put("items", JSONArray(items.map { x ->
    JSONObject().put("name", x.name).put("category", x.part.key).put("grams", x.grams).put("calories", x.macros.kcal).put("protein", x.macros.protein).put("carbs", x.macros.carbs).put("fat", x.macros.fat)
        .put("confidence", x.confidence.name.lowercase()).put("assumptions", x.assumptions).put("basis", x.basis?.name).put("typed", x.typed).put("waste", x.waste).put("wasteNote", x.wasteNote)
        .put("wasteKind", x.wasteKind?.name).put("inedible", x.inedible)
        .put("nutrients", x.nutrition.json()?.let { JSONObject(it) })
        .put("servings", JSONArray(servingsJson(x.servings) ?: "[]")).put("unit", x.unit.name).put("counted", x.counted).put("whole", x.whole) })).toString()

/** What was eaten, without bones and leftovers. */
fun mealTotal(items: List<MealItem>): Macros = items.map { it.eaten }.total()

/** The reviewed items as diary entries, with what was assumed kept as a note. `said` is what you typed along with the meal. */
fun mealEntries(items: List<MealItem>, source: FoodSource, date: String, meal: Meal, now: Long, photo: String? = null, said: String = ""): List<FoodLogEntry> = items.map { x ->
    FoodLogEntry(date = date, meal = meal, name = x.name, source = source, amount = if (x.size.unit == FoodUnit.GRAM) tenth(x.grams) else x.amount, unit = x.size.unit, amountText = x.amountText, grams = x.grams,
        kcal = x.macros.kcal, protein = x.macros.protein, carbs = x.macros.carbs, fat = x.macros.fat, note = x.assumptions, at = now,
        basis = x.basis, confidence = x.confidence.takeIf { !x.typed }, localImageUri = photo, mealNote = said.trim().take(300).ifEmpty { null }, servings = servingsJson(x.servings), counted = x.serving?.label, nutrients = x.nutrition.json()).withWaste(x.left) }

/** "5 pcs (90 g)", or just "90 g". */
val MealItem.amountText: String get() = serving?.let { countText(amount, it) } ?: "${fmt(tenth(grams))} g"

fun mealIngredients(items: List<MealItem>): List<RecipeIngredient> = items.mapIndexed { i, x ->
    RecipeIngredient(recipeId = 0, position = i, name = x.name, amountText = if (x.left.uneaten > 0) "${fmt(tenth(x.net))} g" else x.amountText, grams = x.net, kcal = x.eaten.kcal, protein = x.eaten.protein, carbs = x.eaten.carbs, fat = x.eaten.fat, nutrients = x.nutrition.scaledBy(eatenShare(x.grams, x.left)).json(), guessed = !x.typed) }

/** "Pork Adobo and Bok Choy" */
fun mealName(items: List<MealItem>): String = items.sortedByDescending { it.eaten.kcal }.take(3).map { it.name }.let { n -> if (n.size < 2) n.joinToString() else n.dropLast(1).joinToString(", ") + " and " + n.last() }.take(80)

// ---- The photo ----

/**
 * The turn, clockwise in degrees, and then the mirroring that put a picture the right way up, from the orientation its camera noted. The turn is made in
 * the pixels themselves and the note is dropped, so no screen or AI can show the picture sideways.
 */
fun upright(orientation: Int): Pair<Int, Boolean> = when (orientation) { 2 -> 0 to true; 3 -> 180 to false; 4 -> 180 to true; 5 -> 90 to true; 6 -> 90 to false; 7 -> 270 to true; 8 -> 270 to false; else -> 0 to false }

/** The main picture and up to two more angles. More hardly help, and every one makes the answer slower. */
const val MOST_PHOTOS = 3
private const val ANGLE_SIZE = 1024

/** The picture being scanned, kept small and without its location or other details. Gone once the meal is logged. */
object MealPhoto {
    /** Where the camera puts a picture, by which one of the meal it is. */
    fun camera(c: Context, n: Int = 1) = File(c.cacheDir, "meal").apply { mkdirs() }.resolve(if (n == 1) "camera.jpg" else "camera_$n.jpg")
    fun file(c: Context) = File(c.cacheDir, "meal").apply { mkdirs() }.resolve("meal.jpg")
    /** The meal from another angle, for its depth: 2 and 3, after the main picture. */
    fun angle(c: Context, n: Int) = File(c.cacheDir, "meal").apply { mkdirs() }.resolve("meal_$n.jpg")
    fun angles(c: Context): List<File> = (2..MOST_PHOTOS).map { angle(c, it) }.filter { it.exists() }
    /** Leaves no gap, so the next picture always goes after the last one. */
    fun dropAngle(c: Context, f: File) { f.delete(); angles(c).forEachIndexed { i, x -> angle(c, i + 2).let { if (it != x) x.renameTo(it) } } }
    /** What was left on the plate, for a second estimate. */
    fun after(c: Context) = File(c.cacheDir, "meal").apply { mkdirs() }.resolve("after.jpg")

    /** At most 1,280 px on the long side, the right way up. That's plenty to recognize food, and usually under 300 KB. */
    suspend fun save(c: Context, uri: Uri, into: File = file(c), most: Int = 1280) = withContext(Dispatchers.IO) {
        fun open() = c.contentResolver.openInputStream(uri) ?: throw IOException("no picture")
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, size) }
        var sample = 1
        while (maxOf(size.outWidth, size.outHeight) / (sample * 2) >= most) sample *= 2
        val image = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: throw IOException("not a picture")
        val (turn, mirror) = open().use { upright(ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) }
        val scale = minOf(1f, most.toFloat() / maxOf(image.width, image.height))
        val ready = Bitmap.createBitmap(image, 0, 0, image.width, image.height, Matrix().apply { postRotate(turn.toFloat()); postScale(if (mirror) -scale else scale, scale) }, true)
        into.outputStream().use { ready.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        if (uri.scheme == "file") uri.path?.let { p -> (1..MOST_PHOTOS).map { camera(c, it) }.firstOrNull { it.path == p }?.delete() }
    }
    /** Another angle only has to show the depth, so it's kept smaller. Three pictures together stay well under what the strictest free tier takes. */
    suspend fun saveAngle(c: Context, uri: Uri, into: File) = save(c, uri, into, ANGLE_SIZE)
    /** What came from the camera or the gallery: a new main picture with any other angles after it, or with `more` only further angles. A new main picture may be of something else, so the old angles go with the old one. */
    suspend fun take(c: Context, uris: List<Uri>, more: Boolean) {
        if (!more) { save(c, uris.first()); angles(c).forEach { it.delete() } }
        for (uri in if (more) uris else uris.drop(1)) (angles(c).size + 2).let { n -> if (n <= MOST_PHOTOS) saveAngle(c, uri, angle(c, n)) }
    }
    fun clear(c: Context) { file(c).delete(); after(c).delete(); for (n in 1..MOST_PHOTOS) { camera(c, n).delete(); if (n > 1) angle(c, n).delete() } }
}

fun Macros.short() = "${kcal.roundToInt()} kcal, P ${protein.roundToInt()} g, C ${carbs.roundToInt()} g, F ${fat.roundToInt()} g"
