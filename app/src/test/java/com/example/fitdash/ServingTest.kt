package com.example.fitdash

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Pieces, slices and scoops: what an AI says about them, what your note says, and that no unit ever changes the food itself. */
class ServingTest {
    private fun answer(units: String, grams: Int = 216, kcal: Int = 624, more: String = "", name: String = "Fried Crab and Cheese Wonton", category: String = "other") =
        """{"items":[{"name":"$name","category":"$category",$units"grams":$grams,${more}"calories":$kcal,"protein":24,"carbs":60,"fat":32,"confidence":"medium"}]}"""
    private val dozen = """"unitLabel":"pc","estimatedCount":12,"gramsPerUnit":18,"caloriesPerUnit":52,"proteinPerUnit":2,"carbsPerUnit":5,"fatPerUnit":2.7,"""
    private fun one(text: String) = readMeal(text).items.single()
    private fun log(x: MealItem) = mealEntries(listOf(x), FoodSource.OPENROUTER, "2026-12-24", Meal.Dinner, 5).single()
    private fun close(a: Double, b: Double, what: String = "") = assertEquals(what, a, b, 1e-6)
    /** What the sheet does when another unit is picked: as much food as before. */
    private fun FoodLogEntry.into(label: String): FoodLogEntry {
        val food = foodOf(this); val size = food.sizes.single { food.sizeLabel(it) == label }; val next = food.having(size)
        return edited(served!! / next.grams(1.0, size.unit)!!, size.unit, meal, waste, null, next)
    }

    @Test fun `an answer in pieces says how many there are and what one is`() {
        val x = one(answer(dozen + """"countToLog":12,"otherUnits":["plate = 216 g","half plate: 108"],"""))
        close(12.0, x.amount); assertEquals("pc", x.counted); assertEquals(FoodUnit.SERVING, x.unit); close(216.0, x.grams); close(624.0, x.macros.kcal)
        assertEquals(listOf("1 pc (~18 g)", "1 plate (~216 g)", "1 half plate (~108 g)", "100 g", "1 g"), sizesOf(x.servings).map { it.label })
        x.one!!.let { close(52.0, it.kcal); close(2.0, it.protein); close(5.0, it.carbs) }
        // This is what it's for: count what you ate and type that in
        val five = x.amounting(5.0)
        close(260.0, five.macros.kcal); close(90.0, five.grams); close(10.0, five.macros.protein); close(18.0, five.serving!!.grams)
        val e = log(five)
        assertEquals(listOf("5 pcs (90 g)", FoodUnit.SERVING, "pc"), listOf(e.amountText, e.unit, e.counted)); close(5.0, e.amount); close(90.0, e.grams!!); close(260.0, e.kcal)
    }

    @Test fun `slices, scoops, cups and wings are read too, however they're written`() {
        for ((said, label, count, each) in listOf(listOf("slice", "slice", 2.0, 107.0), listOf("Slices", "slice", 3.0, 71.3), listOf("scoop", "scoop", 1.0, 30.0), listOf("tbsp", "tbsp", 2.0, 15.0), listOf("1 cup", "cup", 1.5, 158.0),
            listOf("Pieces", "pc", 6.0, 20.0), listOf("wings", "wing", 6.0, 46.0), listOf("cookies", "cookie", 4.0, 12.0), listOf("small bowl", "small bowl", 1.0, 240.0), listOf("egg", "egg", 2.0, 50.0))) {
            val total = count as Double * each as Double
            val x = one(answer(""""unitLabel":"$said","estimatedCount":$count,"gramsPerUnit":$each,""", Math.round(total).toInt()))
            assertEquals("$said", label, x.counted); close(count, x.amount, "$said"); assertEquals("$said", each, x.serving!!.grams, each * 0.02); close(624.0, x.macros.kcal, "$said")
        }
        assertEquals(listOf("5 pcs", "1 pc", "0.5 pc", "2 tbsp", "2 slices", "2 sandwiches", "3 patties", "2 cups of rice", "2 small bowls", "2 glasses"),
            listOf(5.0 to "pc", 1.0 to "pc", 0.5 to "pc", 2.0 to "tbsp", 2.0 to "slice", 2.0 to "sandwich", 3.0 to "patty", 2.0 to "cup of rice", 2.0 to "small bowl", 2.0 to "glass").map { (n, u) -> "${fmt(n)} ${units(u, n)}" })
        assertEquals(listOf("patty", "berry", "glass", "sandwich", "pc", "pc", "taco"), listOf("patties", "berries", "glasses", "Sandwiches", "pcs.", "a piece", "1 Taco (~80 g)").map { unitName(it) })
    }

    @Test fun `without a unit that makes sense it stays in grams`() {
        for (units in listOf("", """"unitLabel":"","estimatedCount":0,"gramsPerUnit":0,""", """"unitLabel":"g","estimatedCount":216,"gramsPerUnit":1,""", """"unitLabel":"100 g","estimatedCount":2.16,"gramsPerUnit":100,""", """"unitLabel":null,"estimatedCount":null,"gramsPerUnit":null,""",
            """"unitLabel":"pc","estimatedCount":0,"gramsPerUnit":0,""", """"unitLabel":"pc","estimatedCount":"many","gramsPerUnit":"small",""")) {
            val x = one(answer(units)); val e = log(x)
            assertTrue(units, x.servings.isEmpty() && x.serving == null); assertEquals(units, listOf("216 g", 216.0, FoodUnit.GRAM, null, null), listOf(e.amountText, e.amount, e.unit, e.servings, e.counted)); close(624.0, e.kcal)
        }
        // Half of it is enough to work out the rest
        close(12.0, one(answer(""""unitLabel":"pc","gramsPerUnit":18,""")).amount); close(18.0, one(answer(""""unitLabel":"pc","estimatedCount":"12",""")).serving!!.grams)
        assertEquals(listOf("cup"), one(answer(""""unitLabel":"","otherUnits":[{"unitLabel":"cup","gramsPerUnit":140},"nonsense","ml = 1"],""")).servings.map { it.label })
    }

    @Test fun `one piece and the count are believed over a sum that's off`() {
        // The totals are for a single one
        one(answer(dozen, grams = 18, kcal = 52, more = """"inedible":2,""")).let { close(216.0, it.grams); close(624.0, it.macros.kcal); close(24.0, it.inedible!!); close(12.0, it.amount) }
        // Only the calories were left at one, or multiplied wrong
        one(answer(dozen, kcal = 52)).let { close(216.0, it.grams); close(624.0, it.macros.kcal); close(18.0, it.serving!!.grams) }
        one(answer(dozen, kcal = 900)).let { close(624.0, it.macros.kcal) }
        // The calories are right and only a weight is wrong. The whole portion's counts, unless no food could be that rich.
        one(answer(dozen.replace("\"gramsPerUnit\":18", "\"gramsPerUnit\":30"))).let { close(216.0, it.grams); close(18.0, it.serving!!.grams); close(624.0, it.macros.kcal) }
        one(answer(dozen, grams = 18)).let { close(216.0, it.grams); close(624.0, it.macros.kcal) }
        // Without numbers for one, the food's rate per gram stays what it was
        one(answer(""""unitLabel":"pc","estimatedCount":1,"gramsPerUnit":18,""")).let { close(18.0, it.grams); close(52.0, it.macros.kcal); close(1.0, it.amount) }
        one(answer(""""unitLabel":"pc","estimatedCount":12,"gramsPerUnit":216,""")).let { close(216.0, it.grams); close(18.0, it.serving!!.grams) }
        // Rounding isn't a mistake
        one(answer(dozen, kcal = 640)).let { close(640.0, it.macros.kcal); close(640.0 / 12, it.one!!.kcal) }
    }

    @Test fun `your note decides the unit and how many`() {
        val asked = listOf("estimate per 1 pc", "Estimate per pc", "per 1pc please", "macros of 1 pc", "per piece", "just 1 pc", "3 pcs", "I ate 3 pcs", "had 2.5 slices", "log 4 wings").map { amountAsked(it) }
        assertEquals(listOf(1.0 to "pc", 1.0 to "pc", 1.0 to "pc", 1.0 to "pc", 1.0 to "pc", 1.0 to "pc", 3.0 to "pc", 3.0 to "pc", 2.5 to "slice", 4.0 to "wing"), asked.map { it!!.count to it.unit })
        for (n in listOf("", "Fat trimmed, soy and vinegar base, no rice", "per 100 g", "150 g", "I ate 150 g", "2 eggs with rice")) assertNull(n, amountAsked(n))
        // The AI is told, and does it by itself
        val told = one(answer(dozen + "\"countToLog\":1,")); close(1.0, told.amount); close(52.0, told.macros.kcal); close(18.0, told.grams); assertEquals("1 pc (18 g)", log(told).amountText)
        // When it doesn't listen, the app does
        fun noted(note: String, text: String = answer(dozen + "\"countToLog\":12,\"otherUnits\":[\"plate = 216\"],")) = holdToScale(readMeal(text), MealWeights(note = note)).asAsked(note).items
        noted("estimate per 1 pc").single().let { close(1.0, it.amount); close(52.0, it.macros.kcal) }; noted("I ate 3 pcs").single().let { close(3.0, it.amount); close(156.0, it.macros.kcal) }
        noted("per plate").single().let { assertEquals("plate", it.counted); close(624.0, it.macros.kcal) }; close(12.0, noted("per slice").single().amount); close(12.0, noted("extra crispy").single().amount)
        val d = MealDraft(1, "2026-12-24", Meal.Dinner, "a.jpg", note = "per 1 pc", createdAt = 1).parsed(readMeal(answer(dozen)), FoodSource.OPENROUTER); close(1.0, d.reading()!!.items.single().amount)
        // With more than one food only the AI can tell which is meant
        val two = answer(dozen).replace("]}", """,{"name":"Dip","category":"sauce","unitLabel":"tbsp","estimatedCount":2,"gramsPerUnit":15,"grams":30,"calories":60,"protein":0,"carbs":6,"fat":4}]}""")
        assertEquals(listOf(12.0, 2.0), noted("per 1 pc", two).map { it.amount })
        val p = MealPromptBuilder.build(MealWeights(note = "estimate per 1 pc"), Meal.Dinner)
        for (s in listOf("\"unitLabel\":\"\"", "\"estimatedCount\":0", "\"gramsPerUnit\":0", "\"caloriesPerUnit\":0", "\"countToLog\":0", "\"otherUnits\":[]", "such as dumplings", "\"tbsp\", \"cup\", \"scoop\"", "\"per 1 pc\" or \"per slice\" means 1", "If my note names a unit, use that one", "estimate per 1 pc")) assertTrue(s, s in p)
        val item = mealSchema().getJSONObject("properties").getJSONObject("items").getJSONObject("items").getJSONObject("properties"); assertEquals("string", item.getJSONObject("unitLabel").getString("type")); assertEquals("string", item.getJSONObject("otherUnits").getJSONObject("items").getString("type"))
    }

    @Test fun `going from 1 pc to 1 g to 100 g and back never changes the food`() {
        val pcs = log(one(answer(dozen + "\"otherUnits\":[\"plate = 216\"],")).amounting(5.0)).copy(id = 9)
        assertEquals(listOf("1 pc (~18 g)", "1 plate (~216 g)", "100 g", "1 g"), foodOf(pcs).let { f -> f.sizes.map { f.sizeLabel(it) } })
        val grams = pcs.into("1 g"); assertEquals(listOf(90.0, "90 g", FoodUnit.GRAM, null), listOf(grams.amount, grams.amountText, grams.unit, grams.counted)); close(260.0, grams.kcal)
        val hundred = grams.into("100 g"); assertEquals(listOf(0.9, "90 g", FoodUnit.HUNDRED), listOf(hundred.amount, hundred.amountText, hundred.unit)); close(260.0, hundred.kcal)
        assertEquals("the pieces are still known", pcs.servings, hundred.servings)
        val back = hundred.into("1 pc (~18 g)"); assertEquals("5 pcs (90 g)", back.amountText); close(5.0, back.amount); close(260.0, back.kcal); close(10.0, back.protein)
        // An odd weight comes back as exactly as it went, whatever two decimals can show
        var odd = grams.edited(107.0, FoodUnit.GRAM, Meal.Dinner, Waste()); val kcal = odd.kcal; close(107 * 260.0 / 90, kcal)
        repeat(40) { odd = odd.into("1 pc (~18 g)").into("100 g").into("1 plate (~216 g)").into("1 g") }
        close(107.0, odd.grams!!); close(kcal, odd.kcal); close(18.0, readServings(odd.servings).first().grams); assertEquals("5.94 pcs (107 g)", odd.into("1 pc (~18 g)").amountText)
        // Another count in the unit that's picked
        val six = back.edited(6.0, FoodUnit.SERVING, Meal.Dinner, back.waste); assertEquals(listOf(9L, "6 pcs (108 g)", "pc"), listOf(six.id, six.amountText, six.counted)); close(312.0, six.kcal); close(12.0, six.protein)
        assertEquals(1.0, foodOf(six).macros(1.0, FoodUnit.GRAM).kcal * 18 / 52, 1e-9); close(52.0, foodOf(six).macros(1.0, FoodUnit.SERVING).kcal); close(624.0 / 2.16, foodOf(six).macros(1.0, FoodUnit.HUNDRED).kcal)
        // One of them went on the scale
        val f = foodOf(six).oneWeighs(20.0); val heavier = six.edited(6.0, FoodUnit.SERVING, Meal.Dinner, six.waste, true, f)
        assertEquals(listOf("6 pcs (120 g)", WeightBasis.SCALE_GRAMS), listOf(heavier.amountText, heavier.basis)); close(312.0 * 120 / 108, heavier.kcal); assertEquals("1 pc (~20 g)", foodOf(heavier).unitLabel(FoodUnit.SERVING))
        assertEquals("a copy for tomorrow can be counted as well", six.servings, copyEntries(listOf(six), "2026-12-25", null, 1).single().servings); assertEquals("6 pcs (108 g)", ingredientOf(six).amountText)
    }

    @Test fun `what was logged before stays as it was`() {
        val old = FoodLogEntry(id = 3, date = "2026-12-23", meal = Meal.Lunch, name = "Fried crab and cheese wonton", source = FoodSource.PHOTO, amount = 150.0, unit = FoodUnit.GRAM, amountText = "150 g", grams = 150.0, kcal = 433.3, protein = 16.7, carbs = 41.7, fat = 22.2, at = 4)
        val f = foodOf(old); assertEquals(listOf("100 g", "1 g"), f.sizes.map { f.sizeLabel(it) }); assertNull(f.counted); assertNull(f.servings)
        val h = old.edited(1.5, FoodUnit.HUNDRED, Meal.Lunch, old.waste); assertEquals(listOf("150 g", null, null), listOf(h.amountText, h.servings, h.counted)); close(433.3, h.kcal); close(866.6, old.edited(300.0, FoodUnit.GRAM, Meal.Lunch, old.waste).kcal)
        val whey = FoodItem(name = "Whey", source = FoodSource.LOCAL, kcal = 400.0, protein = 80.0, carbs = 8.0, fat = 6.0, servingGrams = 30.0, servingText = "1 scoop"); assertEquals(listOf("1 scoop (30 g)", "100 g", "1 g"), whey.sizes.map { whey.sizeLabel(it) })
        val e = entryOf(whey, 2.0, FoodUnit.SERVING, "2026-12-23", Meal.Snacks, 1); assertEquals("2 × 1 scoop (30 g)", e.amountText); assertEquals(listOf("1 scoop (30 g)", "100 g", "1 g"), foodOf(e).let { x -> x.sizes.map { x.sizeLabel(it) } }); assertNull(e.servings)
        // A meal that was waiting since before the update
        val waiting = JSONObject(mealJson(listOf(MealItem(0, "Rice", MealPart.OTHER, 150.0, Macros(195.0, 4.0, 42.0, 0.4), Confidence.High)), "")).apply { getJSONArray("items").getJSONObject(0).let { for (k in listOf("servings", "unit", "counted", "whole")) it.remove(k) } }
        val rice = one("$waiting"); assertEquals(listOf(150.0, FoodUnit.GRAM, emptyList<Serving>(), null), listOf(rice.grams, rice.unit, rice.servings, rice.whole))
        // Another estimate gives an old entry its pieces
        val again = asOne(readMeal(answer(dozen + "\"countToLog\":12,")), old.name, MealWeights(note = portionNote(old))).items.single(); assertEquals("12 pcs (216 g)", old.reestimated(again, FoodSource.PHOTO, Meal.Lunch, null).amountText)
    }

    @Test fun `the scale still outranks everything, for all of them or for one`() {
        val r = readMeal(answer(dozen + "\"countToLog\":1,", category = "meat"))
        // Twelve were on the scale and one is logged, so one weighs a twelfth
        holdToScale(r, MealWeights(meat = 240.0)).items.single().let { close(1.0, it.amount); close(20.0, it.grams); close(624.0 / 216 * 20, it.macros.kcal); assertEquals(WeightBasis.SCALE_GRAMS, it.basis) }
        val all = holdToScale(readMeal(answer(dozen, category = "meat")), MealWeights(meat = 240.0)).items.single(); close(12.0, all.amount); close(20.0, all.serving!!.grams); assertEquals("12 pcs (240 g)", log(all).amountText)
        // Counted down while checking, and weighed after that
        holdToScale(MealReading(listOf(all.amounting(5.0))), MealWeights(meat = 252.0)).items.single().let { close(5.0, it.amount); close(21.0, it.serving!!.grams) }
        // A cup stays a cup, so there are more of them
        val rice = holdToScale(readMeal(answer(""""unitLabel":"cup","estimatedCount":1,"gramsPerUnit":158,""", 158, 205, category = "veg")), MealWeights(veg = 237.0)).items.single(); close(1.5, rice.amount); close(158.0, rice.serving!!.grams); assertEquals("1.5 cups (237 g)", log(rice).amountText)
        // Correcting the weight while checking is about the pieces, and correcting the count isn't
        all.withGrams(300.0).let { close(12.0, it.amount); close(25.0, it.serving!!.grams); close(all.macros.kcal * 1.25, it.macros.kcal) }; all.inUnit(Size(FoodUnit.GRAM)).amounting(120.0).let { close(20.0, it.servings[0].grams); close(all.macros.kcal / 2, it.macros.kcal) }
    }

    @Test fun `bones and leftovers come off pieces the same way`() {
        val six = """"unitLabel":"wing","estimatedCount":6,"gramsPerUnit":46,"caloriesPerUnit":75,"proteinPerUnit":8,"carbsPerUnit":1,"fatPerUnit":4,"""
        val wings = holdToScale(readMeal(answer(six, 276, 450, """"inedible":78,""", "Chicken Wings", "meat")), MealWeights(meat = 280.0)).items.single()
        close(6.0, wings.amount); close(280.0, wings.grams); val e = log(wings).copy(id = 4); assertEquals("6 wings (280 g)", e.amountText); val full = e.kcal
        close(full, e.withWaste(e.inedibleGrams!!, kind = WasteKind.BONES).macros.kcal, "the bones it leaves out don't come off twice")
        // Three of them have half the bones
        val three = e.edited(3.0, FoodUnit.SERVING, e.meal, e.waste.sized(e.served, 140.0)); close(full / 2, three.macros.kcal); close(e.inedibleGrams!! / 2, three.inedibleGrams!!)
        val grams = e.withWaste(80.0, kind = WasteKind.BONES).into("1 g"); assertEquals(80.0, grams.wasteGrams, 0.0); assertEquals("the unit has nothing to do with it", e.withWaste(80.0, kind = WasteKind.BONES).macros.kcal, grams.macros.kcal, 1e-6)
        // Asked again about what was eaten: all six are gone, down to 80 g of bones
        val bones = asOne(readMeal(answer(six.replace("46", "33.3"), 200, 450, """"inedible":80,""", category = "meat")), "Wings", MealWeights(meat = 280.0, note = portionNote(e)), Waste(80.0, kind = WasteKind.BONES)).items.single()
        close(6.0, bones.amount); close(280.0, bones.grams); assertEquals(450.0, bones.eaten.kcal, 1e-6)
        // Twelve on the plate and four left over
        val eight = dozen.replace("\"estimatedCount\":12", "\"estimatedCount\":8")
        val left = asOne(readMeal(answer(eight, 144, 416)), "Wontons", MealWeights(), Waste(72.0, kind = WasteKind.FOOD)).items.single(); close(12.0, left.amount); close(18.0, left.serving!!.grams); assertEquals(416.0, left.eaten.kcal, 1e-6)
    }

    @Test fun `another estimate keeps the count you logged`() {
        val e = log(one(answer(dozen)).amounting(5.0)).copy(id = 9, mealNote = "crispy")
        assertEquals("My portion was 5 pcs. crispy", portionNote(e)); assertEquals("crispy", portionNote(e.copy(unit = FoodUnit.GRAM, counted = null))); assertEquals("only ever once", "My portion was 5 pcs. crispy", portionNote(e.copy(mealNote = portionNote(e.copy(amount = 7.0)))))
        // The AI counted the whole photo again
        val x = asOne(readMeal(answer(dozen.replace("52", "60"), kcal = 720)), e.name, MealWeights(note = portionNote(e))).items.single(); close(5.0, x.amount); close(300.0, x.macros.kcal)
        val now = e.reestimated(x, FoodSource.GROQ, e.meal, null, portionNote(e)); assertEquals(listOf(9L, "5 pcs (90 g)", "crispy"), listOf(now.id, now.amountText, now.mealNote))
        // With a weight for those five, that says what one weighs
        asOne(readMeal(answer(dozen)), e.name, MealWeights(meat = 100.0, note = portionNote(e))).items.single().let { close(5.0, it.amount); close(20.0, it.serving!!.grams); close(100.0, it.grams) }
        // An answer without units leaves the entry its own
        val plain = asOne(readMeal(answer("", 100, 300)), e.name, MealWeights()).items.single(); val kept = e.reestimated(plain, FoodSource.PASTE, e.meal, null); assertEquals("5 pcs (100 g)", kept.amountText); close(300.0, kept.kcal)
    }

    @Test fun `a meal that waits keeps its units`() {
        val d = MealDraft(1, "2026-12-24", Meal.Dinner, "a.jpg", createdAt = 1).parsed(readMeal(answer(dozen + "\"countToLog\":1,\"otherUnits\":[\"plate = 216\"],", category = "meat")), FoodSource.OPENROUTER)
        val x = d.reading()!!.items.single(); close(1.0, x.amount); close(216.0, x.whole!!); assertEquals(listOf("pc", "plate"), x.servings.map { it.label })
        val changed = d.edited(listOf(x.amounting(5.0).inUnit(Size(FoodUnit.HUNDRED)))).reading()!!.items.single(); assertEquals(FoodUnit.HUNDRED, changed.unit); close(0.9, changed.amount); close(216.0, changed.whole!!)
        // Its weight is typed in later, for the whole plate
        d.described(d.date, d.meal, MealWeights(meat = 240.0)).reading()!!.items.single().let { close(1.0, it.amount); close(20.0, it.grams) }
        assertEquals("1 pc (18 g)", draftEntries(d, listOf(x)).single().amountText); assertEquals("1 pc (18 g)", mealIngredients(listOf(x)).single().amountText)
    }

    @Test fun `an answer that stops after its units still says it stopped`() {
        val text = answer(dozen).replace("]}", """,{"name":"Rice","category":"other","unitLabel":"cup","estimatedCount":1,"grams":158,"calories":205,"protein":4,"carbs":45,"fat":0.4,"otherUnits":["bowl = 300"],"conf""")
        val r = readMeal(sanitizeMeal(text)); assertEquals(listOf("Fried Crab and Cheese Wonton"), r.items.map { it.name }); assertTrue(r.cutOff); close(12.0, r.items[0].amount)
    }

    @Test fun `a dish that's looked up by name comes in pieces too`() {
        val f = readEstimate("""{"name":"Fried Wonton","serving":"5 pieces","unitLabel":"piece","estimatedCount":5,"gramsPerUnit":18,"caloriesPerUnit":52,"proteinPerUnit":2,"carbsPerUnit":5,"fatPerUnit":2.7,"grams":90,"calories":260,"protein":10,"carbs":25,"fat":13.5,"otherUnits":["plate = 216"],"assumptions":"Cream cheese"}""", "5 fried wontons")
        assertEquals(5.0 to FoodUnit.SERVING, f.usual); assertEquals("5 pcs (90 g)", f.amountText(5.0, FoodUnit.SERVING)); close(260.0, f.macros(5.0, FoodUnit.SERVING).kcal); assertEquals(listOf("1 pc (~18 g)", "1 plate (~216 g)", "100 g", "1 g"), f.sizes.map { f.sizeLabel(it) })
        val e = entryOf(f, 3.0, FoodUnit.SERVING, "2026-12-24", Meal.Snacks, 1); assertEquals(listOf("3 pcs (54 g)", "pc"), listOf(e.amountText, e.counted)); close(156.0, e.kcal)
        // Corrected by hand before it's saved
        f.served("1 dumpling", 20.0).let { assertEquals("1 dumpling (~20 g)", it.unitLabel(FoodUnit.SERVING)); assertEquals(listOf("dumpling", "plate"), readServings(it.servings).map { s -> s.label }) }
        f.served("100 g", 100.0).let { assertNull(it.servings); assertEquals("100 g", it.servingText) }; assertNull(f.served("", null).servings)
        assertEquals("the plate is remembered as last used", "2 plates (432 g)", f.having(f.sizes[1]).amountText(2.0, FoodUnit.SERVING))
    }
}
