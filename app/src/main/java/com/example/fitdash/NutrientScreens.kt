package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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

/** The few nutrients with a goal that say the most about a day, small enough to read in passing. */
@Composable
fun DiaryNutrients(entries: List<FoodLogEntry>, open: () -> Unit, fits: (() -> Unit)?) {
    val context = LocalContext.current
    val goals = remember { nutrientGoals(context) }
    val totals = remember(entries) { nutrientTotals(entries) }
    val shown = listOf(Nutrient.FIBER, Nutrient.SODIUM, Nutrient.SUGAR, Nutrient.SATURATED, Nutrient.POTASSIUM, Nutrient.CALCIUM, Nutrient.IRON).filter { it in totals && goals.getValue(it).shown }.take(3)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Rule()
        if (shown.isNotEmpty()) Row(Modifier.clip(SmallShape).clickable(onClickLabel = "Open Nutrition", onClick = open).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            shown.forEach { n ->
                val x = totals.getValue(n); val goal = goals.getValue(n); val good = goal.met(x.value)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(n.label, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(n.text(x.value), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    goal.target?.let { Bar((x.value / it).toFloat(), if (good == false && goal.aim == Aim.MAX) Orange else if (good == true) Green else Gold, Modifier.fillMaxWidth().height(4.dp)) }
                }
            }
        }
        MoreRow(*listOfNotNull("Nutrition Details" to open, fits?.let { "What Fits Today" to it }).toTypedArray())
    }
}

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

/** `week` shows seven days with their average instead of one. */
@Composable
fun NutritionSection(w: World, date: LocalDate, week: Boolean, span: (Boolean) -> Unit) {
    val context = LocalContext.current
    val foods = remember { database(context).food() }
    var tab by rememberSaveable { mutableStateOf(NutritionTab.CALORIES) }
    val monday = startOfWeek(date)
    val month by remember(date) { foods.entriesBetween("${date.minusDays(36)}", "${monday.plusDays(6)}") }.collectAsState(emptyList())
    val goals = remember { nutrientGoals(context) }
    val days = if (week) (0L..6L).map { monday.plusDays(it) } else listOf(date)
    val entries = remember(month, date, week) { val shown = days.map { "$it" }.toSet(); month.filter { it.date in shown } }
    Segments(NutritionTab.entries.map { it.label }, tab.ordinal, compact = true) { tab = NutritionTab.entries[it] }
    if (tab == NutritionTab.AI) { w.desk?.let { CoachCard(it, listOf(Mode.Food), start = true) }; Caption("It looks at your foods, drinks, goals, weight trend, training and recovery together. The coach on Home is about your day and your week as a whole."); return }
    Segments(listOf("Day", "Week"), if (week) 1 else 0, compact = true) { span(it == 1) }
    if (entries.isEmpty()) { Empty(Ico.Fork, "Nothing in the diary", "Calories, macros, vitamins and minerals show up here once ${if (week) "this week" else "this day"} has foods.", "Open Food Diary") { w.open(Section.DIARY) }; return }
    when (tab) {
        NutritionTab.CALORIES -> CaloriesTab(w, entries, days, week)
        NutritionTab.MACROS -> MacrosTab(w, entries, days, week)
        else -> {
            NutrientsTab(w, entries, days, week, goals, month, date)
            if (!week) DietCheck(entries, foods, w)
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

@Composable
private fun CaloriesTab(w: World, entries: List<FoodLogEntry>, days: List<LocalDate>, week: Boolean) {
    val each = remember(entries, days) { byDay(entries, days) }
    val sum = remember(entries) { entries.sumOf { it.macros.kcal } }
    Group {
        if (week) {
            val had = each.count { it != null }; val mean = each.meanDay().kcal; val gap = w.t.kcal.toDouble() * had - sum
            Big("%,d".format(mean.roundToInt()), "kcal a day on average")
            Bars(each.map { it?.kcal } + mean, Gold, w.t.kcal.toDouble(), "Calories each day of the week, then their average"); DayLetters(true)
            Rule()
            Fact(if (gap >= 0) "Under your goal so far" else "Over your goal so far", "%,d kcal".format(kotlin.math.abs(gap).roundToInt()), if (gap >= 0) Green else Orange)
            Fact("Average", "%,d kcal".format(mean.roundToInt())); Fact("Goal", "%,d kcal a day".format(w.t.kcal))
            Caption("Counts the ${plural(had, "day")} with something logged.")
        } else {
            Big("%,d".format(sum.roundToInt()), "of %,d kcal".format(w.t.kcal)); GoalBar(GoalProgress(sum, w.t.kcal), Gold)
            Rule()
            Meals.and(entries.map { it.meal }).forEach { m ->
                val kcal = entries.filter { it.meal == m }.sumOf { it.macros.kcal }
                if (kcal > 0) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) { Fact(m.name, "%,d kcal, %d%%".format(kcal.roundToInt(), (kcal / sum.coerceAtLeast(1.0) * 100).roundToInt())); Bar((kcal / sum.coerceAtLeast(1.0)).toFloat(), Gold, Modifier.fillMaxWidth().height(5.dp)) }
            }
        }
    }
    Group { CardHead("Highest in Calories", Gold); Sources(entries, macroSources[0]) }
}

/** What share of the calories comes from protein, carbs and fat. */
private fun shares(m: Macros): List<Double> = listOf(m.protein * 4, m.carbs * 4, m.fat * 9).let { l -> l.sum().coerceAtLeast(1.0).let { all -> l.map { it / all } } }

@Composable
private fun MacrosTab(w: World, entries: List<FoodLogEntry>, days: List<LocalDate>, week: Boolean) {
    var macro by rememberSaveable { mutableIntStateOf(1) }
    val each = remember(entries, days) { byDay(entries, days) }
    val mean = each.meanDay(); val now = shares(mean); val goal = shares(Macros(0.0, w.t.protein.toDouble(), w.t.carbs.toDouble(), w.t.fat.toDouble()))
    val tints = listOf(Pink, Teal, Violet)
    Group {
        if (week) { MacroBars(each + mean, tints.map { fillOf(it) }); DayLetters(true) } else MacroSection(mean.protein, mean.carbs, mean.fat, w.t, wide = false)
        Rule()
        Row { Spacer(Modifier.weight(1f)); listOf(if (week) "Average" else "Eaten", "Goal").forEach { Text(it, Modifier.width(72.dp), color = Muted, fontSize = 13.sp, textAlign = TextAlign.End) } }
        listOf("Protein" to mean.protein, "Carbs" to mean.carbs, "Fat" to mean.fat).forEachIndexed { i, (name, g) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(fillOf(tints[i]), CircleShape)); Text("$name (${g.roundToInt()} g)", Modifier.weight(1f).padding(start = 10.dp), color = Ink, fontSize = 15.sp)
                Text("${(now[i] * 100).roundToInt()}%", Modifier.width(72.dp), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End); Text("${(goal[i] * 100).roundToInt()}%", Modifier.width(72.dp), color = Muted, fontSize = 15.sp, textAlign = TextAlign.End)
            }
        }
        Caption("The share of your calories that comes from each.")
    }
    Group { Segments(macroSources.drop(1).map { it.label }, macro - 1, compact = true) { macro = it + 1 }; CardHead("Highest in ${macroSources[macro].label}", tints[macro - 1]); Sources(entries, macroSources[macro], tints[macro - 1]) }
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

/** Every nutrient in one table: how much, how much you aim for, and what's left. For a week it's the average of the days that have foods. */
@Composable
private fun NutrientsTab(w: World, entries: List<FoodLogEntry>, days: List<LocalDate>, week: Boolean, goals: Map<Nutrient, NutrientGoal>, month: List<FoodLogEntry>, date: LocalDate) {
    val totals = remember(entries) { nutrientTotals(entries) }
    val had = remember(entries) { entries.map { it.date }.distinct().size.coerceAtLeast(1) }
    var open by remember { mutableStateOf<Nutrient?>(null) }
    val sum = remember(entries) { entries.map { it.macros }.total() * (1.0 / had) }
    val (listed, silent) = goals.filterValues { it.shown }.keys.partition { it in totals }
    Group {
        Row { Spacer(Modifier.weight(1f)); listOf(if (week) "Avg" else "Total", "Goal", "Left").forEach { Text(it, Modifier.width(62.dp), color = Muted, fontSize = 13.sp, textAlign = TextAlign.End) } }
        listOf(Triple("Protein", sum.protein, w.t.protein) to Pink, Triple("Carbohydrates", sum.carbs, w.t.carbs) to Teal, Triple("Fat", sum.fat, w.t.fat) to Violet).forEach { (m, tint) -> TableRow(m.first, "${m.second.roundToInt()}", "${m.third}", "${(m.third - m.second).roundToInt()} g", (m.second / m.third.coerceAtLeast(1)).toFloat(), tint, null, null) }
        listed.forEach { n ->
            val x = totals.getValue(n); val v = x.value / had; val goal = goals.getValue(n); val target = goal.target
            fun short(d: Double) = n.text(d).removeSuffix(" ${n.unit}")
            val met = goal.met(v)
            TableRow(n.label, (if (x.about) "≈ " else "") + short(v), target?.let { short(it) } ?: "–", target?.let { t -> (t - v).let { (if (it < 0) "−" else "") + n.text(kotlin.math.abs(it)) } } ?: n.unit, target?.takeIf { it > 0 }?.let { (v / it).toFloat() },
                if (met == false && goal.aim != Aim.MIN) Orange else if (met == true && goal.aim != Aim.MAX) Green else Gold, if (x.whole) null else "from ${x.known} of ${x.of} foods") { open = n }
        }
    }
    if (silent.isNotEmpty()) Group { Text(if (listed.isEmpty()) "None of these foods list vitamins, minerals or fiber" else "Not listed by any of these foods", color = Ink, fontSize = 15.sp); Caption(silent.joinToString { it.label }) }
    Caption("Totals only add up what each food's source lists, so \"from 5 of 8 foods\" means the real number is probably higher." + if (totals.values.any { it.about }) " ≈ marks numbers that are partly an AI's estimate. The others come from labels and databases." else "")
    open?.let { n ->
        val goal = goals.getValue(n)
        Panel(n.label, { open = null }, sheet = true) {
            totals[n]?.let { t -> Big((if (t.about) "≈ " else "") + n.text(t.value / had), if (week) "a day on average" else goal.text(n).orEmpty()); if (week) goal.text(n)?.let { Caption("Your goal is $it.") }; if (!t.whole) Caption("Listed by ${t.known} of ${t.of} foods")
                if (t.guessed > 0) Caption("${((t.guessed / t.value.coerceAtLeast(0.001)) * 100).roundToInt()}% of it was estimated by an AI, so treat it as approximate.") } ?: Caption("None of these foods list it.")
            Sources(entries, Source(n.label, n::text) { it.nutrition[n] })
            val byDay = remember(month, n) { month.groupBy { it.date }.mapNotNull { (d, l) -> nutrientTotals(l)[n]?.let { Point(LocalDate.parse(d), it.value) } } }
            if (byDay.size > 1) { CardHead("Last 30 Days"); val map = byDay.associate { it.date to it.value }; Bars((29 downTo 0).map { map[date.minusDays(it.toLong())] }, Gold, goal.target, "${n.label} each day"); Caption("${n.text(byDay.map { it.value }.average())} on an average day that lists it") }
        }
    }
}

@Composable
private fun TableRow(name: String, value: String, goal: String, left: String, share: Float?, tint: Color, note: String?, open: (() -> Unit)?) = Column(Modifier.fillMaxWidth().clip(SmallShape).then(if (open != null) Modifier.clickable(onClickLabel = "Sources of $name", onClick = open) else Modifier).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(name, color = Ink, fontSize = 15.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis); if (note != null) Text(note, color = Muted, fontSize = 12.sp) }
        Text(value, Modifier.width(62.dp), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, maxLines = 1); Text(goal, Modifier.width(62.dp), color = Muted, fontSize = 14.sp, textAlign = TextAlign.End, maxLines = 1); Text(left, Modifier.width(62.dp), color = Muted, fontSize = 14.sp, textAlign = TextAlign.End, maxLines = 1)
    }
    if (share != null) Bar(share, tint, Modifier.fillMaxWidth().height(4.dp))
}

/** The foods behind a number. A tap shows the diary entries. */
@Composable
private fun Sources(entries: List<FoodLogEntry>, s: Source, tint: Color = Gold) {
    val all = remember(entries, s.label) { contributions(entries, s.of) }
    var open by remember(entries, s.label) { mutableStateOf<String?>(null) }
    if (all.isEmpty()) { Caption("No food lists it."); return }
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
