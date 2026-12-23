package com.example.fitdash

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.sql.DriverManager
import java.time.LocalDate

/** The database answers in here are shortened copies of real ones. */
class FoodTest {
    private fun food(name: String, kcal: Double = 100.0, source: FoodSource = FoodSource.OFF, brand: String = "", barcode: String? = null, protein: Double? = 10.0, carbs: Double? = 5.0, fat: Double? = 2.0, id: Long = 0) =
        FoodItem(id, name, brand, barcode, source, "", kcal, protein, carbs, fat)

    private class Fake(override val source: FoodSource, val state: SourceState = SourceState.Ready, override val pauseMs: Long = 0, val answer: suspend (String) -> List<FoodItem>) : FoodSearchProvider {
        var asked = 0
        override fun state() = state
        override suspend fun search(query: String): List<FoodItem> { asked++; return answer(query) }
        override suspend fun barcode(code: String): FoodItem? { asked++; return answer(code).firstOrNull() }
    }

    // ---- Search and fallback ----

    @Test fun `one source failing, hanging or missing its key doesn't break the search`() = runBlocking {
        val off = Fake(FoodSource.OFF) { throw SourceProblem(SourceState.RateLimited) }
        val usda = Fake(FoodSource.USDA) { listOf(food("Chicken Breast", source = FoodSource.USDA)) }
        val fatSecret = Fake(FoodSource.FATSECRET, SourceState.KeyMissing) { listOf(food("Never")) }
        val slow = Fake(FoodSource.GEMINI) { awaitCancellation() }
        val broken = Fake(FoodSource.PHOTO) { error("not JSON") }
        val all = FoodSearchRepository({ listOf(food("Chicken Adobo", 180.0, FoodSource.LOCAL, id = 7)) }, listOf(off, usda, fatSecret, slow, broken), timeoutMs = 120).search("chicken").toList()
        // The phone's own foods come at once, before any database has answered
        assertEquals(listOf("Chicken Adobo"), all.first().items.map { it.name }); assertTrue(all.first().searching)
        val last = all.last()
        assertEquals(listOf("Chicken Adobo", "Chicken Breast"), last.items.map { it.name }); assertFalse(last.searching)
        assertEquals(mapOf(FoodSource.OFF to SourceState.RateLimited, FoodSource.USDA to SourceState.Done, FoodSource.FATSECRET to SourceState.KeyMissing, FoodSource.GEMINI to SourceState.Slow, FoodSource.PHOTO to SourceState.Failed), last.states)
        assertEquals("a source without a key is never asked", 0, fatSecret.asked)
    }

    @Test fun `quick results show while a slow source is still working`() = runBlocking {
        val repo = FoodSearchRepository({ emptyList() }, listOf(Fake(FoodSource.OFF) { delay(150); listOf(food("Rice Cakes")) }, Fake(FoodSource.USDA) { listOf(food("Rice, cooked", 130.0, FoodSource.USDA)) }))
        val partial = repo.search("rice").first { it.items.isNotEmpty() }
        assertEquals(listOf("Rice, cooked"), partial.items.map { it.name }); assertEquals(SourceState.Searching, partial.states[FoodSource.OFF])
    }

    @Test fun `typing on cancels the search, and a repeated one comes from memory`() = runBlocking {
        val off = Fake(FoodSource.OFF, pauseMs = 60) { listOf(food("Greek Yogurt")) }
        val repo = FoodSearchRepository({ emptyList() }, listOf(off))
        // Stops collecting before the pause is over, like the next keystroke does
        repo.search("gree").first(); delay(100); assertEquals(0, off.asked)
        repo.search("greek yogurt").toList(); assertEquals(1, off.asked)
        assertEquals(listOf("Greek Yogurt"), repo.search("Greek  Yogurt").toList().single().items.map { it.name }); assertEquals(1, off.asked)
    }

    @Test fun `a phone that's offline still finds its own foods`() = runBlocking {
        val repo = FoodSearchRepository({ listOf(food("Pork Sinigang", 80.0, FoodSource.LOCAL, id = 1)) }, listOf(Fake(FoodSource.OFF) { throw SourceProblem(SourceState.Failed) }))
        assertEquals(listOf("Pork Sinigang"), repo.search("sinigang").toList().last().items.map { it.name })
    }

    @Test fun `barcodes fall through to the next source`() = runBlocking {
        val none = Fake(FoodSource.OFF) { emptyList() }
        val down = Fake(FoodSource.FATSECRET) { throw SourceProblem(SourceState.Failed) }
        val usda = Fake(FoodSource.USDA) { listOf(food("Cheerios", barcode = "00016000322622")) }
        val repo = FoodSearchRepository({ emptyList() }, listOf(none, down, usda))
        assertEquals("Cheerios", repo.barcode("016000322622", emptyList())?.name)
        // A saved food needs no source at all
        val asked = usda.asked
        assertEquals("Mine", repo.barcode("16000322622", listOf(food("Mine", barcode = "0016000322622")))?.name); assertEquals(asked, usda.asked)
        assertNull(FoodSearchRepository({ emptyList() }, listOf(none)).barcode("12345678", emptyList()))
        try { FoodSearchRepository({ emptyList() }, listOf(down)).barcode("12345678", emptyList()); fail() } catch (e: SourceProblem) { assertEquals(SourceState.Failed, e.state) }
    }

    @Test fun `a source is never asked more than it allows`() {
        var now = 0L
        val limit = CallLimit(3, 60_000) { now }
        assertEquals(listOf(true, true, true, false), List(4) { limit.take() })
        now = 59_999; assertFalse(limit.open()); now = 60_000; assertTrue(limit.take())
        limit.close(10_000); assertFalse(limit.open()); now = 70_000; assertTrue(limit.open())
    }

    // ---- Duplicates ----

    @Test fun `the same barcode is one food, and the fuller entry wins`() {
        val bare = food("Oikos Vanilla", 90.0, FoodSource.OFF, barcode = "0036632038258", protein = null, carbs = null, fat = null)
        val full = food("Greek Yogurt, Vanilla", 88.0, FoodSource.USDA, "Oikos", "36632038258").copy(servingGrams = 150.0)
        val one = mergeFoods(listOf(bare, full)).single()
        assertEquals(FoodSource.USDA, one.source); assertTrue(one.complete); assertEquals(150.0, one.servingGrams!!, 0.0)
        // With equal macros the source that comes first wins, and picks up what it lacks
        val first = mergeFoods(listOf(food("Oikos Vanilla", 90.0, barcode = "036632038258"), full)).single()
        assertEquals(FoodSource.OFF, first.source); assertEquals(150.0, first.servingGrams!!, 0.0)
    }

    @Test fun `the same name and brand is one food unless the numbers disagree`() {
        assertEquals(foodKey(food("Chicken Breast, Raw")), foodKey(food("raw chicken  breasts"))); assertEquals(foodKey(food("Chobani Greek Yogurt", brand = "Chobani")), foodKey(food("Greek Yogurt", brand = "CHOBANI")))
        assertEquals(foodKey(food("Crème Fraîche")), foodKey(food("creme fraiche")))
        assertEquals(1, mergeFoods(listOf(food("Chicken Breast, Raw", 120.0), food("raw chicken breast", 114.0, FoodSource.USDA))).size)
        // Plain and vanilla under one name, another brand, or per serving against per 100 g: kept apart
        assertEquals(2, mergeFoods(listOf(food("Greek Yogurt", 59.0, brand = "Oikos"), food("Greek Yogurt", 95.0, brand = "Oikos"))).size)
        assertEquals(2, mergeFoods(listOf(food("Greek Yogurt", 59.0, brand = "Oikos"), food("Greek Yogurt", 59.0, brand = "Chobani"))).size)
        assertEquals(2, mergeFoods(listOf(food("Fries", 312.0), food("Fries", 312.0).copy(perServing = true))).size)
        // Something you edited is never replaced, and a saved food stays saved when a better entry comes in
        val mine = food("Greek Yogurt", 60.0, FoodSource.LOCAL, protein = null, id = 4).copy(mine = true)
        assertEquals(mine.kcal, mergeFoods(listOf(mine, food("Greek Yogurt", 61.0))).single().kcal, 0.0)
        val saved = food("Greek Yogurt", 60.0, FoodSource.OFF, protein = null, id = 5).copy(uses = 9)
        val better = mergeFoods(listOf(saved, food("Greek Yogurt", 61.0, FoodSource.USDA))).single()
        assertEquals(listOf(5L, 9, FoodSource.USDA), listOf(better.id, better.uses, better.source))
    }

    @Test fun `the best match comes first`() {
        val ranked = rankFoods("cooked rice", listOf(food("Rice Cooker Cake"), food("Fried noodles"), food("Rice, brown, long-grain, cooked, with salt and oil added"), food("Cooked Rice"), food("Jasmine rice, cooked", id = 3)))
        assertEquals(listOf("Jasmine rice, cooked", "Cooked Rice"), ranked.take(2).map { it.name }.sortedDescending().let { listOf(it[1], it[0]) }.sortedDescending()); assertFalse(ranked.any { it.name == "Fried noodles" })
        assertTrue(poorResults(FoodResults("pork adobo", listOf(food("Pork chop"))))); assertFalse(poorResults(FoodResults("pork adobo", listOf(food("Adobo, pork, home style")))))
        assertEquals(listOf("Chicken Breast"), findSaved("chick br", listOf(food("Chicken Breast"), food("Chicken Thigh"))).map { it.name })
    }

    // ---- Reading each database ----

    @Test fun `Open Food Facts answers are read`() {
        val hits = offSearch("""{"hits":[{"code":"9310653103609","brands":["xx:Chobani"],"serving_quantity":160.0,"serving_quantity_unit":"g","serving_size":"1 serving (160 g)","nutriments":{"energy-kcal_100g":86.04,"energy-kj_100g":360.5,"fat_100g":4.0,"carbohydrates_100g":3.9,"proteins_100g":8.6},"product_name":"Greek Yogurt","product_name_en":"Greek Yogurt"},
            {"code":"2000000085748","nutriments":{}},{"code":"1","product_name":"No numbers","nutriments":{"energy-kcal_100g":null}},{"code":"2","product_name":"Typo","nutriments":{"energy-kcal_100g":3700,"proteins_100g":12}},
            {"code":"3","brands":["xx:butcher-s-choice"],"product_name":"COLA ZERO","product_quantity_unit":"ml","nutriments":{"energy-kj_100g":418.4}}],"count":3}""")
        assertEquals(listOf("Greek Yogurt", "Cola Zero"), hits.map { it.name })
        assertEquals(listOf("Chobani", 86.04, 8.6, 160.0), hits[0].let { listOf(it.brand, it.kcal, it.protein, it.servingGrams) }); assertEquals("1 serving (160 g)", hits[0].unitLabel(FoodUnit.SERVING))
        // Only kJ given, no macros, and a drink
        assertEquals(100.0, hits[1].kcal, 1e-6); assertNull(hits[1].protein); assertFalse(hits[1].complete); assertEquals("100 ml", hits[1].unitLabel(FoodUnit.HUNDRED)); assertEquals("Butcher S Choice", hits[1].brand)
        val nutella = offProduct("""{"code":"3017624010701","product":{"brands":"Ferrero, Nutella","code":"3017624010701","nutriments":{"energy-kcal_100g":539,"proteins_100g":6.3,"carbohydrates_100g":57.5,"fat_100g":30.9},"product_name":"Nutella"},"status":1}""")!!
        assertEquals(listOf("Nutella", "Ferrero", "3017624010701", 539.0), listOf(nutella.name, nutella.brand, nutella.barcode, nutella.kcal))
        assertNull(offProduct("""{"code":"00000001","status":0,"status_verbose":"no code or invalid code"}"""))
        try { offSearch("<!DOCTYPE html>"); fail() } catch (e: SourceProblem) { assertEquals(SourceState.Failed, e.state) }
    }

    @Test fun `USDA answers are read`() {
        val all = usdaSearch("""{"totalHits":2,"foods":[{"fdcId":2777025,"description":"Cheerios Cereal","gtinUpc":"00016000322622","brandOwner":"GENERAL MILLS SALES INC.","brandName":"Cheerios","servingSizeUnit":"GRM","servingSize":28.0,"householdServingFullText":"1 bowl",
            "foodNutrients":[{"nutrientId":1003,"value":14.3},{"nutrientId":1004,"value":7.14},{"nutrientId":1005,"value":75.0},{"nutrientId":1008,"value":357}]},
            {"fdcId":2708402,"description":"Rice, cooked, NFS","foodNutrients":[{"nutrientId":1003,"value":2.67},{"nutrientId":1062,"value":539.7},{"nutrientId":1005,"value":27.99}],"foodMeasures":[{"disseminationText":"Quantity not specified","gramWeight":118,"rank":1},{"disseminationText":"1 cup, cooked","gramWeight":158,"rank":2}]}]}""")
        assertEquals(listOf("Cheerios", 28.0, 357.0, 14.3), all[0].let { listOf(it.brand, it.servingGrams, it.kcal, it.protein) }); assertEquals("1 bowl (28 g)", all[0].unitLabel(FoodUnit.SERVING))
        assertEquals("1 cup, cooked (158 g)", all[1].unitLabel(FoodUnit.SERVING)); assertEquals(129.0, all[1].kcal, .1); assertNull(all[1].fat)
        assertEquals(emptyList<FoodItem>(), usdaSearch("""{"foods":[]}"""))
    }

    @Test fun `FatSecret answers are read, whatever their portion`() {
        fun line(d: String) = """{"food_id":"1","food_name":"Fries","brand_name":"Diner","food_description":"$d"}"""
        val list = fatSecretSearch("""{"foods":{"total_results":"3","food":[${line("Per 100g - Calories: 312kcal | Fat: 15.00g | Carbs: 41.00g | Protein: 3.40g")},${line("Per 50g - Calories: 156kcal | Fat: 7.50g | Carbs: 20.50g | Protein: 1.70g")},${line("Per 1 serving - Calories: 1,240kcal | Fat: 60.00g | Carbs: 130.00g | Protein: 40.00g")}]}}""")
        assertEquals(listOf(312.0, 312.0, 1240.0), list.map { it.kcal }); assertEquals(listOf(false, false, true), list.map { it.perServing }); assertEquals(3.4, list[1].protein!!, 1e-9)
        assertEquals(listOf(FoodUnit.SERVING), list[2].units); assertEquals("1 serving", list[2].unitLabel(FoodUnit.SERVING))
        // One result isn't sent as a list, and none has no list at all
        assertEquals(1, fatSecretSearch("""{"foods":{"food":${line("Per 100g - Calories: 312kcal | Fat: 15.00g | Carbs: 41.00g | Protein: 3.40g")}}}""").size); assertEquals(0, fatSecretSearch("""{"foods":{"total_results":"0"}}""").size)
        for ((code, state) in listOf(5 to SourceState.Rejected, 8 to SourceState.Rejected, 11 to SourceState.RateLimited, 12 to SourceState.RateLimited, 21 to SourceState.Blocked, 20 to SourceState.Failed))
            try { fatSecretSearch("""{ "error": {"code": $code, "message": "x" }}"""); fail() } catch (e: SourceProblem) { assertEquals(state, e.state) }
    }

    @Test fun `FatSecret requests are signed`() {
        // Worked out separately in Python, with a query that needs escaping
        val q = signedQuery("https://platform.fatsecret.com/rest/foods/search/v1", mapOf("format" to "json", "max_results" to "20", "search_expression" to "chicken breast & rice"), "key", "secret", "abc123", 1700000000)
        assertTrue(q, q.startsWith("format=json&max_results=20&oauth_consumer_key=key&oauth_nonce=abc123&oauth_signature_method=HMAC-SHA1&oauth_timestamp=1700000000&oauth_version=1.0&search_expression=chicken%20breast%20%26%20rice&oauth_signature="))
        assertEquals("cOjRwDnxSVwHh0JbCwEqThN/WAw=", java.net.URLDecoder.decode(q.substringAfter("oauth_signature="), "UTF-8"))
    }

    // ---- Amounts and recipes ----

    @Test fun `amounts scale the numbers`() {
        val rice = food("Rice", 130.0, protein = 2.7, carbs = 28.0, fat = 0.3).copy(servingGrams = 158.0, servingText = "1 cup")
        assertEquals(195.0, rice.macros(150.0, FoodUnit.GRAM).kcal, 1e-9); assertEquals(195.0, rice.macros(1.5, FoodUnit.HUNDRED).kcal, 1e-9); assertEquals(130 * 1.58 * 2, rice.macros(2.0, FoodUnit.SERVING).kcal, 1e-9); assertEquals(4.05, rice.macros(150.0, FoodUnit.GRAM).protein, 1e-9)
        assertEquals(listOf("150 g", "150 g", "1 cup (158 g)", "2 × 1 cup (158 g)"), listOf(rice.amountText(150.0, FoodUnit.GRAM), rice.amountText(1.5, FoodUnit.HUNDRED), rice.amountText(1.0, FoodUnit.SERVING), rice.amountText(2.0, FoodUnit.SERVING)))
        // Only known by the serving: no grams to offer
        val combo = food("Combo", 1240.0).copy(perServing = true, servingText = "1 meal")
        assertEquals(listOf(FoodUnit.SERVING), combo.units); assertEquals(620.0, combo.macros(0.5, FoodUnit.SERVING).kcal, 1e-9); assertNull(combo.grams(1.0, FoodUnit.SERVING))
        assertEquals(1.0 to FoodUnit.SERVING, rice.usual); assertEquals(150.0 to FoodUnit.GRAM, rice.copy(lastAmount = 150.0, lastUnit = FoodUnit.GRAM).usual)
    }

    @Test fun `a logged entry can be changed without its food`() {
        val rice = food("Rice", 130.0).copy(id = 3, servingGrams = 158.0, servingText = "1 cup")
        for ((amount, unit) in listOf(150.0 to FoodUnit.GRAM, 1.5 to FoodUnit.HUNDRED, 2.0 to FoodUnit.SERVING)) {
            val e = entryOf(rice, amount, unit, "2026-12-23", Meal.Lunch, 5)
            val again = entryOf(foodOf(e), amount, unit, e.date, e.meal, e.at)
            assertEquals("$unit", e.kcal, again.kcal, 1e-9); assertEquals(e.amountText, again.amountText); assertEquals(e.kcal * 2, entryOf(foodOf(e), amount * 2, unit, e.date, e.meal, e.at).kcal, 1e-9)
        }
        val copied = copyEntries(listOf(entryOf(rice, 100.0, FoodUnit.GRAM, "2026-12-22", Meal.Dinner, 5)), "2026-12-23", null, 9).single()
        assertEquals(listOf(0L, "2026-12-23", Meal.Dinner, 130.0), listOf(copied.id, copied.date, copied.meal, copied.kcal))
    }

    @Test fun `a recipe adds up its ingredients and splits them by serving`() {
        val pork = food("Pork shoulder", 250.0, protein = 24.0, carbs = 0.0, fat = 17.0); val sauce = food("Soy sauce", 53.0, protein = 8.0, carbs = 5.0, fat = 0.6)
        val r = Recipe(SavedRecipe(9, "Pork Adobo", 4.0), listOf(ingredientOf(pork, 800.0, FoodUnit.GRAM), ingredientOf(sauce, 1.2, FoodUnit.HUNDRED)))
        assertEquals(2000 + 63.6, r.total.kcal, 1e-6); assertEquals(192 + 9.6, r.total.protein, 1e-6); assertEquals(136 + 0.72, r.total.fat, 1e-6)
        assertEquals(r.total.kcal / 4, r.perServing.kcal, 1e-9); assertEquals(230.0, r.servingGrams!!, 1e-9)
        val e = entryOf(r.food, 1.5, FoodUnit.SERVING, "2026-12-23", Meal.Dinner, 0)
        assertEquals(r.total.kcal / 4 * 1.5, e.kcal, 1e-9); assertEquals("1.5 × 1 serving (230 g)", e.amountText)
        // An ingredient without a weight leaves the recipe without one
        assertNull(r.copy(ingredients = r.ingredients + ingredientOf(food("Combo").copy(perServing = true), 1.0, FoodUnit.SERVING)).servingGrams)
    }

    // ---- FitDash before Health Connect ----

    private val today = LocalDate.parse("2026-12-23")
    private fun diary(vararg days: Pair<Int, Double>) = days.associate { (ago, kcal) -> today.minusDays(ago.toLong()).toString().let { it to DayFood(it, kcal, kcal / 10, kcal / 8, kcal / 30, 2) } }
    private val synced = Day(steps = 5000, kcal = 1420, protein = 128, carbs = 140, fat = 42, logStreak = 3, kcalDays = listOf(1600, 1610, 0, 0, 0, 1700, 1800, 1420), proteinDays = listOf(100, 101, 0, 0, 0, 110, 120, 128),
        carbDays = List(8) { 100 }, fatDays = List(8) { 50 }, foodDaysAgo = listOf(0, 1, 2, 6, 7, 8, 9, 10, 11))

    @Test fun `the diary decides a day as soon as it has an entry, and Health Connect fills the rest`() {
        assertEquals(DayNutrition(Macros(300.0, 30.0, 37.5, 10.0), true), nutritionOn(diary(0 to 300.0).values.single(), Macros(1420.0)))
        assertEquals(DayNutrition(Macros(1420.0), false), nutritionOn(null, Macros(1420.0))); assertEquals(DayNutrition(Macros(), false), nutritionOn(null, null))
        // Nothing logged here: exactly what Health Connect said
        assertEquals(synced, synced.withDiary(emptyMap(), today))
        // Today from FitDash alone, never added to Health Connect's 1,420, and other days untouched
        val d = synced.withDiary(diary(0 to 300.0, 3 to 2000.0), today)
        assertEquals(listOf(300, 30, 38, 10), listOf(d.kcal, d.protein, d.carbs, d.fat)); assertTrue(d.foodFromFitDash)
        assertEquals(listOf(1600, 1610, 0, 0, 2000, 1700, 1800, 300), d.kcalDays); assertEquals(5000, d.steps)
        // Entries only on another day leave today to Health Connect
        val other = synced.withDiary(diary(1 to 900.0), today)
        assertEquals(1420, other.kcal); assertFalse(other.foodFromFitDash); assertEquals(900, other.kcalDays[6])
        // Works before Health Connect has ever synced
        assertEquals(listOf(0, 0, 0, 0, 0, 0, 0, 500), Day().withDiary(diary(0 to 500.0), today).kcalDays)
    }

    @Test fun `the logging streak counts days from either one`() {
        assertEquals(4, synced.withDiary(diary(3 to 1900.0), today).logStreak)
        // Two gap days filled in here join the older days Health Connect has, past the week the app keeps in full
        assertEquals(12, synced.withDiary(diary(3 to 1900.0, 4 to 1900.0, 5 to 1900.0), today).logStreak)
        assertEquals(synced.foodDaysAgo, unpackDay(packDay(synced))!!.foodDaysAgo); assertEquals(synced.carbDays, unpackDay(packDay(synced))!!.carbDays)
        // The widget shows the diary too, even before anything has synced
        val t = Targets(170.0, 4, 6500, 480, 1700, 127, 170, 56, 5.0, 90)
        val food = diary(0 to 640.0)
        assertEquals("640", widgetStats(emptyList(), synced, t, today, 700, null, food)[3].value); assertEquals("640", widgetStats(emptyList(), null, t, today, 700, null, food)[3].value); assertEquals("–", widgetStats(emptyList(), null, t, today, 700)[3].value)
    }

    // ---- AI meals ----

    private val good = """{"meal":"Lunch","assumptions":"Braised pork shoulder, fat trimmed.","items":[
        {"name":"Pork Adobo","category":"meat","grams":120,"calories":282,"protein":30,"carbs":2,"fat":17,"confidence":"high"},
        {"name":"Bok Choy","category":"veg","grams":60,"calories":10,"protein":1,"carbs":1.5,"fat":0.1,"confidence":"medium"},
        {"name":"Carrots","category":"veg","grams":20,"calories":7,"protein":0.2,"carbs":1.6,"fat":0,"confidence":"low"}]}"""

    @Test fun `the prompt carries exactly the weights that were entered`() {
        val full = MealPromptBuilder.build(MealWeights(150.0, 80.5, 60.0, "fat trimmed,\n no rice"), Meal.Lunch)
        for (line in listOf("- Cooked meat: 150 g", "- Vegetables: 80.5 g", "- Soup or sauce: 60 g", "These weights are exact", "fat trimmed, no rice", "\"meal\":\"Lunch\"", "Return ONLY valid JSON")) assertTrue(line, line in full)
        assertFalse("I didn't weigh any" in full)
        val some = MealPromptBuilder.build(MealWeights(meat = 150.0, sauce = 0.0), Meal.Dinner)
        assertTrue("- Cooked meat: 150 g" in some && "I didn't weigh any vegetables or soup or sauce." in some && "\"meal\":\"Dinner\"" in some); assertFalse("- Vegetables" in some || "0 g" in some.replace("150 g", "") || "My note" in some)
        val none = MealPromptBuilder.build(MealWeights(), Meal.Snacks)
        assertTrue("judge every weight from the photo" in none); assertFalse("These weights are exact" in none)
        // What it asks for is what the app reads
        val form = full.substring(full.indexOf("{\"meal\"")).replace("meat|veg|sauce|other", "meat").replace("high|medium|low", "high").replace("\"name\":\"\"", "\"name\":\"X\"").replace("\"grams\":0", "\"grams\":1")
        assertEquals(1, readMeal(form).items.size)
        assertTrue("missing" in MealPromptBuilder.repair("the end is missing") && "ONLY valid JSON" in MealPromptBuilder.repair("x"))
        val schema = mealSchema().getJSONObject("properties").getJSONObject("items").getJSONObject("items")
        assertEquals(setOf("name", "category", "grams", "calories", "protein", "carbs", "fat", "confidence", "assumptions"), schema.getJSONArray("required").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
    }

    @Test fun `answers are read with or without fences and small talk`() {
        for (text in listOf(good, "```json\n$good\n```", "```\n$good\n```", "Here you go!\n\n```json\n$good\n```\nEnjoy {your} meal!", good.replace('"', '“'))) {
            val r = readMeal(text)
            assertEquals(listOf("Pork Adobo", "Bok Choy", "Carrots"), r.items.map { it.name }); assertEquals(Meal.Lunch, r.meal); assertEquals("Braised pork shoulder, fat trimmed.", r.assumptions)
            assertEquals(listOf(MealPart.MEAT, MealPart.VEG, MealPart.VEG), r.items.map { it.part }); assertEquals(listOf(Confidence.High, Confidence.Medium, Confidence.Low), r.items.map { it.confidence })
            assertEquals(299.0, mealTotal(r.items).kcal, 1e-9)
        }
        // Units and brackets inside text are fine
        val loose = readMeal("""{"items":[{"name":"Soup {miso}","category":"soup","grams":"250 g","calories":"84 kcal","protein":"6","carbs":8,"fat":"3.1g","confidence":"HIGH","assumptions":"Thin broth"}]}""").items.single()
        assertEquals(listOf("Soup {miso}", MealPart.SAUCE, 250.0, 84.0, 3.1, "Thin broth"), listOf(loose.name, loose.part, loose.grams, loose.macros.kcal, loose.macros.fat, loose.assumptions))
    }

    @Test fun `an answer that can't be used says why and never makes numbers up`() {
        fun why(text: String) = try { readMeal(text); null } catch (e: MealProblem) { e.message!! }
        val item = """{"name":"Rice","category":"other","grams":150,"calories":195,"protein":4,"carbs":42,"fat":0.4}"""
        for ((text, part) in listOf("" to "nothing here", "I can't see a photo." to "no JSON", MealPromptBuilder.build(MealWeights(), Meal.Lunch) to "the prompt itself", good.dropLast(30) to "stops partway", """{"items":[{"name":"Rice" "grams":1}]}""" to "mistake", """{"food":[]}""" to "\"items\"",
            """{"assumptions":"The photo is too dark.","items":[]}""" to "too dark", """{"items":[${item.replace("Rice", "")}]}""" to "no name", """{"items":[${item.replace("\"calories\":195,", "")}]}""" to "Rice has no calories",
            """{"items":[${item.replace("4,", "null,")}]}""" to "no protein", """{"items":[${item.replace("150", "\"about a cup\"")}]}""" to "isn't a usable number", """{"items":[${item.replace("195", "-5")}]}""" to "isn't a usable number",
            """{"items":[${item.replace("150", "0")}]}""" to "no weight", """{"items":[${item.replace("195", "0")}]}""" to "no calories", """{"items":["Rice"]}""" to "Item 1"))
            assertTrue("$text -> ${why(text)}", why(text)?.contains(part) == true)
    }

    @Test fun `changing the grams scales everything else`() {
        val pork = readMeal(good).items[0]
        val half = pork.withGrams(60.0)
        assertEquals(listOf(60.0, 141.0, 15.0, 1.0, 8.5), half.macros.let { listOf(half.grams, it.kcal, it.protein, it.carbs, it.fat) })
        // Typing 1, 15, 150 one digit at a time ends up where typing it at once does
        val typed = pork.withGrams(1.0).withGrams(15.0).withGrams(150.0)
        assertEquals(pork.withGrams(150.0).macros.kcal, typed.macros.kcal, 1e-9); assertEquals(pork, pork.withGrams(0.0)); assertEquals(pork, pork.withGrams(-5.0))
        // After correcting the calories, later changes scale the corrected number
        assertEquals(600.0, pork.copy(macros = pork.macros.copy(kcal = 300.0)).withGrams(240.0).macros.kcal, 1e-9)
        assertFalse(pork.odd); assertTrue(pork.copy(macros = pork.macros.copy(kcal = 700.0)).odd)
        val blank = MealItem(9, "Rice", MealPart.OTHER, 0.0, Macros(), Confidence.High)
        assertEquals(80.0, blank.withGrams(80.0).grams, 0.0)
    }

    @Test fun `the scale outranks the photo`() {
        val r = holdToScale(readMeal(good), MealWeights(meat = 150.0, veg = 120.0, sauce = 90.0))
        assertEquals(listOf(150.0, 90.0, 30.0), r.items.map { it.grams }); assertEquals(352.5, r.items[0].macros.kcal, 1e-9); assertEquals(15.0, r.items[1].macros.kcal, 1e-9); assertTrue(r.items.none { it.guessed })
        // A weighed part the answer left out is pointed out, not invented
        assertEquals(listOf("Your 90 g of soup or sauce isn't in the answer. Add it by hand, or try again."), r.warnings)
        val some = holdToScale(readMeal(good), MealWeights(meat = 120.0))
        assertEquals(listOf(false, true, true), some.items.map { it.guessed }); assertEquals(60.0, some.items[1].grams, 0.0); assertEquals(emptyList<String>(), some.warnings)
    }

    @Test fun `a reviewed meal becomes entries and a recipe`() {
        val items = readMeal(good).items
        val entries = mealEntries(items, FoodSource.PASTE, "2026-12-23", Meal.Lunch, 5)
        assertEquals(listOf("AI Paste", "120 g", 282.0, Meal.Lunch), entries[0].let { listOf(it.source.label, it.amountText, it.kcal, it.meal) }); assertEquals("Gemini", FoodSource.PHOTO.label)
        val recipe = Recipe(SavedRecipe(1, mealName(items)), mealIngredients(items))
        assertEquals("Pork Adobo, Bok Choy and Carrots", recipe.saved.name); assertEquals(299.0, recipe.food.macros(1.0, FoodUnit.SERVING).kcal, 1e-9); assertEquals(200.0, recipe.servingGrams!!, 1e-9)
    }

    @Test fun `a dish estimate is read and stays marked as one`() {
        val f = readEstimate("```json\n{\"name\":\"Pork Sinigang\",\"serving\":\"1 bowl\",\"grams\":350,\"calories\":280,\"protein\":21,\"carbs\":14,\"fat\":15.75,\"assumptions\":\"Pork belly, no rice\"}\n```", "sinigang")
        assertEquals(80.0, f.kcal, 1e-9); assertEquals(280.0, f.macros(1.0, FoodUnit.SERVING).kcal, 1e-9); assertEquals("Gemini Est.", f.source.label); assertEquals("Pork belly, no rice", f.note); assertEquals("1 bowl (350 g)", f.unitLabel(FoodUnit.SERVING))
        for (bad in listOf("", "No idea", """{"name":"X"}""", """{"calories":0,"protein":0,"carbs":0,"fat":0}""", """{"grams":10,"calories":900,"protein":1,"carbs":1,"fat":1}""")) try { readEstimate(bad, "x"); fail(bad) } catch (e: java.io.IOException) { assertNotNull(e.message) }
    }

    // ---- Database upgrade ----

    @Test fun `the DEXA build's database upgrades without losing a scan`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            val run = db.createStatement()
            run.execute("CREATE TABLE `BodyScan` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `totalWeightLbs` REAL, `leanSoftTissueLbs` REAL, `fatLbs` REAL, `boneLbs` REAL, `notes` TEXT NOT NULL, `oldFatPercent` REAL)")
            run.execute("INSERT INTO BodyScan VALUES (3, '2026-10-10', 152.6, 105.4, 42.4, 4.9, 'Rexall', NULL), (9, '2024-02-02', NULL, NULL, NULL, NULL, '', 31.5)")
            run.execute("CREATE TABLE `SetEntry` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL)"); run.execute("INSERT INTO SetEntry VALUES (1, '2026-12-20')")
            (dexaScansAside + foodTables + syncTables + versionEight).forEach { run.execute(it) }
            val time = run.executeQuery("SELECT at FROM SetEntry"); time.next(); time.getLong(1); assertTrue(time.wasNull())
            val r = run.executeQuery("SELECT weight, fat, lean, notes FROM BodyScan ORDER BY id")
            r.next(); assertEquals(152.6, r.getDouble(1), 0.0); assertEquals(27.785, r.getDouble(2), .001); assertEquals(105.4, r.getDouble(3), 0.0); assertEquals("Rexall", r.getString(4))
            r.next(); r.getDouble(1); assertTrue(r.wasNull()); assertEquals(31.5, r.getDouble(2), 0.0)
            // Bone and the exact pounds wait here for the DEXA build
            val kept = run.executeQuery("SELECT boneLbs FROM BodyScanInPounds WHERE id = 3"); kept.next(); assertEquals(4.9, kept.getDouble(1), 0.0)
            // One scan is corrected in the main build, then the DEXA build is installed again
            run.execute("INSERT INTO BodyScanInPounds VALUES (12, '2025-05-05', 160.0, 100.0, 50.0, 5.0, '', NULL)"); run.execute("INSERT INTO BodyScan VALUES (12, '2025-05-05', 161.0, 31.0, 100.0, '')")
            (scansToPounds + scansPickedUp).forEach { run.execute(it) }
            val whole = run.executeQuery("SELECT totalWeightLbs, leanSoftTissueLbs, fatLbs, boneLbs, notes FROM BodyScan ORDER BY id")
            whole.next(); assertEquals(listOf(152.6, 105.4, 42.4, 4.9), (1..4).map { whole.getDouble(it) }); assertEquals("Rexall", whole.getString(5))
            whole.next(); whole.getDouble(1); assertTrue(whole.wasNull()); whole.next(); assertEquals(161.0, whole.getDouble(1), 0.0); whole.getDouble(4); assertTrue(whole.wasNull())
            assertFalse(run.executeQuery("SELECT 1 FROM sqlite_master WHERE name = 'BodyScanInPounds'").next())
            for (table in listOf("FoodItem", "FoodLogEntry", "SavedRecipe", "RecipeIngredient", "WorkoutDetail", "PastActivity", "HealthWrite", "ImportedRecord", "ImportRun")) assertFalse(run.executeQuery("SELECT * FROM $table").next())
        }
    }
}
