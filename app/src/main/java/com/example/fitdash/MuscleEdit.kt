package com.example.fitdash

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException

/*
 * Which muscles an exercise works. FitDash goes by its name until you say otherwise, either by tapping the body or by asking the AI and accepting its answer.
 * An answer only ever fills in a form. Nothing is saved without a tap on Save.
 */

const val BY_AI = "AI"

/** What the AI makes of one exercise, and why. */
data class MuscleIdea(val name: String, val worked: Worked, val why: String)

private fun Set<Muscle>.names() = joinToString { it.label }

/** One tap makes a muscle a main one, the next one that helps, and the third takes it off. */
fun Worked.tapped(m: Muscle): Worked = when (m) { in primary -> Worked(primary - m, secondary + m); in secondary -> Worked(primary, secondary - m); else -> Worked(primary + m, secondary) }

/** Main muscles in the accent, and the ones that help in a softer one. */
@Composable
fun workedColors(w: Worked): Map<Muscle, Color> { val full = fillOf(Accent); val soft = lerp(figureTones.muscle, full, 0.45f); return w.primary.associateWith { full } + (w.secondary - w.primary).associateWith { soft } }

/** The question for several exercises at once. Only their names and categories go along. */
fun muscleQuestion(names: List<Pair<String, String>>): String = """Say which muscles each of these gym exercises trains, judged by how the movement really works: grip, angle, path and equipment.
Reply with JSON only: {"results": [{"n": 1, "main": ["CHEST"], "helps": ["FRONT_DELTS", "TRICEPS"], "why": "Flat press, elbows out"}]}
main: 1 to 3 muscles that do most of the work and usually limit the set. helps: 0 to 4 more that clearly work along. Leave out muscles that only keep you steady.
Use only these names: ${Muscle.entries.joinToString { it.name }}
why: at most 12 words. Leave out an exercise you don't recognize.

""" + names.mapIndexed { i, (n, c) -> "${i + 1}. $n ($c)" }.joinToString("\n")

/** Reads the answer. A name it left out, or without a muscle FitDash knows, isn't in the result. */
fun readMuscles(text: String, names: List<Pair<String, String>>): List<MuscleIdea> = try {
    val rows = JSONObject(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1)).getJSONArray("results")
    (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.mapNotNull { o ->
        val name = names.getOrNull(o.optInt("n") - 1)?.first ?: return@mapNotNull null
        fun list(key: String, most: Int) = o.optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { i -> Muscle.entries.firstOrNull { it.name == a.optString(i).trim().uppercase().replace(' ', '_') } } }.orEmpty().distinct().take(most).toSet()
        val main = list("main", 3)
        if (main.isEmpty()) null else MuscleIdea(name, Worked(main, list("helps", 4) - main), o.optString("why").trim().take(120))
    }.distinctBy { it.name }
} catch (e: Exception) { throw IOException("The AI sent an answer the app couldn't read. Try again.") }

suspend fun askMuscles(c: Context, names: List<Pair<String, String>>): List<MuscleIdea> =
    firstThatWorks(AiSetup.coachChain(c), "You can also set them yourself.") { readMuscles(AiClient.ask(it, muscleQuestion(names)), names) }.second

/** Front and back next to each other, both to tap. */
@Composable
fun BothSides(colors: Map<Muscle, Color>, chosen: Muscle?, height: Dp, words: (List<Muscle>) -> String, pick: (List<Muscle>) -> Unit) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
    listOf(false, true).forEach { b -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) { BodyFigure(b, colors, chosen, words, Modifier.height(height), pick = pick); Caption(if (b) "Back" else "Front") } }
}

/** The muscles of one exercise, to change by tapping the body. */
@Composable
fun MusclesPanel(dao: SetDao, name: String, category: String, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val usual = remember(name, category) { usualMuscles(name, category) }
    val own = OwnMuscles.all[mappingKey(name)]
    var now by remember { mutableStateOf(own ?: usual) }
    var idea by remember { mutableStateOf<MuscleIdea?>(null) }
    var asking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val ready = remember { AiSetup.first(context) != null }
    fun state(m: Muscle) = if (m in now.primary) "main" else if (m in now.secondary) "helps" else "not used"
    // The two muscles of a plate that was tapped, because the drawing can't tell which one was meant
    var both by remember { mutableStateOf<List<Muscle>?>(null) }
    Panel("Muscles Worked", close, listOf("Cancel" to close, "Save" to if (now.primary.isEmpty()) null else ({
        val w = now; val source = if (idea?.worked == w) BY_AI else BY_YOU
        keep { if (w == usual) dao.forgetMuscles(mappingKey(name)) else dao.saveMuscles(listOf(w.map(name, source))) }
        close()
    })), sheet = true) {
        Text(name, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        BothSides(workedColors(now), null, 230.dp, { p -> p.joinToString(". ") { "${it.label}, ${state(it)}" } }) { p -> if (p.size == 1) { now = now.tapped(p[0]); both = null } else both = p }
        both?.let { l -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { l.forEach { m -> QuietButton("${m.label}: ${state(m)}", Modifier.weight(1f), if (m in now.all) Accent else Ink) { now = now.tapped(m) } } } }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Main: ${now.primary.names().ifEmpty { "tap at least one muscle" }}", color = if (now.primary.isEmpty()) Orange else Ink, fontSize = 15.sp, lineHeight = 21.sp)
            Text("Helping: ${now.secondary.names().ifEmpty { "none" }}", color = Muted, fontSize = 15.sp, lineHeight = 21.sp)
        }
        Caption("Tap a muscle once for a main one, again if it only helps, and a third time to take it off.")
        idea?.let { i ->
            Column(Modifier.fillMaxWidth().clip(SmallShape).background(Violet.copy(alpha = 0.12f)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("AI suggestion", color = onTint(Violet), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("Main: ${i.worked.primary.names()}" + if (i.worked.secondary.isEmpty()) "" else "\nHelping: ${i.worked.secondary.names()}", color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
                if (i.why.isNotEmpty()) Caption(i.why)
                if (now != i.worked) QuietButton("Use This", Modifier.fillMaxWidth()) { now = i.worked } else Caption("Filled in. Check it, then tap Save.")
            }
        }
        problem?.let { Text(it, color = Orange, fontSize = 14.sp) }
        if (ready) QuietButton(if (asking) "Asking the AI…" else "Suggest with AI", Modifier.fillMaxWidth(), enabled = !asking, icon = Ico.Spark) {
            asking = true; problem = null
            scope.launch { try { idea = askMuscles(context, listOf(name to category)).firstOrNull().also { if (it == null) problem = "The AI doesn't know this exercise. Set it by tapping." } } catch (e: IOException) { problem = e.message } finally { asking = false } }
        } else Caption("With an AI Provider in Settings, you can ask for a suggestion here.")
        if (now != usual) QuietButton("Go by the Name", Modifier.fillMaxWidth(), icon = Ico.Refresh) { now = usual }
    }
}

/** Every exercise you've logged with the muscles it counts for. The AI can go over all of them, and you pick which of its changes to take. */
@Composable
fun ColumnScope.MuscleSettings(dao: SetDao, sets: List<SetEntry>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Lift?>(null) }
    var asking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var ideas by remember { mutableStateOf<List<MuscleIdea>?>(null) }
    val mine = remember(sets) { sets.filter { it.done }.sortedByDescending { it.date }.distinctBy { it.exercise.lowercase() }.map { Lift(it.exercise, categoryOf(it.category, it.exercise), false) } }
    val ready = remember { AiSetup.first(context) != null }
    Caption("This decides which muscles light up on the map and what your weekly sets count for. FitDash goes by an exercise's name until you change it here.")
    if (mine.isEmpty()) { Caption("Exercises show up here once you've logged them."); return }
    if (ready) QuietButton(if (asking) "Asking the AI…" else "Check All with AI", Modifier.fillMaxWidth(), enabled = !asking, icon = Ico.Spark) {
        asking = true; problem = null
        scope.launch { try { ideas = askMuscles(context, mine.take(60).map { it.name to it.category }).filter { i -> mine.first { it.name == i.name }.let { musclesOf(it.name, it.category) } != i.worked } } catch (e: IOException) { problem = e.message } finally { asking = false } }
    } else Caption("With an AI Provider set up, it can check all of these at once, and you decide what to change.")
    problem?.let { Text(it, color = Orange, fontSize = 14.sp) }
    Column(Modifier.fillMaxWidth().card()) { mine.forEachIndexed { i, l ->
        val w = musclesOf(l.name, l.category); val own = mappingKey(l.name) in OwnMuscles.all
        if (i > 0) Rule()
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Change the muscles") { editing = l }.heightIn(min = 60.dp).padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            MiniBody(workedColors(w), 44.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(l.name, color = Ink, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(w.primary.names() + if (w.secondary.isEmpty()) "" else ", with ${w.secondary.names().lowercase()}", color = Muted, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (own) Text("Yours", Modifier.border(1.dp, Line, SmallShape).padding(horizontal = 7.dp, vertical = 2.dp), color = Muted, fontSize = 12.sp)
        }
    } }
    editing?.let { l -> MusclesPanel(dao, l.name, l.category) { editing = null } }
    ideas?.let { list -> MuscleReview(mine, list, { ideas = null }) { chosen -> keep { dao.saveMuscles(chosen.map { it.worked.map(it.name, BY_AI) }) } } }
}

/** What the AI would change, one line for each exercise. Nothing is ticked beforehand. */
@Composable
private fun MuscleReview(mine: List<Lift>, ideas: List<MuscleIdea>, close: () -> Unit, save: (List<MuscleIdea>) -> Unit) {
    var on by remember { mutableStateOf(setOf<String>()) }
    if (ideas.isEmpty()) { Panel("Muscles Checked", close) { Text("The AI agrees with every exercise.", color = Ink, fontSize = 16.sp) }; return }
    Panel(if (ideas.size == 1) "1 Suggestion" else "${ideas.size} Suggestions", close, listOf("Cancel" to close, "Save ${on.size}" to if (on.isEmpty()) null else ({ save(ideas.filter { it.name in on }); close() })), sheet = true) {
        Caption("Tick the ones that are right. The rest stay as they are.")
        QuietButton(if (on.size == ideas.size) "Untick All" else "Tick All", Modifier.fillMaxWidth()) { on = if (on.size == ideas.size) emptySet() else ideas.map { it.name }.toSet() }
        ideas.forEach { i ->
            val was = mine.first { it.name == i.name }.let { musclesOf(it.name, it.category) }
            CheckRow(i.name, i.name in on, "Now: ${was.all.names()}\nNew: ${i.worked.primary.names()}" + (if (i.worked.secondary.isEmpty()) "" else ", helping: ${i.worked.secondary.names()}") + if (i.why.isEmpty()) "" else "\n${i.why}") { on = if (it) on + i.name else on - i.name }
        }
    }
}
