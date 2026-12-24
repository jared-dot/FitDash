package com.example.fitdash

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ReEstimateTest {
    /** Judged by a hand, 200 g with 50 g of bone taken off. */
    private val ribs = FoodLogEntry(id = 12, date = "2026-12-22", meal = Meal.Dinner, name = "Pork Ribs", source = FoodSource.PHOTO, amount = 200.0, unit = FoodUnit.GRAM, amountText = "200 g", grams = 200.0,
        kcal = 600.0, protein = 50.0, carbs = 10.0, fat = 40.0, note = "1.5 palms, glazed", at = 1_798_000_000_000, basis = WeightBasis.REFERENCE_ESTIMATE, confidence = Confidence.Medium, localImageUri = "a.jpg").withWaste(50.0, "Bones")
    private val answer = """{"assumptions":"Glazed","items":[{"name":"BBQ ribs","category":"meat","grams":180,"calories":540,"protein":45,"carbs":9,"fat":36,"confidence":"high","assumptions":"With bone"}]}"""

    @Test fun `a new weight changes the numbers in proportion and the bones come off again`() {
        val e = ribs.edited(300.0, FoodUnit.GRAM, Meal.Dinner, ribs.waste)
        assertEquals(listOf(300.0, 50.0, "Bones"), listOf(e.originalGrams, e.wasteGrams, e.wasteNote)); assertEquals(250.0, e.netGrams!!, 1e-9)
        assertEquals("3 kcal a gram, as before", 900.0, e.logged.kcal, 1e-6); assertEquals(750.0, e.macros.kcal, 1e-6); assertEquals(62.5, e.macros.protein, 1e-6); assertEquals(12.5, e.macros.carbs, 1e-6); assertEquals(50.0, e.macros.fat, 1e-6)
        assertEquals("less than the bones", 0.0, ribs.edited(40.0, FoodUnit.GRAM, Meal.Dinner, ribs.waste).macros.kcal, 0.0)
        assertEquals(ribs.logged.kcal, ribs.edited(40.0, FoodUnit.GRAM, Meal.Dinner, ribs.waste).edited(200.0, FoodUnit.GRAM, Meal.Dinner, Waste()).macros.kcal, 1e-6)
        assertEquals(listOf(12L, ribs.at, "a.jpg", FoodSource.PHOTO, Confidence.Medium), listOf(e.id, e.at, e.localImageUri, e.source, e.confidence))
        // By the serving it's the same
        val yogurt = FoodLogEntry(id = 3, date = "2026-12-22", meal = Meal.Snacks, name = "Yogurt", source = FoodSource.OFF, foodId = 9, amount = 1.0, unit = FoodUnit.SERVING, amountText = "1 cup (150 g)", grams = 150.0, kcal = 90.0, protein = 15.0, carbs = 6.0, fat = 0.0, at = 5)
        yogurt.edited(2.0, FoodUnit.SERVING, Meal.Snacks, Waste(30.0, "Leftover")).let { assertEquals(300.0, it.originalGrams!!, 1e-9); assertEquals(180.0, it.logged.kcal, 1e-9); assertEquals(162.0, it.macros.kcal, 1e-9); assertEquals(9L, it.foodId); assertNull(it.basis) }
    }

    @Test fun `weighing it turns Ref Est into Scale`() {
        fun basis(weighed: Boolean?) = ribs.edited(230.0, FoodUnit.GRAM, Meal.Dinner, ribs.waste, weighed).basis
        assertEquals(WeightBasis.SCALE_GRAMS, basis(true)); assertEquals("still a guess", WeightBasis.REFERENCE_ESTIMATE, basis(false)); assertEquals(WeightBasis.REFERENCE_ESTIMATE, basis(null))
        val weighed = ribs.edited(230.0, FoodUnit.GRAM, Meal.Dinner, ribs.waste, true)
        assertEquals(WeightBasis.SCALE_GRAMS, weighed.edited(240.0, FoodUnit.GRAM, Meal.Dinner, ribs.waste).basis); assertNull("not after all", weighed.edited(230.0, FoodUnit.GRAM, Meal.Dinner, ribs.waste, false).basis)
    }

    @Test fun `a new estimate replaces the entry where it is`() {
        val item = asOne(readMeal(answer), ribs.name, MealWeights(meat = 220.0), ribs.waste).items.single()
        assertEquals("Pork Ribs", item.name); assertEquals(220.0, item.grams, 1e-9); assertEquals(660.0, item.macros.kcal, 1e-6); assertEquals(WeightBasis.SCALE_GRAMS, item.basis); assertEquals(50.0, item.waste, 0.0)
        val e = ribs.reestimated(item, FoodSource.GROQ, Meal.Lunch, "b.jpg")
        assertEquals(listOf(12L, "2026-12-22", ribs.at, Meal.Lunch, FoodSource.GROQ, WeightBasis.SCALE_GRAMS, "b.jpg", 220.0, 50.0, "Bones"), listOf(e.id, e.date, e.at, e.meal, e.source, e.basis, e.localImageUri, e.originalGrams, e.wasteGrams, e.wasteNote))
        assertEquals(510.0, e.macros.kcal, 1e-6)
        assertEquals("an imported entry stays with its import", 4L, ribs.copy(run = 4).reestimated(item, FoodSource.PASTE, Meal.Dinner, null).run)
        // Health Connect gets the corrected record under the id it already has
        val zone = ZoneId.of("America/Toronto"); val now = Instant.ofEpochMilli(ribs.at + 3_600_000)
        val first = foodsToSend(listOf(ribs), now, zone)
        val plan = syncPlan(foodsToSend(listOf(e.copy(meal = Meal.Dinner)), now, zone), emptySet(), first.map { HealthWrite(it.id, it.kind.name, it.date, it.content, 1) })
        assertEquals(first.map { it.id }, plan.write.map { it.id }); assertTrue(plan.delete.isEmpty())
    }

    private fun wings(grams: Int, inedible: Int?, kcal: Int) = readMeal("""{"items":[{"name":"Wings","category":"meat","grams":$grams,${if (inedible == null) "" else "\"inedible\":$inedible,"}"calories":$kcal,"protein":50,"carbs":5,"fat":25,"confidence":"high","assumptions":"Skin eaten"}]}""")
    private fun again(answer: MealReading, left: Waste, served: Double? = 280.0) = asOne(answer, "Chicken Wings", MealWeights(meat = served), left).items.single()

    @Test fun `an estimate of what was eaten is taken as it is, and nothing comes off it again`() {
        val bones = again(wings(200, 75, 450), Waste(80.0, kind = WasteKind.BONES))
        assertEquals(450.0, bones.eaten.kcal, 1e-9); assertEquals(listOf(280.0, 80.0, 80.0, 200.0), listOf(bones.grams, bones.waste, bones.inedible, bones.net))
        val e = ribs.reestimated(bones, FoodSource.PHOTO, Meal.Dinner, "a.jpg", "has bones and skin")
        assertEquals(450.0, e.macros.kcal, 1e-9); assertEquals(listOf("has bones and skin", WasteKind.BONES, 80.0, 80.0), listOf(e.mealNote, e.wasteKind, e.wasteGrams, e.inedibleGrams))
        // Bones and food on the scale together, and food alone
        val both = again(wings(160, 75, 360), Waste(120.0, kind = WasteKind.BOTH)); assertEquals(360.0, both.eaten.kcal, 1e-9); assertEquals(160.0, both.net, 1e-9); assertEquals(75.0, both.inedible!!, 0.0)
        val food = again(wings(150, 80, 340), Waste(50.0, "half the skin", kind = WasteKind.FOOD)); assertEquals(340.0, food.eaten.kcal, 1e-9); assertEquals(150.0, food.net, 1e-9); assertEquals("half the skin", food.wasteNote)
        // An answer for a slightly different weight follows the scale. One that repeats the whole weight still answered what it was asked.
        assertEquals(450.0, again(wings(190, 75, 450 * 190 / 200), Waste(80.0, kind = WasteKind.BONES)).eaten.kcal, 3.0); assertEquals(450.0, again(wings(280, 80, 450), Waste(80.0, kind = WasteKind.BONES)).eaten.kcal, 1e-9)
        // Without a weight from before the meal it's what was eaten plus what was left
        val guessed = again(wings(200, 75, 450), Waste(80.0, kind = WasteKind.BONES), served = null); assertEquals(280.0, guessed.grams, 0.0); assertEquals(450.0, guessed.eaten.kcal, 1e-9); assertNull(guessed.basis)
        assertEquals("nothing eaten at all", 0.0, again(wings(1, 0, 5), Waste(280.0, kind = WasteKind.FOOD)).eaten.kcal, 0.0)
        // It can still be changed afterwards
        assertEquals("half of the 160 g", 180.0, e.withWaste(ribs.reestimated(both, FoodSource.PHOTO, Meal.Dinner, null).waste).let { ribs.reestimated(both, FoodSource.PHOTO, Meal.Dinner, null).withWaste(200.0, kind = WasteKind.BOTH) }.macros.kcal, 1e-9)
    }

    @Test fun `bones have a number of their own in every answer`() {
        val first = holdToScale(wings(280, 80, 450), MealWeights(meat = 280.0)).items.single()
        assertEquals(listOf(280.0, 80.0, 200.0), listOf(first.grams, first.inedible, first.net)); assertEquals(450.0, first.eaten.kcal, 0.0)
        // Some put the bones next to the weight. The numbers are for 200 g then too, and aren't blown up to 280 g.
        val beside = holdToScale(wings(200, 80, 450), MealWeights(meat = 280.0)).items.single()
        assertEquals(listOf(280.0, 80.0), listOf(beside.grams, beside.inedible)); assertEquals(450.0, beside.eaten.kcal, 1e-9); assertEquals(450.0, again(wings(200, 80, 450), Waste()).eaten.kcal, 1e-9)
        assertEquals("more bone than meat", 130.0, holdToScale(wings(50, 80, 110), MealWeights()).items.single().grams, 0.0)
        assertEquals("a real correction still scales", 900.0, holdToScale(wings(140, 40, 450), MealWeights(meat = 280.0)).items.single().macros.kcal, 1e-9); assertEquals(80.0, holdToScale(wings(140, 40, 450), MealWeights(meat = 280.0)).items.single().inedible!!, 1e-9)
        // Older answers don't say. That's kept apart from no bones, also through a draft.
        assertNull(wings(280, null, 700).items.single().inedible); assertEquals(0.0, wings(280, 0, 700).items.single().inedible!!, 0.0)
        assertEquals(listOf(null, 80.0), listOf(wings(280, null, 700), wings(280, 80, 450)).map { readMeal(mealJson(it.items, "")).items.single().inedible })
        val p = MealPromptBuilder.build(MealWeights(meat = 280.0, note = "has bones and skin"), null, eachAssumes = true)
        for (s in listOf("inedible is how many of those grams are bones", "grams minus inedible", "Skin is food unless my note says", "\"inedible\":0")) assertTrue(s, s in p)
        assertTrue("inedible" in mealSchema().toString())
    }

    @Test fun `an answer in pieces is still one food`() {
        val two = readMeal("""{"assumptions":"","items":[{"name":"Rice","category":"other","grams":150,"calories":195,"protein":4,"carbs":42,"fat":0.5,"confidence":"high","assumptions":"White"},{"name":"Chicken","category":"meat","grams":100,"calories":215,"protein":26,"carbs":0,"fat":12,"confidence":"low","assumptions":"Thigh"}]}""")
        val one = asOne(two, "Chicken rice bowl", MealWeights()).items.single()
        assertEquals("Chicken rice bowl", one.name); assertEquals(250.0, one.grams, 0.0); assertEquals(410.0, one.macros.kcal, 1e-9); assertEquals("as sure as the least sure part", Confidence.Low, one.confidence); assertNull(one.basis); assertEquals("White Thigh", one.assumptions)
        val byHand = asOne(readMeal(answer), "Pork Ribs", MealWeights(reference = MealReference(mapOf(Anchor.HAND to "palm: 9 cm wide")))).items.single()
        assertEquals(WeightBasis.REFERENCE_ESTIMATE, byHand.basis); assertEquals("not weighed, so never certain", Confidence.Medium, byHand.confidence)
    }

    @Test fun `the prompt asks about this food alone`() {
        val p = MealPromptBuilder.one("Pork Ribs", MealWeights(meat = 220.0, note = "glazed"), photo = true)
        for (s in listOf("only this food in it: Pork Ribs", "220 g", "exact", "glazed", "exactly one item", "\"items\"")) assertTrue(s, s in p)
        assertFalse("cooked meat" in p.lowercase()); assertFalse("List each separate food" in p)
        val hand = MealPromptBuilder.one("Rice", MealWeights(reference = MealReference(mapOf(Anchor.CARD to "85.6 × 54 mm"), mapOf(MealPart.MEAT to "1 fist"))), photo = false)
        for ((left, words) in listOf(Waste(80.0, kind = WasteKind.BONES) to "80 g was left: only bones", Waste(50.0, kind = WasteKind.FOOD) to "50 g of food was left", Waste(120.0, kind = WasteKind.BOTH) to "weighed 120 g: bones, skin or shells together with food")) {
            val asked = MealPromptBuilder.one("Pork Ribs", MealWeights(meat = 280.0), photo = true, left = left, after = true)
            assertTrue(asked, words in asked && "don't take it off again" in asked && "grams is only what I ate" in asked && "second one shows what was left" in asked); assertEquals("only known when the bones were on the scale", left.kind != WasteKind.FOOD, "exactly ${fmt(280 - left.grams)}." in asked)
        }
        assertFalse("What was left" in p || "After I ate" in p)
        assertTrue(hand, "- Rice: 1 fist" in hand && "I have no photo" in hand); assertFalse("Cooked meat" in hand)
    }

    @Test fun `copies don't carry the photo and new meals do`() {
        assertNull(copyEntries(listOf(ribs), "2026-12-23", null, 9).single().localImageUri); assertEquals(50.0, copyEntries(listOf(ribs), "2026-12-23", null, 9).single().wasteGrams, 0.0)
        assertEquals(listOf("m.jpg"), mealEntries(readMeal(answer).items, FoodSource.PHOTO, "2026-12-23", Meal.Lunch, 1, "m.jpg").map { it.localImageUri })
        assertEquals("a photo that a logged food uses isn't an orphan", listOf("old.jpg"), orphanPhotos(mapOf("a.jpg" to 0L, "old.jpg" to 0L), listOf(ribs.localImageUri!!), 10_000_000))
    }
}
