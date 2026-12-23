package com.example.fitdash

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Every tier's target at your bodyweight, where each lift stands, and what the next tier takes. Opens the exercise mapping too. */
@Composable
fun StandardsPanel(dao: SetDao, sets: List<SetEntry>, s: Strength, me: Me, close: () -> Unit) {
    var mapping by remember { mutableStateOf(false) }
    if (mapping) { MappingPanel(dao, sets, me.mapping) { mapping = false }; return }
    val toCheck = s.unmapped.size + rememberIdeas(dao, sets).size
    Panel("Strength Standards", close) {
        Column {
            Text(if (s.ranked) "${s.rank}, level ${s.level} of $topTier" else "No level yet", color = Pink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(if (s.ranked) "${s.basis} at %.1f lbs bodyweight. The level is their average.".format(s.bodyweight)
                else "Log a bench, incline bench, squat, deadlift or RDL, pulldown or row, or overhead press to get a level.", color = Muted, fontSize = 13.sp)
        }
        QuietButton(if (toCheck == 0) "Exercise Mapping" else "Exercise Mapping ($toCheck to check)", Modifier.fillMaxWidth(), icon = Ico.Link) { mapping = true }
        Core.entries.forEach { core -> Rule(); LiftBlock(core, s.lifts.firstOrNull { it.core == core }, s.secondary[core], s.bodyweight, s.female) }
        Rule()
        Text("Every number here is an estimated 1RM (e1RM), from your best primary set in the last 90 days of training that lift. Up to 9 reps it's Epley, weight × (1 + reps ÷ 30). From 10 it's the average of Epley and Wathan, marked down up to 6% because both run high on long sets. ± is the usual miss: about 5% on short sets and 9% from 10 reps. Tiers follow Strength Level's published standards for " +
            (if (s.female) "women" else "men") + ", rounded. " + (if (me.profile.sex == null) "Set your sex under Body Profile in Settings if that's not right." else "Treat them as a guide."), color = Muted, fontSize = 12.sp)
        Text(SAME_WAY_NOTE, color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun LiftBlock(core: Core, lift: LiftLevel?, secondary: SetEntry?, bodyweight: Double, female: Boolean) {
    val variant = lift?.variant ?: core.variants.first()
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(core.label, Modifier.weight(1f), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(lift?.let { tiers[it.level] } ?: if (secondary != null) "Not rated" else "Not logged", color = if (lift == null) Muted else Pink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        if (lift != null) {
            Text("${e1rmText(lift.set)} e1RM, %.2f× bodyweight".format(lift.raw / bodyweight), color = Color.White, fontSize = 14.sp)
            Text("From ${fmt(lift.set.weight)} lbs × ${lift.set.reps} on ${plainName(lift.set.exercise)}, ${dayTitle(LocalDate.parse(lift.set.date))}", color = Muted, fontSize = 13.sp)
            if (lift.set.rough) Text("Wider error bar, because it's from 10 or more reps.", color = Gold, fontSize = 12.sp)
        }
        // One row per tier, so all five fit on a narrow phone and with large text
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            (1..topTier).forEach { tier ->
                val target = tierTarget(core, tier, variant, bodyweight, female)
                val reached = lift != null && lift.level >= tier
                val next = lift != null && lift.level == tier - 1
                Row(Modifier.fillMaxWidth().clip(SmallShape).background(if (reached) Pink.copy(alpha = 0.2f) else CardBg)
                    .border(1.dp, if (next) Pink else Line, SmallShape).padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tiers[tier], Modifier.weight(1f), color = if (reached || next) Pink else Muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("%.2f×".format(target / bodyweight), color = Muted, fontSize = 12.sp)
                    Text("%.0f lbs".format(target), Modifier.widthIn(min = 72.dp), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
                }
            }
        }
        if (lift != null) Text(if (lift.next == null) "Top tier reached" else "+%.1f lbs e1RM to ${tiers[lift.level + 1]}".format(lift.next), color = if (lift.next == null) Green else Teal, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (lift?.next != null) Text("That's a rise in estimated 1RM, not weight to add to the bar or machine.", color = Muted, fontSize = 12.sp)
        if (lift?.variant?.estimate == true) Text("Estimated targets: ${lift.variant.label} is rated at ${fmt(variant.factor)}× a barbell. That's applied once, to the targets, and your e1RM is left as it is.", color = Orange, fontSize = 12.sp)
        if (secondary != null) Text("Best secondary set: ${fmt(secondary.weight)} lbs × ${secondary.reps} on ${plainName(secondary.exercise)}, ${e1rmText(secondary)} e1RM. " +
            if (lift != null) "It counts as volume and doesn't change the tier." else "It has only come second in a workout so far, so it has no tier. If you were fresh that day, tap its role in the workout log.", color = Muted, fontSize = 12.sp)
    }
}

/** What to count in the weight, for the way of doing a lift that's picked. */
private fun weightNote(v: Variant) = when (v.id) {
    "hack" -> "Either always count the sled, such as 105 lb, or never do."
    "smith", "smith_rdl" -> "Smith bars differ a lot. Either always count yours or never do."
    "machine", "cable" -> "Log the number on the stack, or the plates you add, the same way every time."
    "db" -> "Log the weight of one dumbbell."
    else -> "Count the bar every time. Most are 45 lb."
}

@Composable
private fun rememberIdeas(dao: SetDao, sets: List<SetEntry>): List<MergeIdea> {
    // Null until loaded, so nothing you've already decided flashes up
    val aliases by remember { dao.aliases() }.collectAsState(null)
    val choices by remember { dao.choices() }.collectAsState(null)
    return remember(sets, aliases, choices) { if (aliases == null || choices == null) emptyList() else mergeIdeas(sets, aliases!!, choices!!) }
}

private fun setCount(n: Int) = "$n ${if (n == 1) "set" else "sets"}"

/** Names that look like the same exercise. Nothing is merged without a tap, and every merge can be undone. */
@Composable
private fun MergeSuggestions(dao: SetDao, sets: List<SetEntry>) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val ideas = rememberIdeas(dao, sets)
    val choices by remember { dao.choices() }.collectAsState(emptyList())
    var all by remember { mutableStateOf(false) }
    // One change at a time
    var busy by remember { mutableStateOf(false) }
    fun run(work: suspend () -> Unit) { if (!busy) { busy = true; scope.launch { try { work() } finally { busy = false } } } }
    if (ideas.isEmpty() && choices.isEmpty()) return
    SectionBar("Merge Suggestions")
    if (ideas.isEmpty()) Text("No duplicates to review.", color = Muted, fontSize = 13.sp)
    ideas.forEach { idea ->
        Column(Modifier.fillMaxWidth().clip(SmallShape).background(CardBg).border(1.dp, Line, SmallShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(idea.source, color = Color.White, fontSize = 15.sp)
            Text("${setCount(idea.sourceSets)}, into", color = Muted, fontSize = 12.sp)
            Text(idea.target, color = Pink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text((if (idea.targetSets == 0) "A cleaner name" else setCount(idea.targetSets)) + if (idea.byGemini) ", Gemini's suggestion" else "", color = Muted, fontSize = 12.sp)
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("Keep Separate", Modifier.weight(1f), enabled = !busy) { run { dao.saveChoices(listOf(MergeChoice(source = idea.source, target = idea.target, merged = false, at = System.currentTimeMillis()))) } }
                MainButton("Merge", Modifier.weight(1f), enabled = !busy) { run { mergeExercises(context, idea.source, idea.target) } }
            }
        }
    }
    if (choices.isEmpty()) return
    QuietButton(if (all) "Hide past choices" else "Show past choices (${choices.size})", Modifier.fillMaxWidth()) { all = !all }
    if (all) choices.forEach { c ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(c.source, color = Color.White, fontSize = 14.sp)
                Text((if (c.merged) "Merged into " else "Kept separate from ") + c.target, color = Muted, fontSize = 12.sp)
                if (!canUndo(c, choices)) Text("Undo the later merge of ${c.target} first.", color = Orange, fontSize = 12.sp)
            }
            QuietButton("Undo", Modifier.width(84.dp), enabled = !busy && canUndo(c, choices)) { run { undoChoice(context, c) } }
        }
    }
}

/** Which lift each exercise counts as, and what it's done with. Open one, and every tap after that saves straight away. */
@Composable
fun MappingPanel(dao: SetDao, sets: List<SetEntry>, saved: Map<String, ExerciseMapping>, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) }
    val names = remember(sets) { sets.filter { it.done }.sortedByDescending { it.date }.map { plainName(it.exercise) }.distinctBy { it.lowercase() } }
    editing?.let { name ->
        val key = mappingKey(name)
        MappingChoice(name, resolve(name, saved), { editing = null }, if (saved[key]?.source == BY_YOU) ({ scope.launch { dao.deleteMapping(key) } }) else null) { lift, variant ->
            scope.launch { dao.saveMappings(listOf(ExerciseMapping(key, lift, variant, BY_YOU))) }
        }
        return
    }
    val rows = names.map { it to resolve(it, saved) }
    val unknown = rows.filter { it.second == null }.map { it.first }
    Panel("Exercise Mapping", close) {
        Text("Tap an exercise to change which lift it counts as.", color = Muted, fontSize = 13.sp)
        Text(SAME_WAY_NOTE, color = Muted, fontSize = 13.sp)
        if (names.isEmpty()) Text("Exercises show up here once you log them.", color = Muted, fontSize = 15.sp)
        MergeSuggestions(dao, sets)
        if (unknown.isNotEmpty()) {
            SectionBar("To check")
            unknown.forEach { MappingRow(it, null) { editing = it } }
            if (secrets(context).getString("gemini", null).isNullOrBlank()) Text("Tap one to set it. With a Gemini key in Settings, new names are matched for you.", color = Muted, fontSize = 12.sp)
            else {
                QuietButton(if (NameCheck.running) "Asking Gemini…" else "Ask Gemini again", Modifier.fillMaxWidth(), enabled = !NameCheck.running) { NameCheck.start(context.applicationContext, dao, again = true) }
                if (!NameCheck.running && NameCheck.error == null) Text("New names are sent to Gemini once and the answers are saved here. It couldn't place these, so tap one to set it.", color = Muted, fontSize = 12.sp)
            }
            NameCheck.error?.let { Text(it, color = Orange, fontSize = 13.sp) }
        }
        Core.entries.forEach { core ->
            val mine = rows.filter { it.second?.core == core }
            if (mine.isNotEmpty()) { SectionBar(core.label); mine.forEach { (name, match) -> MappingRow(name, match) { editing = name } } }
        }
        val rest = rows.filter { it.second != null && it.second!!.core == null }
        if (rest.isNotEmpty()) { SectionBar("Not part of the level"); rest.forEach { (name, match) -> MappingRow(name, match) { editing = name } } }
    }
}

@Composable
private fun MappingRow(name: String, match: Match?, tap: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClickLabel = "Change mapping", onClick = tap).heightIn(min = 46.dp).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Color.White, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            match?.variant?.let { Text(it.label + if (it.estimate) ", rated at ${fmt(it.factor)}×" else "", color = Muted, fontSize = 12.sp) }
        }
        Text(match?.source ?: "Not matched", Modifier.padding(horizontal = 8.dp), color = when (match?.source) { null -> Orange; BY_YOU -> Pink; else -> Muted }, fontSize = 12.sp, textAlign = TextAlign.End)
        Icon24(Ico.Right, null, Muted, 16.dp)
    }
}

/** Shows what's saved, so a tap on the right lift is all it takes. */
@Composable
private fun MappingChoice(name: String, now: Match?, close: () -> Unit, automatic: (() -> Unit)?, save: (String, String) -> Unit) {
    Panel(name, close, listOfNotNull(if (automatic != null) "Automatic" to automatic else null, "Done" to close)) {
        Text("Counts as", color = Muted, fontSize = 14.sp)
        Core.entries.forEach { c ->
            CheckRow(c.label, now?.core == c) { if (now?.core != c) save(c.name, ruleFor(name)?.takeIf { it.core == c }?.variant?.id ?: c.variants.first().id) }
            // The ways of doing it sit right under the lift they belong to
            if (now?.core == c) Column(Modifier.padding(start = 34.dp, bottom = 6.dp)) {
                c.variants.forEach { v -> CheckRow(v.label, now.variant?.id == v.id, if (v.estimate) "Rated at ${fmt(v.factor)}× a barbell, as an estimate" else null) { save(c.name, v.id) } }
                now.variant?.let { Text(weightNote(it), Modifier.padding(top = 4.dp), color = Gold, fontSize = 13.sp) }
            }
        }
        CheckRow("Not part of the level", now != null && now.core == null) { save(OTHER, "") }
    }
}
