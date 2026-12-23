package com.example.fitdash

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SetupTest {
    @get:Rule val folder = TemporaryFolder()

    /** Opens the store the way a start of the app does, and closes it again. */
    private fun session(file: File, use: suspend (SetupStore) -> Unit) = runBlocking {
        val job = Job()
        try { use(SetupStore(PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file })) } finally { job.cancelAndJoin() }
    }

    @Test fun `the guide shows once and remembers its step`() {
        val file = File(folder.root, "setup.preferences_pb")
        session(file) { s -> assertEquals(SetupState(null, 0), s.state.first()); s.begin(); assertEquals(SetupState(false, 0), s.state.first()); s.goTo(3) }
        session(file) { s -> assertEquals("closed halfway", SetupState(false, 3), s.state.first()); s.goTo(99); assertEquals(SETUP_STEPS - 1, s.state.first().step); s.finish() }
        session(file) { s -> assertEquals("done for good", SetupState(true, 0), s.state.first()); s.begin() }
        session(file) { s -> assertEquals("opened again from Settings", SetupState(false, 0), s.state.first()) }
    }

    private val me = SetupAnswers(30, "Male", 67.0, 165.0, 155.0, ActivityLevel.MODERATE, GoalPace.LOSE_ONE)

    @Test fun `targets follow Mifflin-St Jeor`() {
        // 10 x 74.84 kg + 6.25 x 170.18 cm - 5 x 30 + 5 = 1667, x 1.55 = 2584, - 500
        val t = startTargets(me)!!
        assertEquals(StartTargets(2080, 140, 234, 65, 2580, emptyList()), t); assertEquals(2080, t.protein * 4 + t.carbs * 4 + t.fat * 9, 4)
        assertEquals("only sex differs, by 166 at rest", 2580 - 260, startTargets(me.copy(sex = "Female"))!!.upkeep, 10)
        assertEquals(2580, startTargets(me.copy(pace = GoalPace.HOLD))!!.kcal); assertEquals(2710, startTargets(me.copy(pace = GoalPace.GAIN_QUARTER, goal = 175.0))!!.kcal)
    }
    private fun assertEquals(expected: Int, actual: Int, delta: Int) = assertTrue("$expected, not $actual", kotlin.math.abs(expected - actual) <= delta)
    private fun assertEquals(why: String, expected: Int, actual: Int, delta: Int) = assertTrue("$why: $expected, not $actual", kotlin.math.abs(expected - actual) <= delta)

    @Test fun `nothing is guessed until every answer is there`() {
        for (a in listOf(me.copy(age = null), me.copy(age = 7), me.copy(sex = null), me.copy(inches = null), me.copy(inches = 5.0), me.copy(pounds = null), me.copy(pounds = 16.0), me.copy(activity = null), me.copy(pace = null))) assertNull("$a", startTargets(a))
        assertNotNull("a goal weight is optional", startTargets(me.copy(goal = null)))
    }

    @Test fun `targets stay within safe limits`() {
        val small = startTargets(SetupAnswers(60, "Female", 62.0, 120.0, null, ActivityLevel.LOW, GoalPace.LOSE_ONE))!!
        assertEquals(1200, small.kcal); assertEquals(2, small.notes.size)
        assertTrue(startTargets(me.copy(age = 70, pounds = 150.0, goal = null, activity = ActivityLevel.LOW))!!.kcal >= 1500)
        val young = startTargets(me.copy(age = 16))!!
        assertEquals("no cutting under 18", young.upkeep, young.kcal); assertTrue(young.notes.single().contains("doctor"))
        val light = startTargets(me.copy(pounds = 115.0, goal = 105.0))!!
        assertEquals("already at the low end", light.upkeep, light.kcal)
        assertTrue(startTargets(me.copy(goal = 100.0))!!.notes.any { "healthy range" in it }); assertTrue(startTargets(me.copy(goal = 180.0))!!.notes.any { "different directions" in it })
        assertEquals(118.1, lowestHealthy(67.0), 0.1)
    }

    @Test fun `targets you typed yourself are left alone`() {
        assertTrue("a new user", guideOwns(listOf(null, null, "", null), null))
        assertTrue("still the guide's own", guideOwns(listOf("2080", "140", "234", "65"), "2080/140/234/65"))
        assertFalse("changed since", guideOwns(listOf("1900", "140", "234", "65"), "2080/140/234/65")); assertFalse("set before the guide existed", guideOwns(listOf("1700", null, null, null), null))
        assertEquals("2080/140/234/65", startTargets(me)!!.saved)
    }

    @Test fun `age keeps counting`() {
        assertEquals(30, ageFrom("1996", LocalDate.of(2026, 12, 23))); assertEquals(31, ageFrom("1996", LocalDate.of(2027, 1, 1)))
        for (x in listOf(null, "", "abc", "2025", "1800")) assertNull(x, ageFrom(x, LocalDate.of(2026, 12, 23)))
    }
}
