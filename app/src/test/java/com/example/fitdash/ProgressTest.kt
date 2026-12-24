package com.example.fitdash

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ProgressTest {
    private val today = LocalDate.parse("2026-12-23")
    private fun ago(vararg days: Pair<Int, Int>) = days.associate { (ago, x) -> today.minusDays(ago.toLong()) to x }

    @Test fun `a stretch is averaged over the days that have something`() {
        val s = stretch(ago(1 to 7000, 2 to 5000, 4 to 9000, 7 to 3000), today.minusDays(1), 7) { it >= 6500 }
        assertEquals(6000.0, s.now!!, 1e-6); assertEquals(2, s.hit); assertEquals(4, s.of)
        assertEquals("oldest first, with gaps", listOf(3000.0, null, null, 9000.0, null, 5000.0, 7000.0), s.bars)
        assertNull("nothing before it", s.before); assertNull(s.change)
    }

    @Test fun `today stays out while it's still going`() {
        val s = stretch(ago(0 to 400, 1 to 7000), today.minusDays(1), 7) { true }
        assertEquals(7000.0, s.now!!, 1e-6); assertEquals(1, s.of)
    }

    @Test fun `the time before only counts with enough days`() {
        val now = (1..7).map { it to 2000 }.toTypedArray()
        assertNull("three of seven", stretch(ago(*now, 8 to 1500, 9 to 1500, 10 to 1500), today.minusDays(1), 7) { true }.change)
        assertEquals("four of seven", 500.0, stretch(ago(*now, 8 to 1500, 9 to 1500, 10 to 1500, 14 to 1500), today.minusDays(1), 7) { true }.change!!, 1e-6)
    }

    @Test fun `nothing at all`() { val s = stretch(emptyMap(), today, 30) { true }; assertNull(s.now); assertEquals(0, s.of); assertEquals(30, s.bars.size) }

    private fun set(ago: Int, name: String, weight: Double, reps: Int, done: Boolean = true, id: Long = 0, position: Int = 0, at: Long? = null) = SetEntry(id = id, date = today.minusDays(ago.toLong()).toString(), exercise = name, category = "Chest", weight = weight, reps = reps, done = done, position = position, at = at)

    @Test fun `gains are new bests, biggest first`() {
        val sets = listOf(set(20, "Bench", 145.0, 5), set(2, "Bench", 155.0, 5), set(30, "Squat", 200.0, 5), set(1, "Squat", 230.0, 5), set(15, "Row", 135.0, 8), set(3, "Row", 130.0, 8), set(1, "Curl", 40.0, 10), set(200, "Deadlift", 400.0, 5), set(1, "Deadlift", 300.0, 5))
        assertEquals(listOf("Squat", "Bench"), liftGains(sets, today, 7).map { it.name })
        assertTrue("nothing to compare with is no gain", liftGains(listOf(set(1, "Curl", 40.0, 10)), today, 7).isEmpty())
        assertTrue("planned sets don't count", liftGains(listOf(set(20, "Bench", 145.0, 5), set(1, "Bench", 185.0, 5, done = false)), today, 7).isEmpty())
    }

    @Test fun `highs and lows in words`() {
        fun of(hit: Int, days: Int) = Stretch(1.0, null, hit, days, emptyList())
        assertEquals("Best: steps, 7 of 7 days. Most room: sleep, 2 of 7 days.", highsAndLows(listOf("calories" to of(4, 7), "steps" to of(7, 7), "sleep" to of(2, 7))))
        assertEquals("Every goal hit on every day with data.", highsAndLows(listOf("steps" to of(7, 7), "sleep" to of(5, 5)))); assertNull(highsAndLows(listOf("steps" to of(7, 7), "sleep" to of(1, 2))))
    }

    @Test fun `your own diary comes before other apps`() {
        val food = foodByDay(listOf(DayFood("2026-12-22", 1999.6, 150.2, 200.0, 60.0, 5), DayFood("2026-12-21", 0.0, 0.0, 0.0, 0.0, 0)), Month(food = mapOf(today.minusDays(1) to (900 to 40), today.minusDays(2) to (1700 to 120))))
        assertEquals(mapOf(today.minusDays(1) to (2000 to 150), today.minusDays(2) to (1700 to 120)), food)
    }

    @Test fun `workouts go on where you were`() {
        assertNull(nextExercise(emptyList()))
        val plan = listOf(set(0, "Bench", 145.0, 5, id = 1, position = 1, at = 50), set(0, "Bench", 145.0, 5, done = false, id = 2, position = 1), set(0, "Row", 130.0, 8, done = false, id = 3, position = 2))
        assertEquals("still sets left there", "Bench", nextExercise(plan))
        assertEquals("on to the next one", "Row", nextExercise(plan.map { if (it.id == 2L) it.copy(done = true, at = 60) else it }))
        assertEquals("all done, so the last one", "Row", nextExercise(plan.map { it.copy(done = true, at = 50 + it.id) })); assertEquals("nothing started yet", "Bench", nextExercise(plan.map { it.copy(done = false, at = null) }))
    }

    @Test fun `the lens follows the finger along the bar and picks the nearest tab`() {
        assertEquals("the middle of the first of five", 0f, lensSpot(50f, 500f, 5), 0.001f); assertEquals(2f, lensSpot(250f, 500f, 5), 0.001f); assertEquals(1.5f, lensSpot(200f, 500f, 5), 0.001f)
        assertEquals("never past an end", 0f, lensSpot(-80f, 500f, 5), 0f); assertEquals(4f, lensSpot(900f, 500f, 5), 0f); assertEquals("not laid out yet", 0f, lensSpot(10f, 0f, 5), 0f)
        assertEquals("still at rest", 0f, lensStretch(0f), 0f); assertTrue(lensStretch(4f) > lensStretch(2f)); assertEquals("the same to the left", lensStretch(4f), lensStretch(-4f), 0f); assertEquals("only so far", 0.16f, lensStretch(500f), 0f); assertEquals(0f, lensStretch(Float.NaN), 0f)
    }
}
