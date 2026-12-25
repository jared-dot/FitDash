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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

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
    val createdAt: Long, val loggedAt: Long? = null,
    /** When an AI was asked about it, until the answer is there. It's saved, so the work is picked up again even after the app was closed. */
    val asked: Long? = null,
    /** For another estimate of a food that's in the diary: which entry, its name, what was left of it as JSON, and the photo of that. */
    val entryId: Long? = null, val food: String? = null, val leftover: String? = null, val afterPhoto: String? = null
) {
    val weights get() = MealWeights(meatGrams, vegGrams, sauceGrams, note, MealReference.read(reference))
    val left get() = readLeftover(leftover)
}

fun Waste.json(): String = JSONObject().put("grams", grams).put("kind", kind?.name).put("note", note).put("inedible", inedible).toString()
fun readLeftover(text: String?): Waste = text?.let { t -> runCatching { JSONObject(t) }.getOrNull() }?.let { o ->
    Waste(o.optDouble("grams").takeIf { !it.isNaN() } ?: 0.0, o.optString("note").takeIf { it.isNotBlank() && !o.isNull("note") }, kind = WasteKind.entries.firstOrNull { it.name == o.optString("kind") }, inedible = o.optDouble("inedible").takeIf { !it.isNaN() }) } ?: Waste()

fun draftOf(date: String, meal: Meal, photo: String?, w: MealWeights, now: Long) = MealDraft(date = date, meal = meal, photo = photo, meatGrams = w.meat, vegGrams = w.veg, sauceGrams = w.sauce,
    reference = w.reference?.json(), basis = w.basis, note = w.note.trim(), createdAt = now)

// ---- From PENDING to PARSED to LOGGED ----

fun MealDraft.askedAt(now: Long): MealDraft = if (status == DraftStatus.PENDING) copy(asked = now, error = null) else this
/** Not asking after all. An answer that's on its way is ignored. */
fun MealDraft.stopped(): MealDraft = copy(asked = null)

/** An estimate arrived, by either way. The scale still outranks it. */
fun MealDraft.parsed(reading: MealReading, from: FoodSource): MealDraft {
    check(status != DraftStatus.LOGGED) { "This meal is already in the diary" }
    val held = if (food != null) asOne(reading, food, weights, left) else holdToScale(reading, weights).asAsked(note)
    return copy(status = DraftStatus.PARSED, answer = mealJson(held.items, held.assumptions, held.cutOff, held.notice), source = from, error = null, asked = null)
}

/** The estimate to check, or null while there's none. */
fun MealDraft.reading(): MealReading? = if (status != DraftStatus.PARSED || answer == null) null else
    try { readMeal(answer).let { if (food != null) it else it.copy(warnings = it.warnings + missingParts(it.items, weights)) } } catch (e: MealProblem) { null }

/** Keeps what you changed while checking. Half-typed rows that couldn't be read again are left as they were. */
fun MealDraft.edited(items: List<MealItem>): MealDraft {
    if (status != DraftStatus.PARSED) return this
    val old = reading()
    val text = mealJson(items, old?.assumptions.orEmpty(), old?.cutOff == true, old?.notice)
    return if (runCatching { readMeal(text) }.isSuccess) copy(answer = text) else this
}

/** New details. An estimate that's there already is scaled to the new weights. */
fun MealDraft.described(date: String, meal: Meal, w: MealWeights): MealDraft {
    val next = copy(date = date, meal = meal, meatGrams = w.meat, vegGrams = w.veg, sauceGrams = w.sauce, reference = w.reference?.json(), basis = w.basis, note = w.note)
    val old = reading() ?: return next
    // The same weights leave your corrections alone
    val items = if (w.known == weights.known) withBasis(old.items, w) else holdToScale(old, w).items
    return next.copy(answer = mealJson(items, old.assumptions, old.cutOff, old.notice))
}

fun MealDraft.failed(why: String): MealDraft = if (status == DraftStatus.PENDING) copy(error = why, asked = null) else this
/** Throws the estimate away and waits for another. */
fun MealDraft.again(): MealDraft = if (status == DraftStatus.PARSED) copy(status = DraftStatus.PENDING, answer = null, source = null, error = null, asked = null) else this

/** Only a meal with an estimate can be logged, and only once. Its photo isn't needed after that. */
fun MealDraft.logged(now: Long): MealDraft {
    check(status == DraftStatus.PARSED) { "Only a meal with an estimate can be logged" }
    return copy(status = DraftStatus.LOGGED, loggedAt = now, photo = null, afterPhoto = null, answer = null)
}

/** Diary entries on the draft's own date, whenever it's confirmed. They keep the time the meal was captured. */
fun draftEntries(d: MealDraft, items: List<MealItem>, meal: Meal = d.meal, photo: String? = null): List<FoodLogEntry> = mealEntries(items, d.source ?: FoodSource.PASTE, d.date, meal, d.createdAt, photo, d.note)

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

/** As many meals from the top as fit in one message with all their pictures, and always at least one. */
fun atOnce(meals: List<MealDraft>, pictures: (MealDraft) -> Int): List<MealDraft> {
    var sum = 0
    return meals.take(MOST_AT_ONCE).takeWhile { sum += pictures(it); sum <= MOST_AT_ONCE || it === meals.first() }
}

/** The question for one draft on its own. `angles` is how many more pictures there are of the meal. */
fun MealDraft.prompt(angles: Int = 0): String = if (food != null) MealPromptBuilder.one(food, weights, photo != null, left, afterPhoto != null, angles) else MealPromptBuilder.build(weights, meal, photo = photo != null, angles = angles)

/** One prompt for several drafts. Every meal carries its draft's id, so an answer can't end up on the wrong one. */
fun batchPrompt(drafts: List<MealDraft>, angles: (MealDraft) -> Int = { 0 }): String = buildString {
    appendLine("I have ${drafts.size} separate meals. Estimate the nutrition of each one on its own.")
    if (drafts.any { it.photo != null }) appendLine("The photos are attached in the same order as the meals below.")
    var photo = 0
    for (d in drafts) {
        appendLine()
        val more = if (d.photo == null) 0 else angles(d)
        appendLine("Meal with id ${d.id}, ${d.meal.name.lowercase()}, " + if (d.photo == null) "no photo, so go by the note:" else if (more == 0) "photo ${photo + 1}:" else "photos ${photo + 1} to ${photo + 1 + more}, all of this one meal, from above and then from lower down:")
        if (d.photo != null) photo += 1 + more
        append(MealPromptBuilder.weighed(d.weights, d.photo != null))
    }
    appendLine()
    val assumes = drafts.any { it.reference != null }
    append(MealPromptBuilder.rules(photo = true, eachAssumes = assumes, angles = drafts.maxOf { if (it.photo == null) 0 else angles(it) }))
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

/** How long a logged meal's photo stays, for looking at it or estimating it again. A meal from last Thursday still has its photo this Thursday. */
const val PHOTO_DAYS = 7L

fun keepsPhotos(c: Context) = prefs(c).getBoolean("keep_photos", true)

/** The first day that still keeps its photos: a week ago, or none at all when they aren't kept. */
fun photosFrom(today: LocalDate, keep: Boolean): String = if (keep) today.minusDays(PHOTO_DAYS).toString() else "9999-12-31"

/**
 * A meal is known by its main picture. More angles of it carry the same name with a number, such as x_2.jpg next to x.jpg, so whatever keeps or deletes
 * the main picture does the same to them, and there's nothing else to look after.
 */
fun angleName(photo: String, n: Int) = photo.removeSuffix(".jpg") + "_$n.jpg"
fun mainPhoto(name: String) = name.replace(Regex("_\\d+\\.jpg$"), ".jpg")

/** Files no draft or logged food points to any more. New ones are left alone, because a draft being saved right now may not be listed yet. */
fun orphanPhotos(files: Map<String, Long>, used: Collection<String>, now: Long): List<String> = files.filter { (name, at) -> mainPhoto(name) !in used && now - at > 10 * 60_000 }.keys.toList()

object DraftPhotos {
    private fun folder(c: Context) = File(c.filesDir, "drafts").apply { mkdirs() }
    fun file(c: Context, name: String) = File(folder(c), name)
    /** The other angles of a kept picture. */
    fun angles(c: Context, photo: String?): List<File> = if (photo == null) emptyList() else (2..MOST_PHOTOS).map { file(c, angleName(photo, it)) }.filter { it.exists() }
    /** Copies the picture being scanned, with its other angles, to where it stays until the draft is done. */
    suspend fun keep(c: Context, from: File = MealPhoto.file(c), angles: List<File> = emptyList()): String? = withContext(Dispatchers.IO) {
        if (!from.exists()) null else "${UUID.randomUUID()}.jpg".also { name -> from.copyTo(file(c, name)); angles.forEachIndexed { i, f -> f.copyTo(file(c, angleName(name, i + 2))) } }
    }
    /** More angles for a meal that's waiting already. */
    suspend fun addAngles(c: Context, photo: String, uris: List<Uri>) { for (uri in uris) (angles(c, photo).size + 2).let { n -> if (n <= MOST_PHOTOS) MealPhoto.saveAngle(c, uri, file(c, angleName(photo, n))) } }
    /** Deletes a picture and its angles once no other draft or logged food uses it. */
    suspend fun drop(c: Context, name: String?) = withContext(Dispatchers.IO) { if (name != null) database(c).food().let { if (name !in it.draftPhotos() && name !in it.loggedPhotos()) { angles(c, name).forEach { f -> f.delete() }; file(c, name).delete() } } }
    /** Clears up after anything that went wrong halfway, and forgets drafts that were logged over a week ago and the photos of meals from before that. */
    suspend fun tidy(c: Context, today: LocalDate = LocalDate.now()) = withContext(Dispatchers.IO) {
        val dao = database(c).food()
        val now = System.currentTimeMillis()
        dao.dropLogged(now - 7 * 86_400_000L)
        dao.forgetPhotos(photosFrom(today, keepsPhotos(c)))
        orphanPhotos(folder(c).listFiles().orEmpty().associate { it.name to it.lastModified() }, dao.draftPhotos() + dao.loggedPhotos(), now).forEach { file(c, it).delete() }
    }
}

/** Opens Android's share sheet with the drafts' photos and the prompt, because a photo taken in this app isn't in your gallery. */
fun shareDrafts(c: Context, drafts: List<MealDraft>, prompt: String) = sharePhotos(c, drafts.flatMap { d -> listOfNotNull(d.photo?.let { DraftPhotos.file(c, it) }) + DraftPhotos.angles(c, d.photo) + listOfNotNull(d.afterPhoto?.let { DraftPhotos.file(c, it) }) }, prompt)
fun sharePhotos(c: Context, files: List<File>, prompt: String) {
    val photos = files.filter { it.exists() }.map { FileProvider.getUriForFile(c, "${c.packageName}.files", it) }
    if (photos.isEmpty()) { toast(c, "There's no photo to share"); return }
    val intent = if (photos.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, photos[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(photos))
    intent.setType("image/jpeg").putExtra(Intent.EXTRA_TEXT, prompt).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = ClipData.newRawUri("Meal", photos[0]).apply { photos.drop(1).forEach { addItem(ClipData.Item(it)) } }
    c.startActivity(Intent.createChooser(intent, "Send to your AI app"))
}

// ---- Asking the AI ----

/**
 * Works through the drafts an AI was asked about, one at a time and apart from any screen. AiWorker keeps it going while the app is closed, and picks it up
 * again if Android ended the app. A failure is kept on its draft, which stays pending on its own day and can be tried again.
 */
object DraftQueue {
    private val scope = backgroundScope(Dispatchers.Main)
    private var job: Job? = null
    private var more = false
    /** The one that's being estimated right now. The others that were asked for are in line. */
    var working by mutableStateOf<Long?>(null)
        private set
    /** The one that's open on the screen, which shows its answer by itself. */
    var open: Long? = null

    fun ask(c: Context, ids: List<Long>) {
        val app = c.applicationContext
        scope.launch {
            val dao = database(app).food()
            ids.forEachIndexed { i, id -> dao.changeDraft(id) { it.askedAt(System.currentTimeMillis() + i) } }
            go(app)
        }
    }

    /** Starts right away, and has Android keep the app alive until it's done. */
    fun go(c: Context) { AiWorker.start(c); run(c) }

    /** The job that ends when nobody is in line any more. There's only ever one. */
    fun run(c: Context): Job {
        more = true
        job?.takeIf { it.isActive }?.let { return it }
        return scope.launch { work(c.applicationContext) }.also { job = it }
    }

    private suspend fun work(app: Context) {
        val dao = database(app).food()
        while (true) {
            more = false
            val d = dao.askedDrafts().firstOrNull() ?: if (more) continue else return
            working = d.id
            try {
                val (ai, reading) = estimate(app, d)
                // Stopped, discarded or pasted in the meantime? Then this answer isn't wanted any more.
                var wanted = false
                val done = dao.changeDraft(d.id) { if (it.status == DraftStatus.PENDING && it.asked != null) { wanted = true; it.parsed(reading, ai.preset.source) } else it }
                if (wanted && done != null) AiNotes.ready(app, done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val why = if (e is IOException) e.message ?: "Something went wrong. Try again." else unexpected(e)
                // No connection, a refused key or a used-up limit would stop the next one as well. An answer that couldn't be read wouldn't.
                val all = e is AiProblem && e.kind !in setOf(AiTrouble.UNREADABLE, AiTrouble.REFUSED, AiTrouble.BLIND, AiTrouble.TIMEOUT, AiTrouble.TOO_LONG)
                val failed = (if (all) dao.askedDrafts().map { it.id } else emptyList()) + d.id
                val stillThere = failed.distinct().mapNotNull { id -> dao.changeDraft(id) { it.failed(why) } }.filter { it.status == DraftStatus.PENDING }
                stillThere.firstOrNull { it.id == d.id }?.let { AiNotes.failed(app, it, stillThere.size) }
            } finally {
                working = null
            }
        }
    }

    private suspend fun estimate(app: Context, d: MealDraft): Pair<AiConfig, MealReading> {
        fun read(f: File): String? = if (f.exists()) Base64.encodeToString(f.readBytes(), Base64.NO_WRAP) else null
        val shots = withContext(Dispatchers.IO) {
            val meal = d.photo?.let { read(DraftPhotos.file(app, it)) }
            Shots(meal, if (meal == null) emptyList() else DraftPhotos.angles(app, d.photo).mapNotNull { read(it) }, d.afterPhoto?.let { read(DraftPhotos.file(app, it)) })
        }
        if (shots.all.isEmpty() && d.photo != null && d.note.isBlank()) throw MealProblem("The photo isn't on this phone any more. Add a note about the meal, then try again.")
        val question = { s: Shots -> if (d.food != null) MealPromptBuilder.one(d.food, d.weights, s.meal != null, d.left, s.after != null, s.angles.size)
            else MealPromptBuilder.build(d.weights, null, eachAssumes = true, photo = s.meal != null, angles = s.angles.size) }
        // Leaving the app can cut a connection that was open at that moment
        return try { AiSetup.estimate(app, shots, question) } catch (e: AiProblem) {
            if (e.kind != AiTrouble.UNREACHABLE) throw e
            delay(3_000)
            AiSetup.estimate(app, shots, question)
        }
    }
}
