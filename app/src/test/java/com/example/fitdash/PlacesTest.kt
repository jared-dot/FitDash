package com.example.fitdash

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A world without a way out, or one that writes down where it would have led. */
internal fun testWorld(c: Context, sets: List<SetEntry> = emptyList(), body: List<BodyEntry> = emptyList(), t: Targets = Targets(170.0, 4, 6500, 480, 1700, 150, 150, 60, 5.0, 90, goalWeight = 165.0, goalFat = 15.0), led: (String) -> Unit = {}) =
    World(database(c).sets(), sets, body, body, listOf(DayFood("${LocalDate.now()}", 900.0, 60.0, 90.0, 30.0, 3)), Me(), t, samples[0], Movements(), false, {}, { led("log") }, { led("food $it") }, { led("$it") }, { led("$it") }, { led("$it") })

/** Every page on a real screen with a real database, and what happens to data from before. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlacesTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    @get:Rule(order = 0) val stage = object : TestWatcher() {
        override fun starting(description: Description) { ApplicationProvider.getApplicationContext<Application>().let { shadowOf(it.packageManager).addActivityIfNotPresent(ComponentName(it.packageName, ComponentActivity::class.java.name)) } }
    }
    @get:Rule(order = 1) val compose = createComposeRule()
    private val today = LocalDate.now()
    private val t = Targets(170.0, 4, 6500, 480, 1700, 150, 150, 60, 5.0, 90, goalWeight = 165.0, goalFat = 15.0)
    private val rice = FoodItem(name = "Cooked White Rice", source = FoodSource.USDA, kcal = 130.0, protein = 2.7, carbs = 28.0, fat = 0.3, nutrients = mapOf(Nutrient.FIBER to 0.4, Nutrient.SODIUM to 1.0).json())

    @Before fun start() { runBlocking { lookStore(app).setTemplate(AppTemplate.GTA6); lookStore(app).setPalette(null) } }
    @After fun reset() { Look.show(Night); Meals.save(app, Meals.usual) }

    private fun world(sets: List<SetEntry>, body: List<BodyEntry>) = testWorld(app, sets, body, t)

    /** A part of a tab the way the app shows it. */
    @androidx.compose.runtime.Composable
    private fun Part(p: Section, w: World) { val day = androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(today.toEpochDay()) }; when (p) {
        Section.DIARY -> NutritionScreen(samples[0], t, false, false, day = day, w = w) {}
        Section.RECIPES -> RecipesScreen(w, false) {}
        Section.LOG -> LogScreen(w.dao, w.sets, t, Movements(), w) {}
        Section.PROGRAMS -> ProgramsScreen(w) {}
        Section.OVERVIEW -> ProgressScreen(w.dao, w.sets, w.raw, w.body, w.food, t, w.day, false, 0L, w) {}
        Section.BODY -> BodyScreen(w.dao, w.raw, w.me, null, t, {}, w) {}
        else -> SectionScreen(p, w, today, {}) {}
    } }

    @Test fun `every page opens in every template, empty and full`() {
        val db = database(app)
        val sets = (0L..60L step 2).flatMap { d -> listOf("Barbell Squat", "Flat Barbell Bench Press", "Barbell Row").flatMapIndexed { e, n -> List(3) { i -> SetEntry(id = d * 100 + e * 10 + i + 1, date = "${today.minusDays(60 - d)}", exercise = n, category = "", weight = 100.0 + d, reps = 8, rpe = 8.0, position = e + 1) } } }
        val body = (0L..40L).map { BodyEntry("${today.minusDays(40 - it)}", 175 - it / 10.0, if (it % 10 == 0L) 20 - it / 20.0 else null, MANUAL) }
        var world by mutableStateOf(world(emptyList(), emptyList())); var place by mutableStateOf(Place.WATER); var part by mutableStateOf<Section?>(null)
        compose.setContent { AppTheme { key(place, part, world) { part?.let { Part(it, world) } ?: PlaceScreen(place, world) {} } } }
        fun titled(title: String, what: String) { compose.waitForIdle(); try { compose.onAllNodesWithText(title, useUnmergedTree = true)[0].assertExists() } catch (e: AssertionError) { throw AssertionError(what, e) } }
        fun tour(what: String) {
            for (p in Place.entries.filter { it.section == null && it != Place.SEARCH }) { compose.runOnIdle { part = null; place = p }; titled(p.title, "$p, $what") }
            for (p in Section.entries) {
                compose.runOnIdle { part = p }
                Section.of(p.tab).forEach { titled(it.label, "$it next to $p, $what") }
                // There's no title to see, but a screen reader still hears one, and there's a way back where no bar leads home
                compose.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.PaneTitle, p.title), useUnmergedTree = true).assertExists("$p, $what")
                compose.onAllNodesWithContentDescription("Back to dashboard", useUnmergedTree = true).assertCountEquals(if (Look.now.signature) 1 else 0)
            }
        }
        tour("empty")
        val now = System.currentTimeMillis()
        runBlocking {
            db.track().run {
                for (d in 0L..35L) today.minusDays(d).let { day -> saveDaily(listOf(TrackKind.MOOD to 4.0, TrackKind.HRV to 45.0 + d % 4, TrackKind.RESTING to 58.0, TrackKind.VO2 to 41.2, TrackKind.SLEEP to 430.0, TrackKind.DEEP to 60.0, TrackKind.REM to 90.0, TrackKind.LIGHT to 280.0, TrackKind.AWAKE to 25.0, TrackKind.BED to 1390.0, TrackKind.WAKE to 400.0, TrackKind.STEPS to 7000.0, "energy" to 3.0).map { (k, v) -> DailyMetric("$day", k, v, "Google Health") }) }
                add(Tracked(kind = TrackKind.WATER, date = "$today", at = now, value = 500.0)); add(Tracked(kind = TrackKind.CAFFEINE, date = "$today", at = now - 3_600_000, value = 95.0, name = "Coffee")); add(Tracked(kind = TrackKind.PRESSURE, date = "$today", at = now, value = 121.0, second = 79.0, third = 60.0)); add(Tracked(kind = TrackKind.PRESSURE, date = "${today.minusDays(3)}", at = now - 259_200_000, value = 125.0, second = 80.0))
                add(Tracked(kind = TrackKind.GLUCOSE, date = "$today", at = now, value = 95.0, second = 0.0)); add(Tracked(kind = TrackKind.MEASURE + "Waist", date = "$today", at = now, value = 33.0, name = "Waist"))
                saveMed(Med(name = "Vitamin D", dose = "1000 IU", supplement = true, times = "480")); saveFast(Fast(start = now - 5 * 3_600_000, goal = 960)); saveFast(Fast(start = now - 40 * 3_600_000, end = now - 23 * 3_600_000, goal = 960))
                createProgram(Program(name = "Base", weeks = 4, start = "${startOfWeek(today).minusWeeks(1)}", active = true), listOf(ProgramDay(programId = 0, week = 1, weekday = 1, routineDayId = 1), ProgramDay(programId = 0, week = 4, weekday = 3, routineDayId = 1, phase = DELOAD)))
                addShopping(listOf(ShoppingItem(name = "Rice", amount = "300 g")))
            }
            db.food().logFood(rice, 200.0, FoodUnit.GRAM, "$today", Meal.Lunch, now); db.food().saveRecipe(SavedRecipe(name = "Curry"), listOf(ingredientOf(rice, 150.0, FoodUnit.GRAM)))
            db.sync().addActivities(listOf(PastActivity(date = "$today", name = "Running", minutes = 30, distance = 5200.0, pulse = 150)))
        }
        compose.runOnIdle { world = world(sets, body) }
        tour("full, GTA 6")
        for (look in listOf(AppTemplate.LIQUID_GLASS, AppTemplate.SWISS, AppTemplate.WARM_PAPER, AppTemplate.MATERIAL_YOU)) { runBlocking { lookStore(app).setTemplate(look); lookStore(app).setPalette(PalettePreset.OCEAN) }; compose.waitUntil(5_000) { Look.now.template == look }; tour("$look") }
    }

    @Test fun `everything new belongs to a tab, and drinks are one tap in the diary`() {
        assertEquals(listOf("Home", "Food", "Workouts", "Progress", "Health"), Tab.entries.map { it.label }); assertTrue(Tab.entries.drop(1).all { Section.of(it).size in 3..4 })
        assertEquals("each part but the first of a tab can be searched for", Section.entries.toSet() - setOf(Section.DIARY, Section.LOG, Section.OVERVIEW), Place.entries.mapNotNull { it.section }.toSet()); assertTrue(Place.entries.all { it.section == null || it.section!!.tab == it.tab })

        val db = database(app); val led = mutableListOf<String>()
        runBlocking { db.track().run { sinceNow(TrackKind.WATER, "$today").forEach { delete(it) }; sinceNow(TrackKind.CAFFEINE, "$today").forEach { delete(it) } } }
        val world = testWorld(app) { led += it }
        compose.setContent { AppTheme { androidx.compose.foundation.layout.Column { DrinksStrip(today, world) } } }
        compose.onNodeWithText("0 / 2 L").assertExists(); compose.onNodeWithText("+750").assertDoesNotExist()
        compose.onNodeWithContentDescription("Add 250 ml of water").performClick(); compose.onNodeWithContentDescription("Add 500 ml of water").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("0.75 / 2 L").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Add caffeine").performClick(); compose.onNodeWithText("Espresso").performClick(); compose.onNodeWithText("Add").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("65 mg").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Water").performClick(); compose.onNodeWithText("Caffeine").performClick(); assertEquals(listOf("WATER", "CAFFEINE"), led)
    }

    @Test fun `the bar steps through days and weeks and leads back to now`() {
        var day by mutableStateOf(today); var week by mutableStateOf(0)
        compose.setContent { AppTheme { androidx.compose.foundation.layout.Column { DayBar(day) { day = it }; WeekBar(week) { week = it } } } }
        compose.onNodeWithContentDescription("Next day").assertDoesNotExist(); compose.onNodeWithContentDescription("Go to today").assertDoesNotExist()
        compose.onNodeWithContentDescription("Previous day").performClick(); compose.onNodeWithText("Yesterday").assertExists(); compose.onNodeWithContentDescription("Next day").assertExists()
        compose.onNodeWithContentDescription("Previous day").performClick(); compose.onNodeWithContentDescription("Go to today").performClick(); compose.onNodeWithText("Today").assertExists(); assertEquals(today, day)
        repeat(2) { compose.onNodeWithContentDescription("Previous week").performClick() }; assertEquals(-2, week); compose.onNodeWithText(weekTitle(startOfWeek(today).minusWeeks(2))).assertExists()
        compose.onNodeWithContentDescription("Go to this week").performClick(); compose.onNodeWithText("This Week").assertExists()
        assertEquals("last week", weekWords(startOfWeek(today).minusWeeks(1))); assertTrue(weekWords(startOfWeek(today).minusWeeks(5)).startsWith("week of "))
    }

    @Test fun `a program shows on its days, and starting it fills the workout`() {
        val db = database(app); val p = Program(id = 1, name = "Base", weeks = 4, start = "2026-12-21", active = true)
        val days = listOf(ProgramDay(id = 1, programId = 1, week = 1, weekday = 1, routineDayId = 9), ProgramDay(id = 2, programId = 1, week = 2, weekday = 3, routineDayId = 9, phase = DELOAD), ProgramDay(id = 3, programId = 2, week = 1, weekday = 2, routineDayId = 9))
        val by = plannedWorkouts(listOf(p, Program(id = 2, name = "Other", weeks = 4)), days)
        assertEquals(setOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 30)), by.keys); assertEquals("Week 2 of 4, ${DELOAD.lowercase()}", by.getValue(LocalDate.of(2026, 12, 30)).title); assertTrue(plannedWorkouts(listOf(p.copy(active = false)), days).isEmpty())
        runBlocking {
            val routine = db.sets().addRoutine(Routine(name = "Push Pull")); val day = db.sets().addDay(RoutineDay(routineId = routine, name = "Push")); db.sets().addPlans(listOf(RoutineExercise(dayId = day, exercise = "Planned Press", category = "Chest", position = 1)))
            db.track().createProgram(Program(name = "Now", weeks = 1, start = "${startOfWeek(today)}", active = true), listOf(ProgramDay(programId = 0, week = 1, weekday = 1, routineDayId = day)))
            val now = db.track().programDays().first().last(); val book = Book(db.sets().routines().first(), db.sets().days().first(), db.sets().plans().first())
            assertEquals("Push Pull, Push", book.nameOf(now)); startPlanned(app, db.sets(), book, now, emptyList())
            assertTrue(db.sets().snapshot().any { it.exercise == "Planned Press" && !it.done && it.date == "$today" }); assertEquals("$today", db.track().programDays().first().first { it.id == now.id }.done)
        }
    }

    @Test fun `every muscle is on the body where it belongs, and a tap finds it at any size`() {
        for (m in Muscle.entries) for ((there, side) in listOf(m.front to BodySide.front, m.back to BodySide.rear)) assertEquals("$m, back ${side.back}", there, m in side.muscles)
        for (side in listOf(BodySide.front, BodySide.rear)) for ((p, at) in side.where) {
            val (x, y) = at
            assertEquals(p, side.at(x, y, 0f)); assertEquals("$p on the other side", p, side.at(240 - x, y, 0f)); assertTrue("$p has room for a finger's middle", side.parts.first { it.muscles == p && it.contains(x, y) }.away(x, y) > 1.5f)
            // From a thumbnail to a tablet: a touch on the drawn body, in whole pixels, turned back into a place on the grid the way BodyFigure does it
            for (high in listOf(320, 700, 1300, 2400)) { val k = FIGURE_HEIGHT / high; val px = Math.round((x - FIGURE_LEFT) / k); val py = Math.round((y - FIGURE_TOP) / k); assertEquals("$p at $high", p, side.at(px * k + FIGURE_LEFT, py * k + FIGURE_TOP, 14f * k)) }
        }
        val front = BodySide.front; val rear = BodySide.rear
        assertEquals("one cap on each shoulder", listOf(2, 2), listOf(front to Muscle.FRONT_DELTS, rear to Muscle.REAR_DELTS).map { (s, m) -> s.parts.count { m in it.muscles } }); assertTrue(listOf(Muscle.FRONT_DELTS, Muscle.SIDE_DELTS) in front.plates)
        assertNull("nothing beside the head", front.at(60f, 40f, 8f)); assertNull("the head is no muscle", front.at(120f, 50f, 4f)); assertNull("neither is a hand", front.at(48f, 245f, 4f)); assertNull("nor the kneecap", front.at(85f, 337f, 1f)); assertNull("nor a foot", front.at(66f, 450f, 4f))
        // Exactly the drawn shape. A finger on its line still means it, and one further out doesn't.
        val arm = front.parts.first { it.muscles == listOf(Muscle.FOREARMS) }; val edge = arm.outline.toList().chunked(2).minBy { it[0] }
        assertEquals(arm.muscles, front.at(edge[0] + 1f, edge[1], 0f)); assertNull(front.at(edge[0] - 1f, edge[1], 0f)); assertEquals(arm.muscles, front.at(edge[0] - 1f, edge[1], 3f)); assertNull("the box around it doesn't count", front.at(edge[0] - 8f, edge[1], 3f))
        // Both halves are the same, and no two muscles lie over each other
        for (side in listOf(front, rear)) for (x in 40..199 step 3) for (y in 60..460 step 3) {
            val here = side.parts.filter { it.muscles.isNotEmpty() && it.contains(x + 0.37f, y + 0.21f) }; assertTrue("one muscle at most at $x, $y: ${here.map { it.muscles }}", here.map { it.muscles }.distinct().size <= 1)
            if (here.isNotEmpty() && here[0].away(x + 0.37f, y + 0.21f) > 0.3f) assertEquals(here[0].muscles, side.at(240 - x - 0.37f, y + 0.21f, 0f))
        }
        for (side in listOf(front, rear)) assertTrue("everything fits on the grid", side.parts.all { it.left >= FIGURE_LEFT && it.right <= FIGURE_LEFT + FIGURE_WIDTH && it.top >= FIGURE_TOP && it.bottom <= FIGURE_TOP + FIGURE_HEIGHT })
    }

    @Test fun `a plate for two muscles takes the busier one, and lets the chosen one go`() {
        val cap = listOf(Muscle.FRONT_DELTS, Muscle.SIDE_DELTS)
        val colors = volumeColors(Muscle.entries.associateWith { 0.0 } + mapOf(Muscle.SIDE_DELTS to 12.0, Muscle.FRONT_DELTS to 4.0), VolumeRules())
        assertEquals(Muscle.SIDE_DELTS, cap.toPick(null, colors)); assertEquals("a second tap lets it go, whichever it is", Muscle.FRONT_DELTS, cap.toPick(Muscle.FRONT_DELTS, colors)); assertEquals(Muscle.FRONT_DELTS, cap.toPick(Muscle.CHEST, emptyMap()))
        assertEquals("Front & Side Delts", cap.label); assertEquals("Traps & Upper Back", listOf(Muscle.TRAPS, Muscle.UPPER_BACK).label); assertEquals("Chest", listOf(Muscle.CHEST).label)
        assertEquals(setOf(Muscle.FRONT_DELTS), lightVolume(mapOf(Muscle.SIDE_DELTS to 12.0, Muscle.FRONT_DELTS to 4.0, Muscle.ABS to 0.0), VolumeRules()))
    }

    @Test fun `the week colors the muscles, and each state has a color and a word of its own`() {
        val sets = Muscle.entries.associateWith { 0.0 } + mapOf(Muscle.CHEST to 14.0, Muscle.QUADS to 25.0, Muscle.ABS to 5.0)
        for (look in listOf(Night, palette(Appearance(AppTemplate.SWISS, ThemeMode.LIGHT), false), palette(Appearance(AppTemplate.LIQUID_GLASS, ThemeMode.DARK, palette = PalettePreset.MONOCHROME), true))) {
            Look.show(look)
            val colors = volumeColors(sets, VolumeRules()); assertEquals("a muscle without sets stays gray", setOf(Muscle.CHEST, Muscle.QUADS, Muscle.ABS), colors.keys); assertEquals(3, colors.values.distinct().size)
            val (under, on, over) = listOf(Muscle.ABS, Muscle.CHEST, Muscle.QUADS).map { colors.getValue(it) }
            assertTrue("blue", under.blue > under.red && under.blue > under.green); assertTrue("green", on.green > on.red && on.green >= on.blue); assertTrue("coral", over.red > over.green && over.red > over.blue)
        }
        assertEquals(4, VolumeState.entries.map { it.label }.distinct().size)
        assertEquals(Muscle.CHEST, tapped(null, Muscle.CHEST)); assertEquals(Muscle.ABS, tapped(Muscle.CHEST, Muscle.ABS)); assertNull("the same one again lets go", tapped(Muscle.CHEST, Muscle.CHEST))
    }

    @Test fun `tapping a muscle chooses it, and tapping it again or the chip lets go`() {
        val sets = List(4) { i -> SetEntry(id = i + 1L, date = "$today", exercise = "Flat Barbell Bench Press", category = "Chest", weight = 100.0, reps = 8, position = 1) }
        compose.setContent { AppTheme { SectionScreen(Section.ANALYSIS, world(sets, emptyList()), today, {}) {} } }
        fun chest() = compose.onAllNodes(hasContentDescription("Chest, ", substring = true))[0]
        compose.onNodeWithText("All Muscles").assertDoesNotExist()
        chest().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); compose.waitForIdle(); compose.onNodeWithText("All Muscles").assertExists(); compose.onNodeWithText("What Trained It").assertExists()
        chest().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); compose.waitForIdle(); compose.onNodeWithText("All Muscles").assertDoesNotExist(); compose.onNodeWithText("Sets per Muscle").assertExists()
        // With a finger, in the middle of the chest
        compose.onNodeWithTag("body").performTouchInput { val (x, y) = BodySide.front.where.getValue(listOf(Muscle.CHEST)); val k = height / FIGURE_HEIGHT; click(androidx.compose.ui.geometry.Offset((x - FIGURE_LEFT) * k, (y - FIGURE_TOP) * k)) }
        compose.waitForIdle(); compose.onNodeWithText("All Muscles").performClick(); compose.onNodeWithText("Sets per Muscle").assertExists()
        compose.onNodeWithContentDescription("Show the back").performClick(); compose.waitForIdle(); compose.onNodeWithContentDescription("Show the front").assertExists()
    }

    @Test fun `a routine is made, filled and started on one page`() {
        val db = database(app); val led = mutableListOf<String>()
        val world = testWorld(app) { led += it }
        compose.setContent { AppTheme { ProgramsScreen(world) {} } }
        // What's saved takes a moment, and until then "New" could be the one for programs
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Create a Routine") or hasText("Routines")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText("Create a Routine") or hasText("New"))[0].performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Page Test"); compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Add Exercises").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Page Test").assertExists()
        compose.onNodeWithText("Add Exercises").performClick(); compose.onNodeWithContentDescription("Search exercises").performTextInput("Barbell Squat")
        compose.onAllNodes(hasText("Barbell Squat") and hasClickAction() and !hasSetTextAction())[0].performClick(); compose.onNodeWithText("Add 1 to Day 1").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1 exercise, 3 sets").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Start").performClick(); compose.waitUntil(5_000) { "log" in led }
        compose.waitUntil(5_000) { runBlocking { db.sets().snapshot().any { it.exercise == "Barbell Squat" && it.date == "$today" && !it.done } } }
        // Nothing of it stays for the other tests
        runBlocking { db.sets().run { routines().first().filter { it.name == "Page Test" }.forEach { r -> days().first().filter { it.routineId == r.id }.forEach { clearDay(it.id); deleteDay(it) }; deleteRoutine(r) }; delete(snapshot().filter { it.exercise == "Barbell Squat" && it.date == "$today" }) } }
    }

    @Test fun `the rest shows over every tab in every look, and skips and flashes`() {
        RestTimer.init(app); RestTimer.visible = true
        try {
            val world = testWorld(app)
            compose.setContent { AppTheme { SectionScreen(Section.RECOVERY, world, today, {}) {} } }
            compose.onNodeWithContentDescription("Skip the rest").assertDoesNotExist()
            for (look in AppTemplate.entries) {
                runBlocking { lookStore(app).setTemplate(look) }; compose.waitUntil(5_000) { Look.now.template == look }
                compose.runOnIdle { RestTimer.start(90, "Squat") }; compose.waitForIdle()
                compose.onNodeWithText("Squat").assertExists("$look"); compose.onNodeWithContentDescription("Pause the rest").performClick(); assertTrue(RestTimer.paused); compose.onNodeWithText("Paused, Squat").assertExists()
                compose.onNodeWithContentDescription("Go on resting").performClick(); assertTrue(RestTimer.running)
                val before = RestTimer.endsAt; compose.onNodeWithContentDescription("+30 s").performClick(); assertEquals(30_000.0, (RestTimer.endsAt - before).toDouble(), 1_500.0)
                // A nudge springs back, and a swipe down puts it away without ending the rest
                compose.onNodeWithText("Squat").performTouchInput { swipe(center, center + androidx.compose.ui.geometry.Offset(0f, 44f), 400) }; compose.waitForIdle(); assertTrue("$look: a slip", RestTimer.showing)
                compose.onNodeWithText("Squat").performTouchInput { swipe(center, center + androidx.compose.ui.geometry.Offset(0f, 260f), 200) }; compose.waitUntil(5_000) { RestTimer.tucked }; compose.waitForIdle(); compose.onNodeWithContentDescription("Skip the rest").assertDoesNotExist(); assertTrue(RestTimer.running)
                compose.runOnIdle { RestTimer.reveal() }; compose.waitForIdle()
                compose.onNodeWithContentDescription("Skip the rest").performClick(); assertFalse(RestTimer.running || RestTimer.showing); compose.waitForIdle(); compose.onNodeWithContentDescription("Skip the rest").assertDoesNotExist()
            }
        } finally { RestTimer.reset(); RestTimer.visible = false }
    }

    @Test fun `the guide ends with the credits, and only its last step has them`() {
        var step by mutableStateOf(0)
        compose.setContent { AppTheme { OnboardingScreen(database(app).sets(), BodyProfile(), null, t, step, 0, {}, { step = it }) {} } }
        for (i in 0 until SETUP_STEPS - 1) { compose.runOnIdle { step = i }; compose.waitForIdle(); compose.onNodeWithText("Support on Ko-fi").assertDoesNotExist() }
        compose.runOnIdle { step = SETUP_STEPS - 1 }; compose.waitForIdle()
        compose.onNodeWithText("You're set").assertExists(); compose.onNodeWithText("Built by $MAKER").assertExists(); compose.onNodeWithText("Haze, Inter and Lora", substring = true).assertExists()
        compose.onNodeWithText("Support on Ko-fi").performScrollTo().performClick(); assertEquals(KO_FI, shadowOf(app as Application).nextStartedActivity?.dataString)
    }

    @Test fun `the new settings pages open, and a renamed meal keeps its foods`() {
        val dao = database(app).food()
        runBlocking { dao.logFood(rice, 200.0, FoodUnit.GRAM, "$today", Meal.Dinner, 1) }
        var page by mutableStateOf(SettingsPage.MEALS)
        compose.setContent { AppTheme { key(page) { SettingsScreen(database(app).sets(), emptyList(), emptyList(), Me(), t, 0, page, {}, {}, {}) {} } } }
        for (p in listOf(SettingsPage.NUTRIENTS, SettingsPage.DIET, SettingsPage.REMINDERS, SettingsPage.DASHBOARD, SettingsPage.AUTOMATION, SettingsPage.UNITS, SettingsPage.MAIN, SettingsPage.APPS, SettingsPage.WORKOUT, SettingsPage.AI, SettingsPage.FOODS, SettingsPage.HUB_GOALS, SettingsPage.HUB_WORKOUTS, SettingsPage.HUB_FOOD, SettingsPage.SLEEP, SettingsPage.HUB_LOOK, SettingsPage.HUB_NOTES, SettingsPage.HUB_AI, SettingsPage.HUB_APP, SettingsPage.ABOUT, SettingsPage.ALARM, SettingsPage.TAGS, SettingsPage.MUSCLES, SettingsPage.DELETED, SettingsPage.BACKUP, SettingsPage.MEALS)) { compose.runOnIdle { page = p }; compose.waitForIdle(); compose.onAllNodesWithText(p.title, useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue("$p", it.isNotEmpty()) } }
        compose.onNodeWithText("Dinner").performClick(); compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("Supper"); compose.onNodeWithText("Save").performClick(); compose.waitForIdle()
        assertEquals("Supper", Meal.Dinner.name); assertEquals("Cooked White Rice", runBlocking { dao.entriesOf("$today", Meal.Dinner) }.first().name)
        runBlocking { dao.entries("$today").first().first { it.meal == Meal.Dinner }.let { e -> dao.move(listOf(e.id), "${today.plusDays(1)}", Meal.Lunch); assertEquals(e.copy(date = "${today.plusDays(1)}", meal = Meal.Lunch), dao.entry(e.id)) } }
    }

    @Test fun `the alarm and the wake time say the same, wherever one is changed`() {
        runBlocking {
            val dao = database(app).wake()
            val a = Wake.keep(app, WakeAlarm(minute = 420, days = 31), main = true)
            assertEquals(420, Bedtime.wake(prefs(app))); Wake.keep(app, WakeAlarm(minute = 420, days = 31), main = true); assertEquals("two quick taps are one alarm", 1, dao.alarmsNow().size)
            assertTrue(Wake.follow(app, 390)); assertEquals(390, dao.alarm(a.id)?.minute)
            Wake.keep(app, a.copy(minute = 450)); assertEquals("changed in the list of alarms", 450, Bedtime.wake(prefs(app)))
            Wake.keep(app, WakeAlarm(minute = 600)); assertEquals("another alarm doesn't touch it", 450, Bedtime.wake(prefs(app))); assertEquals(2, dao.alarmsNow().size)
        }
    }

    @Test fun `opening the app while an alarm rings shows the alarm`() {
        val started = shadowOf(ApplicationProvider.getApplicationContext<Application>())
        while (started.nextStartedActivity != null) Unit
        Wake.front(app); assertNull("nothing rings", started.nextStartedActivity)
        // Brought back before the app's window is there, so it's only a notification at first
        Front.visible = false
        runBlocking { Wake.test(app, Wake.keep(app, WakeAlarm(minute = 420, days = 31), main = true)) }
        assertNull(started.nextStartedActivity)
        Wake.front(app); assertEquals(WakeActivity::class.java.name, started.nextStartedActivity?.component?.className)
        prefs(app).edit().clear().commit(); Wake.load(app); Wake.front(app); assertNull("and not once it's over", started.nextStartedActivity)
    }

    @Test fun `sleep stages have room, whatever is next to them`() {
        val night = SleepNight(485, deep = 92, rem = 118, light = 275, awake = 21)
        compose.setContent { AppTheme { Column(Modifier.width(300.dp)) { SleepStages(night); Fact("Heart rate variability", "deep 1h 32m, REM 1h 58m, light 4h 35m, awake 21m, and then some more") } } }
        for (x in listOf("Sleep stages", "Deep", "REM", "Light", "Awake")) assertTrue(x, compose.onNodeWithText(x).getBoundsInRoot().height < 32.dp)
        compose.onNodeWithText("Heart rate variability").getBoundsInRoot().let { assertTrue("the name is two lines at most", it.height < 50.dp && it.width > 80.dp) }
    }

    /** Every table of 1.0.7 with its columns, copied from that release. */
    private val twelve = mapOf(
        "SetEntry" to "id date exercise category weight reps notes position superset done sessionRole roleFrom rawName at",
        "Exercise" to "name category favorite notes increment rest graph",
        "Routine" to "id name position",
        "RoutineDay" to "id routineId name position",
        "RoutineExercise" to "id dayId exercise category position superset sets role",
        "BodyEntry" to "date weight fat source",
        "BodyScan" to "id date weight fat lean notes",
        "BodyProfile" to "id height sex since phase",
        "ExerciseMapping" to "name lift variant source movement",
        "ExerciseAlias" to "rawName canonicalName role source",
        "MergeChoice" to "id source target merged at undo",
        "FoodItem" to "id name brand barcode source sourceId kcal protein carbs fat perServing servingGrams servingText ml mine note lastUsed uses lastAmount lastUnit servings",
        "FoodLogEntry" to "id date meal name brand source foodId recipeId amount unit amountText grams kcal protein carbs fat note at run basis confidence originalGrams wasteGrams wasteNote inedibleGrams wasteKind mealNote localImageUri servings counted",
        "SavedRecipe" to "id name servings lastUsed uses basis",
        "RecipeIngredient" to "id recipeId position foodId name amountText grams kcal protein carbs fat",
        "MealDraft" to "id date meal photo meatGrams vegGrams sauceGrams reference basis note status answer source error createdAt loggedAt asked entryId food leftover afterPhoto",
        "WorkoutDetail" to "date start end rpe notes finished",
        "PastActivity" to "id date name start minutes kcal notes app run",
        "HealthWrite" to "id kind date content at",
        "ImportedRecord" to "id run",
        "ImportRun" to "id at label summary undo")

    @Test fun `version 12 opens with everything in it, and sync writes a day once`() {
        app.deleteDatabase("twelve.db")
        openDatabase(app, "twelve.db").run { runBlocking { food().log(listOf(entryOf(rice, 280.0, FoodUnit.GRAM, "2026-12-01", Meal.Snacks, 5))); sets().insert(listOf(SetEntry(date = "2026-12-01", exercise = "Row", category = "Back", weight = 100.0, reps = 5, superset = 2))); food().saveRecipe(SavedRecipe(name = "Old"), listOf(ingredientOf(rice, 1.0, FoodUnit.GRAM))); sync().addActivities(listOf(PastActivity(date = "2026-12-01", name = "Walk", minutes = 20))) }; close() }
        android.database.sqlite.SQLiteDatabase.openDatabase(app.getDatabasePath("twelve.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use { old ->
            fun list(sql: String, column: Int) = old.rawQuery(sql, null).use { q -> generateSequence { if (q.moveToNext()) q.getString(column) else null }.toList() }
            val now = list("SELECT name FROM sqlite_master WHERE type = 'table'", 0).filter { it[0].isUpperCase() }
            assertTrue("every table of 1.0.7 is still here", now.containsAll(twelve.keys))
            // Only what 1.0.7 had stays. What the upgrade has to add isn't asked here, so a column it forgets makes this fail.
            for (table in now) {
                val had = twelve[table]?.split(" ") ?: run { old.execSQL("DROP TABLE `$table`"); null } ?: continue
                val gone = list("PRAGMA table_info(`$table`)", 1) - had.toSet()
                if (gone.isEmpty()) continue
                val body = gone.fold(list("SELECT sql FROM sqlite_master WHERE name = '$table'", 0).single()) { s, c -> s.replace(Regex(", `$c` [A-Z]+( NOT NULL DEFAULT ('[A-Z]+'|[0-9]+)| NOT NULL)?"), "") }
                assertTrue("$table: $body", gone.none { "`$it`" in body })
                val keep = had.joinToString { "`$it`" }
                old.execSQL("ALTER TABLE `$table` RENAME TO `Newer$table`"); old.execSQL(body); old.execSQL("INSERT INTO `$table` ($keep) SELECT $keep FROM `Newer$table`"); old.execSQL("DROP TABLE `Newer$table`")
            }
            old.version = 12
        }
        val db = openDatabase(app, "twelve.db")
        runBlocking {
            assertEquals(listOf("Cooked White Rice", Meal.Snacks, null, null), db.food().entries("2026-12-01").first().single().let { listOf(it.name, it.meal, it.nutrients, it.scan) }); assertEquals(listOf(2, null, false), db.sets().snapshot().single().let { listOf(it.superset, it.rpe, it.warmup) })
            assertEquals("Old", db.food().recipes().first().single().name); assertEquals("Walk", db.sync().activitiesNow().single().name)
            val row = DailyMetric("2026-12-01", TrackKind.HRV, 50.0, "Google Health"); db.track().saveDaily(listOf(row)); db.track().saveDaily(listOf(row.copy(value = 51.0))); assertEquals(listOf(51.0), db.track().daily().first().map { it.value })
            val med = Med(id = 1, name = "Iron", times = "480"); db.track().dose(med, "2026-12-01", 480, true, 1); db.track().dose(med, "2026-12-01", 480, false, 2); assertEquals("one answer for a dose", listOf(0.0), db.track().sinceNow(TrackKind.MED, "2026-12-01").map { it.value })
        }
        db.close(); app.deleteDatabase("twelve.db")
    }

    @Test fun `a backup brings the trackers and the meals along, and an old one still fits`() {
        val db = database(app)
        runBlocking {
            db.track().add(Tracked(kind = TrackKind.WATER, date = "$today", at = 7, value = 333.0)); Meals.save(app, listOf(MealSlot("Dinner", "Supper", from = 0))); db.food().log(listOf(entryOf(rice, 100.0, FoodUnit.GRAM, "$today", Meal("Brunch"), 1).copy(scan = "s")))
            val text = writeBackup(app)
            db.track().run { sinceNow(TrackKind.WATER, "$today").forEach { delete(it) } }; Meals.save(app, Meals.usual)
            restoreBackup(app, text)
            assertTrue(db.track().sinceNow(TrackKind.WATER, "$today").any { it.value == 333.0 }); assertEquals("Supper", Meal.Dinner.name); assertTrue(db.food().entriesOf("$today", Meal("Brunch")).any { it.scan == "s" })
            // One from 1.0.7 has none of the new tables or columns
            val old = org.json.JSONObject(text).apply { getJSONObject("tables").run { listOf("Tracked", "DailyMetric", "Med", "Fast", "Program", "ProgramDay", "PlannedMeal", "ShoppingItem", "MuscleMap", "WakeAlarm").forEach { remove(it) }; getJSONArray("FoodLogEntry").let { a -> for (i in 0 until a.length()) a.getJSONObject(i).run { remove("scan"); remove("nutrients") } } }; getJSONObject("settings").remove("meals") }
            restoreBackup(app, old.toString())
            assertEquals(Meals.usual, Meals.slots); assertTrue(db.food().entriesOf("$today", Meal("Brunch")).isNotEmpty()); assertTrue(db.track().sinceNow(TrackKind.WATER, "$today").isEmpty())
        }
    }
}
