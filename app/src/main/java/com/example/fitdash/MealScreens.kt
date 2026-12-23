package com.example.fitdash

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** The scale fields both ways of logging share. They're kept as typed, so rotating the phone or opening the camera doesn't lose them. */
class WeightFields(val meat: MutableState<String>, val veg: MutableState<String>, val sauce: MutableState<String>, val note: MutableState<String>) {
    private fun grams(s: MutableState<String>) = number(s.value)?.takeIf { it > 0 && it <= 10_000 }
    val weights get() = MealWeights(grams(meat), grams(veg), grams(sauce), note.value)
    val wrong get() = listOf(meat, veg, sauce).any { it.value.isNotBlank() && grams(it) == null && number(it.value) != 0.0 }
}

@Composable
fun rememberWeights(from: MealWeights = MealWeights()): WeightFields {
    fun text(g: Double?) = g?.let { fmt(it) }.orEmpty()
    return WeightFields(rememberSaveable { mutableStateOf(text(from.meat)) }, rememberSaveable { mutableStateOf(text(from.veg)) }, rememberSaveable { mutableStateOf(text(from.sauce)) }, rememberSaveable { mutableStateOf(from.note) })
}

@Composable
fun Weights(w: WeightFields) {
    Text("Weigh each part on its own if you can. Leave blank what you didn't weigh.", color = Muted, fontSize = 13.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Entry(w.meat.value, { w.meat.value = it }, "Cooked Meat (g)", Modifier.weight(1f), KeyboardType.Decimal); Entry(w.veg.value, { w.veg.value = it }, "Vegetables (g)", Modifier.weight(1f), KeyboardType.Decimal)
    }
    Entry(w.sauce.value, { w.sauce.value = it }, "Soup / Sauce (g)", keyboard = KeyboardType.Decimal)
    Entry(w.note.value, { w.note.value = it }, "Optional Note", placeholder = "Fat trimmed, soy and vinegar base, no rice")
    if (w.wrong) Text("Weights should be plain numbers in grams.", color = Red, fontSize = 13.sp)
}

/** Photo and weights in, foods out. Gemini is asked by the app itself, with your key. */
@Composable
fun ScanMealScreen(dao: FoodDao, date: String, meal: Meal, hasKey: Boolean, paste: () -> Unit, drafted: () -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fields = rememberWeights()
    var slot by rememberSaveable { mutableStateOf(meal) }
    var version by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    val image = remember(version) { MealPhoto.file(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
    val leave = { MealScan.clear(); MealPhoto.clear(context); back() }
    fun use(uri: android.net.Uri) = scope.launch {
        try { MealPhoto.save(context, uri); MealScan.clear(); version++ } catch (e: CancellationException) { throw e } catch (e: Exception) { toast(context, "That photo couldn't be used") }
    }
    fun cameraUri() = FileProvider.getUriForFile(context, "${context.packageName}.files", MealPhoto.camera(context))
    val camera = rememberLauncherForActivityResult(TakePicture()) { taken -> if (taken) use(cameraUri()) }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) use(uri) }
    val shoot = { try { camera.launch(cameraUri()) } catch (e: ActivityNotFoundException) { toast(context, "No camera app was found") } }
    val choose = { gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }

    MealScan.reading?.let { r ->
        ReviewMeal(r, FoodSource.PHOTO, slot, "Log to", { MealScan.clear() }) { items, to, recipe -> dao.logMeal(mealEntries(items, FoodSource.PHOTO, date, to, System.currentTimeMillis()), recipe, mealIngredients(items)); leave() }
        return
    }
    BackHandler(onBack = leave)
    Column(Modifier.fillMaxSize().glassBackdrop().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar("Scan Meal (AI)", leave, subtitle = "For ${dayTitle(java.time.LocalDate.parse(date)).replaceFirstChar { it.lowercase() }.takeIf { it in setOf("today", "yesterday", "tomorrow") } ?: dayTitle(java.time.LocalDate.parse(date))}")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!hasKey) Column(Modifier.fillMaxWidth().glassCard().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("No API key needed: save the meal as a draft now, and estimate it later with any AI app. With a Gemini key in Settings, it can be analyzed right here.", color = Muted, fontSize = 14.sp)
                QuietButton("Use Paste AI Log Instead", Modifier.fillMaxWidth(), onClick = paste)
            }
            Column(Modifier.fillMaxWidth().glassCard().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (image != null) Image(image, "Your meal", Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuietButton(if (image == null) "Take Photo" else "Retake", Modifier.weight(1f), icon = Ico.Camera, enabled = !MealScan.running, onClick = shoot)
                    QuietButton(if (image == null) "From Gallery" else "Change", Modifier.weight(1f), enabled = !MealScan.running, onClick = choose)
                }
            }
            Picker(Meal.entries.map { it.name }, slot.ordinal) { slot = Meal.entries[it] }
            Weights(fields)
            if (hasKey) Text("The photo, weights and note go to Google's Gemini when you tap Analyze. The photo's location and other details are removed first, and FitDash deletes its copy once you're done.", color = Muted, fontSize = 13.sp)
        }
        // Stays above the keyboard, outside the part that scrolls
        Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MealScan.error?.let { Text(it, color = Orange, fontSize = 14.sp) }
            val something = image != null || fields.weights.known.isNotEmpty() || fields.note.value.isNotBlank()
            val draft = {
                saving = true
                scope.launch {
                    val w = fields.weights
                    dao.addDraft(MealDraft(date = date, meal = slot, photo = DraftPhotos.keep(context), meatGrams = w.meat, vegGrams = w.veg, sauceGrams = w.sauce, note = w.note.trim(), createdAt = System.currentTimeMillis()))
                    MealScan.clear(); MealPhoto.clear(context)
                    toast(context, "Saved to the Pending Queue")
                    drafted()
                }
                Unit
            }
            val canDraft = something && !fields.wrong && !saving && !MealScan.running
            if (hasKey) {
                MainButton(if (MealScan.running) "Analyzing…" else if (MealScan.error != null) "Try Again" else "Analyze", Modifier.fillMaxWidth(), enabled = image != null && !MealScan.running && !fields.wrong) { MealScan.start(context, fields.weights) }
                QuietButton("Save as Draft (Estimate Later)", Modifier.fillMaxWidth(), enabled = canDraft, onClick = draft)
            } else MainButton("Save as Draft (Estimate Later)", Modifier.fillMaxWidth(), enabled = canDraft, onClick = draft)
        }
    }
}

fun copyText(c: Context, label: String, text: String) = c.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))

/** The same without a key: copy a prompt into any AI app with your photo, and paste its answer here. */
@Composable
fun PasteMealScreen(dao: FoodDao, date: String, meal: Meal, back: () -> Unit) {
    val context = LocalContext.current
    val fields = rememberWeights()
    var slot by rememberSaveable { mutableStateOf(meal) }
    var answer by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf<MealReading?>(null) }
    fun read(text: String) {
        problem = null
        try { reading = holdToScale(readMeal(text), fields.weights) } catch (e: MealProblem) { problem = e.message }
    }
    reading?.let { r ->
        ReviewMeal(r, FoodSource.PASTE, r.meal ?: slot, "Log to", { reading = null }) { items, to, recipe -> dao.logMeal(mealEntries(items, FoodSource.PASTE, date, to, System.currentTimeMillis()), recipe, mealIngredients(items)); back() }
        return
    }
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().glassBackdrop().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar("Paste AI Log", back, subtitle = "No API key needed")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text("1. Copy the prompt", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Picker(Meal.entries.map { it.name }, slot.ordinal) { slot = Meal.entries[it] }
                Weights(fields)
                MainButton("Copy Prompt", Modifier.fillMaxWidth(), enabled = !fields.wrong) {
                    copyText(context, "FitDash meal prompt", MealPromptBuilder.build(fields.weights, slot))
                    toast(context, "Copied. Paste it into Gemini with your photo.")
                }
                Text("Paste it into the Gemini app, or another AI, together with a photo of your meal.", color = Muted, fontSize = 13.sp)
            }
            Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text("2. Paste the answer", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                AnswerBox(answer, { answer = it }, problem, { problem = it }, MealPromptBuilder::repair) { read(it) }
            }
        }
        MainButton("Review", Modifier.fillMaxWidth().padding(bottom = 12.dp), enabled = answer.isNotBlank()) { read(answer) }
    }
}

/** Where an AI's answer goes, with what's wrong with it and a prompt that asks the AI to fix that. */
@Composable
fun AnswerBox(answer: String, change: (String) -> Unit, problem: String?, setProblem: (String?) -> Unit, repair: (String) -> String, read: (String) -> Unit) {
    val context = LocalContext.current
    QuietButton("Paste from Clipboard", Modifier.fillMaxWidth(), icon = Ico.Copy) {
        val text = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (text.isBlank()) setProblem("The clipboard is empty. Copy the AI's answer first.") else { change(text); read(text) }
    }
    Entry(answer, { change(it); setProblem(null) }, "Paste AI Response", Modifier.fillMaxWidth().heightIn(min = 130.dp, max = 260.dp), singleLine = false)
    if (problem != null) {
        Text(problem, color = Red, fontSize = 14.sp)
        if (answer.isNotBlank()) QuietButton("Copy Repair Prompt", Modifier.fillMaxWidth()) { copyText(context, "FitDash repair prompt", repair(problem)); toast(context, "Copied. Send it in the same chat.") }
    }
}

/** What the AI found, to check and correct. Nothing is logged until the button at the bottom, which starts with `action`. */
@Composable
fun ReviewMeal(reading: MealReading, source: FoodSource, meal: Meal, action: String, back: (List<MealItem>) -> Unit, save: suspend (List<MealItem>, Meal, SavedRecipe?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember(reading) { reading.items.toMutableStateList() }
    var slot by remember { mutableStateOf(meal) }
    var keep by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(mealName(reading.items)) }
    var saving by remember { mutableStateOf(false) }
    val leave = { back(items.toList()) }
    BackHandler(onBack = leave)
    val total = mealTotal(items)
    Column(Modifier.fillMaxSize().glassBackdrop().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar("Review Meal", leave) { Badge(source.label, sourceColor(source)); Spacer(Modifier.width(6.dp)) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (reading.assumptions.isNotBlank()) Text("Assumed: ${reading.assumptions}", color = Violet, fontSize = 14.sp)
            reading.warnings.forEach { Text(it, color = Orange, fontSize = 14.sp) }
            Text("These are AI estimates. Changing the grams scales the rest of that food with it.", color = Muted, fontSize = 13.sp)
            items.forEachIndexed { i, item -> key(item.key) { ItemCard(item, { items[i] = it }) { items.removeAt(i) } } }
            QuietButton("Add a Row", Modifier.fillMaxWidth(), icon = Ico.Plus) { items.add(MealItem((items.maxOfOrNull { it.key } ?: 0) + 1, "", MealPart.OTHER, 100.0, Macros(), Confidence.High, guessed = false)) }
            CheckRow("Save as Recipe", keep, "Log this dish again later with one tap") { keep = it }
            if (keep) Entry(name, { name = it }, "Recipe name")
        }
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("%,d kcal".format(total.kcal.roundToInt()), color = Gold, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("P ${total.protein.roundToInt()} g, C ${total.carbs.roundToInt()} g, F ${total.fat.roundToInt()} g", color = Color.White, fontSize = 13.sp)
                }
                Picker(Meal.entries.map { it.name }, slot.ordinal, Modifier.width(142.dp)) { slot = Meal.entries[it] }
            }
            MainButton("$action $slot", Modifier.fillMaxWidth(), enabled = !saving && items.isNotEmpty() && items.all { it.name.isNotBlank() } && (!keep || name.isNotBlank())) {
                saving = true
                scope.launch {
                    val list = items.map { it.copy(name = it.name.trim()) }
                    // Logging a draft closes this screen before everything is tidied up
                    withContext(NonCancellable) {
                        save(list, slot, if (keep) SavedRecipe(name = name.trim()) else null)
                        toast(context, "Logged ${list.size} ${if (list.size == 1) "food" else "foods"} to $slot" + if (keep) " and saved the recipe" else "")
                    }
                }
            }
        }
    }
}

@Composable
private fun ItemCard(item: MealItem, change: (MealItem) -> Unit, remove: () -> Unit) {
    Column(Modifier.fillMaxWidth().glassCard().padding(start = 12.dp, top = 6.dp, bottom = 12.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Badge(item.part.label, Teal)
                if (item.guessed) Badge("Weight by eye", Gold)
                Badge("${item.confidence} confidence", when (item.confidence) { Confidence.High -> Green; Confidence.Medium -> Gold; Confidence.Low -> Orange })
            }
            IconBtn(Ico.Trash, "Delete ${item.name}", Muted, onClick = remove)
        }
        Entry(item.name, { change(item.copy(name = it)) }, "Food")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Grams", item.grams, Modifier.weight(1f)) { if (it > 0) change(item.withGrams(it)) }
            NumberField("Calories", item.macros.kcal, Modifier.weight(1f)) { change(item.copy(macros = item.macros.copy(kcal = it))) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Protein", item.macros.protein, Modifier.weight(1f)) { change(item.copy(macros = item.macros.copy(protein = it))) }
            NumberField("Carbs", item.macros.carbs, Modifier.weight(1f)) { change(item.copy(macros = item.macros.copy(carbs = it))) }
            NumberField("Fat", item.macros.fat, Modifier.weight(1f)) { change(item.copy(macros = item.macros.copy(fat = it))) }
        }
        if (item.assumptions.isNotBlank()) Text(item.assumptions, color = Violet, fontSize = 13.sp)
        if (item.odd) Text("The calories and macros don't add up. Check this one.", color = Orange, fontSize = 13.sp)
    }
}

/** Shows a number to a tenth and keeps what's being typed. When the value changes from elsewhere, such as by scaling, the text follows. */
@Composable
private fun NumberField(label: String, value: Double, modifier: Modifier, change: (Double) -> Unit) {
    var text by remember { mutableStateOf(fmt(tenth(value))) }
    LaunchedEffect(value) { val typed = number(text); if (typed == null || abs(typed - value) > 0.051) text = fmt(tenth(value)) }
    Entry(text, { text = it; number(it)?.takeIf { x -> x in 0.0..20_000.0 }?.let(change) }, label, modifier, KeyboardType.Decimal)
}
