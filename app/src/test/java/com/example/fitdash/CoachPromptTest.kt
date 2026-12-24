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
        assertTrue("in the order of the day", text.indexOf("Breakfast") < text.indexOf("Lunch")); assertTrue(text, "Meals with nothing logged yet: Dinner, Snacks\n" in text); assertFalse("Dinner (" in text)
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

    @Test fun `what's left of the day is worked out, and protein never without its calories`() {
        assertEquals("REMAINING TODAY: calories 775 kcal left, protein 78 g left, carbs 84 g left, fat 13 g left. The missing protein alone is 312 of those kcal.", budgetText(day, targets))
        assertTrue(foodLogText(log, day, targets).endsWith(budgetText(day, targets)))
        val tight = budgetText(day.copy(kcal = 1600, fat = 61), targets)
        assertTrue(tight, "calories 100 kcal left" in tight && "fat 4 g OVER" in tight && "The missing protein alone is 312 kcal, more than what's left, so the protein goal no longer fits today." in tight)
        assertTrue("There's no calorie room left for the missing protein." in budgetText(day.copy(kcal = 1760), targets)); assertTrue("calories 60 kcal OVER" in budgetText(day.copy(kcal = 1760), targets))
        assertFalse("missing" in budgetText(day.copy(protein = 128), targets))
    }

    @Test fun `every meal slot is listed with its foods, and so are the days before`() {
        val four = listOf(rice, wings, food("Sinigang", Meal.Dinner, 350.0, Macros(280.0, 24.0, 12.0, 15.0)), food("Greek Yogurt", Meal.Snacks, 170.0, Macros(100.0, 17.0, 6.0, 0.7)).copy(amountText = "1 cup"))
        val text = foodLogText(CoachLog(four), day, targets)
        for (line in listOf("Breakfast (", "Lunch (", "Dinner (280 kcal, P 24 g, C 12 g, F 15 g)\n- Sinigang, 350 g: 280 kcal", "Snacks (100 kcal, P 17 g, C 6 g, F 0.7 g)\n- Greek Yogurt, 1 cup (170 g): 100 kcal")) assertTrue(line + "\n" + text, line in text)
        assertFalse("nothing logged yet" in text)
        val before = earlierFoodsText(listOf(rice.copy(date = "2026-12-21"), wings.copy(date = "2026-12-22"), rice.copy(date = "2026-12-22"), rice), today)
        assertEquals("WHAT I ATE ON THOSE DAYS\nTue Dec 22\n- Breakfast: Garlic Rice, 250 g (400 kcal, P 7.5 g, C 75 g, F 7.5 g)\n- Lunch: Chicken Wings, 280 g − 70 g bones = 210 g eaten (525 kcal, P 42 g, C 10.5 g, F 36.8 g)\nMon Dec 21\n- Breakfast: Garlic Rice, 250 g (400 kcal, P 7.5 g, C 75 g, F 7.5 g)", before)
        val shared = listOf(rice.copy(name = "From MyFitnessPal", source = FoodSource.HEALTH), rice.copy(date = "2026-12-22", name = "Also shared", source = FoodSource.HEALTH))
        assertEquals("a day with a diary of its own doesn't mix in other apps", listOf("Garlic Rice", "Also shared"), foodItems(listOf(rice), shared).map { it.name })
    }

    // Two bench days a week apart, today's workout half done, and everything written down along the way
    private fun set(date: String, name: String, group: String, weight: Double, reps: Int, id: Long, notes: String = "", done: Boolean = true) = SetEntry(id, date, name, group, weight, reps, notes, position = id.toInt(), done = done)
    private val bench = "Flat Barbell Bench Press"
    private val lifts = listOf(set("2026-12-14", bench, "Chest", 140.0, 6, 1), set("2026-12-21", bench, "Chest", 145.0, 6, 2, "paused\non the chest"), set("2026-12-21", bench, "Chest", 145.0, 5, 3), set("2026-12-21", "Pull Up", "Back", 0.0, 8, 4),
        set("2026-12-23", "Hack Squat", "Legs", 200.0, 8, 5), set("2026-12-23", "Hack Squat", "Legs", 200.0, 8, 6, done = false))
    private val lived = CoachLog(listOf(wings, rice), 1, mapOf("2026-12-21" to 62), true, listOf(rice.copy(date = "2026-12-22")),
        mapOf("2026-12-21" to WorkoutDetail("2026-12-21", rpe = 8.5, notes = "Slept badly, left shoulder sore", finished = true), "2026-12-14" to WorkoutDetail("2026-12-14", rpe = 7.0, finished = true)), mapOf(bench to "Elbows tucked", "Hack Squat" to ""))

    @Test fun `workouts come with effort, notes, what's done and how each lift moved`() {
        val text = workoutsText(lifts, today, lived)
        for (line in listOf("2026-12-23 (Wed, today): 1 of 2 sets done, still under way, no RPE logged\n- Hack Squat (Legs): 200x8, 200x8 not done. Best e1RM ", "the first time it's logged",
            "2026-12-21 (Mon, 2 days ago): 3 sets done, 1h 2m, RPE 8.5 of 10\n  Workout note: Slept badly, left shoulder sore\n- Flat Barbell Bench Press (Chest): 145x6 PR [note: paused on the chest], 145x5. Best e1RM ",
            "My note on this exercise: Elbows tucked", "- Pull Up (Back): bodyweight x 8", "2026-12-14 (Mon, 9 days ago): 1 set done, RPE 7 of 10")) assertTrue(line + "\nmissing from\n" + text, line in text)
        val gain = lifts[1].e1rm - lifts[0].e1rm
        assertTrue(text, "Best e1RM %.1f lbs, +%.1f lbs since 2026-12-14".format(lifts[1].e1rm, gain) in text)
        assertEquals("said once", 1, Regex("Elbows tucked").findAll(text).count()); assertTrue(workoutsText(emptyList(), today, lived).endsWith("none"))
        assertEquals("only as many as asked for", 1, workoutsText(lifts, today, lived, 1).lines().count { it.startsWith("2026-") })
    }

    @Test fun `the training week and recovery are spelled out`() {
        val text = trainingText(day, targets, lifts, today, 17 * 60, lived)
        for (line in listOf("Workouts this week, from Monday: 2 of 4. Days left in the week, today included: 5. 2 to go", "Last workout: today, no RPE logged", "Effort of the latest rated workouts (RPE, 10 is nothing left): 2026-12-21 8.5, 2026-12-14 7",
            "Muscle groups last trained: Legs today, Chest 2 days ago, Back 2 days ago", "Sleep debt over the last 7 nights: 9h 20m", "Recovery status worked out by the app from today's steps, sleep and food: ")) assertTrue(line + "\nmissing from\n" + text, line in text)
        assertTrue("Last workout: 2 days ago, RPE 8.5 of 10" in trainingText(day, targets, lifts.filter { it.date < "$today" }, today, null, lived)); assertTrue("Last workout: never" in trainingText(Day(), targets, emptyList(), today, null, CoachLog()))
    }

    @Test fun `movement and sleep come with their details`() {
        val text = movementText(day, targets, today, 17 * 60, log)
        for (line in listOf("Steps today: 1,200 of 6,500, 5,300 left. Expected by 5:00 pm: 4,333. Pace: behind.", "- Walk, 34 min, Tue Dec 22 at 6:05 pm (Google Health)", "Steps on the days before today: Wed Dec 16 7,000, ", "Tue Dec 22 7,000\n",
            "Sleep last night: 6h 25m of 8h, score 74. Sleep goal streak: 1 day.", "Nights, by the day I woke up: Thu Dec 17 6h 40m, ", "Wed Dec 23 6h 40m")) assertTrue(line + "\n" + text, line in text)
        assertTrue("too early in the day to judge" in movementText(day, targets, today, 10 * 60, log)); assertTrue("cardio tracking is off" in movementText(day.copy(activities = emptyList()), targets, today, null, CoachLog()))
    }

    @Test fun `everything reaches both check-ins and the copied prompt`() {
        val body = BodyStats(listOf(BodyEntry("2026-11-24", 174.0, null, MANUAL), BodyEntry("2026-12-22", 171.5, null, SYNCED)), targets, today)
        val me = Me(BodyProfile(1, 70.0, "Male", "2023-10-22", "Cut"), listOf(BodyScan(1, "2026-12-20", 172.0, 24.1, 131.0)))
        val day1 = todaySummary(day, targets, lifts, today, 17 * 60, body, me, lived); val week = weekSummary(day, targets, lifts, today, body, 17 * 60, me, null, lived)
        val copied = chatPrompt("What should I eat next?", day, targets, lifts, body, today, true, 17 * 60, me, log = lived)
        for (sent in listOf(day1, week, copied)) for (part in listOf("REMAINING TODAY: calories 775 kcal left, protein 78 g left, carbs 84 g left, fat 13 g left", "- Garlic Rice, 250 g: 400 kcal, P 7.5 g", "- calories: 925 of 1,700 kcal, 775 kcal left",
            "RPE 8.5 of 10", "Workout note: Slept badly, left shoulder sore", "[note: paused on the chest]", "My note on this exercise: Elbows tucked", " lbs since 2026-12-14", "200x8 not done", "Workouts this week, from Monday: 2 of 4", "Recovery status worked out by the app",
            "Pace: behind", "Nights, by the day I woke up", "Steps on the days before today", "goalWeight: 165 lbs", "scaleWeight: 171.5 lbs on 2026-12-22", "latestWeighIns: 174.0 on 2026-11-24, 171.5 on 2026-12-22", "changeOver4Weeks: −2.5 lbs", "dexaAnchor (GROUND TRUTH): 24.1% body fat"))
            assertTrue("$part\nmissing from\n$sent", part in sent)
        for (sent in listOf(week, copied)) assertTrue("WHAT I ATE ON THOSE DAYS\nTue Dec 22\n- Breakfast: Garlic Rice" in sent)
        assertFalse("the day view leaves the foods of earlier days out", "WHAT I ATE ON THOSE DAYS" in day1 || "LAST 7 FULL DAYS" in day1)
        val order = listOf("MY QUESTION", "WHAT I WANT BACK", "HOW TO READ THE DATA", "TODAY'S FOOD LOG", "LAST 7 FULL DAYS OF FOOD", "WHAT I ATE ON THOSE DAYS", "ACTIVITY, STEPS AND SLEEP", "WORKOUT WEEK AND RECOVERY", "BACKGROUND AND AVERAGES", "WORKOUTS IN DETAIL").map { copied.indexOf(it) }
        assertFalse(copied, -1 in order); assertEquals("in this order", order.sorted(), order)
        assertTrue("what to eat next" in copied && "Don't tell me to skip meals" in copied)
        for (prompt in listOf(copied, Coach.prompt(Mode.Today, day1), Coach.prompt(Mode.Week, week)))
            assertTrue(prompt, "Respect the user's remaining calorie budget and already-logged foods when suggesting meals or snacks (do not tell the user to add protein without accounting for remaining calories)." in prompt)
    }

    @Test fun `an AI that takes less text still gets all of today`() {
        val many = lifts + set("2026-12-16", bench, "Chest", 135.0, 6, 7)
        val week = weekSummary(day, targets, many, today, null, 17 * 60, Me(), null, lived); val less = shorter(week)
        assertTrue(less, "WHAT I ATE ON THOSE DAYS" !in less && "- Garlic Rice, 250 g: 400 kcal" in less && "REMAINING TODAY" in less && "200x8 not done" in less && "Workout note: Slept badly" in less && "CALORIE CALL" in less)
        assertTrue("2026-12-16 (Wed" in week && "2026-12-16 (Wed" !in less); assertEquals(callFrom(week), callFrom(less))
        assertEquals(AiTrouble.TOO_LONG, chatProblem(413, "Request too large for model", "Groq").kind); assertEquals(AiTrouble.TOO_LONG, chatProblem(400, "This model's maximum context length is 8192 tokens", "Ollama").kind)
        assertEquals(AiTrouble.RATE_LIMITED, chatProblem(429, "Rate limit reached", "Groq").kind); assertEquals(AiTrouble.REFUSED, chatProblem(400, "bad request", "Groq").kind)
    }

    @Test fun `workouts have a length once their sets have times`() {
        val zone = java.time.ZoneId.of("America/Toronto")
        fun at(time: String) = LocalDateTime.parse("2026-12-21T$time").atZone(zone).toInstant().toEpochMilli()
        val sets = listOf(SetEntry(1, "2026-12-21", "Bench", "Chest", 145.0, 6, at = at("18:01")), SetEntry(2, "2026-12-21", "Bench", "Chest", 145.0, 6, at = at("19:02")), SetEntry(3, "2026-12-20", "Row", "Back", 100.0, 6))
        assertEquals(mapOf("2026-12-21" to 62), workoutMinutes(workoutParts(sets, emptyMap(), LocalDateTime.parse("2026-12-23T12:00").atZone(zone).toInstant(), zone)))
    }
}
