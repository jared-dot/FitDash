package com.example.fitdash

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.text.Normalizer
import kotlin.math.abs

/** How a food source is doing. `ok` ones can be asked. */
enum class SourceState(val label: String, val ok: Boolean = false) {
    Off("Off"), KeyMissing("Key Missing"), Ready("Ready", true), Searching("Searching", true), Done("Done", true),
    RateLimited("Rate Limited"), Rejected("Key Rejected"), Blocked("Network Not Allowed"), Slow("Timed Out", true), Failed("Unreachable", true)
}

/** Why a source couldn't answer. */
class SourceProblem(val state: SourceState, message: String = state.label) : IOException(message)

/** A database that can be searched. Whatever it speaks, it answers in FoodItems. */
interface FoodSearchProvider {
    val source: FoodSource
    /** How long typing has to rest before this source is asked. */
    val pauseMs: Long get() = 450
    val shortest: Int get() = 2
    /** Ready, or why not to ask it now: switched off, no key, or over its limit. */
    fun state(): SourceState
    suspend fun search(query: String): List<FoodItem>
    suspend fun barcode(code: String): FoodItem? = null
    /** The same, for a source that also knows products it has no nutrition for. */
    suspend fun product(code: String): Product? = barcode(code)?.let { Product(it.name, it.brand, it) }
}

/** What a barcode belongs to. Without `food`, only the name is known, and the numbers have to come from the label. */
data class Product(val name: String, val brand: String, val food: FoodItem?)

/** What came of looking a barcode up. `product` is null when nobody knows it, and `troubles` are the sources that couldn't be asked. */
class Lookup(val product: Product?, val troubles: Map<FoodSource, SourceState> = emptyMap())

data class FoodResults(val query: String, val items: List<FoodItem>, val states: Map<FoodSource, SourceState> = emptyMap()) {
    val searching get() = states.values.any { it == SourceState.Searching }
}

/** Lets through `max` calls in any `perMs`, so a source is never asked more often than it allows. */
class CallLimit(private val max: Int, private val perMs: Long, private val now: () -> Long = System::currentTimeMillis) {
    private val calls = ArrayDeque<Long>()
    private var closedUntil = 0L
    @Synchronized fun open(): Boolean {
        while (calls.isNotEmpty() && now() - calls.first() >= perMs) calls.removeFirst()
        return now() >= closedUntil && calls.size < max
    }
    @Synchronized fun take(): Boolean = open().also { if (it) calls.addLast(now()) }
    /** The source itself said to stop. */
    @Synchronized fun close(forMs: Long) { closedUntil = maxOf(closedUntil, now() + forMs) }
}

/**
 * Searches this phone first, then every other source at once. Results come in as they arrive, and a source that's slow, down, over its limit
 * or missing a key only leaves its own results out. Stop collecting to cancel, which is what the next keystroke does.
 */
class FoodSearchRepository(
    private val local: suspend (String) -> List<FoodItem>, private val remotes: List<FoodSearchProvider>,
    private val timeoutMs: Long = 7_000, private val now: () -> Long = System::currentTimeMillis,
    /** Asked last, for a barcode that no database has nutrition for. It only knows names. */
    private val names: suspend (String) -> Product? = { null },
    /** How long a source may take over a barcode before the next one is asked as well. */
    private val patienceMs: Long = 2_500
) {
    private class Cached(val at: Long, val items: List<FoodItem>)
    /** Answers from the last half hour, so going back to a word doesn't ask again. */
    private val cache = object : LinkedHashMap<String, Cached>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Cached>) = size > 80
    }
    private fun remembered(key: String) = synchronized(cache) { cache[key]?.takeIf { now() - it.at < 30 * 60_000 }?.items }

    fun search(text: String): Flow<FoodResults> = channelFlow {
        val query = foodWords(text).joinToString(" ")
        val lock = Mutex()
        val found = LinkedHashMap<FoodSource, List<FoodItem>>()
        val states = LinkedHashMap<FoodSource, SourceState>()
        // Fixed order, so what arrives first doesn't decide which copy of a food wins
        suspend fun tell() = send(FoodResults(text, rankFoods(query, mergeFoods((listOf(FoodSource.LOCAL) + remotes.map { it.source }).flatMap { found[it].orEmpty() })), states.toMap()))

        found[FoodSource.LOCAL] = try { local(query) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
        val asked = remotes.filter { p ->
            val state = p.state()
            val old = remembered("${p.source} $query")
            if (old != null) found[p.source] = old
            states[p.source] = if (old != null) SourceState.Done else if (state.ok && query.length >= p.shortest) SourceState.Searching else state
            states[p.source] == SourceState.Searching
        }
        tell()
        for (p in asked) launch {
            delay(p.pauseMs)
            var items: List<FoodItem>? = null
            val state = try {
                items = withTimeoutOrNull(timeoutMs) { p.search(query) }
                if (items == null) SourceState.Slow else SourceState.Done
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceProblem) {
                e.state
            } catch (e: Exception) {
                SourceState.Failed
            }
            items?.let { synchronized(cache) { cache["${p.source} $query"] = Cached(now(), it) } }
            lock.withLock {
                items?.let { found[p.source] = it }
                states[p.source] = state
                tell()
            }
        }
    }.flowOn(Dispatchers.Default)

    private class Answer(val product: Product?, val trouble: SourceState?)

    /**
     * Looks a barcode up on this phone, then source by source in their order until one has its nutrition. A slow one doesn't hold the others up: after a moment
     * the next is asked too, and the first to answer with it wins. When none has the numbers, a name is the next best thing.
     * Throws when none could be asked at all, because that's not the same as nobody knowing it.
     */
    suspend fun barcode(code: String, saved: List<FoodItem>): Lookup {
        val key = barcodeKey(code) ?: return Lookup(null)
        saved.firstOrNull { barcodeKey(it.barcode) == key }?.let { return Lookup(Product(it.name, it.brand, it)) }
        val troubles = LinkedHashMap<FoodSource, SourceState>()
        for (p in remotes) p.state().let { if (!it.ok && it != SourceState.Off && it != SourceState.KeyMissing) troubles[p.source] = it }
        val asked = remotes.filter { it.state().ok }
        val answers = coroutineScope {
            val tries = asked.map { p -> async(start = CoroutineStart.LAZY) { ask(p, code) } }
            var hit: Product? = null
            suspend fun look() { hit = tries.filter { it.isCompleted }.firstNotNullOfOrNull { it.await().product?.takeIf { p -> p.food != null } } }
            for (t in tries) {
                t.start()
                withTimeoutOrNull(patienceMs) { t.join() }
                look()
                if (hit != null) break
            }
            // All of them are asked by now, and whoever knows it first is good enough
            while (hit == null) {
                val left = tries.filter { !it.isCompleted }
                if (left.isNotEmpty()) select<Unit> { left.forEach { it.onJoin {} } }
                look()
                if (left.isEmpty()) break
            }
            if (hit != null) { tries.forEach { it.cancel() }; listOf(Answer(hit, null)) } else tries.awaitAll()
        }
        answers.firstNotNullOfOrNull { it.product?.takeIf { p -> p.food != null } }?.let { return Lookup(it) }
        asked.zip(answers).forEach { (p, a) -> if (a.trouble != null) troubles[p.source] = a.trouble }
        val named = answers.firstNotNullOfOrNull { it.product } ?: try { withTimeoutOrNull(timeoutMs) { names(code) } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (named == null && answers.none { it.trouble == null }) throw SourceProblem(troubles.values.lastOrNull() ?: SourceState.Off)
        return Lookup(named, troubles)
    }

    private suspend fun ask(p: FoodSearchProvider, code: String): Answer = try {
        withTimeoutOrNull(timeoutMs) { Answer(p.product(code), null) } ?: Answer(null, SourceState.Slow)
    } catch (e: CancellationException) {
        throw e
    } catch (e: SourceProblem) {
        Answer(null, e.state)
    } catch (e: Exception) {
        Answer(null, SourceState.Failed)
    }
}

// ---- Matching, merging and ordering ----

/** Lower case, without accents or punctuation: "Crème Fraîche, 30%" is creme, fraiche, 30. */
fun foodWords(text: String): List<String> = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("['’]"), "")
    .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

/** UPC-A codes are EAN-13 codes without their leading zero, so zeros in front don't count. */
fun barcodeKey(code: String?): String? = code?.filter { it.isDigit() }?.trimStart('0')?.takeIf { it.length >= 6 }

/** The same for "Chicken Breast, Raw" and "raw chicken breast", and for a name that repeats its brand. */
fun foodKey(f: FoodItem): String {
    val brand = foodWords(f.brand).toSortedSet()
    val name = foodWords(f.name).map { if (it.length > 3 && it.endsWith("s") && !it.endsWith("ss")) it.dropLast(1) else it }.toSortedSet()
    return (name - brand).ifEmpty { name }.joinToString(" ") + "|" + brand.joinToString(" ")
}

/** Matching barcodes, or the same name and brand with about the same calories. Two flavors can share a name, so their numbers have to agree. */
fun sameFood(a: FoodItem, b: FoodItem): Boolean {
    if (a.source == FoodSource.RECIPE || b.source == FoodSource.RECIPE) return false
    val code = barcodeKey(a.barcode)
    if (code != null && code == barcodeKey(b.barcode)) return true
    return a.perServing == b.perServing && foodKey(a) == foodKey(b) && abs(a.kcal - b.kcal) <= maxOf(8.0, maxOf(a.kcal, b.kcal) * 0.1)
}

/** Yours always wins. Otherwise the one that knows more macros does, then the source that comes first. Gaps are filled from the other. */
private fun better(a: FoodItem, b: FoodItem): FoodItem {
    fun known(f: FoodItem) = listOf(f.protein, f.carbs, f.fat).count { it != null }
    val (win, lose) = if (a.mine || (!b.mine && known(a) >= known(b))) a to b else b to a
    val serving = if (win.servingGrams == null && win.servingText.isBlank() && win.perServing == lose.perServing) lose else win
    val used = if (a.id > 0) a else b
    return win.copy(id = used.id, barcode = win.barcode ?: lose.barcode, brand = win.brand.ifBlank { lose.brand }, servingGrams = serving.servingGrams, servingText = serving.servingText, servings = serving.servings,
        lastUsed = used.lastUsed, uses = used.uses, lastAmount = used.lastAmount, lastUnit = used.lastUnit)
}

/** One entry per food. Pass the sources in order of priority. */
fun mergeFoods(all: List<FoodItem>): List<FoodItem> {
    val out = mutableListOf<FoodItem>()
    val keys = mutableListOf<Pair<String?, String>>()
    for (f in all) {
        // Worked out once per food, because every food is compared with every other
        val (code, key) = barcodeKey(f.barcode) to foodKey(f)
        val i = out.indices.firstOrNull { (code != null && code == keys[it].first || key == keys[it].second) && sameFood(out[it], f) }
        if (i == null) { out.add(f); keys.add(code to key) }
        else { out[i] = better(out[i], f); keys[i] = barcodeKey(out[i].barcode) to foodKey(out[i]) }
    }
    return out
}

/** Best match first: every word typed, then foods you've used, complete macros and short names. Ties keep the order of the sources. */
fun rankFoods(query: String, items: List<FoodItem>): List<FoodItem> {
    val words = foodWords(query)
    if (words.isEmpty()) return items
    fun score(f: FoodItem): Double {
        val name = foodWords(f.name)
        val all = name + foodWords(f.brand)
        val hit = words.count { w -> all.any { it.startsWith(w) } } / words.size.toDouble()
        return hit * 4 + (if (name.sorted() == words.sorted()) 1.5 else if (name.take(words.size) == words) 0.7 else 0.0) + (if (f.id > 0) 1.5 else 0.0) +
            (if (f.complete) 0.6 else 0.0) - minOf(1.0, (name.size - words.size).coerceAtLeast(0) * 0.08)
    }
    return items.map { it to score(it) }.filter { it.second > 0.7 }.sortedByDescending { it.second }.map { it.first }
}

/** Every typed word starts a word of the name or brand. */
private fun hasAll(words: List<String>, f: FoodItem): Boolean = (foodWords(f.name) + foodWords(f.brand)).let { all -> words.all { w -> all.any { it.startsWith(w) } } }

/** What's worth showing from a source that also answers with foods that share only one word: the full matches, or else what comes close. */
fun closest(query: String, items: List<FoodItem>): List<FoodItem> {
    val words = foodWords(query)
    return items.filter { hasAll(words, it) }.ifEmpty { items.filter { f -> val all = foodWords(f.name) + foodWords(f.brand); words.count { w -> all.any { it.startsWith(w) } } * 2 >= words.size } }
}

/** Why foods may be missing from the results, or null when every source that's on has answered. */
fun searchTrouble(states: Map<FoodSource, SourceState>, usdaKey: Boolean): String? {
    val lines = states.filterKeys { it == FoodSource.OFF || it == FoodSource.USDA || it == FoodSource.FATSECRET }.mapNotNull { (source, s) -> when (s) {
        SourceState.RateLimited -> if (source == FoodSource.USDA && !usdaKey) "USDA's shared demo key is used up for now. Your own free key, in Settings under Food Databases, allows 1,000 searches an hour." else "${source.label} has reached its limit. Wait a little, then search again."
        SourceState.Rejected -> "${source.label} doesn't accept the key in Settings under Food Databases."
        SourceState.Blocked -> "${source.label} doesn't accept this network."
        SourceState.Slow -> "${source.label} took too long to answer."
        SourceState.Failed -> "${source.label} couldn't be reached."
        else -> null
    } }
    return if (lines.isEmpty()) null else lines.joinToString(" ") + " Some foods may be missing."
}

/** Saved foods where every typed word starts a word of the name or brand. */
fun findSaved(query: String, foods: List<FoodItem>): List<FoodItem> {
    val words = foodWords(query)
    if (words.isEmpty()) return emptyList()
    return foods.filter { hasAll(words, it) }
}

/** Nothing found, or nothing that has every word. That's when an estimate is worth offering first. */
fun poorResults(r: FoodResults): Boolean {
    val words = foodWords(r.query)
    return r.items.none { hasAll(words, it) }
}
