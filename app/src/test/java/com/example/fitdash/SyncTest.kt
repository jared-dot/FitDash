package com.example.fitdash

import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SyncTest {
    private val zone = ZoneId.of("America/Toronto")
    private val today = LocalDate.parse("2026-12-23")
    private fun ms(date: String, time: String) = LocalDate.parse(date).atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()
    private fun at(date: String, time: String): Instant = Instant.ofEpochMilli(ms(date, time))
    private val now = at("2026-12-23", "20:00")
    private fun food(id: Long, date: String = "2026-12-23", time: String = "12:15", meal: Meal = Meal.Lunch, name: String = "Pork Adobo", kcal: Double = 420.0, run: Long = 0, source: FoodSource = FoodSource.LOCAL) =
        FoodLogEntry(id, date, meal, name, source = source, amount = 1.0, unit = FoodUnit.SERVING, amountText = "1 serving", kcal = kcal, protein = 36.0, carbs = 5.0, fat = 28.0, at = ms(date, time), run = run)
    private fun set(id: Long, exercise: String, time: String?, date: String = "2026-12-23", weight: Double = 135.0, reps: Int = 8, category: String = "Chest", position: Int = 1, done: Boolean = true) =
        SetEntry(id, date, exercise, category, weight, reps, position = position, done = done, at = time?.let { ms(date, it) })
    private fun wrote(out: List<Outgoing>) = out.map { HealthWrite(it.id, it.kind.name, it.date, it.content, 1) }

    // ---- Record ids: syncing twice never makes a second copy ----

    @Test fun `the same entry always has the same record id`() {
        val e = food(7)
        assertEquals(foodRecordId(e), foodRecordId(e.copy(kcal = 500.0, name = "Adobo", meal = Meal.Dinner)))
        assertEquals("fitdash-food-${e.at}-7", foodRecordId(e)); assertNotEquals(foodRecordId(e), foodRecordId(food(8)))
        // A new phone starts counting from 1 again, and the time still tells the entries apart
        assertNotEquals(foodRecordId(e), foodRecordId(food(7, time = "12:16")))
        assertEquals("fitdash-workout-2026-12-23", workoutRecordId("2026-12-23")); assertEquals("fitdash-workout-2026-12-23-2", workoutRecordId("2026-12-23", 1))
        assertEquals(foodRecordId(e), nutritionRecord(e, zone, 5).metadata.clientRecordId); assertEquals(5L, nutritionRecord(e, zone, 5).metadata.clientRecordVersion)
    }

    @Test fun `only what changed is sent`() {
        val first = foodsToSend(listOf(food(1), food(2, name = "Rice", kcal = 200.0)), now, zone)
        val all = syncPlan(first, emptySet(), emptyList())
        assertEquals(2, all.write.size); assertEquals(0, all.delete.size)
        // Again, with nothing new
        val again = syncPlan(foodsToSend(listOf(food(1), food(2, name = "Rice", kcal = 200.0)), now, zone), emptySet(), wrote(first))
        assertEquals(0, again.write.size + again.delete.size)
        // One edited and one deleted: the edit goes out under the id it already had
        val later = syncPlan(foodsToSend(listOf(food(1, kcal = 510.0)), now, zone), emptySet(), wrote(first))
        assertEquals(listOf(first[0].id), later.write.map { it.id }); assertEquals(listOf(first[1].id), later.delete.map { it.id })
        // Without the list of what was written, such as on a new phone, everything goes out under the same ids, which replaces instead of adding
        assertEquals(first.map { it.id }, syncPlan(foodsToSend(listOf(food(1), food(2, name = "Rice", kcal = 200.0)), now, zone), emptySet(), emptyList()).write.map { it.id })
        // The same id twice in one go is written once
        assertEquals(1, syncPlan(first.take(1) + first.take(1), emptySet(), emptyList()).write.size)
    }

    // ---- Meals ----

    @Test fun `a meal becomes a nutrition record`() {
        val r = nutritionRecord(food(1).copy(brand = "Mama Sita's"), zone, 9)
        assertEquals("Pork Adobo, Mama Sita's", r.name); assertEquals(MealType.MEAL_TYPE_LUNCH, r.mealType)
        assertEquals(listOf(420.0, 36.0, 5.0, 28.0), listOf(r.energy!!.inKilocalories, r.protein!!.inGrams, r.totalCarbohydrate!!.inGrams, r.totalFat!!.inGrams).map { tenth(it) })
        assertEquals(at("2026-12-23", "12:14"), r.startTime); assertEquals(at("2026-12-23", "12:15"), r.endTime); assertEquals("-05:00", r.startZoneOffset.toString())
        assertEquals(Metadata.RECORDING_METHOD_MANUAL_ENTRY, r.metadata.recordingMethod)
        assertEquals(listOf(MealType.MEAL_TYPE_BREAKFAST, MealType.MEAL_TYPE_LUNCH, MealType.MEAL_TYPE_DINNER, MealType.MEAL_TYPE_SNACK), Meal.entries.map { nutritionRecord(food(1, meal = it), zone, 1).mealType })
    }

    @Test fun `a meal always lands on its own date`() {
        // Yesterday's dinner, added this morning
        val late = food(1, meal = Meal.Dinner).copy(date = "2026-12-22")
        assertEquals(at("2026-12-22", "18:30"), foodTimes(late, zone).second)
        // Logged half a minute after midnight
        val early = food(1).copy(at = ms("2026-12-23", "00:00") + 30_000)
        assertEquals(at("2026-12-23", "00:00"), foodTimes(early, zone).first); assertTrue(foodTimes(early, zone).let { it.first < it.second })
        // Planned for tomorrow: not eaten yet, so not sent yet
        val planned = food(3).copy(date = "2026-12-24")
        assertEquals(0, foodsToSend(listOf(planned), now, zone).size); assertEquals(1, foodsToSend(listOf(planned), at("2026-12-24", "13:00"), zone).size)
    }

    // ---- Workouts ----

    private val push = listOf(set(1, "Incline Bench Press", "17:02"), set(2, "Incline Bench Press", "17:06", weight = 145.0, reps = 6), set(3, "Triceps Pushdown", "17:20", weight = 60.0, reps = 12, category = "Triceps", position = 2))

    @Test fun `a finished workout becomes one session`() {
        val p = workoutParts(push, emptyMap(), now, zone).single()
        assertTrue(p.finished); assertEquals(at("2026-12-23", "17:01") to at("2026-12-23", "17:20"), p.start to p.end)
        val r = workoutRecord(p, WorkoutDetail("2026-12-23", rpe = 8.5, notes = "Shoulder felt fine"), zone, 3)
        assertEquals("fitdash-workout-2026-12-23", r.metadata.clientRecordId); assertEquals(3L, r.metadata.clientRecordVersion); assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, r.exerciseType)
        assertEquals("Chest and Triceps", r.title)
        assertEquals("Incline Bench Press: 2 sets, best 145 lbs × 6\nTriceps Pushdown: 1 set, best 60 lbs × 12\nRPE 8.5 of 10\nShoulder felt fine", r.notes)
        assertEquals(p.start to p.end, r.startTime to r.endTime); assertEquals(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, r.metadata.recordingMethod)
        // Bodyweight work has no weight to show, and unticked sets aren't part of it
        assertEquals("Pull Up: 1 set, best 9 reps", workoutNotes(listOf(set(1, "Pull Up", "17:00", weight = 0.0, reps = 9)), null))
        assertEquals(3, workoutParts(push + set(4, "Dips", null, done = false), emptyMap(), now, zone).single().sets.size)
    }

    @Test fun `a workout that's still going on is neither sent nor deleted`() {
        val during = at("2026-12-23", "17:30")
        val parts = workoutParts(push, emptyMap(), during, zone)
        assertFalse(parts.single().finished); assertEquals(0, workoutsToSend(parts, emptyMap(), zone).size)
        // Finishing by hand sends it at once
        val done = mapOf("2026-12-23" to WorkoutDetail("2026-12-23", finished = true))
        val sent = workoutsToSend(workoutParts(push, done, during, zone), done, zone)
        assertEquals(1, sent.size)
        // One more set after it was sent: the record waits for the new end
        val hold = workoutParts(push + set(9, "Dips", "18:40"), emptyMap(), at("2026-12-23", "18:45"), zone).filter { !it.finished }.map { it.id }.toSet()
        assertEquals(0, syncPlan(emptyList(), hold, wrote(sent)).delete.size)
        // Deleting the workout does remove it
        assertEquals(listOf(sent[0].id), syncPlan(emptyList(), emptySet(), wrote(sent)).delete.map { it.id })
    }

    @Test fun `long breaks split a day, and your own times join it again`() {
        val evening = push + set(4, "Barbell Curl", "20:30", category = "Biceps", position = 3)
        val parts = workoutParts(evening, emptyMap(), at("2026-12-23", "22:00"), zone)
        assertEquals(listOf("fitdash-workout-2026-12-23", "fitdash-workout-2026-12-23-2"), parts.map { it.id }); assertEquals(listOf(3, 1), parts.map { it.sets.size })
        val typed = mapOf("2026-12-23" to WorkoutDetail("2026-12-23", ms("2026-12-23", "17:00"), ms("2026-12-23", "21:00")))
        val one = workoutParts(evening, typed, at("2026-12-23", "22:00"), zone).single()
        assertEquals(4, one.sets.size); assertEquals(at("2026-12-23", "21:00"), one.end); assertEquals(Metadata.RECORDING_METHOD_MANUAL_ENTRY, workoutRecord(one, null, zone, 1).metadata.recordingMethod)
        // Going from two records to one takes the second one back
        assertEquals(listOf("fitdash-workout-2026-12-23-2"), syncPlan(workoutsToSend(listOf(one), typed, zone), emptySet(), wrote(workoutsToSend(parts, emptyMap(), zone))).delete.map { it.id })
    }

    @Test fun `times are never made up`() {
        // Imported history has no times, so there's no session to send until you add them
        assertEquals(0, workoutParts(listOf(set(1, "Squat", null, date = "2024-05-01")), emptyMap(), now, zone).size)
        fun clock(s: String) = ZonedDateTime.of(LocalDate.parse(s.take(10)), LocalTime.parse(s.drop(11)), zone)
        assertEquals(ms("2026-12-23", "17:02"), setTime("2026-12-23", clock("2026-12-23T17:02")))
        assertNull(setTime("2026-12-20", clock("2026-12-23T17:02")))
        // Past midnight, still on the workout that began the evening before
        assertEquals(ms("2026-12-24", "00:20"), setTime("2026-12-23", clock("2026-12-24T00:20"))); assertNull(setTime("2026-12-23", clock("2026-12-24T09:00")))
        assertEquals(0, copyToToday(push[0], push, today).let { listOfNotNull(it.at).size })
    }

    // ---- Not counting anything twice ----

    @Test fun `FitDash's own records are left out when reading`() {
        val me = "com.example.fitdash"
        assertNull(otherApps(setOf("com.myfitnesspal.android"), me)); assertNull(otherApps(emptySet(), me))
        assertEquals(setOf("com.myfitnesspal.android"), otherApps(setOf(me, "com.myfitnesspal.android"), me)); assertEquals(emptySet<String>(), otherApps(setOf(me), me))
    }

    @Test fun `imported food is never written back`() {
        val mine = food(1); val theirs = food(2, run = 4, source = FoodSource.HEALTH); val file = food(3, run = 5, source = FoodSource.IMPORT)
        assertEquals(listOf(foodRecordId(mine)), foodsToSend(listOf(mine, theirs, file), now, zone).map { it.id })
        // A copy you make for another day is something you logged
        assertEquals(1, foodsToSend(copyEntries(listOf(theirs), "2026-12-23", null, ms("2026-12-23", "19:00")).map { it.copy(id = 9) }, now, zone).size)
        // Local entries still decide the day, imported or not, and are never added to Health Connect's total
        assertEquals(DayNutrition(theirs.macros, true), nutritionOn(DayFood("2026-12-23", 420.0, 36.0, 5.0, 28.0, 1), Macros(420.0, 36.0, 5.0, 28.0)))
    }

    private fun meal(name: String?, start: String, end: String = "", type: Int = MealType.MEAL_TYPE_UNKNOWN, kcal: Double? = 500.0) = NutritionRecord(startTime = at("2026-12-20", start), startZoneOffset = null,
        endTime = at("2026-12-20", end.ifEmpty { start }).plusSeconds(60), endZoneOffset = null, metadata = Metadata.manualEntry(), name = name, mealType = type, energy = kcal?.let { Energy.kilocalories(it) }, protein = Mass.grams(30.0), totalCarbohydrate = Mass.grams(40.0), totalFat = Mass.grams(20.0))
    private fun session(type: Int, start: String, end: String, title: String? = null) = ExerciseSessionRecord(startTime = at("2026-12-20", start), startZoneOffset = null, endTime = at("2026-12-20", end), endZoneOffset = null,
        metadata = Metadata.manualEntry(), exerciseType = type, title = title)

    @Test fun `other apps' records are mapped`() {
        val e = foodFrom(meal("Chicken Bowl", "19:05"), "MyFitnessPal", zone)!!
        assertEquals(listOf("2026-12-20", Meal.Dinner, "Chicken Bowl", 500.0, 30.0, 40.0, 20.0, "Health Connect"), listOf(e.date, e.meal, e.name, tenth(e.kcal), e.protein, e.carbs, e.fat, e.source.label)); assertTrue("MyFitnessPal" in e.note)
        assertEquals(Meal.Breakfast, foodFrom(meal(null, "19:05", type = MealType.MEAL_TYPE_BREAKFAST), "X", zone)!!.meal); assertEquals("Dinner from X", foodFrom(meal(null, "19:05"), "X", zone)!!.name)
        // One entry for the whole day, and one with only macros
        assertEquals(Meal.Snacks, foodFrom(meal(null, "00:00", "23:00"), "X", zone)!!.meal); assertEquals(460.0, foodFrom(meal(null, "12:00", kcal = null), "X", zone)!!.kcal, 1e-6)
        val a = activityFrom(session(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, "07:00", "07:32"), "Google Health", zone)!!
        assertEquals(listOf("Run", 32, "2026-12-20", "Google Health"), listOf(a.name, a.minutes, a.date, a.app)); assertEquals("Leg day", activityFrom(session(ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING, "17:00", "18:00", "Leg day"), "X", zone)!!.name)
    }

    @Test fun `a backfill skips what it has seen before`() {
        val lunch = foodFrom(meal("Lunch bowl", "12:00"), "MyFitnessPal", zone)!!; val dinner = foodFrom(meal("Curry", "19:00"), "MyFitnessPal", zone)!!
        val run = activityFrom(session(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, "07:00", "07:32"), "Google Health", zone)!!
        val h = History(listOf("a" to lunch, "b" to dinner, "b" to dinner), listOf("r" to run))
        val first = planHistory(h, Existing(), false)
        assertEquals("2 foods and 1 activity", first.summary); assertEquals(listOf("a", "b", "r"), first.ids)
        val here = first.foods.map { it.copy(run = 1) }
        val second = planHistory(h, Existing(foods = here, activities = first.activities, ids = first.ids.toSet()), false)
        assertEquals(0, second.size); assertEquals(3, second.already)
        // Deleted here since: its id is still known, so it isn't brought back. Something new on that day does come in.
        val third = planHistory(History(h.foods + ("c" to foodFrom(meal("Snack", "15:00"), "MyFitnessPal", zone)!!), emptyList()), Existing(foods = here.take(1), ids = first.ids.toSet()), false)
        assertEquals(listOf("Snack"), third.foods.map { it.name })
        // A day you logged yourself is left alone unless you say otherwise
        val own = Existing(foods = listOf(food(1, date = "2026-12-20")))
        assertEquals(mapOf(TAKEN to 2), planHistory(h, own, false).skipped); assertEquals(0, planHistory(h, own, false).foods.size); assertEquals(2, planHistory(h, own, true).foods.size)
    }

    @Test fun `one workout from two places is one workout`() {
        val run = activityFrom(session(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, "07:00", "07:32"), "Google Health", zone)!!; val same = activityFrom(session(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, "07:01", "07:30"), "Strava", zone)!!
        val lift = activityFrom(session(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, "17:00", "18:00"), "Google Health", zone)!!
        val h = History(emptyList(), listOf("1" to run, "2" to same, "3" to lift))
        assertEquals(listOf("Google Health"), planHistory(h, Existing(), false).activities.filter { it.name == "Run" }.map { it.app })
        // The watch's record of a workout that's in the log
        val logged = Existing(sets = listOf(set(1, "Squat", null, date = "2026-12-20")))
        assertEquals(listOf("Run"), planHistory(h, logged, false).activities.map { it.name })
    }

    @Test fun `imports never change which exercise was primary`() {
        val movements = Movements()
        val mine = listOf(set(1, "Flat Barbell Bench Press", "17:00"), set(2, "Lat Pulldown", "17:20", category = "Back", position = 2))
        assertEquals(listOf(SessionRole.PRIMARY, SessionRole.PRIMARY), assignRoles(mine, movements).map { it.sessionRole })
        // An older file with another press on the same day goes after yours, so yours stays primary
        val csv = "Date,Exercise,Category,Weight (lbs),Reps\n2026-12-23,Incline Dumbbell Bench Press,Chest,60,10\n2026-12-23,Lat Pulldown,Back,120,10\n2026-12-01,Incline Dumbbell Bench Press,Chest,55,10\n"
        val t = readTables("sets.csv", csv.toByteArray()).single()
        val plan = planTable(t, t.kind, mapColumns(t.head, t.kind), ImportOptions(), Existing(sets = mine), zone, today)
        assertEquals(3, plan.sets.size)
        val all = assignRoles(mine + plan.sets.mapIndexed { i, s -> s.copy(id = 100L + i) }, movements).associateBy { it.id }
        assertEquals(listOf(SessionRole.PRIMARY, SessionRole.PRIMARY), listOf(1L, 2L).map { all.getValue(it).sessionRole }); assertEquals(SessionRole.SECONDARY, all.getValue(100).sessionRole); assertEquals(SessionRole.PRIMARY, all.getValue(102).sessionRole)
        // A role you set by hand isn't touched, and one in the file is kept
        val light = mine.map { it.copy(sessionRole = SessionRole.SECONDARY, roleFrom = RoleFrom.YOU) }
        assertEquals(light, assignRoles(light + plan.sets.mapIndexed { i, s -> s.copy(id = 100L + i) }, movements).take(2))
        val marked = readTables("x.csv", exportCsv(light).toByteArray()).single()
        assertEquals(listOf(SessionRole.SECONDARY to RoleFrom.IMPORT, SessionRole.SECONDARY to RoleFrom.IMPORT), planTable(marked, marked.kind, mapColumns(marked.head, marked.kind), ImportOptions(), Existing(), zone, today).sets.map { it.sessionRole to it.roleFrom })
        // Imported sessions aren't sets, so they can't take a slot at all
        assertEquals(mine, assignRoles(mine, movements))
    }

    // ---- Files ----

    private val nutrition = "\uFEFFDate,Meal,Calories,Fat (g),Saturated Fat,Polyunsaturated Fat,Cholesterol,Sodium (mg),Carbohydrates (g),Fiber,Sugar,Protein (g),Note\n" +
        "2026-11-01,Breakfast,412.5,14.2,3.1,0,186,540,38,4,6,31.4,\n2026-11-01,Lunch,\"1,020\",40,9,0,90,1800,96,8,12,62,\"rice, extra\"\n2026-11-01,Dinner,0,0,0,0,0,0,0,0,0,0,\n2026-11-02,Snacks,210,9,2,0,0,120,26,1,18,6,\n"
    private val exercise = "Date,Exercise,Type,Exercise Calories,Exercise Minutes,Sets,Reps Per Set,Pounds,Steps,Note\n2026-11-01,MFP iOS calorie adjustment,Cardio,244,1,,,,6451,\n" +
        "2026-11-01,\"Running (jogging), 5 mph\",Cardio,310,32,,,,,\n2026-11-02,Lat Pulldown,Strength,,,3,10,120,,\n"
    private val weights = "Date,Body Fat %,Weight\n2026-11-01,24.5,171.2\n2026-11-02,,170.6\n"
    private fun plan(name: String, text: String, have: Existing = Existing(), options: ImportOptions = ImportOptions()) = readTables(name, text.toByteArray()).single().let { t -> t to planTable(t, t.kind, mapColumns(t.head, t.kind), options, have, zone, today) }

    @Test fun `MyFitnessPal's nutrition file is read`() {
        val (t, p) = plan("Nutrition-Summary-2026-11-01-to-2026-11-02.csv", nutrition)
        assertEquals(ImportKind.FOOD, t.kind); assertEquals(4, p.rows); assertEquals(mapOf("without calories" to 1), p.skipped)
        val lunch = p.foods[1]
        // "Fat (g)" and not "Saturated Fat", and a comma for thousands
        assertEquals(listOf(Meal.Lunch, 1020.0, 62.0, 96.0, 40.0, "Lunch, all foods", "rice, extra", "Imported"), listOf(lunch.meal, lunch.kcal, lunch.protein, lunch.carbs, lunch.fat, lunch.name, lunch.note, lunch.source.label))
        assertEquals(listOf("2026-11-01", "2026-11-01", "2026-11-02"), p.foods.map { it.date }); assertEquals("3 foods", p.summary)
        // The same file again adds nothing, and a longer one only what's new
        val have = Existing(foods = p.foods.map { it.copy(run = 1) })
        assertEquals(0, plan("n.csv", nutrition, have).second.size); assertEquals(3, plan("n.csv", nutrition, have).second.already)
        assertEquals(listOf("2026-11-03"), plan("n.csv", nutrition + "2026-11-03,Lunch,500,10,1,0,0,0,50,1,1,40,\n", have).second.foods.map { it.date })
        // Two identical rows in one file are two helpings
        assertEquals(2, plan("n.csv", "Date,Food Name,Calories,Protein\n2026-11-01,Coffee,5,0\n2026-11-01,Coffee,5,0\n").second.foods.size)
        // Food from Health Connect on that day would be the same meals again
        val synced = Existing(foods = listOf(food(1, date = "2026-11-01", run = 3, source = FoodSource.HEALTH)))
        assertEquals(1, plan("n.csv", nutrition, synced).second.size); assertEquals(3, plan("n.csv", nutrition, synced, ImportOptions(addToTaken = true)).second.size)
    }

    @Test fun `MyFitnessPal's exercise and weight files are read`() {
        val (t, p) = plan("Exercise-Summary.csv", exercise)
        assertEquals(ImportKind.WORKOUT, t.kind); assertEquals(mapOf("step adjustments" to 1), p.skipped); assertEquals("3 sets and 1 activity", p.summary)
        assertEquals(listOf("Running (jogging), 5 mph", 32, 310.0), p.activities.single().let { listOf(it.name, it.minutes, it.kcal) })
        assertEquals(listOf(120.0 to 10, 120.0 to 10, 120.0 to 10), p.sets.map { it.weight to it.reps }); assertEquals("Back", p.sets[0].category); assertTrue(p.sets.all { it.done && it.at == null })
        assertEquals(0, plan("e.csv", exercise, Existing(sets = p.sets, activities = p.activities)).second.size)
        val (w, body) = plan("Measurement-Summary.csv", weights)
        assertEquals(ImportKind.WEIGHT, w.kind); assertEquals(listOf(BodyEntry("2026-11-01", 171.2, 24.5, IMPORTED), BodyEntry("2026-11-02", 170.6, null, IMPORTED)), body.weights)
        // What you typed in stays, and only the missing half is filled in
        val mine = BodyEntry("2026-11-01", 170.0, null, MANUAL)
        assertEquals(listOf(mine.copy(fat = 24.5)), plan("w.csv", weights, Existing(body = listOf(mine, BodyEntry("2026-11-02", 170.0, 25.0, SYNCED)))).second.weights)
        assertEquals(listOf(154.3), plan("w.csv", "Date;Weight (kg)\n01.11.2026;70,0\n").second.weights.map { it.weight })
        assertEquals(listOf(154.3), plan("w.csv", "Date,Weight\n2026-11-01,70\n", options = ImportOptions(kilograms = true)).second.weights.map { it.weight })
    }

    @Test fun `undoing an import puts weigh-ins back`() {
        val old = BodyEntry("2026-11-01", 170.0, null, MANUAL)
        val saved = plan("w.csv", weights, Existing(body = listOf(old))).second.weights
        val undo = undoText(listOf(4, 5), saved, listOf(old).associateBy { it.date })
        assertEquals(listOf(old, BodyEntry("2026-11-02", null, null, IMPORTED)), withoutImported(undo, saved + BodyEntry("2026-11-09", 169.0, null, MANUAL)))
        // Typed over since, so it's yours
        assertEquals(listOf(old), withoutImported(undo, listOf(saved[0], BodyEntry("2026-11-02", 169.4, null, MANUAL))))
    }

    @Test fun `a zip of files opens as its tables`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, text) in listOf("export/Nutrition-Summary.csv" to nutrition, "export/Exercise-Summary.csv" to exercise, "export/Measurement-Summary.csv" to weights, "readme.html" to "<p>Hi</p>", "empty.csv" to "")) { z.putNextEntry(ZipEntry(n)); z.write(text.toByteArray()); z.closeEntry() } }
        assertEquals(listOf(ImportKind.FOOD, ImportKind.WORKOUT, ImportKind.WEIGHT), readTables("export.zip", out.toByteArray()).map { it.kind })
    }

    @Test fun `JSON is read, nested or not`() {
        val (t, p) = plan("foods.json", """[{"date":"2026-11-01T18:20:00","mealType":"dinner","foodName":"Sinigang","nutrition":{"calories":280,"protein":21,"carbs":14,"fat":15.7}},{"date":"2026-11-02","mealType":"LUNCH","foodName":"Rice","nutrition":{"calories":195}}]""")
        assertEquals(ImportKind.FOOD, t.kind); assertEquals(listOf("Sinigang", "Rice"), p.foods.map { it.name }); assertEquals(listOf(Meal.Dinner, Meal.Lunch), p.foods.map { it.meal }); assertEquals(ms("2026-11-01", "18:20"), p.foods[0].at); assertEquals(21.0, p.foods[0].protein, 0.0)
        // Days with meals with foods
        val (_, deep) = plan("diary.json", """{"diary":[{"date":"2026-11-01","meals":[{"name":"Breakfast","foods":[{"name":"Eggs","calories":140,"protein":12},{"name":"Toast","calories":90,"protein":3}]},{"name":"Dinner","foods":[{"name":"Curry","calories":600,"protein":30}]}]}]}""")
        assertEquals(listOf(Meal.Breakfast to "Eggs", Meal.Breakfast to "Toast", Meal.Dinner to "Curry"), deep.foods.map { it.meal to it.name })
        val both = readTables("all.json", """{"nutrition":[{"date":"2026-11-01","calories":500,"protein":30}],"weight":[{"date":"2026-11-01","weight":171}],"exercise":[{"date":"2026-11-01","exercise":"Run","minutes":30}]}""".toByteArray())
        assertEquals(setOf(ImportKind.FOOD, ImportKind.WEIGHT, ImportKind.WORKOUT), both.map { it.kind }.toSet())
        for ((text, part) in listOf("""{"app":"FitDash","version":3}""" to "Restore", """[{"date":""" to "mistake", "[]" to "no rows", "  " to "empty", "PNG\u0000\u0001" to "isn't a CSV"))
            try { readTables("x", text.toByteArray()); fail(text) } catch (e: ImportProblem) { assertTrue(e.message!!, part in e.message!!) }
    }

    @Test fun `one file can mix kinds of rows`() {
        val tables = readTables("log.csv", "Type,Date,Name,Calories,Protein,Minutes,Weight\nFood,2026-11-01,Oats,300,10,,\nExercise,2026-11-01,Run,250,,30,\nWeight,2026-11-01,,,,,171\n".toByteArray())
        assertEquals(listOf(ImportKind.FOOD, ImportKind.WORKOUT, ImportKind.WEIGHT), tables.map { it.kind })
        assertEquals(listOf("1 food", "1 activity", "1 weigh-in"), tables.map { t -> planTable(t, t.kind, mapColumns(t.head, t.kind), ImportOptions(), Existing(), zone, today).summary })
        // A title above the headings, totals below, and a heading only you can match
        val (t, p) = plan("odd.csv", "My food diary\nDate,Dish,Meal,Kcal,P\n2026-11-01,Oats,Breakfast,300,10\nTotal,,,300,10\n")
        assertEquals("Oats", planTable(t, ImportKind.FOOD, mapColumns(t.head, t.kind) + (Field.FOOD to 1) + (Field.PROTEIN to 4), ImportOptions(), Existing(), zone, today).foods.single().name); assertEquals(mapOf("totals" to 1), p.skipped)
        assertEquals("Choose the column with the calories.", missingColumns(ImportKind.FOOD, mapOf(Field.DATE to 0))); assertNull(missingColumns(ImportKind.WEIGHT, mapOf(Field.DATE to 0, Field.BODY_FAT to 1)))
    }

    @Test fun `dates, times and numbers are read as people write them`() {
        for (s in listOf("2026-11-05", "2026/11/5", "2026-11-05T00:00:00", "2026-11-05T00:00:00Z", "2026-11-05 18:20", "20261105", "Nov 5, 2026", "November 5 2026", "5 Nov 2026", "Thursday, 5 November 2026", "5-Nov-2026")) assertEquals(s, "2026-11-05", readDate(s, false, zone).toString())
        // Early morning in UTC is still the evening before in Toronto
        assertEquals("2026-11-04", readDate("2026-11-05T03:30:00Z", false, zone).toString()); assertEquals("2026-11-05", readDate("05/11/2026", true, zone).toString()); assertEquals("2026-05-11", readDate("05/11/26", false, zone).toString())
        assertEquals(true, dayFirst(listOf("05/11/2026", "13/11/2026"))); assertEquals(false, dayFirst(listOf("11/13/2026"))); assertNull(dayFirst(listOf("05/11/2026"))); assertNull(readDate("31/31/2026", true, zone)); assertNull(readDate("soon", true, zone))
        assertEquals(listOf("18:20", "18:05", "08:15", "null", "null"), listOf("2026-11-05 18:20", "6:05 PM", "8:15", "2026-11-05", "2026-11-05T00:00:00").map { "${readTime(it, zone)}" })
        assertEquals(listOf(1234.5, 1234.0, 12.5, 1234.5, 0.25, 150.0, -5.0, null, null), listOf("1,234.5", "1,234", "12,5", "1.234,5", "0.25", "~150 g", "-5", "", "--").map { readNumber(it) })
        assertEquals(listOf(45.0, 45.0, 45.0, 65.0, 65.5, 32.0, 65.0), listOf("45", "45 min", "0:45", "1:05", "1:05:30", "32:00", "1h 5m").map { readMinutes(it) })
    }

    @Test fun `the settings say how it's going`() {
        val t = 1_000_000_000_000L
        assertEquals("Needs permission to write", syncStatus(true, true, emptySet(), false, null, null, t)); assertEquals("Off", syncStatus(true, false, setOf(SyncKind.FOOD), false, null, t, t))
        assertEquals("Up to date, checked just now", syncStatus(true, true, setOf(SyncKind.FOOD), false, null, t - 10_000, t)); assertEquals("Up to date, checked 3 h ago", syncStatus(true, true, setOf(SyncKind.FOOD), false, null, t - 3 * 3_600_000, t))
        assertEquals("Refused", syncStatus(true, true, setOf(SyncKind.FOOD), false, "Refused", t, t)); assertEquals("Syncing…", syncStatus(true, true, setOf(SyncKind.FOOD), true, "Refused", t, t))
    }
}
