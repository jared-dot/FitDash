package com.example.fitdash

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONArray

/*
 * What an AI may suggest changing in your goals and settings. It never changes anything itself. A suggestion is a line with the old and the new number and a box of its
 * own, and only what you tick and confirm is saved, with a way back. Anything outside sensible limits is dropped before you see it.
 */

/** `asked` is the word the AI uses for it. `most` is how far one suggestion may go from what you have now. */
enum class CoachGoal(val asked: String, val label: String, val key: String, val range: ClosedFloatingPointRange<Double>, val most: Double) {
    /** Only ever suggested by the app's own calorie call, never by the AI. */
    KCAL("", "Daily calories", "kcal", 1200.0..6000.0, 0.15),
    PROTEIN("protein_g", "Protein", "protein", 40.0..350.0, 0.35), CARBS("carbs_g", "Carbs", "carbs", 20.0..800.0, 0.4), FAT("fat_g", "Fat", "fat", 25.0..250.0, 0.4),
    STEPS("steps", "Daily steps", "steps", 1000.0..30000.0, 0.5), WORKOUTS("workouts_per_week", "Workouts per week", "gym", 1.0..7.0, 1.0), SLEEP("sleep_hours", "Sleep goal", "sleep", 6.0..10.0, 0.25),
    BEDTIME("bedtime", "Target bedtime", "bed_target", 0.0..1439.0, 1.0), REST("rest_seconds", "Rest timer", "rest", 30.0..300.0, 1.0);

    fun now(t: Targets): Double? = when (this) {
        KCAL -> t.kcal.toDouble(); PROTEIN -> t.protein.toDouble(); CARBS -> t.carbs.toDouble(); FAT -> t.fat.toDouble(); STEPS -> t.steps.toDouble(); WORKOUTS -> t.gym.toDouble()
        SLEEP -> t.sleepMin / 60.0; BEDTIME -> t.bedTarget?.toDouble(); REST -> t.restSec.toDouble()
    }
    fun text(x: Double): String = when (this) {
        KCAL -> "%,d kcal".format(x.roundToInt()); PROTEIN, CARBS, FAT -> "${x.roundToInt()} g"; STEPS -> "%,d".format(x.roundToInt()); WORKOUTS -> "${x.roundToInt()}"
        SLEEP -> hm((x * 60).roundToInt()); BEDTIME -> clock(x.roundToInt()); REST -> "${x.roundToInt()} s"
    }
    /** Whether going from `old` to `x` is something to even show. Bedtime counts around midnight. */
    fun sensible(old: Double?, x: Double): Boolean = x in range && when {
        old == null -> true
        this == BEDTIME -> abs((x - old + 720 + 1440) % 1440 - 720).let { it >= 5 && it <= 120 }
        this == WORKOUTS -> abs(x - old) == 1.0 || abs(x - old) == 2.0
        else -> abs(x - old) >= old * 0.01 && abs(x - old) <= old * most
    }
}

data class CoachChange(val goal: CoachGoal, val to: Double, val why: String) { fun line() = "? ${goal.name} | $to | ${why.replace("\n", " ").replace("|", ",")}" }

/** What the prompt says about it, for the check-ins that look at more than a day. */
const val CHANGES_RULE = """
Changes: you may add "changes" to the JSON, a list of at most 3, such as {"setting": "protein_g", "to": 160, "why": "..."}. Usually it's empty. Only use it when a goal or setting itself no longer fits what weeks of data show, never because of a single day or a missed goal.
setting is one of protein_g, carbs_g, fat_g, steps, workouts_per_week, sleep_hours, bedtime (as "22:45") or rest_seconds. to is the new value and why is under 18 words with the number behind it. Never put calories there. They're only suggestions that I tick in the app or not, so never write as if they were done."""

/** Reads the suggestions, and keeps the ones that make sense next to what's set now. */
fun readChanges(a: JSONArray?): List<CoachChange> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.mapNotNull { o ->
    val goal = CoachGoal.entries.firstOrNull { it.asked.isNotEmpty() && it.asked == o.optString("setting").trim().lowercase() } ?: return@mapNotNull null
    val raw = o.opt("to")?.toString()?.trim().orEmpty()
    val to = if (goal == CoachGoal.BEDTIME) Regex("^(\\d{1,2}):(\\d{2})$").find(raw)?.let { m -> m.groupValues[1].toInt() * 60.0 + m.groupValues[2].toInt() } else raw.toDoubleOrNull()
    if (to == null || to !in goal.range) null else CoachChange(goal, to, o.optString("why").trim().take(160))
}.distinctBy { it.goal }.take(3)

/** The suggestions in an insight that still mean something, because the goals can have changed since. */
fun Insight.changes(t: Targets): List<CoachChange> = text.lines().filter { it.startsWith("? ") }.mapNotNull { l ->
    val p = l.drop(2).split(" | ")
    val goal = CoachGoal.entries.firstOrNull { it.name == p.getOrNull(0) } ?: return@mapNotNull null
    p.getOrNull(1)?.toDoubleOrNull()?.takeIf { goal.sensible(goal.now(t), it) }?.let { CoachChange(goal, it, p.getOrNull(2).orEmpty()) }
}

/** The app's own calorie call as a change to take over: "~−150–250 kcal" becomes a goal in the middle of that. A single number means eating what's already the goal, so there's nothing to change. */
fun CalorieCall.goalChange(t: Targets): CoachChange? = Regex("([+−-])\\s*(\\d{2,4})\\s*–\\s*(\\d{2,4})").find(delta.replace(",", ""))?.let { m ->
    val step = ((m.groupValues[2].toInt() + m.groupValues[3].toInt()) / 2.0 / 50).roundToInt() * 50
    val to = t.kcal + (if (m.groupValues[1] == "+") step else -step)
    CoachChange(CoachGoal.KCAL, to.toDouble(), "Worked out by FitDash from your two-week weight trend").takeIf { CoachGoal.KCAL.sensible(t.kcal.toDouble(), to.toDouble()) } }

/** Saves them and gives back what puts the old ones back. */
fun takeChanges(p: SharedPreferences, changes: List<CoachChange>): () -> Unit {
    val old = changes.map { it.goal.key to p.all[it.goal.key] }
    p.edit().apply { changes.forEach { c -> if (c.goal == CoachGoal.BEDTIME) putInt(c.goal.key, c.to.roundToInt()) else putString(c.goal.key, fmt(c.to)) } }.apply()
    return { p.edit().apply { old.forEach { (k, v) -> when (v) { null -> remove(k); is Int -> putInt(k, v); else -> putString(k, "$v") } } }.apply() }
}

/** Old and new next to each other, a box for each, and one button. Nothing is ticked to begin with. */
@Composable
fun ChangeCard(list: List<CoachChange>, t: Targets, changed: () -> Unit) {
    val context = LocalContext.current
    var ticked by remember(list) { mutableStateOf(emptySet<CoachGoal>()) }
    val shown = list.filter { it.goal.sensible(it.goal.now(t), it.to) }
    if (shown.isEmpty()) return
    Column(Modifier.fillMaxWidth().clip(SmallShape).background(Violet.copy(alpha = 0.10f)).border(1.dp, Violet.copy(alpha = 0.4f), SmallShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Suggested Changes", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text("Tick what you want. Nothing changes until you confirm.", color = Muted, fontSize = 13.sp)
        shown.forEach { c -> CheckRow("${c.goal.label}: ${c.goal.now(t)?.let { c.goal.text(it) } ?: "not set"} → ${c.goal.text(c.to)}", c.goal in ticked, c.why.ifBlank { null }) { on -> ticked = if (on) ticked + c.goal else ticked - c.goal } }
        // Macros and calories are set apart from each other, so it says when they'd stop fitting
        fun after(g: CoachGoal, now: Int) = shown.firstOrNull { it.goal == g && g in ticked }?.to ?: now.toDouble()
        val macros = after(CoachGoal.PROTEIN, t.protein) * 4 + after(CoachGoal.CARBS, t.carbs) * 4 + after(CoachGoal.FAT, t.fat) * 9; val kcal = after(CoachGoal.KCAL, t.kcal)
        if (ticked.any { it.ordinal <= CoachGoal.FAT.ordinal } && abs(macros - kcal) > kcal * 0.06) Text("Your macros would then add up to about %,d kcal, next to a goal of %,d.".format(macros.roundToInt(), kcal.roundToInt()), color = Gold, fontSize = 13.sp)
        MainButton(if (ticked.isEmpty()) "Nothing Ticked" else "Change ${plural(ticked.size, "Setting")}", Modifier.fillMaxWidth(), enabled = ticked.isNotEmpty()) {
            val take = shown.filter { it.goal in ticked }
            val back = takeChanges(prefs(context), take)
            Bedtime.schedule(context); changed()
            Undo.offer(if (take.size == 1) "${take[0].goal.label} is now ${take[0].goal.text(take[0].to)}" else "${take.size} settings changed") { back(); Bedtime.schedule(context); changed() }
        }
    }
}
