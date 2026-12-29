package com.example.fitdash

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.reflect.KClass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/*
 * FitDash's own meals and workouts, written to Health Connect for other apps to read.
 *
 * Every entry has a clientRecordId that never changes, and Health Connect replaces a record written again under the same id, so
 * syncing twice can't make a second copy. HealthWrite remembers what was sent, so only additions, changes and deletions go out.
 * Anything that was imported stays here, because the app it came from has already shared it.
 */

enum class SyncKind { FOOD, WORKOUT }

fun foodRecordId(e: FoodLogEntry) = "fitdash-food-${e.at}-${e.id}"
/** `part` is 0 for a day's first workout, and counts up when there was a long break before another one. */
fun workoutRecordId(date: String, part: Int = 0) = "fitdash-workout-$date" + if (part == 0) "" else "-${part + 1}"

/** One record that should be in Health Connect. `content` is everything in it that can change. */
class Outgoing(val id: String, val kind: SyncKind, val date: String, val content: String, val record: (version: Long) -> Record)

class SyncPlan(val write: List<Outgoing>, val delete: List<HealthWrite>)

/** New and changed records to write, and ones that are gone from FitDash to delete. `hold` is for a workout that's still going on, which is left as it is. */
fun syncPlan(wanted: List<Outgoing>, hold: Set<String>, written: Collection<HealthWrite>): SyncPlan {
    val have = written.associateBy { it.id }
    val now = wanted.distinctBy { it.id }
    val keep = now.map { it.id }.toSet() + hold
    return SyncPlan(now.filter { have[it.id]?.content != it.content }, written.filter { it.id !in keep })
}

// ---- Meals ----

fun usualTime(meal: Meal): LocalTime = when (meal) { Meal.Breakfast -> LocalTime.of(8, 0); Meal.Lunch -> LocalTime.of(12, 30); Meal.Dinner -> LocalTime.of(18, 30); Meal.Snacks -> LocalTime.of(15, 30)
    else -> Meals.slots.firstOrNull { it.key == meal.key }?.from?.let { LocalTime.of(it, 30) } ?: LocalTime.of(15, 30) }

/** A food's minute in Health Connect: when it was logged, or the meal's usual time if it was logged on another day. It always falls on the diary's date. */
fun foodTimes(e: FoodLogEntry, zone: ZoneId): Pair<Instant, Instant> {
    val day = LocalDate.parse(e.date)
    val logged = Instant.ofEpochMilli(e.at)
    val end = if (logged.atZone(zone).toLocalDate() == day) logged else day.atTime(usualTime(e.meal)).atZone(zone).toInstant()
    val start = maxOf(day.atStartOfDay(zone).toInstant(), end.minusSeconds(60))
    return start to maxOf(end, start.plusSeconds(1))
}

fun nutritionRecord(e: FoodLogEntry, zone: ZoneId, version: Long): NutritionRecord {
    val (start, end) = foodTimes(e, zone)
    val m = e.macros
    fun grams(x: Double) = Mass.grams(x.coerceIn(0.0, 10_000.0))
    return NutritionRecord(
        startTime = start, startZoneOffset = zone.rules.getOffset(start), endTime = end, endZoneOffset = zone.rules.getOffset(end),
        metadata = Metadata.manualEntry(clientRecordId = foodRecordId(e), clientRecordVersion = version),
        name = if (e.brand.isBlank() || e.name.contains(e.brand, ignoreCase = true)) e.name else "${e.name}, ${e.brand}",
        mealType = when (e.meal) { Meal.Breakfast -> MealType.MEAL_TYPE_BREAKFAST; Meal.Lunch -> MealType.MEAL_TYPE_LUNCH; Meal.Dinner -> MealType.MEAL_TYPE_DINNER; Meal.Snacks -> MealType.MEAL_TYPE_SNACK; else -> MealType.MEAL_TYPE_UNKNOWN },
        energy = Energy.kilocalories(m.kcal.coerceIn(0.0, 50_000.0)), protein = grams(m.protein), totalCarbohydrate = grams(m.carbs), totalFat = grams(m.fat))
}

/** Foods logged in FitDash. Imported ones are left out, and planned ones wait for their day. */
fun foodsToSend(entries: List<FoodLogEntry>, now: Instant, zone: ZoneId): List<Outgoing> = entries.filter { it.run == 0L && it.at > 0 && foodTimes(it, zone).second <= now }.map { e ->
    // What was eaten, so taking off bones later replaces the record with smaller numbers
    val m = e.macros
    Outgoing(foodRecordId(e), SyncKind.FOOD, e.date, listOf(e.date, e.meal, e.name, e.brand, tenth(m.kcal), tenth(m.protein), tenth(m.carbs), tenth(m.fat)).joinToString("|")) { nutritionRecord(e, zone, it) }
}

// ---- Workouts ----

private val BREAK = Duration.ofHours(2)
private val QUIET = Duration.ofMinutes(45)

/** A stretch of training. `finished` is false while sets are still coming in. */
data class WorkoutPart(val id: String, val date: String, val start: Instant, val end: Instant, val sets: List<SetEntry>, val finished: Boolean, val typed: Boolean)

/** When a set was done, or null if it's being filled in for another day. A workout that runs past midnight still belongs to the day it began. */
fun setTime(date: String, now: ZonedDateTime = ZonedDateTime.now()): Long? {
    val today = now.toLocalDate()
    return if (date == today.toString() || (date == today.minusDays(1).toString() && now.hour < 4)) now.toInstant().toEpochMilli() else null
}

/**
 * Each day's workouts with their times. Your own times win. Otherwise a workout runs from a minute before its first ticked set to its last one,
 * and a break of over 2 hours starts another. It's finished when you say so, on the next day, or 45 minutes after the last set.
 * Sets from before times were kept, or filled in later, have none, so those days only count once you add times.
 */
fun workoutParts(sets: List<SetEntry>, details: Map<String, WorkoutDetail>, now: Instant, zone: ZoneId): List<WorkoutPart> {
    val today = now.atZone(zone).toLocalDate().toString()
    return sets.filter { it.done && it.date <= today }.groupBy { it.date }.toSortedMap().flatMap { (date, day) ->
        val detail = details[date]
        if (detail?.start != null && detail.end != null && detail.end > detail.start) {
            val end = Instant.ofEpochMilli(detail.end)
            return@flatMap listOf(WorkoutPart(workoutRecordId(date), date, Instant.ofEpochMilli(detail.start), end, day, end <= now, true))
        }
        val (timed, others) = day.partition { it.at != null }
        val groups = mutableListOf<MutableList<SetEntry>>()
        for (s in timed.sortedBy { it.at }) {
            val last = groups.lastOrNull()?.last()?.at
            if (last == null || s.at!! - last > BREAK.toMillis()) groups.add(mutableListOf(s)) else groups.last().add(s)
        }
        groups.mapIndexed { i, group ->
            val end = Instant.ofEpochMilli(group.last().at!!)
            WorkoutPart(workoutRecordId(date, i), date, Instant.ofEpochMilli(group.first().at!!).minusSeconds(60), end, if (i == 0) group + others else group,
                i < groups.lastIndex || date < today || detail?.finished == true || Duration.between(end, now) > QUIET, false)
        }
    }
}

/** "Chest and Triceps", from what most of the sets trained. */
fun workoutTitle(sets: List<SetEntry>): String {
    val groups = sets.groupingBy { categoryOf(it.category, it.exercise) }.eachCount().filterKeys { it != "Other" }.toList().sortedByDescending { it.second }.map { it.first }.take(3)
    return when (groups.size) { 0 -> "Strength workout"; 1 -> groups[0]; else -> groups.dropLast(1).joinToString(", ") + " and " + groups.last() }
}

/** The exercises, how hard it felt, and your own note. This version of Health Connect's library has no field for RPE, so it goes in here. */
fun workoutNotes(sets: List<SetEntry>, detail: WorkoutDetail?): String {
    val lines = sessions(sets).map { s ->
        val best = s.sets.maxWith(compareBy({ it.weight }, { it.reps }))
        "${s.name}: ${s.sets.size} ${if (s.sets.size == 1) "set" else "sets"}, best " + if (best.weight > 0) "${fmt(best.weight)} lbs × ${best.reps}" else "${best.reps} reps"
    }
    return (lines + listOfNotNull(detail?.rpe?.let { "RPE ${fmt(it)} of 10" }, detail?.notes?.trim()?.takeIf { it.isNotEmpty() })).joinToString("\n").take(2000)
}

fun workoutRecord(p: WorkoutPart, detail: WorkoutDetail?, zone: ZoneId, version: Long) = ExerciseSessionRecord(
    startTime = p.start, startZoneOffset = zone.rules.getOffset(p.start), endTime = p.end, endZoneOffset = zone.rules.getOffset(p.end),
    metadata = if (p.typed) Metadata.manualEntry(clientRecordId = p.id, clientRecordVersion = version)
        else Metadata.activelyRecorded(clientRecordId = p.id, clientRecordVersion = version, device = Device(type = Device.TYPE_PHONE)),
    exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, title = workoutTitle(p.sets), notes = workoutNotes(p.sets, detail))

fun workoutsToSend(parts: List<WorkoutPart>, details: Map<String, WorkoutDetail>, zone: ZoneId): List<Outgoing> = parts.filter { it.finished }.map { p ->
    val detail = details[p.date]
    Outgoing(p.id, SyncKind.WORKOUT, p.date, listOf(p.start.toEpochMilli(), p.end.toEpochMilli(), workoutTitle(p.sets), workoutNotes(p.sets, detail)).joinToString("|")) { workoutRecord(p, detail, zone, it) }
}

// ---- Not reading back what FitDash wrote ----

/** The apps to ask for when some of what's there is FitDash's own, or null if none of it is and nothing has to be left out. */
fun otherApps(seen: Set<String>, own: String): Set<String>? = if (own in seen) seen - own else null

// ---- Writing ----

object HealthSync {
    val permissions = mapOf(SyncKind.FOOD to HealthPermission.getWritePermission(NutritionRecord::class), SyncKind.WORKOUT to HealthPermission.getWritePermission(ExerciseSessionRecord::class))
    private val busy = Mutex()
    val scope = backgroundScope(Dispatchers.Default)
    var running by mutableStateOf(false)
        private set
    /** Goes up whenever `error` or `syncedAt` may have changed. */
    var updates by mutableIntStateOf(0)
        private set

    private fun store(c: Context) = c.getSharedPreferences("health_sync", Context.MODE_PRIVATE)
    /** On unless you turn it off, and it starts working once Health Connect allows writing. */
    fun wanted(c: Context) = prefs(c).getBoolean("hc_write", true)
    fun allowed(granted: Set<String>): Set<SyncKind> = permissions.filterValues { it in granted }.keys
    fun syncedAt(c: Context): Long? = store(c).getLong("at", 0).takeIf { it > 0 }
    fun error(c: Context): String? = store(c).getString("error", null)

    /** Sends what changed since last time. `check` first looks at what Health Connect really has, so anything deleted there is written again. */
    suspend fun push(c: Context, check: Boolean = false) {
        busy.withLock {
            if (!wanted(c)) return
            try {
                // Whatever goes wrong is kept for Settings to show. It's never a reason for the app to close.
                attempt {
                    val kinds = if (Health.available(c)) allowed(Health.granted(c)) else emptySet()
                    if (kinds.isNotEmpty()) { running = true; withContext(Dispatchers.Default) { send(c, kinds, check) } }
                    kinds.isNotEmpty()
                }.onSuccess { sent -> if (sent) store(c).edit().putLong("at", System.currentTimeMillis()).remove("error").apply() }
                    .onFailure { store(c).edit().putString("error", plain(it)).apply() }
            } finally {
                running = false
                updates++
            }
        }
    }

    /** One more go after the app is closed, by when a workout that was still going on is over. */
    fun later(c: Context) {
        if (wanted(c)) WorkManager.getInstance(c.applicationContext).enqueueUniqueWork("health_sync", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(50, TimeUnit.MINUTES).build())
    }

    private fun plain(e: Throwable) = if (e is SecurityException) "Health Connect refused. Check that FitDash may write nutrition and exercise."
        else if ("quota" in e.message.orEmpty().lowercase()) "Health Connect is limiting how often apps can write. The next sync will catch up." else "Couldn't write to Health Connect: ${e.message ?: e.javaClass.simpleName}".take(200)

    private suspend fun send(c: Context, kinds: Set<SyncKind>, check: Boolean) {
        val db = database(c)
        val dao = db.sync()
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val details = dao.detailsNow().associateBy { it.date }
        val parts = workoutParts(db.sets().snapshot(), details, now, zone)
        val wanted = (if (SyncKind.FOOD in kinds) foodsToSend(db.food().entriesSince(""), now, zone) else emptyList()) + if (SyncKind.WORKOUT in kinds) workoutsToSend(parts, details, zone) else emptyList()
        var written = dao.written().filter { w -> kinds.any { it.name == w.kind } }
        val client = HealthConnectClient.getOrCreate(c)
        if (check && written.isNotEmpty()) {
            // Before Android 14 an app can only look back 30 days, even at its own records
            val from = written.minOf { it.date }.let { if (Build.VERSION.SDK_INT >= 34) it else maxOf(it, LocalDate.now().minusDays(28).toString()) }
            val since = LocalDate.parse(from).atStartOfDay(zone).toInstant()
            val there = kinds.flatMap { ownIds(client, it, since, c.packageName) }.toSet()
            val gone = written.filter { it.date >= from && it.id !in there }
            gone.chunked(500).forEach { some -> dao.forget(some.map { it.id }) }
            written = written - gone.toSet()
        }
        val plan = syncPlan(wanted, parts.filter { !it.finished }.map { it.id }.toSet(), written)
        for ((kind, rows) in plan.delete.groupBy { it.kind }) rows.chunked(200).forEach { some ->
            val ids = some.map { it.id }
            if (kind == SyncKind.FOOD.name) client.deleteRecords(NutritionRecord::class, emptyList(), ids) else client.deleteRecords(ExerciseSessionRecord::class, emptyList(), ids)
            dao.forget(some.map { it.id })
        }
        // A record only replaces an older one if its version is higher, and the clock always is
        val version = now.toEpochMilli()
        plan.write.chunked(200).forEach { some ->
            client.insertRecords(some.map { it.record(version) })
            dao.wrote(some.map { HealthWrite(it.id, it.kind.name, it.date, it.content, version) })
        }
    }

    private suspend fun ownIds(client: HealthConnectClient, kind: SyncKind, since: Instant, own: String): List<String> {
        val ids = mutableListOf<String>()
        suspend fun <T : Record> page(type: KClass<T>, token: String?): Pair<List<String>, String?> =
            client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.after(since), setOf(DataOrigin(own)), pageSize = 1000, pageToken = token)).let { r -> r.records.mapNotNull { it.metadata.clientRecordId } to r.pageToken }
        var next: String? = null
        do {
            val page = if (kind == SyncKind.FOOD) page(NutritionRecord::class, next) else page(ExerciseSessionRecord::class, next)
            ids += page.first
            next = page.second
        } while (!next.isNullOrEmpty())
        return ids
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result { HealthSync.push(applicationContext); return Result.success() }
}

/** What the settings show about the writing side. */
fun syncStatus(available: Boolean, on: Boolean, allowed: Set<SyncKind>, running: Boolean, error: String?, at: Long?, now: Long): String = when {
    !available -> "Health Connect is unavailable"
    allowed.isEmpty() -> "Needs permission to write"
    !on -> "Off"
    running -> "Syncing…"
    error != null -> error
    at == null -> "Waiting for the first sync"
    else -> "Up to date, checked " + ((now - at) / 60_000).toInt().let { m -> if (m < 1) "just now" else if (m < 60) "$m min ago" else if (m < 48 * 60) "${(m / 60.0).roundToInt()} h ago" else "${m / 1440} days ago" }
}
