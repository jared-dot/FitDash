package com.example.fitdash

import android.app.Activity as Screen
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/*
 * Google Health straight from Google's servers, with the Google Health API (health.googleapis.com/v4) and an OAuth client that belongs to you.
 *
 * Signing in happens in the browser with PKCE, which needs no client secret, and comes back to SignInActivity. FitDash only asks to read.
 */

private const val GOOGLE_API = "https://health.googleapis.com/v4/users/me/dataTypes"
private const val GOOGLE_TOKEN = "https://oauth2.googleapis.com/token"
private const val SCOPE = "https://www.googleapis.com/auth/googlehealth."

/** Each read-only permission, and what it covers. */
private val googleScopes = mapOf("${SCOPE}activity_and_fitness.readonly" to setOf(HealthKind.STEPS), "${SCOPE}sleep.readonly" to setOf(HealthKind.SLEEP),
    "${SCOPE}health_metrics_and_measurements.readonly" to setOf(HealthKind.HEART, HealthKind.BODY))

private fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")
private fun random(bytes: Int): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also { SecureRandom().nextBytes(it) })

// ---- Signing in ----

/** The proof sent along when signing in. Only whoever knows `verifier` can use the answer. */
fun pkceChallenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

fun googleSignInUrl(client: String, redirect: String, verifier: String, state: String): String = "https://accounts.google.com/o/oauth2/v2/auth?" + listOf(
    "client_id" to client, "redirect_uri" to redirect, "response_type" to "code", "scope" to googleScopes.keys.joinToString(" "), "code_challenge" to pkceChallenge(verifier),
    "code_challenge_method" to "S256", "state" to state, "access_type" to "offline", "prompt" to "consent").joinToString("&") { (k, v) -> "$k=${enc(v)}" }

fun validClientId(text: String): Boolean = Regex("[0-9]+-[a-z0-9]+\\.apps\\.googleusercontent\\.com").matches(text.trim())

/** What stands after the question mark, by name. */
fun queryOf(link: String): Map<String, String> = link.substringAfter('?', "").substringBefore('#').split('&').filter { '=' in it }.associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

/** What a sign-in was allowed to see. Google lets you leave boxes unticked. */
fun googleKinds(scopes: String): Set<HealthKind> = scopes.split(' ').flatMap { googleScopes[it].orEmpty() }.toSet()

// ---- Reading Google's answers ----

private fun JSONObject.list(key: String): List<JSONObject> = optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
/** Google sends whole numbers as text. */
private fun JSONObject.num(key: String): Double? = optDouble(key).takeIf { !it.isNaN() && !it.isInfinite() }
private fun JSONObject.civilDay(key: String = "date"): LocalDate? = optJSONObject(key)?.let { d -> runCatching { LocalDate.of(d.getInt("year"), d.getInt("month"), d.getInt("day")) }.getOrNull() }
private fun JSONObject.instant(key: String): Instant? = runCatching { Instant.parse(getString(key)) }.getOrNull()
private fun rollups(text: String, value: String): List<Pair<LocalDate, JSONObject>> =
    JSONObject(text).list("rollupDataPoints").mapNotNull { p -> p.optJSONObject("civilStartTime")?.civilDay()?.let { day -> p.optJSONObject(value)?.let { day to it } } }

/** steps, dataPoints:dailyRollUp. A day without a value wasn't measured. */
fun googleSteps(text: String): Map<LocalDate, Int> = rollups(text, "steps").mapNotNull { (day, v) -> v.num("countSum")?.let { day to it.roundToInt() } }.toMap()

/** heart-rate, dataPoints:dailyRollUp, joined with daily-resting-heart-rate, dataPoints. */
fun googleHeart(rollup: String, resting: String): Map<LocalDate, HeartDay> {
    fun JSONObject.beats(key: String) = num(key)?.roundToInt()?.takeIf { it > 0 }
    val days = rollups(rollup, "heartRate").associate { (day, v) -> day to HeartDay(null, v.beats("beatsPerMinuteMin"), v.beats("beatsPerMinuteMax"), v.beats("beatsPerMinuteAvg")) }
    val rest = JSONObject(resting).list("dataPoints").mapNotNull { it.optJSONObject("dailyRestingHeartRate") }.mapNotNull { r -> r.civilDay()?.let { d -> r.beats("beatsPerMinute")?.let { d to it } } }.toMap()
    return (days.keys + rest.keys).associateWith { (days[it] ?: HeartDay()).copy(resting = rest[it]) }
}

private class SleepStretch(val start: Instant, val end: Instant, val minutes: Int, val stages: Map<String, Int>, val line: NightLine?)

/** exercise, dataPoints. What wasn't measured stays out. */
fun googleActivities(pages: List<String>, zone: ZoneId): List<Activity> = pages.flatMap { JSONObject(it).list("dataPoints") }.mapNotNull { it.optJSONObject("exercise") }.mapNotNull { googleActivity(it, zone) }
private fun googleActivity(e: JSONObject, zone: ZoneId): Activity? {
    val span = e.optJSONObject("interval") ?: return null
    val start = span.instant("startTime") ?: return null
    val end = span.instant("endTime")?.takeIf { it > start } ?: return null
    val m = e.optJSONObject("metricsSummary")
    val name = e.optString("displayName").ifBlank { e.optString("exerciseType").lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() } }.ifBlank { "Workout" }
    return Activity(name, start.atZone(zone).toLocalDateTime(), Duration.between(start, end).toMinutes().toInt().coerceAtLeast(1), "Google Health", m?.num("distanceMillimeters")?.div(1000)?.takeIf { it >= 50 }, m?.num("caloriesKcal")?.takeIf { it >= 1 },
        m?.num("elevationGainMillimeters")?.div(1000)?.takeIf { it >= 1 }, m?.num("averageHeartRateBeatsPerMinute")?.roundToInt()?.takeIf { it > 0 })
}

/** A daily summary's dataPoints, as one number per day. */
fun googleDaily(text: String, type: String, value: String): Map<LocalDate, Double> =
    JSONObject(text).list("dataPoints").mapNotNull { it.optJSONObject(type) }.mapNotNull { r -> r.civilDay()?.let { d -> r.num(value)?.takeIf { it > 0 }?.let { d to it } } }.toMap()

/** sleep, dataPoints:reconcile. Naps count too, but a stretch that two trackers recorded counts once, as the longer one. */
fun googleSleep(pages: List<String>, zone: ZoneId): Map<LocalDate, SleepNight> {
    val sessions = pages.flatMap { JSONObject(it).list("dataPoints") }.mapNotNull { it.optJSONObject("sleep") }.mapNotNull { s ->
        val span = s.optJSONObject("interval") ?: return@mapNotNull null
        val start = span.instant("startTime") ?: return@mapNotNull null
        val end = span.instant("endTime")?.takeIf { it > start } ?: return@mapNotNull null
        val stages = s.list("stages").groupBy { it.optString("type") }.mapValues { (_, l) ->
            l.sumOf { x -> x.instant("startTime")?.let { a -> x.instant("endTime")?.let { b -> Duration.between(a, b).toMinutes() } } ?: 0L }.toInt() }
        val asleep = s.optJSONObject("summary")?.num("minutesAsleep")?.roundToInt() ?: (Duration.between(start, end).toMinutes() - (stages["AWAKE"] ?: 0)).toInt()
        fun parts(key: String, stage: (JSONObject) -> SleepStage?) = s.list(key).mapNotNull { x -> stage(x)?.let { k -> x.instant("startTime")?.let { a -> x.instant("endTime")?.let { b -> Triple(k, a, b) } } } }
        // Short awakenings lie over the stages and aren't part of the time awake. Google Health calls them restlessness.
        SleepStretch(start, end, asleep, stages, NightLine.of(start, end, parts("stages") { x -> SleepStage.entries.firstOrNull { it.name == x.optString("type") } } + parts("shortAwakenings") { SleepStage.RESTLESS }))
    }.filter { it.minutes > 0 }
    val kept = mutableListOf<SleepStretch>()
    for (s in sessions.sortedByDescending { it.minutes }) if (kept.none { s.start < it.end && s.end > it.start }) kept += s
    fun minute(i: Instant) = i.atZone(zone).let { it.hour * 60 + it.minute }
    return kept.groupBy { it.end.atZone(zone).toLocalDate() }.mapValues { (_, day) ->
        val main = day.maxBy { it.minutes }
        // A nap's stages say nothing about a night without any
        fun stage(name: String): Int? = if (main.stages.isEmpty()) null else day.mapNotNull { it.stages[name] }.takeIf { it.isNotEmpty() }?.sum()
        main.let { SleepNight(day.sumOf { s -> s.minutes }, minute(it.start), minute(it.end), stage("DEEP"), stage("REM"), stage("LIGHT"), stage("AWAKE"), it.line) }
    }
}

/** weight or body-fat, dataPoints. The latest reading of each day. */
private fun googleReadings(text: String, type: String, value: String, zone: ZoneId, scale: Double): Map<LocalDate, Reading> =
    JSONObject(text).list("dataPoints").mapNotNull { it.optJSONObject(type) }.mapNotNull { r ->
        val at = r.optJSONObject("sampleTime")?.instant("physicalTime")?.atZone(zone)?.toLocalDateTime() ?: return@mapNotNull null
        r.num(value)?.takeIf { it > 0 }?.let { Reading(it * scale, at, "Google Health") }
    }.sortedBy { it.at }.associateBy { it.at.toLocalDate() }
fun googleWeights(text: String, zone: ZoneId) = googleReadings(text, "weight", "weightGrams", zone, 1 / 453.59237)
fun googleFat(text: String, zone: ZoneId) = googleReadings(text, "bodyFat", "percentage", zone, 1.0)

/** What went wrong and what to do about it, from either of Google's two kinds of error answers. */
fun googleTrouble(code: Int, text: String): String {
    val o = runCatching { JSONObject(text) }.getOrNull()
    val api = o?.optJSONObject("error")
    val said = (api?.optString("message") ?: o?.optString("error_description")).orEmpty().trim().take(180)
    val reasons = listOf(o?.optString("error").orEmpty(), said) + api?.list("details").orEmpty().map { it.optString("reason") }
    fun has(vararg words: String) = words.any { w -> reasons.any { it.contains(w, ignoreCase = true) } }
    val more = if (said.isEmpty()) "" else " Google says: $said"
    return when {
        api == null && has("invalid_grant") -> "Google ended this sign-in. While your Google Cloud project is in Testing, that happens after 7 days. Connect again."
        api == null && has("invalid_client", "unauthorized_client", "redirect_uri_mismatch") ->
            "Google doesn't accept this client ID for FitDash ($code). It has to be an Android client with the package name and SHA-1 shown below, and with the custom URI scheme turned on."
        has("SERVICE_DISABLED", "it is disabled") -> "The Google Health API is off in your Google Cloud project ($code). Turn it on there, wait a few minutes, then tap Sync Now."
        has("SCOPE_INSUFFICIENT", "MISSING_OAUTH_SCOPE", "insufficient authentication scopes") -> "This sign-in doesn't cover everything FitDash reads ($code). Disconnect, connect again and tick every box."
        code == 401 -> "Google no longer accepts this sign-in (401). Connect again."
        code == 403 -> "Google refused this (403). Check that your account is a test user of your Google Cloud project.$more"
        code == 404 -> "Google Health has nothing for this account (404). Use the Google account your Fitbit or watch belongs to.$more"
        code == 429 -> "Google is limiting requests right now (429). FitDash tries again in a while."
        code >= 500 -> "Google Health isn't working right now ($code). FitDash tries again in a while."
        else -> "Google didn't accept the request ($code).$more"
    }
}

// ---- The source itself ----

object GoogleHealth : HealthSourceProvider {
    override val id = "google_health"
    override val name = "Google Health"
    override val kinds = HealthKind.entries.toSet()

    private const val EVERY = 15 * 60_000L
    private val busy = Mutex()
    private val scope = backgroundScope(Dispatchers.Default)
    @Volatile private var kept: SourceData? = null
    var running by mutableStateOf(false)
        private set
    /** Goes up whenever something the screens show may have changed. */
    var updates by mutableIntStateOf(0)
        private set

    /** Kept with the other health data, which backups leave out. */
    private fun store(c: Context) = c.getSharedPreferences("health_cache", Context.MODE_PRIVATE)
    fun client(c: Context): String = SecretBox.get(c, "google_client")
    fun saveClient(c: Context, text: String) = SecretBox.put(c, "google_client", text)
    fun signedIn(c: Context): Boolean = SecretBox.get(c, "google_refresh").isNotEmpty()
    fun allowed(c: Context): Set<HealthKind> = googleKinds(SecretBox.get(c, "google_scopes"))
    fun error(c: Context): String? = store(c).getString("google_error", null)
    override fun syncedAt(c: Context): Long? = store(c).getLong("google_at", 0).takeIf { it > 0 }
    private fun redirect(c: Context) = "${c.packageName}:/oauth2redirect"

    override suspend fun connected(c: Context) = signedIn(c)
    override fun known(c: Context): SourceData = kept ?: unpackSource(store(c).getString("google_data", null)).also { kept = it }

    /** Opens the browser. The two secrets of this attempt are kept, in case Android closes FitDash meanwhile. */
    fun signIn(c: Context) {
        val verifier = random(48)
        val state = random(16)
        SecretBox.put(c, "google_verifier", verifier)
        SecretBox.put(c, "google_state", state)
        say(c, null)
        openLink(c, googleSignInUrl(client(c), redirect(c), verifier, state))
    }

    /** The browser came back with this link. */
    fun signedInWith(c: Context, link: String) {
        val answer = queryOf(link)
        val state = SecretBox.get(c, "google_state")
        // Any app can open this link, so an answer nobody asked for is ignored
        if (state.isEmpty() || answer["state"] != state) return
        val verifier = SecretBox.get(c, "google_verifier")
        SecretBox.put(c, "google_state", "")
        SecretBox.put(c, "google_verifier", "")
        val code = answer["code"]
        if (code == null) { say(c, if (answer["error"] == "access_denied") "Google Health wasn't connected, because access wasn't allowed." else "Google didn't finish the sign-in: ${answer["error"] ?: "no answer"}."); return }
        scope.launch {
            running = true
            val done = attempt {
                val a = http(GOOGLE_TOKEN, form = "client_id=${enc(client(c))}&code=${enc(code)}&code_verifier=${enc(verifier)}&grant_type=authorization_code&redirect_uri=${enc(redirect(c))}")
                if (a.code >= 400) throw SourceTrouble(googleTrouble(a.code, a.text))
                keep(c, a.text)
                if (!signedIn(c)) throw SourceTrouble("Google didn't send a lasting sign-in. Connect again.")
            }
            running = false
            done.onFailure { say(c, plain(it)) }.onSuccess {
                // Someone who connects an account wants to see it, not sample data
                prefs(c).edit().putBoolean("live", true).apply()
                refresh(c, force = true)
            }
        }
    }

    fun syncNow(c: Context) { scope.launch { refresh(c, force = true) } }

    /** Forgets everything here, and tells Google to end the sign-in. */
    fun disconnect(c: Context) {
        val token = SecretBox.get(c, "google_refresh")
        listOf("google_refresh", "google_access", "google_scopes").forEach { SecretBox.put(c, it, "") }
        store(c).edit().remove("google_data").remove("google_at").remove("google_asked").remove("google_error").apply()
        kept = SourceData()
        updates++
        if (token.isNotEmpty()) scope.launch { attempt { http("https://oauth2.googleapis.com/revoke", form = "token=${enc(token)}") } }
    }

    /** Each kind is asked for on its own, so trouble with one never costs the others. What fails keeps what it had. */
    override suspend fun refresh(c: Context, force: Boolean): SourceData {
        return busy.withLock {
            val started = System.currentTimeMillis()
            val old = known(c)
            if (!signedIn(c) || (!force && started - store(c).getLong("google_asked", 0) in 0 until EVERY)) return old
            store(c).edit().putLong("google_asked", started).apply()
            running = true
            try {
                val today = LocalDate.now()
                val zone = ZoneId.systemDefault()
                val since = today.minusDays(29)
                val sinceTime = since.atStartOfDay(zone).toInstant()
                val may = allowed(c)
                val trouble = mutableListOf<String>()
                var good = 0
                suspend fun <T> part(kind: HealthKind, last: T, read: suspend () -> T): T = if (kind !in may) last else attempt(read).onSuccess { good++ }.onFailure { trouble += plain(it) }.getOrDefault(last)
                val steps = part(HealthKind.STEPS, old.steps) { googleSteps(daily(c, "steps", since, today)) }
                val sleep = part(HealthKind.SLEEP, old.sleep) { googleSleep(pages(c, "sleep/dataPoints:reconcile", "sleep.interval.civil_end_time >= \"$since\"", 25), zone) }
                // Heart rate can be asked for two weeks at a time. The resting one comes newest first.
                val heart = part(HealthKind.HEART, old.heart) { googleHeart(daily(c, "heart-rate", today.minusDays(13), today), call(c, "$GOOGLE_API/daily-resting-heart-rate/dataPoints?pageSize=30")) }
                val weight = part(HealthKind.BODY, old.weight) { googleWeights(pages(c, "weight/dataPoints", "weight.sample_time.physical_time >= \"$sinceTime\"", 1000).first(), zone) }
                val fat = part(HealthKind.BODY, old.fat) { googleFat(pages(c, "body-fat/dataPoints", "body_fat.sample_time.physical_time >= \"$sinceTime\"", 1000).first(), zone) }
                // Daily summaries, newest first. An account whose watch doesn't measure one gets an empty list.
                suspend fun daily14(type: String, key: String, value: String, last: Map<LocalDate, Double>) =
                    part(HealthKind.HEART, last) { googleDaily(call(c, "$GOOGLE_API/$type/dataPoints?pageSize=30"), key, value) }
                fun before(value: (Recovery) -> Double?) = old.recovery.mapNotNull { (d, r) -> value(r)?.let { d to it } }.toMap()
                val hrv = daily14("daily-heart-rate-variability", "dailyHeartRateVariability", "averageHeartRateVariabilityMilliseconds", before { it.hrv?.toDouble() })
                val spo2 = daily14("daily-oxygen-saturation", "dailyOxygenSaturation", "averagePercentage", before { it.spo2 })
                val breathing = daily14("daily-respiratory-rate", "dailyRespiratoryRate", "breathsPerMinute", before { it.breathing })
                // These two depend on the watch and on what the sign-in covers, so an account without them isn't told off
                val vo2 = if (HealthKind.HEART in may || HealthKind.STEPS in may) attempt { googleDaily(call(c, "$GOOGLE_API/daily-vo2-max/dataPoints?pageSize=30"), "dailyVo2Max", "vo2Max") }.getOrDefault(before { it.vo2 }) else emptyMap()
                val activities = if (HealthKind.STEPS in may) attempt { googleActivities(pages(c, "exercise/dataPoints", "exercise.interval.civil_start_time >= \"${today.minusDays(13)}\"", 25), zone) }.getOrDefault(old.activities) else emptyList()
                val recovery = (hrv.keys + spo2.keys + breathing.keys + vo2.keys).associateWith { Recovery(null, hrv[it]?.roundToInt(), spo2[it], breathing[it], vo2[it]) }
                val data = SourceData(steps, sleep, heart, weight, fat, recovery, activities)
                // Disconnected while it was reading
                if (!store(c).contains("google_asked")) return SourceData()
                kept = data
                store(c).edit().putString("google_data", packSource(data)).apply { if (good > 0) putLong("google_at", System.currentTimeMillis()) }.apply()
                if (may.size < kinds.size) trouble += "Not shared by this sign-in: ${(kinds - may).joinToString { it.label }}. To add it, disconnect, connect again and tick every box."
                say(c, trouble.distinct().joinToString("\n").ifEmpty { null })
                data
            } finally {
                running = false
                updates++
            }
        }
    }

    private fun say(c: Context, error: String?) { store(c).edit().putString("google_error", error).apply(); updates++ }
    private fun plain(e: Throwable): String = when (e) {
        is SourceTrouble -> e.message.orEmpty()
        is SourceProblem -> "Google couldn't be reached. Check your connection. FitDash tries again in a while."
        else -> "Google's answer couldn't be read (${e.javaClass.simpleName})."
    }

    // ---- Requests ----

    private fun keep(c: Context, answer: String): String {
        val o = JSONObject(answer)
        val token = o.getString("access_token")
        SecretBox.put(c, "google_access", "${System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000} $token")
        o.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { SecretBox.put(c, "google_refresh", it) }
        o.optString("scope").takeIf { it.isNotEmpty() }?.let { SecretBox.put(c, "google_scopes", it) }
        return token
    }

    /** A token that still works, or a new one. */
    private suspend fun access(c: Context, renew: Boolean): String {
        val (until, token) = SecretBox.get(c, "google_access").split(' ').takeIf { it.size == 2 } ?: listOf("0", "")
        if (!renew && (until.toLongOrNull() ?: 0) > System.currentTimeMillis() + 60_000) return token
        val lasting = SecretBox.get(c, "google_refresh").ifEmpty { throw SourceTrouble("Google Health isn't signed in. Connect again.") }
        val a = http(GOOGLE_TOKEN, form = "client_id=${enc(client(c))}&grant_type=refresh_token&refresh_token=${enc(lasting)}")
        if (a.code >= 400) {
            if ("invalid_grant" in a.text) listOf("google_refresh", "google_access").forEach { SecretBox.put(c, it, "") }
            throw SourceTrouble(googleTrouble(a.code, a.text))
        }
        return keep(c, a.text)
    }

    private suspend fun call(c: Context, url: String, json: String? = null): String {
        suspend fun once(renew: Boolean) = http(url, mapOf("Authorization" to "Bearer ${access(c, renew)}", "Accept" to "application/json"), json = json)
        val a = once(false).let { if (it.code == 401) once(true) else it }
        if (a.code >= 400) throw SourceTrouble(googleTrouble(a.code, a.text))
        return a.text
    }

    /** One total per day on your own clock, from `from` to `to`, both included. */
    private suspend fun daily(c: Context, type: String, from: LocalDate, to: LocalDate): String {
        fun civil(d: LocalDate) = JSONObject().put("date", JSONObject().put("year", d.year).put("month", d.monthValue).put("day", d.dayOfMonth))
        return call(c, "$GOOGLE_API/$type/dataPoints:dailyRollUp", JSONObject().put("range", JSONObject().put("start", civil(from)).put("end", civil(to.plusDays(1)))).put("windowSizeDays", 1).toString())
    }

    private suspend fun pages(c: Context, path: String, filter: String, size: Int): List<String> {
        val all = mutableListOf<String>()
        var next = ""
        do {
            val text = call(c, "$GOOGLE_API/$path?pageSize=$size&filter=${enc(filter)}" + if (next.isEmpty()) "" else "&pageToken=${enc(next)}")
            all += text
            next = JSONObject(text).optString("nextPageToken")
        } while (next.isNotEmpty() && all.size < 6)
        return all
    }
}

/** Where the browser hands the sign-in back. It has no screen of its own and returns to FitDash as you left it. */
class SignInActivity : Screen() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.dataString?.let { GoogleHealth.signedInWith(applicationContext, it) }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}

/** The SHA-1 of the key this copy of FitDash is signed with. An Android client in Google Cloud asks for it. */
fun signingSha1(c: Context): String = runCatching {
    @Suppress("DEPRECATION")
    val signer = if (Build.VERSION.SDK_INT >= 28) c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.apkContentsSigners.first()
        else c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_SIGNATURES).signatures!!.first()
    MessageDigest.getInstance("SHA-1").digest(signer.toByteArray()).joinToString(":") { "%02X".format(it) }
}.getOrDefault("")
