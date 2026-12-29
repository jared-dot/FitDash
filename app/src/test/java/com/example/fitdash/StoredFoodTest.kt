package com.example.fitdash

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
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

/** The real database and the real sheet, from what's typed to what's there after the app starts again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StoredFoodTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    // The screens under test need an activity to live in, and the app itself shouldn't ship one for that
    @get:Rule(order = 0) val stage = object : TestWatcher() {
        override fun starting(description: Description) { ApplicationProvider.getApplicationContext<Application>().let { shadowOf(it.packageManager).addActivityIfNotPresent(ComponentName(it.packageName, ComponentActivity::class.java.name)) } }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun open() = Room.databaseBuilder(app, Db::class.java, "test.db").allowMainThreadQueries().build()
    private var db: Db? = null
    /** Closes the database and opens it again, the way a restart does. */
    private fun reload(): FoodDao { db?.close(); return open().also { db = it }.food() }
    @After fun close() { db?.close(); app.deleteDatabase("test.db") }

    private val day = "2026-12-23"
    /** The sheet closes once it has saved. */
    @Volatile private var closed = false
    private val rice = FoodItem(name = "Cooked White Rice", source = FoodSource.LOCAL, kcal = 147.5, protein = 2.85, carbs = 33.35, fat = 0.25, mine = true, lastAmount = 2.0, lastUnit = FoodUnit.GRAM, lastUsed = 1, uses = 1)

    @Test fun `a recent food is added with the amount on screen`() {
        val dao = reload()
        assertEquals("it starts at last time's 2 g", 2.0 to FoodUnit.GRAM, rice.usual)
        compose.setContent { AppTheme { FoodSheet(rice, rice.usual, Meal.Lunch, "Add", { closed = true }) { _, a, u, m, _, _ -> dao.logFood(rice, a, u, day, m!!, 5); true } } }
        compose.onNode(hasSetTextAction() and hasText("2")).performTextReplacement("200")
        compose.onNodeWithText("295").assertExists()
        compose.onNodeWithText("Add").performClick()
        compose.waitUntil(10_000) { closed }
        val e = runBlocking { reload().entries(day).first() }.single()
        assertEquals(listOf("200 g", 200.0, 200.0, 200.0), listOf(e.amountText, e.amount, e.grams, e.originalGrams)); assertEquals(295.0, e.kcal, 1e-6); assertEquals(5.7, e.protein, 1e-6); assertEquals(66.7, e.carbs, 1e-6); assertEquals(0.5, e.fat, 1e-6)
        assertEquals("next time it starts at 200", 200.0, runBlocking { reload().foodsNow() }.single().lastAmount)
    }

    @Test fun `an edited amount is still there after a restart`() {
        val dao = reload()
        runBlocking { dao.log(listOf(entryOf(rice, 250.0, FoodUnit.GRAM, day, Meal.Lunch, 5).withWaste(30.0, "Leftover"), entryOf(rice, 100.0, FoodUnit.GRAM, day, Meal.Dinner, 6))) }
        val before = runBlocking { reload().entries(day).first() }.first()
        val now = db!!.food()
        compose.setContent { AppTheme { FoodSheet(foodOf(before), before.amount to before.unit, before.meal, "Save", { closed = true }, logged = before) { f, a, u, m, w, weighed -> now.updateEntry(before.edited(a, u, m!!, w, weighed, f)) == 1 } } }
        compose.onNode(hasSetTextAction() and hasText("250")).performTextReplacement("280")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(10_000) { closed }
        val (e, other) = runBlocking { reload().entries(day).first() }
        assertEquals(listOf(before.id, 5L, "280 g", 280.0, 30.0, "Leftover"), listOf(e.id, e.at, e.amountText, e.originalGrams, e.wasteGrams, e.wasteNote)); assertEquals(413.0, e.kcal, 1e-6); assertEquals(413.0 * 250 / 280, e.macros.kcal, 1e-6)
        assertEquals("the other one is left alone", 100.0, other.amount, 0.0)
        assertEquals("the day follows", 413.0 * 250 / 280 + 147.5, runBlocking { db!!.food().totalsNow() }.single().kcal, 1e-6)
    }

    @Test fun `pieces are counted, saved and still pieces after a restart`() {
        val dao = reload()
        val wontons = MealItem(0, "Wontons", MealPart.OTHER, 216.0, Macros(624.0, 24.0, 60.0, 32.0), Confidence.Medium, servings = listOf(Serving("pc", 18.0), Serving("plate", 216.0)), unit = FoodUnit.SERVING, counted = "pc")
        runBlocking { dao.log(mealEntries(listOf(wontons), FoodSource.OPENROUTER, day, Meal.Lunch, 5)) }
        val before = runBlocking { reload().entries(day).first() }.single()
        assertEquals(listOf("12 pcs (216 g)", "pc", 12.0), listOf(before.amountText, before.counted, before.amount))
        val now = db!!.food()
        compose.setContent { AppTheme { FoodSheet(foodOf(before), before.amount to before.unit, before.meal, "Save", { closed = true }, logged = before) { f, a, u, m, w, weighed -> now.updateEntry(before.edited(a, u, m!!, w, weighed, f)) == 1 } } }
        compose.onNode(hasSetTextAction() and hasText("12")).performTextReplacement("5")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(10_000) { closed }
        val e = runBlocking { reload().entries(day).first() }.single()
        assertEquals(listOf("5 pcs (90 g)", "pc", 5.0, before.servings), listOf(e.amountText, e.counted, e.amount, e.servings)); assertEquals(260.0, e.kcal, 1e-6); assertEquals("the day follows", 260.0, runBlocking { db!!.food().totalsNow() }.single().kcal, 1e-6)
    }

    @Test fun `servings persist too`() {
        val dao = reload()
        val whey = FoodItem(name = "Whey", source = FoodSource.LOCAL, kcal = 400.0, protein = 80.0, carbs = 8.0, fat = 6.0, servingGrams = 30.0, servingText = "1 scoop", mine = true)
        runBlocking { dao.log(listOf(entryOf(whey, 1.5, FoodUnit.SERVING, day, Meal.Snacks, 5))) }
        val e = runBlocking { dao.entries(day).first() }.single()
        assertEquals(1, runBlocking { dao.updateEntry(e.edited(2.0, FoodUnit.SERVING, e.meal, e.waste)) })
        val after = runBlocking { reload().entry(e.id) }!!
        assertEquals(2.0, after.amount, 0.0); assertEquals(60.0, after.originalGrams!!, 1e-9); assertEquals(240.0, after.kcal, 1e-6); assertEquals(48.0, after.protein, 1e-6); assertTrue(after.amountText, after.amountText.startsWith("2 × 1 scoop"))
        assertEquals("a row that's gone says so", 0, runBlocking { db!!.food().updateEntry(e.copy(id = 99)) })
    }

    @Test fun `a sheet that can't save stays open and says so`() {
        compose.setContent { AppTheme { FoodSheet(rice, rice.usual, Meal.Lunch, "Add", { closed = true }) { _, _, _, _, _, _ -> saved("a test") { error("disk full") } } } }
        compose.onNodeWithText("Add").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("couldn't be saved", substring = true).assertExists(); assertFalse(closed)
    }

    /** Room itself checks every column after an upgrade, and refuses to open the database if one is off. */
    @Test fun `earlier versions open with everything in them`() {
        val whole = listOf("originalGrams", "wasteGrams", "wasteNote", "localImageUri")
        // Version 7 is what 0.8.0 has. Version 8 was only in test builds, at first without the photo column.
        for ((version, columns) in listOf(7 to emptyList(), 8 to whole.take(3), 8 to whole, 9 to whole)) {
            app.deleteDatabase("old.db")
            openDatabase(app, "old.db").run { runBlocking { food().log(listOf(entryOf(rice, 280.0, FoodUnit.GRAM, day, Meal.Lunch, 5))) }; close() }
            android.database.sqlite.SQLiteDatabase.openDatabase(app.getDatabasePath("old.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use { old ->
                old.execSQL("ALTER TABLE FoodLogEntry RENAME TO Newer")
                old.execSQL(foodTables[1])
                versionEight.filter { step -> columns.any { "ADD COLUMN `$it`" in step } }.forEach { old.execSQL(it) }
                val kept = "id, date, meal, name, brand, source, foodId, recipeId, amount, unit, amountText, grams, kcal, protein, carbs, fat, note, at, run, basis, confidence" + columns.joinToString("") { ", $it" }
                old.execSQL("INSERT INTO FoodLogEntry ($kept) SELECT $kept FROM Newer"); old.execSQL("DROP TABLE Newer")
                if (columns.isNotEmpty()) old.execSQL("UPDATE FoodLogEntry SET wasteGrams = 30")
                old.version = version
            }
            val now = openDatabase(app, "old.db")
            val e = runBlocking { now.food().entries(day).first() }.single()
            assertEquals("from version $version with $columns", listOf("Cooked White Rice", 413.0, 280.0, if (columns.isEmpty()) 0.0 else 30.0), listOf(e.name, tenth(e.kcal), e.originalGrams, e.wasteGrams)); assertNull(e.localImageUri); assertEquals("nobody said anything about bones", listOf(null, null, null, null, null), listOf(e.inedibleGrams, e.wasteKind, e.mealNote, e.servings, e.counted))
            now.close()
        }
        app.deleteDatabase("old.db")
    }

    /** Those builds keep scans in pounds and call that version 10. Installed over one of them, 1.0.0 couldn't open the data: the sync failed first, and then the app closed. */
    @Test fun `data from a DEXA build opens, with its scans and everything else`() {
        app.deleteDatabase("dexa.db")
        openDatabase(app, "dexa.db").run { runBlocking { food().log(listOf(entryOf(rice, 280.0, FoodUnit.GRAM, day, Meal.Lunch, 5))) }; close() }
        val path = app.getDatabasePath("dexa.db").path
        android.database.sqlite.SQLiteDatabase.openDatabase(path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use { old ->
            old.execSQL("DROP TABLE BodyScan")
            old.execSQL("CREATE TABLE `BodyScan` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `totalWeightLbs` REAL, `leanSoftTissueLbs` REAL, `fatLbs` REAL, `boneLbs` REAL, `notes` TEXT NOT NULL, `oldFatPercent` REAL)")
            old.execSQL("INSERT INTO BodyScan VALUES (3, '2026-10-10', 152.6, 105.4, 42.4, 4.9, 'Rexall', NULL)")
            old.version = 10
        }
        val now = openDatabase(app, "dexa.db")
        val scan = runBlocking { now.sets().scanSnapshot() }.single()
        assertEquals(listOf("2026-10-10", 152.6, 27.8, 105.4, "Rexall"), listOf(scan.date, scan.weight, tenth(scan.fat), scan.lean, scan.notes))
        assertEquals("Cooked White Rice", runBlocking { now.food().entries(day).first() }.single().name)
        now.close()
        android.database.sqlite.SQLiteDatabase.openDatabase(path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { raw ->
            assertEquals(14, raw.version)
            // Bone and the exact pounds wait here for the next DEXA build
            raw.rawQuery("SELECT boneLbs FROM BodyScanInPounds WHERE id = 3", null).use { q -> assertTrue(q.moveToFirst()); assertEquals(4.9, q.getDouble(0), 0.0) }
        }
        app.deleteDatabase("dexa.db")
    }

    @Test fun `data from a version that doesn't exist yet is left alone`() {
        app.deleteDatabase("workouts.db"); assertFalse("a new phone", madeByNewer(app))
        for ((version, newer) in listOf(9 to false, 10 to false, 11 to false, 12 to false, 13 to false, 14 to false, 15 to true)) {
            app.openOrCreateDatabase("workouts.db", Context.MODE_PRIVATE, null).use { it.version = version }
            assertEquals("version $version", newer, madeByNewer(app))
        }
        app.deleteDatabase("workouts.db")
    }

    @Test fun `trouble in the background ends that job and nothing else`() {
        var closed: Throwable? = null
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> closed = e }
        try {
            val scope = backgroundScope(kotlinx.coroutines.Dispatchers.Default)
            var after = false
            runBlocking { scope.launch { error("A migration from 10 to 9 was required but not found.") }.join(); scope.launch { throw NoSuchMethodError("insertRecords") }.join(); scope.launch { after = true }.join() }
            assertNull("this is what closes an app", closed); assertTrue("the next job still runs", after)
        } finally { Thread.setDefaultUncaughtExceptionHandler(before) }
    }

    @Test fun `photos last for a week`() {
        val dao = reload()
        fun e(date: String, photo: String?, at: Long) = entryOf(rice, 100.0, FoodUnit.GRAM, date, Meal.Lunch, at).copy(localImageUri = photo)
        runBlocking { dao.log(listOf(e("2026-12-21", "a.jpg", 1), e("2026-12-22", "b.jpg", 2), e("2026-12-23", "c.jpg", 3), e("2026-12-23", null, 4))) }
        assertEquals("a week later they're still there", 0, runBlocking { dao.forgetPhotos(photosFrom(LocalDate.of(2026, 12, 28), keep = true)) }); assertEquals(3, runBlocking { reload().loggedPhotos() }.size)
        val today = LocalDate.of(2026, 12, 30)
        assertEquals(2, runBlocking { db!!.food().forgetPhotos(photosFrom(today, keep = true)) })
        assertEquals("seven days back is as far as it goes", listOf("c.jpg"), runBlocking { reload().loggedPhotos() })
        val old = runBlocking { db!!.food().entries("2026-12-22").first() }.single()
        assertNull(old.localImageUri); assertEquals("its numbers stay", 147.5, old.kcal, 1e-9)
        assertEquals("the files of earlier days go with them", listOf("a.jpg", "b.jpg"), orphanPhotos(mapOf("a.jpg" to 0L, "b.jpg" to 0L, "c.jpg" to 0L), listOf("c.jpg"), 90_000_000))
        assertEquals(1, runBlocking { db!!.food().forgetPhotos(photosFrom(today.plusDays(1), keep = true)) }); assertTrue(runBlocking { reload().loggedPhotos() }.isEmpty())
        runBlocking { db!!.food().log(listOf(e("2026-12-24", "d.jpg", 5))) }; assertEquals("turned off, none stay", 1, runBlocking { db!!.food().forgetPhotos(photosFrom(today, keep = false)) })
    }

    @Test fun `waiting meals belong to their own day, and what was asked is picked up again`() {
        val dao = reload()
        fun d(date: String, asked: Long? = null) = draftOf(date, Meal.Lunch, null, MealWeights(note = "soup"), 1).copy(asked = asked)
        val ids = runBlocking { dao.run { listOf(addDraft(d("2026-12-23", 20)), addDraft(d("2026-12-23")), addDraft(d("2026-12-24", 10)), addDraft(d("2026-12-24").copy(food = "Rice", entryId = 5, photo = "a.jpg", afterPhoto = "b.jpg"))) } }
        val again = reload()
        assertEquals("first come, first served, after a restart too", listOf(ids[2], ids[0]), runBlocking { again.askedDrafts() }.map { it.id })
        assertEquals("yesterday's don't count today, and a food that counts already isn't missing", listOf(2, 1, 0), listOf("2026-12-23", "2026-12-24", "2026-12-25").map { runBlocking { again.draftCount(it).first() } })
        assertEquals(setOf("a.jpg", "b.jpg"), runBlocking { again.draftPhotos() }.toSet())
        runBlocking { again.changeDraft(ids[0]) { it.failed("Busy") } }; assertEquals(listOf(ids[2]), runBlocking { again.askedDrafts() }.map { it.id }); assertEquals("2026-12-23", runBlocking { again.draft(ids[0]) }!!.date)
    }

    @Test fun `another estimate changes the food it's about, once`() {
        val dao = reload()
        runBlocking { dao.log(listOf(entryOf(rice, 280.0, FoodUnit.GRAM, day, Meal.Lunch, 5).copy(source = FoodSource.PHOTO, localImageUri = "a.jpg"), entryOf(rice, 100.0, FoodUnit.GRAM, day, Meal.Dinner, 6))) }
        val e = runBlocking { dao.entries(day).first() }.first()
        val left = Waste(80.0, kind = WasteKind.BONES)
        fun ask() = runBlocking { dao.askAgain(draftOf(e.date, e.meal, e.localImageUri, MealWeights(meat = 280.0, note = "has bones"), 9).copy(asked = 9, entryId = e.id, food = e.name, leftover = left.json())) }
        val old = ask(); val id = ask()
        assertNull("a new question replaces the old one", runBlocking { dao.draft(old) }); assertFalse("not before there's an answer", runBlocking { dao.replaceWith(id, MealItem(0, "x", MealPart.MEAT, 1.0, Macros(1.0), Confidence.High), Meal.Lunch, 1, true) })
        val answer = readMeal("""{"items":[{"name":"Wings","category":"meat","grams":200,"inedible":75,"calories":450,"protein":50,"carbs":5,"fat":25,"confidence":"high"}]}""")
        val item = runBlocking { dao.changeDraft(id) { it.parsed(answer, FoodSource.GROQ) } }!!.reading()!!.items.single()
        assertTrue(runBlocking { dao.replaceWith(id, item, Meal.Lunch, 10, keepPhoto = true) }); assertFalse("a double tap", runBlocking { dao.replaceWith(id, item, Meal.Lunch, 11, keepPhoto = true) })
        val now = runBlocking { reload().entries(day).first() }
        assertEquals(listOf(2, e.id, e.name, FoodSource.GROQ, "a.jpg", "has bones", 80.0, 80.0, WasteKind.BONES), now.first().let { listOf(now.size, it.id, it.name, it.source, it.localImageUri, it.mealNote, it.wasteGrams, it.inedibleGrams, it.wasteKind) })
        assertEquals(450.0, now.first().macros.kcal, 1e-6); assertEquals("the database adds up the same", 450.0 + now[1].macros.kcal, runBlocking { db!!.food().totalsNow() }.single { it.date == day }.kcal, 1e-6)
    }
}
