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
        for (sent in listOf(day1, week, copied)) assertTrue("WHAT I ATE ON THOSE DAYS\nTue Dec 22\n- Breakfast: Garlic Rice" in sent && "LAST 7 FULL DAYS OF FOOD" in sent)
        assertTrue("the day view says what's only background", day1.indexOf("REMAINING TODAY") < day1.indexOf("BACKGROUND, TO JUDGE TODAY BY") && day1.indexOf("BACKGROUND, TO JUDGE TODAY BY") < day1.indexOf("WHAT I ATE ON THOSE DAYS"))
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

    // Everything the trackers know
    private fun drink(kind: String, value: Double, date: String = "$today", name: String = "") = Tracked(kind = kind, date = date, at = LocalDate.parse(date).atTime(8, 10).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), value = value, name = name)
    private val data = CoachData(sets = lifts, foods = listOf(rice.copy(nutrients = mapOf(Nutrient.FIBER to 1.0, Nutrient.SODIUM to 5.0).json()), wings), water = listOf(drink("water", 750.0), drink("water", 1500.0, "2026-12-22")), caffeine = listOf(drink("caffeine", 95.0, name = "Coffee")), goals = readGoals(null),
        book = Book(listOf(Routine(1, "Push Pull")), listOf(RoutineDay(1, 1, "Push", 1), RoutineDay(2, 1, "Pull", 2)), listOf(RoutineExercise(1, 1, bench, "Chest", 1, sets = "145x6;145x6"), RoutineExercise(2, 2, "Pull Up", "Back", 1))),
        programs = listOf(Program(1, "Winter Base", "2026-12-14", 6, true)), programDays = listOf(ProgramDay(1, 1, 2, 5, 1, phase = "Volume", target = "one more rep")),
        cardio = listOf(PastActivity(date = "2026-12-20", name = "Running", minutes = 30, distance = 5000.0, pulse = 150)), measures = listOf(Tracked(kind = "measure:Waist", date = "2026-12-01", at = 0, value = 34.0, name = "Waist"), Tracked(kind = "measure:Waist", date = "2026-12-20", at = 0, value = 33.5, name = "Waist")),
        daily = listOf(DailyMetric("$today", TrackKind.MOOD, 4.0, note = "slept\nfine"), DailyMetric("$today", CheckIn.SORENESS.key, 4.0)), meals = listOf(PlannedMeal(date = "$today", meal = Meal.Dinner, name = "Curry", kcal = 600.0, protein = 40.0, carbs = 60.0, fat = 20.0)))

    @Test fun `drinks, nutrients, volume, the routine and how it feels are spelled out`() {
        val text = contextText(data, today)
        for (line in listOf("Water today: 750 of 2,000 ml", "Tue Dec 22 1,500 ml", "Caffeine today: Coffee 95 mg at 8:10 am, 95 mg of at most 400 mg", "- Fiber: today 1 g (listed by 1 of 2 foods)", "WORKING SETS PER MUSCLE, BY WEEK", "- Chest: 0, 0, 1, 2", "Target 10 to 20 a week",
            "Program: Winter Base, week 2 of 6. Coming up: Fri Dec 25 Push Pull, Push (volume), target: one more rep", "Routine: Push Pull\n- Push: Flat Barbell Bench Press 145x6, 145x6\n- Pull: Pull Up", "- Sun Dec 20: Running, 30 min, 5 km, 6:00 /km, 150 bpm", "- Waist: 33.5 in on 2026-12-20, −0.5 in since 2026-12-01",
            "Mood today: good. Note: slept fine", "Check-in today: soreness 4 of 5", "Planned for today and not eaten yet: Dinner: Curry, ")) assertTrue(line + "\nmissing from\n" + text, line in text)
        assertEquals("nothing is made up for what isn't tracked", "", contextText(CoachData(), today))
    }

    @Test fun `all four analyses get everything, and each has a job of its own`() {
        val body = BodyStats(listOf(BodyEntry("2026-11-24", 174.0, null, MANUAL), BodyEntry("2026-12-22", 171.5, null, SYNCED)), targets, today)
        val me = Me(BodyProfile(1, 70.0, "Male", "2023-10-22", "Cut"), listOf(BodyScan(1, "2026-12-20", 172.0, 24.1, 131.0)))
        val full = CoachLog(lived.foods, 1, lived.minutes, true, lived.earlier, lived.details, lived.exerciseNotes, "Mood over the last 7 days: 4 of 5 (3 days)", contextText(data, today))
        for (mode in Mode.entries) {
            val sent = summaryFor(mode, day, targets, lifts, today, 17 * 60, body, me, full)
            for (part in listOf("dexaAnchor (GROUND TRUTH): 24.1% body fat", "currentPhase: cut", "goalWeight: 165 lbs", "changeOver4Weeks: −2.5 lbs", "dailyCalorieTarget: 1700", "Sleep last night: 6h 25m of 8h", "Steps today: 1,200 of 6,500", "Recovery status worked out by the app", "bestEstimated1RM", "strengthTier",
                "WORKOUTS IN DETAIL", "RPE 8.5 of 10", "WORKING SETS PER MUSCLE, BY WEEK", "TODAY'S FOOD LOG", "weighed on a scale", "REMAINING TODAY", "WHAT I ATE ON THOSE DAYS", "LAST 7 FULL DAYS OF FOOD AND WEIGHT TREND", "Water today: 750", "Caffeine today: Coffee", "- Fiber:", "MY PROGRAM AND ROUTINE", "CARDIO I LOGGED", "MEASUREMENTS", "Mood today: good", "Mood over the last 7 days"))
                assertTrue("$mode is missing $part in\n$sent", part in sent)
            for (block in listOf("TODAY'S FOOD LOG", "WORKOUTS IN DETAIL", "WHAT I ATE ON THOSE DAYS", "DRINKS\n")) assertEquals("$mode says $block once", 1, Regex(Regex.escape(block)).findAll(sent).count())
            val prompt = Coach.prompt(mode, sent)
            assertEquals(mode.general, "\"status\"" in prompt); assertEquals(!mode.general, "\"verdict\"" in prompt); assertTrue("cooked weights unless a name says raw" in prompt); assertFalse("medication never goes along", "medication" in sent.lowercase())
        }
        assertTrue("my next workout as I'd log it" in Coach.prompt(Mode.Workout, "") && "Never suggest a calorie change here" in Coach.prompt(Mode.Workout, "")); assertTrue("They have to fit REMAINING TODAY together" in Coach.prompt(Mode.Food, "") && "calorie_call" in Coach.prompt(Mode.Food, ""))
        assertEquals(4, Mode.entries.map { it.key }.distinct().size); assertTrue(usualQuestion(Mode.Workout).endsWith("?") && usualQuestion(Mode.Food).endsWith("?") && usualQuestion(Mode.Today).isEmpty())
    }

    @Test fun `a workout and a food answer are read with their verdict and what comes next`() {
        val (status, text) = Coach.parse("""Sure! {"verdict": "Your bench is up 5 lbs in a cut.", "on_track": ["Bench 145x6"], "fixes": ["Lats at 3 sets, add 2 of pulldowns"], "next": ["Bench: 145 x 7, 3 sets, one more rep", "Row: 130 x 8, 3 sets", "c", "d", "e", "f", "g"]}""", null, Mode.Workout)
        val seen = Insight(status, text, "$today", true)
        assertEquals("", status); assertEquals("Your bench is up 5 lbs in a cut.", seen.head); assertEquals(listOf("Bench 145x6"), seen.good); assertEquals(1, seen.fixes.size); assertEquals("a whole workout fits", 6, seen.next.size); assertNull(seen.plain); assertNull(seen.call)
        val call = CalorieCall("Hold", "", "On pace", ""); val food = Insight("", Coach.parse("""{"verdict": "Protein fits.", "on_track": [], "fixes": [], "next": ["Dinner: 150 g cooked chicken, about 250 kcal and 45 g protein"], "calorie_call": "The trend is right."}""", call, Mode.Food).second, "$today", true)
        assertEquals("The trend is right.", food.call!!.why); assertEquals("Protein fits.", food.head); assertEquals(1, food.next.size)
        assertThrows(java.io.IOException::class.java) { Coach.parse("""{"verdict": "x"}""", null, Mode.Week) }
        assertEquals("the general ones stay as they were", "+ a\n! b", bullets(listOf("a"), listOf("b")))
    }

    @Test fun `with less room, each analysis keeps what it's about`() {
        val many = lifts + (1..5).map { set("2026-12-0$it", bench, "Chest", 130.0 + it, 6, 10L + it) }
        val full = CoachLog(lived.foods, 1, lived.minutes, true, lived.earlier, lived.details, lived.exerciseNotes, "", contextText(data, today))
        fun short(mode: Mode) = shorter(summaryFor(mode, day, targets, many, today, 17 * 60, null, Me(), full), mode)
        fun workouts(text: String) = text.substringAfter("WORKOUTS IN DETAIL").lines().count { Regex("""^\d{4}-\d\d-\d\d \(""") in it }
        assertTrue("WHAT I ATE ON THOSE DAYS" in short(Mode.Food) && "WHAT I ATE ON THOSE DAYS" !in short(Mode.Workout)); assertTrue("MY PROGRAM AND ROUTINE" in short(Mode.Workout) && "MY PROGRAM AND ROUTINE" !in short(Mode.Food))
        assertEquals(5, workouts(short(Mode.Workout))); assertEquals(2, workouts(short(Mode.Food))); for (mode in Mode.entries) assertTrue("$mode", "REMAINING TODAY" in short(mode) && "- Garlic Rice, 250 g" in short(mode))
    }
}
