package com.example.fitdash

import android.content.Context
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject

// ---- Cleaning up names, such as FitNotes' "🟥 Lat Pulldown (Primary)" ----

/** `role` is null when the name has no marker. */
data class ParsedName(val name: String, val role: SessionRole?)

private val redMarks = listOf("🟥", "🔴")
private val greenMarks = listOf("🟩", "🟢")
private val roleWord = Regex("[(\\[]\\s*(primary|secondary)\\s*[)\\]]|[-–]\\s*(primary|secondary)\\s*$", RegexOption.IGNORE_CASE)
private val loadTag = Regex("[(\\[]\\s*(light|heavy)\\s*[)\\]]", RegexOption.IGNORE_CASE)

/** Takes the markers off a name. A written role wins over a color, and a color over "(Light)", which means secondary too. Other brackets, such as "(Dumbbell)", stay. */
fun parseName(raw: String): ParsedName {
    val word = roleWord.find(raw)?.value?.lowercase()
    val role = when {
        word != null -> if ("primary" in word) SessionRole.PRIMARY else SessionRole.SECONDARY
        redMarks.any { it in raw } -> SessionRole.PRIMARY
        greenMarks.any { it in raw } -> SessionRole.SECONDARY
        loadTag.findAll(raw).any { it.groupValues[1].equals("light", ignoreCase = true) } -> SessionRole.SECONDARY
        else -> null
    }
    val bare = (redMarks + greenMarks + "\uFE0F").fold(raw) { s, mark -> s.replace(mark, " ") }
    val name = bare.replace(roleWord, " ").replace(loadTag, " ").replace(Regex("\\s+"), " ").trim(' ', '-', '–')
    return ParsedName(name.ifEmpty { raw.trim() }, role)
}

/** Everything known about a logged name. Nothing here asks Gemini: its answers are read from what was saved. */
data class Normalized(val rawName: String, val canonicalName: String, val movement: Movement?, val variant: Variant?, val role: SessionRole?)

/**
 * A saved alias first, then the marker rules. `known` holds the exercises already in the log, for their spelling. A name that's
 * in there as it is stays that way, which is the case after undoing a clean-up. Gemini's names are only suggestions, so they don't count.
 */
fun normalize(raw: String, known: Collection<String>, aliases: Map<String, ExerciseAlias>, mapping: Map<String, ExerciseMapping>): Normalized {
    val alias = aliases[raw]?.takeIf { it.source != BY_GEMINI }
    val parsed = parseName(raw)
    val name = alias?.canonicalName ?: if (parsed.role == null || raw in known) raw
        else known.firstOrNull { it.equals(parsed.name, ignoreCase = true) && parseName(it).role == null } ?: builtInName(parsed.name) ?: parsed.name
    val match = resolve(name, mapping)
    return Normalized(raw, name, movementOf(name, match), match?.variant, alias?.role ?: parsed.role)
}

private fun builtInName(name: String) = builtIn.values.firstNotNullOfOrNull { names -> names.firstOrNull { it.equals(name, ignoreCase = true) } }

/** Imported sets under their clean names, keeping the name from the file, plus an alias for every name that changed. */
fun normalizeSets(sets: List<SetEntry>, known: Collection<String>, aliases: Map<String, ExerciseAlias>, mapping: Map<String, ExerciseMapping>): Pair<List<SetEntry>, List<ExerciseAlias>> {
    val spelled = known.toMutableSet()
    val names = sets.map { it.exercise }.distinct().sortedBy { parseName(it).role != null }.associateWith { raw -> normalize(raw, spelled, aliases, mapping).also { spelled += it.canonicalName } }
    return sets.map { s ->
        val n = names.getValue(s.exercise)
        val named = s.copy(exercise = n.canonicalName, rawName = s.exercise)
        // A role column in the file is newer than a marker in the name
        if (n.role == null || s.roleFrom != RoleFrom.AUTO) named else named.copy(sessionRole = n.role, roleFrom = RoleFrom.IMPORT)
    } to names.values.filter { it.canonicalName != it.rawName }.map { ExerciseAlias(it.rawName, it.canonicalName, it.role, BY_RULE) }
}

// ---- Finding duplicates ----

private val phrases = listOf("push downs?" to "pushdown", "pull downs?" to "pulldown", "pull ups?" to "pullup", "chin ups?" to "chinup", "push ups?" to "pushup", "sit ups?" to "situp", "dead lifts?" to "deadlift",
    "step ups?" to "stepup", "t bar" to "tbar", "ez bar" to "ezbar", "smith machine" to "smith", "overhead press" to "ohp", "romanian deadlifts?" to "rdl", "(single|one) arm" to "onearm", "(single|one) leg" to "oneleg")
private val words = mapOf("db" to "dumbbell", "dbs" to "dumbbell", "bb" to "barbell", "kb" to "kettlebell", "flye" to "fly", "flyes" to "fly", "flies" to "fly", "flys" to "fly")
private val equipment = setOf("barbell", "dumbbell", "smith", "machine", "cable", "kettlebell")
private val filler = setOf("flat", "the", "with", "on", "and", "a", "using")

/** Equal for names that say the same exercise in other words: case, punctuation, markers, word order, plurals and names for equipment. */
fun signature(name: String): String {
    var text = " " + mappingKey(name).replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim() + " "
    for ((from, to) in phrases) text = text.replace(Regex("\\b$from\\b"), to)
    val all = text.trim().split(" ").map { w -> words[w] ?: if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss")) w.dropLast(1) else w }.filter { it !in filler }
    // "Bench Press" means a barbell and "Lat Pulldown" a cable, so the usual equipment can be left out
    val tool = all.firstOrNull { it in equipment } ?: when (ruleFor(name)?.variant?.id) {
        "barbell", "deadlift", "rdl" -> "barbell"; "hack", "machine" -> "machine"; "smith", "smith_rdl" -> "smith"; "db" -> "dumbbell"; "cable" -> "cable"; else -> "" }
    return "$tool:" + all.filter { it !in equipment }.distinct().sorted().joinToString(" ")
}

/** `source` could become `target`. Nothing happens until it's approved. */
data class MergeIdea(val source: String, val target: String, val sourceSets: Int, val targetSets: Int, val byGemini: Boolean)

/** Logged names that look like the same exercise, each paired with the one used most. Pairs you kept apart are left out. */
fun mergeIdeas(sets: List<SetEntry>, aliases: Collection<ExerciseAlias>, choices: List<MergeChoice>): List<MergeIdea> {
    val counts = sets.filter { it.done }.groupingBy { it.exercise }.eachCount()
    fun best(names: Collection<String>) = names.maxWithOrNull(compareBy({ counts[it] ?: 0 }, { builtInName(it) == it }, { parseName(it).role == null }))
    val groups = counts.keys.groupBy { signature(it) }
    val same = groups.values.filter { it.size > 1 }.flatMap { names -> val target = best(names)!!; (names - target).map { MergeIdea(it, target, counts.getValue(it), counts.getValue(target), false) } }
    val gemini = aliases.filter { it.source == BY_GEMINI && it.rawName in counts && signature(it.rawName) != signature(it.canonicalName) }.map { a ->
        val target = best(groups[signature(a.canonicalName)].orEmpty()) ?: builtInName(a.canonicalName) ?: a.canonicalName
        MergeIdea(a.rawName, target, counts.getValue(a.rawName), counts[target] ?: 0, true)
    }
    val apart = choices.filter { !it.merged }.map { setOf(it.source, it.target) }.toSet()
    return (same + gemini).distinctBy { it.source }.filter { setOf(it.source, it.target) !in apart }.sortedByDescending { it.sourceSets }
}

// ---- Merging and undoing ----

data class NamedRow(val id: Long, val name: String, val raw: String? = null)

/** Every place an exercise name is stored. Merging and undoing are worked out on this, then the differences are written. */
data class NameState(val sets: List<NamedRow>, val plans: List<NamedRow>, val exercises: Map<String, Exercise>, val aliases: Map<String, ExerciseAlias>)

/** What a merge changed, so exactly that can be put back. */
data class MergeRecord(val sets: List<Long>, val plans: List<Long>, val source: Exercise?, val before: Exercise?, val after: Exercise?, val aliases: List<ExerciseAlias>) {
    fun write(): String = JSONObject().put("sets", JSONArray(sets)).put("plans", JSONArray(plans)).put("source", source?.json()).put("before", before?.json()).put("after", after?.json())
        .put("aliases", JSONArray(aliases.map { a -> JSONObject().put("raw", a.rawName).put("name", a.canonicalName).put("role", a.role?.name).put("source", a.source) })).toString()
    companion object {
        fun read(text: String): MergeRecord {
            val o = if (text.isBlank()) JSONObject() else JSONObject(text)
            fun ids(key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty()
            return MergeRecord(ids("sets"), ids("plans"), o.optJSONObject("source")?.exercise(), o.optJSONObject("before")?.exercise(), o.optJSONObject("after")?.exercise(),
                o.optJSONArray("aliases")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { r ->
                    ExerciseAlias(r.getString("raw"), r.getString("name"), SessionRole.entries.firstOrNull { it.name == r.optString("role") }, r.getString("source")) } }.orEmpty())
        }
    }
}

private fun Exercise.json() = JSONObject().put("name", name).put("category", category).put("favorite", favorite).put("notes", notes).put("increment", increment).put("rest", rest).put("graph", graph).put("low", repLow).put("high", repHigh).put("hidden", hidden)
private fun JSONObject.exercise() = Exercise(getString("name"), getString("category"), getBoolean("favorite"), getString("notes"), if (has("increment")) getDouble("increment") else null,
    if (has("rest")) getInt("rest") else null, if (has("graph")) getString("graph") else null, if (has("low")) getInt("low") else null, if (has("high")) getInt("high") else null, optBoolean("hidden"))

/** Moves everything called `source` to `target`. Set roles, weights and raw names aren't touched. */
fun merge(state: NameState, source: String, target: String, by: String = BY_YOU): Pair<NameState, MergeRecord> {
    val from = state.exercises[source]
    val to = state.exercises[target]
    // A favorite stays one, notes are joined, and the target's own defaults win
    val joined = if (from == null) to else Exercise(target, (to ?: from).category, from.favorite || to?.favorite == true, listOfNotNull(to?.notes, from.notes).filter { it.isNotBlank() }.distinct().joinToString("\n"),
        to?.increment ?: from.increment, to?.rest ?: from.rest, to?.graph ?: from.graph, to?.repLow ?: from.repLow, to?.repHigh ?: from.repHigh)
    val old = state.aliases.values.filter { it.rawName == source || it.canonicalName == source }
    val record = MergeRecord(state.sets.filter { it.name == source }.map { it.id }, state.plans.filter { it.name == source }.map { it.id }, from, to, joined, old)
    fun List<NamedRow>.moved() = map { if (it.name == source) it.copy(name = target) else it }
    val aliases = state.aliases + old.associate { it.rawName to it.copy(canonicalName = target) } + (source to ExerciseAlias(source, target, state.aliases[source]?.role ?: parseName(source).role, by))
    return NameState(state.sets.moved(), state.plans.moved(), (state.exercises - source).let { if (joined == null) it else it + (target to joined) }, aliases) to record
}

/** Puts a merge back. Sets imported as `source` since then go back with it, and ones logged as `target` stay. */
fun unmerge(state: NameState, source: String, target: String, record: MergeRecord): NameState {
    val sets = record.sets.toSet()
    val plans = record.plans.toSet()
    // Settings changed since the merge are yours, so they stay
    val exercises = if (state.exercises[target] != record.after) state.exercises else if (record.before == null) state.exercises - target else state.exercises + (target to record.before)
    return NameState(state.sets.map { if (it.name == target && (it.id in sets || it.raw == source)) it.copy(name = source) else it }, state.plans.map { if (it.name == target && it.id in plans) it.copy(name = source) else it },
        if (record.source == null) exercises else exercises + (source to record.source), state.aliases - source + record.aliases.associateBy { it.rawName })
}

/** A merge can only be undone while its target hasn't itself been merged into something else. */
fun canUndo(choice: MergeChoice, all: List<MergeChoice>) = !choice.merged || all.none { it.merged && it.id > choice.id && it.source == choice.target }

private fun <T> SupportSQLiteDatabase.rows(sql: String, read: (android.database.Cursor) -> T): List<T> = query(sql).use { q -> buildList { while (q.moveToNext()) add(read(q)) } }

private fun loadNames(db: SupportSQLiteDatabase) = NameState(
    db.rows("SELECT id, exercise, rawName FROM SetEntry") { NamedRow(it.getLong(0), it.getString(1), it.getString(2)) },
    db.rows("SELECT id, exercise FROM RoutineExercise") { NamedRow(it.getLong(0), it.getString(1)) },
    db.rows("SELECT name, category, favorite, notes, increment, rest, graph, repLow, repHigh, hidden FROM Exercise") { Exercise(it.getString(0), it.getString(1), it.getInt(2) != 0, it.getString(3),
        if (it.isNull(4)) null else it.getDouble(4), if (it.isNull(5)) null else it.getInt(5), it.getString(6), if (it.isNull(7)) null else it.getInt(7), if (it.isNull(8)) null else it.getInt(8), it.getInt(9) != 0) }.associateBy { it.name },
    db.rows("SELECT rawName, canonicalName, role, source FROM ExerciseAlias") { q -> ExerciseAlias(q.getString(0), q.getString(1), SessionRole.entries.firstOrNull { it.name == q.getString(2) }, q.getString(3)) }.associateBy { it.rawName })

private fun writeNames(db: SupportSQLiteDatabase, old: NameState, new: NameState) {
    for ((table, was, now) in listOf(Triple("SetEntry", old.sets, new.sets), Triple("RoutineExercise", old.plans, new.plans)))
        now.filterIndexed { i, row -> row.name != was[i].name }.groupBy { it.name }.forEach { (name, rows) ->
            rows.chunked(500).forEach { some -> db.execSQL("UPDATE $table SET exercise = ? WHERE id IN (${some.joinToString { "${it.id}" }})", arrayOf(name)) } }
    (old.exercises.keys - new.exercises.keys).forEach { db.execSQL("DELETE FROM Exercise WHERE name = ?", arrayOf(it)) }
    new.exercises.values.filter { old.exercises[it.name] != it }.forEach { e ->
        db.execSQL("INSERT OR REPLACE INTO Exercise (name, category, favorite, notes, increment, rest, graph, repLow, repHigh, hidden) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", arrayOf<Any?>(e.name, e.category, if (e.favorite) 1 else 0, e.notes, e.increment, e.rest, e.graph, e.repLow, e.repHigh, if (e.hidden) 1 else 0)) }
    (old.aliases.keys - new.aliases.keys).forEach { db.execSQL("DELETE FROM ExerciseAlias WHERE rawName = ?", arrayOf(it)) }
    new.aliases.values.filter { old.aliases[it.rawName] != it }.forEach { a ->
        db.execSQL("INSERT OR REPLACE INTO ExerciseAlias (rawName, canonicalName, role, source) VALUES (?, ?, ?, ?)", arrayOf(a.rawName, a.canonicalName, a.role?.name, a.source)) }
}

private fun mergeIn(db: SupportSQLiteDatabase, source: String, target: String, by: String) {
    if (source == target) return
    val state = loadNames(db)
    val (after, record) = merge(state, source, target, by)
    writeNames(db, state, after)
    // What was kept apart from the old name is kept apart from the new one
    db.execSQL("INSERT INTO MergeChoice (source, target, merged, at, undo) SELECT ?, CASE WHEN source = ? THEN target ELSE source END, 0, at, '' FROM MergeChoice WHERE merged = 0 AND (source = ? OR target = ?) AND source != ? AND target != ?", arrayOf(target, source, source, source, target, target))
    db.execSQL("INSERT INTO MergeChoice (source, target, merged, at, undo) VALUES (?, ?, 1, ?, ?)", arrayOf<Any?>(source, target, System.currentTimeMillis(), record.write()))
}

suspend fun mergeExercises(c: Context, source: String, target: String) = database(c).let { db -> db.withTransaction { mergeIn(db.openHelper.writableDatabase, source, target, BY_YOU) } }

suspend fun undoChoice(c: Context, choice: MergeChoice) = database(c).let { db ->
    db.withTransaction {
        val raw = db.openHelper.writableDatabase
        if (choice.merged) loadNames(raw).let { writeNames(raw, it, unmerge(it, choice.source, choice.target, MergeRecord.read(choice.undo))) }
        raw.execSQL("DELETE FROM MergeChoice WHERE id = ?", arrayOf<Any?>(choice.id))
    }
}

/** Upgrades a log from before roles had their own column: markers become roles, and each cleaned name can be undone like any other merge. */
fun stripMarkers(db: SupportSQLiteDatabase) {
    db.execSQL("UPDATE SetEntry SET rawName = exercise WHERE rawName IS NULL")
    val names = db.rows("SELECT exercise FROM SetEntry UNION SELECT exercise FROM RoutineExercise UNION SELECT name FROM Exercise") { it.getString(0) }
    // Mappings used to drop every bracket, so carry yours over to names that now keep "(Dumbbell)"
    for (name in names) {
        val old = name.replace(Regex("\\([^)]*\\)"), " ").replace(Regex("[^\\p{L}\\p{N} /&'.-]"), " ").replace(Regex("\\s+"), " ").trim().lowercase()
        if (old != mappingKey(name)) db.execSQL("INSERT OR IGNORE INTO ExerciseMapping (name, lift, variant, source) SELECT ?, lift, variant, source FROM ExerciseMapping WHERE name = ? AND source = '$BY_YOU'", arrayOf(mappingKey(name), old))
    }
    val (marked, plain) = names.partition { parseName(it).role != null }
    val known = plain.toMutableSet()
    for (raw in marked) {
        val clean = normalize(raw, known, emptyMap(), emptyMap()).also { known += it.canonicalName }
        db.execSQL("UPDATE SetEntry SET sessionRole = ?, roleFrom = 'IMPORT' WHERE exercise = ? AND roleFrom = 'AUTO'", arrayOf(clean.role!!.name, raw))
        db.execSQL("UPDATE RoutineExercise SET role = ? WHERE exercise = ?", arrayOf(clean.role.name, raw))
        mergeIn(db, raw, clean.canonicalName, BY_RULE)
    }
}
