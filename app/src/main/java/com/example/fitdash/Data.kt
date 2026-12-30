package com.example.fitdash

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/**
 * One set. `position` orders exercises within a day, `superset` links exercises that share a number (0 is none),
 * and `done` is false for sets a routine planned that haven't been ticked off. Only done sets count in stats.
 * `sessionRole` says whether the exercise was done fresh or tired that day, and `roleFrom` who decided that. New sets have no tag until you give them one.
 * `rawName` is what an imported set was called in its file. It never changes, whatever the exercise is called now.
 */
@Entity
data class SetEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: String, val exercise: String, val category: String,
    val weight: Double, val reps: Int, val notes: String = "",
    val position: Int = 0, val superset: Int = 0, val done: Boolean = true,
    @ColumnInfo(defaultValue = "PRIMARY") val sessionRole: SessionRole = SessionRole.NONE,
    @ColumnInfo(defaultValue = "AUTO") val roleFrom: RoleFrom = RoleFrom.AUTO,
    val rawName: String? = null,
    /** When it was ticked off, in milliseconds. Null for imported sets and ones filled in for another day. */
    val at: Long? = null,
    /** How hard it was, from 1 to 10, where 10 is nothing left. Reps in reserve are the same number counted the other way: 10 minus this. */
    val rpe: Double? = null,
    /** Warm-ups are kept with the rest, but never count as working sets. */
    @ColumnInfo(defaultValue = "0") val warmup: Boolean = false
) {
    val e1rm get() = weight * repFactor(reps)
    val key get() = listOf(date, exercise, weight, reps, notes)
}

/** Favorites, custom exercises and per-exercise defaults. Null means "use the app default". */
@Entity
data class Exercise(
    @PrimaryKey val name: String, val category: String, val favorite: Boolean = false,
    val notes: String = "", val increment: Double? = null, val rest: Int? = null, val graph: String? = null,
    /** The rep range to progress in. The weight goes up once every set reaches the top of it. */
    val repLow: Int? = null, val repHigh: Int? = null,
    /** Deleted from the library, while its workouts stay. It's never offered again unless you bring it back or create it anew. */
    @ColumnInfo(defaultValue = "0") val hidden: Boolean = false
)

/** The muscles an exercise works, where you don't leave that to its name. `name` is its mappingKey, and the muscles are names of Muscle with commas between them. */
@Entity
data class MuscleMap(@PrimaryKey val name: String, val main: String, val helps: String, val source: String)

@Entity
data class Routine(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val position: Int = 0)

@Entity
data class RoutineDay(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val routineId: Long, val name: String, val position: Int = 0
)

/** `sets` is blank to copy the previous workout, or fixed sets written as "135x5;135x5". `role` is null for no tag. */
@Entity
data class RoutineExercise(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val dayId: Long, val exercise: String, val category: String,
    val position: Int = 0, val superset: Int = 0, val sets: String = "", val role: SessionRole? = null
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

/** Which core lift an exercise counts towards, chosen by you or suggested by Gemini. `name` is its mappingKey, `lift` is UNSURE when Gemini couldn't say,
 * and `movement` is only filled in by Gemini, for names that don't show it. */
@Entity
data class ExerciseMapping(@PrimaryKey val name: String, val lift: String, val variant: String, val source: String, @ColumnInfo(defaultValue = "") val movement: String = "")

/** What a logged or imported name stands for, so importing it again gives the same exercise. Rows from Gemini are only suggestions until you merge them. */
@Entity
data class ExerciseAlias(@PrimaryKey val rawName: String, val canonicalName: String, val role: SessionRole?, val source: String)

/** Two names you merged or kept apart. `undo` is a MergeRecord with everything the merge changed. */
@Entity
data class MergeChoice(@PrimaryKey(autoGenerate = true) val id: Long = 0, val source: String, val target: String, val merged: Boolean, val at: Long, val undo: String = "")

/** Everything that went with a deleted exercise. */
class GoneExercise(val name: String, val saved: List<Exercise>, val sets: List<SetEntry>, val plans: List<RoutineExercise>)

@Dao
interface SetDao {
    @Query("SELECT * FROM SetEntry ORDER BY date, position, id") fun all(): Flow<List<SetEntry>>
    @Query("SELECT * FROM SetEntry ORDER BY date, position, id") suspend fun snapshot(): List<SetEntry>
    @Insert suspend fun insert(sets: List<SetEntry>): List<Long>
    @Update suspend fun update(set: SetEntry)
    @Delete suspend fun delete(sets: List<SetEntry>)
    @Query("UPDATE SetEntry SET position = :position, superset = :superset WHERE date = :date AND exercise = :exercise")
    suspend fun arrange(date: String, exercise: String, position: Int, superset: Int)
    @Update suspend fun updateSets(sets: List<SetEntry>)
    @Query("SELECT * FROM SetEntry WHERE date = :date ORDER BY position, id") suspend fun day(date: String): List<SetEntry>
    /** Moves sets within their exercise. Read again first, so a set that was ticked or edited a moment ago keeps that. */
    @Transaction
    suspend fun arrangeSets(date: String, order: List<Long>) {
        val here = day(date).associateBy { it.id }
        updateSets(rearranged(order.mapNotNull { here[it] }.takeIf { it.size == order.size } ?: return))
    }
    /** A day's whole order in one go, so it's saved completely or not at all. */
    @Transaction
    suspend fun arrangeDay(date: String, order: List<Slot>) { order.forEachIndexed { i, slot -> arrange(date, slot.key, i + 1, slot.superset) } }
    /** Takes exercises out of a day and closes the gaps. */
    @Transaction
    suspend fun removeExercises(date: String, names: Set<String>) {
        val (gone, left) = day(date).partition { it.exercise in names }
        delete(gone)
        arrangeDay(date, tidySupersets(sessions(left).map { Slot(it.name, it.superset) }))
    }
    /** Puts another exercise in the place of `old`. False when the day already has it. */
    @Transaction
    suspend fun replaceExercise(date: String, old: String, name: String, category: String, keep: Boolean, last: List<SetEntry>): Boolean {
        updateSets(replaced(day(date), old, name, category, keep, last) ?: return false)
        return true
    }
    @Query("UPDATE SetEntry SET sessionRole = :role, roleFrom = :from WHERE id IN (:ids)") suspend fun tagSome(ids: List<Long>, role: SessionRole, from: RoleFrom)
    @Transaction suspend fun tagAll(sets: List<SetEntry>, role: SessionRole, from: RoleFrom) = sets.map { it.id }.chunked(500).forEach { tagSome(it, role, from) }
    @Query("UPDATE SetEntry SET sessionRole = :role, roleFrom = :from WHERE date = :date AND exercise = :exercise")
    suspend fun setRole(date: String, exercise: String, role: SessionRole, from: RoleFrom)

    @Query("SELECT * FROM Exercise") fun exercises(): Flow<List<Exercise>>
    @Upsert suspend fun saveExercise(exercise: Exercise)
    @Query("SELECT * FROM Exercise WHERE name = :name COLLATE NOCASE") suspend fun exercisesCalled(name: String): List<Exercise>
    @Query("DELETE FROM Exercise WHERE name = :name COLLATE NOCASE") suspend fun forgetExercise(name: String)
    @Query("SELECT * FROM SetEntry WHERE exercise = :name COLLATE NOCASE") suspend fun setsOf(name: String): List<SetEntry>
    @Query("SELECT * FROM RoutineExercise WHERE exercise = :name COLLATE NOCASE") suspend fun plansWith(name: String): List<RoutineExercise>
    @Query("DELETE FROM RoutineExercise WHERE exercise = :name COLLATE NOCASE") suspend fun clearPlansWith(name: String)
    /** Takes an exercise out of the library and out of every routine, and with `sets` out of the log as well. Returns all of it, to put it back. */
    @Transaction
    suspend fun deleteExercise(name: String, category: String, sets: Boolean): GoneExercise {
        val gone = GoneExercise(name, exercisesCalled(name), if (sets) setsOf(name) else emptyList(), plansWith(name))
        forgetExercise(name)
        saveExercise((gone.saved.firstOrNull() ?: Exercise(name, category)).copy(hidden = true, favorite = false))
        delete(gone.sets)
        clearPlansWith(name)
        return gone
    }
    @Transaction
    suspend fun restoreExercise(gone: GoneExercise) { forgetExercise(gone.name); gone.saved.forEach { saveExercise(it) }; insert(gone.sets); addPlans(gone.plans) }
    /** One you create is there again, even if you deleted it before. */
    @Transaction
    suspend fun createExercise(exercise: Exercise) { val old = exercisesCalled(exercise.name).firstOrNull(); forgetExercise(exercise.name); saveExercise(old?.copy(name = exercise.name, category = exercise.category, hidden = false) ?: exercise) }

    @Query("SELECT * FROM MuscleMap") fun muscles(): Flow<List<MuscleMap>>
    @Upsert suspend fun saveMuscles(maps: List<MuscleMap>)
    @Query("DELETE FROM MuscleMap WHERE name = :name") suspend fun forgetMuscles(name: String)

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
    @Query("SELECT * FROM ExerciseMapping") suspend fun mappingSnapshot(): List<ExerciseMapping>
    // Gemini's answers never replace a row that's already there
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun fillMappings(mappings: List<ExerciseMapping>)
    @Query("DELETE FROM ExerciseMapping WHERE lift = '$UNSURE'") suspend fun forgetUnsure()
    @Query("SELECT * FROM ExerciseAlias") fun aliases(): Flow<List<ExerciseAlias>>
    @Query("SELECT * FROM ExerciseAlias") suspend fun aliasSnapshot(): List<ExerciseAlias>
    @Upsert suspend fun saveAliases(aliases: List<ExerciseAlias>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun fillAliases(aliases: List<ExerciseAlias>)
    // Only imported sets that nobody gave a role yet
    @Query("UPDATE SetEntry SET sessionRole = :role, roleFrom = 'IMPORT' WHERE exercise = :name AND rawName IS NOT NULL AND roleFrom = 'AUTO'") suspend fun hintRole(name: String, role: SessionRole)
    @Query("SELECT * FROM MergeChoice ORDER BY id DESC") fun choices(): Flow<List<MergeChoice>>
    @Insert suspend fun saveChoices(choices: List<MergeChoice>)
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

/** Version 5 stores primary or secondary on each set, takes the old markers out of exercise names, and remembers aliases and merges. */
private val addRoles = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `SetEntry` ADD COLUMN `sessionRole` TEXT NOT NULL DEFAULT 'PRIMARY'")
        db.execSQL("ALTER TABLE `SetEntry` ADD COLUMN `roleFrom` TEXT NOT NULL DEFAULT 'AUTO'")
        db.execSQL("ALTER TABLE `SetEntry` ADD COLUMN `rawName` TEXT")
        db.execSQL("ALTER TABLE `RoutineExercise` ADD COLUMN `role` TEXT")
        db.execSQL("ALTER TABLE `ExerciseMapping` ADD COLUMN `movement` TEXT NOT NULL DEFAULT ''")
        db.execSQL("CREATE TABLE IF NOT EXISTS `ExerciseAlias` (`rawName` TEXT NOT NULL, `canonicalName` TEXT NOT NULL, `role` TEXT, `source` TEXT NOT NULL, PRIMARY KEY(`rawName`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `MergeChoice` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `source` TEXT NOT NULL, `target` TEXT NOT NULL, " +
            "`merged` INTEGER NOT NULL, `at` INTEGER NOT NULL, `undo` TEXT NOT NULL)")
        stripMarkers(db)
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
        BodyScan::class, BodyProfile::class, ExerciseMapping::class, ExerciseAlias::class, MergeChoice::class,
        FoodItem::class, FoodLogEntry::class, SavedRecipe::class, RecipeIngredient::class, MealDraft::class,
        WorkoutDetail::class, PastActivity::class, HealthWrite::class, ImportedRecord::class, ImportRun::class,
        Tracked::class, DailyMetric::class, Med::class, Fast::class, ProgressPhoto::class, Program::class, ProgramDay::class, PlannedMeal::class, ShoppingItem::class,
        MuscleMap::class, WakeAlarm::class],
    version = 14, exportSchema = false
)
@TypeConverters(MealText::class)
abstract class Db : RoomDatabase() {
    abstract fun sets(): SetDao
    abstract fun food(): FoodDao
    abstract fun sync(): SyncDao
    abstract fun track(): TrackDao
    abstract fun wake(): WakeDao
}

/** Version 7 adds the food diary and what Health Connect sync and imports need. Version 6 is only in the DEXA build, so there is a way up from both. */
private val addFood = object : Migration(5, 7) {
    override fun migrate(db: SupportSQLiteDatabase) { (foodTables + syncTables).forEach { db.execSQL(it) } }
}
private val addFoodAfterDexa = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) { (dexaScansAside + foodTables + syncTables).forEach { db.execSQL(it) } }
}
/** Version 8 can take bones and leftovers off a logged food, and keep its photo for another estimate. */
private val addWaste = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) = versionEight.forEach { db.execSQL(it) }
}
private fun SupportSQLiteDatabase.hasColumn(table: String, column: String) = query("PRAGMA table_info(`$table`)").use { q -> val name = q.getColumnIndexOrThrow("name"); generateSequence { if (q.moveToNext()) q.getString(name) else null }.any { it == column } }
/** Version 9 is for test builds that had a version 8 without the photo column. Everyone else has it already. */
private val addPhotoIfMissing = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        if (!db.hasColumn("FoodLogEntry", "localImageUri")) db.execSQL("ALTER TABLE `FoodLogEntry` ADD COLUMN `localImageUri` TEXT")
    }
}

private fun SupportSQLiteDatabase.addMissing(columns: List<Triple<String, String, String>>) = columns.forEach { if (!hasColumn(it.first, it.second)) execSQL(addColumn(it)) }
private fun addBreakdown(db: SupportSQLiteDatabase) = db.addMissing(versionEleven)
/** Version 11 adds what a food's numbers leave out. Version 10 is only in the DEXA builds, so there is a way up from both. */
private val addBonesLeftOut = object : Migration(9, 11) {
    override fun migrate(db: SupportSQLiteDatabase) = addBreakdown(db)
}
/**
 * The DEXA builds (0.9.2 and 1.0.1) keep scans in pounds, which they call version 10. Nothing else is different, so their scans are set aside again the way
 * version 7 does it, and everything else stays as it is.
 */
private val addBonesAfterDexa = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) { (listOf("DROP TABLE IF EXISTS `BodyScanInPounds`") + dexaScansAside).forEach { db.execSQL(it) }; addBreakdown(db) }
}
/** Version 12 adds pieces, slices and cups. */
private val addServings = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) = db.addMissing(versionTwelve)
}
/** Version 13 adds everything in Track.kt, nutrients and photo scans for foods, effort and warm-ups for sets, and more about recipes and activities. */
private val addTracking = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) { db.addMissing(versionThirteenColumns); versionThirteen.forEach { db.execSQL(it) } }
}
/** Version 14 adds deleted exercises, muscles you set yourself, alarms, reusable meals, and what's known about where a food's numbers come from. Every row stays as it is, tags included. */
private val addMuscles = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) { db.addMissing(versionFourteenColumns); versionFourteen.forEach { db.execSQL(it) } }
}
/** This version's own format. Anything above it is from a later one. */
private const val READS_UP_TO = 14

const val DB_FILE = "workouts.db"
/** Without this, Android deletes a damaged file as soon as someone looks at it. */
val leaveIt = DatabaseErrorHandler { }
/** Whether the data was saved by a later FitDash in a format this one doesn't know. It's left alone then. */
fun madeByNewer(context: Context): Boolean = context.getDatabasePath(DB_FILE).let { f ->
    f.exists() && runCatching { SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY, leaveIt).use { it.version } }.getOrDefault(0) > READS_UP_TO }

@Volatile private var instance: Db? = null
private val opening = Any()
/** One for the whole app. Widgets and workers ask from threads of their own, and two at once would get in each other's way. */
fun database(context: Context): Db = instance ?: synchronized(opening) { instance ?: openDatabase(context, DB_FILE).also { Meals.load(context); instance = it } }
/** Where a data file that was damaged is kept. */
fun damagedCopy(c: Context): File = c.getDatabasePath("damaged-$DB_FILE")
/** Android clears away a data file it can't read any more and starts with an empty one. This keeps a copy of it first, because much of it can often still be saved. */
private class KeepDamaged(private val c: Context) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val room = configuration.callback
        return FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(configuration.context).name(configuration.name).noBackupDirectory(configuration.useNoBackupDirectory)
            .allowDataLossOnRecovery(configuration.allowDataLossOnRecovery).callback(object : SupportSQLiteOpenHelper.Callback(room.version) {
                override fun onConfigure(db: SupportSQLiteDatabase) = room.onConfigure(db)
                override fun onCreate(db: SupportSQLiteDatabase) = room.onCreate(db)
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = room.onUpgrade(db, oldVersion, newVersion)
                override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = room.onDowngrade(db, oldVersion, newVersion)
                override fun onOpen(db: SupportSQLiteDatabase) = room.onOpen(db)
                override fun onCorruption(db: SupportSQLiteDatabase) {
                    runCatching { configuration.name?.let { c.getDatabasePath(it) }?.takeIf { it.length() > 0 }?.copyTo(File(c.getDatabasePath(DB_FILE).parentFile, "damaged-${configuration.name}"), overwrite = true) }
                    Crashes.note(c, "The data file was damaged. A copy was kept.", IllegalStateException("Android found ${configuration.name} damaged"))
                    room.onCorruption(db)
                }
            }).build())
    }
}
/** Any version from 1 on is brought up to date without losing anything. */
fun openDatabase(context: Context, name: String): Db = Room.databaseBuilder(context, Db::class.java, name)
    .addMigrations(addExercisesAndRoutines, splitRoutinesIntoDays, addProfileScansAndMappings, addRoles, addFood, addFoodAfterDexa, addWaste, addPhotoIfMissing, addBonesLeftOut, addBonesAfterDexa, addServings, addTracking, addMuscles).openHelperFactory(KeepDamaged(context.applicationContext)).build()

fun parseCsv(text: String, by: Char = ','): List<List<String>> {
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
            by -> { row.add(cell.toString()); cell.clear() }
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
    val plain = col("weight"); val unit = col("weight unit"); val note = col("notes", "comment"); val role = col("session role")
    require(date >= 0 && ex >= 0 && reps >= 0 && maxOf(lbs, kg, plain) >= 0) { "it has no columns for date, exercise, weight and reps" }
    val weightCol = if (lbs >= 0) lbs else if (kg >= 0) kg else plain
    return rows.drop(1).mapNotNull { r ->
        fun at(i: Int) = r.getOrNull(i)?.trim().orEmpty()
        val n = at(reps).toIntOrNull() ?: return@mapNotNull null
        val day = runCatching { LocalDate.parse(at(date)).toString() }.getOrNull() ?: return@mapNotNull null
        val isKg = lbs < 0 && (kg >= 0 || at(unit).lowercase().startsWith("kg"))
        val raw = at(weightCol).toDoubleOrNull() ?: 0.0
        val w = if (isKg) Math.round(raw * 2.20462 * 10) / 10.0 else raw
        val saved = SessionRole.entries.firstOrNull { it.label.equals(at(role), ignoreCase = true) }
        SetEntry(date = day, exercise = at(ex), category = at(cat), weight = w, reps = n, notes = at(note),
            sessionRole = saved ?: SessionRole.NONE, roleFrom = if (saved == null) RoleFrom.AUTO else RoleFrom.IMPORT)
    }
}

/** Skips sets already logged. Identical sets within one file are all kept. */
fun newSets(parsed: List<SetEntry>, existing: List<SetEntry>): List<SetEntry> {
    val have = existing.groupingBy { it.key }.eachCount()
    return parsed.groupBy { it.key }.flatMap { (key, list) -> list.drop(have[key] ?: 0) }
}

/** Sets that aren't in the log yet, under their clean names, and the aliases for names cleaned for the first time. */
fun setsToAdd(parsed: List<SetEntry>, existing: List<SetEntry>, saved: Map<String, ExerciseAlias>, mapping: Map<String, ExerciseMapping>): Pair<List<SetEntry>, List<ExerciseAlias>> {
    val (sets, aliases) = normalizeSets(parsed, existing.map { it.exercise }.distinct(), saved, mapping)
    val fresh = afterLogged(newSets(sets, existing), existing)
    val names = fresh.map { it.rawName }.toSet()
    return fresh to aliases.filter { a -> saved[a.rawName]?.canonicalName != a.canonicalName && a.rawName in names }
}

/** On a day that already has a workout, imported exercises go after it. */
private fun afterLogged(fresh: List<SetEntry>, existing: List<SetEntry>): List<SetEntry> {
    val days = existing.groupBy { it.date }
    val order = fresh.groupBy { it.date }.mapValues { (_, sets) -> sets.map { it.exercise }.distinct() }
    return fresh.map { s ->
        val day = days[s.date] ?: return@map s
        s.copy(position = day.firstOrNull { it.exercise == s.exercise }?.position ?: (day.maxOf { it.position } + 1 + order.getValue(s.date).indexOf(s.exercise)))
    }
}

/** Returns the new sets' ids. A name cleaned for the first time is listed as a merge, so it can be undone. */
suspend fun addSets(dao: SetDao, fresh: List<SetEntry>, cleaned: List<ExerciseAlias>): List<Long> {
    dao.saveAliases(cleaned)
    dao.saveChoices(cleaned.map { MergeChoice(source = it.rawName, target = it.canonicalName, merged = true, at = System.currentTimeMillis()) })
    return dao.insert(fresh)
}

suspend fun importCsv(dao: SetDao, text: String): Int {
    val (fresh, cleaned) = setsToAdd(readCsv(text), dao.snapshot(), dao.aliasSnapshot().associateBy { it.rawName }, dao.mappingSnapshot().associateBy { it.name })
    return addSets(dao, fresh, cleaned).size
}

/** The columns are the ones FitNotes uses, plus the tag of each set. */
fun exportCsv(sets: List<SetEntry>) = buildString {
    fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
    append("Date,Exercise,Category,Weight (lbs),Reps,Comment,Session Role\n")
    sets.filter { it.done }.forEach {
        append("${it.date},${q(it.exercise)},${q(it.category)},${it.weight},${it.reps},${q(it.notes)},${if (it.sessionRole == SessionRole.NONE) "" else it.sessionRole.label}\n")
    }
}
