package com.example.fitdash

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class CoachPromptTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val targets = Targets(170.0, 4, 6500, 480, 1700, 128, 170, 57, 5.0, 90, goalWeight = 165.0)
    private fun food(name: String, meal: Meal, grams: Double, m: Macros, source: FoodSource = FoodSource.LOCAL, basis: WeightBasis? = null) =
        FoodLogEntry(date = "$today", meal = meal, name = name, source = source, amount = grams, unit = FoodUnit.GRAM, amountText = "${fmt(grams)} g", grams = grams, kcal = m.kcal, protein = m.protein, carbs = m.carbs, fat = m.fat, at = 1, basis = basis)
    private val rice = food("Garlic Rice", Meal.Breakfast, 250.0, Macros(400.0, 7.5, 75.0, 7.5))
    private val wings = food("Chicken Wings", Meal.Lunch, 280.0, Macros(700.0, 56.0, 14.0, 49.0), FoodSource.PHOTO, WeightBasis.SCALE_GRAMS).withWaste(70.0, "Bones")
    private val day = Day(steps = 1200, stepStreak = 3, stepDays = List(7) { 7000 } + 1200, sleepMin = 385, sleepScore = 74, sleepStreak = 1, sleepDays = List(8) { 400 }, kcal = 925, protein = 50, carbs = 86, fat = 44,
        kcalDays = listOf(1700, 1650, 0, 2100, 1600, 1750, 1800, 925), proteinDays = listOf(98, 100, 0, 110, 90, 95, 105, 50), carbDays = listOf(180, 170, 0, 220, 160, 175, 190, 86), fatDays = listOf(57, 55, 0, 80, 50, 60, 62, 44),
        activities = listOf(Activity("Walk", LocalDateTime.parse("2026-12-22T18:05"), 34, "Google Health")), foodFromFitDash = true)
    private val log = CoachLog(listOf(wings, rice), pending = 1, minutes = mapOf("2026-12-21" to 62), cardio = true)

    @Test fun `every food is listed under its meal with what was eaten`() {
        val text = foodLogText(log, day, targets)
        assertTrue(text, "Breakfast (400 kcal, P 7.5 g, C 75 g, F 7.5 g)\n- Garlic Rice, 250 g: 400 kcal, P 7.5 g, C 75 g, F 7.5 g\n" in text)
        assertTrue(text, "- Chicken Wings, 280 g − 70 g bones = 210 g eaten: 525 kcal, P 42 g, C 10.5 g, F 36.8 g [AI estimate, weighed on a scale]" in text)
        assertTrue("in the order of the day", text.indexOf("Breakfast") < text.indexOf("Lunch")); assertFalse("Dinner" in text)
        assertTrue(text, "Not counted yet: 1 meal waiting for an estimate." in text)
        for (line in listOf("- calories: 925 of 1,700 kcal, 775 kcal left", "- protein: 50 of 128 g, 78 g left", "- carbs: 86 of 170 g, 84 g left", "Protein window: 78 g to go.")) assertTrue(line + "\n" + text, line in text)
        assertTrue("- carbs: 192 of 170 g, 22 g over" in foodLogText(log, day.copy(carbs = 192), targets))
        assertTrue("another app" in foodLogText(CoachLog(), day, targets)); assertTrue("Nothing logged yet today." in foodLogText(CoachLog(), Day(), targets))
    }

    @Test fun `the week is listed day by day with the direction of the weight`() {
        val body = BodyStats(listOf(BodyEntry("2026-11-24", 174.0, null, MANUAL), BodyEntry("2026-12-22", 171.5, null, SYNCED)), targets, today)
        val text = weekByDayText(day, targets, body, today)
        assertEquals(7, text.lines().count { it.startsWith("- ") }); assertTrue(text, "- Wed Dec 16: 1,700 kcal, P 98 g, C 180 g, F 57 g" in text); assertTrue(text, "- Fri Dec 18: nothing logged\n" in text); assertTrue(text, "- Tue Dec 22: 1,800 kcal" in text)
        assertTrue(text, "Weight: 171.5 lbs on 2026-12-22, goal 165 lbs, −6.5 lbs to go" in text); assertTrue(text, "Direction over 4 weeks: down 2.5 lbs, towards the goal" in text)
        assertFalse("weight is left out when asked", "lbs" in weekByDayText(day, targets, null, today))
    }

    @Test fun `movement and sleep come with their details`() {
        val sets = listOf(SetEntry(0, "2026-12-21", "Flat Barbell Bench Press", "Chest", 145.0, 6))
        val text = movementText(day, targets, sets, today, 17 * 60, log)
        for (line in listOf("Steps today: 1,200 of 6,500, 5,300 left. Expected by 5:00 pm: 4,333. Pace: behind.", "- Walk, 34 min, Tue Dec 22 at 6:05 pm (Google Health)", "Strength workouts this week, from Monday: 1 of 4", "Sleep last night: 6h 25m of 8h, score 74. Sleep goal streak: 1 day.")) assertTrue(line + "\n" + text, line in text)
        assertTrue("too early in the day to judge" in movementText(day, targets, sets, today, 10 * 60, log)); assertTrue("cardio tracking is off" in movementText(day.copy(activities = emptyList()), targets, sets, today, null, CoachLog()))
    }

    @Test fun `copied and sent prompts both carry it`() {
        val sets = listOf(SetEntry(0, "2026-12-21", "Flat Barbell Bench Press", "Chest", 145.0, 6))
        val copied = chatPrompt("What should I eat next?", day, targets, sets, null, today, true, 17 * 60, log = log)
        val order = listOf("MY QUESTION", "WHAT I WANT BACK", "HOW TO READ THE DATA", "TODAY'S FOOD LOG", "LAST 7 FULL DAYS OF FOOD", "ACTIVITY, STEPS AND SLEEP", "BACKGROUND AND AVERAGES", "RECENT WORKOUTS").map { copied.indexOf(it) }
        assertFalse(copied, -1 in order); assertEquals("in this order", order.sorted(), order)
        assertTrue("what to eat next" in copied && "Don't tell me to skip meals" in copied); assertTrue(copied, "2026-12-21 (1h 2m): Flat Barbell Bench Press 145x6" in copied)
        for (sent in listOf(todaySummary(day, targets, sets, today, 17 * 60, null, Me(), log), weekSummary(day, targets, sets, today, null, 17 * 60, Me(), null, log))) assertTrue(sent, "- Garlic Rice, 250 g: 400 kcal" in sent && "- Walk, 34 min" in sent)
        assertFalse("the day view doesn't dwell on the week", "LAST 7 FULL DAYS" in todaySummary(day, targets, sets, today, 17 * 60, null, Me(), log))
    }

    @Test fun `workouts have a length once their sets have times`() {
        val zone = java.time.ZoneId.of("America/Toronto")
        fun at(time: String) = LocalDateTime.parse("2026-12-21T$time").atZone(zone).toInstant().toEpochMilli()
        val sets = listOf(SetEntry(1, "2026-12-21", "Bench", "Chest", 145.0, 6, at = at("18:01")), SetEntry(2, "2026-12-21", "Bench", "Chest", 145.0, 6, at = at("19:02")), SetEntry(3, "2026-12-20", "Row", "Back", 100.0, 6))
        assertEquals(mapOf("2026-12-21" to 62), workoutMinutes(workoutParts(sets, emptyMap(), LocalDateTime.parse("2026-12-23T12:00").atZone(zone).toInstant(), zone)))
    }
}
