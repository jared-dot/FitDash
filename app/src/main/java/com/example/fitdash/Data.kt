package com.example.fitdash

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/**
 * One set. `position` orders exercises within a day, `superset` links exercises that share a number (0 is none),
 * and `done` is false for sets a routine planned that haven't been ticked off. Only done sets count in stats.
 */
@Entity
data class SetEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: String, val exercise: String, val category: String,
    val weight: Double, val reps: Int, val notes: String = "",
    val position: Int = 0, val superset: Int = 0, val done: Boolean = true
) {
    val e1rm get() = weight * (1 + reps / 30.0)
    val key get() = listOf(date, exercise, weight, reps, notes)
}

/** Favorites, custom exercises and per-exercise defaults. Null means "use the app default". */
@Entity
data class Exercise(
    @PrimaryKey val name: String, val category: String, val favorite: Boolean = false,
    val notes: String = "", val increment: Double? = null, val rest: Int? = null, val graph: String? = null
)

@Entity
data class Routine(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val position: Int = 0)

@Entity
data class RoutineDay(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val routineId: Long, val name: String, val position: Int = 0
)

/** `sets` is blank to copy the previous workout, or fixed sets written as "135x5;135x5". */
@Entity
data class RoutineExercise(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val dayId: Long, val exercise: String, val category: String,
    val position: Int = 0, val superset: Int = 0, val sets: String = ""
)

/** One weigh-in per day. `fat` is the raw percentage; the calibration multiplier is applied when it is shown. */
@Entity
data class BodyEntry(@PrimaryKey val date: String, val weight: Double?, val fat: Double?, val source: String)

/** A DEXA scan, kept exactly as reported. Scale readings live in BodyEntry and never touch these rows. */
@Entity
data class BodyScan(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val date: String, val weight: Double?, val fat: Double, val lean: Double?, val notes: String = ""
)

/** One row about you. Height is in inches, and `since` is the date lifting began, so experience keeps counting. Null means not filled in. */
@Entity
data class BodyProfile(@PrimaryKey val id: Int = 1, val height: Double? = null, val sex: String? = null, val since: String? = null, val phase: String? = null)

/** Which core lift an exercise counts towards, chosen by you or suggested by Gemini. `name` is its mappingKey. */
@Entity
data class ExerciseMapping(@PrimaryKey val name: String, val lift: String, val variant: String, val source: String)

@Dao
interface SetDao {
    @Query("SELECT * FROM SetEntry ORDER BY date, position, id") fun all(): Flow<List<SetEntry>>
    @Query("SELECT * FROM SetEntry ORDER BY date, position, id") suspend fun snapshot(): List<SetEntry>
    @Insert suspend fun insert(sets: List<SetEntry>)
    @Update suspend fun update(set: SetEntry)
    @Delete suspend fun delete(sets: List<SetEntry>)
    @Query("UPDATE SetEntry SET position = :position, superset = :superset WHERE date = :date AND exercise = :exercise")
    suspend fun arrange(date: String, exercise: String, position: Int, superset: Int)

    @Query("SELECT * FROM Exercise") fun exercises(): Flow<List<Exercise>>
    @Upsert suspend fun saveExercise(exercise: Exercise)

    @Query("SELECT * FROM Routine ORDER BY position, id") fun routines(): Flow<List<Routine>>
    @Query("SELECT * FROM RoutineDay ORDER BY position, id") fun days(): Flow<List<RoutineDay>>
    @Query("SELECT * FROM RoutineExercise ORDER BY position, id") fun plans(): Flow<List<RoutineExercise>>
    @Insert suspend fun addRoutine(routine: Routine): Long
    @Insert suspend fun addDay(day: RoutineDay): Long
    @Insert suspend fun addPlans(plans: List<RoutineExercise>)
    @Update suspend fun updateRoutine(routine: Routine)
    @Update suspend fun updateDays(days: List<RoutineDay>)
    @Update suspend fun updatePlans(plans: List<RoutineExercise>)
    @Delete suspend fun deletePlan(plan: RoutineExercise)
    @Delete suspend fun deleteDay(day: RoutineDay)
    @Delete suspend fun deleteRoutine(routine: Routine)
    @Query("DELETE FROM RoutineExercise WHERE dayId = :dayId") suspend fun clearDay(dayId: Long)

    @Query("SELECT * FROM BodyEntry ORDER BY date") fun body(): Flow<List<BodyEntry>>
    @Query("SELECT * FROM BodyEntry ORDER BY date") suspend fun bodySnapshot(): List<BodyEntry>
    @Upsert suspend fun saveBody(entries: List<BodyEntry>)
    @Delete suspend fun deleteBody(entry: BodyEntry)

    @Query("SELECT * FROM BodyScan ORDER BY date, id") fun scans(): Flow<List<BodyScan>>
    @Query("SELECT * FROM BodyScan ORDER BY date, id") suspend fun scanSnapshot(): List<BodyScan>
    @Upsert suspend fun saveScan(scan: BodyScan)
    @Delete suspend fun deleteScan(scan: BodyScan)
    @Query("SELECT * FROM BodyProfile WHERE id = 1") fun profile(): Flow<BodyProfile?>
    @Upsert suspend fun saveProfile(profile: BodyProfile)

    @Query("SELECT * FROM ExerciseMapping") fun mappings(): Flow<List<ExerciseMapping>>
    @Upsert suspend fun saveMappings(mappings: List<ExerciseMapping>)
    @Query("DELETE FROM ExerciseMapping WHERE name = :name") suspend fun deleteMapping(name: String)
}

private val addExercisesAndRoutines = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Exercise` (`name` TEXT NOT NULL, `category` TEXT NOT NULL, " +
            "`favorite` INTEGER NOT NULL, PRIMARY KEY(`name`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `RoutineSet` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`routine` TEXT NOT NULL, `exercise` TEXT NOT NULL, `category` TEXT NOT NULL, " +
            "`weight` REAL NOT NULL, `reps` INTEGER NOT NULL)")
    }
}

/** Version 3 splits routines into days. Each old routine becomes a routine with a single "Day 1". */
private val splitRoutinesIntoDays = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `SetEntry` ADD COLUMN `position` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `SetEntry` ADD COLUMN `superset` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `SetEntry` ADD COLUMN `done` INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE `Exercise` ADD COLUMN `notes` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `Exercise` ADD COLUMN `increment` REAL")
        db.execSQL("ALTER TABLE `Exercise` ADD COLUMN `rest` INTEGER")
        db.execSQL("ALTER TABLE `Exercise` ADD COLUMN `graph` TEXT")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Routine` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`name` TEXT NOT NULL, `position` INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `RoutineDay` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`routineId` INTEGER NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `RoutineExercise` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`dayId` INTEGER NOT NULL, `exercise` TEXT NOT NULL, `category` TEXT NOT NULL, " +
            "`position` INTEGER NOT NULL, `superset` INTEGER NOT NULL, `sets` TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `BodyEntry` (`date` TEXT NOT NULL, `weight` REAL, `fat` REAL, " +
            "`source` TEXT NOT NULL, PRIMARY KEY(`date`))")
        db.execSQL("INSERT INTO `Routine` (`name`, `position`) SELECT `routine`, MIN(`id`) FROM `RoutineSet` GROUP BY `routine`")
        db.execSQL("INSERT INTO `RoutineDay` (`routineId`, `name`, `position`) SELECT `id`, 'Day 1', 0 FROM `Routine`")
        db.execSQL("INSERT INTO `RoutineExercise` (`dayId`, `exercise`, `category`, `position`, `superset`, `sets`) " +
            "SELECT d.`id`, s.`exercise`, MAX(s.`category`), MIN(s.`id`), 0, GROUP_CONCAT(s.`weight` || 'x' || s.`reps`, ';') " +
            "FROM (SELECT * FROM `RoutineSet` ORDER BY `id`) s JOIN `Routine` r ON r.`name` = s.`routine` " +
            "JOIN `RoutineDay` d ON d.`routineId` = r.`id` GROUP BY d.`id`, s.`exercise`")
        db.execSQL("DROP TABLE `RoutineSet`")
    }
}

/** Version 4 adds the body profile, DEXA scans and exercise mappings. Scans logged as weigh-ins move to their own table. */
private val addProfileScansAndMappings = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `BodyScan` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, " +
            "`weight` REAL, `fat` REAL NOT NULL, `lean` REAL, `notes` TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `BodyProfile` (`id` INTEGER NOT NULL, `height` REAL, `sex` TEXT, `since` TEXT, `phase` TEXT, PRIMARY KEY(`id`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `ExerciseMapping` (`name` TEXT NOT NULL, `lift` TEXT NOT NULL, `variant` TEXT NOT NULL, `source` TEXT NOT NULL, PRIMARY KEY(`name`))")
        moveScans(db)
    }
}

/** Also used when restoring a backup made before scans had their own table. */
fun moveScans(db: SupportSQLiteDatabase) {
    db.execSQL("INSERT INTO `BodyScan` (`date`, `weight`, `fat`, `lean`, `notes`) SELECT `date`, `weight`, `fat`, NULL, '' FROM `BodyEntry` WHERE `source` = '$DEXA' AND `fat` IS NOT NULL")
    db.execSQL("DELETE FROM `BodyEntry` WHERE `source` = '$DEXA' AND `fat` IS NOT NULL")
    db.execSQL("UPDATE `BodyEntry` SET `source` = '$MANUAL' WHERE `source` = '$DEXA'")
}

/** Latest known bodyweight, from the scale or a scan. */
suspend fun latestWeight(dao: SetDao): Double? = timeline(dao.bodySnapshot(), dao.scanSnapshot()).lastOrNull { it.weight != null }?.weight

@Database(
    entities = [SetEntry::class, Exercise::class, Routine::class, RoutineDay::class, RoutineExercise::class, BodyEntry::class,
        BodyScan::class, BodyProfile::class, ExerciseMapping::class],
    version = 4, exportSchema = false
)
abstract class Db : RoomDatabase() { abstract fun sets(): SetDao }

private var instance: Db? = null
fun database(context: Context): Db =
    instance ?: Room.databaseBuilder(context, Db::class.java, "workouts.db")
        .addMigrations(addExercisesAndRoutines, splitRoutinesIntoDays, addProfileScansAndMappings).build().also { instance = it }

private fun parseCsv(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (quoted) {
            if (c != '"') cell.append(c)
            else if (text.getOrNull(i + 1) == '"') { cell.append('"'); i++ }
            else quoted = false
        } else when (c) {
            '"' -> quoted = true
            ',' -> { row.add(cell.toString()); cell.clear() }
            '\n' -> { row.add(cell.toString()); cell.clear(); rows.add(row); row = mutableListOf() }
            '\r' -> {}
            else -> cell.append(c)
        }
        i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
    return rows
}

fun readCsv(text: String): List<SetEntry> {
    val rows = parseCsv(text.removePrefix("\uFEFF"))
    val head = rows.firstOrNull()?.map { it.trim().lowercase() } ?: error("Empty file")
    fun col(vararg names: String) = head.indexOfFirst { it in names }
    val date = col("date"); val ex = col("exercise"); val cat = col("category"); val reps = col("reps")
    val lbs = col("weight (lbs)"); val kg = col("weight (kg)", "weight (kgs)")
    val plain = col("weight"); val unit = col("weight unit"); val note = col("notes", "comment")
    require(date >= 0 && ex >= 0 && reps >= 0 && maxOf(lbs, kg, plain) >= 0) { "Not a FitNotes export" }
    val weightCol = if (lbs >= 0) lbs else if (kg >= 0) kg else plain
    return rows.drop(1).mapNotNull { r ->
        fun at(i: Int) = r.getOrNull(i)?.trim().orEmpty()
        val n = at(reps).toIntOrNull() ?: return@mapNotNull null
        val day = runCatching { LocalDate.parse(at(date)).toString() }.getOrNull() ?: return@mapNotNull null
        val isKg = lbs < 0 && (kg >= 0 || at(unit).lowercase().startsWith("kg"))
        val raw = at(weightCol).toDoubleOrNull() ?: 0.0
        val w = if (isKg) Math.round(raw * 2.20462 * 10) / 10.0 else raw
        SetEntry(date = day, exercise = at(ex), category = at(cat), weight = w, reps = n, notes = at(note))
    }
}

/** Skips sets already logged. Identical sets within one file are all kept. */
fun newSets(parsed: List<SetEntry>, existing: List<SetEntry>): List<SetEntry> {
    val have = existing.groupingBy { it.key }.eachCount()
    return parsed.groupBy { it.key }.flatMap { (key, list) -> list.drop(have[key] ?: 0) }
}

suspend fun importCsv(dao: SetDao, text: String): Int {
    val fresh = newSets(readCsv(text), dao.snapshot())
    dao.insert(fresh)
    return fresh.size
}

fun exportCsv(sets: List<SetEntry>) = buildString {
    fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
    append("Date,Exercise,Category,Weight (lbs),Reps,Comment\n")
    sets.filter { it.done }.forEach {
        append("${it.date},${q(it.exercise)},${q(it.category)},${it.weight},${it.reps},${q(it.notes)}\n")
    }
}
