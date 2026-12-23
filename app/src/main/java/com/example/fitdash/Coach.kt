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

/** Today looks only at what's left to do today. Week zooms out to the last seven days. */
enum class Mode(val key: String) { Today("coach_today"), Week("coach") }

data class Insight(val status: String, val text: String, val date: String, val live: Boolean, val at: Long = 0) {
    /** One bullet per line. "+" marks what's on track, "!" something to do, and "=" the calorie call. Older insights are plain sentences. */
    val good get() = text.lines().filter { it.startsWith("+") }.map { it.drop(1).trim() }
    val fixes get() = text.lines().filter { it.startsWith("!") }.map { it.drop(1).trim() }
    val plain get() = text.takeIf { good.isEmpty() && fixes.isEmpty() }
    val call get() = text.lines().firstOrNull { it.startsWith("= ") }?.drop(2)?.split(" | ")?.let { CalorieCall(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }, it.getOrElse(3) { "" }) }
}

fun bullets(good: List<String>, fixes: List<String>): String =
    (good.map { "+ $it" } + fixes.map { "! $it" }).joinToString("\n") { it.replace("\n", " ") }

/** Adds the app's call to an answer. Gemini's reason is used when there is one, and the call and the numbers never change. */
fun withCall(text: String, call: CalorieCall?, why: String): String =
    if (call == null) text else listOf(call.call, call.delta, why.ifBlank { call.why }, call.note).joinToString(" | ", "= ") { it.replace("\n", " ").replace("|", ",") } + "\n" + text

/** Each mode keeps its own last answer, so switching between them never needs another request. */
fun loadInsight(p: SharedPreferences, mode: Mode): Insight? {
    // Older insights were written from a prompt that mixed up "this week" and "the last 7 days"
    // A backup restored by version 0.3 could leave this number in the wrong type
    if (mode == Mode.Week && runCatching { p.getInt("coach_version", 1) }.getOrDefault(1) < 2) return null
    val k = mode.key
    val text = p.getString("${k}_text", null) ?: return null
    return Insight(p.getString("${k}_status", null).orEmpty(), text, p.getString("${k}_date", null).orEmpty(), p.getBoolean("${k}_live", false), p.getLong("${k}_at", 0L))
}

fun saveInsight(p: SharedPreferences, mode: Mode, i: Insight) = mode.key.let { k ->
    p.edit().putString("${k}_text", i.text).putInt("coach_version", 2).putString("${k}_status", i.status).putString("${k}_date", i.date)
        .putBoolean("${k}_live", i.live).putLong("${k}_at", i.at).apply()
}

/** What's left of today's goals, shown under the Today insight. */
fun todayFacts(d: Day, t: Targets): String {
    val left = listOfNotNull((t.kcal - d.kcal).takeIf { it > 0 }?.let { "%,d kcal".format(it) }, (t.protein - d.protein).takeIf { it > 0 }?.let { "$it g protein" },
        (t.steps - d.steps).takeIf { it > 0 }?.let { "%,d steps".format(it) })
    return if (left.isEmpty()) "Calories, protein and steps are all done for today." else "Left today: ${left.joinToString(", ")}."
}

/** The same training facts the prompt uses, shown next to the insight so it can be checked at a glance. */
fun trainingFacts(sets: List<SetEntry>, goal: Int, today: LocalDate): String {
    val last = workoutDays(sets).lastOrNull { it <= today } ?: return "No workouts logged yet."
    val ago = when (val n = daysBetween(last, today)) { 0 -> "today"; 1 -> "yesterday"; else -> "$n days ago" }
    return "Last workout $ago. ${workoutsThisWeek(sets, today)} of $goal this week."
}

private fun setsLine(day: List<SetEntry>) = sessions(day).joinToString("; ") { s ->
    plainName(s.name).ifEmpty { s.name } + " " + s.sets.joinToString(", ") { "${fmt(it.weight)}x${it.reps}" }
}

/** Only today against today's goals, plus tonight's bedtime. Nothing about earlier days goes in, so nothing about them comes back. */
fun todaySummary(d: Day, t: Targets, all: List<SetEntry>, today: LocalDate, now: Int, body: BodyStats?, me: Me, log: CoachLog? = null): String = buildString {
    val sets = all.filter { it.date == today.toString() }
    val done = sets.filter { it.done && it.reps > 0 }
    val planned = sets.filter { !it.done }
    fun left(value: Int, goal: Int, unit: String) = "$value$unit of $goal$unit " + if (value <= goal) "(${goal - value}$unit left)" else "(${value - goal}$unit over)"
    appendLine("today: $today (${today.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }})")
    appendLine("timeNow: ${clock(now)}")
    appendLine()
    appendLine(aboutMe(me, t, body, today))
    appendLine()
    appendLine("NUTRITION TODAY")
    if (d.kcal == 0) appendLine("nothing logged yet today")
    appendLine("calories: ${left(d.kcal, t.kcal, "")}")
    appendLine("protein: ${left(d.protein, t.protein, " g")}")
    appendLine("carbs: ${left(d.carbs, t.carbs, " g")}")
    appendLine("fat: ${left(d.fat, t.fat, " g")}")
    appendLine()
    appendLine("STEPS TODAY")
    appendLine("steps: ${left(d.steps, t.steps, "")}" + if (d.steps < t.steps) ", about ${duration(((t.steps - d.steps) / 100).coerceAtLeast(1))} of walking" else "")
    appendLine()
    appendLine("SLEEP")
    appendLine("lastNight: ${if (d.sleepMin > 0) hm(d.sleepMin) else "no data"} (goal ${hm(t.sleepMin)})")
    appendLine("tonightTargetBedtime: " + (t.bedTarget?.let { bed -> clock(bed) + ((bed - now + 1440) % 1440).let { if (it > 16 * 60) ", already past" else ", in ${duration(it)}" } } ?: "not set"))
    appendLine()
    appendLine("STRENGTH TODAY")
    val next = nextWorkout(all, t.gym, today)
    appendLine("day: " + when {
        done.isNotEmpty() && planned.isNotEmpty() -> "workout under way, ${planned.size} planned sets left"
        done.isNotEmpty() -> "workout done"
        planned.isNotEmpty() || next == today -> "workout day, nothing logged yet"
        else -> "rest day, next workout ${if (next == today.plusDays(1)) "tomorrow" else next.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }}"
    })
    append("loggedToday: ${setsLine(done).ifEmpty { "nothing" }}")
    if (planned.isNotEmpty()) append("\nplannedToday: ${planned.map { plainName(it.exercise) }.distinct().joinToString()}")
    if (log != null) { append("\n\n" + foodLogText(log, d, t)); append("\n\n" + movementText(d, t, all, today, now, log)) }
    append("\n\n" + pendingCall(d, t, body, me))
}

/** The week behind the Week insight and the copied prompt. This text, plus the rules below, is all that gets sent. */
fun weekSummary(d: Day, t: Targets, all: List<SetEntry>, today: LocalDate, body: BodyStats? = null, now: Int? = null,
    me: Me? = null, level: Strength? = null, log: CoachLog? = null): String {
    val sets = all.filter { it.done && it.reps > 0 && it.date <= today.toString() }
    val monday = startOfWeek(today)
    val from = today.minusDays(6)
    val days = workoutDays(sets)
    val last = days.lastOrNull()
    val week = sets.filter { it.date >= from.toString() }
    val won = trophies(sets)
    fun name(raw: String, role: SessionRole = SessionRole.PRIMARY) = plainName(raw) + if (role == SessionRole.SECONDARY) " (secondary)" else ""
    // One line per exercise: its heaviest record in the last 7 days
    val prs = week.filter { it.id in won }.groupBy { it.exercise to it.sessionRole }.values.map { l -> l.maxByOrNull { it.weight }!! }
    val monthAgo = today.minusDays(27).toString()
    val twoMonthsAgo = today.minusDays(55).toString()
    val trends = sets.filter { it.date >= monthAgo && it.weight > 0 }.groupBy { it.exercise to it.sessionRole }
        .entries.sortedByDescending { e -> e.value.map { it.date }.distinct().size }.take(6).mapNotNull { (lift, recent) ->
            val (exercise, role) = lift
            val before = sets.filter { it.exercise == exercise && it.sessionRole == role && it.date >= twoMonthsAgo && it.date < monthAgo }
                .maxOfOrNull { it.e1rm } ?: return@mapNotNull null
            val best = recent.maxOf { it.e1rm }
            val change = (best - before) / before.coerceAtLeast(1.0)
            val tag = if (change < -0.02) "down" else if (change < 0.01) "plateau" else "up"
            "%s %.1f -> %.1f lbs (%s)".format(name(exercise, role), before, best, tag)
        }
    fun gap(label: String, average: Int?, goal: Int, today: Int) = "$label: " + (average?.let {
        "average $it g of $goal g goal (${if (it >= goal) "${it - goal} g over" else "${goal - it} g short"})" } ?: "no data") + ", today so far $today g"
    val flags = now?.let { listOfNotNull(strengthFlag(all, t.gym, today), stepsFlag(d, t, it)?.takeUnless { f -> f.calm }, sleepFlag(d, t), nutritionFlag(d, t, it), body?.let { b -> weightFlag(b, t.goalWeight) }) }

    return buildString {
        appendLine("today: $today (${today.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }})")
        if (now != null) appendLine("timeNow: ${clock(now)}")
        appendLine("startOfWeek: $monday (Monday)")
        appendLine("last7Days: $from..$today")
        if (flags != null) appendLine("alertsShownInApp: " + flags.joinToString { it.label }.ifEmpty { "none" })
        appendLine()
        if (me != null) { appendLine(aboutMe(me, t, body, today)); appendLine() }
        appendLine("STRENGTH")
        appendLine("workoutsThisWeek (startOfWeek..today): ${workoutsThisWeek(sets, today)} of a goal of ${t.gym}")
        appendLine("workoutDatesThisWeek: " + days.filter { it >= monday }.joinToString().ifEmpty { "none" })
        appendLine("lastWorkoutDate: ${last ?: "never"}")
        appendLine("daysSinceLastWorkout: ${last?.let { daysBetween(it, today) } ?: "n/a"}")
        appendLine("workoutDatesLast14Days: " + days.filter { it > today.minusDays(14) }.joinToString().ifEmpty { "none" })
        appendLine("exercisesInLast7Days: " + week.map { name(it.exercise) }.distinct().joinToString().ifEmpty { "none" })
        appendLine("newPRsInLast7Days: " + prs.joinToString { "${name(it.exercise, it.sessionRole)} ${fmt(it.weight)} lbs x ${it.reps} on ${it.date}" }.ifEmpty { "none" })
        appendLine("bestEstimated1RM, previous 4 weeks -> latest 4 weeks: " + trends.joinToString("; ").ifEmpty { "not enough history" })
        if (level != null) {
            appendLine("strengthTier (computed by the app, final): " + if (!level.ranked) "none yet, no core lifts logged" else
                "${level.rank}, %.1f on a 0 to $topTier scale from Untrained to Elite, ${level.basis.lowercase()} at %.1f lbs bodyweight".format(level.progress, level.bodyweight))
            level.lifts.forEach { l ->
                appendLine("- ${l.core.label}: ${tiers[l.level]}, e1RM %.1f lbs from ${plainName(l.set.exercise)} ${fmt(l.set.weight)}x${l.set.reps}${if (l.variant.estimate) " (estimated tier)" else ""}".format(l.raw) +
                    (if (l.set.rough) " (rough at 10+ reps, about ±9%)" else "") + (l.next?.let { ", %.1f lbs of e1RM short of ${tiers[l.level + 1]}".format(it) } ?: ""))
            }
            appendLine("coreLiftsNotLogged: " + Core.entries.filter { c -> level.lifts.none { it.core == c } && c !in level.secondary }.joinToString { it.label }.ifEmpty { "none" })
            appendLine("bestSecondarySets (done tired, not rated): " + level.secondary.entries.joinToString { (c, s) -> "${c.label} ${fmt(s.weight)}x${s.reps}" }.ifEmpty { "none" })
            appendLine("exercisesNotMatchedToALift: " + level.unmapped.take(12).joinToString().ifEmpty { "none" })
        }
        appendLine()
        appendLine("STEPS")
        appendLine("averageStepsLast7FullDays: ${d.avgSteps ?: "no data"} (goal ${t.steps})")
        appendLine("todaySoFar: ${d.steps}, currentStreak: ${d.stepStreak} days")
        if (d.activities.isNotEmpty()) appendLine("recentActivities: " + d.activities.take(6).joinToString { "${it.name} ${it.minutes} min on ${it.start.toLocalDate()}" })
        appendLine()
        appendLine("SLEEP AND RECOVERY")
        appendLine("averageSleepLast7Nights: ${d.avgSleep?.let { hm(it) } ?: "no data"} (goal ${hm(t.sleepMin)})")
        if (d.nights.isNotEmpty()) sleepBalance(d, t.sleepMin).let {
            appendLine("sleep${if (it < 0) "Debt" else "Surplus"}Last7Nights: ${hm(it)} over ${d.nights.size} nights")
        }
        appendLine("lastNight: ${if (d.sleepMin > 0) hm(d.sleepMin) else "no data"}")
        d.bed?.let { bed ->
            appendLine("averageBedtime: ${clock(bed)}" + (bedtimeSpread(d.beds)?.let { ", varies by about $it min either side" } ?: ""))
        }
        t.bedTarget?.let { target ->
            appendLine("targetBedtime: ${clock(target)}" + (bedtimeGap(d.bed, target)?.let { if (it > 10) ", average is ${duration(it)} later" else if (it < -10) ", average is ${duration(-it)} earlier" else ", on target" } ?: ""))
        }
        appendLine()
        appendLine("NUTRITION")
        appendLine("averageCaloriesLast7FullDays: ${d.avgKcal ?: "no data"} (goal ${t.kcal})")
        val logged = d.kcalDays.dropLast(1).takeLast(7).filter { it > 0 }
        if (logged.isNotEmpty()) appendLine("calorieAdherence: ${logged.count { it in (t.kcal * 0.9).toInt()..(t.kcal * 1.1).toInt() }} of ${logged.size} logged days within 10% of goal, " +
            "${logged.count { it > t.kcal * 1.1 }} over, ${logged.count { it < t.kcal * 0.9 }} under")
        appendLine("caloriesTodaySoFar: ${d.kcal}")
        appendLine(gap("protein", d.avgProtein, t.protein, d.protein))
        appendLine(gap("carbs", d.avgCarbs, t.carbs, d.carbs))
        append(gap("fat", d.avgFat, t.fat, d.fat))
        if (log != null) { append("\n\n" + weekByDayText(d, t, body, today)); append("\n\n" + foodLogText(log, d, t)); append("\n\n" + movementText(d, t, sets, today, now, log)) }
        if (me != null) append("\n\n" + callSummary(d, t, body, me))
    }
}

/** The last few workouts, set by set, newest first. */
fun recentWorkouts(all: List<SetEntry>, today: LocalDate, count: Int = 6, minutes: Map<String, Int> = emptyMap()): String {
    val sets = all.filter { it.done && it.reps > 0 && it.date <= today.toString() }
    return sets.groupBy { it.date }.toList().sortedByDescending { it.first }.take(count).joinToString("\n") { (date, day) ->
        "$date" + (minutes[date]?.let { " (${duration(it)})" } ?: "") + ": " + sessions(day).joinToString("; ") { s ->
            plainName(s.name) + (if (s.role == SessionRole.SECONDARY) " (secondary) " else " ") + s.sets.joinToString(", ") { "${fmt(it.weight)}x${it.reps}" + if (it.notes.isBlank()) "" else " (${it.notes})" }
        }
    }.ifEmpty { "none" }
}

/** A complete question for any AI chat. Copied to the clipboard, never sent by the app. */
fun chatPrompt(question: String, d: Day, t: Targets, sets: List<SetEntry>, body: BodyStats?, today: LocalDate, live: Boolean, now: Int? = null,
    me: Me? = null, level: Strength? = null, log: CoachLog = CoachLog()): String = buildString {
    appendLine("You're my strength, recovery and nutrition coach. Answer my question using the data from my fitness tracker below.")
    appendLine()
    appendLine("MY QUESTION")
    appendLine(question.ifBlank { "[type your question here]" })
    appendLine()
    appendLine("WHAT I WANT BACK")
    appendLine("- Answer my question first. Then give me 2 or 3 things to do today, each tied to something I actually logged, with its number.")
    appendLine("- If I have calories left, say what to eat next: real foods with amounts in grams and roughly what they add, so I reach my protein without going over on calories, carbs or fat.")
    appendLine("- If I'm over a goal, tell me how to round off the day. Don't tell me to skip meals or make up for it.")
    appendLine("- Keep it short and specific. Skip general advice that would fit anyone.")
    appendLine()
    appendLine("HOW TO READ THE DATA")
    appendLine("- \"This week\" means startOfWeek..today. Earlier workouts were last week or before.")
    appendLine("- \"no data\" means not recorded, not zero. Weights are in lbs, and sets are weight x reps.")
    if (me != null) appendLine("- DEXA scans are the ground truth for body composition. Scale body fat is only an estimate.")
    appendLine("- Use only these numbers. If you need something that isn't here, ask me.")
    if (!live) appendLine("- ${if (log.foods.isEmpty()) "Steps, sleep and nutrition" else "Steps, sleep and earlier days' nutrition"} are sample data, so don't draw conclusions from them.")
    appendLine()
    appendLine(foodLogText(log, d, t))
    appendLine()
    appendLine(weekByDayText(d, t, body, today))
    appendLine()
    appendLine(movementText(d, t, sets, today, now, log))
    appendLine()
    appendLine("BACKGROUND AND AVERAGES")
    appendLine(weekSummary(d, t, sets, today, body, now, me, level))
    appendLine()
    appendLine("RECENT WORKOUTS")
    append(recentWorkouts(sets, today, minutes = log.minutes))
}

object Coach {
    // All three had a free tier or free default when this was written. Later ones are tried if one is busy or retired.
    private val models = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-flash-latest")

    private const val VOICE = """You are the coach inside a personal fitness app styled like an open-world crime game.
Reply with JSON only: {"status": "...", "on_track": ["..."], "fixes": ["..."]}
status: exactly one of Healthy, Recovering, Fatigued, judged mainly on sleep, then training load and food.

Style: short and punchy, under 25 words a bullet, in the voice of a dry, street-smart friend from that kind of game. No profanity, no emoji, no quotes or characters from real games.

Body data: DEXA values are ground truth. Scale body fat is an estimate even when calibrated, so use it only for direction and never let it overrule the scan. Fit advice to my phase (cut, recomp or lean bulk), sex and lifting experience.
Use only numbers from the summary. "no data", "not given" and "not set" mean not recorded, not zero, and aren't problems.
Never suggest skipping meals, crash dieting, making up for food eaten or eating below the daily calorie target, and give no medical advice."""

    private const val TODAY = """
This is the TODAY check-in. Talk only about today and tonight, and what can still be done before bed.
on_track: 1 bullet on something already going well today, with its number.
fixes: 1 or 2 small wins I can start right now, each with the exact amount left and one concrete way to get it, such as a specific food for the protein left, a walk of a given length, the next exercise, or when to start winding down for the target bedtime.
The food log lists what I ate, item by item. Use it: build on what's there, and suggest food that fits what's left of calories, protein, carbs and fat together. If I'm over on something, just steer the rest of the day.
Be encouraging. Never mention missed workouts, earlier days, weekly averages, sleep debt or broken streaks, and never make me feel behind.
Never suggest changing the daily calorie target, and never react to a single day's weigh-in. Only if pendingCalorieAdjustment isn't "none", you may add half a sentence that the weekly trend points to a change worth checking in Week. Keep the focus on the calories and protein left today.
Check timeNow: suggest only what fits in the time left. On a rest day, don't push a workout. If calories are over the goal, don't tell me to make up for it.
If nothing is logged yet, treat it as a fresh start, not a failure."""

    private const val WEEK = """
This is the WEEK check-in. Look at strength, steps, sleep, nutrition and body together, find the trends, and set up the week ahead.
on_track: 1 or 2 bullets on what's going well, with the number that shows it. Use an empty list if nothing is.
fixes: 1 or 2 practical adjustments for the coming week, the biggest lever first. Each names the gap with its number, then one concrete change.
When food is the gap, use the last 7 days and today's food log to name the actual foods or days behind it.
Where two problems feed each other, such as short sleep and a stalled lift, say so in one bullet instead of two.
- "This week" means startOfWeek..today and nothing else. If workoutsThisWeek is 0, never say or imply there was a workout this week.
- For anything before startOfWeek, say "last week" or how many days ago it was, using daysSinceLastWorkout. Only mention workouts on the dates listed.
- Today isn't over at timeNow, so judge steps, calories and macros on the averages.
- calorieCall is worked out by the app from the two-week trend. Add "calorie_call" to the JSON: one sentence under 30 words saying why, in plain cause and effect, such as muscle-loss risk, a two-week plateau or being on track. Put protein first, and if loggingCompleteness is LOW, say to log every day before cutting further. Don't restate or change the call or its numbers, and don't suggest any other calorie change in the bullets.
- strengthTier and the tier of each lift are computed by the app. Quote them as they are. Never work out, change or dispute a level.
- Exercises marked (secondary) are done tired, later in the session. Judge them by volume and their own records, and never call one a drop in strength against the primary lift.
- If exercisesNotMatchedToALift isn't "none", you may use one bullet to say which core lift one of them belongs to, to be set under Exercise Mapping."""

    /** Returns the status label and the insight. Throws IOException with a message that can be shown. */
    suspend fun analyze(key: String, mode: Mode, summary: String): Pair<String, String> =
        parse(ask(key, "$VOICE\n${if (mode == Mode.Today) TODAY else WEEK}\n\nSummary:\n$summary"), if (mode == Mode.Week) callFrom(summary) else null)

    /** Sorts exercise names the rules don't know. Only the names are sent. */
    suspend fun classify(key: String, names: List<String>, known: List<String>): List<NameAnswer> {
        val options = Core.entries.joinToString("\n") { c -> "${c.name}: " + c.variants.joinToString { "${it.id} (${it.label})" } }
        return readNames(ask(key, """Clean up these exercise names from a gym log and sort them by the main lift they train the same way.
Reply with JSON only: {"results": [{"n": 1, "name": "Flat Barbell Bench Press", "lift": "BENCH", "variant": "barbell", "movement": "HORIZONTAL_PUSH", "role": "NONE"}]}
name: the usual full English name, without role words, colors or notes. If it's the same exercise as one in this list, copy that name exactly: ${known.joinToString("; ")}
Use one of these lifts and one of the variants listed for it:
$options
Use lift $OTHER with an empty variant for anything else, such as isolation, bodyweight, core or cardio exercises. Leave out names you don't recognize.
movement: one of ${Movement.entries.joinToString()}, or empty with $OTHER.
role: SECONDARY if the name itself says back-off, light, volume or accessory, PRIMARY if it says main or top set, otherwise NONE.

""" + names.mapIndexed { i, n -> "${i + 1}. $n" }.joinToString("\n")), names)
    }

    /** Sends one prompt and returns the text of the answer. */
    private suspend fun ask(key: String, prompt: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt))))).toString()
        var problem = "Gemini didn't answer. Try again in a minute."
        for (model in models) {
            val (code, text) = post(model, key, body)
            when (code) {
                200 -> return@withContext answer(text)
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

    private fun answer(response: String): String = try {
        val parts = JSONObject(response).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        (0 until parts.length()).map { parts.getJSONObject(it) }
            .filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }
    } catch (e: Exception) {
        throw IOException("Gemini sent an answer the app couldn't read. Try again.")
    }

    private fun parse(text: String, call: CalorieCall?): Pair<String, String> = try {
        val json = JSONObject(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1))
        val status = listOf("Healthy", "Recovering", "Fatigued")
            .first { it.equals(json.getString("status").trim(), ignoreCase = true) }
        fun list(name: String): List<String> = json.optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getString(it).trim() } }.orEmpty().filter { it.isNotEmpty() }.take(3)
        val advice = bullets(list("on_track"), list("fixes")).ifEmpty { json.getString("insight").trim() }
        status to withCall(advice, call, json.optString("calorie_call").trim())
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
    /** The mode being analyzed, or null. */
    var running by mutableStateOf<Mode?>(null)
        private set
    var error by mutableStateOf<Pair<Mode, String>?>(null)
        private set
    var insights by mutableStateOf<Map<Mode, Insight>>(emptyMap())
        private set
    private var visible = false
    private var interrupted = false

    fun start(c: Context, mode: Mode, summary: String, live: Boolean) {
        if (running != null) return
        prefs(c).edit().putString("coach_waiting", summary).putString("coach_waiting_mode", mode.name).putBoolean("coach_waiting_live", live)
            .putLong("coach_waiting_at", System.currentTimeMillis()).apply()
        run(c.applicationContext, mode, summary, live)
    }

    fun onOpen(c: Context) {
        visible = true
        val p = prefs(c)
        insights = Mode.entries.mapNotNull { m -> loadInsight(p, m)?.let { m to it } }.toMap()
        val waiting = p.getString("coach_waiting", null) ?: return
        val mode = if (p.getString("coach_waiting_mode", null) == Mode.Today.name) Mode.Today else Mode.Week
        if (System.currentTimeMillis() - p.getLong("coach_waiting_at", 0L) > 30 * 60_000L) forget(p)
        else if (running == null) run(c.applicationContext, mode, waiting, p.getBoolean("coach_waiting_live", false))
    }

    fun onLeave() { visible = false; interrupted = true }

    private fun forget(p: SharedPreferences) = p.edit().remove("coach_waiting").remove("coach_waiting_mode").remove("coach_waiting_live").remove("coach_waiting_at").apply()

    private fun run(c: Context, mode: Mode, summary: String, live: Boolean) {
        val p = prefs(c)
        running = mode
        error = null
        scope.launch {
            while (true) {
                interrupted = !visible
                try {
                    val (status, text) = Coach.analyze(apiKey(c, "gemini"), mode, summary)
                    val fresh = Insight(status, text, LocalDate.now().toString(), live, System.currentTimeMillis())
                    saveInsight(p, mode, fresh)
                    insights = insights + (mode to fresh)
                    forget(p)
                    break
                } catch (e: IOException) {
                    if (!interrupted) { error = mode to e.message.orEmpty(); forget(p); break }
                    // Still away: onOpen picks it up. Already back: send it again.
                    if (!visible) break
                }
            }
            running = null
        }
    }
}
