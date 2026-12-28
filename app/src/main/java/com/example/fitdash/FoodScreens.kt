package com.example.fitdash

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Where numbers came from is background information, so every source looks alike. Colors are left to things that need a look. */
@Composable
fun SourceBadge(label: String) = Badge(label, Muted)

@Composable
fun Badge(text: String, color: Color) = Text(text, Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = if (Look.now.signature) 0.15f else 0.13f)).padding(horizontal = 6.dp, vertical = 2.dp), color = onTint(color), fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)

/** My Food for what you made or edited, Saved for what's on this phone from before, and where it first came from. */
@Composable
private fun SourceBadges(f: FoodItem) = Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    if (f.mine || f.source == FoodSource.LOCAL) SourceBadge(FoodSource.LOCAL.label) else if (f.id > 0) SourceBadge("Saved")
    if (f.source != FoodSource.LOCAL) SourceBadge(f.source.label)
}

private fun kcalText(x: Double) = "%,d".format(x.roundToInt())

private enum class FoodPage { Diary, Add, Scan, Paste, Queue, Draft, Again }

/** The food diary and everything reached from it. `health` is the day as Health Connect reported it, without the diary. `wanted` is a draft that a notification leads to. */
@Composable
fun NutritionScreen(health: Day, t: Targets, live: Boolean, aiReady: Boolean, wanted: Long? = null, wantedDone: () -> Unit = {}, begin: String? = null, begun: () -> Unit = {}, day: MutableLongState, w: World, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { database(context).food() }
    val today = LocalDate.now()
    var epoch by day
    var page by rememberSaveable { mutableStateOf(FoodPage.Diary) }
    var meal by rememberSaveable { mutableStateOf(mealAt(LocalTime.now().hour)) }
    val date = LocalDate.ofEpochDay(epoch)
    val iso = date.toString()
    val entries by remember(iso) { dao.entries(iso) }.collectAsState(emptyList())
    val foods by remember { dao.foods() }.collectAsState(emptyList())
    val saved by remember { dao.recipes() }.collectAsState(emptyList())
    val parts by remember { dao.ingredients() }.collectAsState(emptyList())
    val recipes = remember(saved, parts) { val by = parts.groupBy { it.recipeId }; saved.map { Recipe(it, by[it.id].orEmpty()) } }
    val drafts by remember { dao.drafts() }.collectAsState(null)
    var draftId by rememberSaveable { mutableLongStateOf(0L) }
    // A draft opens from the queue or straight from the diary, and closes to where it was opened
    var againId by rememberSaveable { mutableLongStateOf(0L) }
    // What was typed as left over just before asking for another estimate
    var againLeft by remember { mutableStateOf<Waste?>(null) }
    var fromQueue by rememberSaveable { mutableStateOf(false) }
    val waiting = drafts.orEmpty()
    // Every day has a queue of its own. What's waiting on another day shows up there.
    val here = waiting.filter { it.date == iso }
    fun estimating(id: Long) { draftId = id; fromQueue = false; page = FoodPage.Draft }
    LaunchedEffect(wanted) { if (wanted != null) { dao.draft(wanted)?.takeIf { it.status != DraftStatus.LOGGED }?.let { epoch = LocalDate.parse(it.date).toEpochDay(); estimating(it.id) }; wantedDone() } }
    fun open(d: MealDraft, queue: Boolean) { draftId = d.id; fromQueue = queue; page = FoodPage.Draft }
    LaunchedEffect(Unit) { DraftPhotos.tidy(context) }
    val diary = { page = FoodPage.Diary }
    // What a shortcut, a widget or the search asked for. The rest of it happens in the picker, which takes it from here once.
    var opening by remember { mutableStateOf<String?>(null) }
    var quickly by remember { mutableStateOf(false) }
    LaunchedEffect(begin) {
        if (begin == null) return@LaunchedEffect
        if (begin.startsWith("day:")) { runCatching { LocalDate.parse(begin.removePrefix("day:")) }.getOrNull()?.let { epoch = it.toEpochDay() }; page = FoodPage.Diary }
        else { epoch = LocalDate.now().toEpochDay(); meal = mealAt(LocalTime.now().hour); when (begin) { "scan" -> page = FoodPage.Scan; "quick" -> { page = FoodPage.Diary; quickly = true }; "diary" -> page = FoodPage.Diary; else -> { opening = begin; page = FoodPage.Add } } }
        begun()
    }
    if (page != FoodPage.Diary) BackHandler(onBack = diary)
    // A second tap right after the first is a slip, not a second helping
    val taps = remember { TapGuard() }
    fun log(food: FoodItem, amount: Double, unit: FoodUnit, into: Meal) { if (taps.pass(listOf(food.id, food.name, food.brand, into))) scope.launch {
        val ok = saved(food.name) { dao.logFood(food, amount, unit, iso, into, System.currentTimeMillis()); true }
        toast(context, if (ok) "Added to $into" else "${food.name} couldn't be added. Try again.")
    } }
    when (page) {
        FoodPage.Add -> { AddFoodScreen(dao, foods, recipes, aiReady, "Add Food", dayTitle(date), meal, { meal = it }, iso, { page = FoodPage.Scan }, { page = FoodPage.Paste }, { opening = null; diary() }, opening) { f, a, u -> log(f, a, u, meal) }; return }
        FoodPage.Scan -> { ScanMealScreen(dao, iso, meal, aiReady, { page = FoodPage.Paste }, diary, { estimating(it) }, diary); return }
        FoodPage.Paste -> { PasteMealScreen(dao, iso, meal, diary); return }
        FoodPage.Queue -> { QueueScreen(dao, date, here, aiReady, { open(it, true) }, diary); return }
        FoodPage.Draft -> {
            val close = { page = if (fromQueue && here.size > 1) FoodPage.Queue else FoodPage.Diary }
            val d = waiting.firstOrNull { it.id == draftId }
            val seen = remember(draftId) { BooleanArray(1) }
            if (d != null) {
                SideEffect { seen[0] = true }
                key(d.id) { DraftScreen(dao, d, aiReady, close) }
            } else {
                // A meal that was only just added takes a moment to get into the list. One that was open and is gone now has been logged or discarded.
                Box(Modifier.fillMaxSize().backdrop())
                LaunchedEffect(drafts) { if (drafts != null) { if (!seen[0]) delay(2000); close() } }
            }
            return
        }
        FoodPage.Again -> {
            entries.firstOrNull { it.id == againId }?.let { e -> key(e.id) { ReEstimateScreen(dao, e, aiReady, againLeft ?: e.waste, { estimating(it) }, diary) } } ?: run {
                // The day's foods take a moment to load after the app was closed. If it still isn't there, it's gone.
                Box(Modifier.fillMaxSize().backdrop())
                LaunchedEffect(Unit) { delay(2000); diary() }
            }
            return
        }
        FoodPage.Diary -> {}
    }

    OnAgain { meal = mealAt(LocalTime.now().hour); page = FoodPage.Add }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<FoodLogEntry?>(null) }
    var copying by remember { mutableStateOf<Meal?>(null) }
    // The meal it's for, and the entry when one is being changed
    var quick by remember { mutableStateOf<Pair<Meal, FoodLogEntry?>?>(null) }
    LaunchedEffect(quickly) { if (quickly) { quickly = false; quick = mealAt(LocalTime.now().hour) to null } }
    var removing by remember { mutableStateOf<List<FoodLogEntry>>(emptyList()) }
    // The foods selected with a long press. Moving, copying and deleting work on all of them.
    var picked by remember(iso) { mutableStateOf<Set<Long>>(emptySet()) }
    var placing by remember { mutableStateOf<Pair<List<FoodLogEntry>, Boolean>?>(null) }
    var calendar by remember { mutableStateOf(false) }
    val selected = entries.filter { it.id in picked }
    BackHandler(selected.isNotEmpty()) { picked = emptySet() }
    val track = rememberTrack()
    val every by remember { track.daily() }.collectAsState(emptyList())
    val finished = remember(every) { every.filter { it.kind == DIARY_DONE }.map { it.date }.toSet() }
    var shut by remember { mutableStateOf(prefs(context).getString("meals_shut", "").orEmpty().split("\n").filter { it.isNotEmpty() }.toSet()) }
    fun foldMeal(m: Meal) { shut = if (m.key in shut) shut - m.key else shut + m.key; prefs(context).edit().putString("meals_shut", shut.joinToString("\n")).apply() }
    fun remove(e: FoodLogEntry) { scope.launch {
        waiting.filter { it.entryId == e.id }.forEach { dao.deleteDraft(it.id); DraftPhotos.drop(context, it.afterPhoto) }
        dao.deleteEntries(listOf(e)); DraftPhotos.drop(context, e.localImageUri)
    } }
    fun copyFrom(from: List<FoodLogEntry>, into: Meal?, what: String) { if (taps.pass(what)) scope.launch {
        if (from.isEmpty()) toast(context, "$what has no foods to copy")
        else { dao.log(copyEntries(from, iso, into, System.currentTimeMillis())); toast(context, "Copied ${from.size} ${if (from.size == 1) "food" else "foods"}") }
    } }
    val before = date.minusDays(1).toString()
    Page({
        if (selected.isNotEmpty()) FoodSelectionBar(selected.size, { picked = emptySet() }, { placing = selected to false }, { placing = selected to true }) { removing = selected }
        else TopBar("Food Diary", back, "Back to dashboard", root = true) {
            IconBtn(Ico.Camera, "Scan Meal") { page = FoodPage.Scan }
            Box {
                IconBtn(Ico.More, "More") { menu = true }
                Menu(menu, { menu = false }) {
                    MenuItem(QUICK) { menu = false; quick = mealAt(LocalTime.now().hour) to null }
                    MenuItem("Copy Yesterday") { menu = false; scope.launch { copyFrom(dao.entriesSince(before).filter { it.date == before }, null, "The day before") } }
                    MenuItem("Scan Meal (AI)") { menu = false; page = FoodPage.Scan }
                    MenuItem("Paste AI Log") { menu = false; page = FoodPage.Paste }
                    if (here.isNotEmpty()) MenuItem("Pending Queue (${here.size})") { menu = false; page = FoodPage.Queue }
                    waiting.filter { it.date != iso }.groupBy { it.date }.toList().take(4).forEach { (day, l) -> MenuItem("Waiting on ${dayTitle(LocalDate.parse(day))} (${l.size})") { menu = false; epoch = LocalDate.parse(day).toEpochDay() } }
                }
            }
        }
        if (selected.isEmpty()) SectionTabs(Section.DIARY, w.open)
        Row(Modifier.fillMaxWidth().barRow(), verticalAlignment = Alignment.CenterVertically) {
            WaitingDot(waiting.any { it.date < iso }) { IconBtn(Ico.Left, "Previous day") { epoch-- } }
            Text(dayTitle(date), Modifier.weight(1f).clip(SmallShape).clickable(onClickLabel = "Pick a day") { calendar = true }.padding(vertical = 10.dp), color = if (iso in finished) Green else Ink, fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (date != today) Text("Today", Modifier.clip(SmallShape).clickable(onClickLabel = "Go to today") { epoch = today.toEpochDay() }.padding(horizontal = 10.dp, vertical = 10.dp), color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            // A week ahead is enough to plan meals
            if (date < today.plusDays(7)) WaitingDot(waiting.any { it.date > iso }) { IconBtn(Ico.Right, "Next day") { epoch++ } } else Spacer(Modifier.width(48.dp))
        }
    }, Tab.FOOD, keyboard = false) {
        Column(Modifier.weight(1f).turnsDays(Unit) { way -> if (way < 0 || date < today.plusDays(7)) epoch += way }.pageScroll().padding(top = 6.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val reported = healthOn(health, date, today)
            val local = if (entries.isEmpty()) null else entries.map { it.macros }.total().let { DayFood(iso, it.kcal, it.protein, it.carbs, it.fat, entries.size) }
            val sum = nutritionOn(local, reported)
            TotalsCard(sum, reported, t, live, here.count { it.food == null }) {
                DiaryNutrients(entries) { w.open(Section.NUTRITION) }
                if (date == today && t.kcal - sum.macros.kcal >= 100) QuietButton("What Fits Today", Modifier.fillMaxWidth()) { w.go(Place.FITS) }
            }
            DrinksCard(date, w)
            PlannedCard(date, w)
            if (here.isNotEmpty()) QueueCard(here) { page = FoodPage.Queue }
            Meals.and(entries.map { it.meal } + here.map { it.meal }).forEach { m ->
                val mine = entries.filter { it.meal == m }
                MealCard(m, mine, here.filter { it.meal == m }, { open(it, false) }, { if (picked.isNotEmpty()) picked = if (it.id in picked) picked - it.id else picked + it.id else if (it.isQuick) quick = it.meal to it else editing = it }, { picked = picked + it.id }, { meal = m; page = FoodPage.Add }, { quick = m to null },
                    { scope.launch { copyFrom(dao.entriesOf(before, m), m, "$m the day before") } }, { copying = m },
                    { scope.launch { dao.saveRecipe(SavedRecipe(name = mine.sortedByDescending { it.macros.kcal }.take(2).joinToString(" and ") { it.name }, basis = WeightBasis.REFERENCE_ESTIMATE.takeIf { b -> mine.any { it.basis == b } }), mine.map { ingredientOf(it) })
                        toast(context, "Saved to Recipes") } },
                    picked, m.key in shut, { foldMeal(m) }, { l -> picked = picked + l.map { it.id } }, { l -> placing = l to false }, { l -> removing = l })
            }
            if (entries.isNotEmpty()) QuietButton(if (iso in finished) "Day Complete" else "Complete This Day", Modifier.fillMaxWidth(), if (iso in finished) Green else Ink, icon = Ico.Check) {
                keep { if (iso in finished) track.clearDaily(iso, DIARY_DONE) else track.saveDaily(listOf(DailyMetric(iso, DIARY_DONE, 1.0, at = System.currentTimeMillis()))) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuietButton("Scan Meal (AI)", Modifier.weight(1f), icon = Ico.Camera) { page = FoodPage.Scan }
                QuietButton("Paste AI Log", Modifier.weight(1f), icon = Ico.Copy) { page = FoodPage.Paste }
            }
        }
    }
    editing?.let { e ->
        // The entry keeps its own numbers. What only the food itself knows, such as its ingredients, comes from there.
        val own = foodOf(e).let { f -> foods.firstOrNull { it.id == e.foodId }?.let { s -> f.copy(ingredients = s.ingredients, allergens = s.allergens, barcode = s.barcode) } ?: f }
        FoodSheet(own, e.amount to e.unit, e.meal, "Save", { editing = null }, delete = { remove(e) }, logged = e, again = { left -> editing = null; againLeft = left; againId = e.id; page = FoodPage.Again }) { f, a, u, m, w, weighed ->
            // One row, by its id. The diary, the totals and Health Connect all follow the database.
            saved("the change to ${e.name}") { dao.updateEntry(e.edited(a, u, m ?: e.meal, w, weighed, f)) == 1 }
        }
    }
    copying?.let { m -> CopyMealPanel(dao, iso, m, { copying = null }) { copyFrom(it, m, "That meal") } }
    quick?.let { (m, old) ->
        QuickAddPanel(iso, m, old, { quick = null }, old?.let { { remove(it) } }) { e -> scope.launch {
            val ok = saved(QUICK) { if (old == null) { dao.log(listOf(e)); true } else dao.updateEntry(e) == 1 }
            toast(context, if (!ok) "That couldn't be saved. Try again." else if (old == null) "Added to ${e.meal}" else "Saved")
        } }
    }
    if (removing.isNotEmpty()) removing.let { l -> ConfirmPanel(if (l.size == 1) "Delete ${l.single().name}?" else "Delete ${l.size} foods?", "This takes ${kcalText(l.sumOf { it.macros.kcal })} kcal off ${l.map { it.meal }.distinct().joinToString(" and ")}.", "Delete", { removing = emptyList() }) { l.forEach { remove(it) }; picked = emptySet() } }
    placing?.let { (l, copy) ->
        val one = l.map { it.meal }.distinct().singleOrNull()
        PlacePanel(if (copy) "Copy ${l.size} ${if (l.size == 1) "food" else "foods"} to" else "Move ${l.size} ${if (l.size == 1) "food" else "foods"} to", if (copy) "Copy" else "Move", if (copy) date.plusDays(1) else date, one, { placing = null }) { day, into ->
            picked = emptySet()
            keep { if (copy) dao.log(copyEntries(l, "$day", into, System.currentTimeMillis())) else l.groupBy { into ?: it.meal }.forEach { (m, some) -> dao.move(some.map { it.id }, "$day", m) } }
            toast(context, "${if (copy) "Copied" else "Moved"} to ${into ?: "the same meals"}${if (day == date) "" else ", ${dayTitle(day)}"}")
        }
    }
    if (calendar) {
        val logged by remember { dao.totals() }.collectAsState(emptyList())
        CalendarPanel(logged.map { it.date }.toSet(), date, { calendar = false }) { calendar = false; epoch = minOf(it, today.plusDays(7)).toEpochDay() }
    }
}

/** A dot on the arrow that leads to a day where meals are waiting. */
@Composable
private fun WaitingDot(on: Boolean, arrow: @Composable () -> Unit) = Box {
    arrow()
    if (on) Box(Modifier.align(Alignment.TopEnd).padding(9.dp).size(7.dp).clip(CircleShape).background(Gold).semantics { contentDescription = "Meals are waiting there" })
}

@Composable
private fun TotalsCard(day: DayNutrition, reported: Macros?, t: Targets, live: Boolean, pending: Int, more: @Composable ColumnScope.() -> Unit) {
    val m = day.macros
    val energy = GoalProgress(m.kcal, t.kcal)
    val other = if (live) "Health Connect" else "Sample data"
    Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Calories", Modifier.weight(1f), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (day.fromFitDash) Badge("FitDash", Pink) else if (m.kcal > 0) Badge(other, Blue)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Sum("%,d".format(t.kcal), "Goal", Ink); Text("−", color = Muted, fontSize = 18.sp)
            Sum(kcalText(m.kcal), "Food", Ink); Text("=", color = Muted, fontSize = 18.sp)
            if (energy.isOver) Sum("%,d".format(energy.over), "over", Gold, Gold) else Sum("%,d".format(energy.left), "Left", Green)
        }
        GoalBar(energy, Gold)
        Rule()
        MacroSection(m.protein, m.carbs, m.fat, t, wide = false)
        if (pending > 0) Text(if (pending == 1) "1 pending meal isn't counted yet." else "$pending pending meals aren't counted yet.", color = Gold, fontSize = 13.sp)
        val also = reported?.kcal?.roundToInt() ?: 0
        if (day.fromFitDash && also > 0) Text("${if (live) other else "The sample data"} also has ${"%,d".format(also)} kcal for this day. Only your FitDash entries are counted.", color = Muted, fontSize = 13.sp)
        else if (!day.fromFitDash && also > 0) Text("From ${if (live) other else "the sample data"}. Once you add a food here, this day counts only what's in FitDash.", color = Muted, fontSize = 13.sp)
        more()
    }
}

@Composable
private fun Sum(value: String, label: String, color: Color, labelColor: Color = Muted) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(value, color = color, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
    Text(label, color = labelColor, fontSize = 12.sp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MealCard(meal: Meal, entries: List<FoodLogEntry>, drafts: List<MealDraft>, open: (MealDraft) -> Unit, tap: (FoodLogEntry) -> Unit, hold: (FoodLogEntry) -> Unit, add: () -> Unit, quick: () -> Unit, yesterday: () -> Unit, copy: () -> Unit, saveRecipe: () -> Unit,
    picked: Set<Long>, shut: Boolean, fold: () -> Unit, select: (List<FoodLogEntry>) -> Unit, move: (List<FoodLogEntry>) -> Unit, delete: (List<FoodLogEntry>) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().card()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clip(SmallShape).clickable(enabled = entries.isNotEmpty(), onClickLabel = if (shut) "Expand" else "Collapse", onClick = fold).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column { Text(meal.name, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold); if (entries.isNotEmpty()) Text(entries.map { it.macros }.total().macroLine(), color = Muted, fontSize = 12.sp) }
                if (entries.isNotEmpty()) Icon24(if (shut) Ico.Down else Ico.Up, if (shut) "Expand $meal" else "Collapse $meal", Muted, 16.dp)
            }
            Text(if (entries.isEmpty()) "" else "${kcalText(entries.sumOf { it.macros.kcal })} kcal", color = Gold, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Box {
                IconBtn(Ico.More, "$meal options", Muted) { menu = true }
                Menu(menu, { menu = false }) {
                    MenuItem("Copy Yesterday") { menu = false; yesterday() }
                    MenuItem("Copy Meal") { menu = false; copy() }
                    if (entries.isNotEmpty()) { MenuItem("Save as Recipe") { menu = false; saveRecipe() }; MenuItem("Select All") { menu = false; select(entries) }; MenuItem("Move All") { menu = false; move(entries) } }
                }
            }
        }
        if (!shut || picked.isNotEmpty()) diaryRows(entries).forEach { r ->
            Rule()
            when (r) {
                is DiaryRow.One -> EntryRow(r.entry, picked, false, tap, hold)
                is DiaryRow.Plate -> {
                    var spread by rememberSaveable(r.scan) { mutableStateOf(true) }
                    PlateHead(r, spread, { spread = !spread }, { select(r.entries) }, { move(r.entries) }) { delete(r.entries) }
                    if (spread || picked.isNotEmpty()) r.entries.forEach { e -> Rule(); EntryRow(e, picked, true, tap, hold) }
                }
            }
        }
        drafts.forEach { d -> Rule(); DraftRow(d) { open(d) } }
        Rule()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(role = Role.Button, onClick = add).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon24(Ico.Plus, null, Accent, 18.dp)
                Text("Add Food", Modifier.padding(start = 8.dp), color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
            Text(QUICK, Modifier.clickable(role = Role.Button, onClick = quick).padding(horizontal = 16.dp, vertical = 13.dp), color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** The day's own mark that everything is in the diary. */
const val DIARY_DONE = "diary_done"

/** One food in the diary. `inside` is for the ones that belong to a scanned plate. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryRow(e: FoodLogEntry, picked: Set<Long>, inside: Boolean, tap: (FoodLogEntry) -> Unit, hold: (FoodLogEntry) -> Unit) {
    Row(Modifier.fillMaxWidth().background(if (e.id in picked) Accent.copy(alpha = 0.18f) else Color.Transparent).combinedClickable(onClickLabel = if (picked.isEmpty()) "Edit" else "Select", onLongClickLabel = "Select", onLongClick = { hold(e) }) { tap(e) }.padding(start = if (inside) 30.dp else 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (picked.isNotEmpty()) { Tick(e.id in picked); Spacer(Modifier.width(10.dp)) }
        Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(e.name, color = Ink, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (e.isQuick) quickLine(e) else listOf(e.amountText, e.brand).filter { it.isNotBlank() }.joinToString(", "), color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val ai = e.source.byAi
            val byReference = e.basis == WeightBasis.REFERENCE_ESTIMATE
            val wasted = wasteTag(e.waste, if (foodOf(e).ml) "ml" else "g")
            if (ai || e.basis != null || wasted != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (wasted != null) Badge(wasted, Muted)
                if (ai) SourceBadge(e.source.label)
                BasisBadge(e.basis)
                // A weighed part leaves little to doubt
                if (byReference && e.confidence != null) ConfidenceBadge(e.confidence)
            }
        }
        Text(kcalText(e.macros.kcal), color = Ink, fontSize = 15.sp)
    }
}

/** Meals from the last two weeks, to log again as they were. */
@Composable
private fun CopyMealPanel(dao: FoodDao, date: String, into: Meal, close: () -> Unit, copy: (List<FoodLogEntry>) -> Unit) {
    var meals by remember { mutableStateOf<List<List<FoodLogEntry>>?>(null) }
    LaunchedEffect(Unit) {
        meals = dao.entriesSince(LocalDate.now().minusDays(14).toString()).groupBy { it.date to it.meal }.filterKeys { it != date to into }.toList()
            .sortedWith(compareByDescending<Pair<Pair<String, Meal>, List<FoodLogEntry>>> { it.first.first }.thenBy { it.first.second != into }).map { it.second }
    }
    Panel("Copy a meal to $into", close) {
        if (meals?.isEmpty() == true) Text("Meals from the last two weeks show up here.", color = Muted, fontSize = 15.sp)
        meals.orEmpty().forEach { m ->
            Column(Modifier.fillMaxWidth().clip(SmallShape).clickable { copy(m); close() }.padding(vertical = 8.dp, horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${dayTitle(LocalDate.parse(m.first().date))}, ${m.first().meal}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(m.joinToString(", ") { it.name }, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(m.map { it.macros }.total().short(), color = Gold, fontSize = 13.sp)
            }
        }
    }
}

private enum class FoodTab(val label: String) { All("All"), Recent("Recent"), Mine("My Foods"), Recipes("Recipes") }

/** Search and pick a food. Used for meals, and for a recipe's ingredients, where `mealChanged` is null and recipes are left out. */
@Composable
private fun AddFoodScreen(dao: FoodDao, foods: List<FoodItem>, recipes: List<Recipe>, aiReady: Boolean, title: String, subtitle: String, meal: Meal, mealChanged: ((Meal) -> Unit)?, date: String,
    scan: () -> Unit, paste: () -> Unit, back: () -> Unit, begin: String? = null, pick: (FoodItem, Double, FoodUnit) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableStateOf(FoodTab.All) }
    var results by remember { mutableStateOf<FoodResults?>(null) }
    var chosen by remember { mutableStateOf<FoodItem?>(null) }
    var editing by remember { mutableStateOf<FoodItem?>(null) }
    var recipe by remember { mutableStateOf<Recipe?>(null) }
    var copying by remember { mutableStateOf(false) }
    var quickly by remember { mutableStateOf(false) }
    var forgetting by remember { mutableStateOf<FoodItem?>(null) }
    var coding by rememberSaveable { mutableStateOf(begin == "barcode") }
    var begun by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(begin, foods, recipes) {
        val id = begin?.substringAfter(':', "")?.toLongOrNull() ?: return@LaunchedEffect
        if (begun) return@LaunchedEffect
        if (begin.startsWith("food:")) foods.firstOrNull { it.id == id }?.let { chosen = it; begun = true }
        if (begin.startsWith("recipe:")) recipes.firstOrNull { it.saved.id == id && it.ingredients.isNotEmpty() }?.let { recipe = it; begun = true }
    }
    // The food whose label is being scanned, with what's known about it so far
    var labeling by remember { mutableStateOf<FoodItem?>(null) }
    // What was read off a label, while it's being checked
    var reading by remember { mutableStateOf<NutritionLabel?>(null) }
    var meals by remember { mutableStateOf(false) }
    var estimating by remember { mutableStateOf(false) }
    var linking by remember { mutableStateOf(false) }
    var problem by remember(query) { mutableStateOf<String?>(null) }
    // Each keystroke cancels the last search. The phone's own foods answer at once, and the databases wait for a pause in typing.
    LaunchedEffect(query, foods.size) { if (query.isBlank()) results = null else FoodSources.search(context).search(query).collect { results = it } }

    recipe?.let { r -> RecipeScreen(dao, foods, aiReady, r) { recipe = null }; return }
    labeling?.let { base ->
        LabelScannerScreen({ labeling = null }, { labeling = null; editing = base }) { l -> labeling = null; reading = l; editing = l.food(base) }
        return
    }
    if (coding) {
        BarcodeScannerScreen(foods, { coding = false }, { base -> coding = false; labeling = base }, { base -> coding = false; editing = base }) { f ->
            coding = false
            // Kept from the first scan on, so the next one is instant and works without a connection
            scope.launch { chosen = attempt { dao.keep(f) }.getOrDefault(f) }
        }
        return
    }

    fun quick(f: FoodItem) = f.usual.let { (a, u) -> pick(f, a, u) }
    fun estimate() {
        if (estimating) return
        estimating = true; problem = null
        scope.launch {
            try { editing = estimateFood(context, query.trim()) } catch (e: IOException) { problem = e.message } finally { estimating = false }
        }
    }
    val canEstimate = sourceOn(context, FoodSource.GEMINI)
    @Composable fun Estimate() = Row(Modifier.fillMaxWidth().card().clickable(enabled = aiReady && !estimating) { estimate() }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (estimating) "Estimating…" else "Estimate with AI", color = Violet, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(problem ?: if (aiReady) "An AI estimate of \"${query.trim()}\" for homemade or mixed dishes. You can edit it first." else "Set up a free AI in Settings under AI Provider, or use Paste AI Log, which needs none.", color = if (problem != null) Orange else Muted, fontSize = 13.sp)
        }
        Icon24(Ico.Right, null, Violet, 18.dp)
    }

    Page({
        TopBar(title, back, subtitle = subtitle) {
            if (mealChanged != null) Box {
                Row(Modifier.clip(SmallShape).border(1.dp, Line, SmallShape).clickable(role = Role.DropdownList) { meals = true }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(meal.name, color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium); Spacer(Modifier.width(4.dp)); Icon24(Ico.Down, null, Accent, 16.dp)
                }
                Menu(meals, { meals = false }) { Meal.entries.forEach { m -> MenuItem(m.name, m == meal) { meals = false; mealChanged(m) } } }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Entry(query, { query = it }, null, Modifier.weight(1f), placeholder = "Search for a food")
            if (query.isNotEmpty()) IconBtn(Ico.Close, "Clear search", Muted) { query = "" }
            IconBtn(Ico.Barcode, "Scan barcode") { coding = true }
            IconBtn(Ico.Label, "Scan nutrition label") { labeling = blankFood(query.trim()) }
        }
        val tabs = FoodTab.entries.filter { it != FoodTab.Recipes || mealChanged != null }
        Segments(tabs.map { it.label }, tabs.indexOf(tab), Modifier.padding(vertical = 10.dp), compact = true) { tab = tabs[it] }
    }) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(top = pagePad.top, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (tab) {
                FoodTab.All -> if (query.isBlank()) {
                    if (mealChanged != null) item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            QuietButton(QUICK, Modifier.fillMaxWidth(), icon = Ico.Plus) { quickly = true }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { QuietButton("Scan Meal (AI)", Modifier.weight(1f), icon = Ico.Camera, onClick = scan); QuietButton("Paste AI Log", Modifier.weight(1f), icon = Ico.Copy, onClick = paste) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                QuietButton("Copy Yesterday", Modifier.weight(1f)) { scope.launch {
                                    val old = dao.entriesOf(LocalDate.parse(date).minusDays(1).toString(), meal)
                                    if (old.isEmpty()) toast(context, "No $meal the day before") else { dao.log(copyEntries(old, date, meal, System.currentTimeMillis())); toast(context, "Copied ${old.size} to $meal") } } }
                                QuietButton("Copy Meal", Modifier.weight(1f)) { copying = true }
                            }
                        }
                    }
                    rows("Recent", recentFoods(foods).take(12), "Foods you log show up here. Search above to find the first one.", { chosen = it }, { forgetting = it }) { quick(it) }
                } else results?.let { r ->
                    val poor = !r.searching && poorResults(r)
                    searchTrouble(r.states, FoodSources.usda(context).hasKey)?.let { why -> item { TroubleLine(why) } }
                    if (canEstimate && poor) item { Estimate() }
                    items(r.items) { f -> FoodRow(f, { chosen = f }) { quick(f) } }
                    if (r.items.isEmpty() && !r.searching) item { Text("Nothing found for \"${query.trim()}\".", color = Muted, fontSize = 15.sp) }
                    item { SourceStates(r.states) }
                    if (r.items.any { it.source == FoodSource.FATSECRET }) item { Text("Powered by fatsecret", color = Muted, fontSize = 12.sp) }
                    if (canEstimate && !poor) item { Estimate() }
                    item { NewFood({ editing = blankFood(query.trim()) }) { labeling = blankFood(query.trim()) } }
                }
                FoodTab.Recent -> rows(null, recentFoods(foods).filter { query.isBlank() || it in findSaved(query, foods) }.take(60), "Foods you log show up here.", { chosen = it }, { forgetting = it }) { quick(it) }
                FoodTab.Mine -> {
                    item { NewFood({ editing = blankFood(query.trim()) }) { labeling = blankFood(query.trim()) } }
                    rows(null, foods.filter { it.mine && (query.isBlank() || it in findSaved(query, foods)) }.sortedBy { it.name.lowercase() }, "Foods you create or edit show up here.", { chosen = it }) { quick(it) }
                }
                FoodTab.Recipes -> {
                    item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { QuietButton("New Recipe", Modifier.weight(1f), icon = Ico.Plus) { recipe = Recipe(SavedRecipe(name = query.trim()), emptyList()) }; QuietButton("From a Link", Modifier.weight(1f), icon = Ico.Link) { linking = true } } }
                    val shown = recipes.filter { r -> foodWords(query).all { w -> foodWords(r.saved.name + " " + r.saved.tags.orEmpty()).any { it.startsWith(w) } } }.sortedWith(compareByDescending<Recipe> { it.saved.lastUsed }.thenBy { it.saved.name.lowercase() })
                    if (shown.isEmpty()) item { Text("Save a dish here to log it again with one tap on +.", color = Muted, fontSize = 15.sp) }
                    items(shown, key = { it.saved.id }) { r -> FoodRow(r.food, { recipe = r }) { quick(r.food) } }
                }
            }
        }
    }
    chosen?.let { f ->
        FoodSheet(f, f.usual, if (mealChanged == null) null else meal, "Add", { chosen = null }, edit = { chosen = null; editing = f }) { picked, a, u, m, _, _ -> if (m != null) mealChanged?.invoke(m); pick(picked, a, u); true }
    }
    editing?.let { f ->
        FoodEditor(f, { editing = null; reading = null }, if (f.id > 0) ({ scope.launch { dao.deleteFood(f) } }) else null, reading) { done -> scope.launch { chosen = dao.keep(done.copy(mine = true)) } }
    }
    if (linking) RecipeLinkPanel({ linking = false }) { recipe = it }
    forgetting?.let { f -> ConfirmPanel("Remove ${f.name} from Recent?", if (f.mine) "It stays in My Foods, and what you logged stays in your diary." else "What you logged stays in your diary, and a search finds it again.", "Remove", { forgetting = null }) { scope.launch { dao.forget(f) } } }
    if (quickly) QuickAddPanel(date, meal, null, { quickly = false }, null) { e -> scope.launch {
        val ok = saved(QUICK) { dao.log(listOf(e)); true }
        toast(context, if (ok) "Added to ${e.meal}" else "That couldn't be saved. Try again.")
    } }
    if (copying) CopyMealPanel(dao, date, meal, { copying = false }) { m -> scope.launch { dao.log(copyEntries(m, date, meal, System.currentTimeMillis())); toast(context, "Copied ${m.size} to $meal") } }
}

fun blankFood(name: String) = FoodItem(name = name, source = FoodSource.LOCAL, kcal = 0.0, protein = null, carbs = null, fat = null)

/** Making a food: by typing its numbers, or by reading them off its label. */
@Composable
private fun NewFood(type: () -> Unit, scan: () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    QuietButton("Create a Food", Modifier.weight(1f), icon = Ico.Plus, onClick = type)
    QuietButton("Scan Label", Modifier.weight(1f), icon = Ico.Label, onClick = scan)
}

/** Why foods may be missing below. Quiet, because what was found is still good. */
@Composable
private fun TroubleLine(why: String) = Row(Modifier.fillMaxWidth().clip(SmallShape).background(Gold.copy(alpha = 0.13f)).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Icon24(Ico.Alert, null, Gold, 17.dp)
    Text(why, Modifier.weight(1f), color = Ink, fontSize = 13.sp)
}

private fun LazyListScope.rows(title: String?, foods: List<FoodItem>, empty: String, tap: (FoodItem) -> Unit, hold: ((FoodItem) -> Unit)? = null, quick: (FoodItem) -> Unit) {
    if (title != null && foods.isNotEmpty()) item { SectionBar(title) }
    if (foods.isEmpty()) item { Text(empty, color = Muted, fontSize = 15.sp) }
    items(foods, key = { it.id }) { f -> FoodRow(f, { tap(f) }, hold?.let { { it(f) } }) { quick(f) } }
    if (hold != null && foods.isNotEmpty()) item { Text("Hold a food to take it off this list.", Modifier.padding(horizontal = 4.dp), color = Muted, fontSize = 13.sp) }
}

/** A tap opens the logging sheet, and + logs the amount shown right away. */
@Composable
private fun FoodRow(f: FoodItem, tap: () -> Unit, hold: (() -> Unit)? = null, quick: () -> Unit) {
    val (amount, unit) = f.usual
    Row(Modifier.fillMaxWidth().card().combinedClickable(onLongClickLabel = if (hold == null) null else "Remove from Recent", onLongClick = hold, onClick = tap).padding(start = 14.dp, top = 9.dp, bottom = 9.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(f.name, color = Ink, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf("${kcalText(f.macros(amount, unit).kcal)} kcal", f.amountText(amount, unit), f.brand).filter { it.isNotBlank() }.joinToString(", "), color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SourceBadges(f)
        }
        IconBtn(Ico.Plus, "Add ${f.name}", Accent, onClick = quick)
    }
}

/** Runs a change to the diary. When it doesn't work, that's logged and false comes back, so the screen can say so. */
suspend fun saved(what: String, change: suspend () -> Boolean): Boolean = try {
    change().also { if (!it) Log.e("FitDash", "Couldn't save $what: the entry is gone") }
} catch (e: CancellationException) { throw e } catch (e: Exception) { Log.e("FitDash", "Couldn't save $what", e); false }

fun stateColor(s: SourceState) = when (s) {
    SourceState.Ready, SourceState.Done -> Green
    SourceState.Searching -> Ink
    SourceState.Off, SourceState.KeyMissing -> Muted
    SourceState.RateLimited, SourceState.Slow -> Gold
    else -> Orange
}

/** What each database is doing, so a missing result is never a mystery. */
@Composable
private fun SourceStates(states: Map<FoodSource, SourceState>) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        states.filterValues { it != SourceState.Off }.forEach { (source, s) -> Badge("${source.label}: ${if (s == SourceState.Ready) "Keep typing" else s.label}", stateColor(s)) }
    }
}

/**
 * The logging sheet: how much, in which unit, for which meal, with the numbers following along. `logged` is set for
 * a food that's in the diary already, which can also lose its bones or be estimated `again`. The last value for `done` says if it was weighed, or null.
 * The sheet only closes once `done` says it's saved. */
@Composable
fun FoodSheet(food: FoodItem, start: Pair<Double, FoodUnit>, meal: Meal?, action: String, close: () -> Unit, delete: (() -> Unit)? = null, edit: (() -> Unit)? = null, logged: FoodLogEntry? = null, again: ((Waste) -> Unit)? = null, done: suspend (FoodItem, Double, FoodUnit, Meal?, Waste, Boolean?) -> Boolean) {
    val context = LocalContext.current
    // The food itself, in whichever of its units is picked
    var item by remember { mutableStateOf(food) }
    var unit by remember { mutableStateOf(start.second.takeIf { it in food.units } ?: food.units.first()) }
    // The field shows two decimals. This is the amount behind it until you type one, so going to grams and back to pieces ends up exactly where it began.
    var exact by remember { mutableDoubleStateOf(start.first) }
    var text by remember { mutableStateOf(fmt(start.first)) }
    var into by remember { mutableStateOf(meal) }
    val amount = (if (text == fmt(exact)) exact else number(text))?.takeIf { it > 0 && it <= 100_000 }
    val full = item.macros(amount ?: 0.0, unit)
    var waste by remember { mutableStateOf(logged?.waste ?: Waste()) }
    // A food without a weight keeps what you typed for one portion, so it follows the amount
    var each by remember { mutableStateOf(logged?.served?.div(start.first.takeIf { it > 0 } ?: 1.0)) }
    val known = item.grams(amount ?: 0.0, unit)
    val served = known ?: each?.times(amount ?: 0.0)
    // Bones the numbers leave out grow and shrink with the portion they're in
    val left = if (logged?.inedibleGrams != null) waste.copy(inedible = logged.inedibleGrams).sized(logged.served, served) else waste
    val m = full * eatenShare(served, left)
    // Whether it was weighed only matters for estimates. Typing in grams for one that was judged by a hand or an object says it has been now.
    val estimate = logged != null && known != null && (logged.source.byAi || logged.basis != null)
    var weighed by remember { mutableStateOf(logged?.basis == WeightBasis.SCALE_GRAMS) }
    fun typed(s: String) { text = s; if (logged?.basis == WeightBasis.REFERENCE_ESTIMATE && unit != FoodUnit.SERVING) weighed = true }
    // Always handed on as { finish() }. References to a local function count as equal, so Compose would keep an old one with an old amount in it.
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun finish() {
        if (amount == null || saving) return
        saving = true
        scope.launch {
            // Finishes even if the sheet is swiped away meanwhile
            val ok = withContext(NonCancellable) { done(item, amount, unit, into, left.copy(served = served), weighed.takeIf { estimate }) }
            saving = false
            failed = !ok
            if (ok) close()
        }
    }
    Panel(food.name, close, listOfNotNull("Cancel" to close, delete?.let { "Delete" to { it(); close() } }, action to if (amount == null) null else ({ finish() }))) {
        if (failed) Text("That couldn't be saved. Nothing was changed. Try again.", color = Red, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (food.brand.isNotBlank()) Text(food.brand, Modifier.weight(1f, fill = false), color = Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            SourceBadges(food)
        }
        logged?.localImageUri?.let { name -> draftImage(name, 2)?.let {
            Image(it, "Your meal", Modifier.fillMaxWidth().height(150.dp).clip(SmallShape), contentScale = ContentScale.Crop)
            AngleRow(remember(name) { DraftPhotos.angles(context, name) })
            Text("Kept until ${LocalDate.parse(logged.date).plusDays(PHOTO_DAYS).format(DateTimeFormatter.ofPattern("MMM d", Locale.US))}, to look back or estimate again", color = Muted, fontSize = 13.sp)
        } }
        if (logged != null) Text("Update Weight / Size", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Stepper("Amount", text, { typed(it) }, KeyboardType.Decimal) { up ->
            val step = if (unit == FoodUnit.GRAM) 10.0 else if (unit == FoodUnit.SERVING && item.counted?.measure == false) 1.0 else 0.5
            typed(fmt(((amount ?: 0.0) + if (up) step else -step).coerceAtLeast(if (unit == FoodUnit.GRAM) 1.0 else 0.5)))
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Serving", color = Muted, fontSize = 14.sp)
            val sizes = item.sizes
            Picker(sizes.map { item.sizeLabel(it) }, sizes.indexOfFirst { it.unit == unit && (it.serving == null || it.serving.label == item.counted?.label) }) { i ->
                // Keeps the same weight, so 5 pieces of 18 g become 90 x 1 g, and 5 pieces again
                val next = item.having(sizes[i])
                val grams = item.grams(amount ?: 1.0, unit)
                val each = next.grams(1.0, sizes[i].unit)
                if (grams != null && each != null && each > 0) { exact = grams / each; text = fmt(exact) }
                item = next
                unit = sizes[i].unit
            }
            item.counted?.takeIf { unit == FoodUnit.SERVING }?.let { one ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("1 ${one.label} is ${item.macros(1.0, FoodUnit.SERVING).short()}", Modifier.weight(1f), color = Muted, fontSize = 13.sp)
                    // Weighing one of them beats any estimate, and the rest of the food stays as it is per gram
                    key(one.label) {
                        var heavy by remember { mutableStateOf(fmt(tenth(one.grams))) }
                        Entry(heavy, { heavy = it; number(it)?.takeIf { g -> g in 0.1..5000.0 }?.let { g -> item = item.oneWeighs(g); if (logged?.basis == WeightBasis.REFERENCE_ESTIMATE) weighed = true } }, "Each (g)", Modifier.width(104.dp), KeyboardType.Decimal)
                    }
                }
            }
        }
        if (estimate) CheckRow("Weighed on a scale", weighed, if (logged.basis == WeightBasis.REFERENCE_ESTIMATE) "Changes its badge from Ref Est. to Scale" else null) { weighed = it }
        if (into != null) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Meal", color = Muted, fontSize = 14.sp)
            MealPicker(into!!) { into = it }
        }
        Row(Modifier.fillMaxWidth().clip(SmallShape).background(Well).padding(vertical = 13.dp, horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            Sum(kcalText(m.kcal), "kcal", Gold)
            Sum(food.protein?.let { "${fmt(tenth(m.protein))} g" } ?: "?", "Protein", Pink); Sum(food.carbs?.let { "${fmt(tenth(m.carbs))} g" } ?: "?", "Carbs", Teal); Sum(food.fat?.let { "${fmt(tenth(m.fat))} g" } ?: "?", "Fat", Violet)
        }
        FoodExtras(item)
        if (logged != null && m.short() != logged.macros.short()) Text("Was ${logged.macros.short()}", color = Muted, fontSize = 13.sp)
        if (logged != null) WasteSection(served?.takeIf { it > 0 }, full, left, { w ->
            if (known == null && w.served != waste.served) each = w.served?.div(amount ?: 1.0)
            waste = w
        }, if (food.ml) "ml" else "g", askServed = known == null, ai = logged.source.byAi, said = "${logged.name}. ${logged.mealNote.orEmpty()} ${logged.note}", again = again, save = { finish() })
        if (again != null) QuietButton("Re-estimate (AI / Paste)", Modifier.fillMaxWidth()) { again(left) }
        if (!food.complete) Text("This entry doesn't list every macro. The missing ones count as 0.", color = Orange, fontSize = 13.sp)
        if (food.source.byAi) Text("An AI estimate." + if (food.note.isBlank()) "" else " Assumed: ${food.note}", color = Violet, fontSize = 13.sp)
        else if (food.note.isNotBlank()) Text(food.note, color = Violet, fontSize = 13.sp)
        if (edit != null && food.source != FoodSource.RECIPE) QuietButton("Edit Food", Modifier.fillMaxWidth(), icon = Ico.Pencil, onClick = edit)
    }
}

/** Creates or corrects a food. Estimates are checked here before they're saved to My Foods. */
@Composable
private fun FoodEditor(food: FoodItem, close: () -> Unit, delete: (() -> Unit)?, read: NutritionLabel? = null, save: (FoodItem) -> Unit) {
    // A label and an AI both count by the serving, so that's how their numbers are shown
    val byServing = food.perServing || ((food.source.byAi || read != null) && food.servingGrams != null)
    val shown = if (byServing && !food.perServing) food.servingGrams!! / 100 else 1.0
    fun start(x: Double?) = if (read == null && food.kcal == 0.0 && food.protein == null) "" else x?.let { fmt(tenth(it * shown)) }.orEmpty()
    var name by remember { mutableStateOf(food.name) }
    var brand by remember { mutableStateOf(food.brand) }
    var serving by remember { mutableStateOf(byServing) }
    var grams by remember { mutableStateOf(food.servingGrams?.let { fmt(tenth(it)) }.orEmpty()) }
    var label by remember { mutableStateOf(food.servingText) }
    // Calories that couldn't be read stay empty. A food without any would look like it has none.
    var kcal by remember { mutableStateOf(if (read != null && read.kcal == null) "" else start(food.kcal)) }
    var protein by remember { mutableStateOf(start(food.protein)) }
    var carbs by remember { mutableStateOf(start(food.carbs)) }
    var fat by remember { mutableStateOf(start(food.fat)) }
    // As typed, for what the other fields are for
    var more by remember { mutableStateOf(readNutrition(food.nutrients).scaledBy(shown)) }
    var ingredients by remember { mutableStateOf(food.ingredients.orEmpty()) }
    val weight = number(grams)?.takeIf { it in 0.5..5000.0 }
    val energy = number(kcal)
    val macros = listOf(protein, carbs, fat).map { number(it) }
    val x = if (serving && weight != null) 100 / weight else 1.0
    val wrong = when {
        name.isBlank() || energy == null -> null
        (!serving || weight != null) && energy * x > 950 -> "No food has that many calories per 100 g. Check the numbers and the serving weight."
        (!serving || weight != null) && macros.filterNotNull().sum() * x > 106 -> "The macros weigh more than the food itself. Check the numbers and the serving weight."
        else -> null
    }
    val ready = name.isNotBlank() && energy != null && wrong == null
    Panel(if (read != null) "Review & Save Food" else if (food.source.byAi) "Check the estimate" else if (food.id > 0) "Edit Food" else "New Food", close, listOfNotNull("Cancel" to close, delete?.let { "Delete" to { it(); close() } }, "Save" to if (!ready) null else ({
        val next = food.copy(name = name.trim(), brand = brand.trim(), kcal = energy * x, protein = macros[0]?.times(x), carbs = macros[1]?.times(x), fat = macros[2]?.times(x),
            perServing = serving && weight == null, lastAmount = null, lastUnit = null, nutrients = more.scaledBy(x).json(), ingredients = ingredients.trim().ifEmpty { null }).served(label.trim(), weight)
        // A new estimate starts with as many as you asked about
        save(if (food.id == 0L && next.servings != null) next.copy(lastAmount = food.lastAmount, lastUnit = food.lastUnit) else next)
        close()
    }))) {
        if (food.source.byAi) Text("This is an AI estimate, not a database entry. Check it before saving to My Foods." + if (food.note.isBlank()) "" else " It assumed: ${food.note}", color = Violet, fontSize = 14.sp)
        if (read != null) {
            Text(if (read.complete && read.amount != null) "Read from the label, for one serving. Compare it with the package before you save." else "Not everything on the label could be read. Fill in what's empty, for one serving.", color = if (read.complete && read.amount != null) Muted else Gold, fontSize = 14.sp)
            food.barcode?.let { Text("Saved with barcode $it, so it scans from now on.", color = Muted, fontSize = 13.sp) }
        }
        Entry(name, { name = it }, "Name")
        Entry(brand, { brand = it }, "Brand, optional")
        Segments(listOf("Per 100 ${if (food.ml) "ml" else "g"}", "Per serving"), if (serving) 1 else 0, compact = true) { serving = it == 1 }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Entry(label, { label = it }, "Serving, such as 1 cup", Modifier.weight(1.3f)); Entry(grams, { grams = it }, "Weight (${if (food.ml) "ml" else "g"})", Modifier.weight(1f), KeyboardType.Decimal)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(kcal, { kcal = it }, "Calories", Modifier.weight(1f), KeyboardType.Decimal); Entry(protein, { protein = it }, "Protein (g)", Modifier.weight(1f), KeyboardType.Decimal) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(carbs, { carbs = it }, "Carbs (g)", Modifier.weight(1f), KeyboardType.Decimal); Entry(fat, { fat = it }, "Fat (g)", Modifier.weight(1f), KeyboardType.Decimal) }
        NutrientFields(readNutrition(food.nutrients), shown) { more = it }
        Entry(ingredients, { ingredients = it.take(2000) }, "Ingredients, optional", singleLine = false)
        val sum = macros[0]?.let { p -> macros[1]?.let { c -> macros[2]?.let { f -> p * 4 + c * 4 + f * 9 } } }
        if (wrong != null) Text(wrong, color = Red, fontSize = 13.sp)
        else if (read != null && sum != null && energy != null && kotlin.math.abs(sum - energy) > maxOf(40.0, energy * 0.3)) Text("The macros add up to about ${fmt(sum.roundToInt().toDouble())} kcal, which doesn't fit the calories. One of the numbers may be misread. Fiber and sweeteners can also explain it.", color = Gold, fontSize = 13.sp)
        else if (serving && weight == null) Text("Without a weight, this food can only be logged by the serving.", color = Muted, fontSize = 13.sp)
    }
}

/** Every recipe, to log, plan, change or scale. The same ones are in Add Food, where a dish is logged with one tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecipesScreen(w: World, aiReady: Boolean, back: () -> Unit) {
    val context = LocalContext.current
    val dao = remember { database(context).food() }
    val track = rememberTrack()
    val foods by remember { dao.foods() }.collectAsState(emptyList())
    val all = rememberRecipes()
    var query by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Recipe?>(null) }
    var linking by remember { mutableStateOf(false) }
    var planning by remember { mutableStateOf<Recipe?>(null) }
    var logging by remember { mutableStateOf<Recipe?>(null) }
    editing?.let { r -> RecipeScreen(dao, foods, aiReady, r) { editing = null }; return }
    val tags = remember(all) { all.flatMap { it.saved.labels }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }.map { it.first }.take(12) }
    val shown = all.filter { r -> (tag == null || tag in r.saved.labels) && foodWords(query).all { x -> foodWords(r.saved.name + " " + r.saved.tags.orEmpty()).any { it.startsWith(x) } } }.sortedWith(compareByDescending<Recipe> { it.saved.lastUsed }.thenBy { it.saved.name.lowercase() })
    Page({
        TopBar(Section.RECIPES.title, back, "Back to dashboard", root = true) { IconBtn(Ico.Link, "Recipe from a link") { linking = true }; IconBtn(Ico.Plus, "New recipe") { editing = Recipe(SavedRecipe(name = ""), emptyList()) } }
        SectionTabs(Section.RECIPES, w.open)
        if (all.size > 5) Entry(query, { query = it }, null, Modifier.fillMaxWidth().padding(bottom = 10.dp), placeholder = "Search your recipes")
    }, Tab.FOOD) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(top = pagePad.top, bottom = pagePad.bottom + 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tags.isNotEmpty()) item { Chips(tags, { tags[it] == tag }) { i -> tag = tags[i].takeIf { it != tag } } }
            if (all.isEmpty()) item { Group {
                Text("No recipes yet", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("Put a dish together from foods once. After that it's one tap to log, any number of servings to cook, and it can go into your meal plan.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
                MainButton("New Recipe", Modifier.fillMaxWidth()) { editing = Recipe(SavedRecipe(name = ""), emptyList()) }
                QuietButton("Import from a Link", Modifier.fillMaxWidth(), icon = Ico.Link) { linking = true }
            } }
            else if (shown.isEmpty()) item { Caption("No recipe fits.") }
            items(shown, key = { it.saved.id }) { r -> Column(Modifier.fillMaxWidth().card().clickable(onClickLabel = "Open ${r.saved.name}") { editing = r }.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(r.saved.name, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(r.perServing.short() + " a serving", color = Muted, fontSize = 13.sp)
                val time = (r.saved.prep ?: 0) + (r.saved.cook ?: 0)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull("${fmt(r.saved.servings)} servings", if (time > 0) duration(time) else null, r.saved.labels.joinToString().ifEmpty { null }).joinToString(" • "), Modifier.weight(1f), color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconBtn(Ico.Calendar, "Plan ${r.saved.name}", Muted) { planning = r }
                    IconBtn(Ico.Plus, "Log ${r.saved.name}", Accent) { logging = r }
                }
            } }
        }
    }
    if (linking) RecipeLinkPanel({ linking = false }) { editing = it }
    planning?.let { r -> PlacePanel("Plan ${r.saved.name}", "Plan", LocalDate.now(), mealAt(LocalTime.now().hour), { planning = null }) { day, meal ->
        planning = null
        r.perServing.let { m -> keep { track.plan(listOf(PlannedMeal(date = "$day", meal = meal ?: Meal.entries.first(), name = r.saved.name, recipeId = r.saved.id, kcal = m.kcal, protein = m.protein, carbs = m.carbs, fat = m.fat))) } }
        toast(context, "Planned for ${dayTitle(day)}")
    } }
    logging?.let { r -> r.food.let { f -> FoodSheet(f, f.usual, mealAt(LocalTime.now().hour), "Add", { logging = null }) { picked, a, u, m, _, _ ->
        keep { dao.logFood(picked, a, u, "${LocalDate.now()}", m ?: mealAt(LocalTime.now().hour), System.currentTimeMillis()) }; toast(context, "Added to ${m ?: mealAt(LocalTime.now().hour)}"); true } } }
}

/** Builds a recipe from foods. The totals follow the ingredients. */
@Composable
private fun RecipeScreen(dao: FoodDao, foods: List<FoodItem>, aiReady: Boolean, recipe: Recipe, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(recipe.saved.name) }
    var servings by remember { mutableStateOf(fmt(recipe.saved.servings)) }
    val parts = remember { recipe.ingredients.toMutableStateList() }
    var picking by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    if (picking) {
        BackHandler { picking = false }
        AddFoodScreen(dao, foods, emptyList(), aiReady, "Add Ingredient", name.ifBlank { "New recipe" }, Meal.Dinner, null, LocalDate.now().toString(), {}, {}, { picking = false }) { f, a, u ->
            // Remembered too, so it's quick to find the next time
            scope.launch { val kept = if (f.source == FoodSource.RECIPE) f else dao.keep(f); parts.add(ingredientOf(kept, a, u)) }
            picking = false
        }
        return
    }
    BackHandler(onBack = back)
    val count = number(servings)?.takeIf { it > 0 }
    var prep by remember { mutableStateOf(recipe.saved.prep?.toString().orEmpty()) }
    var cook by remember { mutableStateOf(recipe.saved.cook?.toString().orEmpty()) }
    var steps by remember { mutableStateOf(recipe.saved.steps.orEmpty()) }
    var tags by remember { mutableStateOf(recipe.saved.tags.orEmpty()) }
    var scaling by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val now = Recipe(recipe.saved.copy(name = name.trim(), servings = count ?: 1.0, prep = prep.trim().toIntOrNull()?.takeIf { it in 1..10_000 }, cook = cook.trim().toIntOrNull()?.takeIf { it in 1..10_000 }, steps = steps.trim().ifEmpty { null },
        tags = tags.split(",").map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }), parts)
    Page({
        TopBar(if (recipe.saved.id > 0) "Edit Recipe" else "New Recipe", back) {
            if (recipe.saved.id > 0) IconBtn(Ico.Trash, "Delete recipe", Red) { scope.launch { dao.clearIngredients(recipe.saved.id); dao.deleteRecipe(recipe.saved.id) }; back() }
        }
    }) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Entry(name, { name = it }, "Name")
            Entry(servings, { servings = it }, "Servings it makes", keyboard = KeyboardType.Decimal)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(prep, { prep = it }, "Prep (min)", Modifier.weight(1f), KeyboardType.Number); Entry(cook, { cook = it }, "Cooking (min)", Modifier.weight(1f), KeyboardType.Number) }
            Entry(tags, { tags = it }, "Tags, with commas", placeholder = "Dinner, High protein")
            Column(Modifier.fillMaxWidth().card()) {
                parts.forEachIndexed { i, p ->
                    if (i > 0) Rule()
                    Row(Modifier.padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, color = Ink, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOf(p.amountText, if (p.kcal == 0.0 && p.grams == null) "no numbers yet" else "${kcalText(p.kcal)} kcal").filter { it.isNotBlank() }.joinToString(", "), color = Muted, fontSize = 13.sp)
                        }
                        IconBtn(Ico.Close, "Remove ${p.name}", Muted) { parts.removeAt(i) }
                    }
                }
                if (parts.isNotEmpty()) Rule()
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { picking = true }.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon24(Ico.Plus, null, Accent, 18.dp); Text("Add Ingredient", Modifier.padding(start = 8.dp), color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            }
            if (parts.isNotEmpty() && count != null) QuietButton("Scale the Recipe", Modifier.fillMaxWidth(), icon = Ico.Swap) { scaling = true }
            Entry(steps, { steps = it }, "Instructions, one step per line", singleLine = false)
            recipe.saved.link?.let { link -> QuietButton("Open the Original", Modifier.fillMaxWidth(), icon = Ico.Launch) { openLink(context, link) } }
            val known = remember(parts.toList(), count) { readNutrition(now.food.nutrients) }
            if (known.isNotEmpty()) Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { CardHead("Also in One Serving", Gold); known.forEach { (n, x) -> Fact(n.label, n.text(x)) }; Caption("Only what every ingredient lists") }
        }
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Fact("Whole recipe", now.total.short()); Fact("Per serving", now.perServing.short(), Gold)
            MainButton("Save Recipe", Modifier.fillMaxWidth(), enabled = !saving && name.isNotBlank() && count != null && parts.isNotEmpty()) { saving = true; scope.launch { dao.saveRecipe(now.saved, now.ingredients); back() } }
        }
    }
    if (scaling && count != null) {
        var to by remember { mutableStateOf(fmt(count * 2)) }
        val want = number(to)?.takeIf { it in 0.25..200.0 }
        Panel("Scale the Recipe", { scaling = false }, listOf("Cancel" to { scaling = false }, "Scale" to if (want == null) null else ({ scaled(parts.toList(), want / count).let { parts.clear(); parts.addAll(it) }; servings = fmt(want); scaling = false }))) {
            Entry(to, { to = it }, "Servings it should make", keyboard = KeyboardType.Decimal)
            Text("Every ingredient grows or shrinks along. One serving stays the same.", color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun RecipeLinkPanel(close: () -> Unit, done: (Recipe) -> Unit) {
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Panel("Recipe from a Link", close, listOf("Cancel" to close, (if (busy) "Reading…" else "Import") to if (busy || link.isBlank()) null else ({
        busy = true; problem = null
        scope.launch { attempt { fetchRecipe(link) }.onSuccess { r -> done(Recipe(r.saved, webIngredients(r))); close() }.onFailure { problem = (it as? SourceTrouble)?.message ?: unexpected(it) }; busy = false }
    }))) {
        Entry(link, { link = it }, "Web address of the recipe")
        problem?.let { Text(it, color = Orange, fontSize = 14.sp) }
        Text("Reads the ingredients, steps and times that many recipe sites describe for search engines, and the nutrition if the site states it. You check it before it's saved. To get your own numbers, replace the ingredients with foods.", color = Muted, fontSize = 13.sp)
    }
}
