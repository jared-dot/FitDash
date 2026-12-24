package com.example.fitdash

import org.junit.Assert.*
import org.junit.Test

class MacroTest {
    @Test fun `the button goes round three modes`() {
        assertEquals(listOf(MacroMode.LEFT, MacroMode.SHARE, MacroMode.GOAL), generateSequence(MacroMode.GOAL.next()) { it.next() }.take(3).toList())
        assertEquals(listOf("Consumed / Goal", "Remaining", "Percent Share"), MacroMode.entries.map { it.label })
    }

    @Test fun `consumed and goal`() {
        assertEquals("185 g / 162", macroText(MacroMode.GOAL, GoalProgress(185.2, 162))); assertEquals("127 g / 153", macroText(MacroMode.GOAL, GoalProgress(127, 153))); assertEquals("0 g / 60", macroText(MacroMode.GOAL, GoalProgress(0, 60)))
        assertEquals("without a goal, only what was eaten", "77 g", macroText(MacroMode.GOAL, GoalProgress(77, 0)))
    }

    @Test fun `remaining turns into over once the goal is passed`() {
        assertEquals("26 g left", macroText(MacroMode.LEFT, GoalProgress(127, 153))); assertEquals("23 g over", macroText(MacroMode.LEFT, GoalProgress(185, 162)))
        assertEquals("right on it", "0 g left", macroText(MacroMode.LEFT, GoalProgress(60, 60))); assertEquals("rounded the way it's shown", "0 g left", macroText(MacroMode.LEFT, GoalProgress(60.4, 60))); assertEquals("77 g", macroText(MacroMode.LEFT, GoalProgress(77, 0)))
    }

    @Test fun `shares are by calories, not by grams`() {
        // 508, 693 and 740 kcal of 1,941
        assertEquals(MacroShare(26, 36, 38), macroShare(127.0, 77.0, 185.0))
        assertEquals("9 kcal a gram for fat", MacroShare(0, 69, 31), macroShare(0.0, 10.0, 10.0)); assertEquals(MacroShare(100, 0, 0), macroShare(5.0, 0.0, 0.0))
    }

    @Test fun `shares always add up to 100`() {
        for (c in 0..40 step 3) for (f in 0..30 step 7) for (p in 0..50 step 11) macroShare(c.toDouble(), f.toDouble(), p.toDouble())?.let { assertEquals("$c $f $p", 100, it.carbs + it.fat + it.protein) } ?: assertEquals("only nothing has no shares", 0, c + f + p)
        assertEquals("three equal parts", 100, macroShare(9.0, 4.0, 9.0)!!.let { it.carbs + it.fat + it.protein })
    }

    @Test fun `nothing logged has no shares`() { assertNull(macroShare(0.0, 0.0, 0.0)); assertNull(macroShare(-1.0, 0.0, 0.0)); assertNull(macroShare(Double.NaN, 0.0, 0.0)) }
}
