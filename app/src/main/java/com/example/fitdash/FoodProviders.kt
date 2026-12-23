package com.example.fitdash

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// ---- Talking to the servers ----

class HttpAnswer(val code: Int, val text: String, val retryAfterMs: Long?)

/** One request. Cancelling closes the connection, so an abandoned search doesn't keep running. */
suspend fun http(url: String, headers: Map<String, String> = emptyMap(), form: String? = null): HttpAnswer = suspendCancellableCoroutine { cont ->
    val c = URL(url).openConnection() as HttpURLConnection
    cont.invokeOnCancellation { Dispatchers.IO.asExecutor().execute { runCatching { c.disconnect() } } }
    Dispatchers.IO.asExecutor().execute {
        try {
            c.connectTimeout = 6_000
            c.readTimeout = 9_000
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (form != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                c.outputStream.use { it.write(form.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (cont.isActive) cont.resume(HttpAnswer(code, text, c.getHeaderField("Retry-After")?.toLongOrNull()?.times(1000)))
        } catch (e: Exception) {
            if (cont.isActive) cont.resumeWithException(SourceProblem(if (e is java.net.SocketTimeoutException) SourceState.Slow else SourceState.Failed))
        } finally {
            c.disconnect()
        }
    }
}

private fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")
private fun json(text: String): JSONObject = try { JSONObject(text) } catch (e: Exception) { throw SourceProblem(SourceState.Failed) }

/** A number that may come as text. Null when it's missing, blank or not a real amount. */
private fun JSONObject.number(key: String): Double? = optDouble(key).takeIf { !it.isNaN() && !it.isInfinite() && it >= 0 }
private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** "CHICKEN BREAST" reads better as "Chicken Breast". Names with any lower case are left alone. */
private fun calm(text: String): String = text.trim().replace(Regex("\\s+"), " ").let { t ->
    if (t.any { it.isLowerCase() }) t else t.lowercase().replace(Regex("(^|[\\s(/&-])\\p{L}")) { it.value.uppercase() } }

/** Numbers no food can have are typing mistakes in the database, so those entries are dropped. */
private fun possible(kcal: Double, vararg macros: Double?): Boolean =
    kcal <= 950 && macros.all { it == null || it <= 100 } && macros.filterNotNull().sum() <= 106 && (kcal > 0 || macros.filterNotNull().sum() < 2)

private const val KJ = 4.184

// ---- Reading each answer ----

/** A product from Open Food Facts, from either its search or its barcode lookup. */
fun offFood(o: JSONObject): FoodItem? {
    val name = listOf("product_name_en", "product_name").firstNotNullOfOrNull { k -> o.optString(k).takeIf { it.isNotBlank() && it != "null" } } ?: return null
    val n = o.optJSONObject("nutriments") ?: return null
    val kcal = n.number("energy-kcal_100g") ?: n.number("energy-kj_100g")?.div(KJ) ?: n.number("energy_100g")?.div(KJ) ?: return null
    val protein = n.number("proteins_100g"); val carbs = n.number("carbohydrates_100g"); val fat = n.number("fat_100g")
    if (!possible(kcal, protein, carbs, fat)) return null
    // Search sends a list such as ["xx:Chobani"], and lookups send "Ferrero, Nutella"
    val brand = (o.optJSONArray("brands")?.optString(0) ?: o.optString("brands").substringBefore(",")).takeIf { it != "null" }.orEmpty().replace(Regex("^[a-z]{2}:"), "").trim()
        .let { b -> if (b.any { it.isUpperCase() }) b else b.replace('-', ' ').split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } }
    val code = o.optString("code").takeIf { it.isNotBlank() }
    return FoodItem(name = calm(name), brand = brand, barcode = code, source = FoodSource.OFF, sourceId = code.orEmpty(), kcal = kcal, protein = protein, carbs = carbs, fat = fat,
        servingGrams = o.number("serving_quantity")?.takeIf { it in 0.5..3000.0 }, servingText = o.optString("serving_size").takeIf { it != "null" }.orEmpty().trim(),
        ml = "ml" in listOf(o.optString("serving_quantity_unit"), o.optString("product_quantity_unit")).map { it.lowercase() })
}

fun offSearch(text: String): List<FoodItem> = json(text).optJSONArray("hits")?.objects().orEmpty().mapNotNull { offFood(it) }
fun offProduct(text: String): FoodItem? = json(text).takeIf { it.optInt("status") == 1 }?.optJSONObject("product")?.let { offFood(it) }

/** USDA search results. Its nutrients are always per 100 g, branded foods included. */
fun usdaSearch(text: String): List<FoodItem> = json(text).optJSONArray("foods")?.objects().orEmpty().mapNotNull { f ->
    val n = f.optJSONArray("foodNutrients")?.objects().orEmpty().associateBy { it.optInt("nutrientId") }
    fun of(vararg ids: Int) = ids.asList().firstNotNullOfOrNull { n[it]?.number("value") }
    // 2047 and 2048 are the newer ways USDA states calories, and 1062 is kJ
    val kcal = of(1008, 2047, 2048) ?: of(1062)?.div(KJ) ?: return@mapNotNull null
    val protein = of(1003); val carbs = of(1005); val fat = of(1004)
    val name = f.optString("description")
    if (name.isBlank() || !possible(kcal, protein, carbs, fat)) return@mapNotNull null
    val unit = f.optString("servingSizeUnit").lowercase()
    val measure = f.optJSONArray("foodMeasures")?.objects().orEmpty().filter { it.number("gramWeight") != null && "not specified" !in it.optString("disseminationText") }.minByOrNull { it.optInt("rank", 99) }
    val size = f.number("servingSize")?.takeIf { it > 0 && unit in setOf("g", "grm", "gm", "ml", "mlt") }
    FoodItem(name = calm(name), brand = calm(f.optString("brandName").ifBlank { f.optString("brandOwner") }), barcode = f.optString("gtinUpc").takeIf { it.isNotBlank() }, source = FoodSource.USDA, sourceId = f.optString("fdcId"),
        kcal = kcal, protein = protein, carbs = carbs, fat = fat, servingGrams = size ?: measure?.number("gramWeight"),
        servingText = if (size != null) f.optString("householdServingFullText").trim() else measure?.optString("disseminationText").orEmpty().trim(), ml = size != null && unit.startsWith("ml"))
}

private val fatSecretLine = Regex("Per (.+?) - Calories: ([\\d.,]+)\\s*kcal \\| Fat: ([\\d.,]+)\\s*g \\| Carbs: ([\\d.,]+)\\s*g \\| Protein: ([\\d.,]+)\\s*g")

/** FatSecret puts everything in one line of text, such as "Per 100g - Calories: 22kcal | Fat: 0.34g | Carbs: 3.28g | Protein: 3.09g". */
fun fatSecretSearch(text: String): List<FoodItem> {
    val o = json(text)
    o.optJSONObject("error")?.let { throw SourceProblem(fatSecretError(it.optInt("code")), it.optString("message")) }
    val food = o.optJSONObject("foods")?.opt("food")
    // One result comes as an object instead of a list
    val all = when (food) { is JSONArray -> food.objects(); is JSONObject -> listOf(food); else -> emptyList() }
    return all.mapNotNull { f ->
        val m = fatSecretLine.find(f.optString("food_description"))?.groupValues ?: return@mapNotNull null
        fun num(i: Int) = m[i].replace(",", "").toDoubleOrNull()
        val portion = m[1].trim()
        val grams = Regex("^([\\d.]+)\\s*(g|ml)$").find(portion)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it > 0 }
        val x = if (grams != null) 100 / grams else 1.0
        val kcal = num(2) ?: return@mapNotNull null
        FoodItem(name = f.optString("food_name").trim().ifEmpty { return@mapNotNull null }, brand = f.optString("brand_name").trim(), source = FoodSource.FATSECRET, sourceId = f.optString("food_id"),
            kcal = kcal * x, protein = num(5)?.times(x), carbs = num(4)?.times(x), fat = num(3)?.times(x), perServing = grams == null,
            servingGrams = grams?.takeIf { it != 100.0 }, servingText = if (grams == null) portion else "", ml = portion.endsWith("ml"))
    }
}

fun fatSecretError(code: Int): SourceState = when (code) {
    11, 12 -> SourceState.RateLimited
    21 -> SourceState.Blocked
    2, 3, 4, 5, 6, 7, 8, 9, 13, 14 -> SourceState.Rejected
    else -> SourceState.Failed
}

/** The query string of a signed OAuth 1.0 request with no user, as FatSecret expects it. */
fun signedQuery(url: String, params: Map<String, String>, key: String, secret: String, nonce: String, seconds: Long): String {
    // Stricter than URLEncoder: spaces are %20, and only letters, digits and -._~ stay as they are
    fun e(s: String) = enc(s).replace("+", "%20").replace("*", "%2A").replace("%7E", "~")
    val all = (params + mapOf("oauth_consumer_key" to key, "oauth_nonce" to nonce, "oauth_signature_method" to "HMAC-SHA1", "oauth_timestamp" to "$seconds", "oauth_version" to "1.0")).toSortedMap()
    val query = all.entries.joinToString("&") { "${e(it.key)}=${e(it.value)}" }
    val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec("${e(secret)}&".toByteArray(), "HmacSHA1")) }
    val signature = java.util.Base64.getEncoder().encodeToString(mac.doFinal("GET&${e(url)}&${e(query)}".toByteArray()))
    return "$query&oauth_signature=${e(signature)}"
}

// ---- The sources ----

/** On unless switched off in Settings. */
fun sourceOn(c: Context, s: FoodSource) = prefs(c).getBoolean("food_${s.name.lowercase()}", true)

/** Free and without a key, run by volunteers. It allows about 10 searches a minute and none per keystroke, so this waits longer and stops at 8. */
class OpenFoodFacts(private val c: Context) : FoodSearchProvider {
    override val source = FoodSource.OFF
    override val pauseMs = 900L
    override val shortest = 3
    private val searches = CallLimit(8, 60_000)
    private val lookups = CallLimit(12, 60_000)
    private val headers = mapOf("User-Agent" to "FitDash - Android - Version ${versionName(c)} (https://github.com/jared-dot/FitDash)", "Accept" to "application/json")
    private val fields = "code,product_name,product_name_en,brands,nutriments,serving_size,serving_quantity,serving_quantity_unit,product_quantity_unit"

    override fun state() = if (!sourceOn(c, source)) SourceState.Off else if (!searches.open()) SourceState.RateLimited else SourceState.Ready
    private suspend fun get(url: String, limit: CallLimit): HttpAnswer {
        if (!limit.take()) throw SourceProblem(SourceState.RateLimited)
        val a = http(url, headers)
        if (a.code == 429 || a.code == 503 || a.code == 403) { limit.close(a.retryAfterMs ?: 60_000); throw SourceProblem(SourceState.RateLimited) }
        return a
    }
    override suspend fun search(query: String): List<FoodItem> {
        val a = get("https://search.openfoodfacts.org/search?q=${enc(query)}&page_size=25&langs=en&fields=$fields", searches)
        if (a.code != 200) throw SourceProblem(SourceState.Failed)
        return offSearch(a.text)
    }
    override suspend fun barcode(code: String): FoodItem? {
        val a = get("https://world.openfoodfacts.org/api/v2/product/${code.filter { it.isDigit() }}?fields=$fields", lookups)
        // Unknown codes come back as 200 or 404, with status 0 either way
        if (a.code != 200 && a.code != 404) throw SourceProblem(SourceState.Failed)
        return offProduct(a.text)
    }
}

/** Whole and cooked foods from USDA, with branded ones when there are few. Needs a free key from api.data.gov, good for 1,000 calls an hour. */
class Usda(private val c: Context) : FoodSearchProvider {
    override val source = FoodSource.USDA
    private val limit = CallLimit(900, 3_600_000)
    private var rejected: String? = null
    private val key get() = SecretBox.get(c, "usda")

    override fun state(): SourceState = key.let { if (!sourceOn(c, source)) SourceState.Off else if (it.isBlank()) SourceState.KeyMissing else if (it == rejected) SourceState.Rejected
        else if (!limit.open()) SourceState.RateLimited else SourceState.Ready }
    private suspend fun ask(query: String, types: List<String>, size: Int): List<FoodItem> {
        if (!limit.take()) throw SourceProblem(SourceState.RateLimited)
        val used = key
        val a = http("https://api.nal.usda.gov/fdc/v1/foods/search?api_key=${enc(used)}&query=${enc(query)}&pageSize=$size&requireAllWords=true" + types.joinToString("") { "&dataType=${enc(it)}" })
        when (a.code) {
            200 -> return usdaSearch(a.text)
            403 -> { rejected = used; throw SourceProblem(SourceState.Rejected) }
            429 -> { limit.close(a.retryAfterMs ?: 3_600_000); throw SourceProblem(SourceState.RateLimited) }
            else -> throw SourceProblem(SourceState.Failed)
        }
    }
    override suspend fun search(query: String): List<FoodItem> {
        val basics = ask(query, listOf("Foundation", "SR Legacy", "Survey (FNDDS)"), 20)
        return if (basics.size >= 6) basics else basics + try { ask(query, listOf("Branded"), 15) } catch (e: SourceProblem) { emptyList() }
    }
    override suspend fun barcode(code: String): FoodItem? = ask(code, listOf("Branded"), 5).firstOrNull { barcodeKey(it.barcode) == barcodeKey(code) }
}

/**
 * Optional, with your own free developer account. Its OAuth 2.0 only answers networks you've listed, which a phone keeps changing, so the
 * Consumer Secret for its signed requests is used when there is one.
 */
class FatSecret(private val c: Context) : FoodSearchProvider {
    override val source = FoodSource.FATSECRET
    override val shortest = 3
    private val limit = CallLimit(40, 60_000)
    private var trouble: Pair<String, SourceState>? = null
    private var token: Triple<String, String, Long>? = null
    private class Keys(val id: String, val client: String, val consumer: String) { val all = "$id $client $consumer"; val ready = id.isNotBlank() && (client.isNotBlank() || consumer.isNotBlank()) }
    private fun keys() = Keys(SecretBox.get(c, "fatsecret_id"), SecretBox.get(c, "fatsecret_client"), SecretBox.get(c, "fatsecret_consumer"))

    override fun state(): SourceState = keys().let { k -> if (!sourceOn(c, source)) SourceState.Off else if (!k.ready) SourceState.KeyMissing else trouble?.takeIf { it.first == k.all }?.second
        ?: if (!limit.open()) SourceState.RateLimited else SourceState.Ready }

    private suspend fun token(k: Keys): String {
        token?.let { (whose, value, until) -> if (whose == k.all && System.currentTimeMillis() < until) return value }
        val login = Base64.encodeToString("${k.id}:${k.client}".toByteArray(), Base64.NO_WRAP)
        val a = http("https://oauth.fatsecret.com/connect/token", mapOf("Authorization" to "Basic $login"), "grant_type=client_credentials&scope=basic")
        if (a.code in 400..403) throw SourceProblem(SourceState.Rejected)
        if (a.code != 200) throw SourceProblem(SourceState.Failed)
        return json(a.text).let { o -> o.optString("access_token").also { token = Triple(k.all, it, System.currentTimeMillis() + (o.optLong("expires_in", 3600) - 60) * 1000) } }
    }

    override suspend fun search(query: String): List<FoodItem> {
        if (!limit.take()) throw SourceProblem(SourceState.RateLimited)
        val k = keys()
        val url = "https://platform.fatsecret.com/rest/foods/search/v1"
        val params = mapOf("format" to "json", "max_results" to "20", "search_expression" to query)
        try {
            val a = if (k.consumer.isNotBlank()) http("$url?" + signedQuery(url, params, k.id, k.consumer, java.util.UUID.randomUUID().toString().replace("-", ""), System.currentTimeMillis() / 1000))
                else http("$url?" + params.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }, mapOf("Authorization" to "Bearer ${token(k)}"))
            if (a.code == 429) throw SourceProblem(SourceState.RateLimited)
            return fatSecretSearch(a.text)
        } catch (e: SourceProblem) {
            if (e.state == SourceState.RateLimited) limit.close(60_000)
            // A new network may be allowed again, so only a refused key is remembered
            if (e.state == SourceState.Rejected) trouble = k.all to e.state
            throw e
        }
    }
}

fun versionName(c: Context): String = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "1.0"

/** The sources live as long as the app, so their limits and what they remember do too. */
object FoodSources {
    private var made: List<FoodSearchProvider>? = null
    private var repository: FoodSearchRepository? = null
    @Synchronized fun remotes(c: Context): List<FoodSearchProvider> = made ?: c.applicationContext.let { listOf(OpenFoodFacts(it), Usda(it), FatSecret(it)) }.also { made = it }
    @Synchronized fun search(c: Context): FoodSearchRepository = repository ?: c.applicationContext.let { app ->
        FoodSearchRepository({ q -> findSaved(q, database(app).food().foodsNow()) }, remotes(app)) }.also { repository = it }
}

/** Reads a barcode with the camera. Nothing is plugged in yet, so the barcode button asks for the number instead. */
fun interface BarcodeScanner { suspend fun scan(c: Context): String? }
var barcodeScanner: BarcodeScanner? = null

// ---- Estimates for dishes no database has ----

/** Reads Gemini's estimate of a dish. The numbers are for 100 g when it gave a weight, and otherwise for one serving. */
fun readEstimate(text: String, asked: String): FoodItem {
    val o = try { JSONObject(jsonIn(text)) } catch (e: Exception) { throw java.io.IOException("Gemini sent an answer the app couldn't read. Try again.") }
    val m = listOf("calories", "protein", "carbs", "fat").map { o.number(it) }
    if (m.any { it == null } || m.all { it == 0.0 }) throw java.io.IOException("Gemini couldn't estimate that. Try describing it more, such as what's in it.")
    val grams = o.number("grams")?.takeIf { it in 1.0..3000.0 }
    val x = if (grams == null) 1.0 else 100 / grams
    if (grams != null && m[0]!! * x > 950) throw java.io.IOException("Gemini's numbers didn't make sense. Try again.")
    return FoodItem(name = o.optString("name").trim().take(80).ifEmpty { asked }, source = FoodSource.GEMINI, kcal = m[0]!! * x, protein = m[1]!! * x, carbs = m[2]!! * x, fat = m[3]!! * x,
        perServing = grams == null, servingGrams = grams, servingText = o.optString("serving").trim().take(60), note = o.optString("assumptions").trim().take(200))
}

suspend fun estimateFood(key: String, dish: String): FoodItem = try {
    readEstimate(Coach.ask(key, """Estimate the nutrition of one typical serving of this food, as it's usually cooked at home or served: "${dish.replace('"', '\'')}"
Reply with JSON only: {"name": "Chicken Adobo", "serving": "1 cup with sauce", "grams": 240, "calories": 0, "protein": 0, "carbs": 0, "fat": 0, "assumptions": ""}
grams is the weight of that serving. calories are kcal and the rest grams, all for the whole serving, and calories have to agree with the macros. If the text gives an amount, use that amount as the serving.
assumptions: under 20 words on what you assumed, such as the cut of meat, oil, or no rice.""", models = mealModels), dish)
} catch (e: CancellationException) { throw e }
