package com.example.fitdash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StatsTest {
    private val tuesday = LocalDate.parse("2026-12-22")
    private val targets = Targets(170.0, 4, 6500, 480, 1700, 128, 170, 57, 5.0, 90)
    private var nextId = 1L
    private fun set(date: String, weight: Double, reps: Int, name: String = "Flat Barbell Bench Press", done: Boolean = true,
        position: Int = 0, superset: Int = 0) =
        SetEntry(nextId++, date, name, "Chest", weight, reps, "", position, superset, done)

    @Test fun `an unfinished today never adds to a streak`() {
        // The week from the screenshot: only Thursday and Monday hit 6,500, and today is at 588
        val week = listOf(false, true, false, false, false, true, false)
        assertEquals(1, currentStreak(week))
        assertEquals(0, currentStreak(listOf(true, true, false, false)))
        assertEquals(2, currentStreak(listOf(false, true, true)))
        assertEquals(2, currentStreak(listOf(false, true, true, false)))
        assertEquals(0, currentStreak(listOf(true, true, false), todayOpen = false))
        assertEquals(0, currentStreak(emptyList()))
        assertEquals(3, longestStreak(listOf(true, true, false, true, true, true, false)))
    }

    @Test fun `this week starts on Monday`() {
        assertEquals("2026-12-21", startOfWeek(tuesday).toString())
        assertEquals("2026-12-21", startOfWeek(LocalDate.parse("2026-12-27")).toString())
        val sets = listOf(set("2026-12-16", 100.0, 5), set("2026-12-20", 100.0, 5), set("2026-12-22", 100.0, 5, done = false))
        assertEquals(0, workoutsThisWeek(sets, tuesday))
        assertEquals(1, workoutsThisWeek(sets + set("2026-12-21", 100.0, 5), tuesday))
    }

    @Test fun `the coach is told there was no workout this week`() {
        val text = weekSummary(Day(), targets, listOf(set("2026-12-16", 100.0, 5, "🟥 Lat Pulldown (Primary)")), tuesday)
        assertTrue(text, "today: 2026-12-22 (Tuesday)" in text)
        assertTrue(text, "startOfWeek: 2026-12-21 (Monday)" in text)
        assertTrue(text, "workoutsThisWeek (startOfWeek..today): 0 of a goal of 4" in text)
        assertTrue(text, "workoutDatesThisWeek: none" in text)
        assertTrue(text, "lastWorkoutDate: 2026-12-16" in text)
        assertTrue(text, "daysSinceLastWorkout: 6" in text)
        assertTrue(text, "exercisesInLast7Days: Lat Pulldown\n" in text)
        assertEquals("Last workout 6 days ago. 0 of 4 this week.", trainingFacts(listOf(set("2026-12-16", 100.0, 5)), 4, tuesday))
        assertTrue("lastWorkoutDate: never" in weekSummary(Day(), targets, emptyList(), tuesday))
    }

    @Test fun `the copied prompt stands on its own`() {
        val sets = listOf(set("2026-12-16", 145.0, 8, "🟥 Incline Barbell Bench Press (Primary)"), set("2026-12-16", 145.0, 7, "🟥 Incline Barbell Bench Press (Primary)"))
        val body = BodyStats(listOf(BodyEntry("2026-12-22", 172.4, 18.5, SYNCED)), targets.copy(fatMultiplier = 1.6), tuesday)
        val text = chatPrompt("Should I train today?", Day(steps = 588), targets.copy(fatMultiplier = 1.6), sets, body, tuesday, true, me = Me())
        assertTrue(text, "MY QUESTION\nShould I train today?" in text)
        assertTrue(text, "daysSinceLastWorkout: 6" in text)
        assertTrue(text, "2026-12-16: Incline Barbell Bench Press 145x8, 145x7" in text)
        assertTrue(text, "scaleBodyFat (ESTIMATE): 29.6% on 2026-12-22 (scale reading 18.5% × 1.6, my own calibration)" in text)
        assertFalse("sample data" in text)
        val without = chatPrompt("", Day(), targets, emptyList(), null, tuesday, false)
        assertTrue("[type your question here]" in without && "sample data" in without && "ABOUT ME" !in without)
        assertEquals("just now", ago(0, 30_000)); assertEquals("12 min ago", ago(0, 12 * 60_000L)); assertEquals("2h ago", ago(0, 130 * 60_000L))
    }

    @Test fun `tagged FitNotes names still get a strength rank`() {
        assertEquals("Incline Barbell Bench Press", plainName("🟥 Incline Barbell Bench Press (Primary)"))
        assertEquals("Cable Low Row - Narrow Grip", plainName("🟩 Cable Low Row - Narrow Grip (Light)"))
        val ranked = strength(listOf(set("2026-12-16", 135.0, 5, "🟩 Flat Barbell Bench Press (Light)")), 170.0, tuesday)
        assertEquals("Novice", ranked.rank)
        assertEquals(2, ranked.level)
        val gain = strength(listOf(set("2026-12-09", 100.0, 5, "🟥 Lat Pulldown (Primary)"), set("2026-12-16", 105.0, 5, "🟥 Lat Pulldown (Primary)")), 170.0, tuesday)
        assertEquals("+5.8 lbs e1RM on Lat Pulldown in the last 7 days", gain.pr)
        val none = strength(listOf(set("2026-12-16", 60.0, 8, "EZ-Bar Preacher Curl"), set("2026-12-16", 150.0, 8, "Zercher Thing")), 170.0, tuesday)
        assertFalse(none.ranked)
        assertEquals(0f, none.progress)
        assertEquals(listOf("Zercher Thing"), none.unmapped)
    }

    @Test fun `machine lifts count at a cautious factor`() {
        val s = strength(listOf(set("2026-12-16", 200.0, 8, "🟥 Hack Squat (Primary)"), set("2026-12-16", 150.0, 8, "Romanian Deadlift - Smith Machine")), 170.0, tuesday)
        assertEquals("Beginner", s.rank); assertEquals("Based on 2 of 6 lifts", s.basis); assertEquals(1.62f, s.progress, .01f)
        val hack = s.lifts.first { it.core == Core.SQUAT_HACK }
        assertTrue(hack.variant.estimate)
        // 1.25 × 170 lbs at 0.8 is 265.6 on the machine, and the e1RM is 253.3
        assertEquals(12.3, hack.next!!, .05)
        // An old heavier set doesn't count once the last 90 days of training that lift are lighter
        val bench = strength(listOf(set("2026-01-05", 300.0, 5), set("2026-12-16", 135.0, 5)), 170.0, tuesday)
        assertEquals(157.5, bench.lifts.single().raw, .01)
        val women = strength(listOf(set("2026-12-16", 135.0, 5)), 170.0, tuesday, female = true)
        assertEquals("Intermediate", women.rank)
        assertEquals(null, strength(listOf(set("2026-12-16", 400.0, 5)), 170.0, tuesday).lifts.single().next)
    }

    @Test fun `exercise names map to the right lift`() {
        fun of(name: String) = ruleFor(name)?.let { "${it.core?.name ?: OTHER} ${it.variant?.id ?: ""}".trim() }
        for ((name, lift) in listOf("🟥 Incline Barbell Bench Press (Primary)" to "INCLINE_BENCH barbell", "🟩 Flat Barbell Bench Press (Light)" to "BENCH barbell", "Hack Squat" to "SQUAT_HACK hack",
            "Romanian Deadlift - Smith Machine" to "HINGE_RDL smith_rdl", "Smith RDL" to "HINGE_RDL smith_rdl", "Stiff-Legged Deadlift" to "HINGE_RDL rdl", "Sumo Deadlift" to "HINGE_RDL deadlift",
            "🟥 Lat Pulldown (Primary)" to "PULL_ROW cable", "🟩 Cable Low Row - Narrow Grip (Light)" to "PULL_ROW cable", "Seated Cable Row" to "PULL_ROW cable", "T-Bar Row" to "PULL_ROW barbell",
            "Incline Bench Dumbbell Row" to "PULL_ROW db", "Smith Machine Bench Press" to "BENCH smith", "Machine Chest Press" to "BENCH machine", "Incline Smith Press" to "INCLINE_BENCH smith",
            "Seated Dumbbell Press" to "OHP db", "Machine Shoulder Press" to "OHP machine", "Barbell Squat" to "SQUAT_HACK barbell",
            "EZ-Bar Preacher Curl" to "OTHER", "🟥 Hanging Leg Raise (Primary)" to "OTHER", "Leg Press" to "OTHER", "Upright Row" to "OTHER", "Seated Incline Dumbbell Curl" to "OTHER", "Rowing Machine" to "OTHER"))
            assertEquals(name, lift, of(name))
        assertNull(ruleFor("Zercher Thing"))
        // Everything built in is known
        assertEquals(emptyList<String>(), library(emptyList(), emptyList()).map { it.name }.filter { ruleFor(it) == null })
    }

    @Test fun `your own mapping beats the rules, and Gemini only fills gaps`() {
        fun saved(name: String, lift: String, variant: String, source: String) = mapOf(mappingKey(name) to ExerciseMapping(mappingKey(name), lift, variant, source))
        assertEquals(null, resolve("🟥 Lat Pulldown (Primary)", saved("Lat Pulldown (Light)", OTHER, "", BY_YOU))!!.core)
        assertEquals(Core.PULL_ROW, resolve("Lat Pulldown", saved("Lat Pulldown", OTHER, "", BY_GEMINI))!!.core)
        val zercher = resolve("Zercher Thing", saved("Zercher Thing", "SQUAT_HACK", "barbell", BY_GEMINI))!!
        assertEquals(Core.SQUAT_HACK to BY_GEMINI, zercher.core to zercher.source)
    }

    @Test fun `DEXA scans stay apart from scale readings`() {
        val old = BodyScan(1, "2026-01-12", 180.0, 29.6, null)
        val new = BodyScan(2, "2026-12-20", 172.0, 24.1, 131.0)
        val scale = listOf(BodyEntry("2026-01-10", 181.0, 18.5, SYNCED), BodyEntry("2026-01-20", 180.0, 18.3, SYNCED), BodyEntry("2026-12-20", 172.4, 16.0, SYNCED), BodyEntry("2026-12-22", 172.0, 15.9, SYNCED))
        assertEquals(126.7, old.leanMass!!, .05); assertEquals(131.0, new.leanMass!!, .001)
        assertEquals("−5.5 points body fat, +4.3 lbs lean, −11.8 lbs fat", scanChange(old, new))
        assertEquals("11 months ago", scanAge(old, tuesday)); assertEquals("2 days ago", scanAge(new, tuesday)); assertEquals("5 ft 10 in", heightText(70.0))
        assertEquals(11.2, scaleGap(old, scale)!!, .001)
        val days = timeline(scale, listOf(old, new))
        assertEquals(listOf("2026-01-10", "2026-01-12", "2026-01-20", "2026-12-20", "2026-12-22"), days.map { it.date })
        assertEquals(24.1 to DEXA, days[3].fat to days[3].source)
        val t = targets.copy(fatOffset = 8.0)
        assertEquals(23.9, calibratedFat(days[4], t)!!, .001); assertEquals(24.1, calibratedFat(days[3], t)!!, .001)
        val text = aboutMe(Me(BodyProfile(1, 70.0, "Male", "2023-10-22", "Cut"), listOf(old, new)), t.copy(goalWeight = 165.0), BodyStats(days, t, tuesday), tuesday)
        for (line in listOf("height: 5 ft 10 in", "sex: male", "liftingExperience: 3 years 2 months", "currentPhase: cut", "goalWeight: 165 lbs",
            "dexaAnchor (GROUND TRUTH): 24.1% body fat, 172.0 lbs, 131.0 lbs lean mass on 2026-12-20 (2 days ago)", "previousDexa (GROUND TRUTH): 29.6% body fat, 180.0 lbs, 126.7 lbs lean mass on 2026-01-12 (11 months ago)",
            "scaleBodyFat (ESTIMATE): 23.9% on 2026-12-22 (scale reading 15.9% + 8, my own calibration)")) assertTrue("$line\nmissing from\n$text", line in text)
        assertTrue("sex: not given" in aboutMe(Me(), targets, null, tuesday) && "no scan yet" in aboutMe(Me(), targets, null, tuesday))
    }

    @Test fun `the today check-in leaves earlier days out`() {
        val d = Day(steps = 588, sleepMin = 385, kcal = 420, protein = 31, carbs = 42, fat = 10, stepDays = List(7) { 5000 } + 588, sleepDays = List(7) { 385 })
        val t = targets.copy(bedTarget = 23 * 60)
        val sets = listOf(set("2026-12-16", 100.0, 5))
        val text = todaySummary(d, t, sets, tuesday, 14 * 60, null, Me())
        for (line in listOf("calories: 420 of 1700 (1280 left)", "protein: 31 g of 128 g (97 g left)", "steps: 588 of 6500 (5912 left), about 59 min of walking", "lastNight: 6h 25m (goal 8h)",
            "tonightTargetBedtime: 11:00 pm, in 9h", "day: workout day, nothing logged yet", "loggedToday: nothing")) assertTrue("$line\nmissing from\n$text", line in text)
        for (word in listOf("2026-12-16", "average", "debt", "Overdue", "streak", "daysSince")) assertFalse("$word is in\n$text", word in text.substringAfter("NUTRITION TODAY").substringBefore("TREND BACKGROUND"))
        val done = todaySummary(d.copy(kcal = 1800), t, sets + set("2026-12-22", 105.0, 10) + set("2026-12-22", 200.0, 8, "Hack Squat", done = false), tuesday, 23 * 60 + 30, null, Me())
        assertTrue(done, "calories: 1800 of 1700 (100 over)" in done && "11:00 pm, already past" in done && "workout under way, 1 planned sets left" in done && "loggedToday: Flat Barbell Bench Press 105x10" in done)
        assertTrue("rest day, next workout tomorrow" in todaySummary(d, t, listOf(set("2026-12-21", 100.0, 5)), tuesday, 600, null, Me()))
        assertEquals("Left today: 1,280 kcal, 97 g protein, 5,912 steps.", todayFacts(d, t))
    }

    @Test fun `planned sets don't count until they are ticked`() {
        val sets = listOf(set("2026-12-10", 100.0, 5), set("2026-12-21", 300.0, 5, done = false))
        assertTrue(trophies(sets).isEmpty())
        assertEquals(1, series(sets, Metric.MaxWeight).size)
        assertEquals("100.0", repMaxes(sets).first().weight.toString())
        assertEquals(2, exportCsv(sets).trim().lines().size)
    }

    @Test fun `supersets link, unlink and tidy up`() {
        val slots = listOf("a", "b", "c", "d").map { Slot(it, 0) }
        val linked = linkSuperset(slots, "a", setOf("c"))
        assertEquals(listOf("a", "c", "b", "d"), linked.map { it.key })
        assertEquals(listOf(1, 1, 0, 0), linked.map { it.superset })
        val two = linkSuperset(linked, "b", setOf("d"))
        assertEquals(listOf(1, 1, 2, 2), two.map { it.superset })
        assertEquals(listOf(0, 0, 1, 1), linkSuperset(two, "a", emptySet()).map { it.superset })
        // Taking one from a pair dissolves what's left of it
        assertEquals(listOf(0, 1, 1, 1), linkSuperset(two, "b", setOf("d", "c")).sortedBy { it.key }.map { it.superset })
        assertEquals("c", nextInSuperset(two, "a"))
        assertEquals("a", nextInSuperset(two, "c"))
        assertNull(nextInSuperset(slots, "a"))
    }

    @Test fun `logging a routine day copies previous sets and keeps supersets apart`() {
        val history = listOf(set("2026-12-15", 100.0, 8, "Row"), set("2026-12-18", 110.0, 8, "Row"), set("2026-12-18", 110.0, 7, "Row"),
            set("2026-12-22", 50.0, 10, "Curl", position = 1, superset = 1))
        val plans = listOf(RoutineExercise(1, 1, "Row", "Back", 1, 1), RoutineExercise(2, 1, "Press", "Chest", 2, 1, "135.0x5;140.0x3"),
            RoutineExercise(3, 1, "Curl", "Biceps", 3), RoutineExercise(4, 1, "New Lift", "Legs", 4))
        val planned = planSets(plans, history, "2026-12-22")
        assertEquals(listOf("Row", "Row", "Press", "Press", "New Lift"), planned.map { it.exercise })
        assertEquals(listOf(110.0, 110.0, 135.0, 140.0, 0.0), planned.map { it.weight })
        assertEquals(listOf(2, 2, 2, 2, 0), planned.map { it.superset })
        assertEquals(listOf(2, 2, 3, 3, 4), planned.map { it.position })
        assertTrue(planned.none { it.done })
    }

    @Test fun `graph metrics`() {
        val sets = listOf(set("2026-12-01", 100.0, 5), set("2026-12-01", 80.0, 12), set("2026-12-08", 95.0, 5), set("2026-12-15", 105.0, 6))
        fun values(m: Metric, reps: Int = 1) = series(sets, m, reps).map { it.value }
        assertEquals(listOf(100.0, 95.0, 105.0), values(Metric.MaxWeight))
        assertEquals(listOf(12.0, 5.0, 6.0), values(Metric.MaxReps))
        assertEquals(listOf(960.0, 475.0, 630.0), values(Metric.MaxVolume))
        assertEquals(listOf(1460.0, 475.0, 630.0), values(Metric.WorkoutVolume))
        assertEquals(listOf(17.0, 5.0, 6.0), values(Metric.WorkoutReps))
        assertEquals(listOf(100.0, 95.0), values(Metric.WeightForReps, 5))
        assertEquals(listOf(100.0, 105.0), values(Metric.Records, 5))
        assertEquals(1, inRange(series(sets, Metric.MaxWeight), 0, LocalDate.parse("2027-01-10")).size)
        val (a, b) = trendLine(listOf(Point(tuesday, 10.0), Point(tuesday.plusDays(1), 20.0), Point(tuesday.plusDays(2), 30.0)))!!
        assertEquals(10.0, a, 0.001); assertEquals(30.0, b, 0.001)
        assertEquals(listOf(0.0, 20.0, 40.0, 60.0, 80.0), axisTicks(70.0, 80.0, true))
        assertTrue(axisTicks(171.2, 174.9, false).let { it.first() <= 171.2 && it.last() >= 174.9 })
        assertTrue(axisTicks(0.0, 0.0, true).size > 1)
    }

    @Test fun `the graph strip names the set behind a point`() {
        val sets = listOf(set("2026-12-01", 105.0, 10), set("2026-12-01", 110.0, 5), set("2026-12-01", 95.0, 12), set("2026-12-08", 200.0, 1))
        val day = LocalDate.parse("2026-12-01")
        assertEquals("105.0 lbs × 10 reps", pointDetail(sets, Metric.E1rm, 1, day))
        assertEquals("110.0 lbs × 5 reps", pointDetail(sets, Metric.MaxWeight, 1, day))
        assertEquals("95.0 lbs × 12 reps", pointDetail(sets, Metric.MaxReps, 1, day))
        assertEquals("105.0 lbs × 10 reps", pointDetail(sets, Metric.Records, 8, day))
        assertEquals("3 sets", pointDetail(sets, Metric.WorkoutVolume, 1, day))
        assertEquals("200.0 lbs × 1 rep", pointDetail(sets, Metric.E1rm, 1, LocalDate.parse("2026-12-08")))
    }

    @Test fun `rep maxes mark the ones covered by more reps`() {
        val records = repMaxes(listOf(set("2026-12-01", 100.0, 5), set("2026-12-02", 120.0, 3)))
        assertEquals(listOf(120.0, 120.0, 120.0, 100.0, 100.0), records.map { it.weight })
        assertEquals(listOf(false, false, true, false, true), records.map { it.own })
    }

    @Test fun `body fat multiplier skips DEXA scans`() {
        assertEquals(29.6, calibratedFat(BodyEntry("2026-12-22", 172.0, 18.5, MANUAL), targets.copy(fatMultiplier = 1.6))!!, 0.001)
        assertEquals(24.0, calibratedFat(BodyEntry("2026-12-22", 172.0, 24.0, DEXA), targets.copy(fatMultiplier = 1.6))!!, 0.001)
        assertEquals(18.5, calibratedFat(BodyEntry("2026-12-22", 172.0, 18.5, SYNCED), targets)!!, 0.001)
        assertEquals(0.5f, goalProgress(180.0, 175.0, 170.0), 0.001f)
        assertEquals(0.5f, goalProgress(160.0, 165.0, 170.0), 0.001f)
        assertEquals(0f, goalProgress(180.0, 185.0, 170.0), 0.001f)
        assertEquals(1f, goalProgress(180.0, 170.0, 170.0), 0.001f)
    }

    @Test fun `typed-in weigh-ins beat synced ones`() {
        val saved = listOf(BodyEntry("2026-12-20", 172.0, null, MANUAL), BodyEntry("2026-12-21", 171.0, 18.0, SYNCED))
        val synced = listOf(BodyEntry("2026-12-20", 173.0, 18.0, SYNCED), BodyEntry("2026-12-21", 171.0, 18.0, SYNCED), BodyEntry("2026-12-22", 170.5, 17.9, SYNCED))
        // The typed weight stays, and the scale's body fat fills the gap
        assertEquals(listOf(BodyEntry("2026-12-20", 172.0, 18.0, MANUAL), synced[2]), bodyUpdates(synced, saved))
        // A later sync without body fat doesn't erase one that arrived earlier
        assertEquals(emptyList<BodyEntry>(), bodyUpdates(listOf(BodyEntry("2026-12-21", 171.0, null, SYNCED)), saved))
    }

    @Test fun `steps come from the app that counted them`() {
        val zone = java.time.ZoneId.of("America/Toronto")
        fun at(day: String, time: String) = java.time.LocalDateTime.parse("${day}T$time").atZone(zone).toInstant()
        fun rec(app: String, from: String, to: String, n: Long, day: String = "2026-12-22", end: String = day) = StepRecord(app, at(day, from), at(end, to), n)
        // The phone on a desk against a tracker on the wrist
        val day = listOf(rec("android", "09:00", "09:01", 1), rec("fitbit", "08:00", "09:00", 2000), rec("fitbit", "09:00", "10:00", 3204))
        val sources = stepsByDay(day, zone)[tuesday]!!
        assertEquals(mapOf("android" to 1, "fitbit" to 5204), sources)
        assertEquals(5204 to "fitbit", pickSteps(1, sources)); assertEquals(5204 to "fitbit", pickSteps(0, sources))
        // Close enough: Health Connect's own total stands
        assertEquals(5100 to null, pickSteps(5100, sources)); assertEquals(6000 to null, pickSteps(6000, sources)); assertEquals(7 to null, pickSteps(7, emptyMap()))
        // A daily summary over the same minutes isn't added on top
        assertEquals(5300, stepTotal(day.filter { it.app == "fitbit" } + rec("fitbit", "00:00", "12:00", 5300)))
        assertEquals(5204, stepTotal(day.filter { it.app == "fitbit" } + rec("fitbit", "00:00", "12:00", 5000)))
        // 11 pm to 1 am is half yesterday's. 7 pm in Toronto is already tomorrow in UTC, and still today here
        assertEquals(mapOf(tuesday to mapOf("a" to 500)), stepsByDay(listOf(rec("a", "19:30", "20:00", 500)), zone))
        val late = stepsByDay(listOf(rec("a", "23:00", "01:00", 100, "2026-12-21", "2026-12-22")), zone)
        assertEquals(50, late[tuesday]!!["a"]); assertEquals(50, late[tuesday.minusDays(1)]!!["a"])
        assertTrue(isPhone("com.android.healthconnect.phone.jd5bdd") && isPhone("android") && !isPhone("com.fitbit.FitbitMobile"))
        val d = Day(steps = 5204, stepSources = listOf(StepSource("Google Health", 5204, 600), StepSource("This phone", 1, 541)), stepsFrom = "Google Health", stepsCombined = 1)
        assertTrue(stepsNote(d)!!, "Using Google Health's own count. Health Connect's combined total is only 1," in stepsNote(d)!!)
        assertNull(stepsNote(d.copy(stepsFrom = null))); assertTrue("Allow the rest" in stepsNote(Day(stepsAllowed = false))!!); assertTrue("No app has sent" in stepsNote(Day())!!); assertTrue("couldn't be read" in stepsNote(Day(steps = 900, stepsFailed = true))!!)
    }

    @Test fun `sync attempts survive a round trip`() {
        val good = SyncAttempt(1798000000000, "Opened", true, 1, 1, 42, "Google Health 10261, This phone 1", 10261, "")
        assertEquals(good, unpackAttempt(packAttempt(good))); assertTrue(good.worked)
        val bad = SyncAttempt(1798000000000, "Refresh", true, error = "steps: RemoteException\tbinder\ndied")
        assertEquals(bad.copy(error = "steps: RemoteException binder died"), unpackAttempt(packAttempt(bad))); assertFalse(bad.worked)
        assertTrue(attemptText(good), "showed 10,261. Aggregate to now 1, whole day 1, 42 records (Google Health 10261, This phone 1)" in attemptText(good))
        assertNull(unpackAttempt("nonsense"))
    }

    @Test fun `missing body fat is explained`() {
        fun reading(value: Double, day: String) = Reading(value, java.time.LocalDateTime.parse("${day}T07:12"), "Renpho Health")
        val weight = reading(172.0, "2026-12-22")
        assertNull(fatNote(BodySync(true, true, weight, reading(18.5, "2026-12-20")), tuesday))
        assertTrue("Renpho Health sent your weight" in fatNote(BodySync(true, true, weight, null), tuesday)!!)
        assertTrue("isn't sharing body fat" in fatNote(BodySync(true, false, weight, null), tuesday)!!)
        assertTrue("No weigh-ins" in fatNote(BodySync(true, true, null, null), tuesday)!!)
        assertEquals("The last body fat reading is 22 days old.", fatNote(BodySync(true, true, weight, reading(18.5, "2026-11-30")), tuesday))
        assertTrue(readingText(weight).endsWith("7:12 am, from Renpho Health"))
    }

    @Test fun `week strip`() {
        val sets = listOf(set("2026-12-20", 100.0, 5), set("2026-12-21", 100.0, 5))
        val tue = weekStrip(sets, 4, tuesday)
        assertEquals(listOf(true, false, false, false, false, false, false), tue.days)
        assertEquals("3 to go", tue.gauge.value)
        assertEquals("6 days left this week to fit them in.", tue.gauge.note)
        assertEquals(0, tue.gauge.level)
        assertEquals("2 days left this week, enough for 2 more workouts.", weekStrip(sets, 4, LocalDate.parse("2026-12-26")).gauge.note)
        assertEquals("Train every day left to make it.", weekStrip(sets, 4, LocalDate.parse("2026-12-25")).gauge.note)
        assertEquals("Goal hit", weekStrip(sets, 1, tuesday).gauge.value)
        assertEquals("1 short", weekStrip(sets + set("2026-12-27", 100.0, 5), 3, LocalDate.parse("2026-12-27")).gauge.value)
    }

    @Test fun `steps are flagged only when well behind pace`() {
        // 588 of 6,500 at 12:17 pm, up since 8:16 am
        assertEquals(1, stepLevel(588, 6500, 8 * 60 + 16, null, 12 * 60 + 17))
        assertEquals(0, stepLevel(2400, 6500, 8 * 60 + 16, null, 14 * 60))
        assertEquals(0, stepLevel(6500, 6500, null, null, 23 * 60))
        assertEquals(0, stepLevel(0, 6500, 420, 60, 30))
        assertEquals(2, stepLevel(0, 6500, 420, 23 * 60, 22 * 60 + 30))
        assertNull(stepsFlag(Day(), targets, 20 * 60))
        assertEquals(Flag("Behind Pace", 1), stepsFlag(Day(steps = 588, stepDays = listOf(7000, 588)), targets, 14 * 60))
    }

    @Test fun `missed workouts are flagged`() {
        fun flag(vararg days: String, today: LocalDate = tuesday) = strengthFlag(days.map { set(it, 100.0, 5) }, 4, today)
        assertNull(flag())
        assertNull(flag("2026-12-21"))
        assertNull(flag("2026-12-20"))
        assertEquals(Flag("Workout Due", 1), flag("2026-12-19"))
        assertEquals(Flag("Workout Overdue", 2), flag("2026-12-16"))
        // Saturday with one done: three to go in two days
        assertEquals(Flag("Off Pace", 1), flag("2026-12-25", today = LocalDate.parse("2026-12-26")))
        assertNull(flag("2026-12-21", "2026-12-22", "2026-12-23", "2026-12-24", today = LocalDate.parse("2026-12-27")))
    }

    @Test fun `sleep, food and weight flags`() {
        assertEquals(Flag("Low Sleep", 2), sleepFlag(Day(sleepMin = 350, sleepDays = listOf(480, 350)), targets))
        assertEquals(Flag("High Sleep Debt", 2), sleepFlag(Day(sleepMin = 380, sleepDays = List(7) { 380 }), targets))
        assertEquals(Flag("Sleep Debt", 1), sleepFlag(Day(sleepMin = 430, sleepDays = List(7) { 430 }), targets))
        assertNull(sleepFlag(Day(sleepMin = 470, sleepDays = List(7) { 470 }), targets))
        assertNull(sleepFlag(Day(), targets))
        assertEquals(Flag("Over Target", 1), nutritionFlag(Day(kcal = 1750), targets, 600))
        assertEquals(Flag("Over Target", 2), nutritionFlag(Day(kcal = 1900), targets, 600))
        assertEquals(Flag("Low Protein", 1), nutritionFlag(Day(kcal = 1500, protein = 60), targets, 21 * 60))
        assertNull(nutritionFlag(Day(kcal = 900, protein = 60), targets, 15 * 60))
        assertNull(nutritionFlag(Day(), targets, 21 * 60))
        fun body(then: Double, now: Double) = BodyStats(listOf(BodyEntry("2026-11-22", then, null, MANUAL), BodyEntry("2026-12-22", now, null, MANUAL)), targets, tuesday)
        assertEquals(Flag("Off Trend", 1), weightFlag(body(170.0, 173.0), 165.0))
        assertNull(weightFlag(body(176.0, 173.0), 165.0))
        assertNull(weightFlag(body(170.0, 173.0), null))
    }

    @Test fun `bedtime window counts down to the target`() {
        val bed = 23 * 60
        val wake = 7 * 60
        val noon = sleepGauge(480, bed, wake, 12 * 60 + 17)
        assertEquals("10h 43m left", noon.value)
        assertEquals("Lights out at 11:00 pm gives you 8h before 7:00 am.", noon.note)
        assertEquals(0, noon.level)
        assertEquals(1, sleepGauge(480, bed, wake, 22 * 60 + 30).level)
        assertEquals("Now", sleepGauge(480, bed, wake, bed).value)
        assertEquals("Bed now still gets you 7h 30m before 7:00 am.", sleepGauge(480, bed, wake, bed + 30).note)
        assertEquals(2, sleepGauge(480, bed, wake, 60).level)
        assertEquals("Lights out at 1:30 am gives you 5h 30m before 7:00 am, 2h 30m short of your 8h goal.", sleepGauge(480, 90, wake, 20 * 60).note)
        assertEquals("Your target was 11:00 pm, 30 min ago.", sleepGauge(480, bed, null, bed + 30).note)
        assertEquals("Not set", sleepGauge(480, null, wake, 0).value)
    }

    @Test fun `bedtime compared with the target`() {
        assertEquals(85, bedtimeGap(25, 23 * 60)); assertEquals(-20, bedtimeGap(22 * 60 + 40, 23 * 60)); assertNull(bedtimeGap(null, 0))
        assertEquals(26, bedtimeSpread(listOf(23 * 60, 23 * 60 + 40, 20))); assertNull(bedtimeSpread(listOf(1380)))
        fun next(target: Int, time: String) = nextReminder(target, 30, java.time.LocalDateTime.parse(time)).toString()
        assertEquals("2026-12-22T22:30", next(23 * 60, "2026-12-22T12:00"))
        assertEquals("2026-12-23T22:30", next(23 * 60, "2026-12-22T22:30"))
        assertEquals("2026-12-22T23:40", next(10, "2026-12-22T23:00"))
    }

    @Test fun `the same walk from two apps is listed once`() {
        fun at(time: String) = java.time.LocalDateTime.parse("2026-12-21T$time")
        val list = tidyActivities(listOf(Activity("Run", at("07:00"), 25), Activity("Walk", at("18:01"), 28), Activity("Walk", at("18:00"), 30), Activity("Walk", at("12:00"), 0)))
        assertEquals(listOf("Walk" to 30, "Run" to 25), list.map { it.name to it.minutes })
    }

    @Test fun `the coach sees everything together`() {
        val t = targets.copy(bedTarget = 23 * 60, goalWeight = 165.0, goalFat = 15.0, fatMultiplier = 1.6)
        val body = BodyStats(listOf(BodyEntry("2026-12-12", 174.0, null, MANUAL), BodyEntry("2026-12-22", 172.0, 18.5, SYNCED)), t, tuesday)
        val d = Day(steps = 588, sleepMin = 350, kcal = 900, protein = 40, stepDays = List(7) { 5000 } + 588, sleepDays = List(7) { 400 },
            kcalDays = listOf(1700, 1650, 2100, 1200, 1700, 0, 1750, 900), proteinDays = List(7) { 98 } + 40, carbDays = List(7) { 180 } + 60, fatDays = List(7) { 57 } + 20,
            bed = 25, beds = listOf(1380, 1420, 20), activities = listOf(Activity("Walk", java.time.LocalDateTime.parse("2026-12-20T18:00"), 34)))
        val lifts = listOf(set("2026-12-16", 135.0, 5), set("2026-12-16", 95.0, 5, "Zercher Thing"))
        val text = weekSummary(d, t, lifts, tuesday, body, 14 * 60, Me(), strength(lifts, 172.0, tuesday))
        for (line in listOf("alertsShownInApp: Workout Overdue, Behind Pace, Low Sleep", "timeNow: 2:00 pm",
            "averageStepsLast7FullDays: 5000 (goal 6500)", "recentActivities: Walk 34 min on 2026-12-20",
            "averageBedtime: 12:25 am, varies by about 26 min either side", "targetBedtime: 11:00 pm, average is 1h 25m later",
            "calorieAdherence: 4 of 6 logged days within 10% of goal, 1 over, 1 under",
            "protein: average 98 g of 128 g goal (30 g short), today so far 40 g", "carbs: average 180 g of 170 g goal (10 g over)", "fat: average 57 g of 57 g goal (0 g over)",
            "scaleWeight: 172.0 lbs on 2026-12-22, −7.0 lbs to goal", "weeklyTrend: ", "goalWeight: 165 lbs, goal body fat 15%", "scaleBodyFat (ESTIMATE): 29.6% on 2026-12-22 (scale reading 18.5% × 1.6, my own calibration)",
            "strengthTier (computed by the app, final): Novice, 2.3 on a 0 to 4 scale, based on 1 of 6 lifts at 172.0 lbs bodyweight", "- Bench Press: Novice, e1RM 157.5 lbs from Flat Barbell Bench Press, 57.5 lbs short of Intermediate",
            "coreLiftsNotLogged: Incline Bench, Squat / Hack Squat, Deadlift / RDL, Pulldown / Row, Overhead Press", "exercisesNotMatchedToALift: Zercher Thing"))
            assertTrue("$line\nmissing from\n$text", line in text)
        assertFalse("ABOUT ME" in weekSummary(d, t, emptyList(), tuesday))
    }

    @Test fun `the calorie call follows the two-week trend`() {
        val cut = Me(BodyProfile(phase = "Cut", sex = "Male"))
        val full = Day(kcalDays = List(7) { 1690 } + 400, proteinDays = List(7) { 128 } + 30)
        // Weigh-ins that change by `perWeek` pounds a week
        fun body(perWeek: Double, start: Double = 180.0) = BodyStats((0..20).map { BodyEntry(tuesday.minusDays(20L - it).toString(), start + perWeek * it / 7, null, SYNCED) }, targets, tuesday)
        fun call(perWeek: Double, d: Day = full, t: Targets = targets, me: Me = cut) = calorieCall(d, t, body(perWeek), me)
        assertEquals(CalorieCall(HOLD, "", "On track, losing 0.8 lb/wk."), call(-0.8))
        assertEquals(CalorieCall(INCREASE, "~+200–300 kcal", "Losing 1.4 lb/wk, faster than your band, which risks muscle.", "", true), call(-1.4))
        // 1,700 leaves 200 above the 1,500 floor
        assertEquals(CalorieCall(DECREASE, "~−150–200 kcal", "Weight has been flat for two weeks.", "", true), call(0.0))
        assertEquals("~−50–150 kcal" to false, call(-0.42).let { it.delta to it.clear })
        assertEquals("~−200–250 kcal", call(0.0, full.copy(kcalDays = List(7) { 2200 } + 0), targets.copy(kcal = 2200)).delta)
        assertTrue("add steps" in call(0.0, full.copy(kcalDays = List(7) { 1550 } + 0), targets.copy(kcal = 1550)).why)
        // Gaps in the log, or a target that isn't being hit, come before any cut
        val gaps = call(0.0, full.copy(kcalDays = listOf(1700, 0, 0, 1700, 0, 1700, 0, 400)))
        assertEquals(HOLD, gaps.call); assertTrue(gaps.note, "3 of the last 7 days" in gaps.note)
        assertTrue("hit the current target first" in call(0.0, full.copy(kcalDays = List(7) { 1900 } + 0)).why)
        assertEquals("~+250 kcal", call(-1.4, full.copy(kcalDays = List(7) { 1450 } + 0)).delta)
        assertTrue("Protein first: you're 28 g a day short." in call(-0.8, full.copy(proteinDays = List(7) { 100 } + 0)).why)
        assertEquals(HOLD, calorieCall(full, targets, BodyStats(listOf(BodyEntry("2026-12-22", 172.0, null, MANUAL)), targets, tuesday), cut).call)
        assertEquals(HOLD, call(0.0, me = Me(BodyProfile(phase = "Recomp"))).call); assertEquals(INCREASE, call(0.0, me = Me(BodyProfile(phase = "Lean bulk"))).call)
        assertEquals(DECREASE, call(1.0, full.copy(kcalDays = List(7) { 2800 } + 0), targets.copy(kcal = 2800), Me(BodyProfile(phase = "Lean bulk"))).call)
        assertEquals("cut", paceBand(targets.copy(goalWeight = 165.0), Me(), 172.0)!!.phase); assertNull(paceBand(targets, Me(), 172.0))

        val text = callSummary(full, targets, body(-1.4), cut)
        for (line in listOf("dailyCalorieTarget: 1700", "averageIntakeLast7FullDays: 1690", "loggingCompleteness: 7 of 7 days", "weightChangeRate: −1.4 lb/wk", "targetPaceBand: −1.0 to −0.5 lb/wk", "activePhase: cut",
            "calorieCall (computed by the app, final): Increase, ~+200–300 kcal | Losing 1.4 lb/wk")) assertTrue("$line\nmissing from\n$text", line in text)
        assertEquals("Increase" to "~+200–300 kcal", callFrom(text)!!.let { it.call to it.delta }); assertNull(callFrom("nothing here"))
        // Gemini's words, the app's numbers
        val shown = Insight("Healthy", withCall(bullets(listOf("Good."), emptyList()), callFrom(text), "You're shedding too fast."), "2026-12-22", true)
        assertEquals(CalorieCall(INCREASE, "~+200–300 kcal", "You're shedding too fast."), shown.call); assertEquals(listOf("Good."), shown.good)
        assertTrue("pendingCalorieAdjustment: Increase ~+200–300 kcal" in pendingCall(full, targets, body(-1.4), cut)); assertTrue("pendingCalorieAdjustment: none" in pendingCall(full, targets, body(-1.1), cut))
    }

    @Test fun `coach bullets split into on track and fixes`() {
        val i = Insight("Recovering", bullets(listOf("Steps are up."), listOf("Protein is 30 g short.\nEat.", "Bed by 11.")), "2026-12-22", true)
        assertEquals(listOf("Steps are up."), i.good)
        assertEquals(listOf("Protein is 30 g short. Eat.", "Bed by 11."), i.fixes)
        assertNull(i.plain)
        assertEquals("Older advice.", Insight("Healthy", "Older advice.", "2026-12-22", true).plain)
    }

    @Test fun `a copied set joins today as planned`() {
        val old = set("2026-12-01", 145.0, 8, position = 3).copy(notes = "slow")
        val alone = copyToToday(old, listOf(old), tuesday)
        assertEquals(SetEntry(0, "2026-12-22", old.exercise, "Chest", 145.0, 8, "", 1, 0, false), alone)
        val busy = listOf(old, set("2026-12-22", 100.0, 5, "Squat", position = 4), set("2026-12-22", 140.0, 5, position = 2, superset = 7))
        assertEquals(2 to 7, copyToToday(old, busy, tuesday).let { it.position to it.superset })
        assertEquals(5, copyToToday(old, busy.take(2), tuesday).position)
    }

    @Test fun `widgets show today or ask for a sync`() {
        val d = Day(steps = 5912, stepStreak = 3, stepDays = listOf(7000, 7000, 7000, 5912), sleepMin = 385, sleepDays = List(7) { 385 }, kcal = 1420, protein = 100)
        val t = targets.copy(bedTarget = 23 * 60)
        val (strength, steps, sleep, food) = widgetStats(listOf(set("2026-12-21", 100.0, 5)), d, t, tuesday, 18 * 60, 14 * 60 + 10)
        assertEquals(Stat("Strength", "1/4", "workouts", "", listOf("Last: yesterday", "Next: tomorrow"), 1f), strength)
        assertEquals(listOf("3-day streak", "As of 2:10 pm"), steps.notes)
        assertEquals("5,912 / 6,500", steps.value + steps.short); assertTrue(steps.badge); assertNull(steps.flag); assertEquals(.91f, steps.bar!!, .01f)
        assertEquals(listOf("11h 5m weekly debt", "Bed at 11:00 pm"), sleep.notes); assertEquals("High Sleep Debt", sleep.flag!!.label)
        assertEquals("1,420 of 1,700 kcal", food.value + " " + food.goal); assertEquals("Protein 100 / 128 g", food.notes[0]); assertEquals(.78f, food.bar!!, .01f)
        val waiting = widgetStats(emptyList(), null, t, tuesday, 600)
        assertEquals(listOf("0/4", "–", "–", "–"), waiting.map { it.value })
        assertEquals("No workouts yet", waiting[0].notes[0]); assertEquals("Open to sync", waiting[1].notes[0])
    }

    @Test fun `next workout follows the weekly goal`() {
        fun next(vararg days: String, today: String = "2026-12-22") = nextWorkout(days.map { set(it, 100.0, 5) }, 4, LocalDate.parse(today)).toString()
        assertEquals("2026-12-22", next())
        assertEquals("2026-12-23", next("2026-12-21"))
        assertEquals("2026-12-24", next("2026-12-22"))
        assertEquals("2026-12-22", next("2026-12-16"))
        // Saturday with three to go: no more rest days
        assertEquals("2026-12-26", next("2026-12-25", today = "2026-12-26"))
        assertEquals("2026-12-28", next("2026-12-21", "2026-12-22", "2026-12-23", "2026-12-24", today = "2026-12-25"))
    }

    @Test fun `the health cache survives a round trip`() {
        val d = Day(steps = 588, stepStreak = 1, sleepMin = 385, sleepScore = null, kcal = 420, protein = 31, carbs = 42, fat = 10, stepDays = listOf(1, 0, 588), sleepDays = listOf(385), bed = 5, wake = null)
        assertEquals(d, unpackDay(packDay(d)))
        assertEquals(Day(), unpackDay(packDay(Day())))
        assertNull(unpackDay("nonsense"))
    }

    @Test fun `protein and weight windows`() {
        assertEquals("100 of 128 g. 280 kcal left to fit it in.", proteinGauge(100, 128, 1420, 1700).note)
        assertEquals(1, proteinGauge(20, 128, 1420, 1700).level)
        assertEquals("Done", proteinGauge(130, 128, 1420, 1700).value)
        assertEquals("Nothing logged yet today.", proteinGauge(0, 128, 0, 1700).note)
        val points = listOf(Point(tuesday.minusDays(40), 190.0), Point(tuesday.minusDays(10), 176.0), Point(tuesday.minusDays(5), 172.0), Point(tuesday, 173.0))
        assertEquals(WeightRange(172.0, 176.0, 0.25f), weightRange(points, tuesday))
        assertNull(weightRange(points.take(2), tuesday))
        assertEquals("At this pace, about 11 weeks to 165 lbs.", goalPace(172.5, -2.9, 165.0))
        assertEquals("Moving away from your goal over the last 4 weeks.", goalPace(172.5, 2.0, 165.0))
        assertEquals("Set a goal weight to see how long it could take.", goalPace(172.5, 2.0, null))
        assertEquals("8h", hm(480)); assertEquals("25m", hm(-25)); assertEquals("7h 15m", hm(435))
    }

    @Test fun `csv survives a round trip and skips repeats`() {
        val csv = "\uFEFFDate,Exercise,Category,Weight,Weight Unit,Reps,Distance,Distance Unit,Time,Comment\r\n" +
            "2026-12-16,🟥 Lat Pulldown (Primary),Back,100,lbs,8,,,,\"slow, \"\"strict\"\"\"\r\n2026-12-16,🟥 Lat Pulldown (Primary),Back,100,lbs,8,,,,\r\n" +
            "2026-12-16,Deadlift,Back,100,kgs,5,,,,\r\n2026-12-16,Running,Cardio,,,,5,km,00:30:00,\r\n"
        val sets = readCsv(csv)
        assertEquals(listOf(100.0, 100.0, 220.5), sets.map { it.weight })
        assertEquals("slow, \"strict\"", sets[0].notes)
        assertTrue(newSets(readCsv(exportCsv(sets)), sets).isEmpty())
    }

    @Test fun `old arm and core exercises move to FitNotes categories`() {
        assertEquals("Biceps", categoryOf("Arms", "Barbell Curl"))
        assertEquals("Triceps", categoryOf("Arms", "Single Arm Tricep Extension"))
        assertEquals("Abs", categoryOf("Core", "Cable Crunch"))
        assertEquals("Neck", categoryOf("Neck", "Neck Curl"))
        assertTrue(search(library(emptyList(), emptyList()), "dum press").all { "Dumbbell" in it.name && "Press" in it.name })
        assertEquals("2.5", fmt(2.5)); assertEquals("12.25", fmt(12.25)); assertEquals("135", fmt(135.0))
    }
}
