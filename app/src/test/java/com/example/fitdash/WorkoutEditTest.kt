package com.example.fitdash

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** Moving, replacing, removing and finishing the exercises of a day. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkoutEditTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private val today = LocalDate.now().toString()
    @get:Rule(order = 0) val stage = object : TestWatcher() {
        override fun starting(description: Description) { ApplicationProvider.getApplicationContext<Application>().let { shadowOf(it.packageManager).addActivityIfNotPresent(ComponentName(it.packageName, ComponentActivity::class.java.name)) } }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun set(exercise: String, position: Int, done: Boolean = true, superset: Int = 0, date: String = today, weight: Double = 100.0, reps: Int = 5, category: String = "Legs") =
        SetEntry(date = date, exercise = exercise, category = category, weight = weight, reps = reps, position = position, superset = superset, done = done)
    private fun order(day: List<SetEntry>) = sessions(day).map { it.name }

    // Completion

    @Test fun `an exercise is complete once it has sets and all of them are ticked off`() {
        assertFalse("no sets", exerciseDone(emptyList()))
        assertFalse("nothing done", exerciseDone(listOf(set("Squat", 1, done = false))))
        assertFalse("partly done", exerciseDone(listOf(set("Squat", 1), set("Squat", 1), set("Squat", 1, done = false))))
        assertTrue("all done", exerciseDone(listOf(set("Squat", 1), set("Squat", 1))))
    }

    @Test fun `a workout is complete once every exercise in it is`() {
        val squat = listOf(set("Squat", 1), set("Squat", 1))
        assertEquals(WorkoutProgress(0, 0), workoutProgress(sessions(emptyList())))
        assertFalse("an empty day is nothing to have finished", workoutProgress(sessions(emptyList())).complete)
        val started = workoutProgress(sessions(squat + set("Bench", 2) + set("Bench", 2, done = false) + set("Row", 3, done = false)))
        assertEquals(WorkoutProgress(1, 3), started); assertFalse(started.complete)
        val finished = workoutProgress(sessions(squat + set("Bench", 2) + set("Row", 3)))
        assertEquals(WorkoutProgress(3, 3), finished); assertTrue(finished.complete)
    }

    // Order

    @Test fun `a new order is still there after the app was closed`() {
        val names = listOf("Squat", "Bench", "Row", "Curl")
        openDatabase(app, "order.db").run {
            runBlocking {
                sets().insert(names.flatMapIndexed { i, n -> listOf(set(n, i + 1), set(n, i + 1)) } + names.mapIndexed { i, n -> set(n, i + 1, date = "2026-01-05") })
                sets().arrangeDay(today, listOf(Slot("Curl", 0), Slot("Squat", 1), Slot("Bench", 1), Slot("Row", 0)))
            }
            close()
        }
        openDatabase(app, "order.db").run {
            val day = runBlocking { sets().day(today) }
            assertEquals(listOf("Curl", "Squat", "Bench", "Row"), order(day))
            assertEquals("every set of an exercise moves along", listOf(1, 1, 2, 2, 3, 3, 4, 4), day.map { it.position })
            assertEquals("supersets are kept", setOf("Squat", "Bench"), day.filter { it.superset == 1 }.map { it.exercise }.toSet())
            assertEquals("other days stay as they were", names, order(runBlocking { sets().day("2026-01-05") }))
            close()
        }
    }

    @Test fun `removing exercises closes the gaps and dissolves a superset of one`() {
        openDatabase(app, "remove.db").run {
            runBlocking {
                sets().insert(listOf(set("Squat", 1), set("Bench", 2, superset = 1), set("Row", 3, superset = 1), set("Curl", 4)))
                sets().removeExercises(today, setOf("Squat", "Bench"))
                assertEquals(listOf(Triple("Row", 1, 0), Triple("Curl", 2, 0)), sets().day(today).map { Triple(it.exercise, it.position, it.superset) })
            }
            close()
        }
    }

    @Test fun `a dragged row takes the place of the farthest one it has passed the middle of`() {
        val rows = List(5) { RowSpot("$it", it, it * 50, 50) }
        assertNull("still over its own place", dropTarget(rows[2], 100f, rows))
        assertNull("not past the middle", dropTarget(rows[2], 124f, rows))
        assertEquals("3", dropTarget(rows[2], 126f, rows)?.key)
        assertEquals("a fast pull passes several at once", "4", dropTarget(rows[2], 180f, rows)?.key)
        assertEquals("1", dropTarget(rows[2], 74f, rows)?.key)
        assertEquals("0", dropTarget(rows[2], -40f, rows)?.key)
        assertEquals(listOf(0, 1, 3, 4, 2), List(5) { it }.moved(2, 4)); assertEquals(listOf(4, 0, 1, 2, 3), List(5) { it }.moved(4, 0)); assertEquals(listOf(0, 1), listOf(0, 1).moved(1, 2))
    }

    @Test fun `a swap with a taller row doesn't swap straight back`() {
        for (tall in listOf(20, 50, 160, 400)) for (top in 1..500) {
            val held = RowSpot("held", 0, 0, 50)
            if (dropTarget(held, top.toFloat(), listOf(held, RowSpot("tall", 1, 50, tall))) == null) continue
            val after = RowSpot("held", 1, tall, 50)
            assertNull("height $tall, pulled $top", dropTarget(after, top.toFloat(), listOf(RowSpot("tall", 0, 0, tall), after)))
        }
    }

    @Test fun `the list scrolls near its edges, faster the closer it gets`() {
        fun speed(top: Float) = edgeSpeed(top, top + 50, 0f, 1000f, 100f, 800f)
        assertEquals(0f, speed(400f), 0f); assertEquals(0f, speed(100f), 0f); assertEquals(0f, speed(850f), 0f)
        assertTrue(speed(60f) < 0); assertTrue("faster up close to the edge", speed(20f) < speed(60f))
        assertEquals("never faster than that", -800f, speed(-300f), 0f)
        assertTrue(speed(890f) > 0); assertTrue(speed(930f) > speed(890f)); assertEquals(800f, speed(1200f), 0f)
    }

    // The session

    private fun done(name: String, category: String, vararg reps: Int, weight: Double = 115.0, date: String = "2026-01-05") = reps.map { SetEntry(date = date, exercise = name, category = category, weight = weight, reps = it, done = true) }

    @Test fun `the line under an exercise says what was last and what's next`() {
        assertEquals(StepUp("115 × 10, 9, 10", "115 × 10–12"), stepUp(done("Lat Pulldown", "Back", 10, 9, 10), 8, 12, 5.0))
        assertEquals("at the top of the range the weight goes up", StepUp("115 × 12, 12", "120 × 8–12"), stepUp(done("Lat Pulldown", "Back", 12, 12), 8, 12, 5.0))
        assertEquals("one short of it, there's a single number", "115 × 12", stepUp(done("Lat Pulldown", "Back", 12, 11), 8, 12, 5.0)!!.target)
        assertEquals("135 × 5, 115 × 8, 8", setsText(done("Bench", "Chest", 5, weight = 135.0) + done("Bench", "Chest", 8, 8))); assertEquals("without weight, only the reps", "12, 10", setsText(done("Pull Up", "Back", 12, 10, weight = 0.0)))
        assertNull(stepUp(emptyList(), 8, 12, 5.0)); assertNull("warm-ups aren't a last time", stepUp(done("Row", "Back", 10).map { it.copy(warmup = true) }, 8, 12, 5.0))
    }

    private val book = Book(listOf(Routine(1, "Upper Lower")), listOf(RoutineDay(1, 1, "Upper", 1), RoutineDay(2, 1, "Lower", 2), RoutineDay(3, 1, "Arms", 3), RoutineDay(4, 1, "Empty", 4)),
        listOf(RoutineExercise(1, 1, "Flat Barbell Bench Press", "Chest", 1, sets = "100x8;100x8"), RoutineExercise(2, 1, "Barbell Row", "Back", 2), RoutineExercise(3, 2, "Barbell Squat", "Legs", 1), RoutineExercise(4, 2, "Leg Curl", "Legs", 2, superset = 1), RoutineExercise(5, 2, "Leg Extension", "Legs", 3, superset = 1), RoutineExercise(6, 3, "Barbell Curl", "Biceps", 1)))

    @Test fun `a workout is named after the routine's day it comes from, or its muscles`() {
        assertEquals("Upper", book.dayOf(listOf("barbell row", "Flat Barbell Bench Press"))?.name); assertEquals("two of three is still the same day", "Lower", book.dayOf(listOf("Barbell Squat", "Leg Curl"))?.name)
        assertNull("half isn't", book.dayOf(listOf("Flat Barbell Bench Press"))); assertNull(book.dayOf(emptyList()))
        assertEquals("Chest and Triceps", groupName(done("Bench", "Chest", 8, 8, 8) + done("Pushdown", "Triceps", 10, 10))); assertEquals("Legs", groupName(done("Squat", "Legs", 5))); assertEquals("Workout", groupName(emptyList()))
        assertEquals("Back, Chest and More", groupName(done("Row", "Back", 8, 8, 8) + done("Bench", "Chest", 8, 8) + done("Curl", "Biceps", 8)))
    }

    @Test fun `the day that's been waiting the longest comes next`() {
        assertEquals("nothing done yet: in the routine's order, without the empty day", listOf("Upper", "Lower", "Arms"), book.upNext(emptyList()).map { it.name })
        val past = done("Flat Barbell Bench Press", "Chest", 8, date = "2026-01-05") + done("Barbell Row", "Back", 8, date = "2026-01-05") + listOf("Barbell Squat", "Leg Curl", "Leg Extension").flatMap { done(it, "Legs", 8, date = "2026-01-03") }
        assertEquals(listOf("Arms", "Lower", "Upper"), book.upNext(past).map { it.name }); assertTrue(Book(emptyList(), emptyList(), emptyList()).upNext(past).isEmpty())
    }

    @Test fun `a routine's day knows its muscles, sets and about how long it takes`() {
        val upper = dayShape(book.plansOf(book.days[0]), done("Barbell Row", "Back", 8, 8, 8, 8)) { 90 }
        assertEquals("two that are set and four from last time", 6, upper.sets); assertEquals("2 exercises, 6 sets", upper.text); assertEquals(2.0, upper.muscles.getValue(Muscle.CHEST), 0.0); assertTrue(Muscle.QUADS !in upper.muscles)
        // 2 × 90 to get going, and 6 sets of 40 seconds with 90 seconds of rest
        assertEquals(20, upper.minutes)
        val lower = book.plansOf(book.days[1]); assertTrue("a superset saves its rests", dayShape(lower, emptyList()) { 90 }.minutes < dayShape(lower.map { it.copy(superset = 0) }, emptyList()) { 90 }.minutes)
        assertEquals(DayShape(emptyMap(), 0, 0, 0), dayShape(emptyList(), emptyList()) { 90 }); assertEquals("half a set for a muscle that helps", 1.0, dayMuscles(done("Flat Barbell Bench Press", "Chest", 8, 8)).getValue(Muscle.TRICEPS), 0.0)
    }

    // Replace

    @Test fun `replacing an exercise keeps its place, superset and sets`() {
        openDatabase(app, "replace.db").run {
            runBlocking {
                val dao = sets()
                dao.insert(listOf(set("Bench", 1), set("Squat", 2, superset = 1, weight = 225.0), set("Squat", 2, superset = 1, weight = 235.0), set("Squat", 2, done = false, superset = 1, weight = 235.0), set("Row", 3, superset = 1),
                    set("Squat", 1, date = "2026-01-05")))
                val before = dao.day(today).filter { it.exercise == "Squat" }
                assertTrue(dao.replaceExercise(today, "Squat", "Leg Press", "Legs", true, emptyList()))
                val day = dao.day(today)
                assertEquals(listOf("Bench", "Leg Press", "Row"), order(day))
                assertEquals("the same sets under another name", before.map { it.copy(exercise = "Leg Press") }, day.filter { it.exercise == "Leg Press" })
                assertEquals("nothing was added", 5, day.size)
                assertEquals("other days keep the old one", listOf("Squat"), order(dao.day("2026-01-05")))
            }
            close()
        }
    }

    @Test fun `starting over keeps the number of sets and takes the weights of last time`() {
        val day = listOf(set("Bench", 1), set("Squat", 2, weight = 225.0).copy(id = 1, notes = "deep", at = 9L, rawName = "Squats"), set("Squat", 2, weight = 235.0, reps = 3).copy(id = 2), set("Squat", 2, weight = 245.0, reps = 2).copy(id = 3))
        val last = listOf(set("Leg Press", 1, weight = 400.0, reps = 12), set("Leg Press", 1, weight = 450.0, reps = 10))
        val fresh = replaced(day, "Squat", "Leg Press", "Legs", keep = false, last)!!
        assertEquals(listOf(400.0 to 12, 450.0 to 10, 450.0 to 10), fresh.map { it.weight to it.reps })
        assertTrue(fresh.all { !it.done && it.at == null && it.notes == "" && it.rawName == null && it.position == 2 })
        assertEquals("without a last time only the reps are kept", listOf(0.0 to 5, 0.0 to 3, 0.0 to 2), replaced(day, "Squat", "Hack Squat", "Legs", keep = false)!!.map { it.weight to it.reps })
    }

    @Test fun `an exercise that's already there isn't added twice`() {
        openDatabase(app, "twice.db").run {
            runBlocking {
                val dao = sets()
                dao.insert(listOf(set("Squat", 1), set("Row", 2)))
                assertFalse(dao.replaceExercise(today, "Squat", "row", "Back", true, emptyList()))
                assertEquals(listOf("Squat", "Row"), order(dao.day(today)))
            }
            close()
        }
    }

    @Test fun `only a role you chose stays with the place`() {
        val yours = set("Squat", 1).copy(sessionRole = SessionRole.SECONDARY, roleFrom = RoleFrom.YOU)
        assertEquals(RoleFrom.YOU, replaced(listOf(yours), "Squat", "Leg Press", "Legs", true)!!.single().roleFrom)
        assertEquals(RoleFrom.AUTO, replaced(listOf(yours.copy(roleFrom = RoleFrom.IMPORT)), "Squat", "Leg Press", "Legs", true)!!.single().roleFrom)
    }

    // On screen

    @Test fun `tapping Workouts again opens the exercises, in every template`() {
        val db = database(app)
        val store = lookStore(app)
        runBlocking(Dispatchers.IO) { db.clearAllTables(); store.setTemplate(AppTemplate.WARM_PAPER) }
        compose.setContent { AppTheme { LogFixture(db.sets()) } }
        for (t in listOf(AppTemplate.WARM_PAPER, AppTemplate.SWISS, AppTemplate.LIQUID_GLASS, AppTemplate.MATERIAL_YOU, AppTemplate.GTA6)) {
            runBlocking { store.setTemplate(t) }
            compose.waitUntil(10_000) { Look.now.template == t }
            compose.onNodeWithText("Nothing logged yet").assertExists()
            compose.runOnIdle { Again.taps++ }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Search exercises").assertExists()
            compose.onNodeWithContentDescription("Back").performClick()
        }
    }

    @Test fun `a long press selects, and the last exercise can be dragged to the top of a long list`() {
        val names = List(24) { "Lift ${'A' + it}" }
        val db = database(app)
        runBlocking(Dispatchers.IO) { db.clearAllTables(); db.sets().insert(names.mapIndexed { i, n -> set(n, i + 1, done = i > 0) }) }
        fun saved() = order(runBlocking { db.sets().day(today) })
        compose.setContent { AppTheme { LogFixture(db.sets()) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Lift A").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("23 / 24 exercises done").assertExists()
        compose.onNodeWithContentDescription("Drag to move Lift A").assertDoesNotExist()

        compose.onNodeWithText("Lift A").performTouchInput { longClick() }
        compose.onNodeWithText("1 selected").assertExists()
        compose.onNodeWithText("23 / 24 exercises done").assertDoesNotExist()
        compose.onNodeWithText("Lift B").performClick(); compose.onNodeWithText("2 selected").assertExists()
        compose.onNodeWithContentDescription("Selection options").performClick(); compose.onNodeWithText("Replace Exercise").assertDoesNotExist()
        compose.onNodeWithText("Select All").performClick(); compose.onNodeWithText("24 selected").assertExists()

        // From the very bottom to the very top in one go, far more than fits on the screen
        compose.onNode(hasScrollToKeyAction()).performScrollToKey("Lift X")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Drag to move Lift X").performTouchInput { down(center) }
        compose.mainClock.autoAdvance = false
        fun rows() = compose.onAllNodes(hasContentDescription("Drag to move", substring = true)).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.joinToString("") { it.config[SemanticsProperties.ContentDescription].single().takeLast(1) }
        val seen = mutableListOf(rows())
        repeat(20) { compose.onNodeWithContentDescription("Drag to move Lift X").performTouchInput { moveBy(Offset(0f, -70f)) }; compose.mainClock.advanceTimeBy(32); seen += rows() }
        repeat(60) { compose.mainClock.advanceTimeBy(100); seen += rows() }
        assertTrue("the list scrolls until the row is at the top: ${seen.distinct()}", rows().startsWith("XABC"))
        compose.onNodeWithContentDescription("Drag to move Lift X").performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        val wanted = listOf("Lift X") + names.dropLast(1)
        compose.waitUntil(10_000) { saved() == wanted }
        compose.onNodeWithText("Lift X").assertExists(); compose.onNodeWithText("Lift A").assertExists()

        compose.onNodeWithContentDescription("Done selecting").performClick()
        compose.onNodeWithContentDescription("Drag to move Lift X").assertDoesNotExist()
        assertEquals(wanted, saved())
    }
}

/** The log as the app shows it, following the database. */
@androidx.compose.runtime.Composable
private fun LogFixture(dao: SetDao) {
    val flow = androidx.compose.runtime.remember { dao.all() }
    val sets by flow.collectAsState(emptyList())
    LogScreen(dao, sets, Targets(170.0, 4, 6500, 480, 1700, 160, 127, 60, 5.0, 90), Movements(), testWorld(androidx.compose.ui.platform.LocalContext.current)) {}
}
