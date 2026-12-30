package com.example.fitdash

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What keeps the app opening, whatever it finds, and the rules for RingConn and for the order of sets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SafetyTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    @get:Rule(order = 0) val stage = object : TestWatcher() {
        override fun starting(description: Description) { ApplicationProvider.getApplicationContext<Application>().let { shadowOf(it.packageManager).addActivityIfNotPresent(ComponentName(it.packageName, ComponentActivity::class.java.name)) } }
    }
    @get:Rule(order = 1) val compose = createComposeRule()
    private val t = Targets(170.0, 4, 6500, 480, 1700, 150, 150, 60, 5.0, 90, goalWeight = 165.0, goalFat = 15.0)
    private val today = "${LocalDate.now()}"

    @After fun tidy() { Look.show(Night); Crashes.safe = false; Crashes.clear(app); Crashes.tryAgain(app); prefs(app).edit().clear().commit() }

    // ---- Crashes ----

    @Test fun `a trace is cut to what matters, with every cause`() {
        val long = "java.lang.RuntimeException: Unable to start\n" + List(80) { "\tat android.A$it" }.joinToString("\n") + "\nCaused by: java.lang.IllegalStateException: Migration didn't properly handle\n" + List(60) { "\tat com.example.fitdash.B$it" }.joinToString("\n")
        val short = shortTrace(long)
        assertTrue(short.startsWith("java.lang.RuntimeException")); assertTrue("Caused by: java.lang.IllegalStateException" in short); assertTrue("fitdash.B5" in short); assertFalse("fitdash.B40" in short); assertTrue(short.lines().size < 60)
    }

    @Test fun `failing to open twice in ten minutes is enough, and once right after an update`() {
        val now = 1_000_000_000L; val minute = 60_000L
        assertFalse(keepsFailing(emptyList(), now, false)); assertTrue(keepsFailing(listOf(now - minute), now, false)); assertFalse(keepsFailing(listOf(now - minute), now, true)); assertTrue(keepsFailing(listOf(now - 2 * minute, now - minute), now, true))
        assertFalse("long ago", keepsFailing(listOf(now - 30 * minute, now - 20 * minute), now, false)); assertFalse("a clock that was set back", keepsFailing(listOf(now + minute, now + minute), now, true))
    }

    @Test fun `what went wrong is written down and can be copied`() {
        Crashes.note(app, "The data couldn't be opened", IllegalStateException("Migration didn't properly handle: SavedRecipe"))
        val n = Crashes.all(app).single(); assertEquals("The data couldn't be opened", n.title); assertFalse(n.closed)
        Crashes.text(app).let { x -> for (part in listOf("FitDash ", "Android 14 (34)", "java.lang.IllegalStateException: Migration", "SafetyTest")) assertTrue("$part in $x", part in x) }
        repeat(10) { Crashes.note(app, "Again", RuntimeException("$it")); Thread.sleep(3) }; assertTrue("only the latest are kept", Crashes.all(app).size <= 6)
        var ran = false; Crashes.guard(app, "Widgets") { error("no") }; Crashes.guard(app, "Alarms") { ran = true }; assertTrue(ran); assertEquals("Widgets didn't start", Crashes.all(app).first().title)
        Crashes.clear(app); assertTrue(Crashes.all(app).isEmpty())
    }

    @Test fun `the plain page opens without anything else of the app`() {
        val page = Robolectric.buildActivity(RecoveryActivity::class.java).setup().get()
        fun words(v: android.view.View): List<String> = if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { words(v.getChildAt(it)) } else listOfNotNull((v as? android.widget.TextView)?.text?.toString())
        words(page.window.decorView).let { w -> for (x in listOf("FitDash couldn't open", "Try Again", "Open in Safe Mode", "Copy Crash Log", "Save a Backup", "Get the Latest Version")) assertTrue("$x in $w", x in w) }
        val data = Robolectric.buildActivity(RecoveryActivity::class.java, android.content.Intent().putExtra(RecoveryActivity.DATA, true)).setup().get()
        words(data.window.decorView).let { w -> assertTrue("$w", "FitDash can't read your data" in w && "Save a Copy of My Data" in w && "Open in Safe Mode" !in w) }
    }

    @Test fun `a setting of the wrong kind is read as well as it can be`() {
        val raw = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        raw.edit().putString("rest", "120").putInt("goal", 7).putLong("height", 70).putString("live", "true").putBoolean("name", true).putFloat("inc", 2.5f).putString("odd", "x").commit()
        val p = prefs(app)
        assertEquals(120, p.getInt("rest", 90)); assertEquals("7", p.getString("goal", null)); assertEquals(70f, p.getFloat("height", 0f), 0f); assertTrue(p.getBoolean("live", false)); assertEquals("true", p.getString("name", null)); assertEquals(2, p.getInt("inc", 0)); assertEquals(5, p.getInt("odd", 5))
        assertEquals("the same settings are equal, or every screen would read them again and again", prefs(app), prefs(app))
    }

    @Test fun `a damaged data file is kept before Android starts a new one`() {
        app.deleteDatabase("bad.db")
        val f = app.getDatabasePath("bad.db").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(8192) { (it * 31 % 251).toByte() }) }
        val kept = java.io.File(app.getDatabasePath(DB_FILE).parentFile, "damaged-bad.db").apply { delete() }
        val db = openDatabase(app, "bad.db")
        val opened = runBlocking { attempt { db.sets().snapshot() } }
        assertTrue("a copy is there: ${opened.exceptionOrNull()}", kept.exists() && kept.length() == 8192L)
        db.close(); kept.delete(); app.deleteDatabase("bad.db"); assertFalse(f.exists())
    }

    // ---- The order of sets ----

    private fun set(id: Long, weight: Double, warm: Boolean = false, reps: Int = 5) = SetEntry(id = id, date = today, exercise = "Hack Squat", category = "Legs", weight = weight, reps = reps, warmup = warm, notes = "n$weight")

    @Test fun `sets trade places and take everything with them`() {
        val a = set(11, 45.0, true); val b = set(12, 185.0); val c = set(20, 190.0)
        assertEquals(listOf("W", "1", "2"), setNumbers(listOf(a, b, c))); assertEquals(listOf("1", "W", "2"), setNumbers(listOf(b, a, c)))
        val moved = rearranged(listOf(a, c, b)); assertEquals(listOf(12L to 190.0, 20L to 185.0), moved.map { it.id to it.weight }); assertEquals("n190.0", moved[0].notes)
        assertTrue("nothing moved, nothing written", rearranged(listOf(a, b, c)).isEmpty())
        val dao = database(app).sets()
        runBlocking {
            dao.delete(dao.snapshot()); dao.insert(listOf(set(0, 45.0, true), set(0, 185.0), set(0, 190.0), set(0, 195.0)))
            val ids = dao.day(today).map { it.id }
            dao.arrangeSets(today, listOf(ids[0], ids[3], ids[1], ids[2]))
            assertEquals(listOf(45.0, 195.0, 185.0, 190.0), dao.day(today).map { it.weight }); assertEquals(ids, dao.day(today).map { it.id }); assertEquals(listOf(true, false, false, false), dao.day(today).map { it.warmup })
            dao.arrangeSets(today, listOf(ids[0], 9999L)); assertEquals("one that's gone changes nothing", listOf(45.0, 195.0, 185.0, 190.0), dao.day(today).map { it.weight })
            dao.delete(dao.snapshot())
        }
    }

    @Test fun `an exercise shows what it works, where you stand and its sets, in every template`() {
        val dao = database(app).sets()
        val before = "${LocalDate.now().minusDays(3)}"
        val sets = listOf(set(1, 45.0, true).copy(date = before), set(2, 315.0, true, 1).copy(date = before), set(3, 205.0).copy(date = before), set(4, 185.0, reps = 8).copy(date = before), set(5, 45.0, true, 10), set(6, 190.0, reps = 6), set(7, 195.0).copy(done = false))
        var template by mutableStateOf(AppTemplate.GTA6)
        compose.setContent { key(template) { AppTheme { TrainingScreen(dao, sets, Lift("Hack Squat", "Legs", false), null, LocalDate.now(), emptySet(), t, emptyList(), Movements(), {}) {} } } }
        for (x in AppTemplate.entries) {
            runBlocking { lookStore(app).setTemplate(x) }; compose.runOnIdle { template = x }; compose.waitForIdle()
            // With sets there, it's small at first
            compose.onNodeWithText("Best 205 lbs × 5", substring = true, useUnmergedTree = true).assertExists(); compose.onNodeWithContentDescription("Show more", useUnmergedTree = true).performClick()
            for (word in listOf("Quads", "Best", "Est. 1RM", "Records", "Plates", "Muscles", "W", "1", "2")) assertTrue("$word in $x", compose.onAllNodesWithText(word, substring = word == "Quads", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertEquals("a heavy warm-up is no best in $x", 1, compose.onAllNodesWithText("205 lbs × 5", useUnmergedTree = true).fetchSemanticsNodes().size)
            compose.onNodeWithText("205 × 5, 185 × 8", useUnmergedTree = true).assertExists()
            compose.onAllNodesWithContentDescription("Rest after", substring = true, useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodesWithText("315 lbs × 1", useUnmergedTree = true).assertCountEquals(0)
        }
        compose.onNodeWithText("190 lbs × 6").performScrollTo().performClick(); compose.onNodeWithText("Update").assertExists(); compose.onNodeWithContentDescription("Move down").assertExists()
        runBlocking { lookStore(app).setTemplate(AppTemplate.GTA6) }
    }

    // ---- RingConn ----

    @Test fun `each day is from one app, and the one you put first wins where it has something`() {
        val nights = mapOf("fitbit" to 420L, RINGCONN.pkg to 400L)
        assertEquals("the longer night", 420L, oneApp(nights, null) { it }); assertEquals(400L, oneApp(nights, RINGCONN.pkg) { it }); assertEquals("a night the ring missed", 420L, oneApp(nights + (RINGCONN.pkg to 0L), RINGCONN.pkg) { it }); assertNull(oneApp(emptyMap<String, Long>(), null) { it })
        val steps = mapOf("fitbit" to 9000, RINGCONN.pkg to 7000)
        assertEquals(9000 to null, pickSteps(9000, steps)); assertEquals(7000 to RINGCONN.pkg, pickSteps(9000, steps, RINGCONN.pkg)); assertEquals(9000 to null, pickSteps(9000, mapOf("fitbit" to 9000), RINGCONN.pkg))
    }

    @Test fun `putting RingConn first puts Health Connect first, because that's how it gets here`() {
        assertNull(HealthSources.firstApp(app, HealthKind.SLEEP))
        HealthSources.choose(app, HealthKind.SLEEP, RINGCONN.id)
        assertEquals("com.gdjztech.ringconn", HealthSources.firstApp(app, HealthKind.SLEEP)); assertEquals(HealthConnectSource.id, HealthSources.order(app, HealthKind.SLEEP).first()); assertNull(HealthSources.firstApp(app, HealthKind.STEPS))
        HealthSources.choose(app, HealthKind.SLEEP, "google_health"); assertNull(HealthSources.firstApp(app, HealthKind.SLEEP))
        HealthSources.unchoose(app, HealthKind.SLEEP); assertNull(HealthSources.chosen(app, HealthKind.SLEEP))
    }

    @Test fun `the new pages open and say what's true`() {
        var page by mutableStateOf(0)
        compose.setContent { AppTheme { Column(Modifier.verticalScroll(rememberScrollState())) { when (page) { 0 -> RingConnPage(emptySet(), 0, {}) {}; else -> CrashLogPage() } } } }
        compose.onNode(hasText("Nothing from RingConn yet") or hasText("Health Connect isn't available on this phone")).assertExists(); compose.onNodeWithText("stay in RingConn", substring = true).assertExists(); compose.onNodeWithText("Open RingConn").assertExists()
        compose.onNodeWithText("Type In a Reading").performScrollTo().performClick(); compose.onNodeWithText("Heart Rate Variability (ms)", useUnmergedTree = true).assertExists()
        Crashes.note(app, "Widgets didn't start", IllegalStateException("Made up"))
        compose.runOnIdle { page = 1 }
        compose.onNodeWithText("Widgets didn't start").performClick(); compose.onNodeWithText("Made up", substring = true).assertExists(); compose.onNodeWithText("Copy Crash Log").assertExists()
        assertTrue(SettingsPage.CRASHES in findSettings("crash")); assertTrue(SettingsPage.RINGCONN in findSettings("ring"))
    }
}
