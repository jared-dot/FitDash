package com.example.fitdash

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/*
 * What you track besides food and sets. Things that happen at a moment, such as a glass of water or a blood pressure reading, are rows of one table told apart by
 * `kind`. Things a day has only one of, such as a mood or a resting heart rate, are in another, where the day and the kind together are the key. A sync that runs
 * twice therefore writes the same row again instead of a second one.
 */

/** One entry at one moment. What the numbers mean depends on `kind`, see `TrackKind`. */
@Entity(indices = [Index("kind", "date")])
data class Tracked(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val kind: String, val date: String, val at: Long, val value: Double,
    val second: Double? = null, val third: Double? = null, val name: String = "", val note: String = ""
)

/** One number for one day. `source` is the app or device it's from, and blank for what you entered. */
@Entity(primaryKeys = ["date", "kind"])
data class DailyMetric(val date: String, val kind: String, val value: Double, val source: String = "", val note: String = "", val at: Long = 0)

/** A medication or a supplement. `times` are minutes after midnight, written as "480;1200". */
@Entity
data class Med(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val dose: String = "", val supplement: Boolean = false, val times: String = "", val active: Boolean = true, val note: String = "") {
    val minutes get() = times.split(";").mapNotNull { it.trim().toIntOrNull() }.filter { it in 0..1439 }.sorted()
}

/** `end` is null while it's still going. `goal` is in minutes. */
@Entity
data class Fast(@PrimaryKey(autoGenerate = true) val id: Long = 0, val start: Long, val end: Long? = null, val goal: Int)

/** `file` is a name in the app's own folder, which no gallery and no other app can see. */
@Entity
data class ProgressPhoto(@PrimaryKey(autoGenerate = true) val id: Long = 0, val date: String, val pose: String, val file: String, val weight: Double? = null)

/** Several weeks of routine days. `start` is its first Monday, or null until it's started. */
@Entity
data class Program(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val start: String? = null, val weeks: Int, val active: Boolean = false, val note: String = "")

/** One training day of a program. `week` and `weekday` count from 1, and Monday is 1. `done` is the date it was trained. */
@Entity(indices = [Index("programId")])
data class ProgramDay(@PrimaryKey(autoGenerate = true) val id: Long = 0, val programId: Long, val week: Int, val weekday: Int, val routineDayId: Long, val phase: String = "", val target: String = "", val done: String? = null)

/** A meal you mean to eat. Its numbers don't count for the day until it's moved into the diary, which sets `logged`. */
@Entity(indices = [Index("date")])
data class PlannedMeal(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val date: String, val meal: Meal, val name: String, val recipeId: Long? = null, val foodId: Long? = null, val servings: Double = 1.0,
    val kcal: Double, val protein: Double, val carbs: Double, val fat: Double, val logged: Boolean = false
) { val macros get() = Macros(kcal, protein, carbs, fat) }

@Entity
data class ShoppingItem(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val amount: String = "", val checked: Boolean = false)

/** The kinds in `Tracked` and `DailyMetric`. */
object TrackKind {
    const val WATER = "water"          // ml
    const val CAFFEINE = "caffeine"    // mg, name is the drink
    const val PRESSURE = "pressure"    // systolic, second diastolic, third pulse
    const val GLUCOSE = "glucose"      // mg/dL, second is 0 for fasting and 1 for after a meal
    const val MED = "med"              // 1 taken, 0 skipped, second is the medication's id, third the minute it was planned for
    const val MEASURE = "measure:"     // inches, followed by the body part
    const val MOOD = "mood"            // 1 to 5
    const val HRV = "hrv"; const val RESTING = "resting"; const val SPO2 = "spo2"; const val BREATHING = "breathing"; const val VO2 = "vo2max"
    const val STEPS = "steps"; const val SLEEP = "sleep"; const val DEEP = "sleep_deep"; const val REM = "sleep_rem"; const val LIGHT = "sleep_light"; const val AWAKE = "sleep_awake"
    const val BED = "sleep_bed"; const val WAKE = "sleep_wake"
    const val LINE = "sleep_line"      // minutes asleep, and which stage came when in the note, as NightLine writes it
}

/** The optional questions of the daily check-in, from 1 to 5. */
enum class CheckIn(val key: String, val label: String, val low: String, val high: String) {
    ENERGY("energy", "Energy", "Drained", "Full of it"), STRESS("stress", "Stress", "Calm", "Very stressed"), SLEEP("sleep_quality", "Sleep Quality", "Poor", "Great"), HUNGER("hunger", "Hunger", "Not hungry", "Starving"),
    SORENESS("soreness", "Soreness", "Fresh", "Very sore"), MOTIVATION("motivation", "Motivation", "None", "High"), WELLBEING("wellbeing", "General Wellbeing", "Poor", "Great")
}

@Dao
interface TrackDao {
    @Query("SELECT * FROM Tracked WHERE kind = :kind ORDER BY at, id") fun of(kind: String): Flow<List<Tracked>>
    @Query("SELECT * FROM Tracked WHERE kind = :kind AND date >= :from ORDER BY at, id") fun since(kind: String, from: String): Flow<List<Tracked>>
    @Query("SELECT * FROM Tracked WHERE kind = :kind AND date >= :from ORDER BY at, id") suspend fun sinceNow(kind: String, from: String): List<Tracked>
    @Query("SELECT * FROM Tracked WHERE kind LIKE 'measure:%' ORDER BY at, id") fun measures(): Flow<List<Tracked>>
    @Insert suspend fun add(entry: Tracked): Long
    @Update suspend fun update(entry: Tracked)
    @Delete suspend fun delete(entry: Tracked)

    @Query("SELECT * FROM DailyMetric ORDER BY date") fun daily(): Flow<List<DailyMetric>>
    @Query("SELECT * FROM DailyMetric WHERE date >= :from ORDER BY date") suspend fun dailySince(from: String): List<DailyMetric>
    @Upsert suspend fun saveDaily(rows: List<DailyMetric>)
    @Query("DELETE FROM DailyMetric WHERE date = :date AND kind = :kind") suspend fun clearDaily(date: String, kind: String)

    @Query("SELECT * FROM Med ORDER BY supplement, name") fun meds(): Flow<List<Med>>
    @Query("SELECT * FROM Med ORDER BY supplement, name") suspend fun medsNow(): List<Med>
    @Upsert suspend fun saveMed(med: Med)
    @Delete suspend fun deleteMed(med: Med)
    @Query("DELETE FROM Tracked WHERE kind = 'med' AND date = :date AND second = :med AND third = :minute") suspend fun forgetDose(date: String, med: Double, minute: Double)
    /** One answer for each planned dose, so tapping the notification and the app counts once. */
    @Transaction suspend fun dose(med: Med, date: String, minute: Int, taken: Boolean, now: Long) {
        forgetDose(date, med.id.toDouble(), minute.toDouble())
        add(Tracked(kind = TrackKind.MED, date = date, at = now, value = if (taken) 1.0 else 0.0, second = med.id.toDouble(), third = minute.toDouble(), name = med.name, note = med.dose))
    }

    @Query("SELECT * FROM Fast ORDER BY start") fun fasts(): Flow<List<Fast>>
    @Query("SELECT * FROM Fast WHERE `end` IS NULL ORDER BY start DESC LIMIT 1") suspend fun fasting(): Fast?
    @Upsert suspend fun saveFast(fast: Fast)
    @Delete suspend fun deleteFast(fast: Fast)

    @Query("SELECT * FROM ProgressPhoto ORDER BY date, id") fun photos(): Flow<List<ProgressPhoto>>
    @Insert suspend fun addPhoto(photo: ProgressPhoto)
    @Delete suspend fun deletePhoto(photo: ProgressPhoto)

    @Query("SELECT * FROM Program ORDER BY active DESC, id DESC") fun programs(): Flow<List<Program>>
    @Query("SELECT * FROM ProgramDay ORDER BY week, weekday, id") fun programDays(): Flow<List<ProgramDay>>
    @Insert suspend fun addProgram(program: Program): Long
    @Update suspend fun updateProgram(program: Program)
    @Query("UPDATE Program SET active = 0") suspend fun stopPrograms()
    @Insert suspend fun addProgramDays(days: List<ProgramDay>)
    @Update suspend fun updateProgramDay(day: ProgramDay)
    @Delete suspend fun deleteProgramDay(day: ProgramDay)
    @Query("DELETE FROM ProgramDay WHERE programId = :id") suspend fun clearProgram(id: Long)
    @Query("DELETE FROM Program WHERE id = :id") suspend fun dropProgram(id: Long)
    @Transaction suspend fun deleteProgram(id: Long) { clearProgram(id); dropProgram(id) }
    @Transaction suspend fun createProgram(program: Program, days: List<ProgramDay>): Long = addProgram(program).also { id -> addProgramDays(days.map { it.copy(id = 0, programId = id, done = null) }) }
    /** Only one runs at a time. */
    @Transaction suspend fun startProgram(program: Program, monday: String) { stopPrograms(); updateProgram(program.copy(active = true, start = monday)) }

    @Query("SELECT * FROM ShoppingItem ORDER BY checked, name") fun shopping(): Flow<List<ShoppingItem>>
    @Insert suspend fun addShopping(items: List<ShoppingItem>)
    @Update suspend fun updateShopping(item: ShoppingItem)
    @Query("DELETE FROM ShoppingItem WHERE checked = 1") suspend fun clearChecked()
    @Query("SELECT * FROM ShoppingItem") suspend fun shoppingNow(): List<ShoppingItem>
}

// ---- Version 13 ----

/** Only new tables and new columns that can be empty, so nothing that's stored is touched. */
val versionThirteen = listOf(
    "CREATE TABLE IF NOT EXISTS `Tracked` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, `date` TEXT NOT NULL, `at` INTEGER NOT NULL, `value` REAL NOT NULL, `second` REAL, `third` REAL, `name` TEXT NOT NULL, `note` TEXT NOT NULL)",
    "CREATE INDEX IF NOT EXISTS `index_Tracked_kind_date` ON `Tracked` (`kind`, `date`)",
    "CREATE TABLE IF NOT EXISTS `DailyMetric` (`date` TEXT NOT NULL, `kind` TEXT NOT NULL, `value` REAL NOT NULL, `source` TEXT NOT NULL, `note` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`date`, `kind`))",
    "CREATE TABLE IF NOT EXISTS `Med` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `dose` TEXT NOT NULL, `supplement` INTEGER NOT NULL, `times` TEXT NOT NULL, `active` INTEGER NOT NULL, `note` TEXT NOT NULL)",
    "CREATE TABLE IF NOT EXISTS `Fast` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `start` INTEGER NOT NULL, `end` INTEGER, `goal` INTEGER NOT NULL)",
    "CREATE TABLE IF NOT EXISTS `ProgressPhoto` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `pose` TEXT NOT NULL, `file` TEXT NOT NULL, `weight` REAL)",
    "CREATE TABLE IF NOT EXISTS `Program` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `start` TEXT, `weeks` INTEGER NOT NULL, `active` INTEGER NOT NULL, `note` TEXT NOT NULL)",
    "CREATE TABLE IF NOT EXISTS `ProgramDay` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `programId` INTEGER NOT NULL, `week` INTEGER NOT NULL, `weekday` INTEGER NOT NULL, `routineDayId` INTEGER NOT NULL, `phase` TEXT NOT NULL, `target` TEXT NOT NULL, `done` TEXT)",
    "CREATE INDEX IF NOT EXISTS `index_ProgramDay_programId` ON `ProgramDay` (`programId`)",
    "CREATE TABLE IF NOT EXISTS `PlannedMeal` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `meal` TEXT NOT NULL, `name` TEXT NOT NULL, `recipeId` INTEGER, `foodId` INTEGER, `servings` REAL NOT NULL, `kcal` REAL NOT NULL, `protein` REAL NOT NULL, `carbs` REAL NOT NULL, `fat` REAL NOT NULL, `logged` INTEGER NOT NULL)",
    "CREATE INDEX IF NOT EXISTS `index_PlannedMeal_date` ON `PlannedMeal` (`date`)",
    "CREATE TABLE IF NOT EXISTS `ShoppingItem` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `amount` TEXT NOT NULL, `checked` INTEGER NOT NULL)")

/** Table, column, type. */
val versionThirteenColumns = listOf(
    Triple("SetEntry", "rpe", "REAL"), Triple("SetEntry", "warmup", "INTEGER NOT NULL DEFAULT 0"),
    Triple("Exercise", "repLow", "INTEGER"), Triple("Exercise", "repHigh", "INTEGER"),
    Triple("FoodItem", "nutrients", "TEXT"), Triple("FoodItem", "ingredients", "TEXT"), Triple("FoodItem", "allergens", "TEXT"),
    Triple("FoodLogEntry", "nutrients", "TEXT"), Triple("FoodLogEntry", "scan", "TEXT"),
    Triple("RecipeIngredient", "nutrients", "TEXT"),
    Triple("SavedRecipe", "prep", "INTEGER"), Triple("SavedRecipe", "cook", "INTEGER"), Triple("SavedRecipe", "steps", "TEXT"), Triple("SavedRecipe", "tags", "TEXT"), Triple("SavedRecipe", "link", "TEXT"),
    Triple("PastActivity", "distance", "REAL"), Triple("PastActivity", "climb", "REAL"), Triple("PastActivity", "pulse", "INTEGER"))

/** Everything version 14 adds. */
val versionFourteenColumns = listOf(Triple("Exercise", "hidden", "INTEGER NOT NULL DEFAULT 0"), Triple("SavedRecipe", "kind", "TEXT NOT NULL DEFAULT 'RECIPE'"),
    Triple("FoodItem", "checked", "INTEGER NOT NULL DEFAULT 0"), Triple("FoodItem", "shared", "INTEGER"), Triple("RecipeIngredient", "guessed", "INTEGER NOT NULL DEFAULT 0"))
val versionFourteen = listOf(
    "CREATE TABLE IF NOT EXISTS `MuscleMap` (`name` TEXT NOT NULL, `main` TEXT NOT NULL, `helps` TEXT NOT NULL, `source` TEXT NOT NULL, PRIMARY KEY(`name`))",
    "CREATE TABLE IF NOT EXISTS `WakeAlarm` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `minute` INTEGER NOT NULL, `days` INTEGER NOT NULL, `active` INTEGER NOT NULL, `label` TEXT NOT NULL, " +
        "`task` TEXT NOT NULL, `level` INTEGER NOT NULL, `rounds` INTEGER NOT NULL, `snoozes` INTEGER NOT NULL, `snoozeMinutes` INTEGER NOT NULL, `recheck` INTEGER NOT NULL, `code` TEXT NOT NULL, `nextAt` INTEGER)"
)
