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

/** What every tracker and report can use, so none of them reads the same things again. */
class World(val dao: SetDao, val sets: List<SetEntry>, val raw: List<BodyEntry>, val body: List<BodyEntry>, val food: List<DayFood>, val me: Me, val t: Targets, val day: Day, val movements: Movements, val live: Boolean,
    val changed: () -> Unit, val openLog: () -> Unit, val openFood: (String?) -> Unit, val openBody: () -> Unit, val settings: (SettingsPage) -> Unit, val go: (Place) -> Unit)

/** Every page behind All Trackers. `words` are what a search finds it by, next to its title. */
enum class Place(val title: String, val group: String, val about: String, val words: String = "") {
    SEARCH("Search", "", ""),
    NUTRIENTS("Nutrients", "Nutrition", "Vitamins, minerals and where they came from", "micronutrients fiber sodium sugar vitamin mineral source"),
    PLAN("Meal Plan", "Nutrition", "A week of meals, and into the diary with one tap", "planner week recipe schedule"),
    SHOPPING("Shopping List", "Nutrition", "From your meal plan, or by hand", "groceries"),
    FITS("What Fits Today", "Nutrition", "Your foods and recipes for what's left of the day", "suggest remaining macros ideas"),
    WATER("Water", "Habits", "Drinks and your daily target", "hydration drink glass"),
    FASTING("Fasting", "Habits", "Countdown, windows and history", "intermittent 16:8 window"),
    MOOD("Mood", "Habits", "One entry a day, with a calendar", "feeling"),
    CHECKIN("Daily Check-in", "Habits", "Energy, stress, soreness and more", "wellbeing motivation hunger"),
    CAFFEINE("Caffeine", "Habits", "What you had and about how much is left", "coffee tea energy drink"),
    MEDS("Medication & Supplements", "Habits", "Doses, taken or skipped", "medicine pill vitamin reminder"),
    MUSCLES("Muscle Map", "Training", "Weekly sets for each muscle", "volume anatomy body sets chest back legs"),
    PROGRAMS("Programs", "Training", "Several weeks of routines with phases", "plan weeks deload mesocycle"),
    RECORDS("Personal Records", "Training", "Every record you've set", "pr max 1rm best"),
    LOAD("Load & Recovery", "Training", "This week against the last four, and when to ease off", "deload fatigue volume rest"),
    CONSISTENCY("Consistency", "Training", "Streaks, calendar and missed workouts", "streak frequency calendar"),
    CARDIO("Cardio", "Training", "Runs, rides, swims and their records", "running walking cycling swimming hiking rowing treadmill pace distance"),
    PLATES("Plate Calculator", "Training", "What goes on each side of the bar", "barbell weight load"),
    MEASURES("Measurements", "Body", "Waist, arms, legs and your own", "waist hips chest neck arms thighs calves tape"),
    PHOTOS("Progress Photos", "Body", "Private, on this phone only", "pictures before after compare"),
    OUTLOOK("Weight Trend & Goals", "Body", "Pace, goal date, body fat goal and plateaus", "projection plateau body fat goal"),
    SLEEP("Sleep Details", "Health", "Stages, consistency and sleep debt", "deep rem light awake efficiency bedtime"),
    RECOVERY("Heart & Recovery", "Health", "HRV, resting heart rate, VO2 max and oxygen", "hrv heart rate variability vo2 spo2 oxygen breathing baseline"),
    PRESSURE("Blood Pressure", "Health", "Readings with pulse", "systolic diastolic"),
    GLUCOSE("Blood Glucose", "Health", "Fasting and after meals", "sugar cgm diabetes"),
    REPORTS("Reports", "Insights", "Your own mix of numbers, compared and exported", "export csv compare custom chart"),
    YEAR("Year in Review", "Insights", "The whole year on one page", "annual summary share")
}

/** The page behind a place, with its title and the way back. */
@Composable
fun PlaceScreen(place: Place, w: World, back: () -> Unit) {
    BackHandler(onBack = back)
    if (place == Place.SEARCH) { SearchScreen(w, back); return }
    Page({ TopBar(place.title, back) }) {
        Column(Modifier.weight(1f).pageScroll().padding(top = 4.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (place) {
                Place.SEARCH -> {}
                Place.NUTRIENTS -> NutrientsPlace(w); Place.PLAN -> PlanPlace(w); Place.SHOPPING -> ShoppingPlace(); Place.FITS -> FitsPlace(w)
                Place.WATER -> WaterPlace(); Place.FASTING -> FastingPlace(); Place.MOOD -> MoodPlace(); Place.CHECKIN -> CheckInPlace(); Place.CAFFEINE -> CaffeinePlace(); Place.MEDS -> MedsPlace()
                Place.MUSCLES -> MusclesPlace(w); Place.PROGRAMS -> ProgramsPlace(w); Place.RECORDS -> RecordsPlace(w); Place.LOAD -> LoadPlace(w); Place.CONSISTENCY -> ConsistencyPlace(w); Place.CARDIO -> CardioPlace(w); Place.PLATES -> PlatesPlace(null)
                Place.MEASURES -> MeasuresPlace(); Place.PHOTOS -> PhotosPlace(w); Place.OUTLOOK -> OutlookPlace(w)
                Place.SLEEP -> SleepPlace(w); Place.RECOVERY -> RecoveryPlace(w); Place.PRESSURE -> PressurePlace(); Place.GLUCOSE -> GlucosePlace()
                Place.REPORTS -> ReportsPlace(w); Place.YEAR -> YearPlace(w)
            }
        }
    }
}

/** Everything there is, in groups. */
@Composable
fun HubScreen(w: World, back: () -> Unit) = Page({
    TopBar("All Trackers", back, "Back to dashboard") { IconBtn(Ico.Search, "Search everything") { w.go(Place.SEARCH) } }
}) {
    Column(Modifier.weight(1f).pageScroll().padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Place.entries.filter { it.group.isNotEmpty() }.groupBy { it.group }.forEach { (group, places) ->
            GroupTitle(group)
            Rows(*places.map { p -> @Composable { SettingRow(p.title, detail = p.about) { w.go(p) } } }.toTypedArray())
        }
    }
}

// ---- Search ----

/** `open` is null for something that's only worth knowing. */
private class Hit(val title: String, val detail: String, val open: (() -> Unit)?)

/** Settings by what you'd want to do there. */
val settingWords = mapOf(
    SettingsPage.PROFILE to "name photo avatar", SettingsPage.GOALS to "change protein goal calories macros carbs fat calorie calculation target", SettingsPage.WEIGHT to "goal weight body fat pace bodyweight", SettingsPage.BODY to "height sex dexa scan calibration",
    SettingsPage.STRENGTH to "strength standards mapping level", SettingsPage.ACTIVITY to "steps goal workouts per week sleep goal", SettingsPage.ACTIVE_DAY to "active day hours", SettingsPage.SLEEP to "bedtime reminder wake time", SettingsPage.WORKOUT to "rest timer weight step rpe rir effort units",
    SettingsPage.PORTIONS to "hand palm fist portion", SettingsPage.AI to "api key gemini openrouter groq ollama ai provider coach", SettingsPage.NO_KEY to "copy paste prompt", SettingsPage.FOODS to "food database usda fatsecret open food facts barcode",
    SettingsPage.APPS to "connect apps devices strava garmin fitbit oura", SettingsPage.HEALTH to "connect health connect permissions sync mock sample data", SettingsPage.GOOGLE to "google health oauth client sign in", SettingsPage.RENPHO to "scale renpho", SettingsPage.WIDGETS to "home screen widget",
    SettingsPage.BACKUP to "backup restore export csv fitnotes", SettingsPage.MEALS to "meal names order rename breakfast custom meals", SettingsPage.NUTRIENTS to "nutrient goals fiber sodium vitamins", SettingsPage.DIET to "allergies allergens gluten lactose vegan vegetarian dietary restrictions",
    SettingsPage.REMINDERS to "enable reminders notifications water weight meals workout medication", SettingsPage.DASHBOARD to "dashboard cards order hide presets layout", SettingsPage.AUTOMATION to "tasker nfc tag quick settings tile shortcuts automation", SettingsPage.UNITS to "change units water ounces glucose mmol")

fun findSettings(query: String): List<SettingsPage> = query.lowercase().split(" ").filter { it.isNotBlank() }.let { words ->
    if (words.isEmpty()) emptyList() else settingWords.filter { (page, text) -> words.all { w -> "${page.title.lowercase()} $text".split(" ").any { it.startsWith(w) } } }.keys.toList() }

fun findPlaces(query: String): List<Place> = query.lowercase().split(" ").filter { it.isNotBlank() }.let { words ->
    if (words.isEmpty()) emptyList() else Place.entries.filter { p -> p.group.isNotEmpty() && words.all { w -> "${p.title} ${p.about} ${p.words}".lowercase().split(" ", ",").any { it.startsWith(w) } } } }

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
    val hits = remember(q, saved, recipes, measures, logged, w.sets) {
        if (q.length < 2) emptyList() else {
            val words = q.lowercase().split(" ").filter { it.isNotBlank() }
            fun fits(text: String) = text.lowercase().let { t -> words.all { it in t } }
            listOf(
                "Pages" to findPlaces(q).map { p -> Hit(p.title, p.about) { w.go(p) } },
                "Settings" to findSettings(q).map { p -> Hit(p.title, "Settings") { w.settings(p) } },
                "Recipes" to recipes.filter { fits(it.name + " " + it.tags.orEmpty()) }.take(8).map { r -> Hit(r.name, r.labels.joinToString().ifEmpty { "Saved recipe" }) { w.openFood("recipe:${r.id}") } },
                "Foods" to findSaved(q, saved).take(8).map { f -> Hit(f.name, listOf(f.brand, "${Math.round(f.kcal)} kcal per ${if (f.perServing) "serving" else "100 ${if (f.ml) "ml" else "g"}"}").filter { it.isNotBlank() }.joinToString(", ")) { w.openFood("food:${f.id}") } },
                "Food Diary" to logged.take(8).map { e -> Hit(e.name, "${dayTitle(LocalDate.parse(e.date))}, ${e.meal}, ${Math.round(e.macros.kcal)} kcal") { w.openFood("day:${e.date}") } },
                "Exercises" to library(w.sets, emptyList()).filter { fits(it.name) }.take(8).map { l -> w.sets.filter { it.exercise == l.name && it.done }.let { mine -> Hit(l.name, if (mine.isEmpty()) l.category else "${mine.map { it.date }.distinct().size} workouts, last ${dayTitle(LocalDate.parse(mine.maxOf { it.date }))}", w.openLog) } },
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
        ActionRow(Ico.Search, "Search Everything", action = then { w.go(Place.SEARCH) })
    }
}

/** Finishes what it started, also when the panel or the screen that started it is gone by then. */
fun keep(work: suspend () -> Unit) { HealthSync.scope.launch { work() } }
