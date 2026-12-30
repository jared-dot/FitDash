package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.roundToInt

/** What a list of sources can be about. The macros come first, because "where did my protein come from" is asked most. */
private class Source(val label: String, val text: (Double) -> String, val of: (FoodLogEntry) -> Double?)
private val macroSources = listOf(Source("Calories", { "${it.roundToInt()} kcal" }) { it.macros.kcal }, Source("Protein", { "${fmt(tenth(it))} g" }) { it.macros.protein }, Source("Carbs", { "${fmt(tenth(it))} g" }) { it.macros.carbs }, Source("Fat", { "${fmt(tenth(it))} g" }) { it.macros.fat })

// ---- In the diary ----

/** Water and caffeine on one line, because they belong to what you had that day. The numbers lead to everything about them, and the buttons add some. */
@Composable
fun DrinksStrip(date: LocalDate, w: World) {
    val context = LocalContext.current
    val track = rememberTrack()
    val iso = "$date"
    val water by remember(iso) { track.since(TrackKind.WATER, iso) }.collectAsState(emptyList())
    val caffeine by remember(iso) { track.since(TrackKind.CAFFEINE, iso) }.collectAsState(emptyList())
    val had = water.filter { it.date == iso }.sumOf { it.value }; val mg = caffeine.filter { it.date == iso }.sumOf { it.value }; val goal = waterGoal(context)
    val large = LocalDensity.current.fontScale > 1.15f
    @Composable fun Drink(name: String, color: Color, value: String, tint: Color, open: () -> Unit) = Column(Modifier.clip(SmallShape).clickable(onClickLabel = "Open $name", role = Role.Button, onClick = open).heightIn(min = 44.dp).padding(horizontal = 6.dp), verticalArrangement = Arrangement.Center) {
        Text(name, color = color, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1); Text(value, color = tint, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    @Composable fun Add(text: String, said: String, act: () -> Unit) = Text(text, Modifier.clip(ButtonShape).background(FieldBg).border(1.dp, Line, ButtonShape).semantics { contentDescription = said }.clickable(role = Role.Button, onClick = act).padding(horizontal = 9.dp, vertical = 9.dp), color = Ink, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    @Composable fun Water(modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.weight(1f)) { Drink("Water", Blue, waterShort(context, had, goal), if (had >= goal) Green else Ink) { w.go(Place.WATER) } }
        if (date <= LocalDate.now()) waterCups(context).take(2).forEach { ml -> Add("+${cupShort(context, ml)}", "Add ${waterText(context, ml)} of water") { keep { addWater(context, ml, date) } } }
    }
    var adding by remember { mutableStateOf(false) }
    @Composable fun Caffeine(modifier: Modifier = Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Drink("Caffeine", Gold, "${mg.roundToInt()} mg", if (mg > caffeineMost(context)) Orange else Ink) { w.go(Place.CAFFEINE) }
        if (date <= LocalDate.now()) IconBtn(Ico.Plus, "Add caffeine", Accent, Modifier.size(38.dp)) { adding = true }
    }
    Column(Modifier.fillMaxWidth().card()) {
        if (large) Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) { Water(Modifier.fillMaxWidth()); Caffeine() }
        else Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Water(Modifier.weight(1f)); Box(Modifier.padding(horizontal = 6.dp).width(1.dp).height(28.dp).background(Track)); Caffeine()
        }
        // How far the water is, along the bottom edge
        Box(Modifier.fillMaxWidth().height(3.dp).background(Track)) { Box(Modifier.fillMaxWidth((had / goal).toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(fillOf(if (had >= goal) Green else Blue))) }
    }
    if (adding) CaffeinePanel(date) { adding = false }
}

/** What a day looks like from outside: something logged, today with nothing yet, or empty. */
@Composable
private fun DayMark(logged: Boolean, now: Boolean, later: Boolean) {
    val fill = fillOf(Green); val ring = if (now) Accent else if (later) Track else Faint
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        if (logged) Box(Modifier.size(24.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) { Icon24(Ico.Check, null, textOn(fill), 15.dp, pen = 2.6f) }
        else androidx.compose.foundation.Canvas(Modifier.size(23.dp)) { drawCircle(ring, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, pathEffect = if (now) PathEffect.dashPathEffect(floatArrayOf(1.5.dp.toPx(), 4.2.dp.toPx())) else null)) }
    }
}

/** The week around a day at a glance: a check where something is logged, a dotted circle for today until it has something, and an empty one for the rest. A tap opens the day. */
@Composable
fun WeekStrip(date: LocalDate, logged: Set<String>, open: (LocalDate) -> Unit) {
    val today = LocalDate.now(); val monday = startOfWeek(date)
    Row(Modifier.fillMaxWidth().card().padding(horizontal = 6.dp, vertical = 6.dp)) { (0L..6L).forEach { i ->
        val d = monday.plusDays(i); val has = "$d" in logged; val now = d == today; val later = d > today
        val said = "${d.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }}, " + if (has) "logged" else if (now) "today, nothing logged yet" else if (later) "still to come" else "nothing logged"
        Column(Modifier.weight(1f).clip(SmallShape).background(if (d == date) Accent.copy(alpha = 0.15f) else Color.Transparent).clickable(enabled = d < today.plusDays(8), role = Role.Button) { open(d) }.semantics { contentDescription = said; selected = d == date }.padding(vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("MTWTFSS"[i.toInt()].toString(), color = if (now) Accent else if (d == date) Ink else Muted, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = if (now || d == date) FontWeight.SemiBold else FontWeight.Medium)
            DayMark(has, now, later)
        }
    } }
}

// ---- Nutrition, the part next to the diary ----

/** The four ways to look at what you ate. */
enum class NutritionTab(val label: String) { CALORIES("Calories"), NUTRIENTS("Nutrients"), MACROS("Macros"), AI("AI Analysis") }

/** Which part of Nutrition is open, and whether it's about a day or a week. It's kept outside the page, because the cards in the diary lead straight to a part of it. */
object NutritionView { var tab by mutableStateOf(NutritionTab.CALORIES); var week by mutableStateOf(false) }

/** What you ate on a day or in a week. Everything is there on an empty day too, at zero, so nothing jumps when the first food comes in. */
@Composable
fun NutritionSection(w: World, date: LocalDate) {
    val context = LocalContext.current
    val foods = remember { database(context).food() }
    val tab = NutritionView.tab; val week = NutritionView.week
    val monday = startOfWeek(date)
    val month by remember(date) { foods.entriesBetween("${date.minusDays(36)}", "${monday.plusDays(6)}") }.collectAsState(emptyList())
    val goals = remember { nutrientGoals(context) }
    val days = if (week) (0L..6L).map { monday.plusDays(it) } else listOf(date)
    val entries = remember(month, date, week) { val shown = days.map { "$it" }.toSet(); month.filter { it.date in shown } }
    Segments(NutritionTab.entries.map { it.label }, tab.ordinal, compact = true) { NutritionView.tab = NutritionTab.entries[it] }
    when (tab) {
        NutritionTab.AI -> { w.desk?.let { CoachCard(it, listOf(Mode.Food), start = true) }; Caption("It looks at your foods, drinks, goals, weight trend, training and recovery together. The coach on Home is about your day and your week as a whole.") }
        NutritionTab.CALORIES -> CaloriesTab(w, entries, days, week)
        NutritionTab.MACROS -> MacrosTab(w, entries, days, week)
        NutritionTab.NUTRIENTS -> {
            NutrientsTab(w, entries, week, goals, month, date)
            if (!week && entries.isNotEmpty()) DietCheck(entries, foods, w)
            val patterns = remember(month, date) { lowPatterns(month.filter { it.date <= "$date" && it.date > "${date.minusDays(30)}" }.groupBy { it.date }, goals) }
            if (patterns.isNotEmpty()) Group {
                CardHead("Often Low in Your Diary", Orange)
                patterns.take(5).forEach { (n, x) -> Fact(n.label, "under 70% of your goal on ${x.first} of ${x.second} days") }
                Caption("This is a pattern in what you logged over 30 days. It isn't a diagnosis, and only a blood test can show a deficiency.")
            }
        }
    }
}

/** The letters under a chart of a week, with the average at the end when there is one. */
@Composable
private fun DayLetters(average: Boolean) = Row(Modifier.fillMaxWidth()) { ("MTWTFSS".map { "$it" } + if (average) listOf("Avg") else emptyList()).forEach { Text(it, Modifier.weight(1f), color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center) } }

private fun byDay(entries: List<FoodLogEntry>, days: List<LocalDate>): List<Macros?> = entries.groupBy { it.date }.let { all -> days.map { d -> all["$d"]?.map { it.macros }?.total() } }
private fun List<Macros?>.meanDay(): Macros = filterNotNull().let { l -> l.total() * (1.0 / l.size.coerceAtLeast(1)) }
private fun nothing(week: Boolean) = if (week) "Nothing logged this week." else "Nothing logged on this day."

/** How much of something came from each meal, in the order of the day. Only meals that have some. */
fun <T> mealShares(entries: List<FoodLogEntry>, order: List<T>, meal: (FoodLogEntry) -> T, value: (FoodLogEntry) -> Double?): List<Pair<T, Double>> =
    order.map { m -> m to entries.filter { meal(it) == m }.sumOf { value(it) ?: 0.0 } }.filter { it.second > 0 }

private fun shares(entries: List<FoodLogEntry>, s: Source) = mealShares(entries, Meals.and(entries.map { it.meal }), { it.meal }, s.of)
private fun percent(x: Double, of: Double) = "${(x / of.coerceAtLeast(1e-9) * 100).roundToInt()}%"

@Composable
private fun CaloriesTab(w: World, entries: List<FoodLogEntry>, days: List<LocalDate>, week: Boolean) {
    val each = remember(entries, days) { byDay(entries, days) }
    val sum = remember(entries) { entries.sumOf { it.macros.kcal } }
    Group {
        if (week) {
            val had = each.count { it != null }; val mean = each.meanDay().kcal; val gap = w.t.kcal.toDouble() * had - sum
            Big("%,d".format(mean.roundToInt()), "kcal a day on average")
            Bars(each.map { it?.kcal } + mean.takeIf { had > 0 }, Gold, w.t.kcal.toDouble(), "Calories each day of the week, then their average"); DayLetters(true)
            Rule()
            Fact(if (gap >= 0) "Under your goal so far" else "Over your goal so far", "%,d kcal".format(kotlin.math.abs(gap).roundToInt()), if (gap >= 0) Green else Orange)
            Fact("Goal", "%,d kcal a day".format(w.t.kcal))
            Caption(if (had == 0) nothing(true) else "Counts the ${plural(had, "day")} with something logged.")
        } else {
            Big("%,d".format(sum.roundToInt()), "of %,d kcal".format(w.t.kcal)); GoalBar(GoalProgress(sum, w.t.kcal), Gold)
            Rule()
            if (entries.isEmpty()) Caption(nothing(false)) else MealBars(entries, macroSources[0], Gold)
        }
    }
    if (entries.isNotEmpty()) Group { CardHead("Highest in Calories", Gold); Sources(entries, macroSources[0]) }
}

/** What share of the calories comes from protein, carbs and fat. */
private fun shares(m: Macros): List<Double> = listOf(m.protein * 4, m.carbs * 4, m.fat * 9).let { l -> l.sum().coerceAtLeast(1.0).let { all -> l.map { it / all } } }

@Composable
private fun MacrosTab(w: World, entries: List<FoodLogEntry>, days: List<LocalDate>, week: Boolean) {
    var macro by rememberSaveable { mutableIntStateOf(1) }
    val each = remember(entries, days) { byDay(entries, days) }
    val mean = each.meanDay(); val now = shares(mean); val goal = shares(Macros(0.0, w.t.protein.toDouble(), w.t.carbs.toDouble(), w.t.fat.toDouble()))
    val tints = listOf(Pink, Teal, Violet)
    val grams = listOf(mean.protein, mean.carbs, mean.fat)
    Group {
        if (week) { MacroBars(each + mean.takeIf { entries.isNotEmpty() }, tints.map { fillOf(it) }); DayLetters(true) }
        else Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
            Donut(now.mapIndexed { i, x -> x to fillOf(tints[i]) }, listOf("Protein", "Carbs", "Fat").mapIndexed { i, n -> "$n ${(now[i] * 100).roundToInt()}%" }.joinToString()) {
                Text("%,d".format(mean.kcal.roundToInt()), color = Ink, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold); Text("kcal", color = Muted, fontSize = 13.sp)
            }
        }
        Rule()
        // The legend is also what picks the macro that the card below is about
        Column {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) { Spacer(Modifier.weight(1f)); listOf(if (week) "Average" else "Eaten", "Goal").forEach { Text(it, Modifier.width(66.dp), color = Muted, fontSize = 13.sp, textAlign = TextAlign.End) } }
            macroSources.drop(1).forEachIndexed { i, s ->
                val on = macro == i + 1
                Row(Modifier.fillMaxWidth().clip(SmallShape).background(if (on) Ink.copy(alpha = 0.08f) else Color.Transparent).selectable(on, role = Role.Tab) { macro = i + 1 }.heightIn(min = 44.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(fillOf(tints[i]), CircleShape)); Text("${s.label} (${grams[i].roundToInt()} g)", Modifier.weight(1f).padding(start = 10.dp), color = Ink, fontSize = 15.sp)
                    Text("${(now[i] * 100).roundToInt()}%", Modifier.width(66.dp), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End); Text("${(goal[i] * 100).roundToInt()}%", Modifier.width(66.dp), color = Muted, fontSize = 15.sp, textAlign = TextAlign.End)
                }
            }
        }
        Caption(if (entries.isEmpty()) nothing(week) else "The share of your calories that comes from each.")
    }
    if (entries.isNotEmpty()) macroSources[macro].let { s -> Group { CardHead("${s.label} by Meal", tints[macro - 1]); MealBars(entries, s, tints[macro - 1]); Rule(); CardHead("Highest in ${s.label}", tints[macro - 1]); Sources(entries, s, tints[macro - 1]) } }
}

/** One bar for each meal that has some of it. */
@Composable
private fun MealBars(entries: List<FoodLogEntry>, s: Source, tint: Color) {
    val all = remember(entries, s.label) { shares(entries, s) }; val sum = all.sumOf { it.second }
    all.forEach { (m, x) -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) { Fact(m.name, "${s.text(x)}, ${percent(x, sum)}"); Bar((x / sum.coerceAtLeast(1e-9)).toFloat(), tint, Modifier.fillMaxWidth().height(4.dp)) } }
    if (all.isEmpty()) Caption("None of these foods has any.")
}

/** Shares of a whole as a ring. The names are always next to it, so no color has to speak for itself. With nothing in it, it's a quiet ring. */
@Composable
fun Donut(parts: List<Pair<Double, Color>>, said: String, modifier: Modifier = Modifier.size(164.dp), middle: @Composable ColumnScope.() -> Unit = {}) = Box(modifier.semantics { contentDescription = said }, contentAlignment = Alignment.Center) {
    val quiet = Track
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val pen = size.minDimension * 0.17f; val at = androidx.compose.ui.geometry.Offset(pen / 2, pen / 2); val box = androidx.compose.ui.geometry.Size(size.width - pen, size.height - pen)
        val real = parts.filter { it.first > 0 }; val sum = real.sumOf { it.first }
        if (sum <= 0) { drawArc(quiet, 0f, 360f, false, at, box, style = Stroke(pen)); return@Canvas }
        // The same gap between all of them, and none when there's only one
        val gap = if (real.size == 1) 0f else Math.toDegrees(2.5.dp.toPx() / (box.width / 2.0)).toFloat()
        var from = -90f
        real.forEach { (x, c) -> val sweep = (x / sum * 360).toFloat(); drawArc(c, from + gap / 2, (sweep - gap).coerceAtLeast(0.8f), false, at, box, style = Stroke(pen)); from += sweep }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, content = middle)
}

/** One bar a day, as high as its calories and split into the three macros. */
@Composable
private fun MacroBars(days: List<Macros?>, tints: List<Color>) {
    val quiet = Track
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(130.dp).semantics { contentDescription = "Macros each day of the week, then their average" }) {
        val most = days.mapNotNull { it?.fromMacros }.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val slot = size.width / days.size; val wide = slot * 0.62f
        days.forEachIndexed { i, m ->
            val x = slot * i + (slot - wide) / 2
            if (m == null || m.fromMacros <= 0) { drawCircle(quiet, 2.5.dp.toPx(), androidx.compose.ui.geometry.Offset(x + wide / 2, size.height - 3.dp.toPx())); return@forEachIndexed }
            var y = size.height
            // Carbs at the bottom, then fat, then protein on top
            listOf(1 to m.carbs * 4, 2 to m.fat * 9, 0 to m.protein * 4).forEach { (k, kcal) -> val h = (kcal / most * size.height).toFloat(); y -= h; drawRect(tints[k], androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Size(wide, (h - 1.dp.toPx()).coerceAtLeast(0f))) }
        }
    }
}

/** What a row of the table is about, and what its page needs to know. */
private class TableLine(val source: Source, val tint: Color, val value: Double, val goal: Double?, val goalText: String?, val short: (Double) -> String, val color: Color, val nutrient: Nutrient?, val total: NutrientTotal?)

/**
 * Every nutrient you track in one table: how much, how much you aim for, and what's left. All of them are always there, also at zero, and each opens the meals and
 * foods behind it. For a week it's the average of the days that have foods.
 */
@Composable
private fun NutrientsTab(w: World, entries: List<FoodLogEntry>, week: Boolean, goals: Map<Nutrient, NutrientGoal>, month: List<FoodLogEntry>, date: LocalDate) {
    val totals = remember(entries) { nutrientTotals(entries) }
    val had = remember(entries) { entries.map { it.date }.distinct().size.coerceAtLeast(1) }
    var open by remember { mutableStateOf<String?>(null) }
    val sum = remember(entries) { entries.map { it.macros }.total() * (1.0 / had) }
    fun macro(i: Int, value: Double, goal: Int, tint: Color) = macroSources[i].let { s -> TableLine(s, tint, value, goal.toDouble(), "$goal g", { "${it.roundToInt()}" }, tint, null, null) }
    fun one(n: Nutrient): TableLine {
        val x = totals[n]; val v = (x?.value ?: 0.0) / had; val goal = goals.getValue(n); val met = goal.met(v)
        return TableLine(Source(n.label, n::text) { it.nutrition[n] }, Gold, v, goal.target, goal.text(n), { n.text(it).removeSuffix(" ${n.unit}") }, if (x == null) Faint else if (met == false && goal.aim != Aim.MIN) Orange else if (met == true && goal.aim != Aim.MAX) Green else Gold, n, x)
    }
    // Each of the three macros comes with what belongs to it
    val shown = Nutrient.entries.filter { goals.getValue(it).shown }
    val rows = listOf(macro(1, sum.protein, w.t.protein, Pink), macro(2, sum.carbs, w.t.carbs, Teal)) + shown.filter { it.group == "Carbs" }.map(::one) + macro(3, sum.fat, w.t.fat, Violet) + shown.filter { it.group == "Fats" }.map(::one) + shown.filter { it.group != "Carbs" && it.group != "Fats" }.map(::one)
    Group {
        Row { Spacer(Modifier.weight(1f)); listOf(if (week) "Average" else "Total", "Goal", "Left").forEach { Text(it, Modifier.width(62.dp), color = Muted, fontSize = 13.sp, textAlign = TextAlign.End) } }
        Column { rows.forEach { x -> TableRow(x, x.nutrient?.unit ?: "g") { open = x.source.label } } }
    }
    Caption("Totals only add up what your foods list, so a real number can be higher. A gray 0 means none of them lists it." + if (totals.values.any { it.about }) " ≈ is partly an AI's estimate." else "")
    More("Nutrient Goals") { w.settings(SettingsPage.NUTRIENTS) }
    rows.firstOrNull { it.source.label == open }?.let { NutrientSheet(it, entries, week, month, date) { open = null } }
}

/** One nutrient: from which meals it came, from which foods, and how the last 30 days went. */
@Composable
private fun NutrientSheet(x: TableLine, entries: List<FoodLogEntry>, week: Boolean, month: List<FoodLogEntry>, date: LocalDate, close: () -> Unit) = Panel(x.source.label, close, sheet = true) {
    val s = x.source; val t = x.total
    val meals = remember(entries, s.label) { shares(entries, s) }; val sum = meals.sumOf { it.second }
    val tints = listOf(Gold, Teal, Violet, Blue, Pink, Orange, Green)
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        Donut(meals.mapIndexed { i, (_, v) -> v to fillOf(tints[i % tints.size]) }, if (meals.isEmpty()) "No meal has any" else meals.joinToString { (m, v) -> "${m.name} ${percent(v, sum)}" }) {
            Text((if (t?.about == true) "≈ " else "") + s.text(x.value), color = Ink, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold); Text(if (week) "a day" else "eaten", color = Muted, fontSize = 13.sp)
        }
    }
    if (x.goalText != null) Fact("Goal", x.goalText)
    meals.forEachIndexed { i, (m, v) -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(12.dp).background(fillOf(tints[i % tints.size]), CircleShape)); Text(m.name, Modifier.weight(1f).padding(horizontal = 10.dp), color = Ink, fontSize = 15.sp); Text("${s.text(v)}, ${percent(v, sum)}", color = Ink, fontSize = 14.sp) } }
    Rule()
    if (entries.isEmpty()) Caption(nothing(week)) else if (meals.isEmpty()) Caption(if (t == null && x.nutrient != null) "None of these foods lists it, so the real number isn't known." else "None of these foods has any.")
    else {
        CardHead("Highest in ${s.label}", x.tint); Sources(entries, s, x.tint)
        if (week) Caption("Meals and foods are for the whole week.")
        if (t != null && !t.whole) Caption("${t.known} of ${t.of} foods list it, so there's probably more.")
        if (t != null && t.guessed > 0) Caption("${percent(t.guessed, t.value)} of it was estimated by an AI, so treat it as approximate.")
    }
    val each = remember(month, s.label) { month.groupBy { it.date }.mapNotNull { (d, l) -> l.mapNotNull(s.of).takeIf { it.isNotEmpty() }?.let { LocalDate.parse(d) to it.sum() } }.toMap() }
    if (each.size > 1) { CardHead("Last 30 Days"); Bars((29 downTo 0).map { each[date.minusDays(it.toLong())] }, x.tint, x.goal, "${s.label} each day"); Caption("${s.text(each.values.average())} on an average day that lists it") }
}

@Composable
private fun TableRow(x: TableLine, unit: String, open: () -> Unit) = Column(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClickLabel = "Meals and foods with ${x.source.label}", role = Role.Button, onClick = open).heightIn(min = 48.dp).padding(vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
    val none = x.nutrient != null && x.total == null
    val left = x.goal?.let { it - x.value }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(x.source.label, Modifier.weight(1f), color = if (none) Muted else Ink, fontSize = 15.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text((if (x.total?.about == true) "≈ " else "") + x.short(x.value), Modifier.width(62.dp), color = if (none) Muted else Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, maxLines = 1)
        Text(x.goal?.let { x.short(it) } ?: "–", Modifier.width(62.dp), color = Muted, fontSize = 14.sp, textAlign = TextAlign.End, maxLines = 1)
        Text(left?.let { (if (it < 0) "−" else "") + x.short(kotlin.math.abs(it)) + " $unit" } ?: unit, Modifier.width(66.dp), color = Muted, fontSize = 14.sp, textAlign = TextAlign.End, maxLines = 1)
    }
    Bar(x.goal?.takeIf { it > 0 }?.let { (x.value / it).toFloat() } ?: 0f, x.color, Modifier.fillMaxWidth().height(4.dp))
}

/** The foods behind a number. A tap shows the diary entries. */
@Composable
private fun Sources(entries: List<FoodLogEntry>, s: Source, tint: Color = Gold) {
    val all = remember(entries, s.label) { contributions(entries, s.of) }
    var open by remember(entries, s.label) { mutableStateOf<String?>(null) }
    if (all.isEmpty()) { Caption("None of these foods has any."); return }
    all.take(8).forEach { c ->
        Column(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClickLabel = "Show entries") { open = if (open == c.name) null else c.name }.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Fact(c.name, "${s.text(c.value)}, ${(c.share * 100).roundToInt()}%")
            Bar(c.share.toFloat(), tint, Modifier.fillMaxWidth().height(4.dp))
            if (open == c.name) c.entries.forEach { e -> Caption("${e.meal}: ${e.amountText}, ${s.text(s.of(e) ?: 0.0)}") }
        }
    }
    if (all.size > 8) Caption("And ${all.size - 8} more with ${(all.drop(8).sumOf { it.share } * 100).roundToInt()}% together")
}

/** Under Settings: what to aim for and what to show. */
@Composable
fun NutrientSettings() {
    val context = LocalContext.current
    var goals by remember { mutableStateOf(nutrientGoals(context)) }
    var editing by remember { mutableStateOf<Nutrient?>(null) }
    fun save(next: Map<Nutrient, NutrientGoal>) { goals = next; saveNutrientGoals(context, next) }
    Text("The goals start at the FDA's Daily Values for adults. Yours may be different, so change what you or your doctor want to.", color = Muted, fontSize = 14.sp)
    Nutrient.entries.groupBy { it.group }.forEach { (group, list) ->
        GroupTitle(group)
        Rows(*list.map { n -> @Composable { SettingRow(n.label, goals.getValue(n).let { g -> if (!g.shown) "Hidden" else g.text(n) ?: "Shown" }) { editing = n } } }.toTypedArray())
    }
    QuietButton("Reset All", Modifier.fillMaxWidth()) { save(Nutrient.entries.associateWith { usualGoal(it) }) }
    editing?.let { n ->
        val g = goals.getValue(n)
        var aim by remember(n) { mutableStateOf(g.aim) }
        var low by remember(n) { mutableStateOf(g.low?.let { fmt(it) }.orEmpty()) }
        var high by remember(n) { mutableStateOf(g.high?.let { fmt(it) }.orEmpty()) }
        var shown by remember(n) { mutableStateOf(g.shown) }
        val a = number(low)?.takeIf { it >= 0 }; val b = number(high)?.takeIf { it >= 0 }
        val wrong = aim == Aim.RANGE && a != null && b != null && a > b
        Panel(n.label, { editing = null }, listOf("Cancel" to { editing = null }, "Save" to if (wrong) null else ({ save(goals + (n to NutrientGoal(aim, a.takeIf { aim == Aim.MIN || aim == Aim.RANGE }, b.takeIf { aim == Aim.MAX || aim == Aim.RANGE }, shown))); editing = null }))) {
            Picker(Aim.entries.map { it.label }, aim.ordinal) { aim = Aim.entries[it] }
            if (aim == Aim.MIN || aim == Aim.RANGE) Entry(low, { low = it }, "At least (${n.unit})", keyboard = KeyboardType.Decimal)
            if (aim == Aim.MAX || aim == Aim.RANGE) Entry(high, { high = it }, "At most (${n.unit})", keyboard = KeyboardType.Decimal)
            if (wrong) Text("The lower number has to be the smaller one.", color = Red, fontSize = 13.sp)
            n.daily?.let { Caption("The FDA's Daily Value is ${n.text(it)}.") }
            CheckRow("Show it", shown) { shown = it }
        }
    }
}

@Composable
fun DietSettings() {
    val context = LocalContext.current
    var d by remember { mutableStateOf(diet(context)) }
    var own by remember { mutableStateOf(d.own.joinToString(", ")) }
    fun save(next: Diet) { d = next; saveDiet(context, next) }
    Group {
        CardHead("Warn Me About")
        Chips(Avoid.entries.map { it.label }, { Avoid.entries[it] in d.avoid }) { i -> Avoid.entries[i].let { a -> save(d.copy(avoid = if (a in d.avoid) d.avoid - a else d.avoid + a)) } }
        Entry(own, { own = it; save(d.copy(own = it.split(",").map { x -> x.trim() }.filter { x -> x.length > 1 })) }, "Your own, with commas")
    }
    Group {
        Text("Never rely on this alone", color = Orange, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text("A warning means the database lists it or a word in the ingredients matches. No warning does not mean a food is safe. Many entries have no ingredients at all, recipes change, and AI estimates can't see what's in a dish. With an allergy, always read the package itself.", color = Ink, fontSize = 14.sp, lineHeight = 21.sp)
    }
}

/** Under the numbers of a food: what to watch out for, and a way to everything that's known about it. */
@Composable
fun FoodExtras(food: FoodItem) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val diet = remember { diet(context) }
    if (!diet.empty) {
        val hits = remember(food) { dietHits(food, diet) }
        if (hits == null) Text("Its ingredients aren't known, so FitDash can't check it for what you avoid.", color = Gold, fontSize = 13.sp)
        else if (hits.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Icon24(Ico.Alert, null, Orange, 18.dp); Text(hits.joinToString { it.label + if (it.sure) "" else " (possible)" }.let { "Contains: $it" }, Modifier.weight(1f), color = Orange, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
        else Text("Nothing you avoid is listed. Check the package to be sure.", color = Muted, fontSize = 13.sp)
    }
    QuietButton("Nutrition & Ingredients", Modifier.fillMaxWidth(), icon = Ico.Info) { open = true }
    if (open) FoodDetails(food) { open = false }
}

/** Everything that's known about a food, and nothing made up for what isn't. */
@Composable
fun FoodDetails(food: FoodItem, close: () -> Unit) {
    val context = LocalContext.current
    var history by remember { mutableStateOf<List<FoodLogEntry>>(emptyList()) }
    LaunchedEffect(food.name) { history = attempt { database(context).food().historyOf(food.name) }.getOrDefault(emptyList()) }
    val basis = if (food.perServing) "one serving" else "100 ${if (food.ml) "ml" else "g"}"
    var explaining by remember { mutableStateOf(false) }
    Panel(food.name, close) {
        if (food.brand.isNotBlank()) Fact("Brand", food.brand)
        Fact("Source", food.source.label + if (food.checked) ", checked against the package" else ""); food.barcode?.let { Fact("Barcode", it) }
        food.sizes.filter { it.unit == FoodUnit.SERVING }.forEach { Fact("Serving", food.sizeLabel(it)) }
        Rule()
        CardHead("In $basis", Gold)
        Fact("Calories", "${food.kcal.roundToInt()} kcal")
        listOf("Protein" to food.protein, "Carbs" to food.carbs, "Fat" to food.fat).forEach { (n, x) -> Fact(n, x?.let { "${fmt(tenth(it))} g" } ?: "Not listed") }
        val more = remember(food.nutrients) { readNutrition(food.nutrients) }
        more.forEach { (n, x) -> Fact(n.label, n.text(x) + (n.daily?.let { d -> ", ${(x / d * 100).roundToInt()}% DV" } ?: "")) }
        if (more.isEmpty()) Caption("Its source lists nothing beyond the macros.") else Caption(when { food.source.byAi && !food.checked -> "Estimated by an AI, so these are approximate."; food.source == FoodSource.LOCAL || food.checked -> "From the package, as you entered or scanned it."; food.source == FoodSource.RECIPE -> "Added up from the ingredients."; else -> "From ${food.source.label}." })
        val quality = remember(food) { foodQuality(food) }
        if (quality.isNotEmpty()) {
            Rule()
            CardHead("At a Glance", Teal)
            quality.forEach { q -> Fact(q.label, q.value, if (q.level > 0) Green else if (q.level < 0) Orange else Ink) }
            ActionRow(Ico.Info, "How this is judged") { explaining = true }
        }
        Rule()
        CardHead("Ingredients", Blue)
        Text(food.ingredients?.takeIf { it.isNotBlank() } ?: "Not listed. That doesn't mean it's free of anything.", color = if (food.ingredients.isNullOrBlank()) Muted else Ink, fontSize = 14.sp, lineHeight = 20.sp)
        val declared = food.allergens.orEmpty().split(",").filter { it.isNotBlank() }
        Fact("Declared allergens", declared.joinToString { if (it.startsWith("?")) "${it.drop(1)} (traces)" else it }.replace('-', ' ').ifEmpty { "None listed. Check the package." })
        if (history.isNotEmpty()) { Rule(); CardHead("Logged Before", Pink); history.take(6).forEach { e -> Fact("${dayTitle(LocalDate.parse(e.date))}, ${e.meal}", "${e.amountText}, ${e.macros.kcal.roundToInt()} kcal") } }
    }
    if (explaining) Panel("How It's Judged", { explaining = false }) { Text(QUALITY_NOTE, color = Ink, fontSize = 14.sp, lineHeight = 21.sp) }
}

/** Fields for everything beyond the macros, for a food you type in yourself. `factor` turns what's stored into what's shown. */
@Composable
fun NutrientFields(start: Nutrition, factor: Double, change: (Nutrition) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val texts = remember { mutableStateMapOf<Nutrient, String>().apply { start.forEach { (n, x) -> put(n, fmt(Math.round(x * factor * 1000) / 1000.0)) } } }
    ActionRow(if (open) Ico.Up else Ico.Down, if (open) "Fewer Nutrients" else "More Nutrients") { open = !open }
    if (open) Nutrient.entries.chunked(2).forEach { pair -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        pair.forEach { n -> Entry(texts[n].orEmpty(), { t -> texts[n] = t; change(texts.mapNotNull { (k, v) -> number(v)?.takeIf { it >= 0 }?.let { k to it } }.toMap()) }, "${n.label} (${n.unit})", Modifier.weight(1f), KeyboardType.Decimal) }
        if (pair.size == 1) Spacer(Modifier.weight(1f))
    } }
}

/** Which of the day's foods have something in them you want to look out for, and what stands out about the rest. */
@Composable
private fun DietCheck(entries: List<FoodLogEntry>, dao: FoodDao, w: World) {
    val context = LocalContext.current
    val diet = remember { diet(context) }
    val saved by remember { dao.foods() }.collectAsState(emptyList())
    // What a food lists as ingredients is kept with the food, not with each time it was eaten
    val full = remember(entries, saved) { entries.distinctBy { it.foodId ?: it.name }.map { e -> foodOf(e).let { f -> saved.firstOrNull { it.id == e.foodId }?.let { s -> f.copy(ingredients = s.ingredients, allergens = s.allergens) } ?: f } } }
    Group {
        CardHead("Allergies & Diet", Orange)
        if (diet.empty) { Caption("Choose what you avoid, and foods that contain it are marked here and in the search."); QuietButton("Set Up", Modifier.fillMaxWidth()) { w.settings(SettingsPage.DIET) } }
        else {
            val hits = full.mapNotNull { f -> dietHits(f, diet)?.takeIf { it.isNotEmpty() }?.let { f.name to it } }
            val unknown = full.count { dietHits(it, diet) == null }
            hits.forEach { (name, l) -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Icon24(Ico.Alert, null, Orange, 17.dp); Text("$name: ${l.joinToString { it.label.lowercase() }}", Modifier.weight(1f), color = Ink, fontSize = 14.sp) } }
            if (hits.isEmpty()) Text(if (unknown == full.size) "None of these foods list their ingredients." else "No match in the foods that list their ingredients.", color = Ink, fontSize = 14.sp)
            if (unknown in 1 until full.size) Caption("$unknown of ${full.size} foods don't list any. Always read the package.") else Caption("This only knows what a database says about a food. Always read the package.")
        }
    }
}

/** What still fits: your own foods and recipes against the rest of the day. */
@Composable
fun FitsPlace(w: World) {
    val context = LocalContext.current
    val dao = remember { database(context).food() }
    val foods by remember { dao.foods() }.collectAsState(emptyList())
    val saved by remember { dao.recipes() }.collectAsState(emptyList())
    val parts by remember { dao.ingredients() }.collectAsState(emptyList())
    val left = Macros((w.t.kcal - w.day.kcal).toDouble(), (w.t.protein - w.day.protein).toDouble(), (w.t.carbs - w.day.carbs).toDouble(), (w.t.fat - w.day.fat).toDouble())
    val all = remember(foods, saved, parts) {
        val by = parts.groupBy { it.recipeId }
        saved.filter { it.kind == DishKind.RECIPE }.map { Recipe(it, by[it.id].orEmpty()).food }.filter { it.kcal > 0 }.map { it to it.macros(1.0, FoodUnit.SERVING) } + recentFoods(foods).take(150).map { f -> f.usual.let { (a, u) -> f to f.macros(a, u) } }
    }
    val fits = remember(all, left) { fitting(left, all, 10) }
    Group { CardHead("Left Today", Gold); Big("%,d".format(left.kcal.roundToInt()), "kcal"); Fact("Protein", "${left.protein.roundToInt()} g"); Fact("Carbs", "${left.carbs.roundToInt()} g"); Fact("Fat", "${left.fat.roundToInt()} g") }
    Group {
        CardHead("From Your Foods and Recipes")
        if (fits.isEmpty()) Caption(if (left.kcal < 80) "Today's calories are used up." else "Log some foods or save recipes first. Suggestions only come from those.")
        val diet = remember { diet(context) }
        fits.forEach { (f, m) ->
            val warn = if (diet.empty) null else dietHits(f, diet)?.takeIf { it.isNotEmpty() }
            Row { Column(Modifier.weight(1f)) {
                Text(f.name, color = Ink, fontSize = 15.sp); Text("${if (f.source == FoodSource.RECIPE) "1 serving" else f.usual.let { (a, u) -> f.amountText(a, u) }}, ${m.short()}", color = Muted, fontSize = 13.sp)
                if (warn != null) Text("Contains ${warn.joinToString { it.label }}", color = Orange, fontSize = 13.sp)
            }
            IconBtn(Ico.Plus, "Add ${f.name}", Accent) { keep { f.usual.let { (a, u) -> dao.logFood(f, a, u, "${LocalDate.now()}", mealAt(java.time.LocalTime.now().hour), System.currentTimeMillis()) } }; toast(context, "Added to ${mealAt(java.time.LocalTime.now().hour)}") } }
        }
        Caption("Sorted by how well the usual amount fits: missing protein first, without going over your calories. For new ideas, ask the AI Coach.")
    }
}
