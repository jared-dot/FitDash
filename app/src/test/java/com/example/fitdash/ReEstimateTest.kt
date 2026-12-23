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
        assertTrue(hand, "- Rice: 1 fist" in hand && "I have no photo" in hand); assertFalse("Cooked meat" in hand)
    }

    @Test fun `copies don't carry the photo and new meals do`() {
        assertNull(copyEntries(listOf(ribs), "2026-12-23", null, 9).single().localImageUri); assertEquals(50.0, copyEntries(listOf(ribs), "2026-12-23", null, 9).single().wasteGrams, 0.0)
        assertEquals(listOf("m.jpg"), mealEntries(readMeal(answer).items, FoodSource.PHOTO, "2026-12-23", Meal.Lunch, 1, "m.jpg").map { it.localImageUri })
        assertEquals("a photo that a logged food uses isn't an orphan", listOf("old.jpg"), orphanPhotos(mapOf("a.jpg" to 0L, "old.jpg" to 0L), listOf(ribs.localImageUri!!), 10_000_000))
    }
}
