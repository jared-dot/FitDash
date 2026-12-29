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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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

/** What the meal plan has for the day and isn't in the diary yet. */
@Composable
fun PlannedCard(date: LocalDate, w: World) {
    val context = LocalContext.current
    val track = rememberTrack()
    val all by remember(date) { track.planned("$date", "$date") }.collectAsState(emptyList())
    val open = all.filter { !it.logged }
    if (open.isEmpty()) return
    val recipes = rememberRecipes()
    val foods by remember { database(context).food().foods() }.collectAsState(emptyList())
    Group {
        Row(Modifier.clip(SmallShape).clickable(onClickLabel = "Open Meal Plan") { w.open(Section.PLAN) }, verticalAlignment = Alignment.CenterVertically) { Text("Planned", Modifier.weight(1f), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold); Text(open.map { it.macros }.total().short(), color = Muted, fontSize = 13.sp) }
        open.forEach { m -> Rule(); Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(m.name, color = Ink, fontSize = 15.sp); Caption("${m.meal}, ${m.kcal.roundToInt()} kcal") }
            IconBtn(Ico.Check, "Add ${m.name} to the diary", Accent) { keep { logPlanned(context, m.id, recipes, foods) }; toast(context, "Added to ${m.meal}") }
        } }
    }
}

// ---- Nutrition, the part next to the diary ----

@Composable
fun NutritionSection(w: World, date: LocalDate) {
    val context = LocalContext.current
    val foods = remember { database(context).food() }
    val today = LocalDate.now()
    val month by remember(date) { foods.entriesBetween("${date.minusDays(29)}", "$date") }.collectAsState(emptyList())
    val goals = remember { nutrientGoals(context) }
    val entries = month.filter { it.date == "$date" }
    val totals = remember(entries) { nutrientTotals(entries) }
    var open by remember { mutableStateOf<Nutrient?>(null) }
    var macro by remember { mutableIntStateOf(1) }
    w.desk?.let { CoachCard(it, listOf(Mode.Food)) }
    if (entries.isEmpty()) Empty(Ico.Fork, "Nothing in the diary", "Vitamins, minerals and where your calories came from show up here once this day has foods.", "Open Food Diary") { w.open(Section.DIARY) }
    else {
        val sum = remember(entries) { entries.map { it.macros }.total() }
        Group {
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Big("%,d".format(sum.kcal.roundToInt()), "of %,d kcal".format(w.t.kcal)) }; val known = entries.count { it.nutrition.isNotEmpty() }; Caption("$known of ${entries.size} foods list nutrients") }
            MacroSection(sum.protein, sum.carbs, sum.fat, w.t, wide = false)
        }
        Group {
            CardHead("Where It Came From", Gold)
            Segments(macroSources.map { it.label }, macro, compact = true) { macro = it }
            Sources(entries, macroSources[macro])
        }
        // What nothing lists is one line at the end, so the numbers that are there stand out
        val (listed, silent) = goals.filterValues { it.shown }.keys.partition { it in totals }
        listed.groupBy { it.group }.forEach { (group, list) ->
            Group {
                CardHead(group, when (group) { "Carbs" -> Teal; "Fats" -> Violet; "Minerals" -> Blue; else -> Gold })
                list.forEach { n -> NutrientRow(n, goals.getValue(n), totals[n], entries.size) { open = n } }
            }
        }
        if (silent.isNotEmpty()) Group { Text(if (listed.isEmpty()) "None of these foods list vitamins, minerals or fiber" else "Not listed by any of these foods", color = Ink, fontSize = 15.sp); Caption(silent.joinToString { it.label }) }
        if (listed.isNotEmpty()) Caption("Tap a nutrient for its sources and the last 30 days. Totals only add up what each food's source lists, so \"from 5 of 8 foods\" means the real number is probably higher. AI estimates and quick adds list only calories and macros.")
    }
    if (entries.isNotEmpty()) DietCheck(entries, foods, w)
    val patterns = remember(month) { lowPatterns(month.groupBy { it.date }, goals) }
    if (patterns.isNotEmpty()) Group {
        CardHead("Often Low in Your Diary", Orange)
        patterns.take(5).forEach { (n, x) -> Fact(n.label, "under 70% of your goal on ${x.first} of ${x.second} days") }
        Caption("This is a pattern in what you logged over 30 days. It isn't a diagnosis, and only a blood test can show a deficiency.")
    }
    open?.let { n ->
        val goal = goals.getValue(n)
        Panel(n.label, { open = null }) {
            totals[n]?.let { t -> Big(n.text(t.value), goal.text(n).orEmpty()); if (!t.whole) Caption("Listed by ${t.known} of ${t.of} foods") } ?: Caption("None of the day's foods list it.")
            Sources(entries, Source(n.label, n::text) { it.nutrition[n] })
            val byDay = remember(month, n) { month.groupBy { it.date }.mapNotNull { (d, l) -> nutrientTotals(l)[n]?.let { Point(LocalDate.parse(d), it.value) } } }
            if (byDay.size > 1) { CardHead("Last 30 Days"); val map = byDay.associate { it.date to it.value }; Bars((29 downTo 0).map { map[date.minusDays(it.toLong())] }, Gold, goal.target, "${n.label} each day"); Caption("${n.text(byDay.map { it.value }.average())} on an average day that lists it") }
        }
    }
}

@Composable
private fun NutrientRow(n: Nutrient, goal: NutrientGoal, total: NutrientTotal?, of: Int, open: () -> Unit) = Column(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClickLabel = "Sources of ${n.label}", onClick = open).padding(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
    Row {
        Column(Modifier.weight(1f)) { Text(n.label, color = Ink, fontSize = 15.sp); Text(if (total == null) "Not listed by any food" else if (total.whole) goal.text(n) ?: "No goal" else listOfNotNull(goal.text(n), "from ${total.known} of $of foods").joinToString(", "), color = Muted, fontSize = 12.sp) }
        Text(total?.let { n.text(it.value) } ?: "–", color = when (total?.let { goal.met(it.value) }) { true -> if (goal.aim == Aim.MAX) Ink else Green; false -> if (goal.aim == Aim.MIN) Ink else Orange; null -> if (total == null) Faint else Ink }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
    val target = goal.target
    if (total != null && target != null && target > 0) Bar((total.value / target).toFloat(), if (goal.met(total.value) == false && goal.aim != Aim.MIN) Orange else if (goal.met(total.value) == true && goal.aim != Aim.MAX) Green else Gold, Modifier.fillMaxWidth().height(5.dp))
}

/** The foods behind a number. A tap shows the diary entries. */
@Composable
private fun Sources(entries: List<FoodLogEntry>, s: Source) {
    val all = remember(entries, s.label) { contributions(entries, s.of) }
    var open by remember(entries, s.label) { mutableStateOf<String?>(null) }
    if (all.isEmpty()) { Caption("No food lists it."); return }
    all.take(8).forEach { c ->
        Column(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClickLabel = "Show entries") { open = if (open == c.name) null else c.name }.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Fact(c.name, "${s.text(c.value)}, ${(c.share * 100).roundToInt()}%")
            Bar(c.share.toFloat(), Gold, Modifier.fillMaxWidth().height(4.dp))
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
        Fact("Source", food.source.label); food.barcode?.let { Fact("Barcode", it) }
        food.sizes.filter { it.unit == FoodUnit.SERVING }.forEach { Fact("Serving", food.sizeLabel(it)) }
        Rule()
        CardHead("In $basis", Gold)
        Fact("Calories", "${food.kcal.roundToInt()} kcal")
        listOf("Protein" to food.protein, "Carbs" to food.carbs, "Fat" to food.fat).forEach { (n, x) -> Fact(n, x?.let { "${fmt(tenth(it))} g" } ?: "Not listed") }
        val more = remember(food.nutrients) { readNutrition(food.nutrients) }
        more.forEach { (n, x) -> Fact(n.label, n.text(x) + (n.daily?.let { d -> ", ${(x / d * 100).roundToInt()}% DV" } ?: "")) }
        if (more.isEmpty()) Caption("Its source lists nothing beyond the macros.")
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
        saved.map { Recipe(it, by[it.id].orEmpty()).food }.filter { it.kcal > 0 }.map { it to it.macros(1.0, FoodUnit.SERVING) } + recentFoods(foods).take(150).map { f -> f.usual.let { (a, u) -> f to f.macros(a, u) } }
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
