package com.example.fitdash

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

@Entity
data class SetEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: String, val exercise: String, val category: String,
    val weight: Double, val reps: Int, val notes: String = ""
) {
    val e1rm get() = weight * (1 + reps / 30.0)
    val key get() = listOf(date, exercise, weight, reps, notes)
}

/** Favorites and custom exercises. Built-in exercises live in Library.kt. */
@Entity
data class Exercise(@PrimaryKey val name: String, val category: String, val favorite: Boolean = false)

@Entity
data class RoutineSet(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val routine: String, val exercise: String, val category: String, val weight: Double, val reps: Int
)

@Dao
interface SetDao {
    @Query("SELECT * FROM SetEntry ORDER BY date, id") fun all(): Flow<List<SetEntry>>
    @Query("SELECT * FROM SetEntry") suspend fun snapshot(): List<SetEntry>
    @Insert suspend fun insert(sets: List<SetEntry>)
    @Update suspend fun update(set: SetEntry)
    @Delete suspend fun delete(sets: List<SetEntry>)
    @Query("SELECT * FROM Exercise") fun exercises(): Flow<List<Exercise>>
    @Upsert suspend fun saveExercise(exercise: Exercise)
    @Query("SELECT * FROM RoutineSet ORDER BY id") fun routines(): Flow<List<RoutineSet>>
    @Insert suspend fun insertRoutine(sets: List<RoutineSet>)
    @Query("DELETE FROM RoutineSet WHERE routine = :name") suspend fun deleteRoutine(name: String)
}

/** Adds the two new tables and leaves logged sets untouched. */
private val addExercisesAndRoutines = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Exercise` (`name` TEXT NOT NULL, `category` TEXT NOT NULL, " +
            "`favorite` INTEGER NOT NULL, PRIMARY KEY(`name`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `RoutineSet` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`routine` TEXT NOT NULL, `exercise` TEXT NOT NULL, `category` TEXT NOT NULL, " +
            "`weight` REAL NOT NULL, `reps` INTEGER NOT NULL)")
    }
}

@Database(entities = [SetEntry::class, Exercise::class, RoutineSet::class], version = 2, exportSchema = false)
abstract class Db : RoomDatabase() { abstract fun sets(): SetDao }

private var instance: Db? = null
fun database(context: Context): Db =
    instance ?: Room.databaseBuilder(context, Db::class.java, "workouts.db")
        .addMigrations(addExercisesAndRoutines).build().also { instance = it }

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

/** Returns the number of sets added. Identical sets within one file are all kept. */
suspend fun importCsv(dao: SetDao, text: String): Int {
    val rows = parseCsv(text.removePrefix("\uFEFF"))
    val head = rows.firstOrNull()?.map { it.trim().lowercase() } ?: error("Empty file")
    fun col(vararg names: String) = head.indexOfFirst { it in names }
    val date = col("date"); val ex = col("exercise"); val cat = col("category"); val reps = col("reps")
    val lbs = col("weight (lbs)"); val kg = col("weight (kg)", "weight (kgs)")
    val plain = col("weight"); val unit = col("weight unit"); val note = col("notes", "comment")
    require(date >= 0 && ex >= 0 && reps >= 0 && maxOf(lbs, kg, plain) >= 0) { "Not a FitNotes export" }
    val weightCol = if (lbs >= 0) lbs else if (kg >= 0) kg else plain
    val parsed = rows.drop(1).mapNotNull { r ->
        fun at(i: Int) = r.getOrNull(i)?.trim().orEmpty()
        val n = at(reps).toIntOrNull() ?: return@mapNotNull null
        val day = runCatching { LocalDate.parse(at(date)).toString() }.getOrNull() ?: return@mapNotNull null
        val isKg = lbs < 0 && (kg >= 0 || at(unit).lowercase().startsWith("kg"))
        val raw = at(weightCol).toDoubleOrNull() ?: 0.0
        val w = if (isKg) Math.round(raw * 2.20462 * 10) / 10.0 else raw
        SetEntry(date = day, exercise = at(ex), category = at(cat), weight = w, reps = n, notes = at(note))
    }
    val have = dao.snapshot().groupingBy { it.key }.eachCount()
    val fresh = parsed.groupBy { it.key }.flatMap { (key, list) -> list.drop(have[key] ?: 0) }
    dao.insert(fresh)
    return fresh.size
}

// Bodyweight multiples for Beginner, Novice, Intermediate, Advanced
private val standards = listOf(
    setOf("flat barbell bench press", "bench press", "barbell bench press") to listOf(0.5, 0.75, 1.25, 1.75),
    setOf("barbell squat", "squat", "back squat") to listOf(0.75, 1.25, 1.5, 2.25),
    setOf("deadlift", "barbell deadlift") to listOf(1.0, 1.5, 2.0, 2.5),
    setOf("overhead press", "barbell overhead press") to listOf(0.35, 0.55, 0.8, 1.05)
)

data class Strength(val rank: String, val progress: Float, val level: Int, val weekSessions: Int, val pr: String)

fun strength(sets: List<SetEntry>, bodyweight: Double): Strength {
    val today = LocalDate.now()
    val weekAgo = today.minusDays(6).toString()
    val scores = mutableListOf<Double>()
    for ((names, t) in standards) {
        val lift = sets.filter { it.exercise.lowercase() in names && it.reps > 0 }
        val best = lift.maxByOrNull { it.e1rm } ?: continue
        val ratio = best.e1rm / bodyweight
        val k = t.count { ratio >= it }
        val lower = if (k == 0) 0.0 else t[k - 1]
        scores.add(if (k == 4) 4.0 else k + (ratio - lower) / (t[k] - lower))
    }
    var pr = "No new e1RM PR in the last 7 days"
    var bestGain = 0.0
    for (lift in sets.filter { it.reps > 0 }.groupBy { it.exercise.lowercase() }.values) {
        val (recent, older) = lift.partition { it.date >= weekAgo }
        val best = recent.maxByOrNull { it.e1rm } ?: continue
        val previous = older.maxOfOrNull { it.e1rm } ?: continue
        val gain = best.e1rm - previous
        if (gain > bestGain) { bestGain = gain; pr = "+%.1f lbs e1RM on %s this week".format(gain, best.exercise) }
    }
    val p = if (scores.isEmpty()) 0.0 else scores.average()
    val rank = listOf("Untrained", "Beginner", "Novice", "Intermediate", "Advanced")[p.toInt()]
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
    val week = sets.filter { it.date >= monday && it.date <= today.toString() }.map { it.date }.distinct().size
    return Strength(rank, p.toFloat(), p.toInt(), week, pr)
}

/**
 * Ids of sets that were a personal record when performed: more weight than any earlier set of that exercise
 * with the same reps or more. The first day an exercise is logged sets the baseline and earns nothing.
 */
fun trophies(sets: List<SetEntry>): Set<Long> {
    val won = mutableSetOf<Long>()
    for (lift in sets.filter { it.reps > 0 }.groupBy { it.exercise.lowercase() }.values) {
        val ordered = lift.sortedWith(compareBy({ it.date }, { it.id }))
        val best = DoubleArray(101)
        for (s in ordered) {
            val r = s.reps.coerceAtMost(100)
            var record = 0.0
            for (i in r..100) if (best[i] > record) record = best[i]
            if (s.date > ordered.first().date && s.weight > record) won.add(s.id)
            if (s.weight > best[r]) best[r] = s.weight
        }
    }
    return won
}

fun exportCsv(sets: List<SetEntry>) = buildString {
    fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
    append("Date,Exercise,Category,Weight (lbs),Reps,Comment\n")
    sets.forEach { append("${it.date},${q(it.exercise)},${q(it.category)},${it.weight},${it.reps},${q(it.notes)}\n") }
}
