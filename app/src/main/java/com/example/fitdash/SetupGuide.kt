package com.example.fitdash

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// ---- Whether the guide has been finished, in DataStore ----

enum class SetupStep { BACKUP, PROFILE, LOOK, HEALTH, WEARABLE, EXTRAS, SUMMARY }

val SETUP_STEPS = SetupStep.entries.size

/** `completed` is null until it's been decided whether this is a new user. */
data class SetupState(val completed: Boolean?, val step: Int)

class SetupStore(private val data: DataStore<Preferences>) {
    private val completed = booleanPreferencesKey("onboardingCompleted")
    private val step = intPreferencesKey("onboardingStep")

    val state: Flow<SetupState> = data.data.map { SetupState(it[completed], (it[step] ?: 0).coerceIn(0, SETUP_STEPS - 1)) }

    /** Also starts it over. */
    suspend fun begin() { data.edit { it[completed] = false; it[step] = 0 } }
    /** Remembered, so closing the app halfway doesn't start over. */
    suspend fun goTo(n: Int) { data.edit { it[step] = n.coerceIn(0, SETUP_STEPS - 1) } }
    suspend fun finish() { data.edit { it[completed] = true; it[step] = 0 } }
}

private val Context.setupData: DataStore<Preferences> by preferencesDataStore("setup", ReplaceFileCorruptionHandler { emptyPreferences() })
fun setupStore(c: Context) = SetupStore(c.applicationContext.setupData)

/** Someone who's been using the app gets an update, not a welcome. They can still open the guide from Settings. */
fun alreadyUsed(p: SharedPreferences, sets: Int, weighIns: Int) = sets > 0 || weighIns > 0 || listOf("live", "name", "kcal", "goal_weight", "coach_text", "coach_today_text").any { p.contains(it) }

// ---- Daily targets worked out from your answers ----

enum class ActivityLevel(val label: String, val detail: String, val factor: Double) {
    LOW("Mostly sitting", "Desk work, little walking", 1.2),
    LIGHT("Lightly active", "Some walking, or 1 to 3 workouts a week", 1.375),
    MODERATE("Active", "On your feet a lot, or 3 to 5 workouts a week", 1.55),
    HIGH("Very active", "Physical work, or 6 to 7 workouts a week", 1.725)
}

/** Pounds a week, and the phase the calorie check-ins should follow. */
enum class GoalPace(val label: String, val perWeek: Double, val phase: String) {
    LOSE_ONE("Lose 1 lb a week", -1.0, "Cut"),
    LOSE_HALF("Lose 0.5 lb a week", -0.5, "Cut"),
    HOLD("Stay about the same", 0.0, "Recomp"),
    GAIN_QUARTER("Gain 0.25 lb a week", 0.25, "Lean bulk"),
    GAIN_HALF("Gain 0.5 lb a week", 0.5, "Lean bulk")
}

data class SetupAnswers(val age: Int?, val sex: String?, val inches: Double?, val pounds: Double?, val goal: Double?, val activity: ActivityLevel?, val pace: GoalPace?)

/** `upkeep` is what would keep your weight level. `notes` says where a limit changed the result. */
data class StartTargets(val kcal: Int, val protein: Int, val carbs: Int, val fat: Int, val upkeep: Int, val notes: List<String>) {
    val saved get() = "$kcal/$protein/$carbs/$fat"
}

/** The lowest weight in the healthy BMI range for adults (18.5), in pounds. */
fun lowestHealthy(inches: Double) = 18.5 * (inches * 0.0254) * (inches * 0.0254) / 0.45359237

/**
 * Mifflin-St Jeor for what the body burns at rest, times how active you are, plus 500 kcal a day for each pound a week. Protein is 0.9 g per pound of
 * the lower of your weight and your goal, fat about 28% of calories, and carbs are the rest. Null until everything it needs is filled in.
 */
fun startTargets(a: SetupAnswers): StartTargets? {
    val age = a.age?.takeIf { it in 13..100 } ?: return null
    val female = when (a.sex) { "Female" -> true; "Male" -> false; else -> return null }
    val inches = a.inches?.takeIf { it in 48.0..96.0 } ?: return null
    val pounds = a.pounds?.takeIf { it in 60.0..900.0 } ?: return null
    val activity = a.activity ?: return null
    val pace = a.pace ?: return null
    val notes = mutableListOf<String>()
    val rest = 10 * pounds * 0.45359237 + 6.25 * inches * 2.54 - 5 * age + if (female) -161 else 5
    val upkeep = rest * activity.factor
    val healthy = lowestHealthy(inches)
    var perWeek = pace.perWeek
    if (perWeek < 0 && age < 18) { perWeek = 0.0; notes += "Under 18, losing weight is best planned with a doctor, so this keeps your weight level." }
    else if (perWeek < 0 && pounds <= healthy) { perWeek = 0.0; notes += "Your weight is already at the low end of the healthy range for your height, so this keeps it level." }
    else if (perWeek < 0 && a.goal != null && a.goal < healthy) notes += "That goal is below the healthy range for your height, which starts around ${healthy.roundToInt()} lbs. A higher goal, or a word with a doctor first, is safer."
    var kcal = upkeep + perWeek * 500
    // No more than a quarter below upkeep, and never under the floor the calorie check-ins use as well
    if (kcal < upkeep * 0.75) { kcal = upkeep * 0.75; notes += "That pace would cut more than a quarter of what you burn, so the target is a little higher and the pace a little slower." }
    val floor = if (female) 1200.0 else 1500.0
    if (kcal < floor) { kcal = floor; notes += "It doesn't go below %,d kcal a day.".format(floor.toInt()) }
    if (a.goal != null && ((pace.perWeek < 0 && a.goal > pounds) || (pace.perWeek > 0 && a.goal < pounds))) notes += "Your goal weight and your pace point in different directions."
    val total = (kcal / 10).roundToInt() * 10
    val basis = minOf(pounds, a.goal?.takeIf { it >= healthy } ?: pounds)
    fun fives(x: Double) = (x / 5).roundToInt() * 5
    val protein = fives(minOf(basis * 0.9, total * 0.35 / 4))
    val fat = fives(total * 0.28 / 9)
    return StartTargets(total, protein, ((total - protein * 4 - fat * 9) / 4.0).roundToInt().coerceAtLeast(0), fat, (upkeep / 10).roundToInt() * 10, notes)
}

/**
 * Whether the guide may set the targets by itself: when there are none, or when they're still the ones it set. Targets you typed yourself are only
 * replaced when you tap the button. `current` is what's saved for calories, protein, carbs and fat.
 */
fun guideOwns(current: List<String?>, byGuide: String?): Boolean = current.all { it.isNullOrBlank() } || (byGuide != null && current.joinToString("/") { it.orEmpty() } == byGuide)

private val targetKeys = listOf("kcal", "protein", "carbs", "fat")
fun savedTargets(p: SharedPreferences): List<String?> = targetKeys.map { p.getString(it, null) }
fun saveTargets(p: SharedPreferences, t: StartTargets) = p.edit().putString("kcal", "${t.kcal}").putString("protein", "${t.protein}").putString("carbs", "${t.carbs}").putString("fat", "${t.fat}").putString("targets_by_guide", t.saved).apply()

/** Only the year is kept, so your age stays right. */
fun ageFrom(birthYear: String?, today: LocalDate): Int? = birthYear?.toIntOrNull()?.let { today.year - it }?.takeIf { it in 13..100 }
fun savedActivity(p: SharedPreferences) = ActivityLevel.entries.firstOrNull { it.name == p.getString("activity", null) }
fun savedPace(p: SharedPreferences) = GoalPace.entries.firstOrNull { it.name == p.getString("goal_pace", null) }
