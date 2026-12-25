package com.example.fitdash

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/*
 * Where health data comes from. Health Connect on this phone is always there and comes first, and a source with an account of its own can stand next to it.
 *
 * Two sources often know the same steps, the same night and the same weigh-in. So nothing is ever added up across them: each day is taken whole from
 * one source, the one you put first for that kind of data, and the others only fill the days it has nothing for.
 */

/** What can come from more than one source. */
enum class HealthKind(val label: String, val key: String) { STEPS("Steps", "source_steps"), SLEEP("Sleep", "source_sleep"), HEART("Heart Rate", "source_heart"), BODY("Weight & Body Fat", "source_body") }

/** A day's sleep, counted on the day you woke up. `bed` and `wake` are its longest stretch, in minutes after midnight. */
data class SleepNight(val minutes: Int, val bed: Int? = null, val wake: Int? = null)
/** Beats per minute. */
data class HeartDay(val resting: Int? = null, val low: Int? = null, val high: Int? = null, val average: Int? = null)

/** What one source has, by day. Weight is in pounds and body fat in percent, each day's latest reading. */
data class SourceData(val steps: Map<LocalDate, Int> = emptyMap(), val sleep: Map<LocalDate, SleepNight> = emptyMap(), val heart: Map<LocalDate, HeartDay> = emptyMap(),
    val weight: Map<LocalDate, Reading> = emptyMap(), val fat: Map<LocalDate, Reading> = emptyMap()) {
    val empty get() = steps.isEmpty() && sleep.isEmpty() && heart.isEmpty() && weight.isEmpty() && fat.isEmpty()
}

/** Something to tell the person who connected it, already in plain words. */
class SourceTrouble(message: String) : Exception(message)

/** One place to get health data from. A new one, such as Strava or Withings, implements this and goes into `HealthSources.direct`. The rest follows from there. */
interface HealthSourceProvider {
    val id: String
    val name: String
    val kinds: Set<HealthKind>
    suspend fun connected(c: Context): Boolean
    /** When it last answered. */
    fun syncedAt(c: Context): Long?
    /** What it had when it was last asked. It never waits for anything. */
    fun known(c: Context): SourceData
    /** Asks for what's new if it's time to, or in any case with `force`, and keeps what came back. */
    suspend fun refresh(c: Context, force: Boolean): SourceData
}

/** Health Connect, read by `Health` with every sync. */
object HealthConnectSource : HealthSourceProvider {
    override val id = "health_connect"
    override val name = "Health Connect"
    override val kinds = setOf(HealthKind.STEPS, HealthKind.SLEEP, HealthKind.BODY)
    override suspend fun connected(c: Context) = Health.granted(c).isNotEmpty()
    override fun syncedAt(c: Context) = SyncLog.workedAt(c)
    override fun known(c: Context) = Health.local
    override suspend fun refresh(c: Context, force: Boolean): SourceData { Health.sync(c, "Refresh", force); return known(c) }
}

object HealthSources {
    /** Sources with an account of their own. */
    val direct: List<HealthSourceProvider> = listOf(GoogleHealth)
    /** Health Connect is first, and stays first for everything you don't change. */
    val all: List<HealthSourceProvider> = listOf(HealthConnectSource) + direct
    private val scope = backgroundScope(Dispatchers.Default)

    fun chosen(c: Context, kind: HealthKind): String? = prefs(c).getString(kind.key, null)
    fun choose(c: Context, kind: HealthKind, id: String) = prefs(c).edit().putString(kind.key, id).apply()
    fun order(c: Context, kind: HealthKind): List<String> = sourceOrder(chosen(c, kind), all.filter { kind in it.kinds }.map { it.id })
    fun name(id: String): String = all.firstOrNull { it.id == id }?.name ?: id

    /** The minute of the day a source's numbers run up to. */
    fun minute(c: Context, id: String): Int = Instant.ofEpochMilli(all.firstOrNull { it.id == id }?.syncedAt(c) ?: System.currentTimeMillis()).atZone(ZoneId.systemDefault()).let { it.hour * 60 + it.minute }
    /** What the direct sources had last, without the ones that have nothing. */
    fun known(c: Context): Map<String, SourceData> = direct.associate { it.id to it.known(c) }.filterValues { !it.empty }
    suspend fun anyDirect(c: Context): Boolean = direct.any { it.connected(c) } || known(c).isNotEmpty()

    /** Asks every connected direct source, apart from the caller, so a slow server never holds up Health Connect. Each keeps its own trouble. */
    suspend fun ask(c: Context, force: Boolean): Job? {
        val app = c.applicationContext
        val on = direct.filter { it.connected(app) }
        return if (on.isEmpty()) null else scope.launch { on.forEach { launch { attempt { it.refresh(app, force) } } } }
    }
}

/** The chosen source first, then the others in their usual order. */
fun sourceOrder(chosen: String?, all: List<String>): List<String> = all.sortedByDescending { it == chosen }

/** Each day whole from the first source that has it. */
fun <T> firstPerDay(inOrder: List<Map<LocalDate, T>>): Map<LocalDate, T> = inOrder.asReversed().fold(emptyMap()) { all, better -> all + better }

/** Several sources as one, with every day counted once. */
fun mergeSources(from: Map<String, SourceData>, order: (HealthKind) -> List<String>): SourceData {
    fun <T> pick(kind: HealthKind, has: (T) -> Boolean, days: (SourceData) -> Map<LocalDate, T>) = firstPerDay(order(kind).mapNotNull { from[it] }.map { s -> days(s).filterValues(has) })
    return SourceData(pick(HealthKind.STEPS, { n: Int -> n > 0 }) { it.steps }, pick(HealthKind.SLEEP, { n: SleepNight -> n.minutes > 0 }) { it.sleep }, pick(HealthKind.HEART, { _: HeartDay -> true }) { it.heart },
        // Apart from each other, because a source often has one without the other
        pick(HealthKind.BODY, { r: Reading -> r.value > 0 }) { it.weight }, pick(HealthKind.BODY, { r: Reading -> r.value > 0 }) { it.fat })
}

/** The day with everything the direct sources add. `from` includes Health Connect's own. `until` is the minute a source's numbers run up to. */
fun Day.withSources(from: Map<String, SourceData>, order: (HealthKind) -> List<String>, t: Targets, today: LocalDate, until: (String) -> Int): Day {
    val all = mergeSources(from, order)
    fun <T> last(days: Int, value: (LocalDate) -> T): List<T> = (days - 1 downTo 0).map { value(today.minusDays(it.toLong())) }
    fun steps(d: LocalDate) = all.steps[d] ?: 0
    fun asleep(d: LocalDate) = all.sleep[d]?.minutes ?: 0
    val met = last(30) { steps(it) >= t.steps }
    val nights = last(7) { all.sleep[it] }.filterNotNull().asReversed()
    val giver = order(HealthKind.STEPS).firstOrNull { (from[it]?.steps?.get(today) ?: 0) > 0 }?.takeIf { it != HealthConnectSource.id }
    val day = copy(steps = steps(today), stepStreak = currentStreak(met), bestStepStreak = longestStreak(met), stepDays = last(8) { steps(it) },
        sleepMin = asleep(today), sleepStreak = currentStreak(last(30) { asleep(it) >= t.sleepMin }, todayOpen = asleep(today) == 0), sleepDays = last(7) { asleep(it) },
        beds = nights.mapNotNull { it.bed }, bed = averageClock(nights.mapNotNull { it.bed }, 12 * 60), wake = averageClock(nights.mapNotNull { it.wake }, 18 * 60),
        heart = all.heart[today], restingAvg = (1L..7L).mapNotNull { all.heart[today.minusDays(it)]?.resting }.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() })
    return if (giver == null) day else day.copy(stepsDirect = HealthSources.name(giver), stepsFrom = null, stepsAllowed = true, stepsFailed = false,
        stepSources = listOf(StepSource("${HealthSources.name(giver)}, direct", steps(today), until(giver))) + stepSources)
}

/** One weigh-in per day for the weight history. */
fun bodyDays(d: SourceData): List<BodyEntry> = (d.weight.keys + d.fat.keys).sorted().map { day -> BodyEntry(day.toString(), d.weight[day]?.let { Math.round(it.value * 10) / 10.0 }, d.fat[day]?.value, SYNCED) }

// ---- Keeping a source's data on this phone ----

fun packSource(d: SourceData): String {
    fun <T> days(map: Map<LocalDate, T>, row: (T) -> List<Any?>) = JSONObject().apply { map.forEach { (day, v) -> put("$day", JSONArray(row(v).map { it ?: JSONObject.NULL })) } }
    fun readings(map: Map<LocalDate, Reading>) = days(map) { listOf(it.value, "${it.at}", it.app) }
    return JSONObject().put("steps", days(d.steps) { listOf(it) }).put("sleep", days(d.sleep) { listOf(it.minutes, it.bed, it.wake) })
        .put("heart", days(d.heart) { listOf(it.resting, it.low, it.high, it.average) }).put("weight", readings(d.weight)).put("fat", readings(d.fat)).toString()
}

fun unpackSource(text: String?): SourceData = runCatching {
    val o = JSONObject(text!!)
    fun <T> days(key: String, read: (JSONArray) -> T): Map<LocalDate, T> = o.getJSONObject(key).let { all -> all.keys().asSequence().associate { LocalDate.parse(it) to read(all.getJSONArray(it)) } }
    fun JSONArray.n(i: Int): Int? = if (isNull(i)) null else getInt(i)
    fun readings(key: String) = days(key) { Reading(it.getDouble(0), LocalDateTime.parse(it.getString(1)), it.getString(2)) }
    SourceData(days("steps") { it.getInt(0) }, days("sleep") { SleepNight(it.getInt(0), it.n(1), it.n(2)) }, days("heart") { HeartDay(it.n(0), it.n(1), it.n(2), it.n(3)) }, readings("weight"), readings("fat"))
}.getOrDefault(SourceData())
