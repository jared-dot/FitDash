package com.example.fitdash

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

private val short = DateTimeFormatter.ofPattern("EEE, MMM d")

/** A plan for this week's days from another week, a whole number of weeks later. Nothing in it counts as eaten yet. */
fun shiftedPlan(meals: List<PlannedMeal>, weeks: Long): List<PlannedMeal> = meals.map { it.copy(id = 0, date = "${LocalDate.parse(it.date).plusWeeks(weeks)}", logged = false) }

/** What to buy for these meals: each recipe's ingredients for the servings that were planned, with the same thing in one line. Meals without a recipe stand for themselves. */
fun shoppingFor(meals: List<PlannedMeal>, recipes: Map<Long, Recipe>): List<ShoppingItem> {
    class Need(val name: String, val grams: Double?, val text: String)
    val needs = meals.filter { !it.logged }.flatMap { m ->
        val r = m.recipeId?.let { recipes[it] }
        if (r == null || r.ingredients.isEmpty()) listOf(Need(m.name, null, if (m.servings == 1.0) "1 serving" else "${fmt(m.servings)} servings"))
        else { val x = m.servings / r.saved.servings.coerceAtLeast(0.01); r.ingredients.map { i -> Need(i.name, i.grams?.times(x), if (x == 1.0) i.amountText else "${fmt(tenth(x))} × ${i.amountText}") } }
    }
    return needs.groupBy { it.name.trim().lowercase() }.map { (_, l) ->
        val grams = if (l.all { it.grams != null }) l.sumOf { it.grams!! } else null
        ShoppingItem(name = l.first().name, amount = grams?.takeIf { it > 0 }?.let { "${fmt(if (it >= 50) Math.round(it).toDouble() else tenth(it))} g" } ?: l.map { it.text }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().map { (t, n) -> if (n > 1) "$n × $t" else t }.joinToString(" + "))
    }.sortedBy { it.name.lowercase() }
}

@Composable
fun rememberRecipes(): List<Recipe> {
    val context = LocalContext.current
    val dao = remember { database(context).food() }
    val saved by remember { dao.recipes() }.collectAsState(emptyList())
    val parts by remember { dao.ingredients() }.collectAsState(emptyList())
    return remember(saved, parts) { val by = parts.groupBy { it.recipeId }; saved.map { Recipe(it, by[it.id].orEmpty()) } }
}

/** Moves a planned meal into the diary, once. */
suspend fun logPlanned(c: android.content.Context, id: Long, recipes: List<Recipe>, foods: List<FoodItem>) {
    val db = database(c)
    val m = db.track().plannedMeal(id)?.takeIf { !it.logged } ?: return
    db.track().updatePlan(m.copy(logged = true))
    val now = System.currentTimeMillis()
    val recipe = recipes.firstOrNull { it.saved.id == m.recipeId }
    val food = foods.firstOrNull { it.id == m.foodId }
    if (recipe != null) db.food().logFood(recipe.food, m.servings, FoodUnit.SERVING, m.date, m.meal, now)
    else if (food != null) food.usual.let { (a, u) -> db.food().logFood(food, a * m.servings, u, m.date, m.meal, now) }
    // The food or recipe is gone, but what was planned is still known
    else db.food().log(listOf(FoodLogEntry(date = m.date, meal = m.meal, name = m.name, source = FoodSource.LOCAL, amount = m.servings, unit = FoodUnit.SERVING, amountText = "${fmt(m.servings)} × 1 serving", kcal = m.kcal, protein = m.protein, carbs = m.carbs, fat = m.fat, at = now)))
}

@Composable
fun PlanPlace(w: World) {
    val context = LocalContext.current
    val track = rememberTrack()
    val dao = remember { database(context).food() }
    var monday by remember { mutableStateOf(startOfWeek(LocalDate.now())) }
    val meals by remember(monday) { track.planned("$monday", "${monday.plusDays(6)}") }.collectAsState(emptyList())
    val eaten by remember(monday) { dao.entriesBetween("$monday", "${monday.plusDays(6)}") }.collectAsState(emptyList())
    val recipes = rememberRecipes()
    val foods by remember { dao.foods() }.collectAsState(emptyList())
    var adding by remember { mutableStateOf<LocalDate?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    Row(Modifier.fillMaxWidth().barRow(), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ico.Left, "Previous week") { monday = monday.minusWeeks(1) }
        Text(if (monday == startOfWeek(today)) "This Week" else "Week of ${monday.format(DateTimeFormatter.ofPattern("MMM d"))}", Modifier.weight(1f), color = Ink, fontSize = 17.sp, textAlign = TextAlign.Center)
        IconBtn(Ico.Right, "Next week") { monday = monday.plusWeeks(1) }
    }
    Column(Modifier.fillMaxWidth().card()) { (0L..6L).map { monday.plusDays(it) }.forEachIndexed { at, date ->
        if (at > 0) Rule()
        val mine = meals.filter { it.date == "$date" }
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    CardHead(if (date == today) "Today" else date.format(short), if (date == today) Accent else Ink)
                    val planned = mine.map { it.macros }.total(); val had = eaten.filter { it.date == "$date" }.map { it.macros }.total()
                    if (mine.isNotEmpty()) { Caption("Planned ${planned.short()}"); Bar((planned.kcal / w.t.kcal).toFloat(), Gold, Modifier.padding(top = 3.dp, bottom = 5.dp).fillMaxWidth().height(5.dp)) }
                    if (had.kcal > 0) { Caption("Eaten ${had.short()}"); Bar((had.kcal / w.t.kcal).toFloat(), if (had.kcal > w.t.kcal * 1.1) Orange else Green, Modifier.padding(top = 3.dp, bottom = 3.dp).fillMaxWidth().height(5.dp)) }
                }
                IconBtn(Ico.Plus, "Plan a meal on ${date.format(short)}", Accent) { adding = date }
            }
            Meals.and(mine.map { it.meal }).forEach { meal ->
                mine.filter { it.meal == meal }.forEach { m ->
                    Rule()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(m.name, color = if (m.logged) Muted else Ink, fontSize = 15.sp); Caption("$meal, ${if (m.servings == 1.0) "" else "${fmt(m.servings)} ×, "}${m.kcal.roundToInt()} kcal") }
                        if (m.logged) Icon24(Ico.Check, "In the diary", Green, 20.dp) else IconBtn(Ico.Check, "Add ${m.name} to the diary", Accent) { keep { logPlanned(context, m.id, recipes, foods) }; toast(context, "Added to $meal") }
                        IconBtn(Ico.Trash, "Remove ${m.name} from the plan", Faint) { keep { track.deletePlan(m) } }
                    }
                }
            }
        }
    } }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        QuietButton("Copy Last Week", Modifier.weight(1f), icon = Ico.Copy) { keep {
            val old = shiftedPlan(track.plannedNow("${monday.minusWeeks(1)}", "${monday.minusDays(1)}"), 1)
            val have = track.plannedNow("$monday", "${monday.plusDays(6)}").map { listOf(it.date, it.meal, it.name) }
            track.plan(old.filter { listOf(it.date, it.meal, it.name) !in have })
        } }
        QuietButton("Shopping List", Modifier.weight(1f), icon = Ico.Label) { keep { track.newShopping(shoppingFor(track.plannedNow("${maxOf(monday, today)}", "${monday.plusDays(6)}"), recipes.associateBy { it.saved.id })) }; w.go(Place.SHOPPING) }
    }
    QuietButton("What Fits Today", Modifier.fillMaxWidth()) { w.go(Place.FITS) }
    if (meals.isNotEmpty()) QuietButton("Clear This Week", Modifier.fillMaxWidth(), Red) { clearing = true }
    Caption("The bars go up to your ${"%,d".format(w.t.kcal)} kcal. Planned meals don't count toward your day until you tick them. The shopping list takes what's left of the week and replaces the list from before.")
    if (clearing) ConfirmPanel("Clear this week's plan?", "What's already in your diary stays there.", "Clear", { clearing = false }) { keep { meals.forEach { track.deletePlan(it) } } }
    adding?.let { date -> PlanPanel(date, recipes, recentFoods(foods), { adding = null }) { m -> keep { track.plan(listOf(m)) } } }
}

@Composable
private fun PlanPanel(date: LocalDate, recipes: List<Recipe>, foods: List<FoodItem>, close: () -> Unit, save: (PlannedMeal) -> Unit) {
    var tab by remember { mutableIntStateOf(if (recipes.isEmpty()) 1 else 0) }
    var meal by remember { mutableStateOf(Meal.entries.first()) }
    var query by remember { mutableStateOf("") }
    var servings by remember { mutableStateOf("1") }
    val x = number(servings)?.takeIf { it in 0.1..50.0 }
    Panel("Plan ${date.format(short)}", close) {
        MealPicker(meal) { meal = it }
        Entry(servings, { servings = it }, "Servings", keyboard = KeyboardType.Decimal)
        Segments(listOf("Recipes", "Foods"), tab, compact = true) { tab = it }
        Entry(query, { query = it }, null, placeholder = "Search")
        val words = query.lowercase().split(" ").filter { it.isNotBlank() }
        fun fits(name: String) = words.all { it in name.lowercase() }
        val list = if (tab == 0) recipes.filter { r -> fits(r.saved.name + " " + r.saved.tags.orEmpty()) }.sortedByDescending { it.saved.lastUsed }.take(20).map { r -> Triple(r.saved.name, r.perServing, r.saved.id to null as Long?) }
            else foods.filter { fits(it.name) }.take(20).map { f -> Triple(f.name, f.usual.let { (a, u) -> f.macros(a, u) }, null as Long? to f.id) }
        if (list.isEmpty()) Caption(if (tab == 0) "Save a recipe in the Food Diary first." else "Foods you've logged show up here.")
        list.forEach { (name, m, ids) -> ActionTitle(name, m.short()) { if (x != null) { (m * x).let { n -> save(PlannedMeal(date = "$date", meal = meal, name = name, recipeId = ids.first, foodId = ids.second, servings = x, kcal = n.kcal, protein = n.protein, carbs = n.carbs, fat = n.fat)) }; close() } } }
    }
}

@Composable
fun ShoppingPlace() {
    val context = LocalContext.current
    val track = rememberTrack()
    val all by remember { track.shopping() }.collectAsState(emptyList())
    var text by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Entry(text, { text = it }, null, Modifier.weight(1f), placeholder = "Add something")
        IconBtn(Ico.Plus, "Add to the list", Accent) { text.trim().take(80).takeIf { it.isNotEmpty() }?.let { t -> keep { track.addShopping(listOf(ShoppingItem(name = t))) }; text = "" } }
    }
    if (all.isEmpty()) Caption("Nothing on the list. Make one from your Meal Plan, or type above.")
    else {
        Group { all.forEach { i -> CheckRow(i.name, i.checked, i.amount.ifBlank { null }) { on -> keep { track.updateShopping(i.copy(checked = on)) } } } }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuietButton("Share", Modifier.weight(1f), icon = Ico.Launch) { shareText(context, "Shopping list", all.filter { !it.checked }.joinToString("\n") { "• ${it.name}" + if (it.amount.isBlank()) "" else " (${it.amount})" }) }
            QuietButton("Clear Ticked", Modifier.weight(1f)) { keep { track.clearChecked() } }
        }
    }
}

fun shareText(c: android.content.Context, title: String, text: String) = c.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_SUBJECT, title).putExtra(android.content.Intent.EXTRA_TEXT, text), title))

// ---- Recipes from a web page ----

class WebRecipe(val saved: SavedRecipe, val ingredients: List<String>, val perServing: Macros?)

private fun webText(s: String) = s.replace(Regex("<[^>]+>"), " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ").replace("&frac12;", "½").replace("&frac14;", "¼").replace("&deg;", "°").replace(Regex("\\s+"), " ").trim()
/** "PT1H20M" */
private fun webMinutes(s: String): Int? = Regex("P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?)?").find(s)?.groupValues?.let { g -> (g[1].toIntOrNull() ?: 0) * 1440 + (g[2].toIntOrNull() ?: 0) * 60 + (g[3].toIntOrNull() ?: 0) }?.takeIf { it > 0 }

/**
 * Reads the recipe a page describes for search engines, in the schema.org form that most recipe sites use. Null when the page has none. Nothing is guessed from
 * the page's looks, and calories are only taken over when the site states them.
 */
fun webRecipe(html: String, link: String): WebRecipe? {
    fun all(x: Any?): List<JSONObject> = when (x) { is JSONObject -> listOf(x) + all(x.opt("@graph")) + all(x.opt("mainEntity")); is JSONArray -> (0 until x.length()).flatMap { all(x.opt(it)) }; else -> emptyList() }
    fun texts(x: Any?): List<String> = when (x) { is String -> listOf(x); is JSONArray -> (0 until x.length()).flatMap { texts(x.opt(it)) }; is JSONObject -> if (x.has("itemListElement")) texts(x.opt("itemListElement")) else listOf(x.optString("text").ifBlank { x.optString("name") }); else -> emptyList() }
    val blocks = Regex("<script[^>]*application/ld\\+json[^>]*>(.*?)</script>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).findAll(html).map { it.groupValues[1].trim() }
    val o = blocks.flatMap { b -> runCatching { all(if (b.startsWith("[")) JSONArray(b) else JSONObject(b)) }.getOrDefault(emptyList()) }.firstOrNull { "Recipe" in texts(it.opt("@type")) } ?: return null
    val name = webText(o.optString("name")).take(80).ifEmpty { return null }
    val servings = texts(o.opt("recipeYield").let { if (it is Number) "$it" else it }).firstNotNullOfOrNull { Regex("\\d+(?:\\.\\d+)?").find(it)?.value?.toDoubleOrNull() }?.takeIf { it in 1.0..100.0 } ?: 1.0
    val n = o.optJSONObject("nutrition")
    fun num(key: String) = n?.optString(key)?.replace(",", "")?.let { Regex("\\d+(?:\\.\\d+)?").find(it)?.value?.toDoubleOrNull() }
    val kcal = num("calories")?.takeIf { it in 1.0..5000.0 }
    val steps = texts(o.opt("recipeInstructions")).flatMap { it.split("\n") }.map { webText(it) }.filter { it.isNotEmpty() }
    return WebRecipe(SavedRecipe(name = name, servings = servings, prep = webMinutes(o.optString("prepTime")), cook = webMinutes(o.optString("cookTime")), steps = steps.joinToString("\n").take(8000).ifEmpty { null },
        tags = (texts(o.opt("recipeCategory")) + texts(o.opt("recipeCuisine"))).flatMap { it.split(",") }.map { webText(it) }.filter { it.isNotEmpty() }.distinct().take(5).joinToString(", ").ifEmpty { null }, link = link),
        texts(o.opt("recipeIngredient")).map { webText(it) }.filter { it.isNotEmpty() }.take(60), kcal?.let { Macros(it, num("proteinContent") ?: 0.0, num("carbohydrateContent") ?: 0.0, num("fatContent") ?: 0.0) })
}

/** The imported recipe's rows. What the site says about nutrition is a row of its own, so it's clear where the numbers are from and easy to replace. */
fun webIngredients(r: WebRecipe): List<RecipeIngredient> = listOfNotNull(r.perServing?.let { (it * r.saved.servings).let { m -> RecipeIngredient(recipeId = 0, position = 0, name = "Nutrition from the website", amountText = "all servings", kcal = m.kcal, protein = m.protein, carbs = m.carbs, fat = m.fat) } }) +
    r.ingredients.map { RecipeIngredient(recipeId = 0, position = 0, name = it.take(120), amountText = "", kcal = 0.0, protein = 0.0, carbs = 0.0, fat = 0.0) }

/** Throws a SourceTrouble with something to tell. */
suspend fun fetchRecipe(link: String): WebRecipe {
    val url = link.trim().let { if (it.startsWith("http://")) "https://" + it.drop(7) else if ("://" in it) it else "https://$it" }
    if (!url.startsWith("https://") || '.' !in url.removePrefix("https://").substringBefore('/')) throw SourceTrouble("That isn't a web address.")
    val a = try { http(url, mapOf("User-Agent" to "Mozilla/5.0 (Android) FitDash/${BuildConfig.VERSION_NAME}", "Accept" to "text/html")) } catch (e: SourceProblem) { throw SourceTrouble("The page couldn't be loaded. Check the address and your connection.") }
    if (a.code >= 400) throw SourceTrouble("The site answered with error ${a.code}. Some sites don't let apps read their pages.")
    return webRecipe(a.text, url) ?: throw SourceTrouble("There's no recipe on that page that FitDash can read. Many sites have one, but not all.")
}

/** A recipe's ingredients for another number of servings. */
fun scaled(parts: List<RecipeIngredient>, x: Double): List<RecipeIngredient> = parts.map { i ->
    val text = i.grams?.let { g -> "${fmt(tenth(g * x))} g" } ?: Regex("^\\d+(?:\\.\\d+)?").find(i.amountText)?.let { m -> fmt(Math.round(m.value.toDouble() * x * 100) / 100.0) + i.amountText.removePrefix(m.value) } ?: if (i.amountText.isBlank()) "" else "${fmt(tenth(x))} × ${i.amountText}"
    i.copy(amountText = text, grams = i.grams?.times(x), kcal = i.kcal * x, protein = i.protein * x, carbs = i.carbs * x, fat = i.fat * x, nutrients = readNutrition(i.nutrients).scaledBy(x).json())
}
