package com.example.fitdash

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.reflect.KClass

/* Health Connect beyond the dashboard: a history that outlasts its 30 days, what a run or ride was like, and readings from a cuff or a glucose sensor. */

/**
 * Each day's numbers as rows, for baselines, reports and the year. The key is the day and the kind, so the same day read again replaces itself, and two sources
 * for one day never become two rows. `giver` says which source a day of a kind came from.
 */
fun dailyRows(all: SourceData, now: Long, giver: (HealthKind, LocalDate) -> String): List<DailyMetric> {
    fun row(d: LocalDate, kind: String, value: Double?, from: HealthKind) = value?.let { DailyMetric("$d", kind, it, giver(from, d), at = now) }
    return all.steps.filterValues { it > 0 }.mapNotNull { (d, n) -> row(d, TrackKind.STEPS, n.toDouble(), HealthKind.STEPS) } +
        all.sleep.filterValues { it.minutes > 0 }.flatMap { (d, n) -> listOfNotNull(row(d, TrackKind.SLEEP, n.minutes.toDouble(), HealthKind.SLEEP), row(d, TrackKind.DEEP, n.deep?.toDouble(), HealthKind.SLEEP), row(d, TrackKind.REM, n.rem?.toDouble(), HealthKind.SLEEP), row(d, TrackKind.LIGHT, n.light?.toDouble(), HealthKind.SLEEP),
            row(d, TrackKind.AWAKE, n.awake?.toDouble(), HealthKind.SLEEP), row(d, TrackKind.BED, n.bed?.toDouble(), HealthKind.SLEEP), row(d, TrackKind.WAKE, n.wake?.toDouble(), HealthKind.SLEEP), n.line?.let { DailyMetric("$d", TrackKind.LINE, n.minutes.toDouble(), giver(HealthKind.SLEEP, d), it.text(), now) }) } +
        all.recovery.flatMap { (d, r) -> listOfNotNull(row(d, TrackKind.RESTING, r.resting?.toDouble(), HealthKind.HEART), row(d, TrackKind.HRV, r.hrv?.toDouble(), HealthKind.HEART), row(d, TrackKind.SPO2, r.spo2, HealthKind.HEART), row(d, TrackKind.BREATHING, r.breathing, HealthKind.HEART), row(d, TrackKind.VO2, r.vo2, HealthKind.HEART)) }
}

/** Saves what's new or different, so a sync that brings nothing new doesn't make every screen read again. */
suspend fun keepDaily(c: Context, rows: List<DailyMetric>) {
    val first = rows.minOfOrNull { it.date } ?: return
    val track = database(c).track()
    val have = track.dailySince(first).associateBy { it.date to it.kind }
    rows.filter { r -> have[r.date to r.kind]?.let { abs(it.value - r.value) > 1e-6 || it.source != r.source || r.kind == TrackKind.LINE && it.note != r.note } ?: true }.takeIf { it.isNotEmpty() }?.let { track.saveDaily(it) }
}

object HealthExtras {
    private fun read(type: KClass<out Record>) = HealthPermission.getReadPermission(type)
    /** Asked for along with activities, because they're about those. Each one that isn't allowed is left out. */
    val activityPermissions = setOf(read(DistanceRecord::class), read(HeartRateRecord::class), read(ActiveCaloriesBurnedRecord::class), read(ElevationGainedRecord::class))
    val pressurePermission = read(BloodPressureRecord::class)
    val glucosePermission = read(BloodGlucoseRecord::class)

    /** Distance, calories, average heart rate and climb of one session, as far as they were recorded and allowed. */
    suspend fun describe(client: HealthConnectClient, have: Set<String>, a: Activity, start: Instant, end: Instant): Activity {
        val metrics = setOfNotNull(DistanceRecord.DISTANCE_TOTAL.takeIf { read(DistanceRecord::class) in have }, HeartRateRecord.BPM_AVG.takeIf { read(HeartRateRecord::class) in have },
            ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL.takeIf { read(ActiveCaloriesBurnedRecord::class) in have }, ElevationGainedRecord.ELEVATION_GAINED_TOTAL.takeIf { read(ElevationGainedRecord::class) in have })
        if (metrics.isEmpty()) return a
        val r = attempt { client.aggregate(AggregateRequest(metrics, TimeRangeFilter.between(start, end))) }.getOrNull() ?: return a
        return a.copy(distance = r[DistanceRecord.DISTANCE_TOTAL]?.inMeters?.takeIf { it >= 50 }, pulse = r[HeartRateRecord.BPM_AVG]?.toInt(), kcal = r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories?.takeIf { it >= 1 },
            climb = r[ElevationGainedRecord.ELEVATION_GAINED_TOTAL]?.inMeters?.takeIf { it >= 1 })
    }

    private suspend fun <T : Record> month(c: Context, type: KClass<T>): List<T> {
        val client = HealthConnectClient.getOrCreate(c)
        val from = LocalDate.now().minusDays(29).atStartOfDay(ZoneId.systemDefault()).toInstant()
        val all = mutableListOf<T>()
        var next: String? = null
        do { val page = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.between(from, Instant.now()), pageSize = 1000, pageToken = next)); all += page.records; next = page.pageToken } while (!next.isNullOrEmpty())
        return all
    }

    /** Adds readings that aren't here yet, and says how many. The same moment with the same number is the same reading. */
    private suspend fun add(c: Context, kind: String, found: List<Tracked>): Int {
        val track = database(c).track()
        val have = track.sinceNow(kind, "${LocalDate.now().minusDays(31)}").map { it.at / 60_000 to it.value.roundToInt() }.toHashSet()
        return found.filter { have.add(it.at / 60_000 to it.value.roundToInt()) }.onEach { track.add(it) }.size
    }
    private fun day(at: Instant) = "${at.atZone(ZoneId.systemDefault()).toLocalDate()}"

    suspend fun importPressure(c: Context): Int = add(c, TrackKind.PRESSURE, month(c, BloodPressureRecord::class).map { r -> Tracked(kind = TrackKind.PRESSURE, date = day(r.time), at = r.time.toEpochMilli(), value = r.systolic.inMillimetersOfMercury, second = r.diastolic.inMillimetersOfMercury, name = "Health Connect") })
    suspend fun importGlucose(c: Context): Int = add(c, TrackKind.GLUCOSE, month(c, BloodGlucoseRecord::class).map { r -> Tracked(kind = TrackKind.GLUCOSE, date = day(r.time), at = r.time.toEpochMilli(), value = r.level.inMilligramsPerDeciliter,
        second = when (r.relationToMeal) { BloodGlucoseRecord.RELATION_TO_MEAL_FASTING, BloodGlucoseRecord.RELATION_TO_MEAL_BEFORE_MEAL -> 0.0; BloodGlucoseRecord.RELATION_TO_MEAL_AFTER_MEAL -> 1.0; else -> null }, name = "Health Connect") })
}
