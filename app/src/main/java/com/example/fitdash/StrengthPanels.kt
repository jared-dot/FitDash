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
import java.io.IOException
import java.time.LocalDate

/** Every tier's target at your bodyweight, where each lift stands, and what the next tier takes. Opens the exercise mapping too. */
@Composable
fun StandardsPanel(dao: SetDao, sets: List<SetEntry>, s: Strength, me: Me, close: () -> Unit) {
    var mapping by remember { mutableStateOf(false) }
    if (mapping) { MappingPanel(dao, sets, me.mapping) { mapping = false }; return }
    Panel("Strength Standards", close) {
        Column {
            Text(if (s.ranked) "${s.rank}, level ${s.level} of 4" else "No level yet", color = Pink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(if (s.ranked) "${s.basis} at %.1f lbs bodyweight. The level is their average.".format(s.bodyweight)
                else "Log a bench, incline bench, squat, deadlift or RDL, pulldown or row, or overhead press to get a level.", color = Muted, fontSize = 13.sp)
        }
        QuietButton(if (s.unmapped.isEmpty()) "Exercise Mapping" else "Exercise Mapping (${s.unmapped.size} to check)", Modifier.fillMaxWidth(), icon = Ico.Link) { mapping = true }
        Core.entries.forEach { core -> Rule(); LiftBlock(core, s.lifts.firstOrNull { it.core == core }, s.bodyweight, core.ratios(s.female)) }
        Rule()
        Text("Estimated 1RM is weight × (1 + reps ÷ 30), from your best set in the last 90 days of training that lift. Ratios follow Strength Level's published standards for " +
            (if (s.female) "women" else "men") + ", rounded. " + (if (me.profile.sex == null) "Set your sex under Body Profile in Settings if that's not right." else "Treat them as a guide."), color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun LiftBlock(core: Core, lift: LiftLevel?, bodyweight: Double, ratios: List<Double>) {
    val factor = lift?.variant?.factor ?: 1.0
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(core.label, Modifier.weight(1f), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(lift?.let { tiers[it.level] } ?: "Not logged", color = if (lift == null) Muted else Pink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        if (lift != null) {
            Text("%.1f lbs e1RM, %.2f× bodyweight".format(lift.raw, lift.raw / bodyweight), color = Color.White, fontSize = 14.sp)
            Text("${plainName(lift.set.exercise)}, ${fmt(lift.set.weight)} × ${lift.set.reps}, ${dayTitle(LocalDate.parse(lift.set.date))}", color = Muted, fontSize = 13.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            ratios.forEachIndexed { i, ratio ->
                val reached = lift != null && lift.level > i
                val next = lift != null && lift.level == i
                Column(Modifier.weight(1f).clip(SmallShape).background(if (reached) Pink.copy(alpha = 0.2f) else CardBg)
                    .border(1.dp, if (next) Pink else Line, SmallShape).padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tiers[i + 1], color = if (reached || next) Pink else Muted, fontSize = 10.sp, maxLines = 1)
                    Text("%.0f".format(ratio * bodyweight / factor), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("%.2f×".format(ratio / factor), color = Muted, fontSize = 11.sp)
                }
            }
        }
        if (lift != null) Text(if (lift.next == null) "Top tier reached" else "%.1f lbs to ${tiers[lift.level + 1]}".format(lift.next), color = if (lift.next == null) Green else Teal, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (lift?.variant?.estimate == true) Text("Estimate. ${lift.variant.label} counts at ${fmt(factor)}× of the barbell standard, and the targets above are already in the pounds you load.", color = Orange, fontSize = 12.sp)
    }
}

/** Which lift every logged exercise counts towards. Anything here can be changed, and your choice always wins. */
@Composable
fun MappingPanel(dao: SetDao, sets: List<SetEntry>, saved: Map<String, ExerciseMapping>, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    // One row per name, whatever tags it was logged with
    val names = remember(sets) { sets.filter { it.done }.sortedByDescending { it.date }.map { plainName(it.exercise).ifEmpty { it.exercise } }.distinctBy { it.lowercase() } }
    editing?.let { name ->
        MappingChoice(name, resolve(name, saved), saved[mappingKey(name)]?.source == BY_YOU, { editing = null }) { choice ->
            scope.launch { if (choice == null) dao.deleteMapping(mappingKey(name)) else dao.saveMappings(listOf(choice)) }
            editing = null
        }
        return
    }
    val rows = names.map { it to resolve(it, saved) }
    val unknown = rows.filter { it.second == null }.map { it.first }
    Panel("Exercise Mapping", close) {
        Text("Tags like (Primary) and (Light) are ignored. Tap an exercise to change what it counts as.", color = Muted, fontSize = 13.sp)
        if (names.isEmpty()) Text("Exercises show up here once you log them.", color = Muted, fontSize = 15.sp)
        if (unknown.isNotEmpty()) {
            SectionBar("To check")
            unknown.forEach { MappingRow(it, null) { editing = it } }
            val key = secrets(context).getString("gemini", null).orEmpty()
            if (key.isNotBlank()) {
                QuietButton(if (busy) "Asking…" else "Ask Gemini about ${unknown.size}", Modifier.fillMaxWidth(), enabled = !busy) {
                    busy = true
                    problem = null
                    scope.launch {
                        try {
                            val found = Coach.classify(key, unknown.take(40))
                            dao.saveMappings(found)
                            if (found.isEmpty()) problem = "Gemini didn't recognize any of them. Tap one to set it yourself."
                        } catch (e: IOException) { problem = e.message }
                        busy = false
                    }
                }
                Text("Sends only these names, once. The answers are saved here.", color = Muted, fontSize = 12.sp)
            }
            problem?.let { Text(it, color = Orange, fontSize = 13.sp) }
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
            match?.variant?.let { Text(it.label + if (it.estimate) ", estimate (${fmt(it.factor)}×)" else "", color = Muted, fontSize = 12.sp) }
        }
        Text(match?.source ?: "Not matched", Modifier.padding(horizontal = 8.dp), color = when (match?.source) { null -> Orange; BY_YOU -> Pink; else -> Muted }, fontSize = 12.sp, textAlign = TextAlign.End)
        Icon24(Ico.Right, null, Muted, 16.dp)
    }
}

@Composable
private fun MappingChoice(name: String, now: Match?, own: Boolean, close: () -> Unit, save: (ExerciseMapping?) -> Unit) {
    // -1 is "not chosen", and the last position is "not part of the level"
    var core by remember { mutableIntStateOf(if (now == null) -1 else now.core?.ordinal ?: Core.entries.size) }
    var variant by remember { mutableStateOf(now?.variant?.id) }
    Panel(name, close, listOfNotNull("Back" to close, if (own) "Automatic" to { save(null) } else null, "Save" to if (core < 0) null else ({
        val picked = Core.entries.getOrNull(core)
        save(ExerciseMapping(mappingKey(name), picked?.name ?: OTHER, picked?.variant(variant.orEmpty())?.id.orEmpty(), BY_YOU))
    }))) {
        Text("Counts as", color = Muted, fontSize = 14.sp)
        Core.entries.forEach { c -> CheckRow(c.label, core == c.ordinal) { core = c.ordinal; variant = ruleFor(name)?.takeIf { it.core == c }?.variant?.id ?: c.variants.first().id } }
        CheckRow("Not part of the level", core == Core.entries.size) { core = Core.entries.size }
        Core.entries.getOrNull(core)?.let { c ->
            Rule()
            Text("Done with", color = Muted, fontSize = 14.sp)
            c.variants.forEach { v -> CheckRow(v.label, c.variant(variant.orEmpty()).id == v.id, if (v.estimate) "Counts at ${fmt(v.factor)}×, shown as an estimate" else null) { variant = v.id } }
        }
    }
}
