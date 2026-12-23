package com.example.fitdash

import org.junit.Assert.*
import org.junit.Test

class StepPaceTest {
    private fun at(hour: Int, minute: Int = 0) = hour * 60 + minute
    private fun pace(steps: Int, now: Int, goal: Int = 6500, window: ActiveWindow = ActiveWindow(), strict: Boolean = false) = StepPaceEvaluator.evaluate(steps, goal, now, window, strict)
    private val targets = Targets(170.0, 4, 6500, 480, 1700, 128, 170, 57, 5.0, 90)
    private fun day(steps: Int) = Day(steps = steps, stepDays = listOf(7000, steps))

    @Test fun `mornings and middays are quiet, however few steps there are`() {
        for (now in listOf(0, at(5), at(7), at(9, 30), at(12, 17), at(14), at(15, 14))) { assertEquals("$now", StepPace.EARLY_DAY, pace(0, now)); assertEquals("$now", StepPace.EARLY_DAY, pace(588, now)); assertNull(stepsFlag(day(588), targets, now)) }
        // 55% of 7:00 to 22:00 has passed at 3:15 pm
        assertEquals(StepPace.BEHIND_PACE, pace(588, at(15, 15)))
    }

    @Test fun `expected steps follow the active day`() {
        assertEquals(0, StepPaceEvaluator.expectedSteps(6500, at(6))); assertEquals(3250, StepPaceEvaluator.expectedSteps(6500, at(14, 30))); assertEquals(6500, StepPaceEvaluator.expectedSteps(6500, at(22))); assertEquals(6500, StepPaceEvaluator.expectedSteps(6500, at(23, 59)))
        assertEquals(0, StepPaceEvaluator.expectedSteps(-5, at(20)))
    }

    @Test fun `afternoons warn only when well short`() {
        // At 4 pm it's 60% through, so 3,900 are expected, and under 65% of that is behind
        assertEquals(StepPace.BEHIND_PACE, pace(2534, at(16))); assertEquals(StepPace.ON_TRACK, pace(2536, at(16))); assertEquals(StepPace.ON_TRACK, pace(2925, at(16)))
        assertEquals(Flag("Behind Pace", 1), stepsFlag(day(1200), targets, at(16)))
    }

    @Test fun `evenings ask for more, because there's less time left`() {
        // At 7:30 pm it's 83% through and 5,417 are expected. 70% of that was fine earlier, and isn't now.
        assertEquals(StepPace.BEHIND_PACE, pace(3800, at(19, 30))); assertEquals(StepPace.ON_TRACK, pace(4070, at(19, 30)))
        assertEquals("70% at 5 pm", StepPace.ON_TRACK, pace((6500 * 10 / 15.0 * 0.7).toInt(), at(17)))
    }

    @Test fun `reaching the goal clears it at any hour`() {
        for (now in listOf(at(8), at(16), at(20), at(21, 30), at(23, 50))) { assertEquals(StepPace.GOAL_MET, pace(6500, now)); assertEquals(StepPace.GOAL_MET, pace(9000, now, strict = true)); assertNull(stepsFlag(day(6500), targets, now)) }
        assertEquals("no goal", StepPace.GOAL_MET, pace(0, at(20), goal = 0))
    }

    @Test fun `the end of the day is calm unless you want it strict`() {
        // 92% has passed at 8:48 pm
        assertEquals(StepPace.BEHIND_PACE, pace(1000, at(20, 47))); assertEquals(StepPace.LATE_WINDOW, pace(1000, at(20, 48))); assertEquals(StepPace.LATE_WINDOW, pace(1000, at(23, 59)))
        assertEquals("close enough isn't worth a word", StepPace.ON_TRACK, pace(5000, at(21, 30))); assertEquals(StepPace.BEHIND_PACE, pace(1000, at(21, 30), strict = true))
        stepsFlag(day(1000), targets, at(21, 30))!!.let { assertEquals("Day Almost Over", it.label); assertTrue("no ! for this one", it.calm) }
        assertEquals("a heads-up even then, not an alarm", Flag("Behind Pace", 1), stepsFlag(day(1000), targets.copy(smartPace = false), at(21, 30)))
        // Widgets have no room for a calm note, so they show the card as usual
        assertNull(widgetStats(emptyList(), day(1000), targets, java.time.LocalDate.of(2026, 12, 23), at(21, 30))[1].flag)
    }

    @Test fun `your own hours move everything along`() {
        val nights = ActiveWindow(at(12), at(24) - 1)
        assertEquals(StepPace.EARLY_DAY, pace(0, at(17), window = nights)); assertEquals(StepPace.BEHIND_PACE, pace(0, at(19), window = nights))
        // Past midnight, the day's steps end at midnight. A window that makes no sense still can't break anything.
        assertEquals(1.0, ActiveWindow(at(10), at(2)).progress(1440), 0.0); assertEquals(0.5, ActiveWindow(at(10), at(2)).progress(at(17)), 1e-9)
        assertEquals(0.0, ActiveWindow(at(10), at(2)).progress(at(1)), 0.0); assertEquals(1.0, ActiveWindow(at(9), at(9, 10)).progress(at(10)), 0.0)
    }

    @Test fun `only red flags get the exclamation mark`() {
        for (red in listOf(Flag("Workout Overdue", 2), Flag("Low Sleep", 2), Flag("High Sleep Debt", 2), Flag("Over Target", 2))) assertEquals(red.label, Mark.ALARM, red.mark)
        for (due in listOf(Flag("Behind Pace", 1), Flag("Workout Due", 1), Flag("Off Pace", 1), Flag("Low Protein", 1))) assertEquals(due.label, Mark.CLOCK, due.mark)
        for (way in listOf(Flag("Off Trend", 1), Flag("Sleep Debt", 1), Flag("Over Target", 1))) assertEquals(way.label, Mark.TREND, way.mark)
        assertNull(Flag("Day Almost Over", 0, calm = true).mark)
    }

    @Test fun `no steps on record is no reason to warn`() { assertNull(stepsFlag(Day(), targets, at(20))) }
}
