package com.example.fitdash

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.*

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
        val from = today.minusDays(29)
        val zone = ZoneId.systemDefault()
        val range = TimeRangeFilter.between(from.atStartOfDay(), LocalDateTime.now())
        suspend fun daily(metrics: Set<AggregateMetric<*>>) =
            client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(metrics, range, Period.ofDays(1)))
                .associate { it.startTime.toLocalDate() to it.result }

        val steps = if (stepsPerm in have) daily(setOf(StepsRecord.COUNT_TOTAL)) else emptyMap()
        val food = if (foodPerm in have) daily(setOf(NutritionRecord.ENERGY_TOTAL, NutritionRecord.PROTEIN_TOTAL,
            NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL, NutritionRecord.TOTAL_FAT_TOTAL)) else emptyMap()
        // Sleep counts toward the day you woke up. If two apps logged a night, use the longer one.
        val sleep = if (sleepPerm in have) client.readRecords(ReadRecordsRequest(SleepSessionRecord::class,
            TimeRangeFilter.between(from.atStartOfDay(zone).toInstant(), Instant.now()))).records
            .groupBy { it.endTime.atZone(zone).toLocalDate() }
            .mapValues { (_, night) -> night.groupBy { it.metadata.dataOrigin.packageName }.values
                .map { list -> list.sumOf { asleep(it) } }.maxOrNull() ?: 0L }
        else emptyMap()

        fun stepsOn(d: LocalDate) = steps[d]?.get(StepsRecord.COUNT_TOTAL) ?: 0L
        fun kcalOn(d: LocalDate) = food[d]?.get(NutritionRecord.ENERGY_TOTAL)?.inKilocalories ?: 0.0
        fun streak(met: (LocalDate) -> Boolean): Int {
            var day = if (met(today)) today else today.minusDays(1)
            var n = 0
            while (n < 30 && met(day)) { n++; day = day.minusDays(1) }
            return n
        }
        val now = food[today]
        return Day(
            steps = stepsOn(today).toInt(), stepStreak = streak { stepsOn(it) >= t.steps },
            sleepMin = (sleep[today] ?: 0L).toInt(), sleepStreak = streak { (sleep[it] ?: 0L) >= t.sleepMin },
            kcal = kcalOn(today).toInt(), logStreak = streak { kcalOn(it) > 0 },
            protein = now?.get(NutritionRecord.PROTEIN_TOTAL)?.inGrams?.toInt() ?: 0,
            carbs = now?.get(NutritionRecord.TOTAL_CARBOHYDRATE_TOTAL)?.inGrams?.toInt() ?: 0,
            fat = now?.get(NutritionRecord.TOTAL_FAT_TOTAL)?.inGrams?.toInt() ?: 0
        )
    }
}
