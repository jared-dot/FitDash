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

    @Test fun `tagged FitNotes names still get a strength rank`() {
        assertEquals("Incline Barbell Bench Press", plainName("🟥 Incline Barbell Bench Press (Primary)"))
        assertEquals("Cable Low Row - Narrow Grip", plainName("🟩 Cable Low Row - Narrow Grip (Light)"))
        val ranked = strength(listOf(set("2026-12-16", 135.0, 5, "🟩 Flat Barbell Bench Press (Light)")), 170.0, tuesday)
        assertEquals("Novice", ranked.rank)
        assertEquals(2, ranked.level)
        val gain = strength(listOf(set("2026-12-09", 100.0, 5, "🟥 Lat Pulldown (Primary)"), set("2026-12-16", 105.0, 5, "🟥 Lat Pulldown (Primary)")), 170.0, tuesday)
        assertEquals("+5.8 lbs e1RM on Lat Pulldown in the last 7 days", gain.pr)
        val none = strength(listOf(set("2026-12-16", 200.0, 8, "Hack Squat"), set("2026-12-16", 150.0, 8, "Romanian Deadlift - Smith Machine")), 170.0, tuesday)
        assertFalse(none.ranked)
        assertEquals(0f, none.progress)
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

    @Test fun `rep maxes mark the ones covered by more reps`() {
        val records = repMaxes(listOf(set("2026-12-01", 100.0, 5), set("2026-12-02", 120.0, 3)))
        assertEquals(listOf(120.0, 120.0, 120.0, 100.0, 100.0), records.map { it.weight })
        assertEquals(listOf(false, false, true, false, true), records.map { it.own })
    }

    @Test fun `body fat multiplier skips DEXA scans`() {
        assertEquals(29.6, calibratedFat(BodyEntry("2026-12-22", 172.0, 18.5, MANUAL), 1.6)!!, 0.001)
        assertEquals(24.0, calibratedFat(BodyEntry("2026-12-22", 172.0, 24.0, DEXA), 1.6)!!, 0.001)
        assertEquals(18.5, calibratedFat(BodyEntry("2026-12-22", 172.0, 18.5, SYNCED), 1.0)!!, 0.001)
        assertEquals(0.5f, goalProgress(180.0, 175.0, 170.0), 0.001f)
        assertEquals(0.5f, goalProgress(160.0, 165.0, 170.0), 0.001f)
        assertEquals(0f, goalProgress(180.0, 185.0, 170.0), 0.001f)
        assertEquals(1f, goalProgress(180.0, 170.0, 170.0), 0.001f)
    }

    @Test fun `typed-in weigh-ins beat synced ones`() {
        val saved = listOf(BodyEntry("2026-12-20", 172.0, null, MANUAL), BodyEntry("2026-12-21", 171.0, 18.0, SYNCED))
        val synced = listOf(BodyEntry("2026-12-20", 173.0, 18.0, SYNCED), BodyEntry("2026-12-21", 171.0, 18.0, SYNCED), BodyEntry("2026-12-22", 170.5, 17.9, SYNCED))
        assertEquals(listOf("2026-12-22"), bodyUpdates(synced, saved).map { it.date })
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
