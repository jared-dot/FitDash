package com.example.fitdash

import android.content.Context
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/*
 * One client for every AI that speaks OpenAI's Chat Completions, which by now is nearly all of them. A preset only fills in an address and a model,
 * and both can be changed, so a new model or a server at home needs no new version of the app.
 */

/** `source` is the tag on what it estimated. `secret` is where its key is kept. */
enum class AiProviderPreset(val label: String, val source: FoodSource, val url: String, val model: String, val secret: String, val needsKey: Boolean, val keyPage: String, val hint: String) {
    GEMINI("Gemini (Free Tier)", FoodSource.PHOTO, "https://generativelanguage.googleapis.com/v1beta/openai/", "gemini-3.5-flash-lite", "gemini", true, "aistudio.google.com",
        "On the free tier, Google may use what you send to improve its products."),
    OPENROUTER("OpenRouter (:free models)", FoodSource.OPENROUTER, "https://openrouter.ai/api/v1/", "inclusionai/ling-3.0-flash-vl:free", "openrouter", true, "openrouter.ai/keys",
        "Pick a model that ends in :free and accepts images. The list is at openrouter.ai/collections/free-models."),
    GROQ("Groq (Free Tier)", FoodSource.GROQ, "https://api.groq.com/openai/v1/", "qwen/qwen3.8-27b", "groq", true, "console.groq.com/keys",
        "For photos, use a model that can see, such as qwen/qwen3.8-27b. Text models such as openai/gpt-oss-120b work for the coach, and for meals you describe in the note."),
    OLLAMA("Ollama / Custom", FoodSource.OLLAMA, "", "qwen3-vl:8b", "custom", false, "",
        "Any server that speaks OpenAI's Chat Completions, such as Ollama on your own computer. Over Tailscale the address looks like http://100.x.y.z:11434/v1/. The key can stay blank.");

    val short get() = source.label
}

data class AiConfig(val preset: AiProviderPreset, val url: String, val model: String, val key: String) {
    /** Has everything it needs to be asked. */
    val ready get() = model.isNotBlank() && (key.isNotBlank() || !preset.needsKey) && runCatching { chatUrl(url) }.isSuccess
}

enum class AiTrouble(val label: String) {
    BAD_KEY("401 Bad Key"), RATE_LIMITED("429 Rate Limited"), UNREACHABLE("Unreachable"), TIMEOUT("Timed Out"), NO_MODEL("404 Unknown Model"), NO_CREDIT("402 No Credit"),
    BLIND("Can't Read Photos"), REFUSED("Request Refused"), BUSY("Server Busy"), UNREADABLE("Unreadable Answer"), BAD_URL("Check the Address"), TOO_LONG("413 Too Long")
}

/** What went wrong with one provider, in words that can be shown. */
class AiProblem(val kind: AiTrouble, message: String) : IOException(message)

// ---- Addresses ----

/** Only reachable from your own network or Tailscale, where nobody in between can read along. */
fun isPrivateHost(host: String): Boolean {
    val h = host.lowercase().trim('[', ']')
    val n = h.split(".").map { it.toIntOrNull() }
    if (n.size == 4 && n.all { it != null && it in 0..255 }) return n[0] == 10 || n[0] == 127 || (n[0] == 192 && n[1] == 168) || (n[0] == 172 && n[1]!! in 16..31) || (n[0] == 100 && n[1]!! in 64..127) || (n[0] == 169 && n[1] == 254)
    return h == "localhost" || h == "::1" || h.startsWith("fd") && ':' in h || '.' !in h && ':' !in h || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa") || h.endsWith(".ts.net")
}

/**
 * The full address to post to, from whatever was typed: with or without https, a slash at the end, /v1, or the whole path pasted from a guide.
 * Plain http is only taken for your own network, because a key and photos could be read on the way anywhere else.
 */
fun chatUrl(typed: String): String {
    var s = typed.trim()
    if (s.isEmpty()) throw AiProblem(AiTrouble.BAD_URL, "Enter the address of the server first.")
    if (!s.contains("://")) s = (if (isPrivateHost(s.substringBefore('/').substringBeforeLast(':').ifEmpty { s })) "http://" else "https://") + s
    val u = try { URI(s) } catch (e: Exception) { null }
    val host = u?.host
    if (u == null || host == null || u.scheme.lowercase() !in setOf("http", "https")) throw AiProblem(AiTrouble.BAD_URL, "That address can't be used. It should look like https://example.com/v1/.")
    if (u.scheme.equals("http", ignoreCase = true) && !isPrivateHost(host)) throw AiProblem(AiTrouble.BAD_URL, "Use https for a server on the internet. Over http, your key and photos could be read on the way.")
    var path = u.path.orEmpty().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/models").trimEnd('/')
    if (path.isEmpty()) path = "/v1"
    return "${u.scheme.lowercase()}://$host${if (u.port > 0) ":${u.port}" else ""}$path/chat/completions"
}

// ---- Requests and answers ----

/** The meal schema in the form these servers share: everything required, nothing extra, and no limits some of them don't know. */
fun chatSchema(schema: JSONObject): JSONObject {
    val o = JSONObject()
    for (k in schema.keys()) when (val v = schema.get(k)) {
        is JSONObject -> o.put(k, chatSchema(v))
        else -> if (k != "minimum") o.put(k, v)
    }
    if (o.opt("type") == "object") o.put("additionalProperties", false)
    return o
}

/** One question, with each photo as a data URL after it. Without photos it's sent as plain text, which every server takes. */
fun chatRequest(model: String, prompt: String, photos: List<String>, schema: JSONObject?): JSONObject {
    val content: Any = if (photos.isEmpty()) prompt else JSONArray().put(JSONObject().put("type", "text").put("text", prompt)).apply {
        photos.forEach { put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$it"))) } }
    return JSONObject().put("model", model).put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content))).apply {
        if (schema != null) put("response_format", JSONObject().put("type", "json_schema").put("json_schema", JSONObject().put("name", "meal").put("schema", chatSchema(schema)))) }
}

/** Blank keys send no header at all, which is what Ollama expects. */
fun chatHeaders(key: String): Map<String, String> = mapOf("Content-Type" to "application/json", "Accept" to "application/json") + if (key.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer ${key.trim()}")

/** The text of the answer. */
fun chatAnswer(body: String): String {
    val message = runCatching { JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message") }.getOrNull() ?: throw AiProblem(AiTrouble.UNREADABLE, "The server's answer couldn't be read.")
    val text = when (val c = message.opt("content")) {
        is String -> c
        is JSONArray -> (0 until c.length()).mapNotNull { c.optJSONObject(it)?.optString("text") }.joinToString("")
        else -> ""
    }
    // Some models think out loud first
    return text.replace(Regex("(?s)^\\s*<think>.*?</think>"), "").trim().ifBlank { throw AiProblem(AiTrouble.UNREADABLE, "The model sent an empty answer.") }
}

/** What a status means. Servers put very different texts next to them, so the text only decides where the number can't. */
fun chatProblem(code: Int, body: String, name: String): AiProblem {
    val said = body.lowercase()
    val kind = when {
        code == 401 || code == 403 || (code == 400 && ("api key" in said || "api_key" in said)) -> AiTrouble.BAD_KEY
        // Free tiers and small models take only so much text at once. Groq says so with 413, others with 400.
        code == 413 || (code == 400 && listOf("context length", "context_length", "too many tokens", "too large", "maximum context").any { it in said }) -> AiTrouble.TOO_LONG
        code == 429 -> AiTrouble.RATE_LIMITED
        code == 402 -> AiTrouble.NO_CREDIT
        // Ollama and Groq answer an unknown model with 404. OpenRouter does the same when no free host takes images.
        code == 404 && "image" !in said -> AiTrouble.NO_MODEL
        code in setOf(400, 404, 415, 422) && listOf("image", "vision", "multimodal", "content must be a string").any { it in said } -> AiTrouble.BLIND
        code == 408 || code == 504 -> AiTrouble.TIMEOUT
        // Ollama says this with 500 for a model that takes one picture at a time, or none
        code == 500 && listOf("single image", "one image", "multiple images", "too many images", "image input", "vision").any { it in said } -> AiTrouble.BLIND
        code >= 500 -> AiTrouble.BUSY
        else -> AiTrouble.REFUSED
    }
    return AiProblem(kind, when (kind) {
        AiTrouble.BAD_KEY -> "$name didn't accept the API key. Check it in Settings."
        AiTrouble.RATE_LIMITED -> "$name's free limit is reached. Try again later."
        AiTrouble.NO_CREDIT -> "$name wants credit for that model. Pick a free one."
        AiTrouble.NO_MODEL -> "$name doesn't know that model. Check the Model ID in Settings."
        AiTrouble.BLIND -> "That model can't read photos. Pick one that can, or describe the meal in the note."
        AiTrouble.TIMEOUT -> "$name took too long to answer."
        AiTrouble.TOO_LONG -> "That's more than $name takes at once with this model."
        AiTrouble.BUSY -> "$name is having trouble right now (error $code)."
        else -> "$name refused the request (error $code)."
    })
}

/** OpenRouter can pass on another server's refusal inside an answer that itself went fine. */
fun hiddenProblem(body: String): Int? = runCatching { JSONObject(body) }.getOrNull()?.takeIf { !it.has("choices") }?.optJSONObject("error")?.let { e -> e.optInt("code", 502).takeIf { it in 400..599 } ?: 502 }

object AiClient {
    /** Asks once, and once more without the schema if the server doesn't take one. The prompt asks for the same JSON anyway. */
    suspend fun ask(c: AiConfig, prompt: String, photos: List<String> = emptyList(), schema: JSONObject? = null): String = withContext(Dispatchers.IO) {
        val url = chatUrl(c.url)
        val name = c.preset.short
        // Nobody has to wait on the screen for it. A model on your own computer may have to be loaded first.
        val patience = if (c.preset == AiProviderPreset.OLLAMA) 240_000 else 120_000
        var (code, body) = post(url, c.key, chatRequest(c.model.trim(), prompt, photos, schema).toString(), name, patience)
        if (schema != null && code in setOf(400, 404, 422) && chatProblem(code, body, name).kind in setOf(AiTrouble.REFUSED, AiTrouble.NO_MODEL))
            post(url, c.key, chatRequest(c.model.trim(), prompt, photos, null).toString(), name, patience).let { code = it.first; body = it.second }
        if (code !in 200..299) throw chatProblem(code, body, name)
        chatAnswer(body)
    }

    private fun post(url: String, key: String, body: String, name: String, patience: Int): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 12_000
            c.readTimeout = patience
            c.doOutput = true
            // A redirect could carry the key to another server
            c.instanceFollowRedirects = false
            chatHeaders(key).forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            return (if (code in 200..299) hiddenProblem(text) ?: code else code) to text
        } catch (e: SocketTimeoutException) {
            throw AiProblem(AiTrouble.TIMEOUT, "$name took too long to answer.")
        } catch (e: IllegalArgumentException) {
            // Android refuses to send a key with, say, a line break or a curly quote in it
            throw AiProblem(AiTrouble.BAD_KEY, "$name's API key has a character that can't be sent. Copy it again in Settings.")
        } catch (e: IOException) {
            throw AiProblem(AiTrouble.UNREACHABLE, "Couldn't reach $name. Check your connection" + (if (isPrivateHost(runCatching { URI(url).host }.getOrNull().orEmpty())) ", and that the server is running and listens on your network." else "."))
        } finally {
            c.disconnect()
        }
    }
}

// ---- Several photos ----

/** The pictures that go along with a question, as base64: the meal, the same meal from other angles, and what was left of it. */
class Shots(val meal: String?, val angles: List<String> = emptyList(), val after: String? = null) {
    val all get() = listOfNotNull(meal) + angles + listOfNotNull(after)
    /** Only the first of them, for a model that doesn't take more. */
    val first get() = if (meal != null) Shots(meal) else Shots(null, after = after)
}

/** The ways a server can turn down the number or the size of the pictures. */
private val PHOTO_TROUBLE = setOf(AiTrouble.BLIND, AiTrouble.REFUSED, AiTrouble.TOO_LONG)

/**
 * Asks with every photo. A model that won't have that many is asked again with the first one alone, and the answer then says so, because its portions are
 * judged from less than you gave it. When that fails too, the reason given is the one for a single photo.
 */
suspend fun withFewer(who: String, shots: Shots, ask: suspend (Shots) -> MealReading): MealReading = try { ask(shots) } catch (e: AiProblem) {
    if (shots.all.size < 2 || e.kind !in PHOTO_TROUBLE) throw e
    val notice = "$who's model didn't take ${shots.all.size} photos at once, so this estimate only used the first one. Check the grams, or pick another model in Settings for more angles."
    ask(shots.first).let { it.copy(notice = notice, warnings = it.warnings + notice) }
}

// ---- Which one, and what if it fails ----

/**
 * Asks each provider in turn until one gives an answer that can be used. An answer that's fine but says there's no food in the photo ends it, because
 * another AI would be looking at the same photo. When all of them fail, the message says why for each, and what still works.
 */
suspend fun <T> firstThatWorks(list: List<AiConfig>, otherwise: String = "Copy Prompt + Paste JSON still works.", ask: suspend (AiConfig) -> T): Pair<AiConfig, T> {
    if (list.isEmpty()) throw AiProblem(AiTrouble.BAD_KEY, "No AI is set up. Add a free key in Settings under AI Provider. $otherwise")
    val problems = linkedMapOf<AiConfig, IOException>()
    for (c in list) try { return c to ask(c) } catch (e: CancellationException) { throw e } catch (e: NoFood) { throw e } catch (e: IOException) { problems[c] = e }
    val last = problems.values.last()
    val texts = problems.values.mapNotNull { it.message }.distinct()
    throw AiProblem((last as? AiProblem)?.kind ?: AiTrouble.UNREADABLE, texts.joinToString(" ") + " $otherwise")
}

/** The one AI setup that meals, food estimates, the coach and exercise names all use. Keys are encrypted, and addresses and models are ordinary settings. */
object AiSetup {
    private const val ACTIVE = "ai_provider"
    const val PASTE_ONLY = "PASTE"

    /** Null when you've chosen to only copy and paste. */
    fun active(c: Context): AiProviderPreset? = prefs(c).getString(ACTIVE, null).let { s -> if (s == PASTE_ONLY) null else AiProviderPreset.entries.firstOrNull { it.name == s } ?: AiProviderPreset.GEMINI }
    fun choose(c: Context, preset: AiProviderPreset?) = prefs(c).edit().putString(ACTIVE, preset?.name ?: PASTE_ONLY).apply()
    fun fallback(c: Context) = prefs(c).getBoolean("ai_fallback", false)
    fun setFallback(c: Context, on: Boolean) = prefs(c).edit().putBoolean("ai_fallback", on).apply()

    fun config(c: Context, p: AiProviderPreset) = AiConfig(p, prefs(c).getString("ai_url_${p.name}", null) ?: p.url, prefs(c).getString("ai_model_${p.name}", null) ?: p.model, apiKey(c, p.secret))
    /** Blank goes back to what the preset says. */
    fun save(c: Context, p: AiProviderPreset, url: String, model: String) = prefs(c).edit().apply {
        for ((key, value, usual) in listOf(Triple("ai_url_${p.name}", url.trim(), p.url), Triple("ai_model_${p.name}", model.trim(), p.model))) if (value.isEmpty() || value == usual) remove(key) else putString(key, value)
    }.apply()

    /** The active one if it's set up, and with Auto-Fallback the others that are. */
    fun chain(c: Context): List<AiConfig> = aiChain(AiProviderPreset.entries.map { config(c, it) }, active(c), fallback(c))
    /** The same for the coach, which has more to think about. */
    fun coachChain(c: Context): List<AiConfig> = aiChain(AiProviderPreset.entries.map { config(c, it) }, active(c), fallback(c), COACH_MODELS)

    /** The coach had its own Gemini key before there was one setup. If only that one was in use, it becomes the setup. */
    fun join(c: Context) {
        if (prefs(c).getBoolean("ai_joined", false)) return
        if (active(c) == null && apiKey(c, "gemini").isNotBlank()) choose(c, AiProviderPreset.GEMINI)
        prefs(c).edit().putBoolean("ai_joined", true).apply()
    }
    /** The one that's asked first, or null when nothing is set up. */
    fun first(c: Context): AiConfig? = chain(c).firstOrNull()

    /** `question` is written for the pictures that really go along. */
    suspend fun estimate(c: Context, shots: Shots, question: (Shots) -> String): Pair<AiConfig, MealReading> =
        firstThatWorks(chain(c)) { ai -> withFewer(ai.preset.short, shots) { s -> readMeal(AiClient.ask(ai, question(s), s.all, mealSchema())) } }
}

/** Gemini's own second model is part of its preset, for when the usual one is over its limit or can't be read. */
const val GEMINI_SPARE = "gemini-helium"
private val MEAL_MODELS = listOf(AiProviderPreset.GEMINI.model, GEMINI_SPARE)
/** For the coach, stronger ones first. All had a free tier or free default when this was written. A model you typed in yourself is used for everything. */
val COACH_MODELS = listOf("gemini-3.8-flash", AiProviderPreset.GEMINI.model, "gemini-flash-latest")

fun aiChain(all: List<AiConfig>, active: AiProviderPreset?, fallback: Boolean, geminis: List<String> = MEAL_MODELS): List<AiConfig> {
    if (active == null) return emptyList()
    val own = all.filter { it.preset == active }
    return (own + if (fallback) all.filter { it.preset != active } else emptyList()).filter { it.ready }
        .flatMap { if (it.preset == AiProviderPreset.GEMINI && it.model == it.preset.model) geminis.map { m -> it.copy(model = m) } else listOf(it) }
}

/** An API key by name, encrypted. Gemini's used to be kept as plain text and moves over the first time it's read. */
fun apiKey(c: Context, name: String): String {
    if (name == "gemini") secrets(c).getString("gemini", null)?.let { old -> if (old.isBlank() || SecretBox.put(c, name, old)) secrets(c).edit().remove("gemini").apply() }
    return SecretBox.get(c, name)
}
