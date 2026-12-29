package com.example.fitdash

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** What the trackers work out, without a phone. */
class PlatformTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 28)
    @After fun reset() { }
    private fun set(date: String, name: String, weight: Double, reps: Int, rpe: Double? = null, warm: Boolean = false, id: Long = 0, category: String = "") = SetEntry(id = id, date = date, exercise = name, category = category, weight = weight, reps = reps, rpe = rpe, warmup = warm)
    private fun food(name: String, kcal: Double, nutrients: Nutrition = emptyMap(), meal: Meal = Meal.Lunch, id: Long = 0, scan: String? = null, date: String = "2026-12-28") =
        FoodLogEntry(id = id, date = date, meal = meal, name = name, source = FoodSource.USDA, amount = 100.0, unit = FoodUnit.GRAM, amountText = "100 g", grams = 100.0, kcal = kcal, protein = 10.0, carbs = 5.0, fat = 2.0, nutrients = nutrients.json(), scan = scan)

    // ---- Nutrients ----

    @Test fun `what isn't listed is unknown and never zero`() {
        val a = food("Oats", 300.0, mapOf(Nutrient.FIBER to 10.0, Nutrient.SODIUM to 0.0)); val b = food("AI soup", 200.0)
        val t = nutrientTotals(listOf(a, b))
        assertEquals(NutrientTotal(10.0, 1, 2), t[Nutrient.FIBER]); assertFalse(t.getValue(Nutrient.FIBER).whole)
        assertEquals("a listed zero counts", NutrientTotal(0.0, 1, 2), t[Nutrient.SODIUM]); assertNull(t[Nutrient.IRON])
        assertEquals("a recipe only claims what every ingredient lists", mapOf(Nutrient.SODIUM to 5.0), sumKnown(listOf(mapOf(Nutrient.SODIUM to 2.0, Nutrient.IRON to 1.0), mapOf(Nutrient.SODIUM to 3.0))))
        assertNull(emptyMap<Nutrient, Double>().json())
    }

    @Test fun `both databases end up in the same units`() {
        val off = offNutrition(JSONObject("""{"fiber_100g":3.5,"sodium_100g":0.4,"vitamin-c_100g":0.06,"vitamin-b12_100g":0.0000024,"iron_100g":-1,"sugars_100g":"12.5","calcium_100g":900}"""))
        assertEquals(3.5, off.getValue(Nutrient.FIBER), 1e-9); assertEquals(400.0, off.getValue(Nutrient.SODIUM), 1e-6); assertEquals(60.0, off.getValue(Nutrient.VITAMIN_C), 1e-6); assertEquals(2.4, off.getValue(Nutrient.B12), 1e-6); assertEquals(12.5, off.getValue(Nutrient.SUGAR), 1e-9)
        assertFalse("a negative number is a mistake", Nutrient.IRON in off); assertFalse("and so is more than the food weighs", Nutrient.CALCIUM in off)
        val usda = usdaNutrition { mapOf(1079 to 2.0, 1093 to 380.0, 1063 to 4.0, 1177 to 30.0)[it] }
        assertEquals(mapOf(Nutrient.FIBER to 2.0, Nutrient.SUGAR to 4.0, Nutrient.SODIUM to 380.0, Nutrient.FOLATE to 30.0), usda)
    }

    @Test fun `nutrients follow the amount, into the diary and back`() {
        val f = FoodItem(name = "Beans", source = FoodSource.USDA, kcal = 130.0, protein = 9.0, carbs = 23.0, fat = 0.5, servingGrams = 180.0, servingText = "1 cup", nutrients = mapOf(Nutrient.FIBER to 8.0).json())
        val e = entryOf(f, 2.0, FoodUnit.SERVING, "2026-12-28", Meal.Dinner, 1)
        assertEquals(28.8, e.nutrition.getValue(Nutrient.FIBER), 1e-6)
        assertEquals("the food rebuilt from the entry has them per 100 g again", 8.0, readNutrition(foodOf(e).nutrients).getValue(Nutrient.FIBER), 1e-3)
        assertEquals("half the portion, half the fiber", 14.4, e.edited(1.0, FoodUnit.SERVING, Meal.Dinner, Waste()).nutrition.getValue(Nutrient.FIBER), 1e-3)
        assertEquals("what was left over isn't counted", 14.4, e.withWaste(180.0).nutrition.getValue(Nutrient.FIBER), 1e-3)
        val recipe = Recipe(SavedRecipe(name = "Chili", servings = 2.0), listOf(ingredientOf(e), ingredientOf(e)))
        assertEquals(28.8, readNutrition(recipe.food.nutrients).getValue(Nutrient.FIBER), 1e-3)
    }

    @Test fun `sources add up the same food and sort by what it gave`() {
        val c = contributions(listOf(food("Bread", 200.0, id = 1), food("Soup", 100.0, id = 2), food("bread", 100.0, id = 3, meal = Meal.Dinner))) { it.macros.kcal }
        assertEquals(listOf("Bread" to 300.0, "Soup" to 100.0), c.map { it.name to it.value }); assertEquals(0.75, c.first().share, 1e-9); assertEquals(listOf(1L, 3L), c.first().entries.map { it.id })
        assertTrue(contributions(emptyList()) { 1.0 }.isEmpty())
    }

    @Test fun `goals go four ways and are kept`() {
        assertEquals(true, NutrientGoal(Aim.MIN, low = 28.0).met(30.0)); assertEquals(false, NutrientGoal(Aim.MAX, high = 2300.0).met(2400.0)); assertEquals(false, NutrientGoal(Aim.RANGE, 10.0, 20.0).met(21.0)); assertNull(NutrientGoal(Aim.INFO).met(5.0))
        val mine = readGoals(null) + (Nutrient.SODIUM to NutrientGoal(Aim.RANGE, 1500.0, 2000.0, false))
        assertEquals(mine, readGoals(writeGoals(mine))); assertEquals("nothing saved is the usual", "{}", writeGoals(readGoals("broken")))
    }

    @Test fun `a pattern needs enough days that say something`() {
        val goals = readGoals(null)
        fun days(n: Int, fiber: Double) = (1..n).associate { "2026-12-%02d".format(it) to listOf(food("A", 100.0, mapOf(Nutrient.FIBER to fiber))) }
        assertEquals(listOf(Nutrient.FIBER to (6 to 6)), lowPatterns(days(6, 5.0), goals)); assertTrue(lowPatterns(days(3, 5.0), goals).isEmpty()); assertTrue(lowPatterns(days(6, 30.0), goals).isEmpty())
        assertTrue("days that mostly don't list it say nothing", lowPatterns((1..6).associate { "$it" to listOf(food("A", 1.0, mapOf(Nutrient.FIBER to 1.0)), food("B", 1.0), food("C", 1.0)) }, goals).isEmpty())
    }

    @Test fun `allergens are found, and silence isn't safety`() {
        val diet = Diet(setOf(Avoid.MILK, Avoid.NUTS, Avoid.GLUTEN), listOf("cinnamon"))
        fun f(name: String, ingredients: String? = null, allergens: String? = null) = FoodItem(name = name, source = FoodSource.OFF, kcal = 100.0, protein = 1.0, carbs = 1.0, fat = 1.0, ingredients = ingredients, allergens = allergens)
        assertNull("nothing is known, so nothing is promised", dietHits(f("Mystery Stew"), diet))
        assertEquals(listOf(DietHit("Milk", true), DietHit("Tree Nuts (traces)", true)), dietHits(f("Bar", "sugar", "milk,?nuts"), diet))
        assertEquals(listOf("Gluten", "cinnamon"), dietHits(f("Bun", "Wheat flour, water, Cinnamon"), diet)!!.map { it.label })
        assertEquals("almond milk has nuts and no milk", listOf("Tree Nuts"), dietHits(f("Almond Milk"), diet)!!.map { it.label })
        assertEquals(emptyList<DietHit>(), dietHits(f("Crackers", "gluten-free rice flour, coconut milk, cream of tartar, cocoa butter"), diet))
        assertEquals("milk,?nuts", offAllergens(JSONObject("""{"allergens_tags":["en:milk"],"traces_tags":["en:nuts","en:milk"]}"""))); assertNull(offAllergens(JSONObject("{}")))
    }

    @Test fun `food quality only judges what's listed`() {
        val f = FoodItem(name = "Lentils", source = FoodSource.USDA, kcal = 116.0, protein = 9.0, carbs = 20.0, fat = 0.4, nutrients = mapOf(Nutrient.FIBER to 7.9, Nutrient.SODIUM to 2.0).json())
        assertEquals(listOf("High in protein", "High in fiber", "Little sodium"), foodQuality(f).map { it.label }); assertTrue(foodQuality(f.copy(kcal = 0.0)).isEmpty())
        assertEquals(-1, foodQuality(f.copy(nutrients = mapOf(Nutrient.SODIUM to 900.0).json())).last().level)
    }

    // ---- Meals and the diary ----

    @Test fun `meals can be renamed, hidden and added without touching what's stored`() {
        assertEquals(listOf("Breakfast", "Lunch", "Dinner", "Snacks"), Meal.entries.map { it.key }); assertEquals(Meals.usual, Meals.read(null)); assertEquals(Meals.usual, Meals.read("[]"))
        val mine = listOf(MealSlot("Dinner", "Supper", from = 16), MealSlot("Pre", "Pre-Workout"), MealSlot("Snacks", "Snacks", hidden = true, from = 21))
        assertEquals(mine, Meals.read(Meals.write(mine))); assertEquals("Lunch 2", Meals.fresh("Lunch", listOf("Lunch"))); assertEquals("Tea", Meals.fresh("Tea", listOf("Lunch")))
        assertEquals("a meal that isn't in the list still shows when it has foods", listOf("Breakfast", "Lunch", "Dinner", "Snacks", "Brunch"), Meals.and(listOf(Meal("Brunch"), Meal.Lunch)).map { it.name })
        assertEquals(listOf(Meal.Breakfast, Meal.Lunch, Meal.Dinner, Meal.Snacks), listOf(6, 12, 18, 22).map { mealAt(it) })
        assertEquals("the stored text is the key", "Snacks", MealText().write(MealText().read("Snacks")))
    }

    @Test fun `foods from one photo stay together, and two photos stay apart`() {
        val l = listOf(food("Rice", 1.0, id = 1, scan = "a"), food("Egg", 1.0, id = 2), food("Fish", 1.0, id = 3, scan = "a"), food("Pie", 1.0, id = 4, scan = "b"), food("Tea", 1.0, id = 5, scan = "b"), food("Alone", 1.0, id = 6, scan = "c"))
        val rows = diaryRows(l)
        assertEquals(listOf("a", 2L, "b", 6L), rows.map { if (it is DiaryRow.Plate) it.scan else (it as DiaryRow.One).entry.id }); assertEquals(listOf(1L, 3L), (rows[0] as DiaryRow.Plate).entries.map { it.id })
        val copy = copyEntries(l, "2026-12-29", null, 9)
        assertEquals("a copied plate is its own", 2, copy.take(3).mapNotNull { it.scan }.distinct().size + 1); assertFalse(copy.any { it.scan == "a" }); assertEquals(copy[0].scan, copy[2].scan); assertNull(copy[1].scan)
    }

    @Test fun `a shopping list takes a recipe's ingredients and puts the same ones together`() {
        fun part(name: String, amount: String, grams: Double?) = RecipeIngredient(recipeId = 7, position = 0, name = name, amountText = amount, grams = grams, kcal = 1.0, protein = 0.0, carbs = 0.0, fat = 0.0)
        val r = Recipe(SavedRecipe(id = 7, name = "Bowl", servings = 2.0), listOf(part("Rice", "200 g", 200.0), part("Salt", "1 pinch", null), part(SITE_NUMBERS, "all servings", null)))
        assertEquals(listOf("Rice" to "200 g", "Salt" to "1 pinch"), shoppingFor(r).map { it.name to it.amount }); assertEquals(listOf("Rice" to "300 g", "Salt" to "1.5 × 1 pinch"), shoppingFor(r, 3.0).map { it.name to it.amount })
        val (old, new) = joinShopping(listOf(ShoppingItem(id = 1, name = "rice", amount = "100 g"), ShoppingItem(id = 2, name = "Salt", amount = "1 pinch", checked = true)), shoppingFor(r))
        assertEquals(listOf(1L to "300 g"), old.map { it.id to it.amount }); assertEquals("what's ticked was bought already", listOf("Salt" to "1 pinch"), new.map { it.name to it.amount })
        assertEquals(listOf("400 g", "2 pinch"), scaled(r.ingredients.take(2), 2.0).map { it.amountText })
    }

    @Test fun `a recipe page is read from its own description`() {
        val html = """<html><script type="application/ld+json">{"@context":"https://schema.org","@graph":[{"@type":"WebPage"},{"@type":["Recipe"],"name":"Tofu &amp; Rice","recipeYield":["4","4 servings"],"prepTime":"PT15M","cookTime":"PT1H5M","recipeCategory":"Dinner",
            "recipeIngredient":["1 block <b>tofu</b>","2 cups rice"],"recipeInstructions":[{"@type":"HowToSection","itemListElement":[{"@type":"HowToStep","text":"Press."},{"@type":"HowToStep","text":"Fry."}]}],"nutrition":{"calories":"420 kcal","proteinContent":"21 g"}}]}</script></html>"""
        val r = webRecipe(html, "https://example.com/r")!!
        assertEquals(listOf("Tofu & Rice", 4.0, 15, 65, "Press.\nFry.", "Dinner"), r.saved.run { listOf(name, servings, prep, cook, steps, tags) }); assertEquals(listOf("1 block tofu", "2 cups rice"), r.ingredients)
        val rows = webIngredients(r)
        assertEquals("the site's own numbers, for all four servings", 1680.0, rows.first().kcal, 1e-9); assertEquals(420.0, Recipe(r.saved, rows).perServing.kcal, 1e-9)
        assertNull(webRecipe("<html><script type='application/ld+json'>{broken</script></html>", "x")); assertNull(webRecipe("<html>no recipe</html>", "x"))
    }

    @Test fun `suggestions never go over the calories, and put protein first`() {
        fun f(name: String, kcal: Double, p: Double, c: Double) = FoodItem(name = name, source = FoodSource.LOCAL, kcal = kcal, protein = p, carbs = c, fat = 5.0).let { it to Macros(kcal, p, c, 5.0) }
        val l = fitting(Macros(500.0, 40.0, 50.0, 20.0), listOf(f("Cake", 480.0, 4.0, 70.0), f("Chicken", 300.0, 45.0, 0.0), f("Feast", 900.0, 60.0, 50.0), f("Water", 0.0, 0.0, 0.0)))
        assertEquals(listOf("Chicken", "Cake"), l.map { it.first.name }); assertTrue(fitting(Macros(20.0), listOf(f("Chicken", 300.0, 45.0, 0.0))).isEmpty())
    }

    // ---- Training ----

    @Test fun `exercises work the muscles their names say`() {
        fun primary(n: String, c: String = "") = musclesOf(n, c).primary
        assertEquals(setOf(Muscle.CHEST), primary("Flat Barbell Bench Press")); assertEquals(setOf(Muscle.TRICEPS), primary("Close Grip Barbell Bench Press")); assertEquals(setOf(Muscle.REAR_DELTS), primary("Rear Delt Machine Fly"))
        assertEquals(setOf(Muscle.HAMSTRINGS), primary("Seated Leg Curl")); assertEquals(setOf(Muscle.BICEPS), primary("Barbell Curl")); assertEquals(setOf(Muscle.QUADS), primary("Leg Press")); assertEquals(setOf(Muscle.HAMSTRINGS, Muscle.GLUTES), primary("Romanian Deadlift"))
        assertEquals(setOf(Muscle.LATS), primary("Lat Pulldown")); assertTrue(Muscle.TRICEPS in musclesOf("Overhead Press", "").secondary); assertEquals("the category helps out", setOf(Muscle.ABS), primary("Dragon Thing", "Abs")); assertTrue(primary("Something Else").isEmpty())
        // A name can mislead ("flat barbell" has "t bar" in it), so each built-in exercise has to train something its category is about
        val about = mapOf("Chest" to setOf(Muscle.CHEST), "Back" to setOf(Muscle.UPPER_BACK, Muscle.LATS, Muscle.LOWER_BACK, Muscle.TRAPS), "Legs" to setOf(Muscle.QUADS, Muscle.HAMSTRINGS, Muscle.GLUTES, Muscle.CALVES),
            "Shoulders" to setOf(Muscle.FRONT_DELTS, Muscle.SIDE_DELTS, Muscle.REAR_DELTS), "Biceps" to setOf(Muscle.BICEPS), "Triceps" to setOf(Muscle.TRICEPS), "Forearms" to setOf(Muscle.FOREARMS), "Abs" to setOf(Muscle.ABS))
        for (l in library(emptyList(), emptyList())) if (l.name != "Good Morning") assertTrue("${l.name}: ${primary(l.name, l.category)}", primary(l.name, l.category).any { it in about.getValue(l.category) })
        assertEquals(setOf(Muscle.LATS), primary("Straight-Arm Cable Pushdown")); assertEquals(setOf(Muscle.UPPER_BACK, Muscle.LATS), primary("T-Bar Row"))
    }

    @Test fun `a week is under, in or over the target, and the target itself is in`() {
        val r = VolumeRules(10, 20); assertEquals(listOf(VolumeState.NONE, VolumeState.UNDER, VolumeState.UNDER, VolumeState.IN, VolumeState.IN, VolumeState.OVER), listOf(0.0, 0.5, 9.9, 10.0, 20.0, 20.5).map { volumeState(it, r) })
        assertEquals(4, VolumeState.entries.map { it.label }.distinct().size); assertEquals("every muscle has a name from the book", 18, Muscle.entries.map { it.anatomy }.distinct().size)
    }

    @Test fun `a week that only pushes says so`() {
        fun day(vararg what: Pair<String, Int>) = what.flatMap { (name, n) -> List(n) { set("2026-12-28", name, 100.0, 8) } }
        fun words(l: List<SetEntry>) = balanceWords(balance(l, today.minusDays(6), today))
        assertEquals(mapOf(Work.PUSH to 6, Work.PULL to 4, Work.LEGS to 5, Work.CORE to 1), balance(day("Flat Barbell Bench Press" to 4, "Rope Push Down" to 2, "Barbell Row" to 4, "Barbell Squat" to 5, "Plank" to 1), today.minusDays(6), today))
        assertEquals("Evenly spread", words(day("Flat Barbell Bench Press" to 5, "Barbell Row" to 5, "Barbell Squat" to 5))); assertEquals("Leans toward pushing", words(day("Flat Barbell Bench Press" to 9, "Barbell Row" to 4, "Barbell Squat" to 5)))
        assertEquals("No direct leg work", words(day("Flat Barbell Bench Press" to 6, "Barbell Row" to 6))); assertNull("too little to say", words(day("Flat Barbell Bench Press" to 3)))
        assertTrue("every muscle is one kind of work", Muscle.entries.all { m -> Work.entries.count { m in it.muscles } == 1 })
    }

    @Test fun `weekly volume counts helpers by half and leaves warm-ups out`() {
        val l = listOf(set("2026-12-28", "Flat Barbell Bench Press", 95.0, 10, warm = true)) + List(3) { set("2026-12-28", "Flat Barbell Bench Press", 185.0, 8, 8.0) } + List(2) { set("2026-12-27", "Rope Push Down", 50.0, 12, 5.0) } + set("2026-12-28", "Barbell Curl", 60.0, 8).copy(done = false)
        val v = muscleVolume(l, today.minusDays(6), today)
        assertEquals(listOf(3.0, 3.5, 1.5, 0.0), listOf(Muscle.CHEST, Muscle.TRICEPS, Muscle.FRONT_DELTS, Muscle.BICEPS).map { v.getValue(it) })
        assertEquals("easy sets can be left out", 1.5, muscleVolume(l, today.minusDays(6), today, VolumeRules(hardOnly = true)).getValue(Muscle.TRICEPS), 1e-9)
        assertTrue(Muscle.QUADS in neglected(l, today)); assertTrue(neglected(emptyList(), today).isEmpty())
    }

    @Test fun `the next step is more reps, then more weight`() {
        fun last(vararg reps: Int, rpe: Double? = null) = reps.map { set("2026-12-20", "Row", 100.0, it, rpe) }
        assertEquals(105.0 to 8, nextTarget(last(12, 12, 12), 8, 12, 5.0)!!.let { it.weight to it.reps }); assertEquals(100.0 to 11, nextTarget(last(12, 11, 10), 8, 12, 5.0)!!.let { it.weight to it.reps })
        assertEquals("all out at the top is no reason to add", 100.0, nextTarget(last(12, 12, rpe = 10.0), 8, 12, 5.0)!!.weight, 0.0); assertEquals("a step back after failing", 95.0, nextTarget(last(6, 5, rpe = 10.0), 8, 12, 5.0)!!.weight, 0.0)
        assertNull(nextTarget(listOf(set("2026-12-20", "Row", 50.0, 10, warm = true)), 8, 12, 5.0)); assertEquals(5 to 8, usualRange(last(6, 7, 8))); assertEquals("RPE 8" to "2 RIR", effortText(8.0, false) to effortText(8.0, true))
    }

    @Test fun `plates make the exact weight when they can`() {
        assertEquals(Loaded(listOf(45.0, 45.0), 225.0, 0.0), loadBar(225.0, poundPlates)); assertEquals(Loaded(listOf(45.0, 10.0, 5.0, 2.5), 170.0, 0.0), loadBar(170.0, poundPlates)); assertEquals(Loaded(emptyList(), 45.0, 0.0), loadBar(30.0, poundPlates))
        assertEquals("two 15s beat a 25 that leaves a gap", listOf(15.0, 15.0), loadBar(80.0, PlateSet(20.0, mapOf(25.0 to 2, 15.0 to 4))).plates)
        loadBar(228.0, poundPlates).let { assertEquals(225.0, it.total, 1e-9); assertEquals(3.0, it.missing, 1e-9) }; assertEquals(100.0, loadBar(100.0, kiloPlates).total, 1e-9)
        assertEquals(poundPlates.bar to poundPlates.counts.toMap(), readPlates(writePlates(poundPlates), kiloPlates).let { it.bar to it.counts.toMap() }); assertEquals(kiloPlates, readPlates("junk", kiloPlates))
    }

    @Test fun `a deload takes more than one sign`() {
        fun week(ago: Int, weight: Double, rpe: Double?) = (0..2).flatMap { d -> listOf("Barbell Squat", "Flat Barbell Bench Press", "Barbell Row").flatMap { n -> List(2) { set("${today.minusDays(7L * ago + d * 2)}", n, weight, 5, rpe) } } }
        assertTrue(deloadAdvice(week(0, 200.0, 7.0) + week(1, 200.0, 7.0) + week(2, 195.0, 7.0) + week(3, 190.0, 7.0), today).signs.isEmpty())
        val tired = deloadAdvice(week(0, 180.0, 9.5) + week(1, 185.0, 9.0) + week(2, 200.0, 8.0) + week(3, 200.0, 8.0), today, List(7) { 340 }, 480, listOf(4, 5, 4), 64.0 to 56.0)
        assertTrue(tired.signs.toString(), tired.worthIt && tired.signs.size >= 4); assertFalse(deloadAdvice(emptyList(), today, List(7) { 300 }).worthIt)
    }

    @Test fun `streaks count weeks, and a program knows what was missed`() {
        val l = listOf("2026-12-07", "2026-12-09", "2026-12-14", "2026-12-16", "2026-12-21", "2026-12-23", "2026-12-28").map { set(it, "Barbell Squat", 100.0, 5) }
        val c = consistency(l, 2, today, mapOf("2026-12-23" to 60, "2026-10-01" to 90))
        assertEquals(listOf(1, 3, 3, 60), listOf(c.thisWeek, c.current, c.longest, c.minutes))
        val days = programDays(listOf(RoutineDay(1, 9, "A"), RoutineDay(2, 9, "B")), listOf(4, 1), 4, 4)
        assertEquals(listOf(1L, 2L, 1L, 2L), days.take(4).map { it.routineDayId }); assertEquals(listOf(1 to 1, 1 to 4), days.take(2).map { it.week to it.weekday }); assertTrue(days.filter { it.week == 4 }.all { it.phase == DELOAD } && days.none { it.week < 4 && it.phase == DELOAD })
        val p = Program(id = 5, name = "P", start = "2026-12-14", weeks = 4, active = true)
        assertEquals("trained on a day counts, whatever it was", listOf("2026-12-17", "2026-12-24"), missedDays(p, days.map { it.copy(programId = 5) }, l.map { it.date }.toSet(), today).map { "$it" }); assertTrue(missedDays(p.copy(active = false), days, emptySet(), today).isEmpty())
        val deload = setsForPhase(List(3) { set("x", "Row", 100.0, 8) } + set("x", "Curl", 20.0, 10), DELOAD)
        assertEquals(listOf(90.0, 90.0, 20.0), deload.map { it.weight })
    }

    @Test fun `every record is listed, heaviest first`() {
        val l = listOf(set("2026-01-01", "Row", 100.0, 5, id = 1), set("2026-01-08", "Row", 110.0, 5, id = 2), set("2026-01-15", "Row", 120.0, 5, id = 3), set("2026-01-01", "Curl", 40.0, 8, id = 4), set("2026-01-08", "Curl", 45.0, 8, id = 5), set("2026-01-22", "Row", 300.0, 5, warm = true, id = 6))
        assertEquals(listOf(3L, 2L, 5L), recordHistory(l).map { it.id }); assertEquals(listOf(3L, 5L), standingRecords(recordHistory(l)).map { it.id })
    }

    @Test fun `cardio from two places is there once`() {
        assertEquals(listOf(CardioKind.TREADMILL, CardioKind.RUN, CardioKind.INDOOR, CardioKind.CYCLE, CardioKind.SWIM, CardioKind.OTHER), listOf("Treadmill run", "Morning Run", "Stationary bike", "Bike ride", "Open water swim", "Boxing").map { CardioKind.of(it) })
        assertEquals("5:00 /km", paceText(CardioKind.RUN, 5000.0, 25, false)); assertEquals("30 km/h", paceText(CardioKind.CYCLE, 15000.0, 30, false)); assertEquals("2:00 /100 m", paceText(CardioKind.SWIM, 1000.0, 20, true)); assertNull(paceText(CardioKind.RUN, 0.0, 25, false))
        val mine = listOf(PastActivity(id = 1, date = "2026-12-27", name = "Running", minutes = 30))
        val synced = listOf(Activity("Run", today.minusDays(1).atTime(8, 0), 31, "Google Health"), Activity("Walk", today.minusDays(1).atTime(18, 0), 40, "Google Health", 3000.0), Activity("Strength training", today.atTime(9, 0), 60))
        assertEquals(listOf("Walk", "Running"), allCardio(mine, synced).map { it.name })
    }

    // ---- Trends ----

    @Test fun `the weight outlook ignores single days`() {
        val down = (0..41).map { Point(today.minusDays(41L - it), 180 - it / 7.0 + if (it % 5 == 0) 1.5 else -0.3) }
        val o = weightOutlook(down, 170.0, today)!!
        assertEquals(-1.0, o.perWeek, 0.15); assertNull(o.plateau); assertTrue("${o.goalDate}", o.goalDate!! > today.plusWeeks(2) && o.goalDate!! < today.plusWeeks(8)); assertNull("the other way there's no date", weightOutlook(down, 200.0, today)!!.goalDate)
        val flat = (0..41).map { Point(today.minusDays(41L - it), 175 + if (it % 2 == 0) 0.4 else -0.4) }
        assertTrue(weightOutlook(flat, 170.0, today)!!.plateau!! >= 21); assertNull(weightOutlook(flat.takeLast(4), 170.0, today))
        assertEquals(160.0, weightAtFat(180.0, 20.0, 10.0)!!, 1e-9); assertNull(weightAtFat(180.0, 0.0, 10.0))
    }

    @Test fun `a baseline takes two weeks before it compares`() {
        val l = (0..29).map { Point(today.minusDays(29L - it), if (it < 23) 50.0 + it % 3 else 40.0) }
        val b = baseline(l, today)!!
        assertEquals(40.0, b.week, 1e-9); assertEquals(51.0, b.usual!!, 0.1); assertTrue(b.off!! < -3); assertNull(baseline(l.takeLast(10), today)!!.usual); assertNull(baseline(emptyList(), today))
    }

    @Test fun `caffeine halves and fasts are measured`() {
        val t = 1_800_000_000_000L; val h = 3_600_000L
        assertEquals(150.0, caffeineLeft(listOf(Tracked(kind = "caffeine", date = "", at = t - 5 * h, value = 200.0), Tracked(kind = "caffeine", date = "", at = t - 10 * h, value = 200.0), Tracked(kind = "caffeine", date = "", at = t + h, value = 99.0)), t, 5.0), 1e-6)
        val w = fastWeek(listOf(Fast(1, t - 20 * h, t - 4 * h, 960), Fast(2, t - 50 * h, t - 38 * h, 960), Fast(3, t - 400 * h, t - 380 * h, 960), Fast(4, t - h, null, 960)), t)
        assertEquals(FastWeek(2, 1, 840, 960), w)
    }

    @Test fun `reports leave empty days empty and compare spans`() {
        val m = ReportMetric("x", "X", "g", { androidx.compose.ui.graphics.Color.Red }, days = mapOf(today to 10.0, today.minusDays(2) to 20.0)); val n = ReportMetric("w", "Workouts", "", { androidx.compose.ui.graphics.Color.Red }, true, mapOf(today to 1.0, today.minusDays(1) to 1.0))
        assertEquals(Span(15.0, 2, 10.0, 20.0), over(m, today.minusDays(6), today)); assertEquals(2.0, over(n, today.minusDays(6), today)!!.value, 0.0); assertNull(over(m, today.minusDays(20), today.minusDays(10)))
        assertEquals("Date,\"X (g)\",\"Workouts\"\n2026-12-26,20.0,\n2026-12-27,,1.0\n2026-12-28,10.0,1.0\n", reportCsv(listOf(m, n), today.minusDays(4), today))
        val facts = yearFacts(2026, listOf(set("2026-03-01", "Row", 100.0, 5, id = 1), set("2026-03-05", "Row", 110.0, 5, id = 2), set("2025-03-05", "Row", 90.0, 5, id = 3)), emptyList(), emptyList(), Targets(170.0, 4, 6500, 480, 1700, 150, 150, 60, 5.0, 90), listOf(DailyMetric("2026-05-05", "steps", 9000.0)), emptyList(), today).toMap()
        assertEquals("2", facts.getValue("Training").toMap()["Workouts"]); assertEquals("1 days", facts.getValue("Steps & Sleep").toMap()["Step goal reached"]); assertNull(facts["Food"])
    }

    // ---- Reminders, links, cards, sync ----

    @Test fun `each reminder is due once`() {
        val zone = ZoneId.of("America/Toronto"); fun at(h: Int, m: Int) = today.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
        val med = Med(4, "Iron", times = "480;1200"); val plans = mapOf(Reminder.WATER to listOf(600), Reminder.MEDS to emptyList(), Reminder.FASTING to emptyList())
        val l = duesBetween(at(7, 59), at(12, 30), plans, listOf(med, med.copy(id = 5, active = false)), Fast(1, at(0, 0), null, 720), zone)
        assertEquals(listOf(Reminder.MEDS to 480, Reminder.WATER to 600, Reminder.FASTING to 0), l.map { it.kind to it.minute }); assertEquals(4L, l.first().med!!.id)
        assertTrue("the same moment isn't due again", duesBetween(at(10, 0), at(10, 5), plans, listOf(med), null, zone).isEmpty()); assertEquals(1, duesBetween(at(9, 59), at(10, 0), plans, emptyList(), null, zone).size)
        assertEquals("over midnight", 480, duesBetween(at(23, 0), at(23, 0) + 12 * 3_600_000, plans, listOf(med), null, zone).first().minute)
    }

    @Test fun `only sensible links are read`() {
        assertEquals("water" to 250.0, readQuick("fitdash://water/250")); assertEquals("recipe" to 12.0, readQuick("fitdash://recipe/12/"))
        for (bad in listOf("fitdash://water/99999", "fitdash://water/-5", "https://water/250", "fitdash://delete/1", "fitdash://water/1;DROP", null, "fitdash://food/0")) assertNull("$bad", readQuick(bad))
    }

    @Test fun `the dashboard keeps its cards and presets`() {
        assertEquals(DashCard.usual, readCards(null)); assertEquals(listOf(DashCard.WATER, DashCard.STRENGTH), readCards("11,5,0,5,77,x")); assertEquals(DashCard.usual, readCards(""))
        assertEquals("ids are what the widgets use", listOf(0, 1, 2, 3, 4), DashCard.usual.map { it.id }); assertTrue(DashPreset.entries.all { p -> p.cards.isNotEmpty() && p.cards.distinct() == p.cards })
    }

    @Test fun `settings are found by what you want to do`() {
        assertEquals(SettingsPage.GOALS, findSettings("change protein goal").first()); assertTrue(SettingsPage.REMINDERS in findSettings("enable remind")); assertTrue(SettingsPage.UNITS in findSettings("change units")); assertTrue(SettingsPage.HEALTH in findSettings("connect health connect")); assertTrue(SettingsPage.GOALS in findSettings("calorie calculation"))
        assertTrue(findSettings("zebra").isEmpty() && findSettings(" ").isEmpty()); assertTrue(Place.CARDIO in findPlaces("running")); assertEquals("every page can be found", SettingsPage.entries.toSet() - SettingsPage.MAIN - SettingsPage.SHORTCUTS, settingWords.keys)
    }

    @Test fun `every day of every source becomes one row`() {
        val d = SourceData(steps = mapOf(today to 9000), sleep = mapOf(today to SleepNight(420, 1380, 390, 60, 90, 270, 30)), recovery = mapOf(today to Recovery(hrv = 44, vo2 = 41.5)))
        val rows = dailyRows(d, 5) { k, _ -> if (k == HealthKind.HEART) "Google Health" else "Health Connect" }
        assertEquals(rows.size, rows.map { it.date to it.kind }.distinct().size); assertEquals(41.5 to "Google Health", rows.first { it.kind == TrackKind.VO2 }.let { it.value to it.source }); assertEquals(8 + 2, rows.size)
        val run = Activity("Run", today.atTime(8, 0), 30, "Google Health", 5000.0, 300.0, null, 150)
        assertEquals(d.copy(activities = listOf(run)), unpackSource(packSource(d.copy(activities = listOf(run)))))
        val both = mergeSources(mapOf("a" to SourceData(activities = listOf(run)), "b" to SourceData(activities = listOf(run.copy(name = "Running", start = today.atTime(8, 4)), run.copy(start = today.atTime(18, 0)))))) { listOf("a", "b") }
        assertEquals(listOf(8, 18), both.activities.map { it.start.hour })
        val google = googleActivities(listOf("""{"dataPoints":[{"exercise":{"interval":{"startTime":"2026-12-28T12:00:00Z","endTime":"2026-12-28T12:30:00Z"},"exerciseType":"RUNNING","displayName":"Running","metricsSummary":{"distanceMillimeters":"5000000","caloriesKcal":310.5,"averageHeartRateBeatsPerMinute":"151"}}},{"exercise":{"displayName":"Broken"}}]}"""), ZoneId.of("UTC"))
        assertEquals(listOf(Activity("Running", today.atTime(12, 0), 30, "Google Health", 5000.0, 310.5, null, 151)), google)
    }

    @Test fun `the coach gets what's tracked, and no medication`() {
        val daily = (0L..5L).map { DailyMetric("${today.minusDays(it)}", TrackKind.MOOD, 4.0) } + DailyMetric("$today", CheckIn.STRESS.key, 5.0)
        val text = trackedText(listOf(set("$today", "Barbell Squat", 200.0, 5)), daily, listOf(Tracked(kind = "water", date = "$today", at = 0, value = 1500.0)), 2000.0, emptyList(), emptyList(), readGoals(null), VolumeRules(), Targets(170.0, 4, 6500, 480, 1700, 150, 150, 60, 5.0, 90), today)
        for (s in listOf("Mood over the last 7 days: 4 of 5 (6 days)", "stress 5 of 5", "Water: 1,500 ml", "Quads 1")) assertTrue("$s in\n$text", s in text); assertFalse("caffeine isn't tracked", "Caffeine" in text)
        assertEquals("", trackedText(emptyList(), emptyList(), emptyList(), 2000.0, emptyList(), emptyList(), readGoals(null), VolumeRules(), Targets(170.0, 4, 6500, 480, 1700, 150, 150, 60, 5.0, 90), today))
    }
}
