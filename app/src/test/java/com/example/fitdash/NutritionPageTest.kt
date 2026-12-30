package com.example.fitdash

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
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

/** The diary's summary, Nutrition behind it, and the one control for its time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NutritionPageTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    @get:Rule(order = 0) val stage = object : TestWatcher() {
        override fun starting(description: Description) { ApplicationProvider.getApplicationContext<Application>().let { shadowOf(it.packageManager).addActivityIfNotPresent(ComponentName(it.packageName, ComponentActivity::class.java.name)) } }
    }
    @get:Rule(order = 1) val compose = createComposeRule()
    private val today = LocalDate.now()
    private val t = Targets(170.0, 4, 6500, 480, 1700, 150, 150, 60, 5.0, 90, goalWeight = 165.0, goalFat = 15.0)
    private val rice = FoodItem(name = "Rice", source = FoodSource.USDA, kcal = 130.0, protein = 2.5, carbs = 28.0, fat = 0.3, nutrients = mapOf(Nutrient.FIBER to 0.4, Nutrient.SODIUM to 1.0).json())
    private val egg = FoodItem(name = "Egg", source = FoodSource.USDA, kcal = 150.0, protein = 12.5, carbs = 1.0, fat = 10.0)

    private fun open() { NutritionView.tab = NutritionTab.CALORIES; NutritionView.week = false }
    @Before fun start() { open(); runBlocking { lookStore(app).setTemplate(AppTemplate.GTA6) } }
    @After fun reset() { open(); Look.show(Night) }
    private fun there(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun `a week says its days, and what each meal had adds up`() {
        assertEquals("Dec 21 – 27", weekRange(LocalDate.parse("2026-12-21"))); assertEquals("Dec 28 – Jan 3", weekRange(LocalDate.parse("2026-12-28")))
        val l = listOf(entryOf(rice, 200.0, FoodUnit.GRAM, "$today", Meal.Lunch, 1), entryOf(egg, 100.0, FoodUnit.GRAM, "$today", Meal.Breakfast, 2), entryOf(egg, 100.0, FoodUnit.GRAM, "$today", Meal.Lunch, 3))
        val shares = mealShares(l, listOf(Meal.Breakfast, Meal.Lunch, Meal.Dinner), { it.meal }) { it.macros.protein }
        assertEquals("in the order of the day, and without the empty one", listOf(Meal.Breakfast, Meal.Lunch), shares.map { it.first }); assertEquals(12.5, shares[0].second, 1e-6); assertEquals(17.5, shares[1].second, 1e-6)
        assertTrue(mealShares(l, listOf(Meal.Lunch), { it.meal }) { null }.isEmpty())
    }

    @Test fun `the summary in the diary is calories and macros, and each half leads to its own part`() {
        var went = ""
        compose.setContent { AppTheme { val day = remember { mutableLongStateOf(today.toEpochDay()) }; NutritionScreen(samples[0], t, false, false, day = day, w = testWorld(app, t = t) { went = it }) {} } }
        for (gone in listOf("Nutrition Details", "Fiber", "Sodium", "Total Sugars", "What Fits Today", "Scan Meal (AI)", "Paste AI Log")) assertFalse(gone, there(gone))
        for (kept in listOf("Calories", "Macros", "Protein", "Carbs", "Fat")) assertTrue(kept, there(kept))
        compose.onNodeWithText("Macros", useUnmergedTree = true).performClick(); compose.waitForIdle()
        assertEquals(NutritionTab.MACROS, NutritionView.tab); assertEquals("NUTRITION", went)
        went = ""; compose.onNodeWithText("Calories", useUnmergedTree = true).performClick(); compose.waitForIdle()
        assertEquals(NutritionTab.CALORIES, NutritionView.tab); assertEquals("NUTRITION", went)
        // What left the page is behind the three dots
        compose.onNodeWithContentDescription("More", useUnmergedTree = true).performClick(); compose.waitForIdle()
        assertTrue(there("Paste AI Log") && there("What Fits Today"))
    }

    @Test fun `every nutrient is always listed, and each opens its meals and foods`() {
        val dao = database(app).food()
        runBlocking { dao.deleteEntries(dao.entriesSince("")) }
        var day by mutableStateOf(today)
        compose.setContent { AppTheme { SectionScreen(Section.NUTRITION, testWorld(app, t = t), day, { day = it }) {} } }
        fun tab(x: NutritionTab) { compose.runOnIdle { NutritionView.tab = x }; compose.waitForIdle() }
        tab(NutritionTab.NUTRIENTS)
        val rows = listOf("Protein", "Carbs", "Fat") + Nutrient.entries.filter { nutrientGoals(app).getValue(it).shown }.map { it.label }
        for (x in rows) assertTrue("$x on an empty day", there(x))
        tab(NutritionTab.CALORIES); assertTrue(there("Nothing logged on this day.")); tab(NutritionTab.MACROS); assertTrue(there("Nothing logged on this day."))
        runBlocking { dao.log(listOf(entryOf(rice, 200.0, FoodUnit.GRAM, "$today", Meal.Lunch, 1), entryOf(egg, 100.0, FoodUnit.GRAM, "$today", Meal.Breakfast, 2))) }
        compose.waitUntil(5000) { !there("Nothing logged on this day.") }
        assertTrue(there("Protein by Meal") && there("Highest in Protein"))
        compose.onNodeWithText("Fat (11 g)", useUnmergedTree = true).performClick(); compose.waitForIdle(); assertTrue("the legend picks what the card is about", there("Highest in Fat"))
        tab(NutritionTab.NUTRIENTS)
        for (x in rows) assertTrue("$x with foods", there(x))
        compose.onNodeWithText("Fiber", useUnmergedTree = true).performScrollTo().performClick(); compose.waitForIdle()
        assertTrue(there("Highest in Fiber") && there("Lunch") && there("Rice") && there("1 of 2 foods list it, so there's probably more."))
        compose.onNodeWithText("Close").performClick(); compose.waitForIdle()
        compose.onNodeWithText("Zinc", useUnmergedTree = true).performScrollTo().performClick(); compose.waitForIdle()
        assertTrue("an unknown is not called a zero", there("None of these foods lists it, so the real number isn't known."))
        compose.onNodeWithText("Close").performClick(); compose.waitForIdle()
        runBlocking { dao.deleteEntries(dao.entriesSince("")) }
    }

    @Test fun `one control picks a day, a week or a date`() {
        var day by mutableStateOf(today); var week by mutableStateOf(false)
        compose.setContent { AppTheme { SpanBar(day, week, 7, { week = it }) { day = it } } }
        assertTrue("only the day itself, and not the word for it", there("Today") && !there("Day"))
        compose.onNodeWithContentDescription("Previous day", useUnmergedTree = true).performClick(); compose.waitForIdle(); assertEquals(today.minusDays(1), day)
        compose.onNodeWithText("Yesterday", useUnmergedTree = true).performClick(); compose.waitForIdle()
        for (x in listOf("Day", "Week", "Go to Today", "Pick Date…")) assertTrue(x, there(x))
        compose.onNodeWithText("Week", useUnmergedTree = true).performClick(); compose.waitForIdle(); assertTrue(week)
        compose.onNodeWithContentDescription("Previous week", useUnmergedTree = true).performClick(); compose.waitForIdle(); assertEquals(today.minusDays(8), day)
        compose.onNodeWithText(weekName(startOfWeek(day)), useUnmergedTree = true).performClick(); compose.waitForIdle()
        compose.onNodeWithText("Go to This Week", useUnmergedTree = true).performClick(); compose.waitForIdle(); assertEquals(today, day)
    }

    @Test fun `a week says its name, and only an older one its days`() {
        val now = startOfWeek(today)
        assertEquals(listOf("This Week", "Last Week"), listOf(now, now.minusWeeks(1)).map(::weekName)); assertEquals(weekRange(now.minusWeeks(2)), weekName(now.minusWeeks(2)))
    }

    @Test fun `a tap on a bar shows its exact number, and another one lets go`() {
        val bars = listOf("Monday" to 1742.0, "Tuesday" to 0.0, "Average" to 1742.0).map { (n, x) -> WeekBarData(n.take(1), listOf(x * 0.4 to Teal, x * 0.6 to Pink), if (x > 0) "1,742 kcal" else "Nothing logged", if (x > 0) "P 120  C 180  F 43 g" else null, "$n, $x") }
        var of by mutableStateOf(1)
        for (look in listOf(AppTemplate.GTA6, AppTemplate.LIQUID_GLASS)) {
            runBlocking { lookStore(app).setTemplate(look) }
            if (look == AppTemplate.GTA6) compose.setContent { AppTheme { WeekChart(bars, of, 1800.0) } }
            compose.waitUntil(5_000) { Look.now.template == look }
            assertFalse("nothing is chosen at first", there("1,742 kcal"))
            compose.onNodeWithContentDescription("Monday", substring = true).performClick(); compose.waitForIdle(); assertTrue(there("1,742 kcal") && there("P 120  C 180  F 43 g")); compose.onNodeWithContentDescription("Monday", substring = true).assertIsSelected()
            compose.onNodeWithContentDescription("Tuesday", substring = true).performClick(); compose.waitForIdle(); assertTrue("a day without food says so", there("Nothing logged")); compose.onNodeWithContentDescription("Monday", substring = true).assertIsNotSelected()
            compose.onNodeWithContentDescription("Average", substring = true).performClick(); compose.waitForIdle(); assertTrue(there("1,742 kcal"))
            compose.onNodeWithContentDescription("Average", substring = true).performClick(); compose.waitForIdle(); assertFalse("the same bar again", there("1,742 kcal"))
            compose.onNodeWithContentDescription("Monday", substring = true).performClick(); compose.waitForIdle(); compose.runOnIdle { of++ }; compose.waitForIdle(); assertFalse("another week starts without a choice", there("1,742 kcal"))
        }
        runBlocking { lookStore(app).setTemplate(AppTemplate.GTA6) }
    }

    @Test fun `the background only looks when it was asked to, and with live data`() {
        prefs(app).edit().putBoolean("live", false).putBoolean("hc_background", true).commit(); assertFalse(BackgroundSync.on(app))
        prefs(app).edit().putBoolean("live", true).commit(); assertTrue(BackgroundSync.on(app)); prefs(app).edit().remove("live").remove("hc_background").commit(); assertFalse(BackgroundSync.on(app))
        assertNull(SyncLog.lookedAt(app)); SyncLog.asked(app, "abc"); assertEquals("abc", SyncLog.place(app)); assertNotNull(SyncLog.lookedAt(app)); SyncLog.asked(app, null); assertEquals("news isn't skipped", "abc", SyncLog.place(app))
    }
}
