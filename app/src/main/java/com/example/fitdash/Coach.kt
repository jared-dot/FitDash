package com.example.fitdash

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/** Kept in its own file, which the backup rules exclude, so the key never leaves the phone in a backup. */
fun secrets(c: Context): SharedPreferences = c.getSharedPreferences("secrets", Context.MODE_PRIVATE)

data class Insight(val status: String, val text: String, val date: String, val live: Boolean)

fun loadInsight(p: SharedPreferences): Insight? {
    // Older insights were written from a prompt that mixed up "this week" and "the last 7 days"
    if (p.getInt("coach_version", 1) < 2) return null
    val text = p.getString("coach_text", null) ?: return null
    return Insight(p.getString("coach_status", null).orEmpty(), text,
        p.getString("coach_date", null).orEmpty(), p.getBoolean("coach_live", false))
}

fun saveInsight(p: SharedPreferences, i: Insight) = p.edit().putString("coach_text", i.text).putInt("coach_version", 2)
    .putString("coach_status", i.status).putString("coach_date", i.date).putBoolean("coach_live", i.live).apply()

/** The same training facts the prompt uses, shown next to the insight so it can be checked at a glance. */
fun trainingFacts(sets: List<SetEntry>, goal: Int, today: LocalDate): String {
    val last = workoutDays(sets).lastOrNull { it <= today } ?: return "No workouts logged yet."
    val ago = when (val n = daysBetween(last, today)) { 0 -> "today"; 1 -> "yesterday"; else -> "$n days ago" }
    return "Last workout $ago. ${workoutsThisWeek(sets, today)} of $goal this week."
}

/** The compact summary. This text, plus the rules below, is all that gets sent. */
fun weekSummary(d: Day, t: Targets, all: List<SetEntry>, today: LocalDate): String {
    val sets = all.filter { it.done && it.reps > 0 && it.date <= today.toString() }
    val monday = startOfWeek(today)
    val from = today.minusDays(6)
    val days = workoutDays(sets)
    val last = days.lastOrNull()
    val week = sets.filter { it.date >= from.toString() }
    val won = trophies(sets)
    fun name(raw: String) = plainName(raw).ifEmpty { raw }
    // One line per exercise: its heaviest record in the last 7 days
    val prs = week.filter { it.id in won }.groupBy { it.exercise }.values.map { l -> l.maxByOrNull { it.weight }!! }
    val monthAgo = today.minusDays(27).toString()
    val twoMonthsAgo = today.minusDays(55).toString()
    val trends = sets.filter { it.date >= monthAgo && it.weight > 0 }.groupBy { it.exercise }
        .entries.sortedByDescending { e -> e.value.map { it.date }.distinct().size }.take(5).mapNotNull { (exercise, recent) ->
            val before = sets.filter { it.exercise == exercise && it.date >= twoMonthsAgo && it.date < monthAgo }
                .maxOfOrNull { it.e1rm } ?: return@mapNotNull null
            "%s %.1f -> %.1f lbs".format(name(exercise), before, recent.maxOf { it.e1rm })
        }
    return buildString {
        appendLine("today: $today (${today.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }})")
        appendLine("startOfWeek: $monday (Monday)")
        appendLine("workoutsThisWeek (startOfWeek..today): ${workoutsThisWeek(sets, today)} of a goal of ${t.gym}")
        appendLine("workoutDatesThisWeek: " + days.filter { it >= monday }.joinToString().ifEmpty { "none" })
        appendLine("lastWorkoutDate: ${last ?: "never"}")
        appendLine("daysSinceLastWorkout: ${last?.let { daysBetween(it, today) } ?: "n/a"}")
        appendLine("workoutDatesLast14Days: " + days.filter { it > today.minusDays(14) }.joinToString().ifEmpty { "none" })
        appendLine("last7Days: $from..$today")
        appendLine("exercisesInLast7Days: " + week.map { name(it.exercise) }.distinct().joinToString().ifEmpty { "none" })
        appendLine("newPRsInLast7Days: " + prs.joinToString { "${name(it.exercise)} ${fmt(it.weight)} lbs x ${it.reps} on ${it.date}" }.ifEmpty { "none" })
        appendLine("bestEstimated1RM, previous 4 weeks -> latest 4 weeks: " + trends.joinToString("; ").ifEmpty { "not enough history" })
        appendLine("averageStepsLast7FullDays: ${d.avgSteps ?: "no data"} (goal ${t.steps})")
        appendLine("averageSleepLast7Nights: ${d.avgSleep?.let { hm(it) } ?: "no data"} (goal ${hm(t.sleepMin)})")
        if (d.nights.isNotEmpty()) sleepBalance(d, t.sleepMin).let {
            appendLine("sleep${if (it < 0) "Debt" else "Surplus"}Last7Nights: ${hm(it)} over ${d.nights.size} nights")
        }
        appendLine("lastNight: ${if (d.sleepMin > 0) hm(d.sleepMin) else "no data"}")
        appendLine("averageCaloriesLast7FullDays: ${d.avgKcal ?: "no data"} (goal ${t.kcal})")
        append("averageProteinLast7FullDays: ${d.avgProtein?.let { "$it g" } ?: "no data"} (goal ${t.protein} g)")
    }
}

/** The last few workouts, set by set, newest first. */
fun recentWorkouts(all: List<SetEntry>, today: LocalDate, count: Int = 6): String {
    val sets = all.filter { it.done && it.reps > 0 && it.date <= today.toString() }
    return sets.groupBy { it.date }.toList().sortedByDescending { it.first }.take(count).joinToString("\n") { (date, day) ->
        "$date: " + sessions(day).joinToString("; ") { s ->
            plainName(s.name).ifEmpty { s.name } + " " + s.sets.joinToString(", ") { "${fmt(it.weight)}x${it.reps}" + if (it.notes.isBlank()) "" else " (${it.notes})" }
        }
    }.ifEmpty { "none" }
}

/** A complete question for any AI chat. Copied to the clipboard, never sent by the app. */
fun chatPrompt(question: String, d: Day, t: Targets, sets: List<SetEntry>, body: BodyStats?, today: LocalDate, live: Boolean): String = buildString {
    appendLine("You're my strength, recovery and nutrition coach. Answer my question using the data from my fitness tracker below.")
    appendLine()
    appendLine("MY QUESTION")
    appendLine(question.ifBlank { "[type your question here]" })
    appendLine()
    appendLine("HOW TO READ THE DATA")
    appendLine("- \"This week\" means startOfWeek..today. Earlier workouts were last week or before.")
    appendLine("- \"no data\" means not recorded, not zero. Weights are in lbs, and sets are weight x reps.")
    appendLine("- Use only these numbers. If you need something that isn't here, ask me.")
    if (!live) appendLine("- Steps, sleep and nutrition are sample data, so don't draw conclusions from them.")
    appendLine()
    appendLine("SUMMARY")
    appendLine(weekSummary(d, t, sets, today))
    appendLine("todaySoFar: ${d.steps} steps, ${d.kcal} kcal, ${d.protein} g protein, ${d.carbs} g carbs, ${d.fat} g fat")
    if (body?.weight != null) {
        appendLine()
        appendLine("WEIGHT AND BODY FAT")
        appendLine("weight: %.1f lbs on ${body.weight.date}".format(body.weight.value) + (t.goalWeight?.let { ", goal ${fmt(it)} lbs" } ?: ""))
        body.change?.let { appendLine("changeOver4Weeks: ${signed(it, "lbs")}") }
        body.fat?.let {
            appendLine("bodyFat: %.1f%% on ${it.date}".format(it.value) + (t.goalFat?.let { g -> ", goal ${fmt(g)}%" } ?: "") +
                if (body.rawFat?.source != DEXA && t.fatMultiplier != 1.0) " (smart scale reading x ${fmt(t.fatMultiplier)}, my own calibration)" else "")
        }
    }
    appendLine()
    appendLine("RECENT WORKOUTS")
    append(recentWorkouts(sets, today))
}

object Coach {
    // All three had a free tier or free default when this was written. Later ones are tried if one is busy or retired.
    private val models = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-flash-latest")

    private const val RULES = """You are the coach inside a personal fitness app styled like an open-world crime game.
Read the summary and reply with JSON only: {"status": "...", "insight": "..."}
status: exactly one of Healthy, Recovering, Fatigued. Judge it mainly on sleep, then training load and food.
insight: 2 or 3 short sentences in the voice of a dry, street-smart friend from that kind of game. No profanity, no quotes or characters from real games.
Cover the most useful of: recovery, a lift that has plateaued, or what to focus on today.

Facts about training:
- "This week" means startOfWeek..today and nothing else. If workoutsThisWeek is 0, never say or imply there was a workout this week.
- For anything before startOfWeek, say "last week" or how many days ago it was, using daysSinceLastWorkout.
- Only mention workouts on the dates listed. Use only numbers from the summary.
- "no data" means not recorded, not zero.
Never suggest eating below the calorie goal, and give no medical advice."""

    /** Returns the status label and the insight. Throws IOException with a message that can be shown. */
    suspend fun analyze(key: String, summary: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val part = JSONObject().put("text", "$RULES\n\nSummary:\n$summary")
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user")
            .put("parts", JSONArray().put(part)))).toString()
        var problem = "Gemini didn't answer. Try again in a minute."
        for (model in models) {
            val (code, text) = post(model, key, body)
            when (code) {
                200 -> return@withContext parse(text)
                400, 401, 403 -> throw IOException(
                    if (code == 400 && "API key" !in text) "Gemini rejected the request."
                    else "Gemini didn't accept that API key. Check it in Settings.")
                429 -> problem = "Free-tier limit reached. Try again later."
                else -> problem = "Gemini is unavailable (error $code). Try again later."
            }
        }
        throw IOException(problem)
    }

    private fun post(model: String, key: String, body: String): Pair<Int, String> {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val c = url.openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val stream = if (code == 200) c.inputStream else c.errorStream
            return code to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } catch (e: IOException) {
            throw IOException("Couldn't reach Gemini. Check your connection.")
        } finally {
            c.disconnect()
        }
    }

    private fun parse(response: String): Pair<String, String> = try {
        val parts = JSONObject(response).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val text = (0 until parts.length()).map { parts.getJSONObject(it) }
            .filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }
        val json = JSONObject(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1))
        val status = listOf("Healthy", "Recovering", "Fatigued")
            .first { it.equals(json.getString("status").trim(), ignoreCase = true) }
        status to json.getString("insight").trim()
    } catch (e: Exception) {
        throw IOException("Gemini sent an answer the app couldn't read. Try again.")
    }
}

/**
 * Runs an analysis outside any screen, so it carries on in Settings, in the log or in another app.
 * If Android cuts the request off in the background, or closes the app, it is sent again on return.
 */
object CoachJob {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var insight by mutableStateOf<Insight?>(null)
        private set
    private var visible = false
    private var interrupted = false

    fun start(c: Context, summary: String, live: Boolean) {
        if (busy) return
        prefs(c).edit().putString("coach_waiting", summary).putBoolean("coach_waiting_live", live)
            .putLong("coach_waiting_at", System.currentTimeMillis()).apply()
        run(c.applicationContext, summary, live)
    }

    fun onOpen(c: Context) {
        visible = true
        val p = prefs(c)
        insight = loadInsight(p)
        val waiting = p.getString("coach_waiting", null) ?: return
        if (System.currentTimeMillis() - p.getLong("coach_waiting_at", 0L) > 30 * 60_000L) forget(p)
        else if (!busy) run(c.applicationContext, waiting, p.getBoolean("coach_waiting_live", false))
    }

    fun onLeave() { visible = false; interrupted = true }

    private fun forget(p: SharedPreferences) = p.edit().remove("coach_waiting").remove("coach_waiting_live").remove("coach_waiting_at").apply()

    private fun run(c: Context, summary: String, live: Boolean) {
        val p = prefs(c)
        busy = true
        error = null
        scope.launch {
            while (true) {
                interrupted = !visible
                try {
                    val (status, text) = Coach.analyze(secrets(c).getString("gemini", null).orEmpty(), summary)
                    val fresh = Insight(status, text, LocalDate.now().toString(), live)
                    saveInsight(p, fresh)
                    insight = fresh
                    forget(p)
                    break
                } catch (e: IOException) {
                    if (!interrupted) { error = e.message; forget(p); break }
                    // Still away: onOpen picks it up. Already back: send it again.
                    if (!visible) break
                }
            }
            busy = false
        }
    }
}
