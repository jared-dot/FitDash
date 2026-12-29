package com.example.fitdash

import org.json.JSONArray
import org.json.JSONObject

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

/** The row that holds what a site says about a recipe's nutrition. It's nothing to buy, and it goes when the ingredients get numbers of their own. */
const val SITE_NUMBERS = "Nutrition from the website"

/** The imported recipe's rows. What the site says about nutrition is a row of its own, so it's clear where the numbers are from and easy to replace. */
fun webIngredients(r: WebRecipe): List<RecipeIngredient> = listOfNotNull(r.perServing?.let { (it * r.saved.servings).let { m -> RecipeIngredient(recipeId = 0, position = 0, name = SITE_NUMBERS, amountText = "all servings", kcal = m.kcal, protein = m.protein, carbs = m.carbs, fat = m.fat) } }) +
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
