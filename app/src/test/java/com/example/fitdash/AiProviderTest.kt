package com.example.fitdash

import java.net.ServerSocket
import java.net.SocketException
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AiProviderTest {
    /** A tiny server that gives these answers in order, and keeps what it was sent. */
    private class Server(private vararg val answers: Pair<Int, String>) : AutoCloseable {
        private val socket = ServerSocket(0)
        val asked = mutableListOf<Pair<String, String>>()
        val url get() = "http://127.0.0.1:${socket.localPort}/v1/"
        init {
            thread(isDaemon = true) {
                try {
                    for ((code, body) in answers) socket.accept().use { s ->
                        val from = s.getInputStream()
                        val head = StringBuilder()
                        while (!head.endsWith("\r\n\r\n")) { val b = from.read(); if (b < 0) break; head.append(b.toChar()) }
                        val size = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                        val sent = String(from.readNBytes(size))
                        synchronized(asked) { asked += head.toString() to sent }
                        val bytes = body.toByteArray()
                        s.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray() + bytes); flush() }
                    }
                } catch (e: SocketException) { /* closed */ }
            }
        }
        override fun close() = socket.close()
    }

    private val meal = """{"assumptions":"Braised","items":[{"name":"Pork Adobo","category":"meat","grams":120,"calories":282,"protein":30,"carbs":2,"fat":17,"confidence":"high","assumptions":""}]}"""
    private fun says(text: String) = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", text)))).toString()
    private fun config(p: AiProviderPreset, url: String, key: String = "k") = AiConfig(p, url, p.model.ifEmpty { "m" }, key)
    private fun trouble(run: suspend () -> Unit): AiProblem = try { runBlocking { run() }; throw AssertionError("nothing went wrong") } catch (e: AiProblem) { e }

    @Test fun `every way of writing an address leads to the same place`() {
        val gemini = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
        assertEquals(gemini, chatUrl(AiProviderPreset.GEMINI.url))
        assertEquals("https://openrouter.ai/api/v1/chat/completions", chatUrl(AiProviderPreset.OPENROUTER.url))
        assertEquals("https://api.groq.com/openai/v1/chat/completions", chatUrl(AiProviderPreset.GROQ.url))
        for (s in listOf("https://api.groq.com/openai/v1", " https://api.groq.com/openai/v1// ", "api.groq.com/openai/v1/", "https://api.groq.com/openai/v1/chat/completions", "https://api.groq.com/openai/v1/models"))
            assertEquals(s, "https://api.groq.com/openai/v1/chat/completions", chatUrl(s))
        for (s in listOf("http://100.101.102.103:11434/v1/", "http://100.101.102.103:11434", "100.101.102.103:11434", "http://100.101.102.103:11434/v1/chat/completions"))
            assertEquals(s, "http://100.101.102.103:11434/v1/chat/completions", chatUrl(s))
        assertEquals("http://my-pc:11434/v1/chat/completions", chatUrl("my-pc:11434"))
        assertEquals("http://box.tail1234.ts.net:11434/v1/chat/completions", chatUrl("http://box.tail1234.ts.net:11434/"))
    }

    @Test fun `plain http stays inside your own network`() {
        for (s in listOf("", "   ", "ftp://example.com", "https://", "http://example.com/v1", "http://8.8.8.8/v1", "http://100.200.1.1/v1", "not an address")) assertEquals(s, AiTrouble.BAD_URL, trouble { chatUrl(s) }.kind)
        for (h in listOf("10.0.0.5", "192.168.1.20", "172.16.0.1", "172.31.255.1", "100.64.0.1", "100.127.9.9", "127.0.0.1", "localhost", "nas.local", "pc")) assertTrue(h, isPrivateHost(h))
        for (h in listOf("172.32.0.1", "100.128.0.1", "193.168.1.1", "example.com", "openrouter.ai", "10.example.com")) assertFalse(h, isPrivateHost(h))
    }

    @Test fun `the photo goes along as a data url and the answer has to fit the schema`() {
        val r = chatRequest("qwen/qwen3.8-27b", "Estimate this", listOf("QUJD"), mealSchema())
        assertEquals("qwen/qwen3.8-27b", r.getString("model"))
        val m = r.getJSONArray("messages").getJSONObject(0)
        assertEquals("user", m.getString("role"))
        val parts = m.getJSONArray("content")
        assertEquals("text", parts.getJSONObject(0).getString("type")); assertEquals("Estimate this", parts.getJSONObject(0).getString("text"))
        assertEquals("image_url", parts.getJSONObject(1).getString("type")); assertEquals("data:image/jpeg;base64,QUJD", parts.getJSONObject(1).getJSONObject("image_url").getString("url"))
        val schema = r.getJSONObject("response_format").getJSONObject("json_schema").getJSONObject("schema")
        assertEquals("json_schema", r.getJSONObject("response_format").getString("type"))
        assertFalse(schema.getBoolean("additionalProperties"))
        assertTrue(schema.getJSONObject("properties").has("items"))
        assertFalse("not every server knows limits", schema.toString().contains("minimum"))
        // Without a photo it's plain text, which text-only models take
        assertEquals("the meal, its other angles and what was left of it, in that order", listOf("data:image/jpeg;base64,QUJD", "data:image/jpeg;base64,MjI=", "data:image/jpeg;base64,WFla"), chatRequest("m", "p", Shots("QUJD", listOf("MjI="), "WFla").all, null).getJSONArray("messages").getJSONObject(0).getJSONArray("content").let { c -> (1 until c.length()).map { c.getJSONObject(it).getJSONObject("image_url").getString("url") } })
        val plain = chatRequest("openai/gpt-oss-120b", "Estimate this", emptyList(), null)
        assertEquals("Estimate this", plain.getJSONArray("messages").getJSONObject(0).get("content")); assertFalse(plain.has("response_format"))
    }

    @Test fun `the prompt carries the scale weights and the references`() {
        val scale = MealPromptBuilder.build(MealWeights(meat = 150.0, note = "adobo"), null, eachAssumes = true, photo = true)
        assertTrue(scale, "150" in scale && "adobo" in scale)
        Server(200 to says(meal)).use { s ->
            runBlocking { AiClient.ask(config(AiProviderPreset.GROQ, s.url, "secret-key"), scale, listOf("QUJD"), mealSchema()) }
            val (head, body) = s.asked.single()
            assertTrue(head, head.startsWith("POST /v1/chat/completions ")); assertTrue(head, "Authorization: Bearer secret-key" in head)
            assertFalse("the key is only in its header", "secret-key" in body)
            assertEquals(scale, JSONObject(body).getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("text"))
        }
    }

    @Test fun `ollama needs no key and gets no header for it`() {
        assertFalse(chatHeaders("").containsKey("Authorization")); assertFalse(chatHeaders("  ").containsKey("Authorization")); assertEquals("Bearer abc", chatHeaders(" abc ")["Authorization"])
        assertTrue(config(AiProviderPreset.OLLAMA, "http://100.64.1.2:11434/v1/", "").ready)
        assertFalse("without an address there's nothing to ask", config(AiProviderPreset.OLLAMA, "", "").ready)
        assertFalse(config(AiProviderPreset.GEMINI, AiProviderPreset.GEMINI.url, " ").ready)
        Server(200 to says("OK")).use { s ->
            assertEquals("OK", runBlocking { AiClient.ask(config(AiProviderPreset.OLLAMA, s.url, ""), "Reply with OK") })
            assertFalse(s.asked.single().first.contains("authorization", ignoreCase = true))
        }
    }

    @Test fun `a server that knows no schemas is asked again without one`() {
        Server(400 to """{"error":{"message":"response_format is not supported"}}""", 200 to says(meal)).use { s ->
            assertEquals(1, readMeal(runBlocking { AiClient.ask(config(AiProviderPreset.OPENROUTER, s.url), "p", listOf("QUJD"), mealSchema()) }).items.size)
            assertEquals(listOf(true, false), s.asked.map { JSONObject(it.second).has("response_format") })
        }
        // A wrong key isn't tried twice
        Server(401 to "{}", 200 to says(meal)).use { s -> assertEquals(AiTrouble.BAD_KEY, trouble { AiClient.ask(config(AiProviderPreset.OPENROUTER, s.url), "p", emptyList(), mealSchema()) }.kind); assertEquals(1, s.asked.size) }
    }

    private fun photosIn(body: String): Int = JSONObject(body).getJSONArray("messages").getJSONObject(0).get("content").let { c -> if (c is org.json.JSONArray) c.length() - 1 else 0 }
    private fun question(s: Shots) = MealPromptBuilder.build(MealWeights(), null, eachAssumes = true, photo = s.meal != null, angles = s.angles.size)
    private fun estimate(s: Server, shots: Shots, preset: AiProviderPreset = AiProviderPreset.OPENROUTER) = runBlocking { withFewer(preset.short, shots) { x -> readMeal(AiClient.ask(config(preset, s.url), question(x), x.all, mealSchema())) } }

    @Test fun `a model that won't take several photos is asked again with the first, and the answer says so`() {
        val three = Shots("QUJD", listOf("MjI=", "MzM="))
        // As vLLM and Groq put it, as Ollama does, wrapped in a good answer by OpenRouter, and as too much at once
        for (refusal in listOf(400 to """{"error":{"message":"At most 1 image(s) may be provided in one request."}}""", 500 to """{"error":"vision model only supports a single image per message"}""",
            200 to """{"error":{"code":400,"message":"Provider returned error: too many images"}}""", 413 to "Request too large")) Server(refusal, 200 to says(meal)).use { s ->
            val r = estimate(s, three)
            assertEquals(refusal.second, listOf(3, 1), s.asked.map { photosIn(it.second) })
            // The question fits the pictures that are really there
            assertTrue("3 attached photos" in s.asked[0].second); assertTrue("Look at the attached photo of my meal" in s.asked[1].second && "same meal at the same time" !in s.asked[1].second)
            assertTrue(r.warnings.single(), "didn't take 3 photos at once" in r.warnings.single() && "OpenRouter" in r.warnings.single())
            // It's still said when the meal is checked later, and after changes
            val kept = MealDraft(1, "2026-12-24", Meal.Lunch, "a.jpg", createdAt = 1).parsed(r, FoodSource.OPENROUTER)
            assertEquals(r.warnings, kept.reading()!!.warnings); assertEquals(r.warnings, kept.edited(kept.reading()!!.items).reading()!!.warnings)
        }
        // When all goes well there's one question and nothing to say
        Server(200 to says(meal)).use { s -> val r = estimate(s, three); assertEquals(listOf(3), s.asked.map { photosIn(it.second) }); assertTrue(r.warnings.isEmpty()); assertNull(r.notice) }
    }

    @Test fun `fewer photos are only tried when the photos were the trouble`() {
        val two = Shots("QUJD", listOf("MjI="))
        Server(401 to "{}", 200 to says(meal)).use { s -> assertEquals(AiTrouble.BAD_KEY, trouble { estimate(s, two) }.kind); assertEquals(1, s.asked.size) }
        Server(429 to "{}", 200 to says(meal)).use { s -> assertEquals(AiTrouble.RATE_LIMITED, trouble { estimate(s, two) }.kind); assertEquals(1, s.asked.size) }
        val blind = 400 to """{"error":{"message":"this model does not support image input"}}"""
        Server(blind, blind).use { s -> val e = trouble { estimate(s, two) }; assertEquals(AiTrouble.BLIND, e.kind); assertTrue("can't read photos" in e.message!!); assertEquals(2, s.asked.size) }
        Server(blind, 200 to says(meal)).use { s -> assertEquals("one photo is never sent twice", AiTrouble.BLIND, trouble { estimate(s, Shots("QUJD")) }.kind); assertEquals(1, s.asked.size) }
        assertEquals(listOf("QUJD"), Shots("QUJD", listOf("MjI="), "WFla").first.all); assertEquals(listOf("WFla"), Shots(null, after = "WFla").first.all)
        assertEquals(400, hiddenProblem("""{"error":{"code":400}}""")); assertEquals(502, hiddenProblem("""{"error":{"code":"x"}}""")); assertNull(hiddenProblem(says(meal))); assertNull(hiddenProblem("oops"))
    }

    @Test fun `each status has its own label`() {
        fun kind(code: Int, body: String = "{}") = chatProblem(code, body, "Groq").kind
        assertEquals("401 Bad Key", kind(401).label); assertEquals(AiTrouble.BAD_KEY, kind(400, """{"error":{"message":"API key not valid. Please pass a valid API key."}}"""))
        assertEquals("429 Rate Limited", kind(429).label); assertEquals("Unreachable", AiTrouble.UNREACHABLE.label)
        assertEquals(AiTrouble.NO_CREDIT, kind(402)); assertEquals(AiTrouble.NO_MODEL, kind(404, "model 'x' not found")); assertEquals(AiTrouble.BUSY, kind(503)); assertEquals(AiTrouble.TIMEOUT, kind(504))
        assertEquals(AiTrouble.BLIND, kind(400, "this model does not support image input")); assertEquals(AiTrouble.BLIND, kind(404, "No endpoints found that support image input"))
        assertEquals(AiTrouble.UNREADABLE, trouble { chatAnswer("<html>") }.kind); assertEquals(AiTrouble.UNREADABLE, trouble { chatAnswer(says("")) }.kind)
        assertEquals("ab", chatAnswer("""{"choices":[{"message":{"content":[{"type":"text","text":"a"},{"type":"text","text":"b"}]}}]}"""))
    }

    @Test fun `with auto-fallback the next provider that is set up takes over`() {
        val all = listOf(config(AiProviderPreset.GEMINI, AiProviderPreset.GEMINI.url), config(AiProviderPreset.OPENROUTER, AiProviderPreset.OPENROUTER.url, ""), config(AiProviderPreset.GROQ, AiProviderPreset.GROQ.url), config(AiProviderPreset.OLLAMA, "", ""))
        assertEquals(listOf(AiProviderPreset.GEMINI, AiProviderPreset.GROQ), aiChain(all, AiProviderPreset.GEMINI, true).map { it.preset }.distinct())
        assertEquals("Gemini's second model comes before another company", listOf("gemini-3.5-flash-lite", GEMINI_SPARE), aiChain(all, AiProviderPreset.GEMINI, true).take(2).map { it.model })
        assertEquals(listOf(AiProviderPreset.GEMINI), aiChain(all, AiProviderPreset.GEMINI, false).map { it.preset }.distinct())
        assertEquals("the chosen one goes first", AiProviderPreset.GROQ, aiChain(all, AiProviderPreset.GROQ, true).first().preset)
        assertTrue("copy and paste only", aiChain(all, null, true).isEmpty())
        assertTrue(aiChain(all, AiProviderPreset.OPENROUTER, false).isEmpty())
    }

    @Test fun `a limit or a dead connection moves on to the next one`() {
        val closed = ServerSocket(0).use { "http://127.0.0.1:${it.localPort}/v1/" }
        Server(429 to "{}").use { limited ->
            Server(200 to says(meal)).use { fine ->
                val chain = listOf(config(AiProviderPreset.GEMINI, limited.url), config(AiProviderPreset.OPENROUTER, closed), config(AiProviderPreset.GROQ, fine.url))
                val (who, reading) = runBlocking { firstThatWorks(chain) { readMeal(AiClient.ask(it, "p", listOf("QUJD"), mealSchema())) } }
                assertEquals(FoodSource.GROQ, who.preset.source); assertEquals("Groq", who.preset.source.label); assertEquals("Pork Adobo", reading.items.single().name)
                assertEquals(1, limited.asked.size)
            }
        }
        // Nobody left: every reason is given, and what still works
        Server(429 to "{}").use { limited ->
            val e = trouble { firstThatWorks(listOf(config(AiProviderPreset.GEMINI, limited.url), config(AiProviderPreset.OLLAMA, closed, ""))) { AiClient.ask(it, "p") } }
            assertEquals(AiTrouble.UNREACHABLE, e.kind); assertTrue(e.message!!, "limit" in e.message!! && "Couldn't reach Ollama" in e.message!! && "Copy Prompt + Paste JSON still works" in e.message!!)
        }
        assertTrue(trouble { firstThatWorks(emptyList()) { } }.message!!.contains("Copy Prompt + Paste JSON"))
    }

    @Test fun `an answer nobody can read moves on, but no food in the photo doesn't`() {
        Server(200 to says("I can't help with that")).use { a -> Server(200 to says(meal)).use { b ->
            assertEquals(AiProviderPreset.GROQ, runBlocking { firstThatWorks(listOf(config(AiProviderPreset.GEMINI, a.url), config(AiProviderPreset.GROQ, b.url))) { readMeal(AiClient.ask(it, "p")) } }.first.preset) } }
        Server(200 to says("""{"assumptions":"A desk","items":[]}""")).use { a -> Server(200 to says(meal)).use { b ->
            try { runBlocking { firstThatWorks(listOf(config(AiProviderPreset.GEMINI, a.url), config(AiProviderPreset.GROQ, b.url))) { readMeal(AiClient.ask(it, "p")) } }; fail() } catch (e: NoFood) { assertTrue(b.asked.isEmpty()) } } }
    }

    @Test fun `the coach uses the same setup as meals`() {
        val all = listOf(config(AiProviderPreset.GEMINI, AiProviderPreset.GEMINI.url), config(AiProviderPreset.GROQ, AiProviderPreset.GROQ.url))
        assertEquals("Groq for meals is Groq for the coach", listOf(AiProviderPreset.GROQ to AiProviderPreset.GROQ.model), aiChain(all, AiProviderPreset.GROQ, false, COACH_MODELS).map { it.preset to it.model })
        assertEquals("Gemini's stronger model goes first", COACH_MODELS, aiChain(all, AiProviderPreset.GEMINI, false, COACH_MODELS).map { it.model })
        val own = listOf(all[0].copy(model = "my-model"))
        assertEquals("a model you chose is used for both", listOf("my-model"), aiChain(own, AiProviderPreset.GEMINI, false, COACH_MODELS).map { it.model }); assertEquals(listOf("my-model"), aiChain(own, AiProviderPreset.GEMINI, false).map { it.model })
        assertTrue(aiChain(all, null, true, COACH_MODELS).isEmpty())
    }

    @Test fun `any provider can be the coach, even one that thinks out loud`() {
        Server(200 to says("<think>\nHmm, {what} about sleep?\n</think>\n```json\n{\"status\":\"Healthy\",\"on_track\":[\"Protein is at 98 g.\"],\"fixes\":[\"Walk 20 minutes.\"]}\n```")).use { s ->
            val (who, answer) = runBlocking { firstThatWorks(listOf(config(AiProviderPreset.OLLAMA, s.url, "")), "Copy prompt still works.") { Coach.parse(AiClient.ask(it, Coach.prompt(Mode.Today, "SLEEP\nlastNight: 7h")), null) } }
            assertEquals(AiProviderPreset.OLLAMA, who.preset); assertEquals("Healthy", answer.first); assertEquals("+ Protein is at 98 g.\n! Walk 20 minutes.", answer.second)
            assertTrue("lastNight: 7h" in s.asked.single().second && "TODAY check-in" in s.asked.single().second)
        }
        Server(429 to "{}").use { s -> assertTrue(trouble { firstThatWorks(listOf(config(AiProviderPreset.GROQ, s.url)), "Copy prompt still works.") { AiClient.ask(it, "p") } }.message!!.endsWith("Groq's free limit is reached. Try again later. Copy prompt still works.")) }
    }

    @Test fun `what is logged says who estimated it`() {
        assertEquals(listOf("Gemini", "OpenRouter", "Groq", "Ollama"), AiProviderPreset.entries.map { it.source.label }); assertEquals("AI Paste", FoodSource.PASTE.label)
        for (p in AiProviderPreset.entries) { assertTrue(p.source.byAi); assertEquals(p.source, mealEntries(readMeal(meal).items, p.source, "2026-12-23", Meal.Lunch, 1).single().source) }
        assertFalse(FoodSource.OFF.byAi)
    }
}
