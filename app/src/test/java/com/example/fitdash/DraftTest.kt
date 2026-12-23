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

/** Meals measured against a hand or an object instead of a scale. */
class ReferenceTest {
    private val mine = PortionReferences(palm = "9 cm wide", thumb = "6 cm long", anchor = Anchor.CAN, size = "12 cm tall")
    private val card = MealReference(mapOf(Anchor.HAND to mine.sizeOf(Anchor.HAND), Anchor.CARD to mine.sizeOf(Anchor.CARD)), mapOf(MealPart.MEAT to "1.5 palms", MealPart.SAUCE to "about 2 thumbs, oily"))
    private val answer = """{"assumptions":"Sized against the card.","items":[
        {"name":"Pork Adobo","category":"meat","grams":130,"calories":305,"protein":32,"carbs":2,"fat":18,"confidence":"high","assumptions":"About 1.5 cards wide"},
        {"name":"Bok Choy","category":"veg","grams":90,"calories":15,"protein":1.4,"carbs":2,"fat":0.2,"confidence":"low","assumptions":"Partly hidden"}]}"""

    @Test fun `a draft keeps its reference as it was captured`() {
        val d = draftOf("2026-12-23", Meal.Lunch, "a.jpg", MealWeights(note = " Restaurant ", reference = card), 5)
        assertEquals(listOf(WeightBasis.REFERENCE_ESTIMATE, null, "Restaurant", DraftStatus.PENDING), listOf(d.basis, d.meatGrams, d.note, d.status))
        assertEquals(card, MealReference.read(d.reference)); assertEquals(card, d.weights.reference)
        assertEquals("palm: 9 cm wide; thumb: 6 cm long", card.anchors[Anchor.HAND]); assertEquals("85.6 × 54 mm", card.anchors[Anchor.CARD])
        assertEquals("Meat: 1.5 palms, soup or sauce: about 2 thumbs, oily, measured against your hand and a bank card", d.measured())
        // The scale and a reference are told apart, and a mix isn't called weighed
        assertEquals(WeightBasis.SCALE_GRAMS, draftOf("2026-12-23", Meal.Lunch, null, MealWeights(meat = 150.0), 5).basis); assertNull(draftOf("2026-12-23", Meal.Lunch, "a.jpg", MealWeights(), 5).basis)
        assertEquals(WeightBasis.REFERENCE_ESTIMATE, MealWeights(meat = 150.0, reference = card).basis)
        // Nothing, or something unreadable, is no reference at all
        for (text in listOf(null, "", "{}", "oops", MealReference().json())) assertNull(MealReference.read(text))
        assertEquals(mapOf(Anchor.CAN to "x"), MealReference.read("""{"anchors":[{"kind":"CAN","size":"x"},{"kind":"SPACESHIP","size":"y"}]}""")!!.anchors)
        // Your measurements survive a backup, and your own size only counts for the object it belongs to
        assertEquals(mine, portionReferences(mine.json())); assertEquals("12 cm tall", mine.sizeOf(Anchor.CAN)); assertEquals("85.6 × 54 mm", mine.sizeOf(Anchor.CARD)); assertEquals("", PortionReferences().sizeOf(Anchor.HAND))
    }

    @Test fun `the prompt measures against the hand or object`() {
        val p = MealPromptBuilder.build(MealWeights(reference = card), Meal.Lunch)
        for (part in listOf("I had no kitchen scale", "- In the photo for scale: my hand (palm: 9 cm wide; thumb: 6 cm long)", "- In the photo for scale: a bank card (85.6 × 54 mm)", "- Cooked meat: 1.5 palms", "- Soup or sauce: about 2 thumbs, oily",
            "Measure each food against the reference first", "never use \"high\" confidence", "name the reference you used", "\"confidence\":\"high|medium|low\",\"assumptions\":\"\"")) assertTrue(part, part in p)
        assertFalse("These weights are exact" in p || "judge every weight" in p)
        // Part on the scale, part by reference: the scale stays exact and its part isn't estimated a second time
        val both = MealPromptBuilder.build(MealWeights(meat = 150.0, reference = card), Meal.Lunch)
        assertTrue("- Cooked meat: 150 g" in both && "These weights are exact" in both && "I couldn't weigh everything" in both && "- Soup or sauce: about 2 thumbs, oily" in both); assertFalse("1.5 palms" in both || "I didn't weigh any" in both)
        // A hand nobody measured, an object of your own, and no photo to measure in
        assertTrue("which I haven't measured" in MealPromptBuilder.build(MealWeights(reference = MealReference(mapOf(Anchor.HAND to ""))), Meal.Lunch))
        val bowl = MealReference(mapOf(Anchor.OTHER to "Blue bowl, 15 cm across")); assertTrue("- In the photo for scale: Blue bowl, 15 cm across" in MealPromptBuilder.build(MealWeights(reference = bowl), Meal.Lunch)); assertEquals("Blue bowl", bowl.names())
        val blind = MealPromptBuilder.build(MealWeights(reference = card), Meal.Lunch, photo = false); assertTrue("- My hand: palm: 9 cm wide" in blind); assertFalse("In the photo" in blind || "bank card" in blind)
        // Without a reference the prompt is what it was
        assertFalse("reference" in MealPromptBuilder.build(MealWeights(meat = 150.0), Meal.Lunch))
        val all = batchPrompt(listOf(draftOf("2026-12-23", Meal.Lunch, "a.jpg", MealWeights(reference = card), 5).copy(id = 3), MealDraft(4, "2026-12-23", Meal.Dinner, "b.jpg", meatGrams = 90.0, createdAt = 6)))
        assertTrue("a bank card (85.6 × 54 mm)" in all && "- Cooked meat: 90 g" in all && "\"assumptions\":\"\"}" in all)
    }

    @Test fun `the badge and confidence reach the diary`() {
        val d = draftOf("2026-12-23", Meal.Lunch, "a.jpg", MealWeights(reference = card), 5).copy(id = 3).parsed(readMeal(answer), FoodSource.PHOTO)
        val items = d.reading()!!.items
        // "High" for something that was never on a scale is brought down
        assertEquals(listOf(Confidence.Medium, Confidence.Low), items.map { it.confidence }); assertTrue(items.all { it.basis == WeightBasis.REFERENCE_ESTIMATE && !it.guessed }); assertEquals("About 1.5 cards wide", items[0].assumptions); assertEquals(130.0, items[0].grams, 0.0)
        val e = draftEntries(d, items)
        assertEquals(listOf(WeightBasis.REFERENCE_ESTIMATE to Confidence.Medium, WeightBasis.REFERENCE_ESTIMATE to Confidence.Low), e.map { it.basis to it.confidence }); assertEquals("Gemini Photo", e[0].source.label); assertEquals("About 1.5 cards wide", e[0].note)
        // Copying it to another day doesn't make it more certain, and correcting the grams scales the rest
        assertEquals(WeightBasis.REFERENCE_ESTIMATE, copyEntries(e, "2026-12-24", null, 9)[0].basis); assertEquals(610.0, items[0].withGrams(260.0).macros.kcal, 1e-9); assertEquals(WeightBasis.REFERENCE_ESTIMATE, items[0].withGrams(260.0).basis)
        // Mixed: the weighed part is weighed, the rest is an estimate
        val mixed = holdToScale(readMeal(answer), MealWeights(meat = 150.0, reference = card)).items
        assertEquals(listOf(WeightBasis.SCALE_GRAMS to Confidence.High, WeightBasis.REFERENCE_ESTIMATE to Confidence.Low), mixed.map { it.basis to it.confidence }); assertEquals(150.0, mixed[0].grams, 0.0)
        // Neither a scale nor a reference: by eye, which is its own thing. A row typed by hand is none of them.
        assertTrue(holdToScale(readMeal(answer), MealWeights()).items.all { it.basis == null && it.guessed })
        val typed = MealItem(9, "Rice", MealPart.OTHER, 100.0, Macros(130.0, 2.7, 28.0, 0.3), Confidence.High, typed = true)
        val kept = d.edited(items + typed).reading()!!.items.last(); assertTrue(kept.typed && kept.basis == null && !kept.guessed); assertNull(draftEntries(d, listOf(kept))[0].confidence)
        // Weighing the meat after all changes that part only
        val later = d.described("2026-12-23", Meal.Lunch, MealWeights(meat = 160.0, reference = card))
        assertEquals(listOf(WeightBasis.SCALE_GRAMS, WeightBasis.REFERENCE_ESTIMATE), later.reading()!!.items.map { it.basis }); assertEquals(160.0, later.reading()!!.items[0].grams, 1e-9)
    }

    @Test fun `every way a camera can hold a picture ends upright`() {
        // Follows the top-left pixel of a picture 4 wide and 3 high, against what the EXIF standard says is up
        fun turned(o: Int): Pair<Int, Int> {
            val (degrees, mirror) = upright(o)
            var x = 0; var y = 0; var w = 4; var h = 3
            repeat(degrees / 90) { val nx = h - 1 - y; y = x; x = nx; w = h.also { h = w } }
            return (if (mirror) w - 1 - x else x) to y
        }
        assertEquals(listOf(0 to 0, 3 to 0, 3 to 2, 0 to 2, 0 to 0, 2 to 0, 2 to 3, 0 to 3), (1..8).map { turned(it) }); assertEquals(0 to false, upright(0))
    }
}
