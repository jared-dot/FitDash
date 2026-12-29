package com.example.fitdash

import android.content.Context
import org.json.JSONObject

/*
 * Everything beyond calories and the three macros. A food only lists what its source really said. Something that isn't listed is unknown, which is never the same
 * as zero, so totals always say how many of the day's foods they rest on.
 */

enum class Aim(val label: String) { MIN("At least"), MAX("At most"), RANGE("Between"), INFO("Just show it") }

/**
 * `daily` is the FDA's Daily Value for adults (21 CFR 101.9), which is only a starting point for your own goal. `off` is the name in Open Food Facts, which always
 * counts in grams, and `usda` the numbers USDA has for it, best one first.
 */
enum class Nutrient(val label: String, val unit: String, val group: String, val daily: Double?, val aim: Aim, val off: String, vararg val usda: Int) {
    FIBER("Fiber", "g", "Carbs", 28.0, Aim.MIN, "fiber", 1079), SUGAR("Total Sugars", "g", "Carbs", null, Aim.INFO, "sugars", 2000, 1063), ADDED("Added Sugars", "g", "Carbs", 50.0, Aim.MAX, "added-sugars", 1235),
    SATURATED("Saturated Fat", "g", "Fats", 20.0, Aim.MAX, "saturated-fat", 1258), MONO("Monounsaturated Fat", "g", "Fats", null, Aim.INFO, "monounsaturated-fat", 1292), POLY("Polyunsaturated Fat", "g", "Fats", null, Aim.INFO, "polyunsaturated-fat", 1293),
    TRANS("Trans Fat", "g", "Fats", null, Aim.INFO, "trans-fat", 1257), CHOLESTEROL("Cholesterol", "mg", "Fats", 300.0, Aim.MAX, "cholesterol", 1253),
    SODIUM("Sodium", "mg", "Minerals", 2300.0, Aim.MAX, "sodium", 1093), POTASSIUM("Potassium", "mg", "Minerals", 4700.0, Aim.MIN, "potassium", 1092), CALCIUM("Calcium", "mg", "Minerals", 1300.0, Aim.MIN, "calcium", 1087),
    IRON("Iron", "mg", "Minerals", 18.0, Aim.MIN, "iron", 1089), MAGNESIUM("Magnesium", "mg", "Minerals", 420.0, Aim.MIN, "magnesium", 1090), ZINC("Zinc", "mg", "Minerals", 11.0, Aim.MIN, "zinc", 1095),
    PHOSPHORUS("Phosphorus", "mg", "Minerals", 1250.0, Aim.INFO, "phosphorus", 1091), SELENIUM("Selenium", "mcg", "Minerals", 55.0, Aim.INFO, "selenium", 1103), COPPER("Copper", "mg", "Minerals", 0.9, Aim.INFO, "copper", 1098),
    VITAMIN_A("Vitamin A", "mcg", "Vitamins", 900.0, Aim.MIN, "vitamin-a", 1106), VITAMIN_C("Vitamin C", "mg", "Vitamins", 90.0, Aim.MIN, "vitamin-c", 1162), VITAMIN_D("Vitamin D", "mcg", "Vitamins", 20.0, Aim.MIN, "vitamin-d", 1114),
    VITAMIN_E("Vitamin E", "mg", "Vitamins", 15.0, Aim.MIN, "vitamin-e", 1109), VITAMIN_K("Vitamin K", "mcg", "Vitamins", 120.0, Aim.MIN, "vitamin-k", 1185),
    B1("Thiamin (B1)", "mg", "Vitamins", 1.2, Aim.MIN, "vitamin-b1", 1165), B2("Riboflavin (B2)", "mg", "Vitamins", 1.3, Aim.MIN, "vitamin-b2", 1166), B3("Niacin (B3)", "mg", "Vitamins", 16.0, Aim.MIN, "vitamin-pp", 1167),
    B5("Pantothenic Acid (B5)", "mg", "Vitamins", 5.0, Aim.INFO, "pantothenic-acid", 1170), B6("Vitamin B6", "mg", "Vitamins", 1.7, Aim.MIN, "vitamin-b6", 1175), B12("Vitamin B12", "mcg", "Vitamins", 2.4, Aim.MIN, "vitamin-b12", 1178),
    FOLATE("Folate", "mcg", "Vitamins", 400.0, Aim.MIN, "vitamin-b9", 1190, 1177), CHOLINE("Choline", "mg", "Vitamins", 550.0, Aim.INFO, "choline", 1180), CAFFEINE("Caffeine", "mg", "Other", null, Aim.INFO, "caffeine", 1057);

    val key = name.lowercase()
    /** How many of its units a gram has. */
    val perGram get() = when (unit) { "mg" -> 1_000.0; "mcg" -> 1_000_000.0; else -> 1.0 }
    fun text(x: Double) = "${fmt(if (x >= 100) Math.round(x).toDouble() else if (x >= 1) tenth(x) else Math.round(x * 100) / 100.0)} $unit"
    /** More than this in 100 g can only be a typing mistake in the database. */
    val possible get() = 100 * perGram
}

typealias Nutrition = Map<Nutrient, Double>

private val byKey = Nutrient.entries.associateBy { it.key }

fun readNutrition(text: String?): Nutrition = if (text.isNullOrBlank()) emptyMap() else runCatching {
    val o = JSONObject(text)
    o.keys().asSequence().mapNotNull { k -> byKey[k]?.let { n -> o.optDouble(k).takeIf { !it.isNaN() && it >= 0 }?.let { n to it } } }.toMap()
}.getOrDefault(emptyMap())

fun Nutrition.json(): String? = if (isEmpty()) null else JSONObject().also { o -> forEach { (n, x) -> o.put(n.key, Math.round(x * 10_000) / 10_000.0) } }.toString()
fun Nutrition.scaledBy(x: Double): Nutrition = mapValues { it.value * x }

/** What an amount of this food has, in the form the diary keeps. */
fun FoodItem.nutrientsIn(amount: Double, unit: FoodUnit): String? = readNutrition(nutrients).scaledBy(if (perServing) amount else (grams(amount, unit) ?: 0.0) / 100).json()
/** What was eaten of it, without bones and leftovers. */
val FoodLogEntry.nutrition: Nutrition get() = readNutrition(nutrients).scaledBy(eatenShare(served, waste))

/** Several foods together. Only what every one of them lists, because a sum with a gap in it would look like the whole. */
fun sumKnown(all: List<Nutrition>): Nutrition = if (all.isEmpty()) emptyMap() else all.first().keys.filter { n -> all.all { n in it } }.associateWith { n -> all.sumOf { it.getValue(n) } }

fun offNutrition(o: JSONObject): Nutrition = Nutrient.entries.mapNotNull { n -> o.optDouble("${n.off}_100g").takeIf { !it.isNaN() && it >= 0 }?.let { it * n.perGram }?.takeIf { it <= n.possible }?.let { n to it } }.toMap()
fun usdaNutrition(value: (Int) -> Double?): Nutrition = Nutrient.entries.mapNotNull { n -> n.usda.asList().firstNotNullOfOrNull { value(it) }?.takeIf { it <= n.possible }?.let { n to it } }.toMap()

/** What an AI is asked for next to the macros. More than these it can only make up. */
val AI_NUTRIENTS = listOf(Nutrient.FIBER, Nutrient.SUGAR, Nutrient.SATURATED, Nutrient.CHOLESTEROL, Nutrient.SODIUM, Nutrient.POTASSIUM, Nutrient.CALCIUM, Nutrient.IRON)
/** The empty form of it, as it goes into a prompt. */
val AI_NUTRIENT_FORM = AI_NUTRIENTS.joinToString(",", "\"nutrients\":{", "}") { "\"${it.key}\":0" }
const val AI_NUTRIENT_RULE = "nutrients are for the same amount as calories: fiber, sugar and saturated fat in grams, and cholesterol, sodium, potassium, calcium and iron in mg. Give your best estimate, and -1 for one you can't judge."
/** Reads what an answer says. Negative, missing or impossible numbers are left out, so they count as unknown and not as zero. */
fun saidNutrients(o: JSONObject?, grams: Double?): Nutrition = if (o == null) emptyMap() else Nutrient.entries.mapNotNull { n -> o.optDouble(n.key).takeIf { !it.isNaN() && it >= 0 && it <= (grams?.takeIf { g -> g > 0 } ?: 3000.0) * n.perGram }?.let { n to it } }.toMap()

// ---- A day's totals ----

/** `known` of the day's `of` foods say how much of it they have, and `guessed` is the part of it that an AI estimated. */
data class NutrientTotal(val value: Double, val known: Int, val of: Int, val guessed: Double = 0.0) {
    val whole get() = known == of
    /** At least a tenth of it is an estimate, so it's shown with a sign for "about". */
    val about get() = guessed > 0 && guessed >= value * 0.1
}

fun nutrientTotals(entries: List<FoodLogEntry>): Map<Nutrient, NutrientTotal> {
    val lists = entries.map { it.nutrition to it.guessed }
    return Nutrient.entries.mapNotNull { n -> lists.mapNotNull { (l, ai) -> l[n]?.let { it to ai } }.takeIf { it.isNotEmpty() }?.let { all -> n to NutrientTotal(all.sumOf { it.first }, all.size, entries.size, all.filter { it.second }.sumOf { it.first }) } }.toMap()
}

/** Which foods something came from, most first. The same food at two meals is one row with both entries. */
data class Contribution(val name: String, val value: Double, val share: Double, val entries: List<FoodLogEntry>)

fun contributions(entries: List<FoodLogEntry>, value: (FoodLogEntry) -> Double?): List<Contribution> {
    val each = entries.mapNotNull { e -> value(e)?.takeIf { it > 0 }?.let { e to it } }
    val total = each.sumOf { it.second }.takeIf { it > 0 } ?: return emptyList()
    return each.groupBy { it.first.name.lowercase() }.map { (_, l) -> l.sumOf { it.second }.let { Contribution(l.first().first.name, it, it / total, l.map { x -> x.first }) } }.sortedByDescending { it.value }
}

// ---- Goals ----

data class NutrientGoal(val aim: Aim, val low: Double? = null, val high: Double? = null, val shown: Boolean = true) {
    /** Whether a total is where you want it. Null when there's nothing to compare with. */
    fun met(x: Double): Boolean? = when (aim) { Aim.MIN -> low?.let { x >= it }; Aim.MAX -> high?.let { x <= it }; Aim.RANGE -> if (low == null && high == null) null else (low == null || x >= low) && (high == null || x <= high); Aim.INFO -> null }
    val target get() = when (aim) { Aim.MIN -> low; Aim.MAX -> high; Aim.RANGE -> high ?: low; Aim.INFO -> null }
    fun text(n: Nutrient) = when (aim) {
        Aim.MIN -> low?.let { "at least ${n.text(it)}" }; Aim.MAX -> high?.let { "at most ${n.text(it)}" }
        Aim.RANGE -> if (low != null && high != null) "${fmt(low)} to ${n.text(high)}" else null
        Aim.INFO -> null
    }
}

/** Shown from the start. The rest can be switched on. */
private val first = setOf(Nutrient.FIBER, Nutrient.SUGAR, Nutrient.ADDED, Nutrient.SATURATED, Nutrient.CHOLESTEROL, Nutrient.SODIUM, Nutrient.POTASSIUM, Nutrient.CALCIUM, Nutrient.IRON, Nutrient.MAGNESIUM, Nutrient.ZINC,
    Nutrient.VITAMIN_A, Nutrient.VITAMIN_C, Nutrient.VITAMIN_D, Nutrient.B12, Nutrient.FOLATE)

fun usualGoal(n: Nutrient) = NutrientGoal(n.aim, n.daily.takeIf { n.aim == Aim.MIN }, n.daily.takeIf { n.aim == Aim.MAX }, n in first)

fun readGoals(text: String?): Map<Nutrient, NutrientGoal> {
    val o = runCatching { JSONObject(text!!) }.getOrNull()
    return Nutrient.entries.associateWith { n ->
        val g = o?.optJSONObject(n.key) ?: return@associateWith usualGoal(n)
        fun num(k: String) = g.optDouble(k).takeIf { !it.isNaN() && it >= 0 }
        NutrientGoal(Aim.entries.firstOrNull { it.name == g.optString("aim") } ?: n.aim, num("low"), num("high"), g.optBoolean("shown", true))
    }
}
fun writeGoals(all: Map<Nutrient, NutrientGoal>): String = JSONObject().also { o -> all.forEach { (n, g) -> if (g != usualGoal(n)) o.put(n.key, JSONObject().put("aim", g.aim.name).put("low", g.low).put("high", g.high).put("shown", g.shown)) } }.toString()
fun nutrientGoals(c: Context) = readGoals(prefs(c).getString("nutrient_goals", null))
fun saveNutrientGoals(c: Context, all: Map<Nutrient, NutrientGoal>) = prefs(c).edit().putString("nutrient_goals", writeGoals(all)).apply()

/**
 * Nutrients that were under their minimum on most of the days that say enough about them. It's a pattern in what was logged, and nothing about anyone's health.
 * A day only counts when at least three quarters of its foods list the nutrient.
 */
fun lowPatterns(days: Map<String, List<FoodLogEntry>>, goals: Map<Nutrient, NutrientGoal>): List<Pair<Nutrient, Pair<Int, Int>>> {
    val totals = days.values.filter { it.isNotEmpty() }.map { nutrientTotals(it) }
    return goals.filterValues { it.aim == Aim.MIN && it.low != null }.mapNotNull { (n, g) ->
        val told = totals.mapNotNull { it[n] }.filter { it.known * 4 >= it.of * 3 }
        val low = told.count { it.value < g.low!! * 0.7 }
        if (told.size >= 4 && low * 3 >= told.size * 2) n to (low to told.size) else null
    }.sortedByDescending { it.second.first }
}

// ---- Food quality ----

/** `level` is 1 for good, 0 for neither and -1 for something to keep an eye on. */
data class Quality(val label: String, val value: String, val level: Int)

const val QUALITY_NOTE = "Each line compares this food with its own calories, so a large and a small portion get the same answer.\n\n" +
    "Protein: high from 20% of the calories, a source from 12%. Fiber: high from 3 g per 100 kcal, a source from 1.5 g. Those are the limits the EU sets for claims on packages.\n\n" +
    "Added sugar and saturated fat: a lot from 10% of the calories, which is the most the US Dietary Guidelines advise for a whole day. Sodium: a lot from 230 mg per 100 kcal, twice what 2,300 mg over 2,000 kcal comes to.\n\n" +
    "Vitamins and minerals: how many reach 10% of their Daily Value in 100 kcal.\n\nA line is missing when the food's source doesn't say. This is about one food's numbers. It isn't a grade, and it isn't medical advice."

fun foodQuality(f: FoodItem): List<Quality> {
    if (f.kcal < 5) return emptyList()
    val n = readNutrition(f.nutrients)
    val per = 100 / f.kcal
    fun energy(grams: Double, each: Int) = grams * each / f.kcal
    fun percent(x: Double) = "${Math.round(x * 100)}% of calories"
    val vitamins = n.filterKeys { it.group in setOf("Vitamins", "Minerals") && it != Nutrient.SODIUM && it.daily != null }
    return listOfNotNull(
        f.protein?.let { energy(it, 4) }?.let { Quality(if (it >= .2) "High in protein" else if (it >= .12) "Source of protein" else "Low in protein", percent(it), if (it >= .12) 1 else 0) },
        n[Nutrient.FIBER]?.let { it * per }?.let { Quality(if (it >= 3) "High in fiber" else if (it >= 1.5) "Source of fiber" else "Low in fiber", "${fmt(tenth(it))} g per 100 kcal", if (it >= 1.5) 1 else 0) },
        n[Nutrient.ADDED]?.let { energy(it, 4) }?.let { Quality(if (it >= .1) "A lot of added sugar" else "Little added sugar", percent(it), if (it >= .1) -1 else 1) },
        n[Nutrient.SATURATED]?.let { energy(it, 9) }?.let { Quality(if (it >= .1) "A lot of saturated fat" else "Little saturated fat", percent(it), if (it >= .1) -1 else 1) },
        n[Nutrient.SODIUM]?.let { it * per }?.let { Quality(if (it >= 230) "A lot of sodium" else if (it > 115) "Some sodium" else "Little sodium", "${Math.round(it)} mg per 100 kcal", if (it >= 230) -1 else if (it > 115) 0 else 1) },
        if (vitamins.size < 4) null else vitamins.count { (k, x) -> x * per >= k.daily!! * .1 }.let { Quality(if (it >= 5) "Rich in vitamins and minerals" else "Vitamins and minerals", "$it of ${vitamins.size} listed", if (it >= 5) 1 else 0) })
}

// ---- What you don't eat ----

/** `tags` are Open Food Facts' own names, and `words` are looked for in the ingredients and the name. */
enum class Avoid(val label: String, val tags: List<String>, words: String) {
    MILK("Milk", listOf("milk"), "milk|butter|buttermilk|cream|cheese|whey|casein|caseinate|yogurt|yoghurt|ghee|curd|lactose"), LACTOSE("Lactose", listOf("milk"), "milk|buttermilk|cream|whey|lactose|yogurt|yoghurt|cheese"),
    GLUTEN("Gluten", listOf("gluten"), "wheat|barley|rye|malt|semolina|spelt|farro|durum|triticale|seitan|couscous|bulgur|flour"), EGGS("Eggs", listOf("eggs"), "egg|eggs|albumin|albumen|mayonnaise"),
    PEANUTS("Peanuts", listOf("peanuts"), "peanut|peanuts|groundnut|groundnuts"), NUTS("Tree Nuts", listOf("nuts"), "almond|almonds|cashew|cashews|walnut|walnuts|hazelnut|hazelnuts|pecan|pecans|pistachio|pistachios|macadamia|praline|marzipan|nuts"),
    SOY("Soy", listOf("soybeans"), "soy|soya|soybean|soybeans|tofu|edamame|tempeh|miso"), FISH("Fish", listOf("fish"), "fish|salmon|tuna|cod|anchovy|anchovies|sardine|sardines|tilapia|mackerel"),
    SHELLFISH("Shellfish", listOf("crustaceans", "molluscs"), "shrimp|prawn|prawns|crab|lobster|crayfish|clam|clams|mussel|mussels|oyster|oysters|scallop|scallops|squid|octopus"), SESAME("Sesame", listOf("sesame-seeds"), "sesame|tahini"),
    MUSTARD("Mustard", listOf("mustard"), "mustard"), CELERY("Celery", listOf("celery"), "celery|celeriac"), SULPHITES("Sulphites", listOf("sulphur-dioxide-and-sulphites"), "sulphite|sulphites|sulfite|sulfites|metabisulphite|metabisulfite"),
    PORK("Pork", emptyList(), "pork|bacon|ham|lard|prosciutto|pepperoni|salami|chorizo|gelatin"), ALCOHOL("Alcohol", emptyList(), "alcohol|wine|beer|rum|brandy|whisky|whiskey|vodka|liqueur"),
    MEAT("Meat (vegetarian)", listOf("fish", "crustaceans", "molluscs"), "beef|pork|chicken|turkey|lamb|veal|duck|bacon|ham|lard|meat|sausage|salami|fish|salmon|tuna|shrimp|anchovy|anchovies|gelatin|rennet"),
    ANIMAL("Animal products (vegan)", listOf("milk", "eggs", "fish", "crustaceans", "molluscs"), "beef|pork|chicken|turkey|lamb|veal|duck|bacon|ham|lard|meat|sausage|fish|salmon|tuna|shrimp|gelatin|rennet|milk|butter|cream|cheese|whey|casein|egg|eggs|honey|yogurt|ghee");
    val find = Regex("\\b(?:$words)\\b")
}

/** Things that only sound like something else. */
private val harmless = Regex("\\b(?:coconut|almond|soy|soya|oat|rice|cashew|hemp|pea)[ -]?(?:milk|cream|yogurt|yoghurt|butter|cheese)\\b|\\b(?:peanut|cocoa|shea|nut|cookie|apple) butter\\b|\\bcream of tartar\\b|\\b(?:gluten|dairy|lactose|nut|egg|soy|milk|alcohol)[ -]free\\b|\\b(?:rice|corn|almond|coconut|potato|tapioca|chickpea|oat) flour\\b|\\bbutter (?:lettuce|beans?)\\b")

data class Diet(val avoid: Set<Avoid> = emptySet(), val own: List<String> = emptyList()) { val empty get() = avoid.isEmpty() && own.isEmpty() }

fun diet(c: Context): Diet = prefs(c).let { p -> Diet(p.getString("diet_avoid", "").orEmpty().split(",").mapNotNull { k -> Avoid.entries.firstOrNull { it.name == k } }.toSet(), p.getString("diet_own", "").orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }) }
fun saveDiet(c: Context, d: Diet) = prefs(c).edit().putString("diet_avoid", d.avoid.joinToString(",") { it.name }).putString("diet_own", d.own.joinToString(",")).apply()

/** `sure` is for what the source itself declares. */
data class DietHit(val label: String, val sure: Boolean)

/** Null when neither ingredients nor allergens are known, which says nothing about whether it's safe. `allergens` starts with "?" for traces. */
fun dietHits(f: FoodItem, d: Diet): List<DietHit>? {
    val declared = f.allergens.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
    fun text(s: String?) = s.orEmpty().lowercase().replace(Regex("[_*]"), " ").let { t ->
        // "almond milk" has no milk, and it still has almonds
        harmless.replace(t) { m -> m.value.split(' ', '-').first().takeIf { "free" !in m.value && !m.value.startsWith("cream") && !m.value.startsWith("butter") }.orEmpty() } }
    val inside = text(f.ingredients) + " " + text(f.name)
    val hits = d.avoid.mapNotNull { a ->
        if (a.tags.any { it in declared }) DietHit(a.label, true) else if (a.tags.any { "?$it" in declared }) DietHit("${a.label} (traces)", true) else if (a.find.containsMatchIn(inside)) DietHit(a.label, false) else null
    } + d.own.filter { own -> Regex("\\b${Regex.escape(own.lowercase())}").containsMatchIn(inside) }.map { DietHit(it, false) }
    return if (hits.isEmpty() && f.ingredients.isNullOrBlank() && f.allergens == null) null else hits
}

/** Open Food Facts' allergens and traces as "milk,?nuts". Null when nobody filled them in. */
fun offAllergens(o: JSONObject): String? {
    fun tags(key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it).substringAfter(':') } }.orEmpty().filter { it.isNotBlank() && it != "none" }
    val has = tags("allergens_tags"); val traces = tags("traces_tags")
    return (has + traces.filter { it !in has }.map { "?$it" }).takeIf { it.isNotEmpty() }?.joinToString(",")
}
