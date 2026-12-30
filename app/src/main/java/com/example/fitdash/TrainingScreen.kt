package com.example.fitdash

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.launch

private enum class Open { None, Rest, Records, Info, Muscles }

@Composable
fun TrainingScreen(dao: SetDao, all: List<SetEntry>, lift: Lift, details: Exercise?, date: LocalDate, won: Set<Long>,
    t: Targets, slots: List<Slot>, movements: Movements, open: (String) -> Unit, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val mine = remember(all, lift.name) { all.filter { it.exercise.equals(lift.name, ignoreCase = true) } }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var panel by remember { mutableStateOf(Open.None) }
    val saved = details ?: Exercise(lift.name, lift.category, lift.favorite)
    val rest = saved.rest ?: t.restSec

    Page({
        // Changes the moment the last set is ticked off
        val done = remember(mine, date) { exerciseDone(mine.filter { it.date == date.toString() }) }
        TopBar(lift.name, back, "Back to workout", if (done) "${dayTitle(date)}, complete" else dayTitle(date)) {
            if (RestTimer.tucked) IconBtn(Ico.Hourglass, "Show the rest timer", Accent) { RestTimer.reveal() }
            IconBtn(Ico.Info, "Exercise details") { panel = Open.Info }
        }
        Segments(listOf("Track", "History", "Graph"), tab) { tab = it }
    }, rest = true) {
        Arriving(tab, Modifier.fillMaxSize()) { when (tab) {
            0 -> TrackTab(dao, all, mine, lift, date.toString(), won, saved.increment ?: t.increment, rest, slots, saved, open) { panel = it }
            1 -> HistoryTab(dao, all, mine, won, saved.increment ?: t.increment)
            else -> GraphTab(all, won, mine, movements, { s, role -> keep { tag(dao, s, role) } }, Metric.entries.firstOrNull { it.name == saved.graph } ?: Metric.E1rm)
        } }
    }
    when (panel) {
        Open.Rest -> RestPanel(rest, plainName(lift.name), { scope.launch { dao.saveExercise(saved.copy(rest = it)) } }) { panel = Open.None }
        Open.Records -> RecordsPanel(mine) { panel = Open.None }
        Open.Info -> InfoPanel(dao, all, saved, { panel = Open.None }, back)
        Open.Muscles -> MusclesPanel(dao, lift.name, categoryOf(lift.category, lift.name)) { panel = Open.None }
        Open.None -> {}
    }
}

/** One thing to open for this exercise. */
@Composable
private fun RowScope.Act(icon: Ico, label: String, said: String, tap: () -> Unit) = Column(Modifier.weight(1f).clip(SmallShape).background(FieldBg).clickable(role = Role.Button, onClick = tap).semantics(mergeDescendants = true) { contentDescription = said }
    .padding(vertical = 8.dp, horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
    Icon24(icon, null, Ink, 19.dp)
    Text(label, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** "185 lbs × 8", or only the reps when nothing was added to your own weight. */
fun liftText(s: SetEntry): String = if (s.weight > 0) "${fmt(s.weight)} lbs × ${s.reps}" else plural(s.reps, "rep")

/** What the exercise works, on the same body as everywhere else, and where you stand with it. Warm-ups don't count for any of these. */
@Composable
private fun ExerciseHead(lift: Lift, date: String, mine: List<SetEntry>, last: List<SetEntry>, rest: Int, small: Boolean, turn: () -> Unit, show: (Open) -> Unit, plates: () -> Unit) {
    val works = musclesOf(lift.name, categoryOf(lift.category, lift.name))
    val counted = remember(mine) { mine.filter { it.counts } }
    val heavy = compareBy<SetEntry>({ it.weight }, { it.reps })
    val best = remember(counted) { counted.maxWithOrNull(heavy) }
    val strongest = remember(counted) { counted.filter { it.weight > 0 }.maxByOrNull { it.e1rm } }
    val worked = remember(last) { last.filter { it.counts }.sortedBy { it.id } }
    val before = worked.firstOrNull()
    val main = works.primary.joinToString { it.label }.ifEmpty { categoryOf(lift.category, lift.name) }
    fun oneMax(s: SetEntry) = "${if (s.rough) "≈ " else ""}${Math.round(s.e1rm)} lbs"
    val folds = mine.any { it.date == date }
    val figure by animateDpAsState(if (small) 62.dp else 112.dp, gently(), label = "figure"); val turned by animateFloatAsState(if (small) 0f else 180f, gently(), label = "chevron")
    // Once there are sets, they're what you came for. This makes room for them, and one tap brings it all back. It's one layout whose parts grow, so nothing is swapped.
    Column(Modifier.fillMaxWidth().card().then(if (small) Modifier.clickable(role = Role.Button, onClick = turn) else Modifier).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            MiniBody(workedColors(works), figure, if (small) Modifier else Modifier.clip(SmallShape).clickable(role = Role.Button, onClickLabel = "Change the muscles") { show(Open.Muscles) })
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(main, Modifier.weight(1f), color = Ink, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (folds) Box(Modifier.size(34.dp).clip(CircleShape).then(if (small) Modifier else Modifier.clickable(role = Role.Button, onClick = turn)), contentAlignment = Alignment.Center) { Box(Modifier.rotate(turned)) { Icon24(Ico.Down, if (small) "Show more" else "Show less", Muted, 20.dp) } }
                }
                Unfold(small, gap = 2.dp) {
                    if (before != null) Text("Last ${setsText(worked)}", color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (best != null) Text("Best ${liftText(best)}" + (strongest?.let { ", 1RM ${oneMax(it)}" } ?: ""), color = Muted, fontSize = 13.sp, lineHeight = 17.sp)
                }
                Unfold(!small, gap = 5.dp) {
                    if (works.secondary.isNotEmpty()) Text("Helped by ${(works.secondary - works.primary).joinToString { it.label.lowercase() }}", color = Muted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (best == null) Text("Your last, best and estimated one-rep max show here after the first workout.", color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
                    else {
                        if (before != null) Fact("Last, ${dayTitle(LocalDate.parse(before.date)).substringAfter(", ")}", setsText(worked))
                        Fact("Best", liftText(best))
                        if (strongest != null) Fact("Est. 1RM", oneMax(strongest))
                    }
                }
            }
        }
        Unfold(!small) { Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Act(Ico.Clock, "Rest ${mmss(rest * 1000L)}", "Rest timer") { show(Open.Rest) }
            Act(Ico.Trophy, "Records", "Personal records") { show(Open.Records) }
            Act(Ico.Dumbbell, "Plates", "Plate calculator") { plates() }
            Act(Ico.Person, "Muscles", "Muscles worked") { show(Open.Muscles) }
        } }
    }
}

@Composable
private fun TrackTab(dao: SetDao, all: List<SetEntry>, mine: List<SetEntry>, lift: Lift, date: String, won: Set<Long>,
    increment: Double, rest: Int, slots: List<Slot>, saved: Exercise, open: (String) -> Unit, show: (Open) -> Unit) {
    val scope = rememberCoroutineScope()
    val p = prefs(LocalContext.current)
    // "off", "rpe" or "rir", from the settings
    val effort = p.getString("effort", "off") ?: "off"
    val today = mine.filter { it.date == date }.sortedBy { it.id }
    // With a tag, a tired set is compared with other tired ones
    val role = remember(all, date) { roleOn(date, lift.name, all) }
    val last = remember(mine, date, role) { previousSets(mine, lift.name, date, role) }
    var tagging by remember { mutableStateOf(false) }
    val tip = remember(last, saved, increment, mine) { if (!p.getBoolean("next_target", true)) null else usualRange(mine).let { (low, high) -> nextTarget(last, saved.repLow ?: low, maxOf(saved.repHigh ?: high, saved.repLow ?: low), increment) } }
    var plates by remember { mutableStateOf(false) }
    var headOpen by rememberSaveable(lift.name, date) { mutableStateOf<Boolean?>(null) }
    // Start from the next planned set, then the last one logged today, then the previous workout
    val start = today.firstOrNull { !it.done && it.reps > 0 } ?: today.lastOrNull { it.reps > 0 } ?: last.firstOrNull { !it.warmup } ?: last.firstOrNull()
    var weight by rememberSaveable(lift.name, date) { mutableStateOf(start?.let { fmt(it.weight) }.orEmpty()) }
    var reps by rememberSaveable(lift.name, date) { mutableStateOf(start?.reps?.toString().orEmpty()) }
    var selectedId by rememberSaveable(lift.name, date) { mutableStateOf<Long?>(null) }
    var rpe by rememberSaveable(lift.name, date) { mutableStateOf<Double?>(null) }
    var warm by rememberSaveable(lift.name, date) { mutableStateOf(false) }
    var commenting by remember { mutableStateOf<SetEntry?>(null) }
    val selected = today.firstOrNull { it.id == selectedId }
    val w = if (weight.isBlank()) 0.0 else weight.replace(',', '.').toDoubleOrNull()
    val r = reps.toIntOrNull()
    val valid = w != null && w >= 0 && r != null && r > 0
    val haptics = LocalHapticFeedback.current
    val group = slots.firstOrNull { it.key == lift.name }?.superset ?: 0
    val partners = if (group == 0) emptyList() else slots.filter { it.superset == group }.map { it.key }

    /** After a finished set: move to the next exercise of a superset, and rest once the round is complete. */
    fun finished(saved: Boolean) {
        val at = partners.indexOf(lift.name)
        val order = if (at < 0) emptyList() else partners.drop(at + 1) + partners.take(at)
        fun waiting(name: String) = all.any { it.date == date && it.exercise == name && !it.done }
        val next = order.firstOrNull { waiting(it) } ?: order.firstOrNull()?.takeIf { saved }
        val roundDone = next == null || partners.indexOf(next) <= at
        if (roundDone && p.getBoolean("rest_auto", true)) RestTimer.start(rest, plainName(lift.name))
        if (next != null) open(next)
    }

    Column(Modifier.fillMaxSize().pageScroll().padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (partners.size > 1) Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Superset ${supersetLetter(group)}", color = supersetColor(group), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                partners.forEach { name ->
                    val here = name == lift.name
                    Box(Modifier.weight(1f).fillMaxHeight().clip(SmallShape).background(if (here) Pick else FieldBg)
                        .border(1.dp, supersetColor(group), SmallShape).clickable(enabled = !here) { open(name) }.padding(horizontal = 8.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center) {
                        Text(plainName(name), color = if (here) textOn(Pick) else Ink, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
            }
        }
        ExerciseHead(lift, date, mine, last, rest, !(headOpen ?: today.isEmpty()), { headOpen = !(headOpen ?: today.isEmpty()) }, show) { plates = true }
        Column(Modifier.card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Stepper("Weight (lbs)", weight, { weight = it }, KeyboardType.Decimal) { up ->
                weight = fmt(((w ?: 0.0) + if (up) increment else -increment).coerceAtLeast(0.0))
            }
            Stepper("Reps", reps, { reps = it }, KeyboardType.Number) { up -> reps = "${((r ?: 0) + if (up) 1 else -1).coerceAtLeast(0)}" }
            if (effort != "off") EffortPick(rpe, effort == "rir", Modifier.fillMaxWidth(), titled = false) { rpe = it }
            // Three of the same height and shape, and the one you need most a little wider
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WarmButton(warm, Modifier.weight(1f)) { warm = !warm }
                MainButton(if (selected != null) "Update" else "Save", Modifier.weight(1.3f).heightIn(min = 48.dp), if (Look.now.signature) Teal else Accent, valid) {
                    val target = selected
                    val newWeight = w ?: 0.0
                    val newReps = r ?: 0
                    val rated = rpe; val warming = warm
                    scope.launch {
                        if (target != null) dao.update(target.copy(weight = newWeight, reps = newReps, rpe = if (effort == "off") target.rpe else rated, warmup = warming))
                        else {
                            val slot = today.firstOrNull()
                            val position = slot?.position ?: ((all.filter { it.date == date }.maxOfOrNull { it.position } ?: 0) + 1)
                            dao.insert(listOf(SetEntry(date = date, exercise = lift.name, category = lift.category, weight = newWeight,
                                reps = newReps, position = position, superset = slot?.superset ?: 0, at = setTime(date), rpe = rated.takeIf { effort != "off" }, warmup = warming,
                                sessionRole = slot?.sessionRole ?: SessionRole.NONE, roleFrom = slot?.roleFrom ?: RoleFrom.AUTO)))
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            finished(saved = true)
                        }
                    }
                    selectedId = null
                    rpe = null
                }
                if (selected != null) QuietButton("Delete", Modifier.weight(1f).heightIn(min = 48.dp), Red) { selectedId = null; deleteSet(dao, selected) }
                else QuietButton("Clear", Modifier.weight(1f).heightIn(min = 48.dp)) { weight = ""; reps = "" }
            }
        }
        if (tip != null && today.none { it.done && !it.warmup }) Row(Modifier.fillMaxWidth().card().padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Try ${if (tip.weight > 0) "${fmt(tip.weight)} lbs × " else ""}${tip.reps}${if (tip.sets > 1) ", ${tip.sets} sets" else ""}", color = Teal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(tip.why, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
            }
            // Only fills in the fields. Saving is still up to you.
            QuietButton("Use") { weight = fmt(tip.weight); reps = "${tip.reps}"; warm = false }
        }
        if (role != SessionRole.NONE && today.any { it.roleFrom != RoleFrom.AUTO || it.sessionRole.tired }) TagChip(role, today.any { it.sessionRole != role }) { tagging = true }
        if (today.isEmpty()) Text("No sets yet. Enter weight and reps, then tap Save.", color = Muted, fontSize = 14.sp)
        else Column(Modifier.card()) {
            val numbers = setNumbers(today)
            fun arrange(order: List<SetEntry>) {
                // What's selected goes along with its set
                selectedId = selectedId?.let { id -> order.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { order.map { s -> s.id }.sorted()[it] } }
                keep { dao.arrangeSets(date, order.map { it.id }) }
            }
            fun step(set: SetEntry, by: Int) { val i = today.indexOfFirst { it.id == set.id }; if (i >= 0 && i + by in today.indices) arrange(today.toMutableList().apply { add(i + by, removeAt(i)) }) }
            ReorderColumn(today, { it.id }, { arrange(it) }, hold = true) { set, handle ->
                val i = today.indexOfFirst { it.id == set.id }.coerceAtLeast(0)
                SwipeAway("set ${numbers.getOrElse(i) { "" }}", delete = { if (selectedId == set.id) selectedId = null; deleteSet(dao, set) }) { SetRow(set, numbers.getOrElse(i) { "" }, set.id in won, set.id == selectedId, handle, effort == "rir", if (i > 0) ({ step(set, -1) }) else null, if (i < today.lastIndex) ({ step(set, 1) }) else null,
                    { commenting = set }, { keep { dao.update(set.copy(warmup = !set.warmup)) }; if (set.id == selectedId) warm = !set.warmup }, {
                        if (selectedId == set.id) selectedId = null
                        else { selectedId = set.id; weight = fmt(set.weight); reps = "${set.reps}"; rpe = set.rpe; warm = set.warmup }
                    }) {
                    scope.launch {
                        dao.update(set.copy(done = !set.done, at = if (set.done) null else setTime(date)))
                        if (!set.done) { haptics.performHapticFeedback(HapticFeedbackType.Confirm); finished(saved = false) }
                    }
                } }
            }
        }
        val hints = listOfNotNull(if (today.size > 1) "Hold a set to move it, swipe it left to delete it." else "Swipe a set left to delete it.", if (today.any { it.warmup }) "Warm-ups (W) don't count toward records or volume." else null, if (today.any { !it.done }) "Tick a set once it's done, or it isn't counted." else null)
        if (hints.isNotEmpty()) Caption(hints.joinToString(" "))
    }
    if (tagging && today.isNotEmpty()) TagPanel(lift.name, role, { tagging = false }) { r -> keep { tag(dao, Session(today.first().exercise, today), r) } }
    if (plates) Panel("Plate Calculator", { plates = false }) { PlatesPlace(w?.takeIf { it > 0 } ?: 45.0) }
    commenting?.let { set ->
        NamePanel("Set comment", "Comment", set.notes, allowBlank = true, close = { commenting = null }) { text ->
            commenting = null
            scope.launch { dao.update(set.copy(notes = text)) }
        }
    }
}

/** Takes a set out, with a way back to exactly where it was. */
private fun deleteSet(dao: SetDao, set: SetEntry) { keep { dao.delete(listOf(set)) }; Undo.offer("Deleted ${liftText(set)}") { dao.insert(listOf(set)) } }

/** Marks what's in the fields as a warm-up. As tall and as round as the buttons next to it. */
@Composable
private fun WarmButton(on: Boolean, modifier: Modifier, turn: () -> Unit) {
    val plain = !Look.now.glass && !Look.now.you
    val fill = if (plain) Pick else Accent.copy(alpha = 0.22f); val words = if (plain) textOn(Pick) else Accent
    Box(modifier.heightIn(min = 48.dp).clip(ButtonShape).background(smooth(if (on) fill else if (plain) FieldBg else Ink.copy(alpha = if (Look.now.dark) 0.11f else 0.07f))).then(if (plain) Modifier.border(1.dp, smooth(if (on) Pick else Line), ButtonShape) else Modifier)
        .toggleable(on, role = Role.Checkbox) { turn() }.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text("Warm-up", color = smooth(if (on) words else Ink), fontSize = fontSp(14, 15), fontWeight = if (Look.now.glass) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}

/** A set you're working on. Tick it off, tap its number to make it a warm-up, tap it to change it, and hold it to move it. What's needed less often is only there while it's open. */
@Composable
private fun SetRow(set: SetEntry, number: String, pr: Boolean, chosen: Boolean, handle: Modifier, inReserve: Boolean, up: (() -> Unit)?, down: (() -> Unit)?, comment: () -> Unit, warm: () -> Unit, tap: () -> Unit, tick: () -> Unit) {
    Column(handle.fillMaxWidth().padding(3.dp).clip(SmallShape).background(smooth(if (chosen) (if (Look.now.glass) Ink.copy(alpha = 0.06f) else AccentDeep) else AccentDeep.copy(alpha = 0f)))) {
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(SmallShape).clickable(role = Role.Button, onClickLabel = if (set.warmup) "Make it a set that counts" else "Make it a warm-up", onClick = warm), contentAlignment = Alignment.Center) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(if (set.warmup && Look.now.signature) Gold.copy(alpha = 0.18f) else FieldBg).border(1.dp, if (set.warmup && Look.now.signature) Gold else Line, CircleShape), contentAlignment = Alignment.Center) {
                    Text(number, color = if (set.warmup) Gold else Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Column(Modifier.weight(1f).heightIn(min = 50.dp).clip(SmallShape).clickable(onClickLabel = "Select set to edit", onClick = tap).padding(horizontal = 4.dp, vertical = 5.dp), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(liftText(set), color = if (set.done) Ink else Muted, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    if (pr) Icon24(Ico.Trophy, "Personal record", Gold, 18.dp)
                }
                set.rpe?.let { Text(effortText(it, inReserve), color = Violet, fontSize = 12.sp) }
                if (set.notes.isNotBlank()) Text(set.notes, color = Muted, fontSize = 13.sp, lineHeight = 17.sp)
            }
            Box(Modifier.size(48.dp).padding(3.dp).clip(SmallShape).clickable(onClickLabel = if (set.done) "Mark not done" else "Mark done", role = Role.Checkbox, onClick = tick), contentAlignment = Alignment.Center) { Tick(set.done) }
        }
        Unfold(chosen) { Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton(if (set.notes.isBlank()) "Comment" else "Edit Comment", Modifier.weight(2.2f).heightIn(min = 48.dp), onClick = comment)
            for ((icon, said, go) in listOf(Triple(Ico.Up, "Move up", up), Triple(Ico.Down, "Move down", down))) QuietSign(icon, said, Modifier.weight(1f), go != null) { go?.invoke() }
        } }
    }
}

/** One set in fixed columns, so weights, reps and trophies line up on every screen. */
@Composable
fun SetLine(set: SetEntry, pr: Boolean, number: String? = null) {
    val color = if (set.done) Ink else Muted
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
            if (number != null) Text(number, Modifier.width(22.dp), color = if (set.warmup) Gold else Muted, fontSize = 15.sp, fontWeight = if (set.warmup) FontWeight.SemiBold else FontWeight.Normal, textAlign = TextAlign.Center)
            Box(Modifier.width(30.dp), contentAlignment = Alignment.Center) { if (pr) Icon24(Ico.Trophy, "Personal record", Gold, 20.dp) }
            Text(fmt(set.weight), Modifier.weight(1f), color = color, fontSize = 17.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
            Text("lbs", Modifier.width(34.dp).padding(start = 5.dp), color = Muted, fontSize = 13.sp)
            Text("${set.reps}", Modifier.width(42.dp), color = color, fontSize = 17.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
            Text("reps", Modifier.width(42.dp).padding(start = 5.dp), color = Muted, fontSize = 13.sp)
        }
        // Both under the numbers they belong to, and not under the count
        set.rpe?.let { Text(effortText(it, prefs(LocalContext.current).getString("effort", "off") == "rir"), Modifier.fillMaxWidth().padding(end = 5.dp, bottom = 4.dp), color = Violet, fontSize = 12.sp, textAlign = TextAlign.End) }
        if (set.notes.isNotBlank()) Text(set.notes, Modifier.padding(start = if (number != null) 28.dp else 0.dp, bottom = 8.dp), color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun HistoryTab(dao: SetDao, all: List<SetEntry>, mine: List<SetEntry>, won: Set<Long>, increment: Double) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf<SetEntry?>(null) }
    var editing by remember { mutableStateOf<SetEntry?>(null) }
    val days = remember(mine) { mine.filter { it.done }.groupBy { it.date }.toList().sortedByDescending { it.first } }
    if (days.isEmpty()) { Text("No history for this exercise yet.", Modifier.padding(top = pagePad.top).padding(vertical = 24.dp), color = Muted); return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = pagePad.top + 12.dp, bottom = pagePad.bottom + 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(days) { (date, sets) ->
            Column(Modifier.fillMaxWidth().card().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(dayTitle(LocalDate.parse(date)), Modifier.weight(1f), color = Pink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    if (sets.any { it.sessionRole.tired }) TagChip(SessionRole.SECONDARY, sets.any { !it.sessionRole.tired })
                }
                val work = sets.filter { !it.warmup }
                Text(if (work.isEmpty()) "Only warm-ups" else "%,d lbs volume, %d reps".format(volume(work).toLong(), work.sumOf { it.reps }) + if (work.size < sets.size) ", plus ${plural(sets.size - work.size, "warm-up")}" else "", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(4.dp))
                val inOrder = sets.sortedBy { it.id }; val numbers = setNumbers(inOrder)
                inOrder.forEachIndexed { i, set ->
                    Box(Modifier.clip(SmallShape).clickable(onClickLabel = "Set details") { chosen = set }.heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
                        SetLine(set, set.id in won, numbers[i])
                    }
                }
            }
        }
    }
    chosen?.let { set ->
        SetPanel(set, set.id in won, { chosen = null }, { chosen = null; editing = set }) {
            chosen = null
            scope.launch { dao.insert(listOf(copyToToday(set, all, LocalDate.now()))) }
            toast(context, "Copied to today. Tick it off when it's done.")
        }
    }
    editing?.let { set -> EditSetPanel(set, increment, { editing = null }) { scope.launch { dao.update(it) } } }
}

/** A planned copy at the end of today's workout, or next to today's other sets of the same exercise. */
fun copyToToday(set: SetEntry, all: List<SetEntry>, today: LocalDate): SetEntry {
    val day = all.filter { it.date == today.toString() }
    val same = day.firstOrNull { it.exercise == set.exercise }
    return set.copy(id = 0, date = today.toString(), notes = "", done = false, rpe = null, rawName = null, at = null, sessionRole = (same ?: set.keptTag()).sessionRole, roleFrom = (same ?: set).roleFrom,
        position = same?.position ?: ((day.maxOfOrNull { it.position } ?: 0) + 1), superset = same?.superset ?: 0)
}

@Composable
private fun SetPanel(set: SetEntry, pr: Boolean, close: () -> Unit, edit: () -> Unit, copy: () -> Unit) {
    Panel(dayTitle(LocalDate.parse(set.date)), close, listOf("Edit Set" to edit, "Copy Set" to copy)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${fmt(set.weight)} lbs × ${set.reps}", Modifier.weight(1f), color = Ink, fontSize = 27.sp, fontWeight = FontWeight.SemiBold)
            if (pr) Icon24(Ico.Trophy, "Personal record", Gold, 26.dp)
        }
        Rule()
        Fact("Estimated 1RM", e1rmText(set))
        if (set.rough) Text(ROUGH_NOTE, color = Gold, fontSize = 13.sp)
        Fact("Total Volume", "%,.0f lbs".format(set.weight * set.reps))
        if (set.notes.isNotBlank()) Text(set.notes, color = Muted, fontSize = 15.sp)
    }
}

@Composable
private fun EditSetPanel(set: SetEntry, increment: Double, close: () -> Unit, save: (SetEntry) -> Unit) {
    var weight by remember { mutableStateOf(fmt(set.weight)) }
    var reps by remember { mutableStateOf("${set.reps}") }
    var notes by remember { mutableStateOf(set.notes) }
    var rpe by remember { mutableStateOf(set.rpe) }; var warm by remember { mutableStateOf(set.warmup) }
    val effort = prefs(LocalContext.current).getString("effort", "off")
    val w = weight.replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }
    val r = reps.toIntOrNull()?.takeIf { it > 0 }
    Panel("Edit Set", close, listOf("Cancel" to close, "Save" to if (w == null || r == null) null else ({
        save(set.copy(weight = w, reps = r, notes = notes.trim(), rpe = rpe, warmup = warm))
        close()
    }))) {
        Text("${plainName(set.exercise)}, ${dayTitle(LocalDate.parse(set.date))}", color = Muted, fontSize = 14.sp)
        Stepper("Weight (lbs)", weight, { weight = it }, KeyboardType.Decimal) { up -> weight = fmt(((w ?: 0.0) + if (up) increment else -increment).coerceAtLeast(0.0)) }
        Stepper("Reps", reps, { reps = it }, KeyboardType.Number) { up -> reps = "${((r ?: 0) + if (up) 1 else -1).coerceAtLeast(1)}" }
        if (effort != "off" || rpe != null) EffortPick(rpe, effort == "rir") { rpe = it }
        CheckRow("Warm-up", warm) { warm = it }
        Entry(notes, { notes = it }, "Comment", singleLine = false)
    }
}

/** From 1 to 10, in halves where it matters. */
@Composable
private fun EffortPick(rpe: Double?, inReserve: Boolean, modifier: Modifier = Modifier, titled: Boolean = true, pick: (Double?) -> Unit) = Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (titled) Text(if (inReserve) "Reps in reserve" else "RPE", color = Muted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    val shown = if (inReserve) listOf(5.0, 6.0, 7.0, 8.0, 9.0, 10.0) else listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 7.5, 8.0, 8.5, 9.0, 9.5, 10.0)
    Picker(listOf(if (titled) "Not rated" else if (inReserve) "RIR not rated" else "RPE not rated") + shown.map { if (inReserve) "${fmt(10 - it)} left in the tank" else "RPE ${fmt(it)}" }, rpe?.let { x -> shown.indexOfFirst { it >= x } + 1 } ?: 0) { pick(if (it == 0) null else shown[it - 1]) }
}

private val fullDate = java.time.format.DateTimeFormatter.ofPattern("EEEE, MMM d yyyy")

/** Everything done on one day, opened from the graph. The exercise the graph is about stands out, and its tag can be changed here too. */
@Composable
fun DayPanel(date: LocalDate, all: List<SetEntry>, won: Set<Long>, viewing: String?, movements: Movements, retag: (Session, SessionRole) -> Unit, close: () -> Unit) {
    var tagging by remember { mutableStateOf<Session?>(null) }
    val day = all.filter { it.date == date.toString() && it.done }
    Panel(date.format(fullDate), close) {
        val exercises = sessions(day)
        Text("${exercises.size} ${if (exercises.size == 1) "exercise" else "exercises"}, ${plural(day.count { !it.warmup }, "set")}, %,.0f lbs volume".format(volume(day)), color = Muted, fontSize = 14.sp)
        exercises.forEach { s ->
            val here = s.name == viewing
            Column(if (!here) Modifier else Modifier.clip(SmallShape).background(Pink.copy(alpha = 0.12f)).border(1.5.dp, Pink, SmallShape).padding(horizontal = 10.dp, vertical = 9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.name, Modifier.weight(1f), color = Ink, fontSize = 16.sp, fontWeight = if (here) FontWeight.SemiBold else FontWeight.Medium)
                    if (here) Text("Viewing", Modifier.background(Pink, SmallShape).padding(horizontal = 8.dp, vertical = 2.dp), color = textOn(Pink), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                if (showsRole(s, movements)) TagChip(s.role, s.mixed) { tagging = s }
                Box(Modifier.padding(top = 5.dp, bottom = 2.dp).fillMaxWidth().height(2.dp).background(groupColor(categoryOf(s.sets.first().category, s.name))))
                setNumbers(s.sets).let { numbers -> s.sets.forEachIndexed { i, set -> SetLine(set, set.id in won, numbers[i]) } }
            }
        }
    }
    tagging?.let { s -> TagPanel(s.name, if (s.mixed) null else s.role, { tagging = null }) { retag(s, it) } }
}

@Composable
private fun RecordsPanel(mine: List<SetEntry>, close: () -> Unit) {
    // Two kinds of records only for an exercise that was done both ways
    val both = mine.any { it.counts && it.sessionRole.tired } && mine.any { it.counts && !it.sessionRole.tired }
    var tired by remember { mutableStateOf(false) }
    val shown = remember(mine, tired) { if (both) mine.filter { it.sessionRole.tired == tired } else mine }
    val records = remember(shown) { repMaxes(shown) }
    Panel("Personal records", close) {
        if (both) { Segments(listOf("Fresh", "Done tired"), if (tired) 1 else 0, compact = true) { tired = it == 1 }; Caption(if (tired) "From sets tagged Secondary" else "From every set that isn't tagged Secondary") }
        if (records.isEmpty()) Text("Finish a set to start your records.", color = Muted)
        else {
            val best = shown.filter { it.counts }.maxByOrNull { it.e1rm }
            if (best != null) Fact("Estimated 1RM", "${e1rmText(best)}, from ${fmt(best.weight)} × ${best.reps}")
            Rule()
            records.forEach { r ->
                val color = if (r.own) Ink else Dim
                Row {
                    Text("${r.reps} RM", Modifier.width(64.dp), color = color, fontSize = 15.sp)
                    Text("${fmt(r.weight)} lbs", Modifier.weight(1f), color = color, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(dayTitle(LocalDate.parse(r.date)), color = if (r.own) Muted else Dim, fontSize = 13.sp)
                }
            }
            Text((if (records.any { !it.own }) "Dimmed records come from a set with more reps. " else "") + "Warm-ups don't count.", color = Muted, fontSize = 13.sp)
        }
    }
}

/** Everything that's kept about one exercise: notes, defaults, the muscles it works, its tags, and deleting it. Read first, and editable in place. */
@Composable
fun InfoPanel(dao: SetDao, all: List<SetEntry>, saved: Exercise, close: () -> Unit, gone: () -> Unit = {}) {
    val t = prefs(LocalContext.current).let { p -> targets(p, null) }
    val category = categoryOf(saved.category, saved.name)
    var editing by remember { mutableStateOf(false) }
    var mapping by remember { mutableStateOf(false) }; var deleting by remember { mutableStateOf(false) }; var clearing by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf(saved.notes) }
    var step by remember { mutableStateOf(saved.increment?.let { fmt(it) }.orEmpty()) }
    var rest by remember { mutableStateOf(saved.rest?.toString().orEmpty()) }
    var graph by remember { mutableIntStateOf(Metric.entries.indexOfFirst { it.name == saved.graph }.coerceAtLeast(0)) }
    var low by remember { mutableStateOf(saved.repLow?.toString().orEmpty()) }; var high by remember { mutableStateOf(saved.repHigh?.toString().orEmpty()) }
    if (mapping) { MusclesPanel(dao, saved.name, category) { mapping = false }; return }
    if (deleting) { DeleteExercisePanel(dao, all, saved.name, category, { deleting = false }) { close(); gone() }; return }
    val tagged = remember(all, saved.name) { taggedSets(all, saved.name) }
    if (clearing) { ConfirmPanel("Clear its tags?", "${plural(tagged.size, "set")} of ${saved.name} will have no tag. The sets themselves stay.", "Clear", { clearing = false }) { keep { clearTags(dao, tagged) } }; return }
    if (!editing) Panel(saved.name, close, listOf("Edit" to { editing = true }, "Close" to close)) {
        Text(saved.notes.ifBlank { "No notes yet." }, color = if (saved.notes.isBlank()) Muted else Ink, fontSize = 17.sp)
        val works = musclesOf(saved.name, category)
        Rule()
        Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(role = Role.Button, onClickLabel = "Change the muscles") { mapping = true }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Muscles worked", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(works.primary.joinToString { it.label }.ifEmpty { "Not known" } + if (works.secondary.isEmpty()) "" else ", with ${works.secondary.joinToString { it.label.lowercase() }}", color = Muted, fontSize = 15.sp, lineHeight = 20.sp)
            }
            MiniBody(workedColors(works), 56.dp)
        }
        Info("Weight increment", saved.increment?.let { "${fmt(it)} lbs" } ?: "${fmt(t.increment)} lbs (app default)")
        Info("Rest time", saved.rest?.let { "$it seconds" } ?: "${t.restSec} seconds (app default)")
        Info("Rep range", if (saved.repLow != null && saved.repHigh != null) "${saved.repLow} to ${saved.repHigh}, then more weight" else "Follows what you usually do")
        Info("Default graph", Metric.entries[graph].label)
        tagCount(all, saved.name)?.let { n -> Info("Main lift or done tired", n); QuietButton("Clear Its Tags", Modifier.fillMaxWidth()) { clearing = true } }
        Rule()
        ActionRow(Ico.Trash, "Delete Exercise", Red) { deleting = true }
    } else Panel(saved.name, close, listOf("Cancel" to { editing = false }, "Save" to {
        val new = saved.copy(notes = notes.trim(), increment = step.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 },
            rest = rest.toIntOrNull()?.takeIf { it > 0 }, graph = Metric.entries[graph].name, repLow = low.trim().toIntOrNull()?.takeIf { it in 1..50 }, repHigh = high.trim().toIntOrNull()?.takeIf { it in 1..100 && it >= (low.trim().toIntOrNull() ?: 1) })
        keep { dao.saveExercise(new) }
        close()
    })) {
        Entry(notes, { notes = it }, "Notes", singleLine = false)
        Entry(step, { step = it }, "Weight increment (lbs)", keyboard = KeyboardType.Decimal, placeholder = fmt(t.increment))
        Entry(rest, { rest = it }, "Rest time (seconds)", keyboard = KeyboardType.Number, placeholder = "${t.restSec}")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(low, { low = it }, "Reps from", Modifier.weight(1f), KeyboardType.Number); Entry(high, { high = it }, "Reps to", Modifier.weight(1f), KeyboardType.Number) }
        Text("The suggestion adds weight once every set reaches the top of the range.", color = Muted, fontSize = 13.sp)
        Text("Default graph", color = Muted, fontSize = 14.sp)
        Picker(Metric.entries.map { it.label }, graph) { graph = it }
    }
}

@Composable
private fun Info(label: String, value: String) {
    Rule()
    Column {
        Text(label, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = Muted, fontSize = 15.sp)
    }
}
