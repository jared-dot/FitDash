package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.launch

@Composable
fun rememberRecipes(): List<Recipe> {
    val context = LocalContext.current
    val dao = remember { database(context).food() }
    val saved by remember { dao.recipes() }.collectAsState(emptyList())
    val parts by remember { dao.ingredients() }.collectAsState(emptyList())
    return remember(saved, parts) { val by = parts.groupBy { it.recipeId }; saved.map { Recipe(it, by[it.id].orEmpty()) } }
}

/** The ones that fit a search, the last used first. */
fun List<Recipe>.found(query: String): List<Recipe> = filter { r -> foodWords(query).all { w -> foodWords(r.saved.name + " " + r.saved.tags.orEmpty()).any { it.startsWith(w) } } }.sortedWith(compareByDescending<Recipe> { it.saved.lastUsed }.thenBy { it.saved.name.lowercase() })

private enum class Dishes(val label: String) { RECIPES("Recipes"), MEALS("Meals"), FOODS("Foods") }

private val newRecipe get() = Recipe(SavedRecipe(name = ""), emptyList())
private val newMeal get() = Recipe(SavedRecipe(name = "", kind = DishKind.MEAL), emptyList())

/** Everything of your own that can go into the diary: dishes by the serving, foods that are eaten together, and single foods. */
@Composable
fun RecipesScreen(w: World, aiReady: Boolean, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { database(context).food() }
    val foods by remember { dao.foods() }.collectAsState(emptyList())
    val all = rememberRecipes()
    var tab by rememberSaveable { mutableStateOf(Dishes.RECIPES) }
    var query by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ReadRecipe?>(null) }
    var way by remember { mutableStateOf<RecipeWay?>(null) }
    var logging by remember { mutableStateOf<FoodItem?>(null) }
    var adding by remember { mutableStateOf(false) }
    // Making a food: its editor, what a label said, and the two scanners
    var food by remember { mutableStateOf<FoodItem?>(null) }
    var reading by remember { mutableStateOf<NutritionLabel?>(null) }
    var labeling by remember { mutableStateOf<FoodItem?>(null) }
    var coding by remember { mutableStateOf(false) }
    val taps = remember { TapGuard() }
    val now = { mealAt(LocalTime.now().hour) }
    editing?.let { r -> RecipeScreen(dao, foods, aiReady, r.recipe, r.how) { editing = null }; return }
    if (way == RecipeWay.WEB) { RecipeBrowser(aiReady, { way = null }) { way = null; editing = it }; return }
    labeling?.let { base -> LabelScannerScreen({ labeling = null }, { labeling = null; food = base }) { l -> labeling = null; reading = l; food = l.food(base) }; return }
    if (coding) { BarcodeScannerScreen(foods, { coding = false }, { coding = false; labeling = it }, { coding = false; food = it }) { f -> coding = false; scope.launch { logging = attempt { dao.keep(f) }.getOrDefault(f) } }; return }

    fun logMeal(r: Recipe) { if (taps.pass(r.saved.id)) keep { dao.logSavedMeal(r, foods, "${LocalDate.now()}", now(), System.currentTimeMillis()); toast(context, "Added ${plural(r.ingredients.size, "food")} to ${now()}") } }
    val mine = all.filter { it.meal == (tab == Dishes.MEALS) }
    val tags = remember(all) { all.filter { !it.meal }.flatMap { it.saved.labels }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }.map { it.first }.take(12) }
    Page({
        SectionTop(Section.RECIPES, w.open, back, { SearchBar(query, "Search your ${tab.label.lowercase()}") { query = it } }) {
            IconBtn(Ico.Label, "Shopping list") { w.go(Place.SHOPPING) }
            Box {
                IconBtn(Ico.Plus, "Add to ${tab.label}") { if (tab == Dishes.MEALS) editing = ReadRecipe(newMeal, "") else adding = true }
                Menu(adding, { adding = false }) {
                    if (tab == Dishes.RECIPES) { MenuItem("New Recipe") { adding = false; editing = ReadRecipe(newRecipe, "") }; RecipeWay.entries.forEach { x -> MenuItem(x.label) { adding = false; way = x } } }
                    else { MenuItem("Create a Food") { adding = false; food = blankFood(query.trim()) }; MenuItem("Scan a Label") { adding = false; labeling = blankFood(query.trim()) }; MenuItem("Scan a Barcode") { adding = false; coding = true } }
                }
            }
        }
        Segments(Dishes.entries.map { it.label }, tab.ordinal, Modifier.padding(bottom = 10.dp), compact = true) { tab = Dishes.entries[it]; tag = null }
    }, Tab.FOOD) {
        key(tab) { LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(top = pagePad.top, bottom = pagePad.bottom + 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (tab) {
                Dishes.RECIPES -> {
                    if (tags.isNotEmpty()) item { Chips(tags, { tags[it] == tag }) { i -> tag = tags[i].takeIf { it != tag } } }
                    val shown = mine.found(query).filter { tag == null || tag in it.saved.labels }
                    if (mine.isEmpty()) item { Empty(Ico.Fork, "No recipes yet", "Put a dish together from foods once, or take one over from a screenshot or a website. After that it's one tap to log, for any number of servings.", "New Recipe", "Find on the Web" to { way = RecipeWay.WEB }) { editing = ReadRecipe(newRecipe, "") } }
                    else if (shown.isEmpty()) item { Caption("No recipe fits.") }
                    items(shown, key = { it.saved.id }) { r ->
                        val time = (r.saved.prep ?: 0) + (r.saved.cook ?: 0)
                        DishRow(r.saved.name, r.perServing.short() + " a serving", listOfNotNull("${fmt(r.saved.servings)} ${if (r.saved.servings == 1.0) "serving" else "servings"}", if (time > 0) duration(time) else null, r.saved.labels.joinToString().ifEmpty { null }).joinToString(" • "), { logging = r.food }) { editing = ReadRecipe(r, "") }
                    }
                }
                Dishes.MEALS -> {
                    val shown = mine.found(query)
                    if (mine.isEmpty()) item { Empty(Ico.Fork, "No saved meals yet", "Foods you often eat together, such as your usual breakfast. One tap puts all of them in the diary, each as its own food. You can also save one from the diary, under a meal's menu.", "New Meal") { editing = ReadRecipe(newMeal, "") } }
                    else if (shown.isEmpty()) item { Caption("No meal fits.") }
                    items(shown, key = { it.saved.id }) { r -> DishRow(r.saved.name, r.total.short(), r.ingredients.joinToString { it.name }, { logMeal(r) }) { editing = ReadRecipe(r, "") } }
                }
                Dishes.FOODS -> {
                    val shown = foods.filter { it.mine && (query.isBlank() || it in findSaved(query, foods)) }.sortedBy { it.name.lowercase() }
                    val (guessed, known) = shown.partition { it.source.byAi }
                    if (foods.none { it.mine }) item { Empty(Ico.Label, "No foods of your own yet", "Type in a food's numbers, or point the camera at its label. With its barcode saved, the next scan finds it right away.", "Scan a Label", "Create a Food" to { food = blankFood("") }) { labeling = blankFood("") } }
                    else if (shown.isEmpty()) item { Caption("No food fits.") }
                    ownFoods(null, null, known, { logging = it }) { f -> f.usual.let { (a, u) -> if (taps.pass(f.id)) keep { dao.logFood(f, a, u, "${LocalDate.now()}", now(), System.currentTimeMillis()); toast(context, "Added to ${now()}") } } }
                    ownFoods("AI Estimates", "Approximate. When you have the package, edit the food and tick that its numbers match, and it moves up to the others.", guessed, { logging = it }) { f -> f.usual.let { (a, u) -> if (taps.pass(f.id)) keep { dao.logFood(f, a, u, "${LocalDate.now()}", now(), System.currentTimeMillis()); toast(context, "Added to ${now()}") } } }
                }
            }
        } }
    }
    when (way) { RecipeWay.PICTURE -> RecipePicturePanel(aiReady, { way = null }) { editing = it }; RecipeWay.LINK -> RecipeLinkPanel({ way = null }) { editing = it }; else -> {} }
    logging?.let { f -> FoodSheet(f, f.usual, now(), "Add", { logging = null }, edit = { logging = null; food = f }) { picked, a, u, m, _, _ -> keep { dao.logFood(picked, a, u, "${LocalDate.now()}", m ?: now(), System.currentTimeMillis()) }; toast(context, "Added to ${m ?: now()}"); true } }
    food?.let { f -> FoodEditor(f, { food = null; reading = null }, if (f.id > 0) ({ keep { dao.deleteFood(f); Undo.offer("${f.name} deleted") { dao.addFood(f) } } }) else null, reading) { done -> scope.launch { dao.keep(done.copy(mine = true)) } } }
}

private fun LazyListScope.ownFoods(title: String?, about: String?, foods: List<FoodItem>, open: (FoodItem) -> Unit, quick: (FoodItem) -> Unit) {
    if (foods.isEmpty()) return
    if (title != null) item { Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { GroupTitle(title); if (about != null) Caption(about) } }
    items(foods, key = { it.id }) { f -> FoodRow(f, { open(f) }) { quick(f) } }
}

@Composable
private fun DishRow(name: String, numbers: String, about: String, log: () -> Unit, open: () -> Unit) = Row(Modifier.fillMaxWidth().card().clickable(onClickLabel = "Open $name", onClick = open).padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(name, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(numbers, color = Muted, fontSize = 13.sp)
        Text(about, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    IconBtn(Ico.Plus, "Log $name", Accent, onClick = log)
}

/** Puts a recipe or a meal together from foods. The totals follow the ingredients. `how` says where one that isn't saved yet was read. */
@Composable
fun RecipeScreen(dao: FoodDao, foods: List<FoodItem>, aiReady: Boolean, recipe: Recipe, how: String = "", back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val meal = recipe.meal
    val old = recipe.saved.id > 0
    var name by remember { mutableStateOf(recipe.saved.name) }
    var servings by remember { mutableStateOf(fmt(recipe.saved.servings)) }
    val parts = remember { recipe.ingredients.toMutableStateList() }
    // Which ingredient a food is picked for. One past the last adds another.
    var picking by remember { mutableStateOf<Int?>(null) }
    var changing by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    picking?.let { at ->
        BackHandler { picking = null }
        AddFoodScreen(dao, foods, emptyList(), aiReady, if (at < parts.size) "Replace Ingredient" else if (meal) "Add a Food" else "Add Ingredient", if (at < parts.size) parts[at].name else name.ifBlank { if (meal) "New meal" else "New recipe" }, Meal.Dinner, null, LocalDate.now().toString(), {}, {}, { picking = null }) { f, a, u ->
            // Remembered too, so it's quick to find the next time
            scope.launch { val kept = if (f.source == FoodSource.RECIPE) f else dao.keep(f); ingredientOf(kept, a, u).let { if (at < parts.size) parts[at] = it else parts.add(it) } }
            picking = null
        }
        return
    }
    BackHandler(onBack = back)
    val count = if (meal) 1.0 else number(servings)?.takeIf { it > 0 }
    var prep by remember { mutableStateOf(recipe.saved.prep?.toString().orEmpty()) }
    var cook by remember { mutableStateOf(recipe.saved.cook?.toString().orEmpty()) }
    var steps by remember { mutableStateOf(recipe.saved.steps.orEmpty()) }
    var tags by remember { mutableStateOf(recipe.saved.tags.orEmpty()) }
    var scaling by remember { mutableStateOf(false) }
    var filling by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val now = Recipe(recipe.saved.copy(name = name.trim(), servings = count ?: 1.0, prep = prep.trim().toIntOrNull()?.takeIf { it in 1..10_000 }, cook = cook.trim().toIntOrNull()?.takeIf { it in 1..10_000 }, steps = steps.trim().ifEmpty { null },
        tags = tags.split(",").map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }), parts)
    Page({
        TopBar(if (meal) (if (old) "Edit Meal" else "New Meal") else if (old) "Edit Recipe" else "New Recipe", back) {
            if (old) IconBtn(Ico.Trash, if (meal) "Delete meal" else "Delete recipe", Red) { keep { dao.clearIngredients(recipe.saved.id); dao.deleteRecipe(recipe.saved.id); Undo.offer("${recipe.saved.name} deleted") { dao.saveRecipe(recipe.saved.copy(id = 0), recipe.ingredients) } }; back() }
        }
    }) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (how.isNotEmpty()) Text(how, color = Gold, fontSize = 14.sp, lineHeight = 20.sp)
            Entry(name, { name = it }, "Name")
            if (!meal) {
                Entry(servings, { servings = it }, "Servings it makes", keyboard = KeyboardType.Decimal)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(prep, { prep = it }, "Prep (min)", Modifier.weight(1f), KeyboardType.Number); Entry(cook, { cook = it }, "Cooking (min)", Modifier.weight(1f), KeyboardType.Number) }
                Entry(tags, { tags = it }, "Tags, with commas", placeholder = "Dinner, High protein")
            }
            Column(Modifier.fillMaxWidth().card()) {
                parts.forEachIndexed { i, p ->
                    if (i > 0) Rule()
                    Row(Modifier.clickable(onClickLabel = "Change ${p.name}") { changing = i }.padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, color = Ink, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOf(p.amountText, if (p.blank) "no numbers yet" else "${if (p.guessed) "≈ " else ""}${kcalText(p.kcal)} kcal").filter { it.isNotBlank() }.joinToString(", "), color = Muted, fontSize = 13.sp)
                        }
                        IconBtn(Ico.Close, "Remove ${p.name}", Muted) { parts.removeAt(i) }
                    }
                }
                if (parts.isNotEmpty()) Rule()
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { picking = parts.size }.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon24(Ico.Plus, null, Accent, 18.dp); Text(if (meal) "Add Food" else "Add Ingredient", Modifier.padding(start = 8.dp), color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            }
            val blanks = parts.filter { it.blank }
            if (blanks.isNotEmpty() && aiReady) {
                QuietButton(if (filling) "Estimating…" else "Estimate Missing Nutrition (AI)", Modifier.fillMaxWidth(), Violet, enabled = !filling, icon = Ico.Spark) { filling = true; problem = null; scope.launch {
                    // The site's own numbers are for the whole dish, so they'd count twice next to the ingredients'
                    attempt { askIngredients(context, blanks) }.onSuccess { got -> blanks.zip(got).forEach { (a, b) -> parts.indexOf(a).let { if (it >= 0) parts[it] = b } }; if (parts.none { it.blank }) parts.removeAll { it.name == SITE_NUMBERS } }.onFailure { problem = it.message ?: unexpected(it) }
                    filling = false
                } }
                Caption("Or tap an ingredient to type its numbers or pick it from your foods.")
            }
            problem?.let { Text(it, color = Orange, fontSize = 14.sp) }
            if (parts.any { it.guessed }) Caption("≈ marks an AI's estimate.")
            if (parts.isNotEmpty() && count != null && !meal) QuietButton("Scale the Recipe", Modifier.fillMaxWidth(), icon = Ico.Swap) { scaling = true }
            if (parts.any { it.name != SITE_NUMBERS } && count != null) { val track = rememberTrack(); QuietButton("Add to Shopping List", Modifier.fillMaxWidth(), icon = Ico.Label) { keep { shopFor(track, now, count) }; toast(context, "On your shopping list") } }
            if (!meal) Entry(steps, { steps = it }, "Instructions, one step per line", singleLine = false)
            recipe.saved.link?.let { link -> QuietButton("Open the Original", Modifier.fillMaxWidth(), icon = Ico.Launch) { openLink(context, link) } }
            val known = remember(parts.toList(), count) { readNutrition(now.food.nutrients) }
            if (known.isNotEmpty()) Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { CardHead(if (meal) "Also in This Meal" else "Also in One Serving", Gold); known.forEach { (n, x) -> Fact(n.label, n.text(x)) }; Caption("Only what every ingredient lists") }
        }
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (meal) Fact("All together", now.total.short(), Gold) else { Fact("Whole recipe", now.total.short()); Fact("Per serving", now.perServing.short(), Gold) }
            MainButton(if (meal) "Save Meal" else "Save Recipe", Modifier.fillMaxWidth(), enabled = !saving && name.isNotBlank() && count != null && parts.isNotEmpty()) { saving = true; scope.launch { dao.saveRecipe(now.saved, now.ingredients); back() } }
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
    changing?.takeIf { it < parts.size }?.let { i -> IngredientPanel(parts[i], { changing = null }, { changing = null; picking = i }) { parts[i] = it } }
}

/** One ingredient's words and numbers. Numbers you type are yours, so they no longer count as an estimate. */
@Composable
private fun IngredientPanel(p: RecipeIngredient, close: () -> Unit, replace: () -> Unit, save: (RecipeIngredient) -> Unit) {
    var name by remember { mutableStateOf(p.name) }
    var amount by remember { mutableStateOf(p.amountText) }
    fun start(x: Double) = if (p.blank) "" else fmt(tenth(x))
    var grams by remember { mutableStateOf(p.grams?.let { fmt(tenth(it)) }.orEmpty()) }
    var kcal by remember { mutableStateOf(start(p.kcal)) }
    var protein by remember { mutableStateOf(start(p.protein)) }
    var carbs by remember { mutableStateOf(start(p.carbs)) }
    var fat by remember { mutableStateOf(start(p.fat)) }
    val numbers = listOf(kcal, protein, carbs, fat)
    val typed = numbers != listOf(start(p.kcal), start(p.protein), start(p.carbs), start(p.fat))
    val bad = numbers.any { it.isNotBlank() && number(it) == null } || (grams.isNotBlank() && number(grams) == null)
    Panel("Ingredient", close, listOf("Cancel" to close, "Save" to if (name.isBlank() || bad) null else ({
        val g = number(grams)?.takeIf { it > 0 }
        save(if (typed) p.copy(name = name.trim(), amountText = amount.trim(), grams = g, kcal = number(kcal) ?: 0.0, protein = number(protein) ?: 0.0, carbs = number(carbs) ?: 0.0, fat = number(fat) ?: 0.0, guessed = false, nutrients = p.nutrients.takeIf { !p.guessed }) else p.copy(name = name.trim(), amountText = amount.trim(), grams = g))
        close()
    }))) {
        Entry(name, { name = it }, "Name")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(amount, { amount = it }, "Amount, such as 2 cups", Modifier.weight(1.4f)); Entry(grams, { grams = it }, "Weight (g)", Modifier.weight(1f), KeyboardType.Decimal) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(kcal, { kcal = it }, "Calories", Modifier.weight(1f), KeyboardType.Decimal); Entry(protein, { protein = it }, "Protein (g)", Modifier.weight(1f), KeyboardType.Decimal) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Entry(carbs, { carbs = it }, "Carbs (g)", Modifier.weight(1f), KeyboardType.Decimal); Entry(fat, { fat = it }, "Fat (g)", Modifier.weight(1f), KeyboardType.Decimal) }
        Caption(if (p.guessed) "These numbers are an AI's estimate, for the whole amount." else "The numbers are for the whole amount.")
        QuietButton("Pick It From Your Foods", Modifier.fillMaxWidth(), icon = Ico.Search, onClick = replace)
    }
}
