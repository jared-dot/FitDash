package com.example.fitdash

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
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
    val permissions = setOf(stepsPerm, sleepPerm, foodPerm)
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
        val range = TimeRangeFilter.between(from.atStartOfDay(), LocalDateTime.now())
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
        fun sleepOn(d: LocalDate): Int = sleep[d].orEmpty().sumOf { asleep(it) }.toInt()
        fun last(days: Int, value: (LocalDate) -> Int): List<Int> =
            (days - 1 downTo 0).map { value(today.minusDays(it.toLong())) }
        fun streak(met: (LocalDate) -> Boolean): Int {
            var day = if (met(today)) today else today.minusDays(1)
            var n = 0
            while (n < 30 && met(day)) { n++; day = day.minusDays(1) }
            return n
        }
        // Bedtimes come from each day's longest session, so naps don't skew them
        val main = (0L..6L).mapNotNull { sleep[today.minusDays(it)]?.maxByOrNull { s -> asleep(s) } }
        fun minute(i: Instant): Int = i.atZone(zone).let { it.hour * 60 + it.minute }
        val now = food[today]
        return Day(
            steps = stepsOn(today), stepStreak = streak { stepsOn(it) >= t.steps },
            sleepMin = sleepOn(today), sleepStreak = streak { sleepOn(it) >= t.sleepMin },
            kcal = kcalOn(today), logStreak = streak { kcalOn(it) > 0 },
            protein = proteinOn(today),
            carbs = now?.get(NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL)?.inGrams?.toInt() ?: 0,
            fat = now?.get(NutritionRecord.TOTAL_FAT_TOTAL)?.inGrams?.toInt() ?: 0,
            bestStepStreak = longestRun(last(30) { stepsOn(it) }.map { it >= t.steps }),
            stepDays = last(8) { stepsOn(it) }, sleepDays = last(7) { sleepOn(it) },
            kcalDays = last(8) { kcalOn(it) }, proteinDays = last(8) { proteinOn(it) },
            bed = averageClock(main.map { minute(it.startTime) }, 12 * 60),
            wake = averageClock(main.map { minute(it.endTime) }, 18 * 60)
        )
    }
}

fun longestRun(days: List<Boolean>): Int {
    var best = 0
    var run = 0
    for (hit in days) { run = if (hit) run + 1 else 0; if (run > best) best = run }
    return best
}
