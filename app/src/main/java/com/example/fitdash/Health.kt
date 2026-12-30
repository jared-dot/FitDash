package com.example.fitdash

import android.content.Context
import android.os.RemoteException
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.reflect.KClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

object Health {
    /** The last 30 days as they were last read, for the Progress page. */
    var month by mutableStateOf(Month())
        private set

    /** What Health Connect itself had at the last read, before other sources are looked at. */
    val local: SourceData get() = kept?.data?.let { d -> body?.let { d.copy(weight = it.weight, fat = it.fat) } ?: d } ?: SourceData()
    /** The apps whose weigh-ins are in Health Connect, and when each last sent one. Null until it was looked up. */
    var scales by mutableStateOf<Map<String, LocalDateTime>?>(null)
        private set

    private val stepsPerm = HealthPermission.getReadPermission(StepsRecord::class)
    private val sleepPerm = HealthPermission.getReadPermission(SleepSessionRecord::class)
    private val foodPerm = HealthPermission.getReadPermission(NutritionRecord::class)
    private val weightPerm = HealthPermission.getReadPermission(WeightRecord::class)
    private val fatPerm = HealthPermission.getReadPermission(BodyFatRecord::class)
    private val names = mapOf(stepsPerm to "steps", sleepPerm to "sleep", foodPerm to "nutrition", weightPerm to "weight", fatPerm to "body fat")
    private val activityPerm = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
    private val restingPerm = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
    private val hrvPerm = HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class)
    private val spo2Perm = HealthPermission.getReadPermission(OxygenSaturationRecord::class)
    private val breathingPerm = HealthPermission.getReadPermission(RespiratoryRateRecord::class)
    private val vo2Perm = HealthPermission.getReadPermission(Vo2MaxRecord::class)
    /** Asked for along with the rest, but never counted as missing, because most phones have nothing to measure these with. */
    val recoveryPermissions = setOf(restingPerm, hrvPerm, spo2Perm, breathingPerm, vo2Perm)
    /** What RingConn can share that FitDash has a use for, by plain name. */
    private val ringTypes: Map<String, Pair<KClass<out Record>, String>> = linkedMapOf("sleep" to (SleepSessionRecord::class to sleepPerm), "steps" to (StepsRecord::class to stepsPerm),
        "resting heart rate" to (RestingHeartRateRecord::class to restingPerm), "blood oxygen" to (OxygenSaturationRecord::class to spo2Perm), "heart rate variability" to (HeartRateVariabilityRmssdRecord::class to hrvPerm),
        "weight" to (WeightRecord::class to weightPerm))
    /** What FitDash isn't allowed to read yet, out of what comes from a ring. */
    fun missingFromRing(granted: Set<String>): List<String> = ringTypes.filter { (name, t) -> t.second !in granted && name != "weight" && name != "heart rate variability" }.keys.toList()
    /** What one app shared during the last week: when the latest of each kind was, and when the app last put anything there. */
    class FromApp(val latest: Map<String, LocalDateTime>, val sentAt: Long?)
    /** Looked up when an app's page is opened, by the app's id. */
    var arrived by mutableStateOf<Map<String, FromApp>>(emptyMap())
        private set
    suspend fun lookFor(c: Context, app: SharedApp) {
        if (!available(c)) return
        val have = granted(c)
        val zone = ZoneId.systemDefault()
        val range = TimeRangeFilter.between(LocalDate.now().minusDays(7).atStartOfDay(zone).toInstant(), Instant.now().plusSeconds(60))
        val found = linkedMapOf<String, LocalDateTime>()
        var sent: Long? = null
        for ((name, t) in ringTypes) if (t.second in have) attempt { connected(c) { it.readRecords(ReadRecordsRequest(t.first, range, setOf(DataOrigin(app.pkg)), ascendingOrder = false, pageSize = 1)).records.firstOrNull() } }.getOrNull()?.let { r ->
            sent = maxOf(sent ?: 0L, r.metadata.lastModifiedTime.toEpochMilli())
            found[name] = (when (r) { is SleepSessionRecord -> r.endTime; is StepsRecord -> r.endTime; is RestingHeartRateRecord -> r.time; is OxygenSaturationRecord -> r.time; is HeartRateVariabilityRmssdRecord -> r.time; is WeightRecord -> r.time; else -> r.metadata.lastModifiedTime }).atZone(zone).toLocalDateTime() }
        arrived = arrived + (app.id to FromApp(found, sent))
    }

    /** Whether anything was added, changed or deleted since the last time everything was read. It's one short question, so it can be asked often. When in doubt, it says yes. */
    suspend fun anythingNew(c: Context): Boolean {
        val token = SyncLog.place(c) ?: return true
        return connected(c) { client ->
            var next = token
            repeat(5) {
                val r = client.getChanges(next)
                // What FitDash wrote itself is no news
                if (r.changesTokenExpired || r.changes.any { it !is UpsertionChange || it.record.metadata.dataOrigin.packageName != c.packageName }) { SyncLog.asked(c, null); return@connected true }
                next = r.nextChangesToken
                if (!r.hasMore) { SyncLog.asked(c, next); return@connected false }
            }
            true
        }
    }
    const val HISTORY = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
    /** Whether this phone's Health Connect can share data from more than 30 days before you first connected it. */
    fun historyOffered(c: Context): Boolean = available(c) && runCatching {
        HealthConnectClient.getOrCreate(c).features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    }.getOrDefault(false)
    /** What importing needs, on top of what's already allowed. */
    fun importPermissions(c: Context, food: Boolean, workouts: Boolean, old: Boolean): Set<String> =
        setOfNotNull(foodPerm.takeIf { food }, activityPerm.takeIf { workouts }, HISTORY.takeIf { old && historyOffered(c) })

    /** Other apps' meals and sessions from `from` to `to`, both included, each with its id in Health Connect. FitDash's own are left out. */
    suspend fun history(c: Context, from: LocalDate, to: LocalDate, food: Boolean, workouts: Boolean): History {
        val zone = ZoneId.systemDefault()
        val range = TimeRangeFilter.between(from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant())
        suspend fun <T : Record> all(type: KClass<T>): List<T> {
            val records = mutableListOf<T>()
            var next: String? = null
            do {
                val page = connected(c) { it.readRecords(ReadRecordsRequest(type, range, pageSize = 1000, pageToken = next)) }
                records += page.records.filter { it.metadata.dataOrigin.packageName != c.packageName }
                next = page.pageToken
            } while (!next.isNullOrEmpty())
            return records
        }
        return History(if (food) all(NutritionRecord::class).mapNotNull { r -> foodFrom(r, appName(c, r.metadata.dataOrigin.packageName), zone)?.let { r.metadata.id to it } } else emptyList(),
            if (workouts) all(ExerciseSessionRecord::class).mapNotNull { r -> activityFrom(r, appName(c, r.metadata.dataOrigin.packageName), zone)?.let { r.metadata.id to it } } else emptyList())
    }

    const val BACKGROUND = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
    /** Whether this phone's Health Connect can share data with apps that aren't open. */
    fun backgroundOffered(c: Context): Boolean = available(c) && runCatching {
        HealthConnectClient.getOrCreate(c).features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    }.getOrDefault(false)
    suspend fun inBackground(c: Context): Boolean = available(c) && BACKGROUND in granted(c)
    /** Activities are only asked for once cardio tracking is on. */
    private fun wanted(c: Context) = if (prefs(c).getBoolean("cardio", false)) names + (activityPerm to "activities") else names
    fun permissions(c: Context): Set<String> = wanted(c).keys
    /** Plain names of what hasn't been allowed yet. */
    fun missing(c: Context, granted: Set<String>): List<String> = wanted(c).filterKeys { it !in granted }.values.toList()
    private val awake = setOf(SleepSessionRecord.STAGE_TYPE_AWAKE,
        SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED)

    fun available(c: Context) = HealthConnectClient.getSdkStatus(c) == HealthConnectClient.SDK_AVAILABLE

    suspend fun granted(c: Context): Set<String> =
        if (available(c)) HealthConnectClient.getOrCreate(c).permissionController.getGrantedPermissions()
        else emptySet()

    /** Health Connect knows nothing about restlessness. */
    private fun stageOf(type: Int): SleepStage? = when (type) { SleepSessionRecord.STAGE_TYPE_DEEP -> SleepStage.DEEP; SleepSessionRecord.STAGE_TYPE_REM -> SleepStage.REM; SleepSessionRecord.STAGE_TYPE_LIGHT -> SleepStage.LIGHT; in awake -> SleepStage.AWAKE; else -> null }

    private fun asleep(r: SleepSessionRecord): Long =
        Duration.between(r.startTime, r.endTime).toMinutes() -
            r.stages.filter { it.stage in awake }.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }

    /**
     * Reads everything for the dashboard and widgets, saves it for them and logs what happened. `fresh` skips every cache.
     * Used by the app and the background refresh alike, so both always show the same number.
     */
    suspend fun sync(c: Context, why: String, fresh: Boolean = false): Day {
        if (fresh) older = null
        val before = HealthCache.load(c, LocalDate.now())?.first
        val goals = try { targets(prefs(c), latestWeight(database(c).sets())) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // The diagnostics are the only place that can say this, because nothing has been asked yet
            SyncLog.add(c, SyncAttempt(System.currentTimeMillis(), why, error = "FitDash's own data: ${e.javaClass.simpleName} ${e.message.orEmpty().take(200)}".trim()))
            throw e
        }
        // Sources with their own account answer while Health Connect is read. A slow one is given a moment, and what comes later is there at the next read.
        val asking = HealthSources.ask(c, fresh)
        val here = if (granted(c).isEmpty()) null else read(c, goals, why, before, fresh)
        asking?.let { withTimeoutOrNull(if (fresh) 20_000L else 4_000L) { it.join() } }
        val others = HealthSources.known(c)
        val own = here?.data ?: SourceData()
        val day = if (others.isEmpty()) here?.day ?: Day() else (here?.day ?: Day()).withSources(others + (HealthConnectSource.id to own), { HealthSources.order(c, it) }, goals, LocalDate.now()) { id -> HealthSources.minute(c, id) }
        val all = if (others.isEmpty()) own else mergeSources(others + (HealthConnectSource.id to own)) { HealthSources.order(c, it) }
        // An activity that Google knows and Health Connect has as well is there once
        val shown = day.withRecovery(all, LocalDate.now()).let { d -> d.copy(activities = (d.activities + all.activities.filter { a -> d.activities.none { sameActivity(it, a) } }).sortedByDescending { it.start }) }
        val sources = others + (HealthConnectSource.id to own)
        // The history is a bonus. Trouble with it never costs the sync.
        attempt { keepDaily(c, dailyRows(all, System.currentTimeMillis()) { kind, date -> HealthSources.order(c, kind).firstOrNull { id -> sources[id]?.let { s -> when (kind) { HealthKind.STEPS -> (s.steps[date] ?: 0) > 0; HealthKind.SLEEP -> date in s.sleep; HealthKind.HEART -> date in s.recovery || date in s.heart; HealthKind.BODY -> date in s.weight } } == true }?.let { HealthSources.name(it) }.orEmpty() }) }
        month = month.copy(steps = all.steps, sleep = all.sleep.mapValues { it.value.minutes })
        HealthCache.save(c, shown)
        Widgets.refresh(c, now = true)
        return shown
    }

    /**
     * Everything the dashboard shows from Health Connect, or null while nothing is allowed. Weight comes last and on its own, so trouble there never costs the rest.
     * It runs apart from the screen, because a month of records takes a moment to go through.
     */
    suspend fun readAll(c: Context, why: String, fresh: Boolean): HealthRead? = withContext(Dispatchers.Default) {
        if (granted(c).isEmpty() && !HealthSources.anyDirect(c)) { HealthCache.clear(c); return@withContext null }
        val day = sync(c, why, fresh)
        val body = attempt { syncBody(c) }
        HealthRead(day, body.getOrNull(), body.exceptionOrNull())
    }

    /** Reads weight and body fat and keeps what's new. */
    suspend fun syncBody(c: Context): BodySync {
        val dao = database(c).sets()
        val here = readBody(c)
        val others = HealthSources.known(c)
        // One weigh-in per day, so a scale that reaches FitDash along two ways still counts once
        val all = mergeSources(others + (HealthConnectSource.id to SourceData(weight = here.weight, fat = here.fat))) { HealthSources.order(c, it) }
        val direct = others.isNotEmpty()
        val found = BodySync(here.weightAllowed || direct, here.fatAllowed || direct, all.weight.values.maxByOrNull { it.at }, all.fat.values.maxByOrNull { it.at })
        val news = bodyUpdates(bodyDays(all), dao.bodySnapshot())
        if (news.isNotEmpty()) dao.saveBody(news)
        return found
    }

    /** A fresh connection for each try. Problems that pass, such as Health Connect restarting or updating, get two more goes. */
    private suspend fun <T> connected(c: Context, block: suspend (HealthConnectClient) -> T): T {
        var tries = 0
        while (true) try {
            return block(HealthConnectClient.getOrCreate(c.applicationContext))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val passing = (e is RemoteException || e is IOException || e is IllegalStateException) && "quota" !in e.message.orEmpty().lowercase()
            if (!passing || ++tries > 2) throw e
            delay(400L * tries * tries)
        }
    }

    private class Steps(val days: Map<LocalDate, Int>, val sources: List<StepSource>, val from: String?, val combined: Int, val toNow: Int, val records: Int, /** You put that app first, so there's nothing to explain about it. */ val chosen: Boolean)

    /** Today's steps are asked for directly, from midnight to now on this phone's clock and with no filter on apps, then checked against the records themselves. */
    private suspend fun readSteps(c: Context, client: HealthConnectClient, today: LocalDate, zone: ZoneId, trouble: (Exception) -> Unit): Steps {
        val start = today.atStartOfDay(zone).toInstant()
        suspend fun total(end: Instant) = (client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(start, end)))[StepsRecord.COUNT_TOTAL] ?: 0L).toInt()
        val toNow = total(Instant.now())
        // A daily summary can end at midnight tonight, and asking only up to now would count just part of it
        val combined = maxOf(toNow, total(today.plusDays(1).atStartOfDay(zone).toInstant()))
        val month = client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(setOf(StepsRecord.COUNT_TOTAL),
            TimeRangeFilter.between(today.minusDays(29).atStartOfDay(), today.atStartOfDay()), Period.ofDays(1))).associate { it.startTime.toLocalDate() to (it.result[StepsRecord.COUNT_TOTAL] ?: 0L).toInt() }
        val totals = month + (today to combined)
        val recorded = recordedSteps(client, today, zone, trouble)
        fun apps(day: LocalDate) = recorded.days[day].orEmpty()
        val first = HealthSources.firstApp(c, HealthKind.STEPS)
        val picked = (totals.keys + recorded.days.keys).associateWith { day -> pickSteps(totals[day] ?: 0, apps(day).mapValues { it.value.first }, first) }
        val chosen = first != null && picked[today]?.second == first
        return Steps(picked.mapValues { it.value.first }, apps(today).map { (id, s) -> StepSource(appName(c, id), s.first, s.second) }.sortedByDescending { it.steps },
            picked[today]?.second?.let { appName(c, it) }, combined, toNow, recorded.today, chosen)
    }

    // ---- Reading only what changed ----

    /** The last read, and the place in Health Connect's list of changes it belongs to. `key` is everything else the numbers depend on, and `readAt` when each type was last read in full. */
    private class Kept(val key: List<Any?>, val today: LocalDate, val day: Day, val data: SourceData, val token: String?, val readAt: Map<KClass<out Record>, Long>, val log: SyncAttempt)
    @Volatile private var kept: Kept? = null

    /** Even without a change, everything is read again after a while. Steps sooner, because a phone's own step counter may not list each change. */
    private fun shelfLife(type: KClass<out Record>) = if (type == StepsRecord::class) 5 * 60_000L else 30 * 60_000L

    private class News(val token: String, val types: Set<KClass<out Record>>)

    /** What was added, changed or deleted since `token`. Null when Health Connect no longer knows, or when it's so much that reading everything is quicker. */
    private suspend fun changesSince(client: HealthConnectClient, token: String, all: Set<KClass<out Record>>): News? {
        var next = token
        val types = mutableSetOf<KClass<out Record>>()
        repeat(5) {
            val r = client.getChanges(next)
            if (r.changesTokenExpired) return null
            // A deletion only says which record is gone, not what it was
            for (change in r.changes) when (change) { is UpsertionChange -> types += change.record::class; is DeletionChange -> types += all; else -> {} }
            next = r.nextChangesToken
            if (!r.hasMore) return News(next, types)
        }
        return null
    }

    /**
     * Each kind of data is read on its own, so trouble with one, such as food, never holds back the others. What fails keeps its last value.
     * Health Connect says what changed since the last read, and only that is read again. `fresh` reads everything.
     */
    private suspend fun read(c: Context, t: Targets, why: String, before: Day?, fresh: Boolean): Kept {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        // Health Connect rejects reads older than 30 days
        val from = today.minusDays(29)
        var log = SyncAttempt(System.currentTimeMillis(), why)
        val problems = mutableListOf<String>()
        var first: Throwable? = null
        suspend fun <T> part(name: String, block: suspend (HealthConnectClient) -> T): T? = try {
            connected(c, block)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Not only exceptions: some phones' Health Connect lacks a method that this library calls, and that's an error of its own kind
            if (first == null) first = e
            problems += "$name: ${e.javaClass.simpleName} ${e.message.orEmpty().take(140)}".trim()
            null
        }
        fun last(days: Int, value: (LocalDate) -> Int): List<Int> = (days - 1 downTo 0).map { value(today.minusDays(it.toLong())) }
        fun lastMonth(met: (LocalDate) -> Boolean): List<Boolean> = (29 downTo 0).map { met(today.minusDays(it.toLong())) }
        fun minute(i: Instant): Int = i.atZone(zone).let { it.hour * 60 + it.minute }
        val prior = kept?.takeIf { it.today == today }
        var day = prior?.day ?: before ?: Day()
        var data = prior?.data ?: SourceData()
        var read = 0
        try {
            val have = part("permissions") { it.permissionController.getGrantedPermissions() } ?: throw first!!
            val cardio = prefs(c).getBoolean("cardio", false)
            val stepsAllowed = stepsPerm in have
            log = log.copy(allowed = stepsAllowed)

            val needs = listOf<Pair<KClass<out Record>, String>>(StepsRecord::class to stepsPerm, SleepSessionRecord::class to sleepPerm, NutritionRecord::class to foodPerm, WeightRecord::class to weightPerm,
                BodyFatRecord::class to fatPerm, ExerciseSessionRecord::class to activityPerm, RestingHeartRateRecord::class to restingPerm,
                HeartRateVariabilityRmssdRecord::class to hrvPerm, OxygenSaturationRecord::class to spo2Perm, RespiratoryRateRecord::class to breathingPerm, Vo2MaxRecord::class to vo2Perm)
            val types: Set<KClass<out Record>> = needs.filter { (type, permission) -> permission in have && (cardio || type != ExerciseSessionRecord::class) }.map { it.first }.toSet()
            val key = listOf(zone, have, cardio, t, HealthKind.entries.map { HealthSources.firstApp(c, it) })
            val base = prior?.takeIf { !fresh && it.key == key }
            val news = if (base?.token == null) null else attempt { connected(c) { changesSince(it, base.token, types) } }.getOrNull()
            // A new place in the list is marked before reading, so whatever arrives meanwhile counts as a change next time. Without one, everything is read, as always.
            val token = news?.token ?: if (types.isEmpty()) null else attempt { connected(c) { it.getChangesToken(ChangesTokenRequest(types)) } }.getOrNull()
            val now = System.currentTimeMillis()
            val readAt: MutableMap<KClass<out Record>, Long> = if (news == null) mutableMapOf() else base!!.readAt.filterKeys { it !in news.types }.toMutableMap()
            fun current(type: KClass<out Record>) = now - (readAt[type] ?: 0L) in 0 until shelfLife(type)
            if (WeightRecord::class !in readAt) { body = null; readAt[WeightRecord::class] = now }
            if (BodyFatRecord::class !in readAt) { body = null; readAt[BodyFatRecord::class] = now }

            val same = stepsAllowed && current(StepsRecord::class)
            val steps = if (stepsAllowed && !same) part("steps") { readSteps(c, it, today, zone) { e -> problems += "step records: ${e.javaClass.simpleName} ${e.message.orEmpty().take(140)}".trim() } } else null
            if (steps != null) {
                read++
                readAt[StepsRecord::class] = now
                fun on(d: LocalDate) = steps.days[d] ?: 0
                data = data.copy(steps = steps.days)
                val met = lastMonth { on(it) >= t.steps }
                day = day.copy(steps = on(today), stepStreak = currentStreak(met), bestStepStreak = longestStreak(met), stepDays = last(8) { on(it) },
                    stepSources = steps.sources, stepsFrom = steps.from.takeIf { !steps.chosen }, stepsDirect = steps.from.takeIf { steps.chosen }, stepsCombined = steps.combined, stepsAllowed = true, stepsFailed = false)
                log = log.copy(toNow = steps.toNow, wholeDay = steps.combined, records = steps.records, shown = day.steps, sources = steps.sources.joinToString { "${it.app} ${it.steps}" })
            } else if (same) {
                read++
                log = base!!.log.copy(at = log.at, why = why, error = "")
            } else if (!stepsAllowed) { data = data.copy(steps = emptyMap()); day = day.copy(steps = 0, stepStreak = 0, bestStepStreak = 0, stepDays = emptyList(), stepSources = emptyList(), stepsFrom = null, stepsDirect = null, stepsCombined = 0, stepsAllowed = false, stepsFailed = false) }
            else day = day.copy(stepsAllowed = true, stepsFailed = true)

            // Runs to midnight tonight, so an entry that covers the whole day is counted in full
            val range = TimeRangeFilter.between(from.atStartOfDay(), today.plusDays(1).atStartOfDay())
            if (foodPerm in have) if (current(NutritionRecord::class)) read++ else part("nutrition") { client ->
                // Meals FitDash wrote are in Health Connect too, and are counted from the diary instead. The totals don't say which apps they're from, but the records do.
                val (sources, shared) = foodRecords(c, client, range, today.minusDays(7), zone)
                val others = otherApps(sources.keys, c.packageName)
                val food = if (others?.isEmpty() == true) emptyMap() else client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(setOf(NutritionRecord.ENERGY_TOTAL, NutritionRecord.PROTEIN_TOTAL,
                    NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL, NutritionRecord.TOTAL_FAT_TOTAL), range, Period.ofDays(1), others.orEmpty().map { DataOrigin(it) }.toSet())).associate { it.startTime.toLocalDate() to it.result }
                fun kcal(d: LocalDate): Int = food[d]?.get(NutritionRecord.ENERGY_TOTAL)?.inKilocalories?.toInt() ?: 0
                fun protein(d: LocalDate): Int = food[d]?.get(NutritionRecord.PROTEIN_TOTAL)?.inGrams?.toInt() ?: 0
                fun carbs(d: LocalDate): Int = food[d]?.get(NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL)?.inGrams?.toInt() ?: 0
                fun fat(d: LocalDate): Int = food[d]?.get(NutritionRecord.TOTAL_FAT_TOTAL)?.inGrams?.toInt() ?: 0
                val newest = (sources - c.packageName).maxByOrNull { it.value }?.let { FoodEntry(appName(c, it.key), it.value.atZone(zone).toLocalDateTime()) }
                read++
                readAt[NutritionRecord::class] = now
                month = month.copy(food = food.keys.associateWith { kcal(it) to protein(it) })
                day = day.copy(kcal = kcal(today), logStreak = currentStreak(lastMonth { kcal(it) > 0 }), protein = protein(today), carbs = carbs(today), fat = fat(today),
                    kcalDays = last(8) { kcal(it) }, proteinDays = last(8) { protein(it) }, carbDays = last(8) { carbs(it) }, fatDays = last(8) { fat(it) }, food = newest, sharedFoods = shared,
                    foodDaysAgo = (0..29).filter { kcal(today.minusDays(it.toLong())) > 0 })
            }
            if (sleepPerm !in have) data = data.copy(sleep = emptyMap()) else if (current(SleepSessionRecord::class)) read++ else part("sleep") { client ->
                // Sleep counts toward the day you woke up. If two apps logged a night, it's the one you put first, or else the one with more sleep.
                val app = HealthSources.firstApp(c, HealthKind.SLEEP)
                val sleep = client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, TimeRangeFilter.between(from.atStartOfDay(zone).toInstant(), Instant.now()))).records
                    .groupBy { it.endTime.atZone(zone).toLocalDate() }
                    .mapValues { (_, night) -> oneApp(night.groupBy { it.metadata.dataOrigin.packageName }, app) { list -> list.sumOf { asleep(it) } }.orEmpty() }
                fun on(d: LocalDate): Int = sleep[d].orEmpty().sumOf { asleep(it) }.toInt()
                // Bedtimes come from each day's longest session, so naps don't skew them
                val main = (0L..6L).mapNotNull { sleep[today.minusDays(it)]?.maxByOrNull { s -> asleep(s) } }
                read++
                readAt[SleepSessionRecord::class] = now
                data = data.copy(sleep = sleep.mapValues { (d, night) ->
                    // A nap's stages say nothing about a night without any
                    val stages = if (night.maxBy { asleep(it) }.stages.isEmpty()) emptyList() else night.flatMap { it.stages }
                    fun minutes(vararg kinds: Int): Int? = stages.filter { it.stage in kinds }.takeIf { it.isNotEmpty() }?.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }?.toInt()
                    night.maxBy { asleep(it) }.let { SleepNight(on(d), minute(it.startTime), minute(it.endTime), minutes(SleepSessionRecord.STAGE_TYPE_DEEP), minutes(SleepSessionRecord.STAGE_TYPE_REM),
                        minutes(SleepSessionRecord.STAGE_TYPE_LIGHT), minutes(*awake.toIntArray()),
                        // Only the main stretch, because a nap in the afternoon would leave a night of hours
                        NightLine.of(it.startTime, it.endTime, it.stages.mapNotNull { s -> stageOf(s.stage)?.let { k -> Triple(k, s.startTime, s.endTime) } })) }
                })
                // Last night is over once it has been recorded, so a short night ends the streak
                day = day.copy(sleepMin = on(today), sleepStreak = currentStreak(lastMonth { on(it) >= t.sleepMin }, todayOpen = on(today) == 0), sleepDays = last(7) { on(it) },
                    beds = main.map { minute(it.startTime) }, bed = averageClock(main.map { minute(it.startTime) }, 12 * 60), wake = averageClock(main.map { minute(it.endTime) }, 18 * 60))
            }
            if (activityPerm in have && cardio && !current(ExerciseSessionRecord::class)) part("activities") { day = day.copy(activities = readActivities(c, it, zone)); readAt[ExerciseSessionRecord::class] = now }
            // Each day's average of one kind of reading from one app, over the last 30 days. A ring and a watch measure differently, so their readings aren't mixed.
            val heartApp = HealthSources.firstApp(c, HealthKind.HEART)
            suspend fun <T : Record> vital(type: KClass<T>, permission: String, name: String, at: (T) -> Instant, value: (T) -> Double, put: (Recovery, Double?) -> Recovery) {
                if (permission in have && current(type)) return
                val found = if (permission !in have) emptyMap() else part(name) { client ->
                    val records = mutableListOf<T>()
                    var next: String? = null
                    do {
                        val page = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.between(from.atStartOfDay(zone).toInstant(), today.plusDays(1).atStartOfDay(zone).toInstant()), pageSize = 5000, pageToken = next))
                        records += page.records
                        next = page.pageToken
                    } while (!next.isNullOrEmpty())
                    records.groupBy { at(it).atZone(zone).toLocalDate() }.mapValues { (_, l) -> oneApp(l.groupBy { it.metadata.dataOrigin.packageName }, heartApp) { it.size.toLong() }.orEmpty().map(value).average() }
                } ?: return
                if (permission in have) readAt[type] = now
                data = data.copy(recovery = (data.recovery.keys + found.keys).associateWith { put(data.recovery[it] ?: Recovery(), found[it]) }.filterValues { !it.empty })
            }
            vital(RestingHeartRateRecord::class, restingPerm, "resting heart rate", { it.time }, { it.beatsPerMinute.toDouble() }) { r, x -> r.copy(resting = x?.roundToInt()) }
            vital(HeartRateVariabilityRmssdRecord::class, hrvPerm, "heart rate variability", { it.time }, { it.heartRateVariabilityMillis }) { r, x -> r.copy(hrv = x?.roundToInt()) }
            vital(OxygenSaturationRecord::class, spo2Perm, "blood oxygen", { it.time }, { it.percentage.value }) { r, x -> r.copy(spo2 = x) }
            vital(RespiratoryRateRecord::class, breathingPerm, "breathing rate", { it.time }, { it.rate }) { r, x -> r.copy(breathing = x) }
            vital(Vo2MaxRecord::class, vo2Perm, "VO2 max", { it.time }, { it.vo2MillilitersPerMinuteKilogram }) { r, x -> r.copy(vo2 = x) }
            // Nothing at all came back: say so instead of showing old numbers as new
            if (read == 0) first?.let { throw it }
            if (token != null) SyncLog.keepPlace(c, token)
            return Kept(key, today, day, data, token, readAt, log).also { kept = it }
        } finally {
            SyncLog.add(c, log.copy(error = problems.joinToString("; ")))
        }
    }

    /** Older days hardly change, so they're read again only every half hour. */
    private class Older(val today: LocalDate, val zone: ZoneId, val at: Long, val days: Map<LocalDate, Map<String, Pair<Int, Int>>>)
    @Volatile private var older: Older? = null

    /** `days` holds each app's steps and the minute they run up to. `today` is how many records today has. */
    private class Recorded(val days: Map<LocalDate, Map<String, Pair<Int, Int>>>, val today: Int)

    /** Steps straight from the records, with no app left out. */
    private suspend fun recordedSteps(client: HealthConnectClient, today: LocalDate, zone: ZoneId, trouble: (Exception) -> Unit): Recorded {
        var count = 0
        suspend fun read(from: LocalDate, to: LocalDate): Map<LocalDate, Map<String, Pair<Int, Int>>> {
            val records = mutableListOf<StepRecord>()
            var next: String? = null
            do {
                val page = client.readRecords(ReadRecordsRequest(StepsRecord::class, TimeRangeFilter.between(from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant()),
                    pageSize = 5000, pageToken = next))
                records += page.records.map { StepRecord(it.metadata.dataOrigin.packageName, it.startTime, it.endTime, it.count) }
                next = page.pageToken
            } while (!next.isNullOrEmpty())
            if (to == today) count = records.count { it.end.atZone(zone).toLocalDate() == today }
            val ends = records.groupBy { it.app to it.end.atZone(zone).toLocalDate() }.mapValues { (_, l) -> l.maxOf { it.end }.atZone(zone).let { it.hour * 60 + it.minute } }
            return stepsByDay(records, zone).filterKeys { it in from..to }.mapValues { (day, apps) -> apps.mapValues { (app, n) -> n to (ends[app to day] ?: 1439) } }
        }
        // Trouble here, such as Health Connect's limit on reads, still leaves the combined total to show
        suspend fun safely(from: LocalDate, to: LocalDate) = try { read(from, to) } catch (e: CancellationException) { throw e } catch (e: Exception) { trouble(e); null }
        val recent = safely(today.minusDays(1), today).orEmpty()
        val known = older?.takeIf { it.today == today && it.zone == zone && System.currentTimeMillis() - it.at < 30 * 60_000L }
            ?: safely(today.minusDays(29), today.minusDays(2))?.let { Older(today, zone, System.currentTimeMillis(), it) }?.also { older = it }
        return Recorded(known?.days.orEmpty() + recent, count)
    }

    private val knownApps = mapOf("com.fitbit.FitbitMobile" to "Google Health", "com.google.android.apps.fitness" to "Google Fit", "com.renpho.health" to "Renpho Health",
        "com.hihonor.health" to "HONOR Health", "com.sec.android.app.shealth" to "Samsung Health", "com.myfitnesspal.android" to "MyFitnessPal", RINGCONN.pkg to RINGCONN.name)
    /** The app's own name. Android hides apps this one doesn't list, so well-known ones have a name here too. */
    private fun appName(c: Context, id: String): String = if (isPhone(id)) "This phone" else
        runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(id, 0)).toString() } }.getOrNull() ?: knownApps[id] ?: id

    /** Sessions from the last 14 days, such as walks and runs a Fitbit detected. */
    private suspend fun readActivities(c: Context, client: HealthConnectClient, zone: ZoneId): List<Activity> {
        val range = TimeRangeFilter.between(LocalDate.now().minusDays(13).atStartOfDay(zone).toInstant(), Instant.now())
        val have = client.permissionController.getGrantedPermissions()
        return tidyActivities(client.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, range)).records.filter { it.metadata.dataOrigin.packageName != c.packageName }.map {
            HealthExtras.describe(client, have, Activity(activityNames[it.exerciseType] ?: it.title?.takeIf { s -> s.isNotBlank() } ?: "Workout", it.startTime.atZone(zone).toLocalDateTime(),
                Duration.between(it.startTime, it.endTime).toMinutes().toInt(), appName(c, it.metadata.dataOrigin.packageName)), it.startTime, it.endTime)
        })
    }

    val activityNames = mapOf(
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING to "Walk", ExerciseSessionRecord.EXERCISE_TYPE_RUNNING to "Run",
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL to "Treadmill run", ExerciseSessionRecord.EXERCISE_TYPE_HIKING to "Hike",
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING to "Bike ride", ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY to "Stationary bike",
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL to "Elliptical", ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE to "Rowing machine",
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING to "Stairs", ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE to "Stair climber",
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL to "Swim", ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER to "Open water swim",
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING to "Strength training", ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING to "Weightlifting",
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING to "HIIT", ExerciseSessionRecord.EXERCISE_TYPE_YOGA to "Yoga",
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES to "Pilates", ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING to "Stretching",
        ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL to "Basketball", ExerciseSessionRecord.EXERCISE_TYPE_SOCCER to "Soccer",
        ExerciseSessionRecord.EXERCISE_TYPE_TENNIS to "Tennis", ExerciseSessionRecord.EXERCISE_TYPE_DANCING to "Dance",
        ExerciseSessionRecord.EXERCISE_TYPE_BOXING to "Boxing", ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS to "Martial arts"
    )

    /** The apps with food in this range, and when each one last wrote or changed some. Also what other apps than this one logged since `since`, one by one. */
    private suspend fun foodRecords(c: Context, client: HealthConnectClient, range: TimeRangeFilter, since: LocalDate, zone: ZoneId): Pair<Map<String, Instant>, List<FoodLogEntry>> {
        val last = HashMap<String, Instant>()
        val foods = mutableListOf<FoodLogEntry>()
        var next: String? = null
        do {
            val page = client.readRecords(ReadRecordsRequest(NutritionRecord::class, range, pageSize = 1000, pageToken = next))
            page.records.forEach { r ->
                val from = r.metadata.dataOrigin.packageName
                last.merge(from, r.metadata.lastModifiedTime) { a, b -> maxOf(a, b) }
                if (from != c.packageName) foodFrom(r, appName(c, from), zone)?.takeIf { it.date >= "$since" }?.let { foods += it }
            }
            next = page.pageToken
        } while (!next.isNullOrEmpty())
        return last to foods.sortedBy { it.at }
    }

    /**
     * Weigh-ins from the last 30 days, one per day, keeping the latest reading of each day. Weight and body fat are read
     * separately, so either one can arrive without the other.
     */
    suspend fun readBody(c: Context): BodyRead {
        if (!available(c)) return BodyRead(LocalDate.now(), false, false)
        val client = HealthConnectClient.getOrCreate(c)
        val have = client.permissionController.getGrantedPermissions()
        val zone = ZoneId.systemDefault()
        // Still there while the list of changes has nothing about weight or body fat
        body?.takeIf { it.today == LocalDate.now() && it.weightAllowed == weightPerm in have && it.fatAllowed == fatPerm in have && System.currentTimeMillis() - it.at < 30 * 60_000L }?.let { return it }
        val range = TimeRangeFilter.between(LocalDate.now().minusDays(29).atStartOfDay(zone).toInstant(), LocalDate.now().plusDays(1).atStartOfDay(zone).toInstant())
        fun reading(value: Double, at: Instant, id: String) = Reading(value, at.atZone(zone).toLocalDateTime(), appName(c, id))
        val weights = if (weightPerm in have) client.readRecords(ReadRecordsRequest(WeightRecord::class, range)).records
            .map { reading(it.weight.inPounds, it.time, it.metadata.dataOrigin.packageName) }.sortedBy { it.at } else emptyList()
        val fats = if (fatPerm in have) client.readRecords(ReadRecordsRequest(BodyFatRecord::class, range)).records
            .map { reading(it.percentage.value, it.time, it.metadata.dataOrigin.packageName) }.filter { it.value > 0 }.sortedBy { it.at } else emptyList()
        scales = (weights + fats).groupBy { it.app }.mapValues { (_, l) -> l.maxOf { it.at } }
        return BodyRead(LocalDate.now(), weightPerm in have, fatPerm in have, weights.associateBy { it.at.toLocalDate() }, fats.associateBy { it.at.toLocalDate() }).also { body = it }
    }

    /** The latest weight and body fat of each day in Health Connect. */
    class BodyRead(val today: LocalDate, val weightAllowed: Boolean, val fatAllowed: Boolean, val weight: Map<LocalDate, Reading> = emptyMap(), val fat: Map<LocalDate, Reading> = emptyMap(),
        val at: Long = System.currentTimeMillis())
    @Volatile private var body: BodyRead? = null
}

/** Synced readings to save. What you typed in stays as it is, and a sync only fills in what's missing from that day. */
fun bodyUpdates(synced: List<BodyEntry>, saved: List<BodyEntry>): List<BodyEntry> {
    val have = saved.associateBy { it.date }
    return synced.mapNotNull { s ->
        val old = have[s.date] ?: return@mapNotNull s
        val next = if (old.source == SYNCED) s.copy(weight = s.weight ?: old.weight, fat = s.fat ?: old.fat) else old.copy(weight = old.weight ?: s.weight, fat = old.fat ?: s.fat)
        next.takeIf { it != old }
    }
}
