package com.example.fitdash

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * The cards the dashboard can have. The ids are kept in the settings and used by the widgets, so they never change. The first five have always been there, and
 * the others can be switched on.
 */
enum class DashCard(val id: Int, val title: String, val section: String) {
    STRENGTH(0, "Strength", "Fitness"), STEPS(1, "Steps", "Fitness"), SLEEP(2, "Sleep", "Fitness"), NUTRITION(3, "Nutrition", "Body & Nutrition"), WEIGHT(4, "Weight", "Body & Nutrition"),
    WATER(5, "Water", "Body & Nutrition"), MACROS(6, "Macros", "Body & Nutrition"), NUTRIENTS(7, "Micronutrients", "Body & Nutrition"), RECOVERY(8, "Recovery", "Fitness"), HABITS(9, "Habits", "Habits"), FASTING(10, "Fasting", "Habits");
    companion object { val usual = listOf(STRENGTH, STEPS, SLEEP, NUTRITION, WEIGHT); fun of(id: Int) = entries.firstOrNull { it.id == id } }
}

/** A preset only says which cards show and in what order. It never touches a goal or anything you logged. */
enum class DashPreset(val label: String, val about: String, val cards: List<DashCard>) {
    STANDARD("Standard", "The five that were always there", DashCard.usual), NUTRITION("Nutrition", "Food, macros and water first", listOf(DashCard.NUTRITION, DashCard.MACROS, DashCard.NUTRIENTS, DashCard.WATER, DashCard.WEIGHT, DashCard.STEPS)),
    STRENGTH("Strength", "Training and recovery", listOf(DashCard.STRENGTH, DashCard.RECOVERY, DashCard.SLEEP, DashCard.MACROS, DashCard.WEIGHT)), LOSING("Weight Loss", "Calories, steps and the scale", listOf(DashCard.NUTRITION, DashCard.WEIGHT, DashCard.STEPS, DashCard.WATER, DashCard.STRENGTH, DashCard.SLEEP)),
    BUILDING("Muscle Building", "Training, protein and sleep", listOf(DashCard.STRENGTH, DashCard.MACROS, DashCard.NUTRITION, DashCard.SLEEP, DashCard.RECOVERY, DashCard.WEIGHT)),
    HEALTH("General Health", "A bit of everything", listOf(DashCard.STEPS, DashCard.SLEEP, DashCard.RECOVERY, DashCard.NUTRITION, DashCard.WATER, DashCard.HABITS)), MINIMAL("Minimal", "Three cards", listOf(DashCard.STRENGTH, DashCard.NUTRITION, DashCard.STEPS))
}

fun readCards(text: String?): List<DashCard> = text?.split(",")?.mapNotNull { it.trim().toIntOrNull()?.let { id -> DashCard.of(id) } }?.distinct()?.takeIf { it.isNotEmpty() } ?: DashCard.usual
fun dashCards(c: Context) = readCards(prefs(c).getString("cards", null))
fun saveCards(c: Context, cards: List<DashCard>) = prefs(c).edit().putString("cards", cards.joinToString(",") { "${it.id}" }).apply()

@Composable
fun DashboardSettings(changed: () -> Unit) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(dashCards(context)) }
    fun save(next: List<DashCard>) { if (next.isEmpty()) return; on = next; saveCards(context, next); changed() }
    GroupTitle("Presets")
    Group {
        Chips(DashPreset.entries.map { it.label }, { DashPreset.entries[it].cards == on }) { save(DashPreset.entries[it].cards) }
        Caption(DashPreset.entries.firstOrNull { it.cards == on }?.about ?: "Your own arrangement. Presets only change which cards show, never your data.")
    }
    GroupTitle("Shown")
    Group {
        ReorderColumn(on, { it.id }, { save(it) }) { card, handle ->
            Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(card.title, Modifier.weight(1f), color = Ink, fontSize = 16.sp)
                if (on.size > 1) IconBtn(Ico.Close, "Hide ${card.title}", Muted) { save(on - card) }
                Box(handle.size(48.dp).semantics { contentDescription = "Drag to move ${card.title}" }, contentAlignment = Alignment.Center) { Icon24(Ico.Reorder, null, Muted) }
            }
        }
    }
    val hidden = DashCard.entries - on.toSet()
    if (hidden.isNotEmpty()) { GroupTitle("Hidden"); Group { hidden.forEach { card -> Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { Text(card.title, Modifier.weight(1f), color = Muted, fontSize = 16.sp); IconBtn(Ico.Plus, "Show ${card.title}", Accent) { save(on + card) } } } } }
    Caption("Tap the top of any card on the dashboard to make it small or large. It stays that way.")
}

/** What the newer cards show, read only for the ones that are on. */
class CardFacts(val water: Double, val waterGoal: Double, val entries: List<FoodLogEntry>, val goals: Map<Nutrient, NutrientGoal>, val daily: List<DailyMetric>, val fast: Fast?, val doses: Pair<Int, Int>)

@Composable
fun rememberCardFacts(on: List<DashCard>, today: LocalDate): CardFacts {
    val context = LocalContext.current
    val track = rememberTrack()
    val iso = "$today"
    val water by produce(DashCard.WATER in on, iso, emptyList<Tracked>()) { track.since(TrackKind.WATER, iso) }
    val food by produce(DashCard.NUTRIENTS in on, iso, emptyList<FoodLogEntry>()) { database(context).food().entries(iso) }
    val daily by produce(DashCard.RECOVERY in on || DashCard.HABITS in on, iso, emptyList<DailyMetric>()) { track.daily() }
    val fasts by produce(DashCard.FASTING in on, iso, emptyList<Fast>()) { track.fasts() }
    val meds by produce(DashCard.HABITS in on, iso, emptyList<Med>()) { track.meds() }
    val doses by produce(DashCard.HABITS in on, iso, emptyList<Tracked>()) { track.since(TrackKind.MED, iso) }
    val goals = remember(food) { nutrientGoals(context) }
    return CardFacts(water.filter { it.date == iso }.sumOf { it.value }, waterGoal(context), food, goals, daily, fasts.lastOrNull { it.end == null }, doses.count { it.date == iso } to meds.filter { it.active }.sumOf { it.minutes.size.coerceAtLeast(1) })
}

@Composable
private fun <T> produce(on: Boolean, key: Any, empty: T, flow: () -> kotlinx.coroutines.flow.Flow<T>): State<T> = remember(on, key) { if (on) flow() else kotlinx.coroutines.flow.flowOf(empty) }.collectAsState(empty)

/** Goals that are set and met, out of the ones the day's foods say something about. */
private fun nutrientScore(f: CardFacts): Pair<Int, Int> = nutrientTotals(f.entries).mapNotNull { (n, t) -> f.goals.getValue(n).takeIf { it.shown }?.met(t.value) }.let { l -> l.count { it } to l.size }

/** Value and share for the row of small rings at the top. */
fun glanceOf(card: DashCard, f: CardFacts, d: Day, t: Targets, c: Context): Pair<String, Float> = when (card) {
    DashCard.WATER -> waterText(c, f.water) to (f.water / f.waterGoal).toFloat(); DashCard.MACROS -> "${d.protein} g" to d.protein / t.protein.toFloat()
    DashCard.NUTRIENTS -> nutrientScore(f).let { (a, b) -> (if (b == 0) "–" else "$a/$b") to if (b == 0) 0f else a / b.toFloat() }
    DashCard.RECOVERY -> (d.recovery?.hrv?.let { "$it ms" } ?: d.recovery?.resting?.let { "$it bpm" } ?: "–") to (if (d.recovery == null) 0f else 1f)
    DashCard.HABITS -> f.doses.let { (a, b) -> if (b > 0) "$a/$b" to a / b.toFloat() else f.daily.any { it.date == "${LocalDate.now()}" && it.kind == TrackKind.MOOD }.let { (if (it) "Done" else "–") to if (it) 1f else 0f } }
    DashCard.FASTING -> f.fast?.let { x -> ((System.currentTimeMillis() - x.start) / 60_000).toInt().let { hm(it) to it / x.goal.toFloat() } } ?: ("–" to 0f)
    else -> "" to 0f
}

@Composable
fun ExtraCard(card: DashCard, f: CardFacts, d: Day, t: Targets, w: World, placed: (Int) -> Unit, fold: Fold?) {
    val context = LocalContext.current
    val today = LocalDate.now()
    when (card) {
        DashCard.WATER -> StatCard("Water", "${waterText(context, f.water)} / ${waterText(context, f.waterGoal)}", if (f.water >= f.waterGoal) "Target reached" else "${waterText(context, f.waterGoal - f.water)} to go", Blue, (4 * f.water / f.waterGoal).toFloat(), Glyph.Drop, null, placed, fold) {
            Chips(waterCups(context).map { "+ ${waterText(context, it)}" }) { i -> keep { addWater(context, waterCups(context)[i]) } }
            MainButton("Open Water", Modifier.fillMaxWidth()) { w.go(Place.WATER) }
        }
        DashCard.MACROS -> StatCard("Macros", "${d.protein} g / ${t.protein} g protein", "Carbs ${d.carbs} of ${t.carbs} g, fat ${d.fat} of ${t.fat} g", Pink, 4f * d.protein / t.protein, Glyph.Bolt, null, placed, fold) {
            MacroSection(d.protein.toDouble(), d.carbs.toDouble(), d.fat.toDouble(), t, wide = true)
            MainButton("What Fits Today", Modifier.fillMaxWidth()) { w.go(Place.FITS) }
        }
        DashCard.NUTRIENTS -> {
            val totals = remember(f.entries) { nutrientTotals(f.entries) }
            val (met, of) = nutrientScore(f)
            StatCard("Micronutrients", if (of == 0) "Nothing listed yet" else "$met of $of goals met", if (of == 0) "Foods from a database fill this in" else "From what today's foods list", Gold, if (of == 0) 0f else 4f * met / of, Glyph.Leaf, null, placed, fold) {
                f.goals.filter { it.value.shown && it.value.target != null }.keys.filter { it in totals }.take(6).forEach { n -> val x = totals.getValue(n); Fact(n.label, "${n.text(x.value)}, ${f.goals.getValue(n).text(n)}", when (f.goals.getValue(n).met(x.value)) { true -> Green; false -> if (f.goals.getValue(n).aim == Aim.MIN) Ink else Orange; null -> Ink }) }
                MainButton("Open Nutrients", Modifier.fillMaxWidth()) { w.go(Place.NUTRIENTS) }
            }
        }
        DashCard.RECOVERY -> {
            val by = remember(f.daily) { f.daily.groupBy { it.kind }.mapValues { (_, l) -> l.map { Point(LocalDate.parse(it.date), it.value) } } }
            val hrv = remember(by) { baseline(by[TrackKind.HRV].orEmpty(), today) }; val rest = remember(by) { baseline(by[TrackKind.RESTING].orEmpty(), today) }
            val load = remember(w.sets) { trainingLoad(w.sets, today, 1).last() }
            StatCard("Recovery", hrv?.let { "${it.latest.value.roundToInt()} ms HRV" } ?: rest?.let { "${it.latest.value.roundToInt()} bpm resting" } ?: if (d.sleepMin > 0) "${hm(d.sleepMin)} of sleep" else "No readings yet", loadWords(load.ratio), Violet,
                (hrv?.let { b -> b.usual?.let { (b.week / it).toFloat() } } ?: (d.sleepMin / t.sleepMin.toFloat())).coerceIn(0f, 1f) * 4, Glyph.Heart, null, placed, fold, way = if (hrv?.usual != null) "Ring: this week's HRV against your usual" else "Ring: last night's sleep against your goal") {
                hrv?.usual?.let { Fact("Usual HRV", "${it.roundToInt()} ms") }; rest?.let { Fact("Resting heart rate", "${it.latest.value.roundToInt()} bpm" + (it.usual?.let { u -> ", usually ${u.roundToInt()}" } ?: "")) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { MainButton("Load", Modifier.weight(1f)) { w.go(Place.LOAD) }; QuietButton("Heart", Modifier.weight(1f)) { w.go(Place.RECOVERY) } }
            }
        }
        DashCard.HABITS -> {
            val mine = f.daily.filter { it.date == "$today" }
            val mood = mine.firstOrNull { it.kind == TrackKind.MOOD }; val answers = mine.count { r -> CheckIn.entries.any { it.key == r.kind } }
            val (taken, planned) = f.doses
            val parts = listOfNotNull(mood != null, answers > 0, if (planned > 0) taken >= planned else null)
            StatCard("Habits", "${parts.count { it }} of ${parts.size} done today", mood?.let { "Mood: ${moods[it.value.roundToInt().coerceIn(1, 5) - 1]}" } ?: "No mood yet", Teal, 4f * parts.count { it } / parts.size, Glyph.Leaf, null, placed, fold) {
                Fact("Check-in", if (answers == 0) "Not yet" else "$answers answers"); if (planned > 0) Fact("Medication & supplements", "$taken of $planned")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { MainButton("Mood", Modifier.weight(1f)) { w.go(Place.MOOD) }; QuietButton("Check-in", Modifier.weight(1f)) { w.go(Place.CHECKIN) }; if (planned > 0) QuietButton("Doses", Modifier.weight(1f)) { w.go(Place.MEDS) } }
            }
        }
        DashCard.FASTING -> {
            val minute = rememberMinute()
            val gone = f.fast?.let { minute.let { _ -> ((System.currentTimeMillis() - it.start) / 60_000).toInt().coerceAtLeast(0) } }
            StatCard("Fasting", f.fast?.let { x -> if (gone!! < x.goal) "${hm(x.goal - gone)} to go" else "${hm(gone)}, goal reached" } ?: "Not fasting", f.fast?.let { "Until ${clockOf(it.start + it.goal * 60_000L)}" } ?: "Goal ${planName(planned(context))}", Gold, f.fast?.let { 4f * gone!! / it.goal } ?: 0f, Glyph.Clock, null, placed, fold) {
                if (f.fast == null) MainButton("Start Fasting", Modifier.fillMaxWidth()) { keep { startFast(context) } } else MainButton("End Fast", Modifier.fillMaxWidth()) { keep { endFast(context) } }
                QuietButton("Open Fasting", Modifier.fillMaxWidth()) { w.go(Place.FASTING) }
            }
        }
        else -> {}
    }
}

/** At the end of the dashboard in every template: the way to everything else. */
@Composable
fun TrackersCard(open: () -> Unit) = Row(Modifier.fillMaxWidth().card().tap(open).heightIn(min = 68.dp).padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    Icon24(Ico.SelectAll, null, Ink)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { Text("All Trackers", color = Ink, fontSize = 17.sp); Text("Water, muscles, programs, reports and more", color = Muted, fontSize = 13.sp) }
    Icon24(Ico.Right, null, Muted, 20.dp)
}
