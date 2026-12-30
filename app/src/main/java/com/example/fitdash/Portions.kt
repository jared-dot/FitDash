package com.example.fitdash

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** How a weight came about. Null means neither: the AI judged it by eye with nothing to go by, or it isn't from an AI at all. */
enum class WeightBasis { SCALE_GRAMS, REFERENCE_ESTIMATE }

/** Something of known size next to the food. `size` is what's used when you haven't given your own. */
enum class Anchor(val label: String, val said: String, val size: String) {
    HAND("My hand", "my hand", ""),
    UTENSILS("Fork or spoon", "a dinner fork or spoon", "about 19 cm long"),
    CARD("Bank card", "a bank card", "85.6 × 54 mm"),
    CAN("Soda can", "a standard 355 ml soda can", "12.2 cm tall, 6.6 cm wide"),
    OTHER("Something else", "another object", "")
}

/** Your own measurements, from Settings. All of them are optional. */
data class PortionReferences(val palm: String = "", val fist: String = "", val thumb: String = "", val anchor: Anchor? = null, val size: String = "") {
    /** One line about each part of the hand you've described. */
    val hand: String get() = listOf("palm" to palm, "fist" to fist, "thumb" to thumb).filter { it.second.isNotBlank() }.joinToString("; ") { "${it.first}: ${it.second.trim()}" }
    /** The size to give for an anchor: yours for the one you chose as default, or else the usual one. */
    fun sizeOf(a: Anchor): String = if (a == Anchor.HAND) hand else size.trim().takeIf { a == anchor && it.isNotEmpty() } ?: a.size
}

/**
 * What stands in for a kitchen scale. `anchors` are in the photo, each with its size as it was known then, and the portions say how much there was,
 * such as "1.5 palms". Kept on the draft as it is, so changing Settings later doesn't change what an earlier photo was measured by.
 */
data class MealReference(val anchors: Map<Anchor, String> = emptyMap(), val portions: Map<MealPart, String> = emptyMap()) {
    val isEmpty get() = anchors.isEmpty() && portions.isEmpty()
    /** "your hand and a bank card" */
    fun names(): String = anchors.map { (a, size) -> if (a == Anchor.OTHER && size.isNotBlank()) size.substringBefore(',').trim() else a.said.replace("my ", "your ") }.ifEmpty { listOf("the portions you described") }
        .let { if (it.size == 1) it[0] else it.dropLast(1).joinToString(", ") + " and " + it.last() }

    fun json(): String = JSONObject().put("anchors", JSONArray(anchors.map { (a, size) -> JSONObject().put("kind", a.name).put("size", size) }))
        .put("portions", JSONObject().apply { portions.forEach { (p, text) -> put(p.key, text) } }).toString()

    companion object {
        /** Null for nothing, and for anything that can't be read. */
        fun read(text: String?): MealReference? = if (text.isNullOrBlank()) null else runCatching {
            val o = JSONObject(text)
            val list = o.optJSONArray("anchors") ?: JSONArray()
            val anchors = (0 until list.length()).mapNotNull { i -> list.getJSONObject(i).let { x -> Anchor.entries.firstOrNull { it.name == x.optString("kind") }?.let { it to x.optString("size") } } }.toMap()
            val said = o.optJSONObject("portions") ?: JSONObject()
            MealReference(anchors, MealPart.entries.mapNotNull { p -> said.optString(p.key).takeIf { it.isNotBlank() }?.let { p to it } }.toMap()).takeIf { !it.isEmpty }
        }.getOrNull()
    }
}

/** The part of the prompt that takes the scale's place. Parts that were weighed are left to the scale. `one` is the food's name when there's only one. */
fun referencePrompt(r: MealReference, weighed: Set<MealPart>, photo: Boolean, one: String? = null): String = buildString {
    appendLine(if (weighed.isEmpty()) "I had no kitchen scale. Estimate the weights from these references:" else "I couldn't weigh everything. For the rest, estimate the weights from these references:")
    if (photo) r.anchors.forEach { (a, size) ->
        appendLine("- In the photo for scale: " + if (a == Anchor.OTHER) size.ifBlank { a.said } else a.said + (if (size.isBlank()) (if (a == Anchor.HAND) ", which I haven't measured, so assume an average adult's" else "") else " ($size)"))
    }
    r.portions.filterKeys { it !in weighed }.forEach { (part, text) -> appendLine("- ${one ?: part.said.replaceFirstChar { it.uppercase() }}: ${text.trim()}") }
    if (!photo) r.anchors[Anchor.HAND]?.takeIf { it.isNotBlank() }?.let { appendLine("- My hand: $it") }
    if (photo && r.anchors.isNotEmpty()) appendLine("Measure each food against the reference first: compare width, length and height, allowing for what's closer to or further from the camera. Then work out its volume, and only then its cooked weight. If the reference isn't in the photo, say so in assumptions.")
    appendLine("Be careful with these weights. Prefer a middle estimate, never use \"high\" confidence for a food that wasn't on a scale, and use \"low\" when it's partly hidden or its depth can't be seen. In assumptions, name the reference you used and the size you read from it.")
}

// ---- Your measurements, in DataStore ----

private val Context.portionStore: DataStore<Preferences> by preferencesDataStore("portion_references", ReplaceFileCorruptionHandler { emptyPreferences() })

object Portions {
    private val palm = stringPreferencesKey("palm")
    private val fist = stringPreferencesKey("fist")
    private val thumb = stringPreferencesKey("thumb")
    private val anchor = stringPreferencesKey("anchor")
    private val size = stringPreferencesKey("size")

    fun flow(c: Context): Flow<PortionReferences> = c.applicationContext.portionStore.data.map { p ->
        PortionReferences(p[palm].orEmpty(), p[fist].orEmpty(), p[thumb].orEmpty(), Anchor.entries.firstOrNull { it.name == p[anchor] }, p[size].orEmpty())
    }
    suspend fun now(c: Context): PortionReferences = flow(c).first()
    suspend fun save(c: Context, r: PortionReferences) {
        c.applicationContext.portionStore.edit { p -> p[palm] = r.palm; p[fist] = r.fist; p[thumb] = r.thumb; p[anchor] = r.anchor?.name.orEmpty(); p[size] = r.size }
    }
}

/** For backups. */
fun PortionReferences.json(): JSONObject = JSONObject().put("palm", palm).put("fist", fist).put("thumb", thumb).put("anchor", anchor?.name.orEmpty()).put("size", size)
fun portionReferences(o: JSONObject): PortionReferences = PortionReferences(o.optString("palm"), o.optString("fist"), o.optString("thumb"), Anchor.entries.firstOrNull { it.name == o.optString("anchor") }, o.optString("size"))

@Composable
fun PortionSettings(restored: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mine by remember { mutableStateOf<PortionReferences?>(null) }
    // Read once, and again when a backup brings other ones. Following the store all the time would put older text back while you're typing.
    LaunchedEffect(restored) { mine = Portions.now(context) }
    val r = mine ?: return
    fun save(next: PortionReferences) { mine = next; scope.launch { Portions.save(context, next) } }
    Text("For meals you can't weigh. Put your hand or an object next to the food, and the AI measures against it. Everything here is optional.", color = Muted, fontSize = 13.sp)
    Text("My hand", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    Entry(r.palm, { save(r.copy(palm = it)) }, "Palm", placeholder = "9 cm wide, 120 g of cooked chicken")
    Entry(r.fist, { save(r.copy(fist = it)) }, "Fist", placeholder = "Same as 1 cup of cooked rice")
    Entry(r.thumb, { save(r.copy(thumb = it)) }, "Thumb", placeholder = "6 cm long, 1 tablespoon of oil")
    Text("Weigh a palm-sized piece once and note it here. That makes every later estimate better.", color = Muted, fontSize = 13.sp)
    Text("Usual object in the photo", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    val choices = listOf<Anchor?>(null) + Anchor.entries
    Picker(choices.map { it?.label ?: "None" }, choices.indexOf(r.anchor)) { save(r.copy(anchor = choices[it], size = "")) }
    if (r.anchor != null && r.anchor != Anchor.HAND) Entry(r.size, { save(r.copy(size = it)) }, if (r.anchor == Anchor.OTHER) "What it is and its size" else "Its size", placeholder = r.anchor.size.ifEmpty { "Blue bowl, 15 cm across" })
}
