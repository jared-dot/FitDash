package com.example.fitdash

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Quick Add, and taking a food off the Recent list. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QuickAddTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private val day = "2026-12-23"
    private fun quick(kcal: String, p: String = "", c: String = "", f: String = "", name: String = "") = quickEntry(kcal, p, c, f, name, day, Meal.Lunch, 7)

    @Test fun `calories alone are enough`() {
        val e = quick("450")!!
        assertEquals(Macros(450.0), e.macros); assertEquals("Quick Add", e.name); assertEquals(Meal.Lunch, e.meal); assertTrue(e.isQuick)
        assertEquals("Calories only", quickLine(e)); assertEquals("Quick Add", quickLine(quick("450", name = "Birthday cake")!!))
        assertEquals("P 30 g, F 12.5 g", quickLine(quick("450", "30", "", "12,5")!!))
    }

    @Test fun `without calories they come from the macros`() {
        assertEquals(30 * 4 + 40 * 4 + 10 * 9.0, quick("", "30", "40", "10")!!.kcal, 0.001)
        assertEquals("what you typed wins", 500.0, quick("500", "30", "40", "10")!!.kcal, 0.001)
    }

    @Test fun `nothing to log and typos log nothing`() {
        assertNull(quick("")); assertNull(quick("0")); assertNull(quick("4o0")); assertNull(quick("400", "abc")); assertNull(quick("-5")); assertNull(quick("90000"))
    }

    @Test fun `it counts for the day and keeps its place when it's changed`() {
        openDatabase(app, "quick.db").run {
            runBlocking {
                food().log(listOf(quick("450", "30")!!))
                val saved = food().entriesOf(day, Meal.Lunch).single()
                assertEquals(450.0, food().totalsNow().single().kcal, 0.001)
                assertEquals(1, food().updateEntry(quick("300", name = "Toast")!!.copy(id = saved.id)))
                assertEquals(listOf("Toast" to 300.0), food().entriesOf(day, Meal.Lunch).map { it.name to it.kcal })
            }
            close()
        }
    }

    @Test fun `a food taken off Recent leaves the diary alone`() {
        openDatabase(app, "recent.db").run {
            runBlocking {
                val found = FoodItem(name = "Greek Yogurt", source = FoodSource.OFF, sourceId = "1", kcal = 90.0, protein = 9.0, carbs = 4.0, fat = 4.0)
                val own = FoodItem(name = "My Shake", source = FoodSource.LOCAL, kcal = 120.0, protein = 20.0, carbs = 5.0, fat = 2.0, mine = true)
                food().logFood(found, 170.0, FoodUnit.GRAM, day, Meal.Breakfast, 1); food().logFood(own, 300.0, FoodUnit.GRAM, day, Meal.Breakfast, 2)
                assertEquals(listOf("My Shake", "Greek Yogurt"), recentFoods(food().foodsNow()).map { it.name })
                recentFoods(food().foodsNow()).forEach { food().forget(it) }
                assertEquals(emptyList<FoodItem>(), recentFoods(food().foodsNow()))
                assertEquals("your own stays in My Foods", listOf("My Shake"), food().foodsNow().filter { it.mine }.map { it.name })
                assertEquals("both are still in the diary", 2, food().entriesOf(day, Meal.Breakfast).size)
                food().logFood(food().foodsNow().single(), 300.0, FoodUnit.GRAM, day, Meal.Lunch, 3)
                assertEquals("and it's back once it's logged again", listOf("My Shake"), recentFoods(food().foodsNow()).map { it.name })
            }
            close()
        }
    }
}
