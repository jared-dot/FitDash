package com.example.fitdash

import org.junit.Assert.*
import org.junit.Test

class GoalBarTest {
    @Test fun `what's left turns into what's over at the goal`() {
        fun both(eaten: Int, goal: Int) = GoalProgress(eaten, goal).let { it.left to it.over }
        assertEquals(500 to 0, both(1200, 1700)); assertEquals(0 to 0, both(1700, 1700)); assertEquals(0 to 230, both(1930, 1700)); assertEquals(1700 to 0, both(0, 1700))
        assertFalse(GoalProgress(1700, 1700).isOver); assertTrue(GoalProgress(1701, 1700).isOver)
        assertNull(GoalProgress(140, 140).overText("g")); assertEquals("+22 g over", GoalProgress(162, 140).overText("g")); assertEquals("+1,200 kcal over", GoalProgress(2900, 1700).overText("kcal"))
    }

    @Test fun `it agrees with the rounded numbers on screen`() {
        assertFalse("140.4 shows as 140 of 140", GoalProgress(140.4, 140).isOver); assertEquals(1, GoalProgress(140.5, 140).over); assertEquals(1, GoalProgress(139.4, 140).left)
    }

    @Test fun `nothing below zero, and no goal is never over`() {
        GoalProgress(-50, 140).let { assertEquals(140, it.left); assertEquals(0, it.over); assertEquals(0f, it.ratio, 0f); assertEquals(0f, it.overShare, 0f) }
        for (goal in listOf(0, -10)) GoalProgress(300, goal).let { assertEquals(0, it.left); assertEquals(0, it.over); assertFalse(it.isOver); assertEquals(0f, it.ratio, 0f); assertEquals(0f, it.overRatio, 0f); assertEquals(0f, it.overShare, 0f) }
    }

    @Test fun `the bar fills up to the goal and the rest is striped`() {
        assertEquals(0.5f, GoalProgress(70, 140).ratio, 1e-6f); assertEquals(1f, GoalProgress(140, 140).ratio, 0f); assertEquals("never past the end", 1f, GoalProgress(400, 140).ratio, 0f)
        assertEquals(0f, GoalProgress(139, 140).overShare, 0f)
        assertEquals(0.25f, GoalProgress(125, 100).overRatio, 1e-6f); assertEquals("a fifth of everything eaten", 0.2f, GoalProgress(125, 100).overShare, 1e-6f)
        assertEquals("a little over can still be seen", LEAST_OVER, GoalProgress(101, 100).overShare, 0f)
        assertEquals("a lot over leaves room for the goal", MOST_OVER, GoalProgress(900, 100).overShare, 0f); assertEquals(8f, GoalProgress(900, 100).overRatio, 1e-6f)
        val shares = (100..300 step 5).map { GoalProgress(it, 100).overShare }
        assertEquals("more over is never drawn smaller", shares.sorted(), shares)
    }

    @Test fun `calories turn from orange to red a tenth over`() {
        assertEquals(Orange, overColor(GoalProgress(1870, 1700))); assertEquals(Red, overColor(GoalProgress(1871, 1700)))
    }

    @Test fun `the protein window says how far over`() {
        assertEquals("+22 g over", proteinGauge(162, 140, 1500, 1700).value); assertEquals("Done", proteinGauge(140, 140, 1500, 1700).value); assertEquals("40 g to go", proteinGauge(100, 140, 1200, 1700).value)
    }
}
