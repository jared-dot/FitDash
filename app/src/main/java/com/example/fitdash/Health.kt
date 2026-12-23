package com.example.fitdash

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId

object Health {
    private val stepsPerm = HealthPermission.getReadPermission(StepsRecord::class)
    private val sleepPerm = HealthPermission.getReadPermission(SleepSessionRecord::class)
    private val foodPerm = HealthPermission.getReadPermission(NutritionRecord::class)
    private val weightPerm = HealthPermission.getReadPermission(WeightRecord::class)
    private val fatPerm = HealthPermission.getReadPermission(BodyFatRecord::class)
    private val names = mapOf(stepsPerm to "steps", sleepPerm to "sleep", foodPerm to "nutrition", weightPerm to "weight", fatPerm to "body fat")
    private val activityPerm = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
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

    private fun asleep(r: SleepSessionRecord): Long =
        Duration.between(r.startTime, r.endTime).toMinutes() -
            r.stages.filter { it.stage in awake }.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }

    suspend fun read(c: Context, t: Targets): Day {
        val client = HealthConnectClient.getOrCreate(c)
        val have = client.permissionController.getGrantedPermissions()
        val today = LocalDate.now()
        // Health Connect rejects reads older than 30 days
        val from = today.minusDays(29)
        val zone = ZoneId.systemDefault()
        // Runs to midnight tonight, so an entry that covers the whole day is counted in full
        val tomorrow = today.plusDays(1).atStartOfDay()
        val range = TimeRangeFilter.between(from.atStartOfDay(), tomorrow)
        suspend fun daily(metrics: Set<AggregateMetric<*>>) =
            client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(metrics, range, Period.ofDays(1)))
                .associate { it.startTime.toLocalDate() to it.result }

        val steps = if (stepsPerm in have) daily(setOf(StepsRecord.COUNT_TOTAL)) else emptyMap()
        val food = if (foodPerm in have) daily(setOf(NutritionRecord.ENERGY_TOTAL, NutritionRecord.PROTEIN_TOTAL,
            NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL, NutritionRecord.TOTAL_FAT_TOTAL)) else emptyMap()
        // Sleep counts toward the day you woke up. If two apps logged a night, use the one with more sleep.
        val sleep: Map<LocalDate, List<SleepSessionRecord>> =
            if (sleepPerm in have) client.readRecords(ReadRecordsRequest(SleepSessionRecord::class,
                TimeRangeFilter.between(from.atStartOfDay(zone).toInstant(), Instant.now()))).records
                .groupBy { it.endTime.atZone(zone).toLocalDate() }
                .mapValues { (_, night) -> night.groupBy { it.metadata.dataOrigin.packageName }.values
                    .sortedByDescending { list -> list.sumOf { asleep(it) } }.first() }
            else emptyMap()

        fun stepsOn(d: LocalDate): Int = (steps[d]?.get(StepsRecord.COUNT_TOTAL) ?: 0L).toInt()
        fun kcalOn(d: LocalDate): Int = food[d]?.get(NutritionRecord.ENERGY_TOTAL)?.inKilocalories?.toInt() ?: 0
        fun proteinOn(d: LocalDate): Int = food[d]?.get(NutritionRecord.PROTEIN_TOTAL)?.inGrams?.toInt() ?: 0
        fun carbsOn(d: LocalDate): Int = food[d]?.get(NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL)?.inGrams?.toInt() ?: 0
        fun fatOn(d: LocalDate): Int = food[d]?.get(NutritionRecord.TOTAL_FAT_TOTAL)?.inGrams?.toInt() ?: 0
        fun sleepOn(d: LocalDate): Int = sleep[d].orEmpty().sumOf { asleep(it) }.toInt()
        fun last(days: Int, value: (LocalDate) -> Int): List<Int> =
            (days - 1 downTo 0).map { value(today.minusDays(it.toLong())) }
        fun month(met: (LocalDate) -> Boolean): List<Boolean> = (29 downTo 0).map { met(today.minusDays(it.toLong())) }
        // Bedtimes come from each day's longest session, so naps don't skew them
        val main = (0L..6L).mapNotNull { sleep[today.minusDays(it)]?.maxByOrNull { s -> asleep(s) } }
        fun minute(i: Instant): Int = i.atZone(zone).let { it.hour * 60 + it.minute }
        return Day(
            steps = stepsOn(today), stepStreak = currentStreak(month { stepsOn(it) >= t.steps }),
            // Last night is over once it has been recorded, so a short night ends the streak
            sleepMin = sleepOn(today), sleepStreak = currentStreak(month { sleepOn(it) >= t.sleepMin }, todayOpen = sleepOn(today) == 0),
            kcal = kcalOn(today), logStreak = currentStreak(month { kcalOn(it) > 0 }),
            protein = proteinOn(today),
            carbs = carbsOn(today), fat = fatOn(today),
            bestStepStreak = longestStreak(month { stepsOn(it) >= t.steps }),
            stepDays = last(8) { stepsOn(it) }, sleepDays = last(7) { sleepOn(it) },
            kcalDays = last(8) { kcalOn(it) }, proteinDays = last(8) { proteinOn(it) },
            carbDays = last(8) { carbsOn(it) }, fatDays = last(8) { fatOn(it) }, beds = main.map { minute(it.startTime) },
            bed = averageClock(main.map { minute(it.startTime) }, 12 * 60),
            wake = averageClock(main.map { minute(it.endTime) }, 18 * 60),
            food = if (foodPerm in have) lastFood(c, client, TimeRangeFilter.between(from.atStartOfDay(), tomorrow), zone) else null,
            activities = if (activityPerm in have && prefs(c).getBoolean("cardio", false)) readActivities(c, client, zone) else emptyList()
        )
    }

    private fun appName(c: Context, id: String): String =
        runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(id, 0)).toString() } }.getOrDefault(id)

    /** Sessions from the last 14 days, such as walks and runs a Fitbit detected. */
    private suspend fun readActivities(c: Context, client: HealthConnectClient, zone: ZoneId): List<Activity> {
        val range = TimeRangeFilter.between(LocalDate.now().minusDays(13).atStartOfDay(zone).toInstant(), Instant.now())
        return tidyActivities(client.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, range)).records.map {
            Activity(activityNames[it.exerciseType] ?: it.title?.takeIf { s -> s.isNotBlank() } ?: "Workout", it.startTime.atZone(zone).toLocalDateTime(),
                Duration.between(it.startTime, it.endTime).toMinutes().toInt(), appName(c, it.metadata.dataOrigin.packageName))
        })
    }

    private val activityNames = mapOf(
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

    private suspend fun lastFood(c: Context, client: HealthConnectClient, range: TimeRangeFilter, zone: ZoneId): FoodEntry? {
        val newest = client.readRecords(ReadRecordsRequest(NutritionRecord::class, range, ascendingOrder = false, pageSize = 50)).records
            .maxByOrNull { it.metadata.lastModifiedTime } ?: return null
        val id = newest.metadata.dataOrigin.packageName
        return FoodEntry(appName(c, id), newest.metadata.lastModifiedTime.atZone(zone).toLocalDateTime())
    }

    /** Weigh-ins from the last 30 days, one per day, keeping the latest reading of each day. */
    suspend fun readBody(c: Context): List<BodyEntry> {
        val client = HealthConnectClient.getOrCreate(c)
        val have = client.permissionController.getGrantedPermissions()
        val zone = ZoneId.systemDefault()
        val range = TimeRangeFilter.between(LocalDate.now().minusDays(29).atStartOfDay(zone).toInstant(), Instant.now())
        val weights = if (weightPerm in have) client.readRecords(ReadRecordsRequest(WeightRecord::class, range)).records
            .sortedBy { it.time }.associate { it.time.atZone(zone).toLocalDate() to it.weight.inPounds } else emptyMap()
        val fats = if (fatPerm in have) client.readRecords(ReadRecordsRequest(BodyFatRecord::class, range)).records
            .sortedBy { it.time }.associate { it.time.atZone(zone).toLocalDate() to it.percentage.value } else emptyMap()
        return (weights.keys + fats.keys).sorted().map { day ->
            BodyEntry(day.toString(), weights[day]?.let { Math.round(it * 10) / 10.0 }, fats[day]?.takeIf { it > 0 }, SYNCED)
        }
    }
}

/** Synced weigh-ins to save. Anything typed in by hand for that day wins. */
fun bodyUpdates(synced: List<BodyEntry>, saved: List<BodyEntry>): List<BodyEntry> {
    val have = saved.associateBy { it.date }
    return synced.filter { s -> have[s.date].let { it == null || (it.source == SYNCED && it != s) } }
}
