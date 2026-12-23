package com.example.fitdash

import java.sql.DriverManager
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class WasteTest {
    private val wings = FoodLogEntry(id = 7, date = "2026-12-23", meal = Meal.Dinner, name = "Chicken Wings", source = FoodSource.PHOTO, amount = 280.0, unit = FoodUnit.GRAM, amountText = "280 g", grams = 280.0,
        kcal = 700.0, protein = 56.0, carbs = 14.0, fat = 49.0, note = "Fried", at = 1_798_050_000_000, basis = WeightBasis.SCALE_GRAMS, confidence = Confidence.High)
    private fun assertMacros(expected: Macros, m: Macros, delta: Double = 1e-9) { assertEquals(expected.kcal, m.kcal, delta); assertEquals(expected.protein, m.protein, delta); assertEquals(expected.carbs, m.carbs, delta); assertEquals(expected.fat, m.fat, delta) }

    @Test fun `everything shrinks with the weight that was eaten`() {
        assertEquals(280.0, wings.originalGrams!!, 0.0); assertEquals(0.0, wings.wasteGrams, 0.0); assertMacros(wings.logged, wings.macros, 0.0)
        val e = wings.withWaste(70.0, " Bones ")
        assertEquals(210.0, e.netGrams!!, 1e-9); assertEquals("Bones", e.wasteNote); assertMacros(Macros(525.0, 42.0, 10.5, 36.75), e.macros)
        assertEquals("per gram, nothing changes", wings.kcal / 280, e.macros.kcal / 210, 1e-9)
        assertEquals("280 g − 65 g bones = 215 g eaten", wasteSum(280.0, Waste(65.0, "Bones"))); assertEquals("280.5 g − 65 g waste = 215.5 g eaten", wasteSum(280.5, Waste(65.0, " ")))
        assertEquals("−65 g waste", wasteTag(65.0)); assertNull(wasteTag(0.0))
    }

    @Test fun `more waste than food counts as nothing, never less`() {
        for (g in listOf(280.0, 281.0, 5000.0)) wings.withWaste(g).let { assertEquals(0.0, it.netGrams!!, 0.0); assertMacros(Macros(), it.macros, 0.0) }
        assertEquals(0.0, wings.withWaste(-20.0).wasteGrams, 0.0); assertMacros(wings.logged, wings.withWaste(-20.0).macros, 0.0)
        // Without a weight there's nothing to take a share of
        val soup = wings.copy(grams = null, originalGrams = null, wasteGrams = 50.0)
        assertNull(soup.netGrams); assertMacros(soup.logged, soup.macros, 0.0); assertEquals(1.0, eatenShare(0.0, 10.0), 0.0)
    }

    @Test fun `putting it back restores exactly what was logged`() {
        val e = wings.withWaste(65.0, "Bones")
        assertEquals(wings, e.withWaste(0.0, "Bones"))
        assertEquals("even after all of it was taken off", wings, wings.withWaste(400.0).withWaste(33.3).withWaste(0.0))
        // Changed again and again, it's always worked out from the original
        var x = wings
        repeat(50) { x = x.edited(280.0, FoodUnit.GRAM, Meal.Dinner, Waste(10.0 + it, "Bones")) }
        assertMacros(wings.withWaste(59.0).macros, x.macros, 1e-6); assertEquals(280.0, x.originalGrams!!, 1e-9)
        assertMacros(wings.logged, x.edited(280.0, FoodUnit.GRAM, Meal.Dinner, Waste()).macros, 1e-6)
    }

    @Test fun `an edit keeps the bones, and everything else about the entry`() {
        val e = wings.withWaste(65.0, "Bones").edited(560.0, FoodUnit.GRAM, Meal.Lunch, Waste(65.0, "Bones"))
        assertEquals(560.0, e.originalGrams!!, 1e-9); assertEquals(495.0, e.netGrams!!, 1e-9); assertEquals(1400.0, e.kcal, 1e-6); assertEquals(1400.0 * 495 / 560, e.macros.kcal, 1e-6)
        assertEquals(listOf(7L, Meal.Lunch, wings.at, WeightBasis.SCALE_GRAMS, Confidence.High, FoodSource.PHOTO, "560 g"), listOf(e.id, e.meal, e.at, e.basis, e.confidence, e.source, e.amountText))
        // A food that was logged by the serving, with the weight typed in afterwards
        val plate = FoodLogEntry(id = 8, date = "2026-12-23", meal = Meal.Dinner, name = "Restaurant ribs", source = FoodSource.FATSECRET, amount = 1.0, unit = FoodUnit.SERVING, amountText = "1 serving", kcal = 900.0, protein = 60.0, carbs = 20.0, fat = 60.0, at = 5)
        val ribs = plate.edited(1.0, FoodUnit.SERVING, Meal.Dinner, Waste(150.0, "Bones", served = 450.0))
        assertNull(ribs.grams); assertEquals(450.0, ribs.originalGrams!!, 0.0); assertEquals(600.0, ribs.macros.kcal, 1e-9); assertEquals(900.0, foodOf(ribs).kcal, 1e-9)
    }

    @Test fun `the review sheet logs what was eaten and drafts remember it`() {
        val adobo = MealItem(0, "Pork Adobo", MealPart.MEAT, 200.0, Macros(500.0, 40.0, 6.0, 34.0), Confidence.High, basis = WeightBasis.SCALE_GRAMS, waste = 50.0, wasteNote = "Fat trimmed")
        val rice = MealItem(1, "Rice", MealPart.OTHER, 100.0, Macros(130.0, 2.7, 28.0, 0.3), Confidence.Medium)
        assertEquals(505.0, mealTotal(listOf(adobo, rice)).kcal, 1e-9)
        val e = mealEntries(listOf(adobo, rice), FoodSource.PHOTO, "2026-12-23", Meal.Dinner, 9)
        assertEquals(listOf(200.0, 50.0, "Fat trimmed", 150.0), listOf(e[0].originalGrams, e[0].wasteGrams, e[0].wasteNote, e[0].netGrams)); assertEquals(375.0, e[0].macros.kcal, 1e-9); assertEquals(0.0, e[1].wasteGrams, 0.0)
        val back = readMeal(mealJson(listOf(adobo, rice), "")).items
        assertEquals(listOf(50.0 to "Fat trimmed", 0.0 to null), back.map { it.waste to it.wasteNote })
        assertEquals("a corrected weight keeps the waste", 350.0, back[0].withGrams(400.0).net, 1e-9)
        assertEquals("a recipe is what was eaten", listOf("150 g", 375.0), mealIngredients(listOf(adobo))[0].let { listOf(it.amountText, it.kcal) }); assertEquals("150 g", ingredientOf(e[0]).amountText); assertEquals("100 g", ingredientOf(e[1]).amountText)
    }

    @Test fun `Health Connect gets the new numbers under the same id`() {
        val zone = ZoneId.of("America/Toronto")
        val now = Instant.ofEpochMilli(wings.at + 3_600_000)
        val first = foodsToSend(listOf(wings), now, zone)
        val sent = first.map { HealthWrite(it.id, it.kind.name, it.date, it.content, 1) }
        val plan = syncPlan(foodsToSend(listOf(wings.withWaste(70.0, "Bones")), now, zone), emptySet(), sent)
        assertEquals(first.map { it.id }, plan.write.map { it.id }); assertTrue("replaced, not deleted and added", plan.delete.isEmpty())
        val record = nutritionRecord(wings.withWaste(70.0, "Bones"), zone, 2)
        assertEquals(525.0, record.energy!!.inKilocalories, 1e-6); assertEquals(42.0, record.protein!!.inGrams, 1e-6); assertEquals(foodRecordId(wings), record.metadata.clientRecordId)
        assertTrue("undone, it's what was sent at first", syncPlan(foodsToSend(listOf(wings.withWaste(70.0).withWaste(0.0)), now, zone), emptySet(), sent).write.isEmpty())
    }

    @Test fun `the upgrade keeps every entry and day totals follow the waste`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            val run = db.createStatement()
            run.execute(foodTables[1])
            fun add(id: Int, date: String, grams: String, kcal: Double) = run.execute("INSERT INTO FoodLogEntry (id, date, meal, name, brand, source, amount, unit, amountText, grams, kcal, protein, carbs, fat, note, at, run) VALUES ($id, '$date', 'Dinner', 'Food $id', '', 'LOCAL', 1, 'GRAM', '1 g', $grams, $kcal, 10, 20, 30, '', 5, 0)")
            add(1, "2026-12-22", "280.0", 700.0); add(2, "2026-12-22", "NULL", 100.0); add(3, "2026-12-23", "100.0", 200.0)
            versionEight.forEach { run.execute(it) }
            val r = run.executeQuery("SELECT originalGrams, wasteGrams, wasteNote, kcal FROM FoodLogEntry ORDER BY id")
            r.next(); assertEquals(280.0, r.getDouble(1), 0.0); assertEquals(0.0, r.getDouble(2), 0.0); assertNull(r.getString(3)); assertEquals(700.0, r.getDouble(4), 0.0)
            r.next(); r.getDouble(1); assertTrue("no weight stays no weight", r.wasNull())
            fun totals() = run.executeQuery(DAY_TOTALS).let { t -> buildMap { while (t.next()) put(t.getString("date"), listOf(t.getDouble("kcal"), t.getDouble("protein"), t.getDouble("carbs"), t.getDouble("fat"), t.getDouble("items"))) } }
            assertEquals(mapOf("2026-12-22" to listOf(800.0, 20.0, 40.0, 60.0, 2.0), "2026-12-23" to listOf(200.0, 10.0, 20.0, 30.0, 1.0)), totals())
            // The database's sum and the app's have to agree
            for (waste in listOf(70.0, 280.0, 999.0)) {
                run.execute("UPDATE FoodLogEntry SET wasteGrams = $waste WHERE id < 3")
                assertEquals("$waste", 700 * eatenShare(280.0, waste) + 100, totals().getValue("2026-12-22")[0], 1e-9); assertEquals(200.0, totals().getValue("2026-12-23")[0], 0.0)
            }
            run.execute("UPDATE FoodLogEntry SET wasteGrams = 0"); assertEquals(800.0, totals().getValue("2026-12-22")[0], 0.0)
            // A row from an older backup has no original weight, and falls back to the logged one
            run.execute("UPDATE FoodLogEntry SET originalGrams = NULL, wasteGrams = 140 WHERE id = 1"); assertEquals(450.0, totals().getValue("2026-12-22")[0], 1e-9)
        }
    }
}
