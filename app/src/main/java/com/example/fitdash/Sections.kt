package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.launch

/** What every page can use, so none of them reads the same things again, and where it can lead. */
class World(val dao: SetDao, val sets: List<SetEntry>, val raw: List<BodyEntry>, val body: List<BodyEntry>, val food: List<DayFood>, val me: Me, val t: Targets, val day: Day, val movements: Movements, val live: Boolean,
    val changed: () -> Unit, val openLog: () -> Unit, val openFood: (String?) -> Unit, val settings: (SettingsPage) -> Unit, val go: (Place) -> Unit, val open: (Section) -> Unit, val desk: CoachDesk? = null)

/** The parts of a tab, side by side at its top. The first one is where the tab opens. */
enum class Section(val tab: Tab, val label: String, val title: String) {
    DIARY(Tab.FOOD, "Diary", "Food Diary"), NUTRITION(Tab.FOOD, "Nutrition", "Nutrition"), RECIPES(Tab.FOOD, "Recipes", "Recipes"),
    LOG(Tab.WORKOUTS, "Log", "Workout Log"), PROGRAMS(Tab.WORKOUTS, "Programs", "Programs and Routines"), ANALYSIS(Tab.WORKOUTS, "Analysis", "Training Analysis"), CARDIO(Tab.WORKOUTS, "Cardio", "Cardio"),
    OVERVIEW(Tab.PROGRESS, "Overview", "Progress"), BODY(Tab.PROGRESS, "Body", "Body"), STRENGTH(Tab.PROGRESS, "Strength", "Strength"), REVIEW(Tab.PROGRESS, "Review", "Review"),
    RECOVERY(Tab.HEALTH, "Recovery", "Health"), SLEEP(Tab.HEALTH, "Sleep", "Sleep"), VITALS(Tab.HEALTH, "Vitals", "Vitals"), WELLNESS(Tab.HEALTH, "Wellness", "Wellness");
    companion object { fun of(tab: Tab) = entries.filter { it.tab == tab } }
}

/** The parts that are one scrolling page. The diary, the workout log, programs, recipes, the overview and the body have screens of their own. `date` and `turn` are the diary's day. */
@Composable
fun SectionScreen(section: Section, w: World, date: LocalDate, turn: (LocalDate) -> Unit, back: () -> Unit) {
    val today = LocalDate.now()
    // How many days or weeks from now the page is about, kept for each part while you look at the others
    var steps by rememberSaveable { mutableStateOf(hashMapOf<Section, Int>()) }
    val at = steps[section] ?: 0
    val go = { n: Int -> steps = HashMap(steps).apply { put(section, n) } }
    val day = today.plusDays(at.toLong())
    val monday = startOfWeek(today).plusWeeks(at.toLong())
    val byDay = { d: LocalDate -> go(daysBetween(today, d)) }
    var adding by remember { mutableStateOf(false) }
    // Nutrition looks at one day or at a whole week
    var week by rememberSaveable { mutableStateOf(false) }
    Page({
        when (section) {
            Section.NUTRITION -> SectionTop(section, w.open, back, { if (week) WeekBar(daysBetween(startOfWeek(today), startOfWeek(date)) / 7) { turn(minOf(startOfWeek(today).plusWeeks(it.toLong()).plusDays(date.dayOfWeek.value - 1L), today)) } else DayBar(date, 7, change = turn) }) { IconBtn(Ico.Pencil, "Nutrient goals") { w.settings(SettingsPage.NUTRIENTS) } }
            Section.ANALYSIS -> SectionTop(section, w.open, back, { WeekBar(at, change = go) }) { IconBtn(Ico.Trophy, "All Records") { w.go(Place.RECORDS) } }
            Section.CARDIO -> SectionTop(section, w.open, back, { WeekBar(at, change = go) }) { IconBtn(Ico.Plus, "Add an activity") { adding = true } }
            Section.SLEEP -> SectionTop(section, w.open, back, { DayBar(day, title = ::nightTitle, change = byDay) }) { IconBtn(Ico.Clock, "Bedtime and reminder") { w.settings(SettingsPage.SLEEP) } }
            Section.WELLNESS -> SectionTop(section, w.open, back, { DayBar(day, change = byDay) }) { IconBtn(Ico.Clock, "Reminders") { w.settings(SettingsPage.REMINDERS) } }
            else -> SectionTop(section, w.open, back)
        }
    }, section.tab, keyboard = false) {
        // Every part starts at its top
        key(section) { Column(Modifier.weight(1f).pageScroll().padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (section) {
                Section.NUTRITION -> NutritionSection(w, date, week) { week = it }
                Section.ANALYSIS -> AnalysisSection(w, monday); Section.CARDIO -> CardioPlace(w, monday, adding) { adding = it }
                Section.STRENGTH -> StrengthSection(w); Section.REVIEW -> ReviewSection(w)
                Section.RECOVERY -> RecoverySection(w); Section.SLEEP -> SleepPlace(w, day, byDay); Section.VITALS -> VitalsSection(w); Section.WELLNESS -> WellnessSection(w, day)
                Section.DIARY, Section.RECIPES, Section.LOG, Section.PROGRAMS, Section.OVERVIEW, Section.BODY -> {}
            }
        } }
    }
}

/** A night goes by the morning it ended on. */
fun nightTitle(morning: LocalDate): String = if (morning == LocalDate.now()) "Last Night" else dayTitle(morning)

/**
 * Everything that can be looked up, linked to or opened from a reminder. One with a `section` is a part of a tab, and the others are pages behind one, with
 * their tab lit up. `words` are what a search finds it by, next to its title.
 */
enum class Place(val title: String, val tab: Tab, val section: Section?, val about: String, val words: String = "") {
    SEARCH("Search", Tab.HOME, null, ""),
    NUTRIENTS("Nutrition Details", Tab.FOOD, Section.NUTRITION, "Calories, macros, vitamins and minerals, by day or week", "micronutrients nutrients fiber sodium sugar vitamin mineral source allergens quality"),
    RECIPES("Recipes, Meals & Foods", Tab.FOOD, Section.RECIPES, "Your dishes, foods you eat together, and your own foods", "cook dish scale import screenshot website link my foods bundle"),
    SHOPPING("Shopping List", Tab.FOOD, null, "From your recipes, or by hand", "groceries"),
    FITS("What Fits Today", Tab.FOOD, null, "Your foods and recipes for what's left of the day", "suggest remaining macros ideas"),
    WATER("Water", Tab.FOOD, null, "Drinks and your daily target", "hydration drink glass"),
    CAFFEINE("Caffeine", Tab.FOOD, null, "What you had and about how much is left", "coffee tea energy drink"),
    MUSCLES("Muscle Map", Tab.WORKOUTS, Section.ANALYSIS, "Weekly sets for each muscle, and how balanced they are", "volume anatomy body sets chest back legs balance analysis"),
    PROGRAMS("Programs & Routines", Tab.WORKOUTS, Section.PROGRAMS, "Your routines, and programs that plan them over weeks", "plan weeks deload mesocycle split day"),
    CARDIO("Cardio", Tab.WORKOUTS, Section.CARDIO, "Runs, rides, swims and their records", "running walking cycling swimming hiking rowing treadmill pace distance activity"),
    RECORDS("Personal Records", Tab.WORKOUTS, null, "Every record you've set", "pr max 1rm best"),
    LOAD("Load & Recovery", Tab.WORKOUTS, null, "This week against the last four, and when to ease off", "deload fatigue volume rest"),
    CONSISTENCY("Consistency", Tab.WORKOUTS, null, "Streaks, calendar and missed workouts", "streak frequency calendar"),
    PLATES("Plate Calculator", Tab.WORKOUTS, null, "What goes on each side of the bar", "barbell weight load"),
    OUTLOOK("Body", Tab.PROGRESS, Section.BODY, "Weight, body fat, pace, goal date and plateaus", "projection plateau body fat goal weight trend dexa composition"),
    STRENGTH("Strength", Tab.PROGRESS, Section.STRENGTH, "Your level and how each lift goes up", "level standards progression e1rm"),
    REPORTS("Reports", Tab.PROGRESS, Section.REVIEW, "Your own mix of numbers, compared and exported", "export csv compare custom chart review"),
    MEASURES("Measurements", Tab.PROGRESS, null, "Waist, arms, legs and your own", "waist hips chest neck arms thighs calves tape"),
    PHOTOS("Progress Photos", Tab.PROGRESS, null, "Private, on this phone only", "pictures before after compare"),
    YEAR("Year in Review", Tab.PROGRESS, null, "The whole year on one page", "annual summary share"),
    RECOVERY("Recovery", Tab.HEALTH, Section.RECOVERY, "HRV, resting heart rate, VO2 max and oxygen", "hrv heart rate variability vo2 spo2 oxygen breathing baseline health"),
    SLEEP("Sleep", Tab.HEALTH, Section.SLEEP, "Stages, consistency and sleep debt", "deep rem light awake efficiency bedtime"),
    VITALS("Vitals", Tab.HEALTH, Section.VITALS, "Blood pressure and glucose at a glance", "blood pressure glucose"),
    PRESSURE("Blood Pressure", Tab.HEALTH, null, "Readings with pulse", "systolic diastolic"),
    GLUCOSE("Blood Glucose", Tab.HEALTH, null, "Fasting and after meals", "sugar cgm diabetes"),
    WELLNESS("Wellness", Tab.HEALTH, Section.WELLNESS, "Mood, check-in, fasting and doses for today", "wellbeing feeling habits"),
    MOOD("Mood", Tab.HEALTH, null, "One entry a day, with a calendar", "feeling"),
    CHECKIN("Daily Check-in", Tab.HEALTH, null, "Energy, stress, soreness and more", "wellbeing motivation hunger"),
    FASTING("Fasting", Tab.HEALTH, null, "Countdown, windows and history", "intermittent 16:8 window"),
    MEDS("Medication & Supplements", Tab.HEALTH, null, "Doses, taken or skipped", "medicine pill vitamin reminder")
}

/** A page behind a tab, with its title and the way back. */
@Composable
fun PlaceScreen(place: Place, w: World, back: () -> Unit) {
    BackHandler(onBack = back)
    if (place == Place.SEARCH) { SearchScreen(w, back); return }
    // The pages that are about one day have it in the same bar as the tabs do
    val daily = place in setOf(Place.WATER, Place.CAFFEINE, Place.MOOD, Place.CHECKIN, Place.MEDS)
    var epoch by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    val date = LocalDate.ofEpochDay(epoch)
    val turn = { d: LocalDate -> epoch = d.toEpochDay() }
    Page({ TopBar(place.title, back); if (daily) Box(Modifier.padding(bottom = 10.dp)) { DayBar(date, change = turn) } }, place.tab) {
        Column(Modifier.weight(1f).pageScroll().padding(top = 4.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (place) {
                Place.SHOPPING -> ShoppingPlace(); Place.FITS -> FitsPlace(w); Place.WATER -> WaterPlace(date); Place.CAFFEINE -> CaffeinePlace(date)
                Place.RECORDS -> RecordsPlace(w); Place.LOAD -> LoadPlace(w); Place.CONSISTENCY -> ConsistencyPlace(w); Place.PLATES -> PlatesPlace(null)
                Place.MEASURES -> MeasuresPlace(); Place.PHOTOS -> PhotosPlace(w); Place.YEAR -> YearPlace(w)
                Place.PRESSURE -> PressurePlace(); Place.GLUCOSE -> GlucosePlace()
                Place.MOOD -> MoodPlace(date, turn); Place.CHECKIN -> CheckInPlace(date); Place.FASTING -> FastingPlace(); Place.MEDS -> MedsPlace(date)
                // Parts of a tab never get here
                else -> {}
            }
        }
    }
}

// ---- Search ----

/** `open` is null for something that's only worth knowing. */
private class Hit(val title: String, val detail: String, val open: (() -> Unit)?)

/** Settings by what you'd want to do there. */
val settingWords = mapOf(
    SettingsPage.PROFILE to "name photo avatar", SettingsPage.GOALS to "change protein goal calories macros carbs fat calorie calculation target", SettingsPage.WEIGHT to "goal weight body fat pace bodyweight", SettingsPage.BODY to "height sex dexa scan calibration",
    SettingsPage.STRENGTH to "strength standards mapping level", SettingsPage.ACTIVITY to "steps goal workouts per week sleep goal", SettingsPage.ACTIVE_DAY to "active day hours", SettingsPage.SLEEP to "bedtime reminder wake time wind-down wake-up alarm challenge snooze puzzle test night", SettingsPage.ALARM to "alarm clock wake up snooze puzzle math ring", SettingsPage.TAGS to "primary secondary tags fresh tired strength", SettingsPage.MUSCLES to "muscle map mapping exercises",
    SettingsPage.DELETED to "deleted exercise restore bring back", SettingsPage.WORKOUT to "rest timer notification countdown weight step rpe rir effort units",
    SettingsPage.PORTIONS to "hand palm fist portion", SettingsPage.AI to "api key gemini openrouter groq ollama ai provider coach", SettingsPage.NO_KEY to "copy paste prompt", SettingsPage.FOODS to "food database usda fatsecret open food facts barcode upload account share",
    SettingsPage.APPS to "connect apps devices strava garmin fitbit oura", SettingsPage.HEALTH to "connect health connect permissions sync mock sample data", SettingsPage.GOOGLE to "google health oauth client sign in", SettingsPage.RENPHO to "scale renpho", SettingsPage.RINGCONN to "ring ringconn smart ring sleep heart oxygen", SettingsPage.WIDGETS to "home screen widget",
    SettingsPage.BACKUP to "backup restore export import csv fitnotes google drive sync cloud data", SettingsPage.HUB_LOOK to "appearance theme look dark light glass template color accent", SettingsPage.HUB_NOTES to "notifications", SettingsPage.HUB_APP to "update version setup guide diagnostics", SettingsPage.CRASHES to "diagnostics crash log bug closed problem error safe mode", SettingsPage.ABOUT to "credits support kofi licenses about",
    SettingsPage.HUB_WORKOUTS to "cardio tracking training", SettingsPage.HUB_GOALS to "smart pace macro display", SettingsPage.HUB_FOOD to "keep meal photos", SettingsPage.HUB_AI to "artificial intelligence", SettingsPage.MEALS to "meal names order rename breakfast custom meals", SettingsPage.NUTRIENTS to "nutrient goals fiber sodium vitamins", SettingsPage.DIET to "allergies allergens gluten lactose vegan vegetarian dietary restrictions",
    SettingsPage.REMINDERS to "enable reminders notifications water weight meals workout medication", SettingsPage.DASHBOARD to "dashboard cards order hide presets layout home", SettingsPage.AUTOMATION to "tasker nfc tag quick settings tile shortcuts automation", SettingsPage.UNITS to "change units water ounces glucose mmol")

fun findSettings(query: String): List<SettingsPage> = query.lowercase().split(" ").filter { it.isNotBlank() }.let { words ->
    if (words.isEmpty()) emptyList() else settingWords.filter { (page, text) -> words.all { w -> "${page.title.lowercase()} $text".split(" ").any { it.startsWith(w) } } }.keys.toList() }

fun findPlaces(query: String): List<Place> = query.lowercase().split(" ").filter { it.isNotBlank() }.let { words ->
    if (words.isEmpty()) emptyList() else Place.entries.filter { p -> p != Place.SEARCH && words.all { w -> "${p.title} ${p.about} ${p.words}".lowercase().split(" ", ",").any { it.startsWith(w) } } } }

@Composable
private fun SearchScreen(w: World, back: () -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val foods = remember { database(context).food() }
    val track = rememberTrack()
    val saved by remember { foods.foods() }.collectAsState(emptyList())
    val recipes by remember { foods.recipes() }.collectAsState(emptyList())
    val measures by remember { track.measures() }.collectAsState(emptyList())
    var logged by remember { mutableStateOf<List<FoodLogEntry>>(emptyList()) }
    val q = query.trim()
    LaunchedEffect(q) { logged = if (q.length < 2) emptyList() else { kotlinx.coroutines.delay(150); attempt { foods.findLogged(q) }.getOrDefault(emptyList()) } }
    val kept by remember { w.dao.exercises() }.collectAsState(emptyList())
    val hits = remember(q, saved, recipes, measures, logged, w.sets, kept) {
        if (q.length < 2) emptyList() else {
            val words = q.lowercase().split(" ").filter { it.isNotBlank() }
            fun fits(text: String) = text.lowercase().let { t -> words.all { it in t } }
            listOf(
                "Pages" to findPlaces(q).map { p -> Hit(p.title, p.about) { w.go(p) } },
                "Settings" to findSettings(q).map { p -> Hit(p.title, "Settings") { w.settings(p) } },
                "Recipes" to recipes.filter { fits(it.name + " " + it.tags.orEmpty()) }.take(8).map { r -> Hit(r.name, r.labels.joinToString().ifEmpty { "Saved recipe" }) { w.openFood("recipe:${r.id}") } },
                "Foods" to findSaved(q, saved).take(8).map { f -> Hit(f.name, listOf(f.brand, "${Math.round(f.kcal)} kcal per ${if (f.perServing) "serving" else "100 ${if (f.ml) "ml" else "g"}"}").filter { it.isNotBlank() }.joinToString(", ")) { w.openFood("food:${f.id}") } },
                "Food Diary" to logged.take(8).map { e -> Hit(e.name, "${dayTitle(LocalDate.parse(e.date))}, ${e.meal}, ${Math.round(e.macros.kcal)} kcal") { w.openFood("day:${e.date}") } },
                "Exercises" to library(w.sets, kept).filter { fits(it.name) }.take(8).map { l -> w.sets.filter { it.exercise == l.name && it.done }.let { mine -> Hit(l.name, if (mine.isEmpty()) l.category else "${mine.map { it.date }.distinct().size} workouts, last ${dayTitle(LocalDate.parse(mine.maxOf { it.date }))}", w.openLog) } },
                "Measurements" to measures.filter { fits(it.name) }.groupBy { it.name }.map { (name, l) -> Hit(name, "${fmt(l.last().value)} in, ${dayTitle(LocalDate.parse(l.last().date))}") { w.go(Place.MEASURES) } }
            ).filter { it.second.isNotEmpty() }
        }
    }
    Page({ TopBar("Search", back); Entry(query, { query = it }, null, Modifier.fillMaxWidth().padding(bottom = 10.dp), placeholder = "Foods, exercises, settings and more") }) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(top = pagePad.top, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hits.isEmpty()) item { Text(if (q.length < 2) "Type at least two letters." else "Nothing found for \"$q\".", color = Muted, fontSize = 15.sp) }
            items(hits, key = { it.first }) { (group, list) -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { GroupTitle(group); Rows(*list.map { h -> @Composable { SettingRow(h.title, detail = h.detail, onClick = h.open) } }.toTypedArray()) } }
        }
    }
}

// ---- Quick actions ----

/** What you do most, from anywhere on the dashboard. */
@Composable
fun QuickActionsPanel(w: World, close: () -> Unit) {
    val context = LocalContext.current
    var weighing by remember { mutableStateOf(false) }
    if (weighing) { LogBodyPanel(w.raw, close) { keep { w.dao.saveBody(listOf(it)) } }; return }
    fun then(act: () -> Unit) = { close(); act() }
    Panel("Quick Actions", close) {
        ActionRow(Ico.Plus, "Add Food", action = then { w.openFood("add") })
        ActionRow(Ico.Barcode, "Scan Barcode", action = then { w.openFood("barcode") })
        ActionRow(Ico.Camera, "Scan Meal", action = then { w.openFood("scan") })
        ActionRow(Ico.Pencil, "Quick Add Calories", action = then { w.openFood("quick") })
        val cup = waterCups(context).first()
        ActionRow(Ico.Drop, "Add ${waterText(context, cup)} of Water", action = then { keep { addWater(context, cup) }; toast(context, "Added ${waterText(context, cup)}") })
        ActionRow(Ico.Dumbbell, "Start Workout", action = then(w.openLog))
        ActionRow(Ico.Trend, "Log Weight") { weighing = true }
        ActionRow(Ico.Person, "Add Measurement", action = then { w.go(Place.MEASURES) })
        ActionRow(Ico.Smile, "How Are You Today?", action = then { w.open(Section.WELLNESS) })
    }
}

/** Finishes what it started, also when the panel or the screen that started it is gone by then. */
fun keep(work: suspend () -> Unit) { HealthSync.scope.launch { work() } }
