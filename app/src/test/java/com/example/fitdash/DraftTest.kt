package com.example.fitdash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.sql.DriverManager
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class DraftTest {
    private val zone = ZoneId.of("America/Toronto")
    private fun ms(date: String, time: String) = LocalDate.parse(date).atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()
    private val captured = ms("2026-12-21", "12:40")
    private val draft = MealDraft(5, "2026-12-21", Meal.Lunch, "a.jpg", meatGrams = 150.0, vegGrams = 80.0, note = "Fat trimmed", createdAt = captured)
    private val answer = """{"meal":"Dinner","assumptions":"Braised pork, fat trimmed.","items":[
        {"name":"Pork Adobo","category":"meat","grams":120,"calories":282,"protein":30,"carbs":2,"fat":17,"confidence":"high"},
        {"name":"Bok Choy","category":"veg","grams":80,"calories":14,"protein":1.2,"carbs":2,"fat":0.2,"confidence":"medium"},
        {"name":"Rice","category":"other","grams":150,"calories":195,"protein":4,"carbs":42,"fat":0.4,"confidence":"low"}]}"""
    private fun refused(what: () -> Unit) = try { what(); fail("allowed") } catch (e: IllegalStateException) { }

    @Test fun `a draft goes from pending to parsed to logged, and nowhere else`() {
        assertEquals(DraftStatus.PENDING, draft.status); assertNull(draft.reading())
        // It can't skip the check
        refused { draft.logged(1) }
        val failed = draft.failed("Free-tier limit reached. Try again later.")
        assertEquals(DraftStatus.PENDING, failed.status); assertEquals("Free-tier limit reached. Try again later.", failed.error)
        val parsed = failed.parsed(readMeal("```json\n$answer\n```"), FoodSource.PASTE)
        assertEquals(listOf(DraftStatus.PARSED, null, FoodSource.PASTE), listOf(parsed.status, parsed.error, parsed.source)); assertEquals("a.jpg", parsed.photo)
        // A late failure doesn't undo an estimate, and starting over drops it
        assertEquals(parsed, parsed.failed("Too late")); assertEquals(draft, parsed.again())
        val logged = parsed.logged(99)
        assertEquals(listOf(DraftStatus.LOGGED, 99L, null, null), listOf(logged.status, logged.loggedAt, logged.photo, logged.answer))
        // Done is done: not logged twice, not estimated again
        refused { logged.logged(100) }; refused { logged.parsed(readMeal(answer), FoodSource.PHOTO) }; assertEquals(logged, logged.again()); assertEquals(logged, logged.failed("x")); assertNull(logged.reading())
    }

    @Test fun `confirming keeps the draft's own date, meal and time`() {
        // The answer says Dinner and it's confirmed two days later, but it was Monday's lunch
        val parsed = draft.parsed(readMeal(answer), FoodSource.PASTE)
        val entries = draftEntries(parsed, parsed.reading()!!.items)
        assertEquals(3, entries.size); assertTrue(entries.all { it.date == "2026-12-21" && it.meal == Meal.Lunch && it.at == captured && it.source == FoodSource.PASTE && it.run == 0L })
        assertEquals(listOf("2026-12-21", Meal.Lunch), parsed.logged(ms("2026-12-23", "09:00")).let { listOf(it.date, it.meal) })
        // Health Connect gets it at the time it was captured
        assertEquals(Instant.ofEpochMilli(captured), foodTimes(entries[0], zone).second)
        assertEquals(Meal.Dinner, draftEntries(parsed, parsed.reading()!!.items, Meal.Dinner)[0].meal)
    }

    @Test fun `weights rescale the estimate, and the scale wins`() {
        val parsed = draft.parsed(readMeal(answer), FoodSource.PASTE)
        val items = parsed.reading()!!.items
        assertEquals(listOf(150.0, 80.0, 150.0), items.map { it.grams }); assertEquals(352.5, items[0].macros.kcal, 1e-9); assertEquals(37.5, items[0].macros.protein, 1e-9)
        // What was weighed is still known after being put aside and read again
        assertEquals(listOf(false, false, true), items.map { it.guessed }); assertEquals(listOf(Confidence.High, Confidence.Medium, Confidence.Low), items.map { it.confidence }); assertEquals("Braised pork, fat trimmed.", parsed.reading()!!.assumptions)
        // Correcting a weight later scales it again. A changed note doesn't touch the numbers.
        val heavier = parsed.described("2026-12-21", Meal.Lunch, MealWeights(200.0, 80.0, 60.0, "Fat trimmed"))
        assertEquals(470.0, heavier.reading()!!.items[0].macros.kcal, 1e-9); assertEquals(listOf("Your 60 g of soup or sauce isn't in the answer. Add it by hand, or try again."), heavier.reading()!!.warnings)
        assertEquals(parsed.answer, parsed.described("2026-12-20", Meal.Dinner, draft.weights.copy(note = "Extra lean")).answer)
        // Changes made while checking are kept, even against the scale, and half-typed rows aren't
        val mine = items.map { if (it.name == "Rice") it.withGrams(100.0) else it }.filter { it.name != "Bok Choy" }
        val edited = parsed.edited(mine)
        assertEquals(listOf("Pork Adobo" to 150.0, "Rice" to 100.0), edited.reading()!!.items.map { it.name to it.grams }); assertEquals(130.0, edited.reading()!!.items[1].macros.kcal, 1e-9)
        assertEquals(edited, edited.edited(mine + MealItem(9, "", MealPart.OTHER, 100.0, Macros(), Confidence.High))); assertEquals(edited, edited.edited(emptyList()))
    }

    @Test fun `unconfirmed drafts never count towards a day`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            val run = db.createStatement()
            run.execute("CREATE TABLE `SetEntry` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL)")
            (foodTables + syncTables).forEach { run.execute(it) }
            // The query the diary, dashboard, widgets and coach all use
            fun totals(): List<DayFood> = run.executeQuery("SELECT date, SUM(kcal) AS kcal, SUM(protein) AS protein, SUM(carbs) AS carbs, SUM(fat) AS fat, COUNT(*) AS items FROM FoodLogEntry GROUP BY date").let { r ->
                buildList { while (r.next()) add(DayFood(r.getString(1), r.getDouble(2), r.getDouble(3), r.getDouble(4), r.getDouble(5), r.getInt(6))) } }
            fun save(d: MealDraft) = db.prepareStatement("INSERT OR REPLACE INTO MealDraft (id, date, meal, photo, meatGrams, note, status, answer, createdAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)").apply {
                setLong(1, d.id); setString(2, d.date); setString(3, d.meal.name); setString(4, d.photo); setObject(5, d.meatGrams); setString(6, d.note); setString(7, d.status.name); setString(8, d.answer); setLong(9, d.createdAt) }.executeUpdate()
            save(draft); assertEquals(0, totals().size)
            // With no entries of its own, the day still belongs to Health Connect
            assertFalse(nutritionOn(totals().firstOrNull { it.date == draft.date }, Macros(1800.0)).fromFitDash)
            val parsed = draft.parsed(readMeal(answer), FoodSource.PASTE)
            save(parsed); assertEquals(0, totals().size)
            for (e in draftEntries(parsed, parsed.reading()!!.items)) db.prepareStatement("INSERT INTO FoodLogEntry (date, meal, name, brand, source, amount, unit, amountText, kcal, protein, carbs, fat, note, at, run) VALUES (?, ?, ?, '', 'PASTE', 1, 'GRAM', '', ?, ?, ?, ?, '', ?, 0)").apply {
                setString(1, e.date); setString(2, e.meal.name); setString(3, e.name); setDouble(4, e.kcal); setDouble(5, e.protein); setDouble(6, e.carbs); setDouble(7, e.fat); setLong(8, e.at) }.executeUpdate()
            save(parsed.logged(1))
            assertEquals(352.5 + 14 + 195, totals().single().kcal, 1e-6); assertEquals("2026-12-21", totals().single().date)
        }
        // Nothing about a draft goes to Health Connect either: only diary entries do
        assertEquals(0, foodsToSend(emptyList(), Instant.ofEpochMilli(captured), zone).size)
    }

    @Test fun `each prompt carries its own draft`() {
        val p = MealPromptBuilder.build(draft.weights, draft.meal)
        for (part in listOf("attached photo", "- Cooked meat: 150 g", "- Vegetables: 80 g", "Fat trimmed", "\"meal\":\"Lunch\"")) assertTrue(part, part in p)
        // Captured without a photo: the note has to do, and nothing talks about a picture
        val note = MealPromptBuilder.build(MealWeights(note = "Two eggs and toast"), Meal.Breakfast, photo = false)
        assertTrue("Two eggs and toast" in note && "no photo" in note); assertFalse(note.replace("I have no photo of this meal", "").contains("photo"))
        val second = MealDraft(9, "2026-12-22", Meal.Dinner, null, sauceGrams = 240.0, note = "Sinigang", createdAt = 2); val third = MealDraft(12, "2026-12-22", Meal.Snacks, "c.jpg", createdAt = 3)
        val all = batchPrompt(listOf(draft, second, third))
        for (part in listOf("3 separate meals", "Meal with id 5, lunch, photo 1:", "Meal with id 9, dinner, no photo", "- Soup or sauce: 240 g", "Meal with id 12, snacks, photo 2:", "{\"meals\":[{\"id\":5,")) assertTrue(part, part in all)
    }

    @Test fun `answers for several meals find their drafts`() {
        val other = MealDraft(9, "2026-12-22", Meal.Dinner, createdAt = 2)
        fun one(id: Int, body: String = answer) = body.replaceFirst("{", "{\"id\":$id,")
        val a = readBatch("Here you go:\n```json\n{\"meals\":[${one(9)},${one(5)}]}\n```", listOf(draft, other))
        assertEquals(setOf(9L, 5L), a.readings.keys); assertEquals(150.0, draft.parsed(a.readings.getValue(5), FoodSource.PASTE).reading()!!.items[0].grams, 0.0); assertEquals(120.0, other.parsed(a.readings.getValue(9), FoodSource.PASTE).reading()!!.items[0].grams, 0.0)
        // One bad meal doesn't hold back the other
        val half = readBatch("{\"meals\":[${one(5)},{\"id\":9,\"assumptions\":\"Too dark\",\"items\":[]}]}", listOf(draft, other))
        assertEquals(setOf(5L), half.readings.keys); assertTrue("Too dark" in half.problems.getValue(9))
        fun why(text: String) = try { readBatch(text, listOf(draft, other)); "" } catch (e: MealProblem) { e.message!! }
        for ((text, part) in listOf(answer to "no \"meals\"", "{\"meals\":[${one(7)}]}" to "isn't one of your drafts", "{\"meals\":[$answer]}" to "isn't one of your drafts", "{\"meals\":[${one(5)},${one(5)}]}" to "twice", "{\"meals\":[]}" to "no meals", "{\"meals\":[${one(5)}" to "stops partway")) assertTrue("${why(text)}", part in why(text))
        assertTrue("5, 9" in batchRepair("x", listOf(draft, other)))
    }

    @Test fun `only photos nobody needs are deleted`() {
        val now = 10_000_000_000L; val old = now - 3_600_000
        assertEquals(listOf("lost.jpg"), orphanPhotos(mapOf("a.jpg" to old, "lost.jpg" to old, "just-saved.jpg" to now - 1000), listOf("a.jpg"), now))
    }
}
