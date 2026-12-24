package com.example.fitdash

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import java.util.zip.ZipInputStream

/** A file that can't be imported, with a message to show. */
class ImportProblem(message: String) : Exception(message)

enum class ImportKind(val label: String, val fields: List<Field>) {
    FOOD("Food", listOf(Field.DATE, Field.TIME, Field.MEAL, Field.FOOD, Field.BRAND, Field.AMOUNT, Field.KCAL, Field.PROTEIN, Field.CARBS, Field.FAT, Field.NOTE)),
    WORKOUT("Workouts", listOf(Field.DATE, Field.TIME, Field.EXERCISE, Field.CATEGORY, Field.SETS, Field.REPS, Field.LOAD, Field.MINUTES, Field.BURNED, Field.ROLE, Field.NOTE)),
    WEIGHT("Weight", listOf(Field.DATE, Field.TIME, Field.WEIGHT, Field.BODY_FAT))
}

/** What a column can hold, and the headings other apps use for it, best match first. */
enum class Field(val label: String, vararg val names: String) {
    DATE("Date", "date", "day", "date time", "datetime", "timestamp", "logged on", "logged at", "start date", "activity date", "start time", "start", "created at"),
    TIME("Time", "time", "time of day", "start time"),
    MEAL("Meal", "meal", "meal type", "meal name", "meal slot", "foods name", "items name", "entries name", "group"),
    FOOD("Food name", "food name", "food", "item", "food item", "name", "description", "product", "title"),
    BRAND("Brand", "brand", "brand name"),
    AMOUNT("Amount", "serving size", "amount", "serving", "servings", "quantity", "portion"),
    KCAL("Calories", "calories", "kcal", "energy", "calorie", "cals", "total calories"),
    PROTEIN("Protein (g)", "protein", "proteins", "total protein"),
    CARBS("Carbs (g)", "carbohydrates", "carbs", "carbohydrate", "total carbohydrate", "total carbohydrates", "net carbs"),
    FAT("Fat (g)", "fat", "total fat", "fats"),
    EXERCISE("Exercise name", "exercise", "exercise name", "activity", "activity name", "activity type", "workout", "workout name", "name", "title"),
    CATEGORY("Type or muscle group", "category", "muscle group", "type", "exercise type"),
    SETS("Sets", "sets", "number of sets"),
    REPS("Reps", "reps per set", "reps", "repetitions"),
    LOAD("Weight lifted", "pounds", "weight", "weight per set", "load", "kilograms"),
    MINUTES("Minutes", "exercise minutes", "minutes", "duration", "duration minutes", "moving time", "elapsed time", "time"),
    BURNED("Calories burned", "exercise calories", "calories burned", "calories", "kcal", "energy burned", "active calories"),
    ROLE("Primary or secondary", "session role"),
    WEIGHT("Weight", "weight", "body weight", "bodyweight", "pounds", "kilograms", "weight value"),
    BODY_FAT("Body fat (%)", "body fat", "body fat percentage", "fat percentage", "fat", "body fat percent"),
    NOTE("Note", "note", "notes", "comment", "comments")
}

/** One set of rows under one row of headings. `kind` is a first guess. */
data class Table(val name: String, val head: List<String>, val rows: List<List<String>>, val kind: ImportKind)

private const val MOST = 40_000_000

/** The tables in a file: a CSV, a JSON export, or a zip of those, such as the one MyFitnessPal emails. */
fun readTables(name: String, bytes: ByteArray): List<Table> {
    if (bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
        val found = mutableListOf<Table>()
        var left = MOST
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val file = entry.name.substringAfterLast('/')
                if (entry.isDirectory || file.startsWith(".") || file.substringAfterLast('.').lowercase() !in setOf("csv", "tsv", "txt", "json")) continue
                val out = ByteArrayOutputStream()
                val part = ByteArray(16_384)
                while (true) { val n = zip.read(part); if (n < 0) break; left -= n; if (left < 0) throw ImportProblem("That zip file is too big to open."); out.write(part, 0, n) }
                // One odd file in there shouldn't stop the others
                try { found += readTables(file, out.toByteArray()) } catch (e: ImportProblem) { /* Nothing usable in this one */ }
            }
        }
        return found.ifEmpty { throw ImportProblem("There's no CSV or JSON with rows in that zip file.") }
    }
    val text = (if (bytes.size > 1 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) String(bytes, Charsets.UTF_16LE) else String(bytes, Charsets.UTF_8)).removePrefix("\uFEFF")
    if (text.isBlank()) throw ImportProblem("That file is empty.")
    if ('\u0000' in text.take(2000)) throw ImportProblem("That isn't a CSV or JSON file.")
    val title = name.substringBeforeLast('.')
    return if (text.trimStart().first() in "{[") readJsonTables(title, text) else listOfNotNull(readCsvTable(title, text)).flatMap { splitKinds(it) }.ifEmpty { throw ImportProblem("There are no rows in that file.") }
}

private fun readCsvTable(name: String, text: String): Table? {
    val top = text.lineSequence().filter { it.isNotBlank() }.take(15).toList()
    // The separator is on the most lines. Decimal commas and commas in names are only on some.
    val by = listOf(',', ';', '\t').maxWith(compareBy({ c -> top.count { c in it } }, { c -> top.sumOf { l -> l.count { it == c } } }))
    val rows = parseCsv(text, by).filter { r -> r.any { it.isNotBlank() } }
    // Some exports start with a title, so the headings are the first row that has a date column
    val at = rows.take(15).indexOfFirst { r -> r.count { it.isNotBlank() } > 1 && r.any { heading(it) in Field.DATE.names } }.coerceAtLeast(0)
    val head = rows.getOrNull(at)?.map { it.trim() } ?: return null
    return Table(name, head, rows.drop(at + 1), guessKind(head)).takeIf { it.rows.isNotEmpty() }
}

/** Every list of objects becomes a table. Lists inside a row, such as the foods of a meal, become rows that keep what's around them. */
private fun readJsonTables(name: String, text: String): List<Table> {
    val root = try { if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text) } catch (e: Exception) { throw ImportProblem("That JSON has a mistake in it: ${e.message?.take(120)}") }
    if (root is JSONObject && root.optString("app") == "FitDash") throw ImportProblem("That's a FitDash backup. Use Restore in Settings under Backup & Export.")
    val found = mutableListOf<Table>()
    fun table(title: String, list: JSONArray) {
        val rows = objects(list).flatMap { flatten(it, emptyMap()) }
        if (rows.isEmpty()) return
        val head = rows.flatMap { it.keys }.distinct()
        found += splitKinds(Table(title, head, rows.map { r -> head.map { r[it].orEmpty() } }, guessKind(head)))
    }
    fun look(title: String, o: JSONObject, depth: Int) {
        for (key in o.keys()) when (val v = o.get(key)) { is JSONArray -> table(key, v); is JSONObject -> if (depth < 3) look(key, v, depth + 1) }
        if (depth == 0 && found.isEmpty()) table(title, JSONArray().put(o))
    }
    if (root is JSONArray) table(name, root) else look(name, root as JSONObject, 0)
    return found.ifEmpty { throw ImportProblem("There are no rows in that JSON file.") }
}

private fun objects(a: JSONArray): List<JSONObject> = (0 until a.length()).mapNotNull { a.optJSONObject(it) }

private fun flatten(o: JSONObject, around: Map<String, String>): List<Map<String, String>> {
    val own = linkedMapOf<String, String>()
    val lists = mutableListOf<Pair<String, List<JSONObject>>>()
    fun read(x: JSONObject) {
        for (key in x.keys()) when (val v = x.get(key)) {
            is JSONObject -> read(v)
            is JSONArray -> objects(v).takeIf { it.isNotEmpty() }?.let { lists += key to it }
            JSONObject.NULL -> {}
            else -> own.putIfAbsent(key, v.toString())
        }
    }
    read(o)
    val here = around + own
    // The "name" of a meal becomes "foods name", so it isn't mistaken for the name of a food inside it
    return if (lists.isEmpty()) listOf(here) else lists.flatMap { (key, inner) -> inner.flatMap { child -> flatten(child, here.mapKeys { (k, _) -> if (child.has(k)) "$key $k" else k }) } }
}

/** "caloriesBurned" and "Calories Burned (kcal)" both become words in lower case. */
private fun heading(s: String): String = s.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
private val unitWords = setOf("g", "mg", "kcal", "cal", "kj", "lb", "lbs", "kg", "kgs", "min", "mins", "grams", "gram")
private fun bare(h: String): String = h.split(" ").dropLastWhile { it in unitWords }.joinToString(" ").ifEmpty { h }

/** Which column holds what. Each column is used once, and fields nothing fits are left out. */
fun mapColumns(head: List<String>, kind: ImportKind): Map<Field, Int> {
    val names = head.map { heading(it) }
    val used = mutableSetOf<Int>()
    val out = linkedMapOf<Field, Int>()
    for (field in kind.fields) for (name in field.names) {
        val i = names.indices.firstOrNull { it !in used && (names[it] == name || bare(names[it]) == name) } ?: continue
        out[field] = i; used += i
        break
    }
    return out
}

fun guessKind(head: List<String>): ImportKind {
    val names = head.flatMap { h -> heading(h).let { listOf(it, bare(it)) } }.toSet()
    fun has(vararg f: Field) = f.any { x -> x.names.any { it in names } }
    return when {
        listOf("exercise", "exercise name", "exercise minutes", "reps", "reps per set", "sets", "activity", "activity type", "calories burned", "workout", "workout name").any { it in names } -> ImportKind.WORKOUT
        has(Field.KCAL) && has(Field.PROTEIN, Field.CARBS, Field.FAT, Field.MEAL, Field.FOOD) -> ImportKind.FOOD
        has(Field.WEIGHT, Field.BODY_FAT) && !has(Field.KCAL) -> ImportKind.WEIGHT
        has(Field.MINUTES) && !has(Field.MEAL) && "duration" in names -> ImportKind.WORKOUT
        else -> ImportKind.FOOD
    }
}

private fun kindNamed(s: String): ImportKind? = s.trim().lowercase().let { t ->
    if (t in setOf("food", "nutrition", "meal", "diary")) ImportKind.FOOD else if (t in setOf("exercise", "workout", "activity", "cardio", "strength")) ImportKind.WORKOUT
    else if (t in setOf("weight", "measurement", "body", "weigh-in", "weigh in")) ImportKind.WEIGHT else null }

/** A file can mix kinds of rows and say which is which in a Type column. Those are taken apart. */
private fun splitKinds(t: Table): List<Table> {
    val by = t.head.indexOfFirst { heading(it) in setOf("type", "record type", "entry type", "kind", "row type") }
    if (by < 0) return listOf(t)
    val groups = t.rows.groupBy { r -> kindNamed(r.getOrElse(by) { "" }) }
    if (groups.keys.filterNotNull().size < 2) return listOf(t)
    return groups.filterKeys { it != null }.map { (kind, rows) -> t.copy(name = "${t.name}, ${kind!!.label.lowercase()}", rows = rows, kind = kind) }
}

// ---- Values ----

/** "1,234.5", "12,5", "1 234 kcal" and "~150 g". Null when there's no number. */
fun readNumber(text: String): Double? {
    var s = Regex("-?\\d[\\d.,'\u00A0\u202F ]*").find(text.trim())?.value?.replace(Regex("['\u00A0\u202F ]"), "")?.trimEnd('.', ',') ?: return null
    val comma = s.lastIndexOf(','); val dot = s.lastIndexOf('.')
    s = if (comma >= 0 && dot >= 0) (if (comma > dot) s.replace(".", "").replace(',', '.') else s.replace(",", ""))
        // A single comma followed by exactly three digits separates thousands
        else if (comma >= 0) (if (s.count { it == ',' } > 1 || s.length - comma == 4) s.replace(",", "") else s.replace(',', '.'))
        else if (s.count { it == '.' } > 1) s.replace(".", "") else s
    return s.toDoubleOrNull()
}

/** "45", "45 min", "0:45", "1:05:30" and "1h 5m", in minutes. */
fun readMinutes(text: String): Double? {
    val t = text.trim().lowercase()
    Regex("^(\\d+):(\\d{2})(?::(\\d{2}))?$").find(t)?.let { m -> val (h, min, s) = m.destructured
        // "32:10" is minutes and seconds, because nobody trains for 32 hours
        return if (s.isEmpty() && h.toInt() >= 12) h.toInt() + min.toInt() / 60.0 else h.toInt() * 60 + min.toInt() + (s.toIntOrNull() ?: 0) / 60.0 }
    val h = Regex("(\\d+(?:[.,]\\d+)?)\\s*h").find(t)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
    val m = Regex("(\\d+)\\s*m").find(t)?.groupValues?.get(1)?.toDoubleOrNull()
    if (h != null) return h * 60 + (m ?: 0.0)
    if (Regex("\\d\\s*(s|sec|secs|seconds)$").containsMatchIn(t) && m == null) return readNumber(t)?.div(60)
    return readNumber(t)
}

private val slashed = Regex("^(\\d{1,2})[/.\\- ](\\d{1,2})[/.\\- ](\\d{4}|\\d{2})\\b")
private val written = listOf("MMMM d[,] yyyy", "d MMMM[,] yyyy", "MMM d[,] yyyy", "d MMM[,] yyyy", "d-MMM-yyyy", "d-MMM-yy").map { DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH) }

/** Whether the day comes first in dates like 05/06/2026, or null when nothing in the file tells. */
fun dayFirst(dates: List<String>): Boolean? {
    val parts = dates.mapNotNull { slashed.find(it.trim()) }.map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
    return if (parts.any { it.first > 12 }) true else if (parts.any { it.second > 12 }) false else null
}
fun hasSlashedDates(dates: List<String>) = dates.any { slashed.containsMatchIn(it.trim()) }

fun readDate(text: String, dayFirst: Boolean, zone: ZoneId): LocalDate? {
    val t = text.trim()
    if (t.isEmpty()) return null
    return runCatching {
        // A moment in another time zone falls on the date it was here. Midnight UTC is how some apps write a plain date.
        if (Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}.*(Z|[+-]\\d{2}:?\\d{2})$").matches(t)) OffsetDateTime.parse(t.replace(Regex("([+-]\\d{2})(\\d{2})$"), "$1:$2")).let {
            if (it.toLocalTime() == LocalTime.MIDNIGHT && it.offset.totalSeconds == 0) it.toLocalDate() else it.atZoneSameInstant(zone).toLocalDate() }
        else if (Regex("^\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}.*").matches(t)) t.split(Regex("[-/.T ]")).let { LocalDate.of(it[0].toInt(), it[1].toInt(), it[2].toInt()) }
        else if (Regex("^\\d{8}$").matches(t)) LocalDate.parse(t, DateTimeFormatter.BASIC_ISO_DATE)
        else if (Regex("^\\d{13}$").matches(t)) Instant.ofEpochMilli(t.toLong()).atZone(zone).toLocalDate()
        else if (Regex("^\\d{10}$").matches(t)) Instant.ofEpochSecond(t.toLong()).atZone(zone).toLocalDate()
        else slashed.find(t)?.let { m ->
            val (a, b, y) = m.groupValues.drop(1).map { it.toInt() }
            LocalDate.of(if (y < 100) 2000 + y else y, if (dayFirst) b else a, if (dayFirst) a else b)
        } ?: t.replace(Regex("^(mon|tues?|wed(nes)?|thu(rs)?|fri|sat(ur)?|sun)(day)?,?\\s+", RegexOption.IGNORE_CASE), "").let { s -> written.firstNotNullOfOrNull { f -> runCatching { LocalDate.parse(s, f) }.getOrNull() } }
    }.getOrNull()
}

/** The clock time in "2026-12-23 18:05", "6:05 PM" and the like. Null if there's none, or if it's midnight sharp, which usually means no time was kept. */
fun readTime(text: String, zone: ZoneId): LocalTime? = runCatching {
    val t = text.trim()
    if (Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}.*(Z|[+-]\\d{2}:\\d{2})$").matches(t)) return@runCatching OffsetDateTime.parse(t).atZoneSameInstant(zone).toLocalTime().takeIf { !t.contains("T00:00:00") }
    val (h, m, half) = Regex("(?:^|[T ])(\\d{1,2}):(\\d{2})(?::\\d{2}(?:\\.\\d+)?)?\\s*([AaPp])?").find(t)?.destructured ?: return@runCatching null
    val hour = h.toInt().let { if (half.isEmpty()) it else it % 12 + if (half.equals("p", ignoreCase = true)) 12 else 0 }
    LocalTime.of(hour, m.toInt()).takeIf { it != LocalTime.MIDNIGHT }
}.getOrNull()

fun mealNamed(text: String): Meal? = text.lowercase().let { t ->
    if ("breakfast" in t) Meal.Breakfast else if ("lunch" in t) Meal.Lunch else if ("dinner" in t || "supper" in t) Meal.Dinner else if ("snack" in t) Meal.Snacks else null }
