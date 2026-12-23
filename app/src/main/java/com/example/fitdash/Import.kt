package com.example.fitdash

import android.content.Context
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.NutritionRecord
import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt

private const val KG = 2.20462

/** What's in the app already, so nothing is added twice. */
class Existing(val foods: List<FoodLogEntry> = emptyList(), val sets: List<SetEntry> = emptyList(), val activities: List<PastActivity> = emptyList(), val body: List<BodyEntry> = emptyList(),
    val ids: Set<String> = emptySet(), val aliases: Map<String, ExerciseAlias> = emptyMap(), val mapping: Map<String, ExerciseMapping> = emptyMap())

suspend fun existing(c: Context): Existing = database(c).let { db ->
    Existing(db.food().entriesSince(""), db.sets().snapshot(), db.sync().activitiesNow(), db.sets().bodySnapshot(), db.sync().importedIds().toSet(),
        db.sets().aliasSnapshot().associateBy { it.rawName }, db.sets().mappingSnapshot().associateBy { it.name })
}

/** What an import would add, worked out before anything is saved. `skipped` says why each other row stays out. */
data class ImportPlan(val foods: List<FoodLogEntry> = emptyList(), val sets: List<SetEntry> = emptyList(), val cleaned: List<ExerciseAlias> = emptyList(), val activities: List<PastActivity> = emptyList(),
    val weights: List<BodyEntry> = emptyList(), val ids: List<String> = emptyList(), val already: Int = 0, val skipped: Map<String, Int> = emptyMap(), val rows: Int = 0) {
    val size get() = foods.size + sets.size + activities.size + weights.size
    /** "412 foods and 3 weigh-ins" */
    val summary: String get() {
        fun n(count: Int, one: String, many: String) = if (count == 0) null else "%,d %s".format(count, if (count == 1) one else many)
        val parts = listOfNotNull(n(foods.size, "food", "foods"), n(sets.size, "set", "sets"), n(activities.size, "activity", "activities"), n(weights.size, "weigh-in", "weigh-ins"))
        return if (parts.size < 2) parts.firstOrNull() ?: "nothing new" else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }
    val days get() = (foods.map { it.date } + sets.map { it.date } + activities.map { it.date } + weights.map { it.date }).distinct().sorted()
}

private class Skips { val counts = linkedMapOf<String, Int>(); fun add(why: String, n: Int = 1) { counts[why] = (counts[why] ?: 0) + n } }

const val TAKEN = "on days that already have food"

/** Days whose food came from somewhere other than `source`. Adding a second app's copy of those days would count meals twice. */
private fun takenDays(foods: List<FoodLogEntry>, source: FoodSource): Set<String> = foods.filter { it.run == 0L || it.source != source }.map { it.date }.toSet()

private fun foodKeyOf(e: FoodLogEntry) = listOf(e.date, e.meal, e.name.lowercase(), e.kcal.roundToInt(), e.protein.roundToInt())

// ---- Health Connect ----

/** Records from other apps, each with its id in Health Connect. */
class History(val foods: List<Pair<String, FoodLogEntry>>, val activities: List<Pair<String, PastActivity>>)

/** A meal another app shared. It keeps the date and time it had where it was logged. */
fun foodFrom(r: NutritionRecord, app: String, zone: ZoneId): FoodLogEntry? {
    val macros = Macros(0.0, r.protein?.inGrams ?: 0.0, r.totalCarbohydrate?.inGrams ?: 0.0, r.totalFat?.inGrams ?: 0.0)
    val kcal = r.energy?.inKilocalories ?: macros.fromMacros
    if (kcal <= 0 && macros.fromMacros <= 0) return null
    val start = r.startTime.atOffset(r.startZoneOffset ?: zone.rules.getOffset(r.startTime))
    val meal = when (r.mealType) {
        MealType.MEAL_TYPE_BREAKFAST -> Meal.Breakfast
        MealType.MEAL_TYPE_LUNCH -> Meal.Lunch
        MealType.MEAL_TYPE_DINNER -> Meal.Dinner
        MealType.MEAL_TYPE_SNACK -> Meal.Snacks
        // An entry for the whole day has no meal
        else -> if (Duration.between(r.startTime, r.endTime) > Duration.ofHours(3)) Meal.Snacks else mealAt(start.hour)
    }
    return FoodLogEntry(date = start.toLocalDate().toString(), meal = meal, name = r.name?.trim()?.takeIf { it.isNotEmpty() } ?: "$meal from $app", source = FoodSource.HEALTH, amount = 1.0, unit = FoodUnit.SERVING,
        amountText = "1 serving", kcal = kcal, protein = macros.protein, carbs = macros.carbs, fat = macros.fat, note = "From $app through Health Connect", at = r.startTime.toEpochMilli())
}

fun activityFrom(r: ExerciseSessionRecord, app: String, zone: ZoneId): PastActivity? {
    val minutes = Duration.between(r.startTime, r.endTime).toMinutes().toInt()
    if (minutes < 1) return null
    val date = r.startTime.atOffset(r.startZoneOffset ?: zone.rules.getOffset(r.startTime)).toLocalDate()
    return PastActivity(date = date.toString(), name = r.title?.trim()?.takeIf { it.isNotEmpty() } ?: Health.activityNames[r.exerciseType] ?: "Workout", start = r.startTime.toEpochMilli(), minutes = minutes,
        notes = r.notes?.trim().orEmpty().take(500), app = app)
}

private val lifting = setOf("strength training", "weightlifting", "weight training", "weights", "strength", "gym")

/**
 * Leaves out what was imported before, by its id. A session that overlaps one that's there already is the same workout from a second app,
 * and strength training on a day with sets in your log is your watch's record of that workout.
 */
fun planHistory(h: History, have: Existing, addToTaken: Boolean): ImportPlan {
    val skips = Skips()
    val taken = if (addToTaken) emptySet() else takenDays(have.foods, FoodSource.HEALTH)
    val (oldFoods, newFoods) = h.foods.distinctBy { it.first }.partition { it.first in have.ids }
    val (busy, foods) = newFoods.partition { it.second.date in taken }
    if (busy.isNotEmpty()) skips.add(TAKEN, busy.size)
    val logged = have.sets.filter { it.done }.map { it.date }.toSet()
    val (oldActivities, newActivities) = h.activities.distinctBy { it.first }.partition { it.first in have.ids }
    val kept = mutableListOf<Pair<String, PastActivity>>()
    val seen = mutableListOf<String>()
    fun span(a: PastActivity) = a.start!!..(a.start + a.minutes * 60_000L)
    for (x in newActivities.sortedByDescending { it.second.minutes }) {
        val a = x.second
        val twin = (have.activities.filter { it.date == a.date } + kept.map { it.second }).any { it.start != null && span(it).first < span(a).last && span(it).last > span(a).first }
        if (a.name.lowercase() in lifting && a.date in logged) skips.add("strength sessions you logged here yourself")
        else if (twin) { skips.add("recorded by two apps"); seen += x.first }
        else kept += x
    }
    return ImportPlan(foods.map { it.second }, activities = kept.map { it.second }.sortedBy { it.start }, ids = foods.map { it.first } + kept.map { it.first } + seen,
        already = oldFoods.size + oldActivities.size, skipped = skips.counts, rows = h.foods.size + h.activities.size)
}

// ---- Files ----

/** The choices next to the columns. `kilograms` and `dayFirst` only matter when the file doesn't say. */
data class ImportOptions(val dayFirst: Boolean = false, val kilograms: Boolean = false, val addToTaken: Boolean = false)

/** Null when the heading doesn't name a unit. */
fun headingKilograms(heading: String?): Boolean? = heading?.lowercase()?.let { h -> if (Regex("\\b(kgs?|kilograms?|kilos?)\\b").containsMatchIn(h)) true else if (Regex("\\b(lbs?|pounds?)\\b").containsMatchIn(h)) false else null }

/** What's still missing before the rows can be read, or null. */
fun missingColumns(kind: ImportKind, columns: Map<Field, Int>): String? = when {
    Field.DATE !in columns -> "Choose the column with the date."
    kind == ImportKind.FOOD && Field.KCAL !in columns && !columns.keys.containsAll(listOf(Field.PROTEIN, Field.CARBS, Field.FAT)) -> "Choose the column with the calories."
    kind == ImportKind.WORKOUT && Field.EXERCISE !in columns -> "Choose the column with the exercise's name."
    kind == ImportKind.WORKOUT && Field.REPS !in columns && Field.MINUTES !in columns -> "Choose the column with the reps or the minutes."
    kind == ImportKind.WEIGHT && Field.WEIGHT !in columns && Field.BODY_FAT !in columns -> "Choose the column with the weight."
    else -> null
}

fun planTable(t: Table, kind: ImportKind, columns: Map<Field, Int>, options: ImportOptions, have: Existing, zone: ZoneId, today: LocalDate): ImportPlan {
    if (missingColumns(kind, columns) != null) return ImportPlan(rows = t.rows.size)
    val skips = Skips()
    fun heading(f: Field) = columns[f]?.let { t.head.getOrNull(it) }
    val dated = t.rows.mapNotNull { r ->
        fun at(f: Field) = columns[f]?.let { r.getOrNull(it) }?.trim().orEmpty()
        val date = readDate(at(Field.DATE), options.dayFirst, zone)
        // Totals often come without a date
        val total = listOf(Field.FOOD, Field.MEAL, Field.EXERCISE, Field.DATE).any { at(it).lowercase().trimEnd(':') in setOf("total", "totals", "daily total", "daily totals", "summary") }
        if (total) { skips.add("totals"); null } else if (date == null) { skips.add("without a date"); null } else if (date > today.plusDays(7) || date.year < 1990) { skips.add("with a date that can't be right"); null }
        else DatedRow(date, readTime(at(Field.TIME).ifEmpty { at(Field.DATE) }, zone), ::at)
    }
    return when (kind) {
        ImportKind.FOOD -> planFoods(dated, heading(Field.KCAL), options, have, zone, skips)
        ImportKind.WORKOUT -> planWorkouts(dated, headingKilograms(heading(Field.LOAD)) ?: options.kilograms, have, zone, skips)
        ImportKind.WEIGHT -> planWeights(dated, headingKilograms(heading(Field.WEIGHT)) ?: options.kilograms, have, skips)
    }.copy(rows = t.rows.size, skipped = skips.counts)
}

private class DatedRow(val date: LocalDate, val time: java.time.LocalTime?, val at: (Field) -> String) {
    fun number(f: Field) = readNumber(at(f))
}

private fun planFoods(lines: List<DatedRow>, energy: String?, options: ImportOptions, have: Existing, zone: ZoneId, skips: Skips): ImportPlan {
    val kj = energy != null && Regex("kj|kilojoule", RegexOption.IGNORE_CASE).containsMatchIn(energy)
    val all = lines.mapNotNull { l ->
        val protein = l.number(Field.PROTEIN); val carbs = l.number(Field.CARBS); val fat = l.number(Field.FAT)
        val macros = Macros(0.0, protein ?: 0.0, carbs ?: 0.0, fat ?: 0.0)
        val kcal = l.number(Field.KCAL)?.let { if (kj) it / 4.184 else it } ?: macros.fromMacros
        if (kcal <= 0 && macros.fromMacros <= 0) { skips.add("without calories"); return@mapNotNull null }
        if (listOf(kcal, macros.protein, macros.carbs, macros.fat).any { it < 0 || it > 20_000 }) { skips.add("with impossible numbers"); return@mapNotNull null }
        val meal = mealNamed(l.at(Field.MEAL)) ?: l.time?.let { mealAt(it.hour) } ?: Meal.Snacks
        // MyFitnessPal's own export has one row per meal and no food names
        FoodLogEntry(date = l.date.toString(), meal = meal, name = l.at(Field.FOOD).ifEmpty { "$meal, all foods" }.take(200), brand = l.at(Field.BRAND), source = FoodSource.IMPORT, amount = 1.0, unit = FoodUnit.SERVING,
            amountText = l.at(Field.AMOUNT).ifEmpty { "1 serving" }.take(60), kcal = kcal, protein = macros.protein, carbs = macros.carbs, fat = macros.fat, note = l.at(Field.NOTE).take(500),
            at = LocalDateTime.of(l.date, l.time ?: usualTime(meal)).atZone(zone).toInstant().toEpochMilli())
    }
    val taken = if (options.addToTaken) emptySet() else takenDays(have.foods, FoodSource.IMPORT)
    val (busy, open) = all.partition { it.date in taken }
    if (busy.isNotEmpty()) skips.add(TAKEN, busy.size)
    // Two identical coffees in one file are two coffees, so rows are only skipped as often as they're there already
    val before = have.foods.filter { it.run != 0L && it.source == FoodSource.IMPORT }.groupingBy { foodKeyOf(it) }.eachCount()
    val fresh = open.groupBy { foodKeyOf(it) }.flatMap { (key, list) -> list.drop(before[key] ?: 0) }.sortedBy { it.at }
    return ImportPlan(foods = fresh, already = open.size - fresh.size)
}

private fun planWorkouts(lines: List<DatedRow>, kilograms: Boolean, have: Existing, zone: ZoneId, skips: Skips): ImportPlan {
    val sets = mutableListOf<SetEntry>()
    val activities = mutableListOf<PastActivity>()
    for (l in lines) {
        val name = l.at(Field.EXERCISE).take(120)
        val reps = l.number(Field.REPS)?.toInt() ?: 0
        val minutes = readMinutes(l.at(Field.MINUTES)) ?: 0.0
        if (name.isEmpty()) skips.add("without a name")
        // MyFitnessPal's correction for steps isn't something you did
        else if ("calorie adjustment" in name.lowercase()) skips.add("step adjustments")
        else if (reps in 1..1000) {
            val weight = (l.number(Field.LOAD) ?: 0.0).let { if (kilograms) Math.round(it * KG * 10) / 10.0 else it }.coerceAtLeast(0.0)
            val category = l.at(Field.CATEGORY).let { c -> categories.firstOrNull { it.equals(c, ignoreCase = true) } ?: categoryOf("", name).let { if (it == "Other") "" else it } }
            val role = SessionRole.entries.firstOrNull { it.label.equals(l.at(Field.ROLE), ignoreCase = true) }
            repeat((l.number(Field.SETS)?.toInt() ?: 1).coerceIn(1, 50)) { sets += SetEntry(date = l.date.toString(), exercise = name, category = category, weight = weight, reps = reps, notes = l.at(Field.NOTE).take(500),
                sessionRole = role ?: SessionRole.PRIMARY, roleFrom = if (role == null) RoleFrom.AUTO else RoleFrom.IMPORT) }
        } else if (minutes >= 1) activities += PastActivity(date = l.date.toString(), name = name, start = l.time?.let { LocalDateTime.of(l.date, it).atZone(zone).toInstant().toEpochMilli() }, minutes = minutes.roundToInt(),
            kcal = l.number(Field.BURNED)?.takeIf { it > 0 }, notes = l.at(Field.NOTE).take(500), app = "Imported")
        else skips.add("without reps or minutes")
    }
    val (fresh, cleaned) = setsToAdd(sets, have.sets, have.aliases, have.mapping)
    fun key(a: PastActivity) = listOf(a.date, a.name.lowercase(), a.minutes)
    val before = have.activities.groupingBy { key(it) }.eachCount()
    val new = activities.groupBy { key(it) }.flatMap { (k, list) -> list.drop(before[k] ?: 0) }
    return ImportPlan(sets = fresh, cleaned = cleaned, activities = new.sortedBy { it.date }, already = sets.size - fresh.size + activities.size - new.size)
}

private fun planWeights(lines: List<DatedRow>, kilograms: Boolean, have: Existing, skips: Skips): ImportPlan {
    val read = lines.mapNotNull { l ->
        val lbs = l.number(Field.WEIGHT)?.let { if (kilograms) it * KG else it }?.let { Math.round(it * 10) / 10.0 }?.takeIf { it in 40.0..1100.0 }
        val fat = l.number(Field.BODY_FAT)?.takeIf { it in 2.0..75.0 }
        if (lbs == null && fat == null) { skips.add("without a weight"); null } else BodyEntry(l.date.toString(), lbs, fat, IMPORTED)
    }
    // The last row of a day wins, and what you already have for a day stays. Only gaps are filled.
    val days = read.groupBy { it.date }.map { (date, list) -> BodyEntry(date, list.lastOrNull { it.weight != null }?.weight, list.lastOrNull { it.fat != null }?.fat, IMPORTED) }
    val old = have.body.associateBy { it.date }
    val fresh = days.mapNotNull { d -> val o = old[d.date] ?: return@mapNotNull d; o.copy(weight = o.weight ?: d.weight, fat = o.fat ?: d.fat).takeIf { it != o } }
    return ImportPlan(weights = fresh.sortedBy { it.date }, already = days.size - fresh.size)
}

// ---- Saving and undoing ----

/** Saves the plan as one import. All of it goes in, or none of it. */
suspend fun saveImport(c: Context, label: String, plan: ImportPlan) {
    val db = database(c)
    db.withTransaction {
        val old = db.sets().bodySnapshot().associateBy { it.date }
        val run = db.sync().addRun(ImportRun(at = System.currentTimeMillis(), label = label, summary = plan.summary))
        plan.foods.chunked(500).forEach { some -> db.food().log(some.map { it.copy(id = 0, run = run) }) }
        plan.activities.chunked(500).forEach { some -> db.sync().addActivities(some.map { it.copy(id = 0, run = run) }) }
        db.sync().addImported(plan.ids.map { ImportedRecord(it, run) })
        val sets = addSets(db.sets(), plan.sets, plan.cleaned)
        db.sets().saveBody(plan.weights)
        db.sync().updateRun(ImportRun(run, System.currentTimeMillis(), label, plan.summary, undoText(sets, plan.weights, old)))
    }
}

/** Set ids, and for each weigh-in which numbers the import brought. */
fun undoText(sets: List<Long>, weights: List<BodyEntry>, old: Map<String, BodyEntry>): String = JSONObject().put("sets", JSONArray(sets))
    .put("weights", JSONObject().apply { weights.forEach { w -> put(w.date, (if (old[w.date] == null) "n" else "") + (if (w.weight != null && old[w.date]?.weight == null) "w" else "") + if (w.fat != null && old[w.date]?.fat == null) "f" else "") } }).toString()

/** The weigh-ins without what the import brought. One with nothing left has no numbers and is deleted. One you've typed over since is yours and stays. */
fun withoutImported(undo: String, body: List<BodyEntry>): List<BodyEntry> {
    val added = JSONObject(undo).optJSONObject("weights") ?: return emptyList()
    return body.filter { added.has(it.date) && ('n' !in added.getString(it.date) || it.source == IMPORTED) }.map { b -> val what = added.getString(b.date); b.copy(weight = b.weight.takeIf { 'w' !in what }, fat = b.fat.takeIf { 'f' !in what }) }
}

suspend fun undoImport(c: Context, run: ImportRun) {
    val db = database(c)
    db.withTransaction {
        db.sync().dropFoods(run.id); db.sync().dropActivities(run.id); db.sync().dropImported(run.id)
        val sets = JSONObject(run.undo.ifBlank { "{}" }).optJSONArray("sets")
        if (sets != null) (0 until sets.length()).map { sets.getLong(it) }.chunked(500).forEach { db.sync().dropSets(it) }
        if (run.undo.isNotBlank()) for (b in withoutImported(run.undo, db.sets().bodySnapshot())) if (b.weight == null && b.fat == null) db.sets().deleteBody(b) else db.sets().saveBody(listOf(b))
        db.sync().deleteRun(run)
    }
}
