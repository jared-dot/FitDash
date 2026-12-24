package com.example.fitdash

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Pasted AI answers, barcodes, and the camera's light. */
class CaptureTest {
    private val answer = """{"meal":"Lunch","assumptions":"Braised pork, no rice.","items":[{"name":"Pork Adobo","category":"meat","grams":120,"calories":282,"protein":30,"carbs":2,"fat":17,"confidence":"high"},{"name":"Bok Choy","category":"veg","grams":80,"calories":14,"protein":1.2,"carbs":2,"fat":0.2,"confidence":"medium"}]}"""
    private fun names(text: String) = readMeal(text).items.map { it.name }
    private fun why(what: () -> Unit): String = try { what(); "" } catch (e: MealProblem) { e.message!! }
    private val both = listOf("Pork Adobo", "Bok Choy")

    // ---- What copy buttons give ----

    @Test fun `an answer is found in whatever surrounds it`() {
        val curly = answer.replace("\"", "”").replace("{”", "{“").replace(",”", ",“").replace(":”", ":“")
        for ((what, text) in mapOf(
            "plain" to answer, "fence" to "```json\n$answer\n```", "fence without a language" to "```\n$answer\n```", "fence that never closes" to "```json\n$answer",
            "prose" to "Sure! Here's your {meal} estimate [based on the photo]:\n\n$answer\n\nWant me to add {rice}? See [this](https://x.y).",
            "curly quotes" to curly, "curly quotes in prose and fences" to "“Here you go”\n```json\n$curly\n```", "low quotes" to answer.replace("\"name\"", "„name“"),
            "byte order mark" to "\uFEFF$answer", "zero width characters" to answer.replace(",", ",\u200B").replace("{", "{\u2060"), "hard spaces" to answer.replace(":", ":\u00A0"),
            "trailing commas" to answer.replace("}]", "},\n]").replace("]}", "],}"), "Windows line ends" to answer.replace(",", ",\r\n"),
            "single quotes" to answer.replace("\"", "'"), "escaped twice" to answer.replace("\"", "\\\""), "HTML entities" to answer.replace("\"", "&quot;"), "comments" to answer.replace("\"items\"", "// the foods\n/* two */ \"items\""),
            "Markdown escapes" to answer.replace("no rice", "no\\_rice \\*at all\\*"), "a line break in a text" to answer.replace("Braised pork, no", "Braised\npork, no"),
            "wrapped in a list" to "[$answer]", "only the list" to answer.substring(answer.indexOf("[{"), answer.lastIndexOf("]") + 1), "one more object around it" to "{\"result\":$answer}", "as one meal of several" to "{\"meals\":[$answer]}",
            "corrected at the end" to answer.replace("Pork Adobo", "Beef") + "\nSorry, that's pork:\n" + answer, "together with the prompt" to MealPromptBuilder.build(MealWeights(150.0), Meal.Lunch) + "\n\n" + answer))
            assertEquals(what, both, try { names(text) } catch (e: MealProblem) { listOf(e.message) })
        // Quotes and brackets inside a text are part of it
        assertEquals("Tita's \"special\" {hot} soup", names(answer.replace("Pork Adobo", "Tita’s \\\"special\\\" {hot} soup").replace('’', '\''))[0])
        assertEquals("Lola’s “best” adobo", names(answer.replace("Pork Adobo", "Lola’s “best” adobo"))[0])
        assertEquals("Fries, 5\" long", names(answer.replace("Pork Adobo", "Fries, 5\" long"))[0])
    }

    @Test fun `what can't be read is explained and never guessed`() {
        for ((text, part) in listOf("" to "nothing here", "\u200B \n" to "nothing here", "I can't see a photo {sorry}." to "no JSON", answer.dropLast(40) to "stops partway", "```json\n" + answer.take(120) + "\n```" to "stops partway",
            answer.replace("\"grams\":120", "\"grams\" 120") to "no grams", answer.replace("120,", "120 ") to "mistake", "{\"foods\":3}" to "no \"items\"", MealPromptBuilder.build(MealWeights(), Meal.Lunch) to "prompt itself", answer.replace("282", "null") to "no calories"))
            assertTrue("$part <- ${why { readMeal(text) }}", part in why { readMeal(text) })
    }

    @Test fun `Sanitize and Retry repairs what it can`() {
        val single = answer.replace("\"", "'"); val bare = answer.replace(Regex("\"(\\w+)\":"), "$1:"); val gaps = answer.replace("},{", "} {").replace("\"high\"", "\"high\"").replace("120,", "120 ")
        for ((what, text) in mapOf("single quotes" to single, "names without quotes" to bare, "missing commas" to gaps, "Python" to answer.replace("\"meal\":\"Lunch\"", "\"meal\":None,\"done\":True"), "already fine" to answer)) {
            if (what == "missing commas") assertTrue(what, why { readMeal(text) }.isNotEmpty())
            val clean = sanitizeMeal(text); assertEquals(what, both, names(clean)); assertEquals(what, 282.0, readMeal(clean).items[0].macros.kcal, 0.0); assertFalse(readMeal(clean).cutOff)
            // Repairing the result again changes nothing
            assertEquals(readMeal(clean), readMeal(sanitizeMeal(clean)))
        }
        // Cut off in the second food: the first is complete and kept, nothing is made up, and it says so from then on
        val cut = readMeal(sanitizeMeal("Here:\n```json\n" + answer.substring(0, answer.indexOf("Bok") + 30)))
        assertEquals(listOf("Pork Adobo"), cut.items.map { it.name }); assertEquals(listOf(CUT_OFF), cut.warnings)
        val draft = MealDraft(1, "2026-12-23", Meal.Lunch, createdAt = 1).parsed(cut, FoodSource.PASTE); assertEquals(listOf(CUT_OFF), draft.reading()!!.warnings); assertEquals(listOf(CUT_OFF), draft.edited(cut.items).reading()!!.warnings)
        // Of several meals only whole ones are kept
        val batch = "{\"meals\":[${answer.replaceFirst("{", "{\"id\":4,")},${answer.replaceFirst("{", "{\"id\":5,").dropLast(60)}"
        assertEquals(setOf(4L), readBatch(sanitizeMeal(batch), listOf(4L, 5L).map { MealDraft(it, "2026-12-23", Meal.Lunch, createdAt = 1) }).readings.keys)
        for (hopeless in listOf("", "I can't help with that.", answer.take(60), MealPromptBuilder.build(MealWeights(), Meal.Lunch))) assertTrue(why { sanitizeMeal(hopeless) }.contains("nothing in it that can be repaired"))
    }

    @Test fun `the inspector shows what was really pasted`() {
        val text = "\uFEFF“Hi”\u200B```json\n{}\n```"
        assertEquals("20 characters, 2 of them invisible, 2 curly quotes, Markdown fences", rawFacts(text)); assertEquals("⟨U+FEFF⟩“Hi”⟨U+200B⟩```json\n{}\n```", rawMarked(text))
        assertEquals("a b", rawPreview("a\n\n b")); assertTrue(rawPreview("x".repeat(500) + "end").let { it.length < 180 && it.endsWith("end") && " … " in it })
    }

    @Test fun `prompts are plain text`() {
        val r = MealReference(mapOf(Anchor.HAND to "palm: 9 cm", Anchor.CARD to "85.6 × 54 mm"), mapOf(MealPart.MEAT to "1 palm"))
        for (p in listOf(MealPromptBuilder.build(MealWeights(150.0, note = "Lola's \"adobo\""), Meal.Dinner), MealPromptBuilder.build(MealWeights(reference = r), Meal.Lunch), MealPromptBuilder.repair("x"), batchPrompt(listOf(MealDraft(3, "2026-12-23", Meal.Lunch, createdAt = 1))))) {
            assertFalse(p, '\\' in p || "&quot;" in p || "```" in p || '“' in p || "\$" in p || '\u200B' in p); assertEquals(p, visibleText(p)); assertTrue(p.length in 100..6000)
        }
    }

    // ---- Barcodes ----

    @Test fun `check digits catch typos in every kind of code`() {
        for (good in listOf("3017624010701", "96385074", "016000322622", "036632038258", "00016000322622")) assertTrue(good, checkDigitFits(good))
        for (bad in listOf("3017624010702", "3017624017001", "96385075", "123", "", "30176240107O1", "0360002914521234")) assertFalse(bad, checkDigitFits(bad))
        assertEquals("3017624010701", productCode("3017624010701", CodeKind.EAN_13)); assertNull(productCode("3017624010702", CodeKind.EAN_13)); assertEquals("96385074", productCode("96385074", CodeKind.EAN_8)); assertEquals("016000322622", productCode("016000322622", CodeKind.UPC_A))
    }

    @Test fun `short UPC-E codes are looked up by their long number`() {
        for ((short, long) in listOf("04252614" to "042100005264", "01234505" to "012000003455", "01234531" to "012300000451", "01234543" to "012340000053", "01234565" to "012345000065")) assertEquals(short, long, expandUpcE(short))
        assertEquals("042100005264", productCode("04252614", CodeKind.UPC_E)); assertEquals("042100005264", productCode("042100005264", CodeKind.UPC_E))
        assertNull(expandUpcE("04252615")); assertNull(expandUpcE("24252614")); assertNull(expandUpcE("0425261"))
        // Typed by hand, the eight digits could be either kind, and the middle six are enough
        assertEquals(listOf("96385074"), typedCodes("9638 5074")); assertEquals(listOf("042100005264"), typedCodes("0 425261 4")); assertEquals(listOf("042100005264"), typedCodes("425261")); assertEquals(emptyList<String>(), typedCodes("3017624010702")); assertEquals(emptyList<String>(), typedCodes("12345"))
        // The same product under its short, long and padded number is one food
        assertEquals(1, setOf(barcodeKey("042100005264"), barcodeKey("0042100005264"), barcodeKey(expandUpcE("04252614"))).size)
        val saved = FoodItem(id = 4, name = "Pepsi", barcode = "0042100005264", source = FoodSource.OFF, kcal = 42.0, protein = 0.0, carbs = 11.0, fat = 0.0)
        // Already on this phone, so nothing is asked and no connection is needed
        val none = object : FoodSearchProvider { override val source = FoodSource.OFF; override fun state() = SourceState.Ready; override suspend fun search(query: String) = emptyList<FoodItem>(); override suspend fun barcode(code: String): FoodItem? = throw SourceProblem(SourceState.Failed) }
        runBlocking {
            val repo = FoodSearchRepository({ emptyList() }, listOf(none))
            assertEquals("Pepsi", repo.barcode(typedCodes("04252614").first(), listOf(saved)).product?.name)
            try { repo.barcode("96385074", listOf(saved)); fail() } catch (e: SourceProblem) { assertTrue("still scan offline" in lookupTrouble(e.state)) }
        }
        for (s in SourceState.entries) assertTrue(lookupTrouble(s).length > 20)
    }

    @Test fun `one product is taken once`() {
        var now = 0L
        val lock = ScanLock(1500) { now }
        // Read twice in a row before it counts, and a flicker of another code starts over
        assertFalse(lock.offer("A")); assertFalse(lock.offer("B")); assertFalse(lock.offer("A")); assertTrue(lock.offer("A"))
        // Locked while it's looked up, whatever the camera sees
        assertTrue(lock.locked); repeat(5) { assertFalse(lock.offer("A")); assertFalse(lock.offer("C")) }
        lock.release()
        // The same one stays out for 1.5 seconds, because it's still in front of the camera. Another product doesn't have to wait.
        now = 1000; assertFalse(lock.offer("A")); assertFalse(lock.offer("A")); assertFalse(lock.offer("C")); assertTrue(lock.offer("C")); lock.release()
        now = 3000; assertFalse(lock.offer("C")); assertTrue(lock.offer("C"))
    }

    @Test fun `every camera frame is given back exactly once`() {
        val closed = mutableListOf<Int>(); val found = mutableListOf<String>()
        val lock = ScanLock(); var pending: (() -> Unit)? = null
        val gate = FrameGate<Int>(lock, { frame, codes, done -> when (frame) {
            1, 2 -> { codes(listOf("3017624010701")); done() }
            // Nothing in the picture, reading fails before it starts, fails later, or finishes twice
            4 -> { codes(emptyList()); done() }; 5 -> error("reader is closed"); 6 -> pending = done; 7 -> { done(); done() }; 8 -> { done(); error("too late") }
            else -> error("asked while locked") } }, { closed += it }, { found += it })
        gate.frame(1); gate.frame(2); assertEquals(listOf(1, 2), closed); assertEquals(listOf("3017624010701"), found)
        // While the product is looked up, frames go straight back without being read
        gate.frame(3); assertEquals(listOf(1, 2, 3), closed)
        lock.release(); listOf(4, 5, 7, 8, 6).forEach { gate.frame(it) }
        assertEquals(listOf(1, 2, 3, 4, 5, 7, 8), closed); pending!!(); assertEquals(listOf(1, 2, 3, 4, 5, 7, 8, 6), closed); assertEquals(1, found.size)
    }

    @Test fun `permission leads to the right button`() {
        assertEquals(CameraAccess.ASK, cameraAccess(granted = false, asked = false, wantsReason = false)); assertEquals(CameraAccess.DENIED, cameraAccess(granted = false, asked = true, wantsReason = true))
        assertEquals(CameraAccess.BLOCKED, cameraAccess(granted = false, asked = true, wantsReason = false)); assertEquals(CameraAccess.GRANTED, cameraAccess(granted = true, asked = true, wantsReason = false))
    }

    // ---- The light ----

    private class Lamp(override val exists: Boolean) : Flash { val calls = mutableListOf<Boolean>(); override fun turn(on: Boolean) { calls += on } }

    @Test fun `the light's button shows what the camera reports`() {
        val torch = Torch(); val lamp = Lamp(true)
        assertEquals(TorchLook.WAITING, torch.look); torch.toggle(); torch.attach(lamp); assertEquals(TorchLook.OFF, torch.look); assertEquals(emptyList<Boolean>(), lamp.calls)
        // Asked for, but not on until the camera says so
        torch.toggle(); assertEquals(listOf(true), lamp.calls); assertEquals(TorchLook.OFF, torch.look); torch.reported(true); assertEquals(TorchLook.ON, torch.look)
        torch.toggle(); assertEquals(listOf(true, false), lamp.calls); torch.reported(false); assertEquals(TorchLook.OFF, torch.look)
        // Turned off by the phone itself, such as when it gets hot
        torch.toggle(); torch.reported(true); torch.reported(false); assertEquals(TorchLook.OFF, torch.look); torch.toggle(); assertEquals(true, lamp.calls.last())
    }

    @Test fun `a camera without a flash says so and is left alone`() {
        val torch = Torch(); val lamp = Lamp(false)
        torch.attach(lamp); assertEquals(TorchLook.NONE, torch.look); assertEquals("No flash", torch.look.label)
        torch.toggle(); torch.reported(true); torch.off(); torch.detach(); assertEquals(emptyList<Boolean>(), lamp.calls); assertEquals(TorchLook.WAITING, torch.look)
    }

    @Test fun `the light never stays on behind you`() {
        val torch = Torch(); val lamp = Lamp(true)
        // Leaving the app, once with the light on and once right after asking, before it was reported
        torch.attach(lamp); torch.toggle(); torch.reported(true); torch.off(); assertEquals(false, lamp.calls.last()); torch.reported(false)
        torch.toggle(); torch.off(); assertEquals(listOf(true, false, true, false), lamp.calls); torch.off(); assertEquals(4, lamp.calls.size)
        // Leaving the screen always turns it off, and a late report from the old camera changes nothing
        torch.toggle(); torch.reported(true); torch.detach(); assertEquals(false, lamp.calls.last()); torch.reported(true); assertEquals(TorchLook.WAITING, torch.look)
        val n = lamp.calls.size; torch.toggle(); torch.off(); assertEquals(n, lamp.calls.size)
    }

    @Test fun `a double tap counts once`() {
        var now = 0L
        val taps = TapGuard(700) { now }
        assertTrue(taps.pass("Rice")); now = 120; assertFalse(taps.pass("Rice")); assertTrue(taps.pass("Egg")); now = 300; assertTrue(taps.pass("Rice")); now = 1100; assertTrue(taps.pass("Rice"))
    }
}
