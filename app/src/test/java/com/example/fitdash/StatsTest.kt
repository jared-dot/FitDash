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
        assertEquals("Bench Press Dumbbell", plainName("Bench Press (Dumbbell)"))
        val ranked = strength(listOf(set("2026-12-16", 135.0, 5)), 170.0, tuesday)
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
        val s = strength(listOf(set("2026-12-16", 200.0, 8, "Hack Squat"), set("2026-12-16", 150.0, 8, "Romanian Deadlift - Smith Machine")), 170.0, tuesday)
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

    @Test fun `e1RM rises with reps and flattens on long sets`() {
        fun epley(reps: Int) = 1 + reps / 30.0
        assertEquals(1.0, repFactor(1), 1e-9); assertEquals(1.1667, repFactor(5), 1e-4)
        assertEquals(1.3176, repFactor(10), 1e-4); assertEquals(1.3541, repFactor(12), 1e-4); assertEquals(1.4265, repFactor(15), 1e-4)
        // More reps at the same weight never lowers it
        for (r in 1..59) assertTrue("$r to ${r + 1}", repFactor(r + 1) > repFactor(r))
        // Epley up to 9, below it from 10, and further below the longer the set
        for (r in 2..9) assertEquals(epley(r), repFactor(r), 1e-9)
        fun wathan(reps: Int) = 1 / (0.488 + 0.538 * Math.exp(-0.075 * reps))
        fun mayhew(reps: Int) = 1 / (0.522 + 0.419 * Math.exp(-0.055 * reps))
        for (r in 10..30) assertTrue("$r", repFactor(r) < wathan(r))
        // Within 1% of the formula that did best in tests, over the reps most sets are done at
        for (r in 10..15) assertEquals("$r", mayhew(r), repFactor(r), mayhew(r) * 0.01)
        for (r in 10..30) assertTrue("$r", repFactor(r) < epley(r) && epley(r + 1) - repFactor(r + 1) > epley(r) - repFactor(r))
        // No jump where the formulas meet, and no single extra rep past 10 is worth more than Epley's
        for (r in 9..40) assertTrue("$r", repFactor(r + 1) - repFactor(r) < 1 / 30.0)
        val ten = set("2026-12-16", 105.0, 10)
        assertEquals(138.3, ten.e1rm, .05); assertTrue(ten.rough); assertFalse(set("2026-12-16", 105.0, 9).rough)
        assertEquals("≈ 138.3 lbs ± 12", e1rmText(ten)); assertEquals("116.7 lbs ± 6", e1rmText(set("2026-12-16", 100.0, 5))); assertEquals("100.0 lbs", e1rmText(set("2026-12-16", 100.0, 1)))
    }

    @Test fun `variant factors are applied exactly once`() {
        for (core in Core.entries) for (v in core.variants) for (female in listOf(false, true)) for (tier in 1..topTier) {
            val saved = mapOf("lift x" to ExerciseMapping("lift x", core.name, v.id, BY_YOU))
            fun at(weight: Double) = strength(listOf(set("2026-12-16", weight, 1, "Lift X")), 170.0, tuesday, saved, female).lifts.single()
            val what = "$core ${v.id} $tier"
            // The target in the table is the barbell ratio over the factor, once
            val target = tierTarget(core, tier, v, 170.0, female)
            assertEquals(what, core.ratios(female)[tier - 1] * 170.0 / v.factor, target, 1e-9)
            // Lifting exactly the target reaches the tier, and a pound less doesn't
            assertEquals(what, tier, at(target + 1e-6).level); assertEquals(what, tier - 1, at(target - 1).level)
            // The gap is the target minus the shown e1RM, and closing it is what it takes
            val short = at(target * 0.99)
            assertEquals(what, target, short.raw + short.next!!, 1e-6); assertEquals(what, short.level + 1, at(short.raw + short.next!! + 1e-6).level)
        }
    }

    @Test fun `the five tiers start exactly at their ratios`() {
        assertEquals(listOf("Untrained", "Beginner", "Novice", "Intermediate", "Advanced", "Elite"), tiers)
        for (core in Core.entries) for (ratios in listOf(core.men, core.women)) { assertEquals(core.name, 5, ratios.size); assertEquals(core.name, ratios.sorted().distinct(), ratios) }
        // A single at 200 lbs bodyweight: bench tiers begin at 100, 150, 250, 350 and 400
        fun bench(weight: Double) = strength(listOf(set("2026-12-16", weight, 1)), 200.0, tuesday)
        for ((weight, rank, level) in listOf(Triple(99.0, "Untrained", 0), Triple(100.0, "Beginner", 1), Triple(149.0, "Beginner", 1), Triple(150.0, "Novice", 2), Triple(249.0, "Novice", 2), Triple(250.0, "Intermediate", 3),
            Triple(349.0, "Intermediate", 3), Triple(350.0, "Advanced", 4), Triple(399.0, "Advanced", 4), Triple(400.0, "Elite", 5), Triple(600.0, "Elite", 5)))
            assertEquals("$weight", rank to level, bench(weight).let { it.rank to it.level })
        // The gap counts e1RM to the next tier: 25 lbs from Advanced to Elite, and nothing past it
        assertEquals(25.0, bench(375.0).lifts.single().next!!, 1e-9); assertEquals(4.5f, bench(375.0).progress, 1e-6f)
        assertNull(bench(400.0).lifts.single().next); assertEquals(5f, bench(600.0).progress, 0f)
        // No primary lift, no tier
        val none = strength(listOf(set("2026-12-16", 400.0, 1).copy(sessionRole = SessionRole.SECONDARY)), 200.0, tuesday)
        assertFalse(none.ranked); assertEquals("No level yet" to 0, none.rank to none.level)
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

    private val noMappings = Movements()
    private fun roles(sets: List<SetEntry>) = assignRoles(sets, noMappings).map { it.sessionRole.name.take(1) }.joinToString("")

    @Test fun `the first lift of a movement is primary and later ones are secondary`() {
        val day = "2026-12-16"
        // Incline takes the horizontal push slot. Other movements keep their own, and curls never compete.
        val names = listOf("Incline Barbell Bench Press", "Lat Pulldown", "Flat Barbell Bench Press", "Hack Squat", "Romanian Deadlift", "Seated Cable Row", "Overhead Press", "Barbell Curl", "Dumbbell Curl", "Barbell Squat")
        assertEquals("PPSPPPPPPS", roles(names.mapIndexed { i, n -> set(day, 100.0, 8, n, position = i) }))
        // Order comes from the workout, not from when sets were saved
        assertEquals("SP", roles(listOf(set(day, 100.0, 8, "Flat Barbell Bench Press", position = 5), set(day, 100.0, 8, "Incline Barbell Bench Press", position = 2))))
        // Push-ups to warm up aren't a rated lift, so they don't take the slot
        assertEquals("PP", roles(listOf(set(day, 0.0, 20, "Push Up", position = 0), set(day, 135.0, 5, position = 1))))
    }

    @Test fun `supersets and split blocks count each exercise once`() {
        val day = "2026-12-16"
        val names = listOf("Flat Barbell Bench Press", "Lat Pulldown", "Flat Barbell Bench Press", "Lat Pulldown", "Incline Barbell Bench Press", "Flat Barbell Bench Press")
        assertEquals("PPPPSP", roles(names.mapIndexed { i, n -> set(day, 100.0, 8, n, position = i, superset = if (i < 4) 1 else 0) }))
        // A planned exercise that was skipped doesn't hold the slot
        assertEquals("SP", roles(listOf(set(day, 100.0, 8, "Incline Barbell Bench Press", done = false, position = 1), set(day, 100.0, 8, position = 2))))
    }

    @Test fun `order never changes a role that was imported or set by hand`() {
        val light = set("2026-12-10", 100.0, 10, "Lat Pulldown").copy(sessionRole = SessionRole.SECONDARY, roleFrom = RoleFrom.IMPORT)
        val heavy = set("2026-12-16", 130.0, 8, "Lat Pulldown")
        // Alone on its day, a light pulldown would be first in line, and still stays secondary
        assertEquals("SP", roles(listOf(light, heavy)))
        assertEquals("SP", roles(listOf(light.copy(roleFrom = RoleFrom.YOU), heavy)))
        // A set added to that exercise follows it
        assertEquals("SSP", roles(listOf(light, set("2026-12-10", 105.0, 8, "Lat Pulldown"), heavy)))
        // With the first bench marked secondary, the slot is free for the next one
        assertEquals("SP", roles(listOf(set("2026-12-11", 95.0, 10, position = 1).copy(sessionRole = SessionRole.SECONDARY, roleFrom = RoleFrom.YOU), set("2026-12-11", 135.0, 5, "Incline Barbell Bench Press", position = 2))))
        // Copying it to today keeps the choice, and an automatic one is worked out again
        assertEquals(SessionRole.SECONDARY to RoleFrom.IMPORT, copyToToday(light, listOf(light), tuesday).let { it.sessionRole to it.roleFrom })
        assertEquals(SessionRole.SECONDARY, roleOn("2026-12-10", "lat pulldown", listOf(light, heavy), noMappings))
        assertEquals(SessionRole.PRIMARY, roleOn("2026-12-22", "Lat Pulldown", listOf(light, heavy), noMappings))
    }

    @Test fun `secondary sets never touch the tier but earn their own records`() {
        val heavy = set("2026-08-01", 145.0, 5)
        val tired = listOf(set("2026-12-10", 115.0, 10), set("2026-12-16", 120.0, 10)).map { it.copy(sessionRole = SessionRole.SECONDARY, roleFrom = RoleFrom.IMPORT) }
        val s = strength(listOf(heavy) + tired, 170.0, tuesday)
        // The heavy set is over 90 days older than the light ones, and still rates the lift
        assertEquals(145.0, s.lifts.single().set.weight, 0.0); assertEquals(120.0, s.secondary.getValue(Core.BENCH).weight, 0.0)
        assertEquals("Secondary PR: +6.6 lbs e1RM on Flat Barbell Bench Press in the last 7 days", s.pr)
        assertEquals(setOf(tired[1].id), trophies(listOf(heavy) + tired))
        assertEquals(listOf(heavy.e1rm), series(listOf(heavy) + tired, Metric.E1rm).map { it.value })
        assertEquals(3, series(listOf(heavy) + tired, Metric.WorkoutVolume).size)
        // Only ever done tired: no tier, but the graph still has something to show
        val only = strength(tired, 170.0, tuesday)
        assertFalse(only.ranked); assertEquals(2, series(tired, Metric.E1rm).size)
        // Last time compares like with like
        assertEquals(listOf(120.0), previousSets(listOf(heavy) + tired, "Flat Barbell Bench Press", "2026-12-22", SessionRole.SECONDARY).map { it.weight })
        assertEquals(listOf(145.0), previousSets(listOf(heavy) + tired, "Flat Barbell Bench Press", "2026-12-22", SessionRole.PRIMARY).map { it.weight })
    }

    @Test fun `old markers become a role and leave the name`() {
        for ((raw, name, role) in listOf(Triple("🟥 Lat Pulldown (Primary)", "Lat Pulldown", SessionRole.PRIMARY), Triple("🟩 Lat Pulldown (Light)", "Lat Pulldown", SessionRole.SECONDARY), Triple("🔴 Hack Squat", "Hack Squat", SessionRole.PRIMARY),
            Triple("Hack Squat 🟢", "Hack Squat", SessionRole.SECONDARY), Triple("Leg Curl (secondary)", "Leg Curl", SessionRole.SECONDARY), Triple("Leg Curl - Secondary", "Leg Curl", SessionRole.SECONDARY),
            Triple("🟥 Bench Press (Dumbbell) (Secondary)", "Bench Press (Dumbbell)", SessionRole.SECONDARY), Triple("Leg Curl (Light)", "Leg Curl", SessionRole.SECONDARY), Triple("Cable Low Row - Narrow Grip", "Cable Low Row - Narrow Grip", null)))
            assertEquals(raw, ParsedName(name, role), parseName(raw))
    }

    @Test fun `names resolve from saved aliases, then rules, and never from an unreviewed suggestion`() {
        fun alias(raw: String, name: String, by: String, role: SessionRole? = null) = mapOf(raw to ExerciseAlias(raw, name, role, by))
        fun of(raw: String, known: List<String> = emptyList(), aliases: Map<String, ExerciseAlias> = emptyMap(), mapping: Map<String, ExerciseMapping> = emptyMap()) = normalize(raw, known, aliases, mapping)
        val red = "🟥 lat pulldown (Primary)"
        // Rules use the spelling already in the log, then the built-in one
        assertEquals("Lat pulldown", of(red, listOf("Lat pulldown")).canonicalName); assertEquals("Lat Pulldown", of(red).canonicalName)
        val n = of(red)
        assertEquals(listOf(red, Movement.VERTICAL_PULL, "cable", SessionRole.PRIMARY), listOf(n.rawName, n.movement, n.variant!!.id, n.role))
        assertEquals("Pulldown, wide", of(red, aliases = alias(red, "Pulldown, wide", BY_YOU, SessionRole.PRIMARY)).canonicalName)
        assertEquals("lat pull dn", of("lat pull dn", aliases = alias("lat pull dn", "Lat Pulldown", BY_GEMINI)).canonicalName)
        // Kept as it is after undoing a clean-up
        assertEquals(red, of(red, listOf(red, "Lat Pulldown")).canonicalName)
        // A saved Gemini answer fills in the movement
        assertEquals(Movement.HORIZONTAL_PULL, of("Meadows", mapping = mapOf("meadows" to ExerciseMapping("meadows", "PULL_ROW", "cable", BY_GEMINI, "HORIZONTAL_PULL"))).movement)
        assertEquals(listOf(Movement.VERTICAL_PULL, Movement.HORIZONTAL_PULL, Movement.HORIZONTAL_PUSH, Movement.HORIZONTAL_PUSH, Movement.SQUAT, Movement.HINGE, Movement.OHP, null),
            listOf("Lat Pulldown", "Seated Cable Row", "Incline Dumbbell Press", "Bench Press", "Hack Squat", "Smith RDL", "Overhead Press", "Leg Press").map { noMappings[it] })
        // Imported twice, the second time after a merge, the same file adds nothing
        val csv = "Date,Exercise,Category,Weight (lbs),Reps,Comment\n2026-12-10,🟩 Lat Pulldown (Light),Back,100,10,\n2026-12-16,🟥 Lat Pulldown (Primary),Back,130,8,\n"
        val (sets, aliases) = normalizeSets(readCsv(csv), emptyList(), emptyMap(), emptyMap())
        assertEquals(listOf("Lat Pulldown", "Lat Pulldown"), sets.map { it.exercise }); assertEquals("🟩 Lat Pulldown (Light)", sets[0].rawName)
        assertEquals(listOf(SessionRole.SECONDARY to RoleFrom.IMPORT, SessionRole.PRIMARY to RoleFrom.IMPORT), sets.map { it.sessionRole to it.roleFrom })
        assertEquals(2, aliases.size)
        assertTrue(newSets(normalizeSets(readCsv(csv), listOf("Lat Pulldown"), aliases.associateBy { it.rawName }, emptyMap()).first, sets).isEmpty())
        // The app's own export carries roles that were set
        assertEquals(sets.map { it.sessionRole to it.roleFrom }, readCsv(exportCsv(sets)).map { it.sessionRole to it.roleFrom })
        assertEquals(RoleFrom.AUTO, readCsv(exportCsv(listOf(set("2026-12-16", 100.0, 5)))).single().roleFrom)
    }

    @Test fun `duplicates are suggested, and different exercises aren't`() {
        for ((a, b) in listOf("Lat Pulldown" to "lat pull-down", "Lat Pulldown" to "🟥 Lat Pulldown (Primary)", "DB Bench Press" to "Flat Dumbbell Bench Press", "Bench Press" to "Flat Barbell Bench Press", "Smith Machine RDL" to "Romanian Deadlift - Smith Machine",
            "Cable Lat Pulldown" to "Lat Pulldown", "Seated Row" to "Seated Cable Row", "Tricep Push Downs" to "Triceps Pushdown", "OHP" to "Overhead Press", "Cable Flyes" to "Cable Fly", "Bench Press (Dumbbell)" to "Dumbbell Bench Press"))
            assertEquals("$a = $b", signature(a), signature(b))
        for ((a, b) in listOf("Lat Pulldown" to "Seated Cable Row", "Barbell Curl" to "Dumbbell Curl", "Bench Press" to "Incline Bench Press", "Front Squat" to "Barbell Squat", "Smith Machine Bench Press" to "Bench Press", "Leg Curl" to "Leg Extension", "Barbell Row" to "Dumbbell Row"))
            assertFalse("$a = $b", signature(a) == signature(b))
        val twins = library(emptyList(), emptyList()).map { it.name }.groupBy { signature(it) }.filterValues { it.size > 1 }
        assertEquals("built-in exercises that look alike", emptyMap<String, List<String>>(), twins)

        val sets = List(3) { set("2026-12-1$it", 100.0, 8, "Lat Pulldown") } + set("2026-12-16", 100.0, 8, "lat pull-down") + set("2026-12-16", 50.0, 8, "Zercher Thing") + set("2026-12-16", 50.0, 8, "Leg Curl")
        val gemini = listOf(ExerciseAlias("Zercher Thing", "Zercher Squat", null, BY_GEMINI))
        val ideas = mergeIdeas(sets, gemini, emptyList())
        assertEquals(setOf(MergeIdea("lat pull-down", "Lat Pulldown", 1, 3, false), MergeIdea("Zercher Thing", "Zercher Squat", 1, 0, true)), ideas.toSet())
        // Kept separate, in either order, it doesn't come back
        assertEquals(listOf("Zercher Thing"), mergeIdeas(sets, gemini, listOf(MergeChoice(1, "Lat Pulldown", "lat pull-down", false, 0))).map { it.source })
    }

    @Test fun `a merge can be undone exactly`() {
        val from = Exercise("lat pull-down", "Back", true, "slow", 5.0, null, null)
        val to = Exercise("Lat Pulldown", "Back", false, "wide grip", null, 90, null)
        val aliases = listOf(ExerciseAlias("🟩 lat pull-down (Light)", "lat pull-down", SessionRole.SECONDARY, BY_RULE)).associateBy { it.rawName }
        val start = NameState(listOf(NamedRow(1, "Lat Pulldown"), NamedRow(2, "lat pull-down", "🟩 lat pull-down (Light)"), NamedRow(3, "Squat"), NamedRow(4, "lat pull-down")), listOf(NamedRow(1, "lat pull-down"), NamedRow(2, "Lat Pulldown")),
            listOf(from, to).associateBy { it.name }, aliases)
        val (merged, record) = merge(start, "lat pull-down", "Lat Pulldown")
        assertEquals(listOf("Lat Pulldown", "Lat Pulldown", "Squat", "Lat Pulldown"), merged.sets.map { it.name })
        assertEquals("🟩 lat pull-down (Light)", merged.sets[1].raw)
        assertEquals(Exercise("Lat Pulldown", "Back", true, "wide grip\nslow", 5.0, 90, null), merged.exercises.values.single())
        // Both the old name and the one that pointed to it now lead to the new one, and the role hint is kept
        assertEquals(listOf("Lat Pulldown", "Lat Pulldown"), listOf("lat pull-down", "🟩 lat pull-down (Light)").map { normalize(it, emptyList(), merged.aliases, emptyMap()).canonicalName })
        assertEquals(SessionRole.SECONDARY, merged.aliases.getValue("🟩 lat pull-down (Light)").role)
        // The record survives being stored as text
        val saved = MergeRecord.read(record.write())
        assertEquals(record, saved); assertEquals(start, unmerge(merged, "lat pull-down", "Lat Pulldown", saved))
        // Logged under the new name since then: stays. Imported under the old one: goes back. Settings changed since then: kept.
        val later = merged.copy(sets = merged.sets + NamedRow(5, "Lat Pulldown") + NamedRow(6, "Lat Pulldown", "lat pull-down"), exercises = mapOf("Lat Pulldown" to to.copy(rest = 120)))
        val undone = unmerge(later, "lat pull-down", "Lat Pulldown", saved)
        assertEquals(listOf("Lat Pulldown", "lat pull-down", "Squat", "lat pull-down", "Lat Pulldown", "lat pull-down"), undone.sets.map { it.name })
        assertEquals(120, undone.exercises.getValue("Lat Pulldown").rest); assertEquals(from, undone.exercises["lat pull-down"])
        // A chain comes apart from the end
        val chain = listOf(MergeChoice(1, "a", "b", true, 0), MergeChoice(2, "b", "c", true, 0))
        assertEquals(listOf(false, true), chain.map { canUndo(it, chain) })
        assertTrue(canUndo(chain[0], chain.take(1)))
    }

    @Test fun `Gemini is asked about a name once`() {
        val sets = listOf(set("2026-12-16", 50.0, 8, "Zercher Thing"), set("2026-12-16", 50.0, 8, "zercher thing"), set("2026-12-16", 50.0, 8, "Pec Blaster back-off"), set("2026-12-16", 50.0, 8, "Lat Pulldown"), set("2026-12-16", 50.0, 8, "Mystery", done = false))
        val names = namesToAsk(sets, emptyMap())
        assertEquals(listOf("Zercher Thing", "Pec Blaster back-off"), names)
        val answers = readNames("""```json
            {"results": [{"n": 1, "name": "Zercher Squat", "lift": "SQUAT_HACK", "variant": "barbell", "movement": "SQUAT", "role": "SECONDARY"}, {"n": 9, "lift": "BENCH"}]}
            ```""", names)
        assertEquals(NameAnswer("Zercher Thing", "Zercher Squat", ExerciseMapping("zercher thing", "SQUAT_HACK", "barbell", BY_GEMINI, "SQUAT"), null), answers[0])
        // Not placed, so it's saved as such and still needs you
        assertEquals(UNSURE, answers[1].mapping.lift)
        val saved = answers.associate { it.mapping.name to it.mapping }
        assertNull(resolve("Pec Blaster back-off", saved)); assertEquals(Core.SQUAT_HACK, resolve("zercher thing", saved)!!.core)
        assertEquals(emptyList<String>(), namesToAsk(sets, saved))
        // A role only counts when the name says so
        assertEquals(SessionRole.SECONDARY, readNames("""{"results": [{"n": 1, "lift": "BENCH", "variant": "machine", "role": "SECONDARY"}]}""", listOf("Pec Blaster back-off"))[0].role)
        try { readNames("sorry", names); org.junit.Assert.fail() } catch (e: java.io.IOException) { }
    }

    @Test fun `DEXA scans stay apart from scale readings`() {
        val old = BodyScan(1, "2026-01-12", 180.0, null, 53.28, null)
        val new = BodyScan(2, "2026-12-20", 172.0, 124.8, 41.5, 5.7)
        val scale = listOf(BodyEntry("2026-01-10", 181.0, 18.5, SYNCED), BodyEntry("2026-01-20", 180.0, 18.3, SYNCED), BodyEntry("2026-12-20", 172.4, 16.0, SYNCED), BodyEntry("2026-12-22", 172.0, 15.9, SYNCED))
        assertEquals("−5.5 points body fat, +3.8 lbs fat-free mass, −11.8 lbs fat", scanChange(old, new))
        assertEquals("11 months ago", scanAge(old, tuesday)); assertEquals("2 days ago", scanAge(new, tuesday)); assertEquals("5 ft 10 in", heightText(70.0))
        assertEquals(11.2, scaleGap(old, scale)!!, .001)
        val days = timeline(scale, listOf(old, new))
        assertEquals(listOf("2026-01-10", "2026-01-12", "2026-01-20", "2026-12-20", "2026-12-22"), days.map { it.date })
        assertEquals(24.1, days[3].fat!!, .05); assertEquals(DEXA, days[3].source)
        // A scan's weight is calculated, so it never joins the scale's: a day with only a scan has none, and one with both keeps the scale's
        assertEquals(listOf(181.0, null, 180.0, 172.4, 172.0), days.map { it.weight })
        assertEquals(172.0, bodyweight(scale, listOf(old, new))!!, 0.0); assertEquals(172.0, bodyweight(emptyList(), listOf(new, old))!!, 0.0); assertNull(bodyweight(emptyList(), emptyList()))
        val t = targets.copy(fatOffset = 8.0)
        assertEquals(23.9, calibratedFat(days[4], t)!!, .001); assertEquals(24.1, calibratedFat(days[3], t)!!, .05)
        val text = aboutMe(Me(BodyProfile(1, 70.0, "Male", "2023-10-22", "Cut"), listOf(old, new)), t.copy(goalWeight = 165.0), BodyStats(days, t, tuesday), tuesday)
        for (line in listOf("height: 5 ft 10 in", "sex: male", "liftingExperience: 3 years 2 months", "currentPhase: cut", "goalWeight: 165 lbs",
            "dexaAnchor (GROUND TRUTH): total weight 172.0 lbs (calculated by the scanner, not weighed), lean soft tissue 124.8 lbs (72.6%), fat 41.5 lbs (24.1%), bone 5.7 lbs (3.3%), fat-free mass 130.5 lbs, on 2026-12-20 (2 days ago)",
            "previousDexa (GROUND TRUTH): total weight 180.0 lbs (calculated by the scanner, not weighed), lean soft tissue not given, fat 53.3 lbs (29.6%), bone not given, fat-free mass 126.7 lbs, on 2026-01-12 (11 months ago)",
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
        // 105 x 10 estimates higher, but a set of 3 to 6 reps speaks for the day when there is one
        assertEquals("110.0 lbs × 5 reps", pointDetail(sets, Metric.E1rm, 1, day))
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
        for (line in listOf("alertsShownInApp: Workout Overdue, Low Sleep", "timeNow: 2:00 pm",
            "averageStepsLast7FullDays: 5000 (goal 6500)", "recentActivities: Walk 34 min on 2026-12-20",
            "averageBedtime: 12:25 am, varies by about 26 min either side", "targetBedtime: 11:00 pm, average is 1h 25m later",
            "calorieAdherence: 4 of 6 logged days within 10% of goal, 1 over, 1 under",
            "protein: average 98 g of 128 g goal (30 g short), today so far 40 g", "carbs: average 180 g of 170 g goal (10 g over)", "fat: average 57 g of 57 g goal (0 g over)",
            "scaleWeight: 172.0 lbs on 2026-12-22, −7.0 lbs to goal", "weeklyTrend: ", "goalWeight: 165 lbs, goal body fat 15%", "scaleBodyFat (ESTIMATE): 29.6% on 2026-12-22 (scale reading 18.5% × 1.6, my own calibration)",
            "strengthTier (computed by the app, final): Novice, 2.3 on a 0 to 5 scale from Untrained to Elite, based on 1 of 6 lifts at 172.0 lbs bodyweight", "- Bench Press: Novice, e1RM 157.5 lbs from Flat Barbell Bench Press 135x5, 57.5 lbs of e1RM short of Intermediate",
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
        assertEquals("Done", proteinGauge(128, 128, 1420, 1700).value)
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

    @Test fun `an e1RM trend prefers 3 to 6 reps and never compares across rep ranges`() {
        val five = set("2026-11-10", 150.0, 5); val eleven = set("2026-11-10", 135.0, 11); val eight = set("2026-12-10", 145.0, 8); val twelve = set("2026-12-10", 135.0, 12)
        // 135 x 11 estimates higher than 150 x 5, and the five still speaks for the period
        assertTrue(eleven.e1rm > five.e1rm); assertEquals(five, trendSet(listOf(eleven, five)))
        assertEquals(eight, trendSet(listOf(eight, twelve))); assertNull(trendSet(emptyList()))
        assertEquals(listOf(RepRange.LOW, RepRange.LOW, RepRange.STRENGTH, RepRange.STRENGTH, RepRange.HIGH, RepRange.HIGH), listOf(1, 2, 3, 6, 7, 12).map { repRange(it) })
        assertEquals("175.0 lbs -> 180.8 lbs (up, both from 3-6 reps)", e1rmChange(five, set("2026-12-10", 155.0, 5)))
        assertEquals("180.1 lbs rough -> 182.8 lbs rough (up, both from 7+ reps)", e1rmChange(eleven, twelve))
        assertEquals("175.0 lbs from 5 reps -> 182.8 lbs rough from 12 reps (rep range changed from 3-6 reps to 7+ reps, so this isn't a gain or a loss)", e1rmChange(five, twelve))
        // The coach gets it in those words, and the PR line doesn't call it a record
        val both = listOf(five, twelve)
        assertTrue("Flat Barbell Bench Press 175.0 lbs from 5 reps -> 182.8 lbs rough from 12 reps (rep range changed" in weekSummary(Day(), targets, both, tuesday))
        assertEquals("No new e1RM PR in the last 7 days", strength(listOf(five, twelve.copy(date = "2026-12-20")), 170.0, tuesday).pr)
        // On the graph each day uses its 3 to 6 rep set, and the change is pointed out
        val days = listOf(set("2026-10-01", 145.0, 5), five, eleven, twelve)
        val points = series(days, Metric.E1rm); val ranges = pointRanges(days, points)
        assertEquals(175.0, points[1].value, .01); assertEquals("150.0 lbs × 5 reps", pointDetail(days, Metric.E1rm, 1, LocalDate.parse("2026-11-10")))
        assertEquals(listOf(RepRange.STRENGTH, RepRange.STRENGTH, RepRange.HIGH), ranges)
        assertEquals("Rep range changed on 2026-12-10, from 3-6 reps to 7+ reps. A jump there isn't a real change in strength. The trend line follows your 7+ reps days.", rangeChange(points, ranges) { "$it" })
        assertNull(rangeChange(points.take(2), ranges.take(2)) { "$it" })
    }
}
