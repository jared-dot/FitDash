package com.example.fitdash

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/*
 * Reads a Nutrition Facts label from the lines of text that were recognized on it, with fixed rules and nothing else. It knows the American label and the
 * Canadian one in English and French, tall, wide or as a paragraph. It works from what labels always say, so what isn't there stays empty for you to fill in.
 */

/** One recognized line and where it is in the picture. `angle` is how far it's tilted, in degrees, and positive when it goes down to the right. */
data class TextLine(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float, val angle: Float = 0f)

/** What a label says about one serving. Null is what couldn't be read. `amount` is the serving's weight in grams, or its volume when `ml` is set. */
data class NutritionLabel(val serving: String = "", val amount: Double? = null, val ml: Boolean = false, val kcal: Double? = null, val fat: Double? = null, val carbs: Double? = null, val protein: Double? = null,
    /** Everything else it lists with an amount, for the same serving. Lines that only give a percentage are left out. */
    val more: Nutrition = emptyMap()) {
    val anything get() = kcal != null || fat != null || carbs != null || protein != null
    val complete get() = kcal != null && fat != null && carbs != null && protein != null

    /** The food this makes, on top of what's known already, such as its barcode and name. A label counts per serving, and foods are kept per 100 g when the serving has a weight. */
    fun food(base: FoodItem): FoodItem {
        val x = if (amount == null) 1.0 else 100 / amount
        return base.copy(source = FoodSource.LOCAL, kcal = (kcal ?: 0.0) * x, protein = protein?.times(x), carbs = carbs?.times(x), fat = fat?.times(x),
            perServing = amount == null, servingGrams = amount, servingText = serving, ml = ml, mine = true, nutrients = more.scaledBy(x).json() ?: base.nutrients)
    }
}

// ---- From lines to rows ----

/**
 * Puts together what's on one height. A label's numbers often stand far from their names, and then they're recognized as lines of their own. A picture that's held
 * at an angle is straightened first, or a row on the left would meet the one below it on the right.
 */
fun labelRows(lines: List<TextLine>): List<String> {
    if (lines.isEmpty()) return emptyList()
    val tilt = lines.map { it.angle }.sorted()[lines.size / 2].let { if (abs(it) < 45f) Math.toRadians(-it.toDouble()) else 0.0 }
    class Placed(val text: String, val x: Double, val y: Double, val tall: Double)
    val placed = lines.map { l ->
        val cx = (l.left + l.right) / 2.0; val cy = (l.top + l.bottom) / 2.0
        // A tilted line's box is taller than its letters
        val tall = ((l.bottom - l.top) - (l.right - l.left) * abs(sin(tilt))).coerceAtLeast((l.bottom - l.top) * 0.3)
        Placed(l.text, cx * cos(tilt) - cy * sin(tilt), cx * sin(tilt) + cy * cos(tilt), tall)
    }.sortedBy { it.y }
    val rows = mutableListOf<MutableList<Placed>>()
    for (p in placed) {
        // The smaller of the two decides, because "Calories" and its number can be printed in very different sizes
        val row = rows.lastOrNull()?.takeIf { r -> r.any { abs(it.y - p.y) < minOf(it.tall, p.tall) * 0.55 } }
        if (row != null) row.add(p) else rows.add(mutableListOf(p))
    }
    return rows.map { r -> r.sortedBy { it.x }.joinToString(" ") { it.text } }
}

// ---- From rows to numbers ----

private enum class Kind { KCAL, FAT, CARBS, PROTEIN, OTHER }

/** Everything a label can name, the longest names first. What isn't wanted is in here too, because the next name is where a number stops belonging to the last one. */
private val names = listOf(
    Kind.OTHER to "calories from fat|calories (?:de|des|provenant des?) lipides",
    Kind.OTHER to "(?:saturated|saturates?|satures?|sat\\.?|trans|poly ?unsaturated|mono ?unsaturated|polyinsatures?|monoinsatures?|omega ?-?\\d[a-z ]*)(?: fat| fatty acids)?\\b",
    Kind.OTHER to "(?:incl\\w*|added|ajoutes?|net carbs?|dietary|soluble|insoluble|sugar alcohols?|polyols?|polyalcools?)\\b",
    Kind.OTHER to "(?:cholest\\w*|sodium|sod\\.|potass\\w*|fib(?:er|re)s?|sugars?|sucres?|starch|amidon|vitamins?|vit\\.?|calcium|iron|fer|magnesium|zinc|phosph\\w*|thiamine?|ribofl\\w*|niacine?|folate|caffeine|cafeine|alcohol)\\b",
    Kind.KCAL to "calories?\\b|caiories\\b|energy\\b|energie\\b",
    Kind.CARBS to "(?:total )?(?:carbohydrates?|carbohyd\\w*|carbs?\\b\\.?|glucides?)(?: totaux)?",
    Kind.FAT to "(?:total )?(?:fats?\\b|lipides?\\b|matieres grasses)(?: totaux)?",
    Kind.PROTEIN to "prot(?:ein|eine|ene|cin)s?\\b")
private val anyName = Regex(names.joinToString("|") { (_, p) -> "((?<![a-z])(?:$p))" })

private class Found(val kind: Kind, val from: Int, val to: Int)
private fun findNames(text: String): List<Found> = anyName.findAll(text).map { m -> Found(names[(1..names.size).first { m.groups[it] != null } - 1].first, m.range.first, m.range.last + 1) }.toList()

/**
 * Lower case and without accents, one letter for one letter, so a place in the result is the same place in the original. Letters that stand where only a digit
 * can be are the usual misreadings: "Og" is 0 g, and "l2 g" is 12 g.
 */
private fun plain(text: String): String {
    val s = StringBuilder(text.length)
    for (c in text) s.append(when (c) {
        '|' -> 'l'; '\u2019', '`' -> '\''; '\u00a0' -> ' '; '\u2044', '\u2215' -> '/'
        else -> Normalizer.normalize(c.lowercaseChar().toString(), Normalizer.Form.NFD)[0]
    })
    var out = s.toString()
    fun swap(pattern: String, change: (String) -> String) { out = Regex(pattern).replace(out) { m -> change(m.value).also { check(it.length == m.value.length) } } }
    swap("(?<![a-z0-9])o(?= ?m?g(?![a-z]))") { "0" }
    swap("(?<=\\d)o(?=\\d| ?m?g(?![a-z]))") { "0" }
    swap("(?<![a-z0-9])[li](?=\\d* ?m?g(?![a-z]))") { "1" }
    // A small g is often taken for a q
    swap("(?<=\\d)( ?)q(?![a-z])") { it.replace('q', 'g') }
    return out
}

private fun value(text: String): Double? = text.replace(',', '.').toDoubleOrNull()

private const val NUMBER = "(\\d{1,3}(?:[.,]\\d{1,2})?)(?![.,]?\\d)"
private val withUnit = Regex("(?:(<|less than|moins de) ?)?(?<![\\d.,])$NUMBER ?(mg|g)(?![a-z])")
private val bare = Regex("^[\\s/:.,-]*()$NUMBER()(?! ?%)")

/** The amounts a row's text can mean, likeliest first. "8g" is easily read as "89", so without a unit a last 9 is probably the g. */
private fun amounts(text: String): List<Double> {
    // With its unit it may stand a little further on. Without one, only right after the name.
    val m = withUnit.find(text) ?: bare.find(text) ?: return emptyList()
    val number = m.groupValues[2]
    val x = value(number) ?: return emptyList()
    val unit = m.groupValues[3].trim()
    // "Less than 1 g" is about half of one
    if (m.groupValues[1].isNotEmpty()) return listOf(if (unit == "mg") x / 1000 else x / 2)
    return when {
        unit == "mg" -> listOf(x / 1000)
        unit == "g" -> listOf(x)
        number.length > 1 && number.endsWith("9") -> listOfNotNull(value(number.dropLast(1).trimEnd('.', ',')), x)
        else -> listOf(x)
    }
}

private val fractions = "\u00bc\u00bd\u00be\u2153\u2154\u215b\u215c\u215d\u215e"
private val servingStart = Regex("(?:serving size|serv\\.? ?size|size of serving|portion(?: de)?|(?<![a-z])(?:per|pour|par))[ :]*(?=(?:about |environ )?[\\d$fractions])")
private val servingEnd = Regex("\\n|(?<![a-z])(?:calories?|amount|teneur|servings?|portions? par|pour|par|per|nutrition|valeur|%)(?![a-z])| / (?=pour|par|per)")
private val weight = Regex("(\\d{1,4}(?:[.,]\\d{1,2})?) ?(grams?|grammes?|g|ml|m[1il]|millilit\\w*)(?![a-z0-9])")

/** The household measure, its weight or volume, and whether it's a volume. When a label gives both, the weight is the better one to have. */
private fun serving(original: String, text: String): Triple<String, Double?, Boolean>? {
    for (start in servingStart.findAll(text)) {
        val from = start.range.last + 1
        val end = servingEnd.find(text, from)?.range?.first ?: text.length
        if (end <= from) continue
        val part = text.substring(from, end)
        val found = weight.findAll(part).map { m -> Triple(value(m.groupValues[1]), !m.groupValues[2].startsWith("g"), m.range) }.filter { it.first != null && it.first!! > 0 }.toList()
        // "(55g)" that was read as "(559)": what's in the brackets after a measure always has a unit
        val misread = Regex("\\((\\d{1,3})9\\)").find(part)
        val best = found.firstOrNull { !it.second } ?: found.firstOrNull()
        val amount = best?.first ?: misread?.groupValues?.get(1)?.toDoubleOrNull()
        // The measure is what stands in front of the first weight, unless the weight is all there is
        val cut = listOfNotNull(part.indexOf('(').takeIf { it >= 0 }, found.firstOrNull()?.third?.first).minOrNull() ?: part.length
        val words = original.substring(from, from + cut).trim(' ', '/', ',', ':', '-', '(').replace(Regex("\\s+"), " ")
        val measure = if (words.any { it.isLetter() }) words else if (found.size > 1 && best != null && found[0] != best) original.substring(from + found[0].third.first, from + found[0].third.last + 1) else ""
        if (amount == null && measure.isEmpty()) continue
        return Triple(measure.take(40), amount?.takeIf { it in 0.5..3000.0 }, best?.second == true)
    }
    return null
}

/** Reads the rows of a label, from top to bottom. */
fun readLabel(rows: List<String>): NutritionLabel {
    val original = rows.joinToString("\n")
    val text = plain(original)
    val found = findNames(text)
    /** What stands between a name and the next one. Both languages name a thing before its number comes, so "Fat / Lipides 8 g" is looked at from the second. */
    fun after(i: Int): String = text.substring(found[i].to, minOf(found.getOrNull(i + 1)?.from ?: text.length, found[i].to + 48))
    fun candidates(kind: Kind): List<Double> = found.indices.filter { found[it].kind == kind }.map { amounts(after(it)) }.firstOrNull { it.isNotEmpty() }.orEmpty()

    val kcal = found.indices.filter { found[it].kind == Kind.KCAL }.firstNotNullOfOrNull { i ->
        val here = after(i)
        // Imported labels give kilojoules next to the calories. The footnote's 2,000 calories a day are nobody's serving.
        (Regex("(\\d{1,4}) ?k?cal(?![a-z])").find(here)?.groupValues?.get(1) ?: Regex("(?<![\\d.,])(\\d{1,4})(?![.,]?\\d)(?! ?(?:%(?! ?(?:daily|valeur|dv))|m?g(?![a-z])|kj|servings?|portions?))").find(here)?.groupValues?.get(1))?.toDoubleOrNull()?.takeIf { it < 2000 }
    }
    val (measure, amount, ml) = serving(original, text) ?: Triple("", null, false)

    // Of the ways to read each number, the ones that fit the calories best. Usually there's only one.
    val options = listOf(Kind.PROTEIN, Kind.CARBS, Kind.FAT).map { k -> candidates(k).map<Double, Double?> { it }.ifEmpty { listOf(null) } }
    var best: List<Double?> = options.map { it.first() }
    if (kcal != null) {
        fun off(m: List<Double?>) = abs((m[0] ?: 0.0) * 4 + (m[1] ?: 0.0) * 4 + (m[2] ?: 0.0) * 9 - kcal)
        for (p in options[0]) for (c in options[1]) for (f in options[2]) listOf(p, c, f).let { if (off(it) < off(best) - 1) best = it }
    }
    // Nothing in a serving weighs more than the serving
    fun possible(x: Double?) = x?.takeIf { it <= (if (amount == null || ml) 300.0 else amount * 1.02 + 0.5) }
    return NutritionLabel(measure, amount, ml, kcal, possible(best[2]), possible(best[1]), possible(best[0]), labelNutrients(text, possible(best[2]), possible(best[1]), if (ml) null else amount))
}

/** What a label calls each nutrient, in English and French. Longer names first where one is part of another. */
private val nutrientNames: List<Pair<Nutrient, String>> = listOf(
    Nutrient.SATURATED to "(?:saturated|saturates?|satures?|sat\\.?)(?: fat| fatty acids)?(?: ?/ ?satures?)?", Nutrient.TRANS to "trans(?: fat)?", Nutrient.POLY to "poly ?(?:unsaturated|insatures?)(?: fat)?", Nutrient.MONO to "mono ?(?:unsaturated|insatures?)(?: fat)?",
    Nutrient.CHOLESTEROL to "cholest\\w*", Nutrient.SODIUM to "sodium|sod\\.", Nutrient.FIBER to "(?:dietary |total )?fib(?:er|re)s?(?: alimentaires?)?", Nutrient.SUGAR to "(?:total )?(?:sugars?|sucres?)",
    Nutrient.POTASSIUM to "potass\\w*|pot\\.", Nutrient.CALCIUM to "calcium", Nutrient.IRON to "iron|fer", Nutrient.MAGNESIUM to "magnesium", Nutrient.ZINC to "zinc", Nutrient.PHOSPHORUS to "phosph\\w*",
    Nutrient.VITAMIN_A to "vit(?:amine?|\\.)? ?a", Nutrient.VITAMIN_C to "vit(?:amine?|\\.)? ?c", Nutrient.VITAMIN_D to "vit(?:amine?|\\.)? ?d", Nutrient.VITAMIN_E to "vit(?:amine?|\\.)? ?e", Nutrient.VITAMIN_K to "vit(?:amine?|\\.)? ?k",
    Nutrient.B6 to "vit(?:amine?|\\.)? ?b ?6", Nutrient.B12 to "vit(?:amine?|\\.)? ?b ?12", Nutrient.B1 to "thiamine?", Nutrient.B2 to "ribofl\\w*", Nutrient.B3 to "niacine?", Nutrient.B5 to "panto\\w*", Nutrient.FOLATE to "folate|folic acid|acide folique", Nutrient.CAFFEINE to "caffeine|cafeine")
private val stops = "calories?|energy|(?:total )?(?:carbohyd\\w*|carbs?|glucides?|fats?|lipides?)|prot\\w*|incl\\w*|added|ajoutes?|sugar alcohols?|polyols?|omega|soluble|insoluble|ingredients?|not a significant"
private val nutrientName = Regex("(?<![a-z])(?:" + nutrientNames.joinToString("|") { (_, p) -> "($p)" } + "|($stops))(?![a-z])")
private val nutrientAmount = Regex("(?:(<|less than|moins de) ?)?(?<![\\d.,])(\\d{1,4}(?:[.,]\\d{1,2})?) ?(mcg|µg|μg|ug|mg|g)(?![a-z])")
private val addedSugar = Regex("(?:incl\\w* ?)?(\\d{1,3}(?:[.,]\\d)?) ?g (?:of )?added sugars?|added sugars? ?(\\d{1,3}(?:[.,]\\d)?) ?g")

/**
 * Everything next to the macros. A number has to come with its unit right after the name, and it has to be possible: no more fiber and sugar than carbs, no more
 * saturated fat than fat, and nothing that weighs more than the serving. What doesn't pass stays empty.
 */
private fun labelNutrients(text: String, fat: Double?, carbs: Double?, serving: Double?): Nutrition {
    val found = nutrientName.findAll(text).toList()
    val out = LinkedHashMap<Nutrient, Double>()
    found.forEachIndexed { i, m ->
        val at = (1..nutrientNames.size).firstOrNull { m.groups[it] != null } ?: return@forEachIndexed
        val n = nutrientNames[at - 1].first
        if (n in out) return@forEachIndexed
        val end = minOf(found.getOrNull(i + 1)?.range?.first ?: text.length, m.range.last + 1 + 26)
        val a = nutrientAmount.find(text.substring(m.range.last + 1, end)) ?: return@forEachIndexed
        val raw = value(a.groupValues[2]) ?: return@forEachIndexed
        val grams = (if (a.groupValues[1].isNotEmpty()) raw / 2 else raw) / when (a.groupValues[3]) { "g" -> 1.0; "mg" -> 1_000.0; else -> 1_000_000.0 }
        val most = when (n) { Nutrient.FIBER, Nutrient.SUGAR -> carbs; Nutrient.SATURATED, Nutrient.TRANS, Nutrient.POLY, Nutrient.MONO -> fat; else -> null }?.plus(0.6) ?: serving ?: 100.0
        if (grams <= most) out[n] = Math.round(grams * n.perGram * 1000) / 1000.0
    }
    addedSugar.find(text)?.let { m -> value(m.groupValues[1].ifEmpty { m.groupValues[2] }) }?.takeIf { x -> x <= (out[Nutrient.SUGAR] ?: carbs ?: 100.0) + 0.6 }?.let { out[Nutrient.ADDED] = it }
    return out
}

/**
 * Settles what several pictures of the same label say. The camera sees it many times a second, never quite the same, and a number counts once it was read twice.
 * That way one blurry picture can't put in a wrong one, and what was glare in the first is filled in by the next.
 */
class LabelReader(private val enough: Int = 2) {
    private val seen = List(5) { LinkedHashMap<Any, Int>() }
    private val also = HashMap<Nutrient, LinkedHashMap<Double, Int>>()
    /** How many pictures there were when the main numbers were sure. The small print gets a few more after that. */
    private var ready = 0
    var pictures = 0
        private set

    fun add(l: NutritionLabel) {
        if (!l.anything) return
        pictures++
        // The measure, its weight and its unit belong together
        val serving = if (l.amount != null || l.serving.isNotEmpty()) Triple(l.serving, l.amount, l.ml) else null
        listOf(serving, l.kcal, l.fat, l.carbs, l.protein).forEachIndexed { i, x -> if (x != null) seen[i][x] = (seen[i][x] ?: 0) + 1 }
        l.more.forEach { (n, x) -> also.getOrPut(n) { LinkedHashMap() }.let { it[x] = (it[x] ?: 0) + 1 } }
        if (ready == 0 && main) ready = pictures
    }

    private val main get() = (0..4).all { sure(it) } && (top(0) as? Triple<*, *, *>)?.second != null
    private fun top(i: Int): Any? = seen[i].maxByOrNull { it.value }?.key
    private fun sure(i: Int) = (seen[i].values.maxOrNull() ?: 0) >= enough

    /** The best reading so far. */
    @Suppress("UNCHECKED_CAST")
    val label: NutritionLabel get() {
        val (measure, amount, ml) = top(0) as Triple<String, Double?, Boolean>? ?: Triple("", null, false)
        return NutritionLabel(measure, amount, ml, top(1) as Double?, top(2) as Double?, top(3) as Double?, top(4) as Double?, also.mapValues { (_, l) -> l.maxByOrNull { it.value }!!.key })
    }
    /** The main numbers were read twice, and so was the small print, or it had its chance. */
    val settled get() = main && (also.values.all { l -> l.values.max() >= enough } || pictures >= ready + 5)
}
