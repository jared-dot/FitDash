package com.example.fitdash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class HealthSourcesTest {
    private val zone = ZoneId.of("America/Toronto")
    private val today = LocalDate.parse("2026-12-25")
    private val yesterday = today.minusDays(1)
    private val here = HealthConnectSource.id
    private val google = GoogleHealth.id
    private val targets = Targets(170.0, 4, 6000, 480, 1700, 160, 170, 50, 5.0, 90)
    private fun first(id: String): (HealthKind) -> List<String> = { sourceOrder(id, listOf(here, google)) }
    private fun weigh(lbs: Double, day: LocalDate, app: String) = Reading(lbs, day.atTime(7, 30), app)

    // ---- Which source counts ----

    @Test fun `Health Connect comes first until something else is chosen`() {
        assertEquals(listOf(here, google), HealthSources.all.map { it.id })
        assertEquals(listOf(here, google), sourceOrder(null, listOf(here, google)))
        assertEquals(listOf(google, here), sourceOrder(google, listOf(here, google)))
        assertEquals("a source that no longer exists changes nothing", listOf(here, google), sourceOrder("gone", listOf(here, google)))
    }

    @Test fun `a source only gives what it offers`() {
        assertEquals(HealthKind.entries.toSet(), HealthConnectSource.kinds)
        assertEquals(HealthKind.entries.toSet(), GoogleHealth.kinds)
        assertEquals(HealthSources.all.size, HealthSources.all.map { it.id }.toSet().size)
    }

    @Test fun `steps are never added up across sources`() {
        val from = mapOf(here to SourceData(steps = mapOf(yesterday to 0, today to 5000)), google to SourceData(steps = mapOf(yesterday to 7000, today to 5200)))
        assertEquals("a day without steps is filled in", mapOf(yesterday to 7000, today to 5000), mergeSources(from, first(here)).steps)
        assertEquals(mapOf(yesterday to 7000, today to 5200), mergeSources(from, first(google)).steps)
    }

    @Test fun `a weigh-in that arrives along two ways counts once`() {
        val from = mapOf(here to SourceData(weight = mapOf(today to weigh(168.24, today, "Renpho Health"))),
            google to SourceData(weight = mapOf(today to weigh(168.2, today, "Google Health"), yesterday to weigh(169.0, yesterday, "Google Health")), fat = mapOf(today to weigh(18.5, today, "Google Health"))))
        val days = bodyDays(mergeSources(from, first(here)))
        assertEquals(listOf(BodyEntry("$yesterday", 169.0, null, SYNCED), BodyEntry("$today", 168.2, 18.5, SYNCED)), days)
        assertEquals("and saving it again changes nothing", emptyList<BodyEntry>(), bodyUpdates(days, days))
        assertEquals("Renpho Health", mergeSources(from, first(here)).weight[today]?.app)
    }

    @Test fun `a night comes whole from one source`() {
        val from = mapOf(here to SourceData(sleep = mapOf(today to SleepNight(400, 1400, 420))), google to SourceData(sleep = mapOf(today to SleepNight(430, 1380, 425))))
        assertEquals(SleepNight(400, 1400, 420), mergeSources(from, first(here)).sleep[today])
        assertEquals(SleepNight(430, 1380, 425), mergeSources(from, first(google)).sleep[today])
    }

    @Test fun `the day says where its steps are from`() {
        val local = Day(steps = 5000, stepSources = listOf(StepSource("Google Fit", 5000, 600)), kcal = 900)
        val from = mapOf(here to SourceData(steps = mapOf(today to 5000), sleep = mapOf(today to SleepNight(400, 1400, 420))),
            google to SourceData(steps = mapOf(today to 6500, yesterday to 6100), heart = mapOf(today to HeartDay(57, 48, 131, 70), yesterday to HeartDay(60))))
        val direct = local.withSources(from, first(google), targets, today) { 615 }
        assertEquals(6500, direct.steps); assertEquals(2, direct.stepStreak); assertEquals("Google Health", direct.stepsDirect)
        assertEquals(StepSource("Google Health, direct", 6500, 615), direct.stepSources.first())
        assertTrue(stepsNote(direct)!!.contains("nothing is added up"))
        assertEquals(400, direct.sleepMin); assertEquals(1400, direct.bed); assertEquals(57, direct.heart?.resting); assertEquals(60, direct.restingAvg)
        assertEquals("food is left alone", 900, direct.kcal)
        val usual = local.withSources(from, first(here), targets, today) { 615 }
        assertEquals(5000, usual.steps); assertNull(usual.stepsDirect); assertEquals(local.stepSources, usual.stepSources)
    }

    @Test fun `what a source sent is still there after a restart`() {
        val d = SourceData(mapOf(today to 6500), mapOf(today to SleepNight(430, null, 425)), mapOf(today to HeartDay(null, 48, 131, 70)), mapOf(today to weigh(168.2, today, "Google Health")), mapOf(today to weigh(18.5, today, "Google Health")))
        assertEquals(d, unpackSource(packSource(d)))
        assertTrue(unpackSource(null).empty); assertTrue(unpackSource("{").empty)
    }

    @Test fun `only what was measured is shown`() {
        assertTrue(recoveryFacts(Day(sleepMin = 400, night = SleepNight(400))).isEmpty())
        val from = mapOf(here to SourceData(recovery = mapOf(today to Recovery(hrv = 42))),
            google to SourceData(sleep = mapOf(today to SleepNight(450, deep = 70, rem = 90, light = 290, awake = 50)), heart = mapOf(today to HeartDay(57)), recovery = mapOf(today to Recovery(hrv = 50, spo2 = 96.04))))
        val day = Day().withRecovery(mergeSources(from, first(here)), today)
        assertEquals(Recovery(57, 42, 96.04, null), day.recovery)
        assertEquals(listOf("Resting heart rate", "Heart rate variability", "Blood oxygen", "Sleep stages", "Sleep efficiency"), recoveryFacts(day).map { it.first })
        assertEquals("90%", recoveryFacts(day).last().second)
        assertEquals(from.getValue(google), unpackSource(packSource(from.getValue(google))))
        assertEquals(mapOf(today to 14.2), googleDaily("""{"dataPoints":[{"dailyRespiratoryRate":{"date":{"year":2026,"month":12,"day":25},"breathsPerMinute":14.2}}]}""", "dailyRespiratoryRate", "breathsPerMinute"))
    }

    // ---- Google Health API v4 ----

    private fun civil(d: LocalDate) = """{"date":{"year":${d.year},"month":${d.monthValue},"day":${d.dayOfMonth}}}"""

    @Test fun `daily steps`() {
        val text = """{"rollupDataPoints":[{"civilStartTime":${civil(yesterday)},"civilEndTime":${civil(today)},"steps":{"countSum":"3822"}},{"civilStartTime":${civil(today)},"civilEndTime":${civil(today.plusDays(1))}}]}"""
        assertEquals("a day that wasn't measured is left out", mapOf(yesterday to 3822), googleSteps(text))
        assertEquals(emptyMap<LocalDate, Int>(), googleSteps("{}"))
    }

    @Test fun `heart rate and the resting one`() {
        val rollup = """{"rollupDataPoints":[{"civilStartTime":${civil(today)},"heartRate":{"beatsPerMinuteAvg":70.4,"beatsPerMinuteMax":131,"beatsPerMinuteMin":48}}]}"""
        val resting = """{"dataPoints":[{"dailyRestingHeartRate":{"date":{"year":2026,"month":12,"day":25},"beatsPerMinute":"57"}},{"dailyRestingHeartRate":{"date":{"year":2026,"month":12,"day":24},"beatsPerMinute":"60"}}]}"""
        assertEquals(mapOf(today to HeartDay(57, 48, 131, 70), yesterday to HeartDay(60)), googleHeart(rollup, resting))
    }

    @Test fun `sleep counts naps, but the same night only once`() {
        fun session(start: String, end: String, more: String) = """{"sleep":{"interval":{"startTime":"$start","endTime":"$end"},$more}}"""
        val night = session("2026-12-25T04:00:00Z", "2026-12-25T12:00:00Z", """"type":"STAGES","summary":{"minutesAsleep":"440"}""")
        val copy = session("2026-12-25T04:10:00Z", "2026-12-25T11:50:00Z", """"type":"CLASSIC"""" + ""","summary":{"minutesAsleep":"430"}""")
        val nap = session("2026-12-25T18:00:00Z", "2026-12-25T18:40:00Z", """"stages":[{"type":"AWAKE","startTime":"2026-12-25T18:00:00Z","endTime":"2026-12-25T18:10:00Z"}]""")
        val sleep = googleSleep(listOf("""{"dataPoints":[$nap,$night],"nextPageToken":"x"}""", """{"dataPoints":[$copy]}"""), zone)
        assertEquals(mapOf(today to SleepNight(470, 23 * 60, 7 * 60)), sleep)
    }

    @Test fun `weight in grams becomes pounds, and the last reading of a day counts`() {
        fun w(at: String, grams: Any) = """{"weight":{"sampleTime":{"physicalTime":"$at","utcOffset":"-18000s"},"weightGrams":$grams}}"""
        val all = googleWeights("""{"dataPoints":[${w("2026-12-25T13:00:00Z", 76204)},${w("2026-12-25T11:00:00Z", 77000)}]}""", zone)
        assertEquals(168.0, all.getValue(today).value, 0.01); assertEquals(today.atTime(8, 0), all.getValue(today).at)
        assertEquals(18.5, googleFat("""{"dataPoints":[{"bodyFat":{"sampleTime":{"physicalTime":"2026-12-25T13:00:00Z"},"percentage":18.5}}]}""", zone).getValue(today).value, 0.001)
    }

    @Test fun `refusals say what to do`() {
        fun api(code: Int, message: String, reason: String = "") = googleTrouble(code, """{"error":{"code":$code,"message":"$message","details":[{"reason":"$reason"}]}}""")
        assertTrue(api(403, "Google Health API has not been used in project 1 before or it is disabled.", "SERVICE_DISABLED").contains("Turn it on there"))
        assertTrue(api(403, "Request had insufficient authentication scopes.", "ACCESS_TOKEN_SCOPE_INSUFFICIENT").contains("tick every box"))
        assertTrue(api(403, "The caller does not have permission").contains("test user"))
        assertTrue(api(401, "Invalid credentials").contains("Connect again")); assertTrue(api(404, "Not found").contains("(404)")); assertTrue(api(429, "Quota").contains("(429)"))
        assertTrue(api(400, "Bad filter").endsWith("Google says: Bad filter")); assertTrue(googleTrouble(503, "<html>").contains("(503)"))
        assertTrue(googleTrouble(400, """{"error":"invalid_grant","error_description":"Token has been expired or revoked."}""").contains("7 days"))
        assertTrue(googleTrouble(401, """{"error":"invalid_client","error_description":"The OAuth client was not found."}""").contains("SHA-1"))
    }

    @Test fun `signing in`() {
        // The example in RFC 7636
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", pkceChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val asked = queryOf(googleSignInUrl("1-a.apps.googleusercontent.com", "com.example.fitdash:/oauth2redirect", "v", "s t"))
        assertEquals("com.example.fitdash:/oauth2redirect", asked["redirect_uri"]); assertEquals("s t", asked["state"]); assertEquals("S256", asked["code_challenge_method"])
        assertTrue(asked.getValue("scope").split(" ").all { it.startsWith("https://www.googleapis.com/auth/googlehealth.") && it.endsWith(".readonly") })
        assertEquals(HealthKind.entries.toSet(), googleKinds(asked.getValue("scope")))
        assertEquals("4/0A", queryOf("com.example.fitdash:/oauth2redirect?state=s&code=4%2F0A&scope=x")["code"])
        assertEquals(setOf(HealthKind.SLEEP), googleKinds("openid https://www.googleapis.com/auth/googlehealth.sleep.readonly"))
        assertTrue(validClientId("123-abc9.apps.googleusercontent.com")); assertFalse(validClientId("123-abc9")); assertFalse(validClientId("https://123-abc9.apps.googleusercontent.com"))
    }
}
