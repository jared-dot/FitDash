package com.example.fitdash

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** PENDING is waiting for an estimate, PARSED has one to check, and LOGGED is in the diary. Only LOGGED meals count towards a day. */
enum class DraftStatus { PENDING, PARSED, LOGGED }

/** A meal captured to be estimated later. `photo` is a file name in this app's drafts folder, and `answer` the estimate as JSON, with any changes made since. */
@Entity
data class MealDraft(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val date: String, val meal: Meal, val photo: String? = null,
    val meatGrams: Double? = null, val vegGrams: Double? = null, val sauceGrams: Double? = null,
    /** A MealReference as JSON, and whether the meal went on a scale or is measured against that. */
    val reference: String? = null, val basis: WeightBasis? = null, val note: String = "",
    val status: DraftStatus = DraftStatus.PENDING, val answer: String? = null, val source: FoodSource? = null, val error: String? = null,
    val createdAt: Long, val loggedAt: Long? = null
) {
    val weights get() = MealWeights(meatGrams, vegGrams, sauceGrams, note, MealReference.read(reference))
}

fun draftOf(date: String, meal: Meal, photo: String?, w: MealWeights, now: Long) = MealDraft(date = date, meal = meal, photo = photo, meatGrams = w.meat, vegGrams = w.veg, sauceGrams = w.sauce,
    reference = w.reference?.json(), basis = w.basis, note = w.note.trim(), createdAt = now)

// ---- From PENDING to PARSED to LOGGED ----

/** An estimate arrived, by either way. The scale still outranks it. */
fun MealDraft.parsed(reading: MealReading, from: FoodSource): MealDraft {
    check(status != DraftStatus.LOGGED) { "This meal is already in the diary" }
    val held = holdToScale(reading, weights)
    return copy(status = DraftStatus.PARSED, answer = mealJson(held.items, held.assumptions, held.cutOff), source = from, error = null)
}

/** The estimate to check, or null while there's none. */
fun MealDraft.reading(): MealReading? = if (status != DraftStatus.PARSED || answer == null) null else
    try { readMeal(answer).let { it.copy(warnings = it.warnings + missingParts(it.items, weights)) } } catch (e: MealProblem) { null }

/** Keeps what you changed while checking. Half-typed rows that couldn't be read again are left as they were. */
fun MealDraft.edited(items: List<MealItem>): MealDraft {
    if (status != DraftStatus.PARSED) return this
    val old = reading()
    val text = mealJson(items, old?.assumptions.orEmpty(), old?.cutOff == true)
    return if (runCatching { readMeal(text) }.isSuccess) copy(answer = text) else this
}

/** New details. An estimate that's there already is scaled to the new weights. */
fun MealDraft.described(date: String, meal: Meal, w: MealWeights): MealDraft {
    val next = copy(date = date, meal = meal, meatGrams = w.meat, vegGrams = w.veg, sauceGrams = w.sauce, reference = w.reference?.json(), basis = w.basis, note = w.note)
    val old = reading() ?: return next
    // The same weights leave your corrections alone
    val items = if (w.known == weights.known) withBasis(old.items, w) else holdToScale(old, w).items
    return next.copy(answer = mealJson(items, old.assumptions, old.cutOff))
}

fun MealDraft.failed(why: String): MealDraft = if (status == DraftStatus.PENDING) copy(error = why) else this
/** Throws the estimate away and waits for another. */
fun MealDraft.again(): MealDraft = if (status == DraftStatus.PARSED) copy(status = DraftStatus.PENDING, answer = null, source = null, error = null) else this

/** Only a meal with an estimate can be logged, and only once. Its photo isn't needed after that. */
fun MealDraft.logged(now: Long): MealDraft {
    check(status == DraftStatus.PARSED) { "Only a meal with an estimate can be logged" }
    return copy(status = DraftStatus.LOGGED, loggedAt = now, photo = null, answer = null)
}

/** Diary entries on the draft's own date, whenever it's confirmed. They keep the time the meal was captured. */
fun draftEntries(d: MealDraft, items: List<MealItem>, meal: Meal = d.meal, photo: String? = null): List<FoodLogEntry> = mealEntries(items, d.source ?: FoodSource.PASTE, d.date, meal, d.createdAt, photo)

/** "150 g meat, 1.5 palms of vegetables, measured against my hand" */
fun MealDraft.measured(): String {
    val r = MealReference.read(reference)
    fun part(p: MealPart, g: Double?, name: String) = g?.let { "${fmt(it)} g $name" } ?: r?.portions?.get(p)?.let { "$name: ${it.trim()}" }
    return (listOfNotNull(part(MealPart.MEAT, meatGrams, "meat"), part(MealPart.VEG, vegGrams, "vegetables"), part(MealPart.SAUCE, sauceGrams, "soup or sauce")) +
        listOfNotNull(r?.takeIf { it.anchors.isNotEmpty() }?.let { "measured against ${it.names()}" })).joinToString(", ").replaceFirstChar { it.uppercase() }
}

// ---- Several at once ----

/** Most AI apps take up to 10 pictures in one message. */
const val MOST_AT_ONCE = 10

/** One prompt for several drafts. Every meal carries its draft's id, so an answer can't end up on the wrong one. */
fun batchPrompt(drafts: List<MealDraft>): String = buildString {
    appendLine("I have ${drafts.size} separate meals. Estimate the nutrition of each one on its own.")
    if (drafts.any { it.photo != null }) appendLine("The photos are attached in the same order as the meals below.")
    var photo = 0
    for (d in drafts) {
        appendLine()
        appendLine("Meal with id ${d.id}, ${d.meal.name.lowercase()}, " + if (d.photo != null) "photo ${++photo}:" else "no photo, so go by the note:")
        append(MealPromptBuilder.weighed(d.weights, d.photo != null))
    }
    appendLine()
    val assumes = drafts.any { it.reference != null }
    append(MealPromptBuilder.rules(photo = true, eachAssumes = assumes))
    appendLine()
    appendLine("Return ONLY valid JSON in exactly this form, with one entry per meal, each with the id I gave it, and no other text:")
    append("""{"meals":[{"id":${drafts.first().id},"assumptions":"...","items":[${MealPromptBuilder.item(assumes)}]}]}""")
}

/** Estimates by draft id, and what was wrong with the others. */
class BatchAnswer(val readings: Map<Long, MealReading>, val problems: Map<Long, String>)

fun readBatch(text: String, drafts: List<MealDraft>): BatchAnswer {
    val o = mealObject(text)
    val list = o.optJSONArray("meals") ?: if (o.has("id")) JSONArray().put(o) else throw MealProblem("It has no \"meals\" list. For one meal, open that draft and paste it there.")
    val ids = drafts.map { it.id }.toSet()
    val readings = linkedMapOf<Long, MealReading>()
    val problems = linkedMapOf<Long, String>()
    for (i in 0 until list.length()) {
        val m = list.optJSONObject(i) ?: throw MealProblem("Meal ${i + 1} isn't in the right form.")
        val id = m.optLong("id", -1)
        if (id !in ids) throw MealProblem("Meal ${i + 1} has an id that isn't one of your drafts.")
        if (id in readings) throw MealProblem("The id $id is there twice.")
        try { readings[id] = readMealObject(m) } catch (e: MealProblem) { problems[id] = e.message!! }
    }
    if (readings.isEmpty()) throw MealProblem(problems.values.firstOrNull() ?: "It has no meals in it.")
    return BatchAnswer(readings, problems)
}

fun batchRepair(problem: String, drafts: List<MealDraft>): String = "Your last answer couldn't be used: $problem\n" +
    "Send all the meals again as ONLY valid JSON, with no other text, plain numbers without units, every bracket closed, and these ids: ${drafts.joinToString { "${it.id}" }}. Use exactly this form:\n" +
    """{"meals":[{"id":${drafts.first().id},"assumptions":"...","items":[${MealPromptBuilder.item(false)}]}]}"""

// ---- Photos ----

/** A logged meal's photo stays until the end of the day, for estimating it again. */
fun keepsPhotos(c: Context) = prefs(c).getBoolean("keep_photos", true)

/** The first day that still keeps its photos: today, or none at all when they aren't kept. */
fun photosFrom(today: LocalDate, keep: Boolean): String = if (keep) today.toString() else "9999-12-31"

/** Files no draft or logged food points to any more. New ones are left alone, because a draft being saved right now may not be listed yet. */
fun orphanPhotos(files: Map<String, Long>, used: Collection<String>, now: Long): List<String> = files.filter { (name, at) -> name !in used && now - at > 10 * 60_000 }.keys.toList()

object DraftPhotos {
    private fun folder(c: Context) = File(c.filesDir, "drafts").apply { mkdirs() }
    fun file(c: Context, name: String) = File(folder(c), name)
    /** Moves the picture being scanned to where it stays until the draft is done. */
    suspend fun keep(c: Context): String? = withContext(Dispatchers.IO) {
        val from = MealPhoto.file(c)
        if (!from.exists()) null else "${UUID.randomUUID()}.jpg".also { from.copyTo(file(c, it)) }
    }
    /** Deletes a picture once no other draft or logged food uses it. */
    suspend fun drop(c: Context, name: String?) = withContext(Dispatchers.IO) { if (name != null) database(c).food().let { if (name !in it.draftPhotos() && name !in it.loggedPhotos()) file(c, name).delete() } }
    /** Clears up after anything that went wrong halfway, and forgets drafts that were logged over a week ago and the photos of earlier days. */
    suspend fun tidy(c: Context, today: LocalDate = LocalDate.now()) = withContext(Dispatchers.IO) {
        val dao = database(c).food()
        val now = System.currentTimeMillis()
        dao.dropLogged(now - 7 * 86_400_000L)
        dao.forgetPhotos(photosFrom(today, keepsPhotos(c)))
        orphanPhotos(folder(c).listFiles().orEmpty().associate { it.name to it.lastModified() }, dao.draftPhotos() + dao.loggedPhotos(), now).forEach { file(c, it).delete() }
    }
}

/** Opens Android's share sheet with the drafts' photos and the prompt, because a photo taken in this app isn't in your gallery. */
fun shareDrafts(c: Context, drafts: List<MealDraft>, prompt: String) = sharePhotos(c, drafts.mapNotNull { it.photo }.map { DraftPhotos.file(c, it) }, prompt)
fun sharePhotos(c: Context, files: List<File>, prompt: String) {
    val photos = files.filter { it.exists() }.map { FileProvider.getUriForFile(c, "${c.packageName}.files", it) }
    if (photos.isEmpty()) { toast(c, "There's no photo to share"); return }
    val intent = if (photos.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, photos[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(photos))
    intent.setType("image/jpeg").putExtra(Intent.EXTRA_TEXT, prompt).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = ClipData.newRawUri("Meal", photos[0]).apply { photos.drop(1).forEach { addItem(ClipData.Item(it)) } }
    c.startActivity(Intent.createChooser(intent, "Send to your AI app"))
}

// ---- Asking the AI ----

/** Works through drafts one at a time, apart from any screen. A failure is kept on its draft, which stays pending and can be tried again. */
object DraftQueue {
    private val scope = backgroundScope(Dispatchers.Main)
    var working by mutableStateOf<Set<Long>>(emptySet())
        private set

    fun estimate(c: Context, ids: List<Long>) {
        val app = c.applicationContext
        val dao = database(app).food()
        val fresh = ids.filter { it !in working }
        working = working + fresh
        scope.launch {
            var stopped = false
            for (id in fresh) try {
                val d = dao.draft(id)
                if (stopped || d == null || d.status != DraftStatus.PENDING) continue
                val image = d.photo?.let { DraftPhotos.file(app, it) }?.takeIf { it.exists() }?.let { f -> withContext(Dispatchers.IO) { Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) } }
                if (image == null && d.photo != null && d.note.isBlank()) throw MealProblem("The photo isn't on this phone any more. Add a note about the meal, then try again.")
                val (ai, reading) = AiSetup.estimate(app, image, d.weights)
                dao.changeDraft(id) { if (it.status == DraftStatus.PENDING) it.parsed(reading, ai.preset.source) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                dao.changeDraft(id) { it.failed(e.message ?: "Something went wrong. Try again.") }
                // No connection, a refused key or a used-up limit would stop the next one as well. An answer that couldn't be read wouldn't.
                if (e is AiProblem && e.kind !in setOf(AiTrouble.UNREADABLE, AiTrouble.REFUSED, AiTrouble.BLIND)) stopped = true
            } catch (e: Exception) {
                val why = unexpected(e)
                dao.changeDraft(id) { it.failed(why) }
            } finally {
                working = working - id
            }
        }
    }
}
