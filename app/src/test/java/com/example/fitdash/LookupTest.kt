package com.example.fitdash

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** From a barcode or a word to a food, through every database there is. */
class LookupTest {
    private val code = "0016000322622"
    private fun food(name: String, source: FoodSource = FoodSource.OFF, barcode: String? = code, id: String = "", protein: Double? = 10.0) = FoodItem(0, name, "", barcode, source, id, 100.0, protein, 5.0, 2.0)

    private class Fake(override val source: FoodSource, val state: SourceState = SourceState.Ready, val answer: suspend () -> Product?) : FoodSearchProvider {
        var asked = 0
        override fun state() = state
        override suspend fun search(query: String) = emptyList<FoodItem>()
        override suspend fun product(code: String): Product? { asked++; return answer() }
    }
    private fun known(name: String, source: FoodSource) = food(name, source).let { Product(it.name, it.brand, it) }

    // ---- Writing a number in every way ----

    @Test fun `zeros in front don't change a barcode`() {
        assertEquals(listOf("016000322622", "0016000322622", "00016000322622", "16000322622"), codeForms("016000322622"))
        assertEquals("the same whichever way it was scanned", codeForms("016000322622").toSet(), codeForms("0016000322622").toSet()); assertEquals(codeForms("16000322622").toSet(), codeForms("0 0016000 322622").toSet())
        assertEquals(listOf("96385074", "000096385074", "0000096385074", "00000096385074"), codeForms("96385074"))
        assertEquals(listOf("3017624010701", "03017624010701"), codeForms("3017624010701")); assertEquals(emptyList<String>(), codeForms("no code"))
        assertEquals("0016000322622", paddedCode("016000322622")); assertEquals("0016000322622", paddedCode("00016000322622")); assertEquals("96385074", paddedCode("96385074")); assertEquals("01234565", paddedCode("1234565"))
    }

    // ---- One source after the other ----

    @Test fun `the first with the numbers wins, and nobody after it is asked`() = runBlocking {
        val off = Fake(FoodSource.OFF) { known("From OFF", FoodSource.OFF) }
        val usda = Fake(FoodSource.USDA) { known("From USDA", FoodSource.USDA) }
        assertEquals("From OFF", FoodSearchRepository({ emptyList() }, listOf(off, usda)).barcode(code, emptyList()).product?.name); assertEquals(0, usda.asked)
    }

    @Test fun `a name without numbers goes on to the next source, and is kept if nobody has them`() = runBlocking {
        val half = Fake(FoodSource.OFF) { Product("Maple Granola", "Farm Boy", null) }
        val usda = Fake(FoodSource.USDA) { known("Granola, Maple", FoodSource.USDA) }
        assertNotNull(FoodSearchRepository({ emptyList() }, listOf(half, usda)).barcode(code, emptyList()).product?.food)
        var namesAsked = 0
        val names: suspend (String) -> Product? = { namesAsked++; Product("Shop Name", "", null) }
        val none = Fake(FoodSource.USDA) { null }
        assertEquals("Farm Boy", FoodSearchRepository({ emptyList() }, listOf(half, none), names = names).barcode(code, emptyList()).product?.brand); assertEquals("there's a name already", 0, namesAsked)
        val last = FoodSearchRepository({ emptyList() }, listOf(none), names = names).barcode(code, emptyList())
        assertEquals("Shop Name", last.product?.name); assertNull(last.product?.food); assertEquals(1, namesAsked)
        assertNull("nobody knows it at all", FoodSearchRepository({ emptyList() }, listOf(none)).barcode(code, emptyList()).product)
    }

    @Test fun `a slow source doesn't hold up the others`() = runBlocking {
        val hangs = Fake(FoodSource.OFF) { awaitCancellation() }
        val quick = Fake(FoodSource.USDA) { known("From USDA", FoodSource.USDA) }
        val late = Fake(FoodSource.FATSECRET) { delay(120); known("Late", FoodSource.FATSECRET) }
        val start = System.nanoTime()
        assertEquals("From USDA", FoodSearchRepository({ emptyList() }, listOf(hangs, quick), timeoutMs = 60_000, patienceMs = 30).barcode(code, emptyList()).product?.name)
        assertEquals("Late", FoodSearchRepository({ emptyList() }, listOf(hangs, late), timeoutMs = 60_000, patienceMs = 30).barcode(code, emptyList()).product?.name)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 10_000)
    }

    @Test fun `trouble is told apart from nobody knowing it`() = runBlocking {
        val down = Fake(FoodSource.OFF) { throw SourceProblem(SourceState.Failed) }
        val none = Fake(FoodSource.USDA) { null }
        val tired = Fake(FoodSource.USDA, SourceState.RateLimited) { null }
        val r = FoodSearchRepository({ emptyList() }, listOf(down, none)).barcode(code, emptyList())
        assertNull(r.product); assertEquals(mapOf(FoodSource.OFF to SourceState.Failed), r.troubles)
        for ((sources, why) in listOf(listOf(down) to SourceState.Failed, listOf(tired) to SourceState.RateLimited, listOf(Fake(FoodSource.OFF, SourceState.Off) { null }) to SourceState.Off, emptyList<FoodSearchProvider>() to SourceState.Off))
            try { FoodSearchRepository({ emptyList() }, sources).barcode(code, emptyList()); fail() } catch (e: SourceProblem) { assertEquals(why, e.state) }
        assertEquals("a source at its limit isn't asked", 0, tired.asked)
        assertEquals("even a source that breaks is only trouble", mapOf(FoodSource.OFF to SourceState.Failed), FoodSearchRepository({ emptyList() }, listOf(Fake(FoodSource.OFF) { error("not JSON") }, none)).barcode(code, emptyList()).troubles)
    }

    @Test fun `what was found before is there without a connection`() = runBlocking {
        val down = Fake(FoodSource.OFF) { throw SourceProblem(SourceState.Failed) }
        val saved = food("Cheerios").copy(id = 7)
        assertEquals(7L, FoodSearchRepository({ emptyList() }, listOf(down)).barcode("016000322622", listOf(saved)).product?.food?.id); assertEquals(0, down.asked)
    }

    // ---- USDA ----

    @Test fun `USDA works without a key, and with one that was pasted with spaces`() {
        assertEquals("DEMO_KEY", usdaKey("")); assertEquals("DEMO_KEY", usdaKey("  \n")); assertEquals("abc123", usdaKey(" abc123\n")); assertEquals("abc123", usdaKey("abc 123"))
    }

    @Test fun `USDA is asked with a list of kinds, and for a barcode in everything`() {
        val o = JSONObject(usdaRequest("cheddar cheese", listOf("Branded", "SR Legacy"), 25))
        assertEquals("cheddar cheese", o.getString("query")); assertEquals(25, o.getInt("pageSize")); assertEquals(listOf("Branded", "SR Legacy"), o.getJSONArray("dataType").let { a -> (0 until a.length()).map { a.getString(it) } })
        assertFalse("nothing that would drop a food for lacking one word", o.has("requireAllWords")); assertFalse(JSONObject(usdaRequest("x", emptyList(), 5)).has("dataType"))
    }

    @Test fun `of several USDA entries for one barcode the fullest and newest is taken`() {
        val all = listOf(food("Other", FoodSource.USDA, "00041196914825", "9"), food("Old", FoodSource.USDA, "016000322622", "100"), food("New", FoodSource.USDA, "00016000322622", "2000"), food("Bare", FoodSource.USDA, "16000322622", "3000", protein = null))
        assertEquals("New", usdaMatch(all, code)?.name); assertNull(usdaMatch(all.take(1), code))
    }

    @Test fun `a word that's still being typed finds foods, and loose matches only show when there's nothing better`() {
        val all = listOf(food("Chicken, broiler, breast, raw"), food("Turkey breast, sliced"), food("Rice, brown"))
        assertEquals(listOf("Chicken, broiler, breast, raw"), closest("chick bre", all).map { it.name })
        assertEquals("half of the words is the least", listOf("Chicken, broiler, breast, raw", "Turkey breast, sliced"), closest("smoked breast", all).map { it.name }); assertEquals(emptyList<String>(), closest("salmon", all).map { it.name })
    }

    // ---- Saying what's wrong ----

    @Test fun `a source that fails is mentioned, and one that's switched off isn't`() {
        assertNull(searchTrouble(mapOf(FoodSource.OFF to SourceState.Done, FoodSource.USDA to SourceState.Searching, FoodSource.FATSECRET to SourceState.KeyMissing), true)); assertNull(searchTrouble(mapOf(FoodSource.OFF to SourceState.Off), false))
        assertTrue("demo key" in searchTrouble(mapOf(FoodSource.USDA to SourceState.RateLimited), usdaKey = false)!!); assertFalse("demo key" in searchTrouble(mapOf(FoodSource.USDA to SourceState.RateLimited), usdaKey = true)!!)
        assertTrue("doesn't accept the key" in searchTrouble(mapOf(FoodSource.USDA to SourceState.Rejected), true)!!)
        val both = searchTrouble(mapOf(FoodSource.OFF to SourceState.Failed, FoodSource.USDA to SourceState.Slow), true)!!
        assertTrue(both, "Open Food Facts couldn't be reached" in both && "USDA took too long" in both)
    }

    // ---- Products without numbers ----

    @Test fun `Open Food Facts can know a product by name only`() {
        val p = offProduct("""{"code":"0064042000123","product":{"brands":"Selection","product_name":"","product_name_fr":"Biscuits à l'avoine","nutriments":{}},"status":1}""")!!
        assertEquals("Biscuits à l'avoine", p.name); assertEquals("Selection", p.brand); assertNull(p.food); assertNull(offProduct("""{"code":"1","product":{"nutriments":{}},"status":1}""")); assertNull(offProduct("""{"code":"1","status":0}"""))
    }

    @Test fun `UPCitemdb gives a name and a brand`() {
        val p = upcProduct("""{"code":"OK","total":1,"offset":0,"items":[{"ean":"0016000275287","title":"CHEERIOS - Honey Nut Cereal, 10.8 oz","upc":"016000275287","brand":"Cheerios","size":""}]}""")!!
        assertEquals("Honey Nut Cereal, 10.8 oz", p.name); assertEquals("Cheerios", p.brand); assertNull(p.food)
        assertNull(upcProduct("""{"code":"OK","total":0,"offset":0,"items":[]}""")); assertEquals("Pepsi", upcProduct("""{"items":[{"title":"Pepsi","brand":"Pepsi"}]}""")!!.name)
    }
}
