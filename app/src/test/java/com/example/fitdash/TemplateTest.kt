package com.example.fitdash

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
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

/** The real picker and the real macros on screen, switched by tapping. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TemplateTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    @get:Rule(order = 0) val stage = object : TestWatcher() {
        override fun starting(description: Description) { ApplicationProvider.getApplicationContext<Application>().let { shadowOf(it.packageManager).addActivityIfNotPresent(ComponentName(it.packageName, ComponentActivity::class.java.name)) } }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun `tapping a template or the arrows changes the screen without a restart`() {
        val store = lookStore(app)
        runBlocking { store.setTemplate(AppTemplate.GTA6); store.setMacroMode(MacroMode.GOAL) }
        compose.setContent { AppTheme { Column(Modifier.verticalScroll(rememberScrollState())) { AppearancePicker(); MacroSection(185.0, 127.0, 77.0, targetsOf(162, 153, 60), wide = true) } } }
        assertEquals(Night, Look.now)
        compose.onNodeWithText("Faithful dark palette").assertExists(); compose.onNodeWithText("Light").assertIsNotEnabled(); compose.onNodeWithContentDescription("Ocean colors").performScrollTo().performClick(); compose.waitUntil(5_000) { Look.now != Night }
        assertTrue("the signature look takes other colors and stays what it is", Look.now.signature && Look.now.dark && Look.now.card == Night.card)

        compose.onNodeWithText("Swiss Editorial").performScrollTo().performClick()
        compose.waitUntil(5_000) { Look.now.template == AppTemplate.SWISS }
        compose.onNodeWithText("Light").performScrollTo().performClick(); compose.waitUntil(5_000) { !Look.now.dark }
        compose.onNodeWithContentDescription("Sunset colors").performScrollTo().performClick()
        fun sunset(t: AppTemplate) = palette(Appearance(t, ThemeMode.LIGHT, palette = PalettePreset.SUNSET), false)
        compose.waitUntil(5_000) { Look.now == sunset(AppTemplate.SWISS) }
        compose.onNodeWithText("Liquid Glass").performScrollTo().performClick(); compose.waitUntil(5_000) { Look.now.glass }
        compose.waitUntil(5_000) { Look.now == sunset(AppTemplate.LIQUID_GLASS) }
        compose.onNodeWithContentDescription("Original colors").performScrollTo().performClick(); compose.waitUntil(5_000) { Look.now == palette(Appearance(AppTemplate.LIQUID_GLASS, ThemeMode.LIGHT), false) }

        compose.onNodeWithText("185 g / 162").assertExists()
        compose.onNodeWithContentDescription("Show Remaining").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { store.macroMode.first() } == MacroMode.LEFT }
        compose.onNodeWithText("23 g over").assertExists(); compose.onNodeWithText("26 g left").assertExists()
        compose.onNodeWithContentDescription("Show Percent Share").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { store.macroMode.first() } == MacroMode.SHARE }
        compose.onNodeWithText("Protein • 38%").assertExists(); compose.onNodeWithContentDescription("Carbs 26%, Fat 36%, Protein 38%").assertExists()

        compose.onNodeWithText("GTA 6").performScrollTo().performClick(); compose.waitUntil(5_000) { Look.now == Night }
    }

    @Test fun `Material You takes the wallpaper's colors until you pick others`() {
        val store = lookStore(app)
        runBlocking { store.setTemplate(AppTemplate.LIQUID_GLASS); store.setPalette(null); store.setMode(ThemeMode.LIGHT) }
        compose.setContent { AppTheme { Column(Modifier.verticalScroll(rememberScrollState())) { AppearancePicker() } } }
        compose.onNodeWithText("Material You").performScrollTo().performClick(); compose.waitUntil(5_000) { Look.now.you }
        assertTrue("Android 14 has colors to give", Wallpaper.there); assertEquals(Wallpaper.roles(false)!!.surface, Look.now.bg)
        compose.onNodeWithContentDescription("Wallpaper colors").performScrollTo().assertExists(); compose.onNodeWithContentDescription("Forest colors").performScrollTo().performClick()
        compose.waitUntil(5_000) { Look.now.bg == rolesFrom(PalettePreset.FOREST.accent, false).surface }
        compose.onNodeWithText("Dark").performScrollTo().performClick(); compose.waitUntil(5_000) { Look.now.dark && Look.now.you }
        compose.onNodeWithContentDescription("Wallpaper colors").performScrollTo().performClick(); compose.waitUntil(5_000) { Look.now.bg == Wallpaper.roles(true)!!.surface }
        runBlocking { store.setTemplate(AppTemplate.GTA6); store.setMode(ThemeMode.SYSTEM) }
    }

    @Test fun `a dialog says Cancel and Save in every look, and asks before something is lost`() {
        var asked by mutableStateOf(0); val done = mutableListOf<String>()
        compose.setContent { AppTheme {
            if (asked == 1) Panel("Log Weight", { asked = 0 }, listOf("Cancel" to { asked = 0 }, "Delete" to { done += "deleted" }, "Save" to { done += "saved"; asked = 0 })) { MainButton("Inside") { done += "inside" } }
            if (asked == 2) ConfirmPanel("Delete it?", "It's gone then.", "Delete", { asked = 0 }) { done += "confirmed" }
            if (asked == 3) Panel("Read Only", { asked = 0 }) { MainButton("Inside") { } }
        } }
        for (t in AppTemplate.entries) {
            runBlocking { lookStore(app).setTemplate(t) }; compose.waitUntil(5_000) { Look.now.template == t }; done.clear()
            compose.runOnIdle { asked = 1 }; compose.waitForIdle()
            compose.onNodeWithText("Inside").performClick(); compose.onNodeWithText("Delete").performClick(); compose.onNodeWithText("Save").performClick()
            compose.waitUntil(5_000) { asked == 0 }; assertEquals("$t", listOf("inside", "deleted", "saved"), done.toList())
            compose.runOnIdle { asked = 2 }; compose.waitForIdle(); compose.onNodeWithText("It's gone then.").assertExists(); compose.onNodeWithText("Delete").performClick()
            compose.waitUntil(5_000) { asked == 0 }; assertEquals("$t", "confirmed", done.last())
            compose.runOnIdle { asked = 3 }; compose.waitForIdle()
            // A cross on an iPhone, and the word in the others
            if (t == AppTemplate.LIQUID_GLASS) compose.onNodeWithContentDescription("Close", useUnmergedTree = true).performClick() else compose.onNodeWithText("Close").performClick()
            compose.waitUntil(5_000) { asked == 0 }
        }
        runBlocking { lookStore(app).setTemplate(AppTemplate.GTA6) }
    }

    @Test fun `a sheet is pulled down by its title, and a nudge lets it come back`() {
        var open by mutableStateOf(false)
        compose.setContent { AppTheme { if (open) Panel("Log Weight", { open = false }, sheet = true) { MainButton("Inside") { } } } }
        fun pull(steps: Int, each: Float) { compose.onNodeWithText("Log Weight").performTouchInput { down(center); repeat(steps) { moveBy(Offset(0f, each)); advanceEventTime(30) }; advanceEventTime(300); up() }; compose.waitForIdle() }
        for (t in listOf(AppTemplate.LIQUID_GLASS, AppTemplate.MATERIAL_YOU)) {
            runBlocking { lookStore(app).setTemplate(t) }; compose.waitUntil(5_000) { Look.now.template == t }
            compose.runOnIdle { open = true }; compose.waitForIdle()
            pull(4, 10f); assertTrue("$t, a nudge", open)
            pull(10, 40f); compose.waitUntil(5_000) { !open }
            compose.runOnIdle { open = true }; compose.waitForIdle()
            // A slow phone sees one step, or only where the finger left
            compose.onNodeWithText("Log Weight").performTouchInput { down(center); moveBy(Offset(0f, 60f)); updatePointerBy(0, Offset(0f, 340f)); advanceEventTime(300); up() }
            compose.waitUntil(5_000) { !open }
        }
        runBlocking { lookStore(app).setTemplate(AppTemplate.GTA6) }
    }

    @Test fun `a row is deleted by a long swipe, and by the button of a short one`() {
        var gone = 0
        runBlocking { lookStore(app).setTemplate(AppTemplate.LIQUID_GLASS) }
        compose.setContent { AppTheme { Box(Modifier.size(300.dp, 60.dp)) { SwipeAway("set 1", Modifier.testTag("row"), { gone++ }) { Box(Modifier.size(300.dp, 60.dp)) } } } }
        fun swipe(share: Float) = compose.onNodeWithTag("row").performTouchInput { down(Offset(width * 0.95f, height / 2f)); repeat(10) { moveBy(Offset(-width * share / 10, 0f)); advanceEventTime(40) }; advanceEventTime(400); up() }
        swipe(0.12f); compose.waitForIdle(); assertEquals("a nudge does nothing", 0, gone); compose.onNodeWithContentDescription("Delete set 1", useUnmergedTree = true).assertDoesNotExist()
        swipe(0.35f); compose.waitForIdle(); assertEquals(0, gone); compose.onNodeWithContentDescription("Delete set 1", useUnmergedTree = true).performClick(); assertEquals("the button", 1, gone)
        swipe(0.7f); compose.waitUntil(5_000) { gone == 2 }
        // A slow phone sees how it begins, and then only where the finger left
        compose.onNodeWithTag("row").performTouchInput { down(Offset(width * 0.95f, height / 2f)); moveBy(Offset(-width * 0.12f, 0f)); updatePointerBy(0, Offset(-width * 0.58f, 0f)); advanceEventTime(300); up() }
        compose.waitUntil(5_000) { gone == 3 }
        runBlocking { lookStore(app).setTemplate(AppTemplate.GTA6) }
    }

    @Test fun `the lens follows a finger to the nearest tab, and a tap works as before`() {
        val opened = mutableListOf<Pair<Tab, Boolean>>()
        runBlocking { lookStore(app).setTemplate(AppTemplate.LIQUID_GLASS) }
        compose.setContent { AppTheme {
            var tab by remember { mutableStateOf(Tab.HOME) }
            val scope = rememberCoroutineScope()
            val lens = remember { Lens(0, scope) }
            LaunchedEffect(lens) { lens.hover() }
            Box(Modifier.size(350.dp, 62.dp).testTag("bar")) { LensTabs(tab, lens, 350.dp) { t, again -> opened += t to again; tab = t } }
        } }
        // From the middle of Home to a little short of Progress, in steps like a real finger
        compose.onNodeWithTag("bar").performTouchInput { down(Offset(width * 0.1f, height / 2f)); repeat(11) { moveBy(Offset(width * 0.05f, 0f)) } }
        assertTrue("nothing opens before it's let go", opened.isEmpty())
        compose.onNodeWithTag("bar").performTouchInput { up() }
        compose.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(listOf(Tab.PROGRESS to false), opened)
        compose.onNodeWithText("Food").performClick()
        compose.waitUntil(5_000) { opened.size == 2 }
        assertEquals(Tab.FOOD to false, opened.last())
        compose.onNodeWithText("Food").performClick()
        compose.waitUntil(5_000) { opened.size == 3 }
        assertEquals("tapping the open tab again says so", Tab.FOOD to true, opened.last())
    }

    @Test fun `cards fold at their top part in the signature look, and their buttons still work`() {
        var open by mutableStateOf(true); var flips = 0; var standards = 0; var log = 0; var doubles = 0; var progress = 0
        runBlocking { lookStore(app).setTemplate(AppTemplate.GTA6) }
        compose.setContent { AppTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
            val folds = Look.now.signature
            StatCard("Strength", "2/4 workouts this week", "Novice • Level 2/5", Pink, 2f, Glyph.Heart, null, {}, if (folds) Fold(open) { flips++; open = !open } else null, { doubles++ }, info = { standards++ }, chip = true, way = "45% to Intermediate") {
                MainButton("Open Workout Log") { log++ }
            }
            NavCard(Ico.Trend, "Progress", "Trends & Body Composition") { progress++ }
        } } }
        compose.waitUntil(5_000) { Look.now.signature }
        compose.onNodeWithText("Open Workout Log").performClick(); compose.onNodeWithText("Novice • Level 2/5").performClick()
        compose.onNodeWithText("45% to Intermediate", useUnmergedTree = true).assertExists(); compose.onNodeWithContentDescription("Strength, 45% to Intermediate", useUnmergedTree = true).assertExists()
        assertEquals("the buttons do their own thing", listOf(1, 1, 0), listOf(log, standards, flips))
        compose.onNodeWithContentDescription("Collapse Strength", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Open Workout Log").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("Expand Strength", useUnmergedTree = true).assertExists()
        // Long enough after the last tap not to be a double tap
        Thread.sleep(320); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        compose.onNodeWithText("2/4 workouts this week", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Open Workout Log").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(true, 2, 0), listOf(open, flips, doubles))
        compose.onNodeWithText("Trends & Body Composition", useUnmergedTree = true).performScrollTo().performClick(); assertEquals(1, progress)

        runBlocking { lookStore(app).setTemplate(AppTemplate.SWISS) }
        compose.waitUntil(5_000) { !Look.now.signature }
        compose.onNodeWithContentDescription("Collapse Strength", useUnmergedTree = true).assertDoesNotExist(); compose.onNodeWithText("Open Workout Log").assertExists()
        assertEquals(setOf(1, 3), foldedCards("1,3")); assertEquals(setOf(0), foldedCards(" 0,99,x")); assertTrue(foldedCards(null).isEmpty() && foldedCards("").isEmpty())
    }

    @Test fun `weighed bones don't come off twice, and leftovers do come off`() {
        var item by mutableStateOf(MealItem(0, "Chicken Wings", MealPart.MEAT, 280.0, Macros(450.0, 50.0, 5.0, 25.0), Confidence.High, inedible = 80.0))
        var again: Waste? = null
        compose.setContent { AppTheme { Column(Modifier.verticalScroll(rememberScrollState())) { WasteSection(item.grams, item.macros, item.left, { item = item.leaving(it) }, ai = true, said = item.name, again = { again = it }) { } } } }
        compose.onNodeWithText("Adjust Leftovers / Bones").performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("80")
        compose.onNodeWithText("280 g − 80 g bones = 200 g eaten").performScrollTo().assertExists(); compose.onNodeWithText("450 kcal, P 50 g, C 5 g, F 25 g").assertExists()
        compose.onNodeWithText("so those don't come off twice", substring = true).assertExists()
        compose.onNodeWithText("Uneaten Food").performScrollTo().performClick()
        compose.onNodeWithText("280 g − 80 g bones − 80 g leftovers = 120 g eaten").performScrollTo().assertExists(); assertEquals(270.0, item.eaten.kcal, 1e-9)
        compose.onNodeWithText("Both").performScrollTo().performClick(); assertEquals(450.0, item.eaten.kcal, 1e-9)
        compose.onNodeWithText("Re-estimate with AI").performScrollTo().performClick(); assertEquals(Waste(80.0, null, 280.0, WasteKind.BOTH, 80.0), again)
    }

    @Test fun `an older estimate asks whether the bones are in its numbers`() {
        var item by mutableStateOf(MealItem(0, "Chicken Wings", MealPart.MEAT, 280.0, Macros(450.0, 50.0, 5.0, 25.0), Confidence.High))
        compose.setContent { AppTheme { Column(Modifier.verticalScroll(rememberScrollState())) { WasteSection(item.grams, item.macros, item.left, { item = item.leaving(it) }, ai = true, said = "Chicken Wings. has bones and skin") { } } } }
        compose.onNodeWithText("Adjust Leftovers / Bones").performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("80")
        compose.waitForIdle(); assertEquals("the note said so", 450.0, item.eaten.kcal, 1e-9)
        compose.onNodeWithText("The calories already leave the bones out").performScrollTo().performClick(); compose.waitForIdle(); assertEquals("they don't after all", 450.0 * 200 / 280, item.eaten.kcal, 1e-9)
    }

    @Test fun `every step of the effort scale is explained where it's picked`() {
        var rpe by mutableStateOf<Double?>(null)
        compose.setContent { AppTheme { Column(Modifier.verticalScroll(rememberScrollState())) { EffortPicker(rpe) { rpe = it } } } }
        compose.onNodeWithText("Tap to rate how hard it was").performClick()
        for (e in efforts) compose.onNodeWithText(effortWords(e), useUnmergedTree = true).assertExists()
        compose.onNodeWithText("2 more reps were possible", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitForIdle(); assertEquals(8.0, rpe!!, 0.0); compose.onNodeWithText("1 more rep was possible", useUnmergedTree = true).assertDoesNotExist()
        assertEquals("no two steps say the same", efforts.size, efforts.map { effortWords(it) }.distinct().size); assertEquals(effortWords(6.0), effortWords(6.5)); assertEquals(effortWords(4.0), effortWords(1.0))
    }

    @Test fun `the setup guide offers every look, and one tap changes the whole app`() {
        runBlocking { lookStore(app).setTemplate(AppTemplate.GTA6) }
        compose.setContent { AppTheme { Column(Modifier.verticalScroll(rememberScrollState())) { LookStep() } } }
        compose.onNodeWithText("Choose Your Look").assertExists(); compose.onNodeWithText("Settings under Appearance", substring = true).assertExists()
        for (t in AppTemplate.entries) compose.onNodeWithText(t.label, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Liquid Glass").performScrollTo().performClick(); compose.waitUntil(5_000) { Look.now.glass }
        compose.onNodeWithText("Dark").performScrollTo().performClick(); compose.waitUntil(5_000) { Look.now.dark }
        assertEquals(listOf(SetupStep.BACKUP, SetupStep.PROFILE, SetupStep.LOOK), SetupStep.entries.take(3)); assertEquals(7, SETUP_STEPS)
        runBlocking { lookStore(app).setMode(ThemeMode.SYSTEM); lookStore(app).setTemplate(AppTemplate.GTA6) }
    }

    private fun targetsOf(protein: Int, carbs: Int, fat: Int) = Targets(170.0, 4, 6500, 480, 1700, protein, carbs, fat, 5.0, 90)
}
