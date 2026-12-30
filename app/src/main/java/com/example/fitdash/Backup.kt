package com.example.fitdash

import android.content.Context
import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONObject

val notInBackup = setOf("rest_ends", "rest_paused", "rest_used", "coach_waiting", "coach_waiting_live", "coach_waiting_at", "coach_waiting_mode", "camera_asked", "notify_asked",
    "update_checked_at", "update_found", "update_waiting", "update_later", "update_later_at", "remind_last", "wake_now")

/** Added in version 0.6 and later, so older backups don't have them. */
private val newer = setOf("BodyScan", "BodyProfile", "ExerciseMapping", "ExerciseAlias", "MergeChoice", "FoodItem", "FoodLogEntry", "SavedRecipe", "RecipeIngredient",
    "MealDraft", "WorkoutDetail", "PastActivity", "ImportedRecord", "ImportRun", "Tracked", "DailyMetric", "Med", "Fast", "Program", "ProgramDay", "PlannedMeal", "ShoppingItem", "MuscleMap", "WakeAlarm")
// Progress photos stay on the phone they were taken on, so their list isn't part of a backup either, and restoring one leaves them alone
private val everyTable = listOf("SetEntry", "Exercise", "Routine", "RoutineDay", "RoutineExercise", "BodyEntry") + newer

/** Everything except your keys, any photos and the list of what this phone has written to Health Connect, as one JSON file. */
suspend fun writeBackup(c: Context): String {
    val db = database(c).openHelper.readableDatabase
    val tables = JSONObject()
    for (table in everyTable) {
        val rows = JSONArray()
        db.query("SELECT * FROM `$table`").use { q ->
            while (q.moveToNext()) {
                val row = JSONObject()
                for (i in 0 until q.columnCount) when (q.getType(i)) {
                    android.database.Cursor.FIELD_TYPE_NULL -> {}
                    android.database.Cursor.FIELD_TYPE_INTEGER -> row.put(q.getColumnName(i), q.getLong(i))
                    android.database.Cursor.FIELD_TYPE_FLOAT -> row.put(q.getColumnName(i), q.getDouble(i))
                    else -> row.put(q.getColumnName(i), q.getString(i))
                }
                rows.put(row)
            }
        }
        tables.put(table, rows)
    }
    val settings = JSONObject()
    prefs(c).all.filterKeys { it !in notInBackup }.forEach { (k, v) -> settings.put(k, v) }
    return JSONObject().put("app", "FitDash").put("version", 3).put("tables", tables).put("settings", settings).put("portions", Portions.now(c).json()).put("look", lookStore(c).json()).toString()
}

/** Replaces everything in the app with the backup. Either all of it is restored or none of it. */
suspend fun restoreBackup(c: Context, text: String): String {
    val file = JSONObject(text)
    require(file.optString("app") == "FitDash" && file.optInt("version") == 3) { "it isn't a FitDash backup" }
    val tables = file.getJSONObject("tables")
    val db = database(c)
    var sets = 0
    db.withTransaction {
        val raw = db.openHelper.writableDatabase
        for (table in everyTable) {
            raw.execSQL("DELETE FROM `$table`")
            val columns = raw.query("SELECT * FROM `$table` LIMIT 0").use { it.columnNames.toSet() }
            val rows = if (table in newer) tables.optJSONArray(table) ?: continue else tables.getJSONArray(table)
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val names = row.keys().asSequence().filter { it in columns }.toList()
                raw.execSQL("INSERT INTO `$table` (${names.joinToString { "`$it`" }}) VALUES (${names.joinToString { "?" }})",
                    names.map { row.get(it) }.toTypedArray())
            }
            if (table == "SetEntry") sets = rows.length()
        }
        if (!tables.has("BodyScan")) moveScans(raw)
        if (!tables.has("ExerciseAlias")) stripMarkers(raw)
        // Read once the way the app reads it. A file that was changed by hand can hold something it can't, and then all of this is undone.
        db.sets().run { snapshot(); bodySnapshot(); scanSnapshot() }; db.food().run { foodsNow(); entriesSince("") }
    }
    db.invalidationTracker.refreshVersionsAsync()
    val settings = file.optJSONObject("settings") ?: JSONObject()
    val edit = prefs(c).edit()
    for (k in settings.keys()) when (val v = settings.get(k)) {
        is Boolean -> edit.putBoolean(k, v)
        is Int -> if (k in setOf("rest_total", "rest_volume", "mock", "bed_target", "wake_target", "bed_lead", "active_from", "active_to", "coach_version", "glass_style", "glass_opacity")) edit.putInt(k, v) else edit.putLong(k, v.toLong())
        is Long -> edit.putLong(k, v)
        is String -> edit.putString(k, v)
    }
    edit.apply()
    // A backup from before meals could be changed has the usual four
    if (!settings.has("meals")) prefs(c).edit().remove("meals").apply()
    Meals.load(c)
    Reminders.schedule(c)
    Bedtime.schedule(c)
    Wake.schedule(c)
    file.optJSONObject("portions")?.let { Portions.save(c, portionReferences(it)) }
    file.optJSONObject("look")?.let { lookStore(c).restore(it) }
    return "Restored $sets sets, your routines and your settings"
}

/** Empties every table a backup would fill, for a phone that's given away. Your settings stay. */
suspend fun eraseEverything(c: Context) {
    val db = database(c)
    db.withTransaction { everyTable.forEach { db.openHelper.writableDatabase.execSQL("DELETE FROM `$it`") } }
    db.invalidationTracker.refreshVersionsAsync()
    Wake.schedule(c)
}
