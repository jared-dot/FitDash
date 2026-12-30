package com.example.fitdash

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules that came with 1.1.1: recipes from anywhere, sharing a food, the alarm, what the coach may suggest, and the backup in Google Drive. */
class V111Test {
    // ---- Food ----

    @Test fun `a label gives its small print too, and nothing impossible`() {
        val l = readLabel(listOf("Nutrition Facts", "Serving Size 1 cup (240 g)", "Calories 210", "Total Fat 8 g 10%", "Saturated Fat 3 g 15%", "Trans Fat 0 g", "Cholesterol 20 mg 7%", "Sodium 480 mg 21%", "Total Carbohydrate 27 g 10%", "Dietary Fiber 4 g 14%",
            "Total Sugars 12 g", "Includes 5 g Added Sugars 10%", "Protein 9 g", "Vitamin D 2 mcg 10%", "Calcium 260 mg 20%", "Iron 1 mg 6%", "Potassium 350 mg 8%"))
        assertEquals(listOf(210.0, 8.0, 27.0, 9.0), listOf(l.kcal, l.fat, l.carbs, l.protein))
        val want = mapOf(Nutrient.SATURATED to 3.0, Nutrient.TRANS to 0.0, Nutrient.CHOLESTEROL to 20.0, Nutrient.SODIUM to 480.0, Nutrient.FIBER to 4.0, Nutrient.SUGAR to 12.0, Nutrient.ADDED to 5.0, Nutrient.VITAMIN_D to 2.0, Nutrient.CALCIUM to 260.0, Nutrient.IRON to 1.0, Nutrient.POTASSIUM to 350.0)
        want.forEach { (n, x) -> assertEquals("$n in ${l.more}", x, l.more[n] ?: -1.0, 1e-9) }
        // More saturated fat than fat is a misread
        assertNull(readLabel(listOf("Serving Size 30 g", "Calories 150", "Total Fat 8 g", "Saturated Fat 35 g", "Carbohydrate 17 g", "Protein 2 g")).more[Nutrient.SATURATED])
        // Saved for 100 g like everything else
        assertEquals(200.0, readNutrition(l.food(blankFood("Soup")).nutrients).getValue(Nutrient.SODIUM), 0.01)
    }

    @Test fun `what an AI says about nutrients is marked as an estimate in the totals`() {
        fun e(source: FoodSource, sodium: Double, note: String = "") = FoodLogEntry(date = "2026-12-29", meal = Meal.Lunch, name = "Food", source = source, amount = 1.0, unit = FoodUnit.SERVING, amountText = "1", kcal = 100.0, protein = 1.0, carbs = 1.0, fat = 1.0, at = 0, note = note, nutrients = mapOf(Nutrient.SODIUM to sodium).json())
        val t = nutrientTotals(listOf(e(FoodSource.OFF, 300.0), e(FoodSource.PASTE, 100.0))).getValue(Nutrient.SODIUM)
        assertEquals(400.0, t.value, 1e-9); assertEquals(100.0, t.guessed, 1e-9); assertTrue(t.about)
        assertFalse(nutrientTotals(listOf(e(FoodSource.OFF, 300.0), e(FoodSource.LOCAL, 100.0))).getValue(Nutrient.SODIUM).about)
        assertTrue("a recipe with estimated ingredients counts as one", nutrientTotals(listOf(e(FoodSource.RECIPE, 300.0, PARTLY_AI))).getValue(Nutrient.SODIUM).about)
        assertEquals(mapOf(Nutrient.FIBER to 3.0), saidNutrients(JSONObject("""{"fiber": 3, "sodium": -1, "iron": "x", "calcium": 9e9}"""), 100.0))
    }

    @Test fun `a meal of several foods goes into the diary as separate foods on one plate`() {
        fun part(name: String, grams: Double?) = RecipeIngredient(recipeId = 1, position = 0, name = name, amountText = if (grams == null) "2 pcs" else "$grams g", grams = grams, kcal = 100.0, protein = 10.0, carbs = 5.0, fat = 2.0, guessed = name == "Egg")
        val r = Recipe(SavedRecipe(id = 1, name = "Breakfast", kind = DishKind.MEAL), listOf(part("Oats", 80.0), part("Egg", null)))
        val l = mealFoods(r, emptyList(), "2026-12-29", Meal.Breakfast, 5)
        assertEquals(listOf("Oats", "Egg"), l.map { it.name }); assertEquals(200.0, l.sumOf { it.kcal }, 1e-9); assertNotNull(l[0].scan); assertEquals(l[0].scan, l[1].scan)
        assertEquals("an estimate stays one", listOf(false, true), l.map { it.guessed }); assertEquals(listOf(FoodUnit.GRAM, FoodUnit.SERVING), l.map { it.unit })
        assertNull("a single food is no plate", mealFoods(r.copy(ingredients = r.ingredients.take(1)), emptyList(), "2026-12-29", Meal.Breakfast, 5).single().scan)
    }

    private val page = """
        9:41
        Chicken Rice Bowl
        Prep time: 15 min  Cook: 1 hr 5 mins
        Serves 4
        Ingredients
        • 2 cups rice
        • 500 g chicken thighs,
        boneless
        • 1 tbsp soy sauce
        • Salt
        Instructions
        1. Cook the rice.
        2. Fry the chicken until
        golden.
        Nutrition
        420 kcal
    """.trimIndent()

    @Test fun `a recipe is found in the words of a picture or a page`() {
        val r = recipeFromText(page)!!
        assertEquals(listOf("Chicken Rice Bowl", 4.0, 15, 65), r.saved.run { listOf(name, servings, prep, cook) })
        assertEquals(listOf("2 cups" to "Rice", "500 g" to "Chicken thighs, boneless", "1 tbsp" to "Soy sauce", "" to "Salt"), r.ingredients.map { it.amountText to it.name })
        assertEquals("Cook the rice.\nFry the chicken until golden.", r.saved.steps); assertTrue("it makes up no numbers", r.ingredients.all { it.blank })
        assertNull(recipeFromText("Good morning\nThis page is about cars.\nThey have four wheels."))
        assertEquals("without a heading, amounts in a row will do", 3, recipeFromText("Quick Oats\n50 g oats\n200 ml milk\n1 banana\nMethod\nMix it.")!!.ingredients.size)
    }

    @Test fun `an AI's recipe is read with care`() {
        val r = readRecipe("""Sure! {"name": "Bowl", "servings": 0, "prepMinutes": 10, "ingredients": [{"name": "Rice", "amount": "2 cups", "grams": 370, "calories": 480, "protein": 9, "carbs": 105, "fat": 1, "nutrients": {"fiber": 2, "sodium": -1}}, {"name": "Oil", "grams": 10, "calories": 900, "fat": 10}], "steps": ["1. Cook.", "Eat."]}""", "https://x.y")
        assertEquals(1.0, r.saved.servings, 0.0); assertEquals("Cook.\nEat.", r.saved.steps); assertEquals("https://x.y", r.saved.link)
        assertEquals(480.0, r.ingredients[0].kcal, 0.0); assertEquals(mapOf(Nutrient.FIBER to 2.0), readNutrition(r.ingredients[0].nutrients)); assertTrue(r.ingredients.all { it.guessed })
        assertEquals("ten grams can't have 900 kcal", 0.0, r.ingredients[1].kcal, 0.0)
        assertTrue(assertThrows(SourceTrouble::class.java) { readRecipe("""{"ingredients": [], "problem": "It's a photo of a cat"}""") }.message!!.contains("cat"))
        val asked = listOf(writtenPart("2 cups rice"), writtenPart("Salt"))
        val done = filledIn(asked, """{"ingredients": [{"name": "x", "grams": 370, "calories": 480}, {"name": "y", "grams": 2, "calories": 0}]}""")
        assertEquals("the words stay yours", listOf("Rice", "Salt"), done.map { it.name }); assertEquals(480.0, done[0].kcal, 0.0); assertFalse(done[1].blank)
        assertThrows(SourceTrouble::class.java) { filledIn(asked, """{"ingredients": [{"name": "x", "grams": 1}]}""") }
    }

    @Test fun `the recipe browser opens addresses and searches for the rest`() {
        assertEquals("https://example.com/rice", webAddress("http://example.com/rice")); assertEquals("https://example.com", webAddress(" example.com "))
        assertEquals("https://duckduckgo.com/?q=chicken+adobo+recipe", webAddress("chicken adobo")); assertEquals("https://duckduckgo.com/?q=best+Recipe", webAddress("best Recipe")); assertNull(webAddress("  "))
    }

    // ---- Open Food Facts ----

    private val oats = FoodItem(id = 1, name = "Oats", brand = "Mill", barcode = "4006381333931", source = FoodSource.LOCAL, kcal = 370.0, protein = 13.0, carbs = 60.0, fat = 7.0, servingGrams = 40.0, servingText = "1/2 cup", mine = true, checked = true, nutrients = mapOf(Nutrient.SODIUM to 5.0, Nutrient.VITAMIN_D to 10.0).json())

    @Test fun `only a food of your own, compared with its package, can be shared`() {
        assertNull(shareProblem(oats))
        assertTrue("barcode" in shareProblem(oats.copy(barcode = null))!!); assertTrue("mistake" in shareProblem(oats.copy(barcode = "4006381333932"))!!); assertNotNull(shareProblem(oats.copy(protein = null)))
        for (s in listOf(FoodSource.OFF, FoodSource.USDA, FoodSource.FATSECRET, FoodSource.RECIPE)) assertNotNull("$s", shareProblem(oats.copy(source = s)))
        val guess = oats.copy(source = FoodSource.GEMINI, checked = false, note = "a guess")
        assertTrue("comparing it with the package makes it your own", guess.verified().let { it.checked && it.source == FoodSource.LOCAL && it.note.isEmpty() })
        assertTrue(validBarcode("012345678905")); assertTrue(validBarcode("96385074")); assertFalse(validBarcode("12345")); assertFalse(validBarcode(null))
    }

    @Test fun `what's sent is what the label says for one serving`() {
        val f = shareFields(oats)
        assertEquals(listOf("4006381333931", "Oats", "Mill", "serving", "1/2 cup (40 g)"), listOf("code", "product_name", "brands", "nutrition_data_per", "serving_size").map { f[it] })
        assertEquals(listOf("148", "kcal", "5.2", "24", "2.8", "2", "mg", "4", "µg"), listOf("energy-kcal", "energy-kcal_unit", "proteins", "carbohydrates", "fat", "sodium", "sodium_unit", "vitamin-d", "vitamin-d_unit").map { f["nutriment_$it"] })
        assertEquals("100g", shareFields(oats.copy(servingGrams = null, servingText = ""))["nutrition_data_per"]); assertTrue("no password in it", f.keys.none { "password" in it || "user" in it })
    }

    // ---- The alarm ----

    private val zone = ZoneId.of("America/Toronto")
    private fun at(text: String) = LocalDateTime.parse(text).millis(zone)

    @Test fun `an alarm rings on its days, or once`() {
        val a = WakeAlarm(id = 1, minute = 7 * 60, days = 0b0011111)
        // The 29th is a Tuesday
        assertEquals(LocalDateTime.parse("2026-12-29T07:00"), a.nextTime(LocalDateTime.parse("2026-12-29T06:59"))); assertEquals(LocalDateTime.parse("2026-12-30T07:00"), a.nextTime(LocalDateTime.parse("2026-12-29T07:00")))
        assertEquals("not on the weekend", LocalDateTime.parse("2027-01-04T07:00"), a.nextTime(LocalDateTime.parse("2027-01-01T08:00")))
        assertEquals("Weekdays", a.daysText); assertEquals("Mon, Wed", a.copy(days = 0b101).daysText); assertNull(a.copy(active = false).ringsAt(at("2026-12-29T06:00"), zone))
        val once = a.copy(days = 0, nextAt = at("2026-12-29T07:00"))
        assertEquals(at("2026-12-29T07:00"), once.ringsAt(at("2026-12-29T06:00"), zone)); assertNull("used up", once.ringsAt(at("2026-12-29T07:01"), zone))
        assertEquals("in ${hm(60)}", ringsIn(3_600_000, 0)); assertEquals("in 1 min", ringsIn(30_000, 0)); assertEquals("in 2 days 3h", ringsIn(51 * 3_600_000L, 0))
    }

    @Test fun `snoozes run out, and asking whether you're up rings again without an answer`() {
        val a = WakeAlarm(id = 1, minute = 420, snoozes = 2); val t = at("2026-12-29T07:00")
        val ringing = WakeNow(1, WakePhase.RINGING, t)
        assertEquals(listOf(2, 1, 0), (0..2).map { ringing.copy(snoozed = it).snoozesLeft(a) })
        val asleep = ringing.copy(phase = WakePhase.SNOOZED, at = t + 300_000, snoozed = 1)
        assertEquals("not yet", asleep, asleep.due(t + 299_000)); assertEquals(WakePhase.RINGING to 1, asleep.due(t + 300_000)!!.let { it.phase to it.snoozed })
        val waiting = ringing.copy(phase = WakePhase.WAITING, at = t + 600_000); val asking = waiting.due(t + 600_000)!!
        assertEquals(WakePhase.ASKING, asking.phase); assertEquals(t + 600_000 + STILL_UP_MS, asking.at); assertEquals(WakePhase.RINGING, asking.due(asking.at)!!.phase)
        assertNull("over after an hour, such as with the phone off", ringing.due(t + RINGS_FOR_MS + 1)); assertNull(asleep.due(t + 3 * RINGS_FOR_MS))
        assertEquals(asleep, WakeNow.read(asleep.text())); assertNull(WakeNow.read("x|y")); assertNull(WakeNow.read(null))
    }

    @Test fun `the tasks can be solved and get harder`() {
        val r = Random(7)
        repeat(300) { i ->
            val s = wakeSum(i % 3 + 1, r); assertTrue(s.text, s.answer >= 0)
            val n = Regex("\\d+").findAll(s.text).map { it.value.toInt() }.toList()
            assertEquals(s.text, when (i % 3) { 0 -> n[0] + n[1]; 1 -> n[0] * n[1] + n[2]; else -> n[0] * n[1] - n[2] * n[3] }, s.answer)
            val (side, lit) = wakeTiles(i % 3 + 1, r); assertEquals(i % 3 + 4, lit.size); assertTrue(lit.all { it in 0 until side * side })
        }
        assertTrue(typedRight(" water first  then everything else", "Water first, then everything else.")); assertFalse(typedRight("water first", "Water first, then everything else."))
        val shakes = ShakeCounter(); assertFalse("lying still", shakes.force(0f, 0f, 9.8f, 0)); assertTrue(shakes.force(20f, 10f, 9.8f, 1000)); assertFalse("the same shake", shakes.force(25f, 0f, 0f, 1100)); assertTrue(shakes.force(25f, 0f, 0f, 1300)); assertEquals(2, shakes.count)
        assertTrue(wakeVolume(0, 45, false) < 0.1f); assertEquals(1f, wakeVolume(45_000, 45, false), 0.001f); assertEquals("quieter while you work on it", 0.15f, wakeVolume(60_000, 45, true), 0.001f); assertEquals(1f, wakeVolume(0, 0, false), 0f)
    }

    @Test fun `the bedtime screen counts down and says what's still possible`() {
        assertEquals("Bedtime in 30 min" to "Lights out at ${clock(1380)} gives you ${hm(480)} before ${clock(420)}.", windDownWords(1380, 420, 1350))
        assertEquals("Time for bed", windDownWords(1380, null, 1380).first); assertTrue("past bedtime" in windDownWords(1380, 420, 30).first); assertTrue("Asleep now" in windDownWords(1380, 420, 30).second)
    }

    // ---- What the coach may suggest ----

    private val t = Targets(170.0, 4, 6500, 480, 2000, 150, 200, 67, 5.0, 90, bedTarget = 1380)

    @Test fun `the coach can only suggest sensible changes, and never calories of its own`() {
        val l = readChanges(JSONArray("""[{"setting": "protein_g", "to": 165, "why": "Two weeks | short"}, {"setting": "kcal", "to": 1200, "why": "x"}, {"setting": "bedtime", "to": "22:30", "why": "short nights"}, {"setting": "steps", "to": 99999}, {"setting": "carbs_g", "to": 210}, {"setting": "fat_g", "to": 70}]"""))
        assertEquals(listOf(CoachGoal.PROTEIN, CoachGoal.BEDTIME, CoachGoal.CARBS), l.map { it.goal }); assertEquals(1350.0, l[1].to, 0.0)
        val i = Insight("", (listOf("+ fine") + l.map { it.line() }).joinToString("\n"), "2026-12-29", true)
        assertEquals(listOf(CoachGoal.PROTEIN, CoachGoal.BEDTIME, CoachGoal.CARBS), i.changes(t).map { it.goal }); assertEquals("Two weeks , short", i.changes(t)[0].why); assertEquals(listOf("fine"), i.good)
        assertTrue("taken over already, so there's nothing left to suggest", i.changes(t.copy(protein = 165)).none { it.goal == CoachGoal.PROTEIN }); assertTrue("far too much at once", i.changes(t.copy(protein = 80)).none { it.goal == CoachGoal.PROTEIN })
        assertTrue(CoachGoal.BEDTIME.sensible(10.0, 1430.0)); assertFalse(CoachGoal.BEDTIME.sensible(1380.0, 700.0)); assertTrue(readChanges(null).isEmpty())
    }

    @Test fun `the app's own calorie call becomes a goal in the middle of it`() {
        assertEquals(1800.0, CalorieCall(DECREASE, "~−150–250 kcal", "").goalChange(t)!!.to, 0.0); assertEquals(2150.0, CalorieCall(INCREASE, "~+100–200 kcal", "").goalChange(t)!!.to, 0.0)
        assertNull("eating the full goal isn't a new goal", CalorieCall(INCREASE, "~+300 kcal", "").goalChange(t)); assertNull(CalorieCall(HOLD, "", "").goalChange(t))
    }

    @Test fun `the prompt for a day never asks for changes`() {
        assertFalse("\"changes\"" in Coach.prompt(Mode.Today, "")); for (m in listOf(Mode.Week, Mode.Workout, Mode.Food)) assertTrue("$m", "\"changes\"" in Coach.prompt(m, ""))
    }

    // ---- Google Drive ----

    private fun info(updated: Long, sets: Int = 10, schema: Int = 14) = DataInfo(updated, schema, "Phone", sets, 0, 0, "2026-12-28")

    @Test fun `a snapshot comes back exactly, small, and nothing else is taken for one`() {
        val backup = JSONObject().put("app", "FitDash").put("tables", JSONObject().put("SetEntry", JSONArray(List(500) { JSONObject().put("exercise", "Bench Press").put("reps", it) }))).toString()
        val file = packSnapshot(info(7), backup, "1.1.1")
        assertTrue("compressed", file.size < backup.length / 5); assertEquals(listOf(0x1f, 0x8b), file.take(2).map { it.toInt() and 0xff })
        val back = openSnapshot(file); assertEquals(info(7), back.info); assertEquals(JSONObject(backup).toString(), JSONObject(back.backup).toString())
        assertThrows(SourceTrouble::class.java) { openSnapshot(file.copyOf(file.size / 2)) }; assertThrows(SourceTrouble::class.java) { openSnapshot("hello".toByteArray()) }
        assertEquals(dataMark("a"), dataMark("a")); assertNotEquals(dataMark("a"), dataMark("b"))
    }

    @Test fun `nothing newer is ever replaced without asking`() {
        val here = info(100); val empty = info(0, sets = 0)
        assertEquals("the first backup", DriveStep.UPLOAD, driveStep(here, null, null, true)); assertEquals(DriveStep.NOTHING, driveStep(empty, null, null, true))
        assertEquals("a new phone", DriveStep.OFFER_RESTORE, driveStep(empty, info(50), null, true))
        assertEquals("both have something", DriveStep.ASK, driveStep(here, info(50), null, true)); assertEquals("another phone wrote since", DriveStep.ASK, driveStep(here, info(90), 50, true)); assertEquals("even with nothing new here", DriveStep.ASK, driveStep(here, info(90), 50, false))
        assertEquals("its own backup", DriveStep.UPLOAD, driveStep(here, info(50), 50, true)); assertEquals(DriveStep.NOTHING, driveStep(here, info(50), 50, false))
        assertEquals("from a later version", DriveStep.UPDATE_FIRST, driveStep(here, info(50, schema = 15), 50, true)); assertEquals(DriveStep.UPDATE_FIRST, driveStep(empty, info(50, schema = 15), null, true))
        assertEquals(true, newerSide(info(0), info(100_000))); assertEquals(false, newerSide(info(100_000), info(0))); assertNull(newerSide(info(0), info(5)))
    }

    @Test fun `without a client ID the button stays off`() {
        val id = "123456789012-abcdefghij0123456789.apps.googleusercontent.com"
        assertNull(clientIdFrom(null, "")); assertNull(clientIdFrom("", null)); assertNull(clientIdFrom("not an id", "")); assertEquals(id, clientIdFrom(null, id)); assertEquals(id, clientIdFrom(" $id ", "")); assertEquals("a wrong one typed in falls back to the build's", id, clientIdFrom("typo", id))
        assertTrue("Local Import/Export" in NOT_SET_UP); assertEquals(listOf("just now", "2m ago", "3h ago", "5d ago"), listOf(20_000L, 130_000L, 3 * 3_600_000L, 5 * 86_400_000L).map { syncedAgo(0, it) })
    }

    // ---- Settings ----

    @Test fun `every settings page is on a page of the main list, and a search finds the new ones`() {
        for (p in SettingsPage.entries) { var x = p; var steps = 0; while (x != SettingsPage.MAIN) { x = x.parent; steps++; assertTrue("$p", steps <= 2) } }
        assertEquals("alarms are one page, right in the main list", SettingsPage.MAIN, SettingsPage.ALARM.parent); assertTrue(SettingsPage.ALARM in findSettings("alarm") && SettingsPage.ALARM in findSettings("vibration")); assertTrue(SettingsPage.BACKUP in findSettings("google drive")); assertTrue(SettingsPage.TAGS in findSettings("secondary")); assertTrue(SettingsPage.BACKUP in findSettings("csv"))
    }

    // ---- One choice for the chips and the body ----

    @Test fun `a chip and the body choose the same thing, and a second tap lets go`() {
        assertEquals("every muscle has a chip", categories.toSet(), Muscle.entries.map { it.group }.toSet())
        val lats = listOf(Muscle.LATS); val chest = listOf(Muscle.CHEST); val delts = listOf(Muscle.FRONT_DELTS, Muscle.SIDE_DELTS)
        assertEquals(Narrow("Back", lats), Narrow().tap(lats)); assertEquals(Narrow(), Narrow().tap(lats).tap(lats)); assertEquals("its chip lets go as well", Narrow(), Narrow().tap(lats).chip("Back"))
        assertEquals("from a whole group to one of its muscles", Narrow("Back", lats), Narrow("Back").tap(lats)); assertEquals("a group with one plate is that plate", Narrow("Chest"), Narrow().tap(chest)); assertEquals(Narrow(), Narrow("Chest").tap(chest))
        assertEquals(Narrow("Legs"), Narrow().tap(lats).chip("Legs")); assertEquals(Narrow(), Narrow("Legs").chip(null)); assertEquals(Narrow(), Narrow().chip(null))
        assertEquals(musclesIn("Back"), Narrow("Back").muscles); assertEquals(lats, Narrow("Back", lats).muscles); assertTrue(Narrow("Cardio").muscles.isEmpty())
        assertEquals(listOf("All Muscles", "Back", "Lats", "Front & Side Delts"), listOf(Narrow(), Narrow("Back"), Narrow("Back", lats), Narrow("Shoulders", delts)).map { it.label })
        val lifts = listOf(Lift("Lat Pulldown", "Back", false), Lift("Barbell Row", "Back", false), Lift("Barbell Curl", "Biceps", false), Lift("Flat Barbell Bench Press", "Chest", false), Lift("My Own Thing", "Back", false))
        val (main, helps) = Narrow("Back").of(lifts)
        assertTrue("the group's own are all there", main.map { it.name }.containsAll(listOf("Lat Pulldown", "Barbell Row", "My Own Thing"))); assertTrue(main.none { it in helps }); assertFalse(lifts[3] in main + helps)
        assertTrue(lifts[0] in Narrow("Back", lats).of(lifts).first); assertTrue("a pulldown helps the biceps", lifts[0] in Narrow("Biceps").of(lifts).second)
    }

    // ---- A name and its value on one line ----

    @Test fun `a long value never squeezes its name into single letters`() {
        assertEquals("both fit", 200 to 100, shareLine(80, 100, 300)); assertEquals("a long value gets three fifths", 120 to 180, shareLine(140, 900, 300)); assertEquals("a short name only takes what it needs", 60 to 240, shareLine(60, 900, 300))
        assertEquals("a long name gets what the value leaves", 250 to 50, shareLine(900, 50, 300))
        for (name in 0..400 step 25) for (value in 0..1200 step 75) shareLine(name, value, 300).let { (a, b) -> assertEquals(300, a + b); assertTrue("$name $value", a >= minOf(name, 120) && b >= minOf(value, 180)) }
    }

    @Test fun `the alarm of the wake time is the one that was picked, or the first`() {
        val all = listOf(WakeAlarm(id = 4, minute = 400), WakeAlarm(id = 2, minute = 500))
        assertEquals(2L, mainAlarm(all, null)?.id); assertEquals(4L, mainAlarm(all, 4)?.id); assertNull("it was deleted", mainAlarm(all, 9)); assertNull(mainAlarm(emptyList(), null))
    }
}
