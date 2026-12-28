package com.example.fitdash

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/** What you add when finishing a workout. Times are only stored when you set them, and otherwise follow the sets. */
@Entity
data class WorkoutDetail(@PrimaryKey val date: String, val start: Long? = null, val end: Long? = null, val rpe: Double? = null, val notes: String = "", val finished: Boolean = false)

/** A walk, run or class imported from somewhere else. It's kept apart from your sets, so it never touches records, roles or your streak. */
@Entity
data class PastActivity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val date: String, val name: String, val start: Long? = null, val minutes: Int, val kcal: Double? = null,
    val notes: String = "", val app: String = "", val run: Long = 0,
    /** Meters, meters climbed and beats a minute, each only when it was measured or typed in. */
    val distance: Double? = null, val climb: Double? = null, val pulse: Int? = null
)

/** Something FitDash has put into Health Connect, and what it said, so only changes are sent again. */
@Entity
data class HealthWrite(@PrimaryKey val id: String, val kind: String, val date: String, val content: String, val at: Long)

/** A Health Connect record that was imported, by its id there. It stays listed if you delete the copy here, so it isn't brought back. */
@Entity
data class ImportedRecord(@PrimaryKey val id: String, val run: Long)

/** One import. `undo` holds what can't be found again by the import's own number. */
@Entity
data class ImportRun(@PrimaryKey(autoGenerate = true) val id: Long = 0, val at: Long, val label: String, val summary: String, val undo: String = "")

@Dao
interface SyncDao {
    @Query("SELECT * FROM WorkoutDetail") fun details(): Flow<List<WorkoutDetail>>
    @Query("SELECT * FROM WorkoutDetail") suspend fun detailsNow(): List<WorkoutDetail>
    @Upsert suspend fun saveDetail(detail: WorkoutDetail)

    @Query("SELECT * FROM PastActivity ORDER BY date, start, id") fun activities(): Flow<List<PastActivity>>
    @Query("SELECT * FROM PastActivity ORDER BY date, start, id") suspend fun activitiesNow(): List<PastActivity>
    @Insert suspend fun addActivities(activities: List<PastActivity>)
    @Update suspend fun updateActivity(activity: PastActivity)
    @Delete suspend fun deleteActivity(activity: PastActivity)

    @Query("SELECT * FROM HealthWrite") suspend fun written(): List<HealthWrite>
    @Query("SELECT kind, COUNT(*) AS count FROM HealthWrite GROUP BY kind") fun writtenCounts(): Flow<List<KindCount>>
    @Upsert suspend fun wrote(rows: List<HealthWrite>)
    @Query("DELETE FROM HealthWrite WHERE id IN (:ids)") suspend fun forget(ids: List<String>)

    @Query("SELECT id FROM ImportedRecord") suspend fun importedIds(): List<String>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addImported(rows: List<ImportedRecord>)

    @Query("SELECT * FROM ImportRun ORDER BY id DESC") fun runs(): Flow<List<ImportRun>>
    @Insert suspend fun addRun(run: ImportRun): Long
    @Update suspend fun updateRun(run: ImportRun)
    @Delete suspend fun deleteRun(run: ImportRun)
    @Query("DELETE FROM FoodLogEntry WHERE run = :run") suspend fun dropFoods(run: Long)
    @Query("DELETE FROM PastActivity WHERE run = :run") suspend fun dropActivities(run: Long)
    @Query("DELETE FROM ImportedRecord WHERE run = :run") suspend fun dropImported(run: Long)
    @Query("DELETE FROM SetEntry WHERE id IN (:ids)") suspend fun dropSets(ids: List<Long>)
}

data class KindCount(val kind: String, val count: Int)

/** Also part of version 7. */
val syncTables = listOf(
    "ALTER TABLE `SetEntry` ADD COLUMN `at` INTEGER",
    "CREATE TABLE IF NOT EXISTS `WorkoutDetail` (`date` TEXT NOT NULL, `start` INTEGER, `end` INTEGER, `rpe` REAL, `notes` TEXT NOT NULL, `finished` INTEGER NOT NULL, PRIMARY KEY(`date`))",
    "CREATE TABLE IF NOT EXISTS `PastActivity` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `name` TEXT NOT NULL, `start` INTEGER, `minutes` INTEGER NOT NULL, `kcal` REAL, " +
        "`notes` TEXT NOT NULL, `app` TEXT NOT NULL, `run` INTEGER NOT NULL)",
    "CREATE TABLE IF NOT EXISTS `MealDraft` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, `meal` TEXT NOT NULL, `photo` TEXT, `meatGrams` REAL, `vegGrams` REAL, `sauceGrams` REAL, `reference` TEXT, `basis` TEXT, " +
        "`note` TEXT NOT NULL, `status` TEXT NOT NULL, `answer` TEXT, `source` TEXT, `error` TEXT, `createdAt` INTEGER NOT NULL, `loggedAt` INTEGER)",
    "CREATE TABLE IF NOT EXISTS `HealthWrite` (`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `date` TEXT NOT NULL, `content` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    "CREATE TABLE IF NOT EXISTS `ImportedRecord` (`id` TEXT NOT NULL, `run` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    "CREATE TABLE IF NOT EXISTS `ImportRun` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `at` INTEGER NOT NULL, `label` TEXT NOT NULL, `summary` TEXT NOT NULL, `undo` TEXT NOT NULL)")
