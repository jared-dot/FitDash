package com.example.fitdash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** How the size of a meal is known. */
enum class SizeMode(val label: String) { SCALE("Scale (g)"), REFERENCE("Hand / Object"), BOTH("Both") }

/** The fields every way of capturing a meal shares. They're kept as typed, so rotating the phone or opening the camera doesn't lose them. */
class WeightFields(val meat: MutableState<String>, val veg: MutableState<String>, val sauce: MutableState<String>, val note: MutableState<String>, val mode: MutableState<SizeMode>,
    private val picked: MutableState<String?>, val other: MutableState<String>, val portions: Map<MealPart, MutableState<String>>, private val sizes: Map<Anchor, String>, private val mine: State<PortionReferences>) {
    private fun grams(s: MutableState<String>) = if (mode.value == SizeMode.REFERENCE) null else number(s.value)?.takeIf { it > 0 && it <= 10_000 }
    /** Starts with your usual object, or your hand. */
    val anchors: List<Anchor> get() = picked.value?.let { p -> Anchor.entries.filter { it.name in p.split(",") } } ?: listOf(mine.value.anchor ?: Anchor.HAND)
    fun toggle(a: Anchor) { picked.value = (if (a in anchors) anchors - a else anchors + a).joinToString(",") { it.name } }
    /** What a draft was captured with stays, and anything else is from Settings. */
    fun size(a: Anchor): String = if (a == Anchor.OTHER) other.value.trim().ifEmpty { sizes[a] ?: mine.value.sizeOf(a) } else sizes[a] ?: mine.value.sizeOf(a)
    private val reference get() = if (mode.value == SizeMode.SCALE) null else MealReference(anchors.associateWith { size(it) }, portions.filterValues { it.value.isNotBlank() }.mapValues { it.value.value.trim() }).takeIf { !it.isEmpty }
    val weights get() = MealWeights(grams(meat), grams(veg), grams(sauce), note.value, reference)
    val wrong get() = mode.value != SizeMode.REFERENCE && listOf(meat, veg, sauce).any { it.value.isNotBlank() && grams(it) == null && number(it.value) != 0.0 }
    /** There's something to estimate from even without a photo. */
    val said get() = weights.known.isNotEmpty() || note.value.isNotBlank() || weights.reference?.portions?.isNotEmpty() == true
}

@Composable
fun rememberWeights(from: MealWeights = MealWeights()): WeightFields {
    val context = LocalContext.current
    val mine = remember { Portions.flow(context) }.collectAsState(PortionReferences())
    val r = from.reference
    fun text(g: Double?) = g?.let { fmt(it) }.orEmpty()
    return WeightFields(rememberSaveable { mutableStateOf(text(from.meat)) }, rememberSaveable { mutableStateOf(text(from.veg)) }, rememberSaveable { mutableStateOf(text(from.sauce)) }, rememberSaveable { mutableStateOf(from.note) },
        rememberSaveable { mutableStateOf(if (r == null) SizeMode.SCALE else if (from.known.isEmpty()) SizeMode.REFERENCE else SizeMode.BOTH) },
        rememberSaveable { mutableStateOf(r?.anchors?.keys?.joinToString(",") { it.name }) }, rememberSaveable { mutableStateOf(r?.anchors?.get(Anchor.OTHER).orEmpty()) },
        listOf(MealPart.MEAT, MealPart.VEG, MealPart.SAUCE).associateWith { p -> rememberSaveable { mutableStateOf(r?.portions?.get(p).orEmpty()) } }, r?.anchors.orEmpty(), mine)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Weights(w: WeightFields, one: Boolean = false) {
    val mode = w.mode.value
    Segments((if (one) listOf(SizeMode.SCALE, SizeMode.REFERENCE) else SizeMode.entries).map { it.label }, mode.ordinal, compact = true) { w.mode.value = SizeMode.entries[it] }
    // One food has one weight, and its field is the first of the three
    if (one && mode == SizeMode.SCALE) Entry(w.meat.value, { w.meat.value = it }, "Weight (g), if you know it", keyboard = KeyboardType.Decimal)
    else if (mode != SizeMode.REFERENCE) {
        Text("Weigh each part on its own if you can. Leave blank what you didn't weigh.", color = Muted, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Entry(w.meat.value, { w.meat.value = it }, "Cooked Meat (g)", Modifier.weight(1f), KeyboardType.Decimal); Entry(w.veg.value, { w.veg.value = it }, "Vegetables (g)", Modifier.weight(1f), KeyboardType.Decimal)
        }
        Entry(w.sauce.value, { w.sauce.value = it }, "Soup / Sauce (g)", keyboard = KeyboardType.Decimal)
    }
    if (mode != SizeMode.SCALE) {
        Text("What's next to the food in the photo?", color = Color.White, fontSize = 15.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Anchor.entries.forEach { a ->
                val on = a in w.anchors
                Text(a.label, Modifier.clip(SmallShape).background(if (on) Color.White else CardBg).border(1.dp, Line, SmallShape).toggleable(on, role = Role.Checkbox) { w.toggle(a) }.padding(horizontal = 13.dp, vertical = 11.dp),
                    color = if (on) Bg else Color.White, fontSize = 14.sp)
            }
        }
        if (Anchor.OTHER in w.anchors) Entry(w.other.value, { w.other.value = it }, "What it is and its size", placeholder = "Blue bowl, 15 cm across")
        w.anchors.filter { it != Anchor.OTHER }.forEach { a -> w.size(a).let { s ->
            if (s.isNotEmpty()) Text("${a.label}: $s", color = Muted, fontSize = 13.sp)
            else if (a == Anchor.HAND) Text("Add your hand's size in Settings under Portion References for a better estimate.", color = Muted, fontSize = 13.sp)
        } }
        Text(if (mode == SizeMode.BOTH) "How much of what you didn't weigh, if you want to say" else "How much, if you want to say", color = Color.White, fontSize = 15.sp)
        if (one) w.portions.getValue(MealPart.MEAT).let { Entry(it.value, { x -> it.value = x }, "Such as 1.5 palms or 1 fist") }
        else w.portions.forEach { (part, text) -> Entry(text.value, { text.value = it }, when (part) { MealPart.MEAT -> "Meat, such as 1 palm"; MealPart.VEG -> "Vegetables, such as 1 fist"; else -> "Soup or sauce, such as 2 thumbs" }) }
    }
    Entry(w.note.value, { w.note.value = it }, "Optional Note", placeholder = "Fat trimmed, soy and vinegar base, no rice")
    if (w.wrong) Text("Weights should be plain numbers in grams.", color = Red, fontSize = 13.sp)
}

/** Photo and weights in, foods out. The app itself asks the AI you've set up. */
@Composable
fun ScanMealScreen(dao: FoodDao, date: String, meal: Meal, aiReady: Boolean, paste: () -> Unit, drafted: () -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fields = rememberWeights()
    var slot by rememberSaveable { mutableStateOf(meal) }
    var version by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    val image = remember(version) { MealPhoto.file(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
    val leave = { MealScan.clear(); MealPhoto.clear(context); back() }
    fun use(uri: Uri) = scope.launch {
        try { MealPhoto.save(context, uri); MealScan.clear(); version++ } catch (e: CancellationException) { throw e } catch (e: Exception) { toast(context, "That photo couldn't be used") }
    }
    var shooting by rememberSaveable { mutableStateOf(false) }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) use(uri) }
    val choose = { gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
    if (shooting) { MealCameraScreen({ shooting = false }, { shooting = false; choose() }) { file -> shooting = false; use(Uri.fromFile(file)) }; return }

    MealScan.reading?.let { r ->
        ReviewMeal(r, MealScan.source, slot, "Log to", fields.weights.reference, { MealScan.clear() }) { items, to, recipe -> 
            saved("the scanned meal") { dao.logMeal(mealEntries(items, MealScan.source, date, to, System.currentTimeMillis(), if (keepsPhotos(context)) DraftPhotos.keep(context) else null), recipe, mealIngredients(items)); true }.also { if (it) leave() }
        }
        return
    }
    BackHandler(onBack = leave)
    Column(Modifier.fillMaxSize().glassBackdrop().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar("Scan Meal (AI)", leave, subtitle = dayTitle(LocalDate.parse(date)))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!aiReady) Column(Modifier.fillMaxWidth().glassCard().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("No API key needed: save the meal as a draft now, and estimate it later with any AI app. With a free AI set up in Settings under Meal AI Provider, it can be analyzed right here.", color = Muted, fontSize = 14.sp)
                QuietButton("Use Paste AI Log Instead", Modifier.fillMaxWidth(), onClick = paste)
            }
            Column(Modifier.fillMaxWidth().glassCard().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (image != null) Image(image, "Your meal", Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuietButton(if (image == null) "Take Photo" else "Retake", Modifier.weight(1f), icon = Ico.Camera, enabled = !MealScan.running) { shooting = true }
                    QuietButton(if (image == null) "From Gallery" else "Change", Modifier.weight(1f), enabled = !MealScan.running, onClick = choose)
                }
            }
            Picker(Meal.entries.map { it.name }, slot.ordinal) { slot = Meal.entries[it] }
            Weights(fields)
            if (aiReady) Text("The photo, sizes and note go to ${remember { MealAi.first(context)?.preset?.short }} when you tap Estimate. The photo's location and other details are removed first, and FitDash ${if (keepsPhotos(context)) "keeps a small copy on this phone until the day is over" else "deletes its copy once you're done"}.", color = Muted, fontSize = 13.sp)
        }
        // Stays above the keyboard, outside the part that scrolls
        Column(Modifier.padding(top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MealScan.error?.let { Text(it, color = Orange, fontSize = 14.sp) }
            val something = image != null || fields.said
            val draft = {
                saving = true
                scope.launch {
                    dao.addDraft(draftOf(date, slot, DraftPhotos.keep(context), fields.weights, System.currentTimeMillis()))
                    MealScan.clear(); MealPhoto.clear(context)
                    toast(context, "Saved to the Pending Queue")
                    drafted()
                }
                Unit
            }
            val canDraft = something && !fields.wrong && !saving && !MealScan.running
            if (aiReady) {
                MainButton(if (MealScan.running) "Estimating…" else if (MealScan.error != null) "Try Again" else "Estimate with AI", Modifier.fillMaxWidth(), enabled = image != null && !MealScan.running && !fields.wrong) { MealScan.start(context, fields.weights) }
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
        ReviewMeal(r, FoodSource.PASTE, r.meal ?: slot, "Log to", fields.weights.reference, { reading = null }) { items, to, recipe -> 
            saved("the pasted meal") { dao.logMeal(mealEntries(items, FoodSource.PASTE, date, to, System.currentTimeMillis()), recipe, mealIngredients(items)); true }.also { if (it) back() }
        }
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
        MainButton("Review", Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), enabled = answer.isNotBlank()) { read(answer) }
    }
}

/** What was copied, as text. Some copy buttons only put formatted text or several pieces on the clipboard, so the fullest version is used. */
private fun clipboardText(c: Context): String {
    val clip = c.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return ""
    val pieces = (0 until clip.itemCount).map { clip.getItemAt(it) }
    val plain = pieces.joinToString("\n") { it.text?.toString() ?: "" }
    val formatted = pieces.joinToString("\n") { p -> p.htmlText?.let { android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_COMPACT).toString() } ?: "" }
    return listOf(plain, formatted).maxBy { it.trim().length }.ifBlank { pieces.joinToString("\n") { it.coerceToText(c)?.toString().orEmpty() } }
}

/** Where an AI's answer goes. When it can't be read, this says why, shows what was really pasted, and offers to repair it here or to have the AI do it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AnswerBox(answer: String, change: (String) -> Unit, problem: String?, setProblem: (String?) -> Unit, repair: (String) -> String, read: (String) -> Unit) {
    val context = LocalContext.current
    var inspecting by remember { mutableStateOf(false) }
    QuietButton("Paste from Clipboard", Modifier.fillMaxWidth(), icon = Ico.Copy) {
        val text = clipboardText(context)
        if (text.isBlank()) setProblem("The clipboard is empty. Copy the AI's answer first.") else { change(text); read(text) }
    }
    // Above the box, because a long answer would push it off the screen, and scrolled to, because it can still be below the fold
    val spot = remember { BringIntoViewRequester() }
    LaunchedEffect(problem) { if (problem != null) { delay(120); spot.bringIntoView() } }
    if (problem != null) Column(Modifier.bringIntoViewRequester(spot), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Text(problem, color = Red, fontSize = 14.sp)
        if (answer.isNotBlank()) {
            Column(Modifier.fillMaxWidth().clip(SmallShape).background(Bg).border(1.dp, Line, SmallShape).clickable(onClickLabel = "Show all of it") { inspecting = true }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Raw Clipboard: ${rawFacts(answer)}", color = Muted, fontSize = 12.sp)
                Text(rawPreview(answer), color = Color.White, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
            }
            MainButton("Sanitize & Retry", Modifier.fillMaxWidth()) { try { sanitizeMeal(answer).let { change(it); read(it) } } catch (e: MealProblem) { setProblem(e.message) } }
            QuietButton("Copy Repair Prompt", Modifier.fillMaxWidth()) { copyText(context, "FitDash repair prompt", repair(problem)); toast(context, "Copied. Send it in the same chat.") }
        }
    }
    Entry(answer, { change(it); setProblem(null) }, "Paste AI Response", Modifier.fillMaxWidth().heightIn(min = 130.dp, max = 260.dp), singleLine = false)
    if (inspecting) Panel("Raw Clipboard", { inspecting = false }) {
        Text(rawFacts(answer), color = Muted, fontSize = 13.sp)
        SelectionContainer { Text(rawMarked(answer), color = Color.White, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace) }
    }
}

/** What the AI found, to check and correct. Nothing is logged until the button at the bottom, which starts with `action`. `replacing` is the entry that gets the new numbers. */
@Composable
fun ReviewMeal(reading: MealReading, source: FoodSource, meal: Meal, action: String, reference: MealReference?, back: (List<MealItem>) -> Unit, replacing: FoodLogEntry? = null, save: suspend (List<MealItem>, Meal, SavedRecipe?) -> Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember(reading) { reading.items.toMutableStateList() }
    var slot by remember { mutableStateOf(meal) }
    var keep by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(mealName(reading.items)) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val leave = { back(items.toList()) }
    BackHandler(onBack = leave)
    val total = mealTotal(items)
    Column(Modifier.fillMaxSize().glassBackdrop().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar(if (replacing != null) "Review Estimate" else "Review Meal", leave) { SourceBadge(source.label); Spacer(Modifier.width(6.dp)) }
        // Above the scrolling part, so it's still there when you reach the button
        val byReference = items.count { it.basis == WeightBasis.REFERENCE_ESTIMATE }
        if (byReference > 0) Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(SmallShape).background(Gold.copy(alpha = 0.12f)).border(1.dp, Gold.copy(alpha = 0.6f), SmallShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Estimate (no scale)", color = Gold, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text((if (byReference == items.size) "These weights were" else "$byReference of ${items.size} weights were") + " judged from ${reference?.names() ?: "a reference"}, not weighed. Check the grams before you log.", color = Color.White, fontSize = 13.sp)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (reading.assumptions.isNotBlank()) Text("Assumed: ${reading.assumptions}", color = Violet, fontSize = 14.sp)
            reading.warnings.forEach { Text(it, color = Orange, fontSize = 14.sp) }
            if (replacing != null) Text("In your diary now: ${replacing.macros.short()}", color = Color.White, fontSize = 14.sp)
            Text("These are AI estimates. Changing the grams scales the rest of that food with it.", color = Muted, fontSize = 13.sp)
            items.forEachIndexed { i, item -> key(item.key) { ItemCard(item, { items[i] = it }) { items.removeAt(i) } } }
            if (replacing == null) QuietButton("Add a Row", Modifier.fillMaxWidth(), icon = Ico.Plus) { items.add(MealItem((items.maxOfOrNull { it.key } ?: 0) + 1, "", MealPart.OTHER, 100.0, Macros(), Confidence.High, typed = true)) }
            if (replacing == null) CheckRow("Save as Recipe", keep, "Log this dish again later with one tap") { keep = it }
            if (keep) Entry(name, { name = it }, "Recipe name")
        }
        Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (failed) Text("That couldn't be saved. Nothing was changed. Try again.", color = Red, fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("%,d kcal".format(total.kcal.roundToInt()), color = Gold, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("P ${total.protein.roundToInt()} g, C ${total.carbs.roundToInt()} g, F ${total.fat.roundToInt()} g", color = Color.White, fontSize = 13.sp)
                }
                Picker(Meal.entries.map { it.name }, slot.ordinal, Modifier.width(142.dp)) { slot = Meal.entries[it] }
            }
            MainButton(if (replacing != null) action else "$action $slot", Modifier.fillMaxWidth(), enabled = !saving && items.isNotEmpty() && items.all { it.name.isNotBlank() } && (!keep || name.isNotBlank())) {
                saving = true
                scope.launch {
                    val list = items.map { it.copy(name = it.name.trim()) }
                    // Logging a draft closes this screen before everything is tidied up
                    withContext(NonCancellable) {
                        val ok = save(list, slot, if (keep) SavedRecipe(name = name.trim(), basis = WeightBasis.REFERENCE_ESTIMATE.takeIf { b -> list.any { it.basis == b } }) else null)
                        failed = !ok
                        if (!ok) saving = false
                        else toast(context, if (replacing != null) "Updated ${list.first().name}" else "Logged ${list.size} ${if (list.size == 1) "food" else "foods"} to $slot" + if (keep) " and saved the recipe" else "")
                    }
                }
            }
        }
    }
}

/** How a weight came about, for AI meals. */
@Composable
fun BasisBadge(basis: WeightBasis?) { when (basis) { WeightBasis.REFERENCE_ESTIMATE -> Badge("Ref Est.", Gold); WeightBasis.SCALE_GRAMS -> Badge("Scale", Green); null -> {} } }

@Composable
fun ConfidenceBadge(c: Confidence) = Badge("$c confidence", when (c) { Confidence.High -> Green; Confidence.Medium -> Gold; Confidence.Low -> Orange })

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemCard(item: MealItem, change: (MealItem) -> Unit, remove: () -> Unit) {
    Column(Modifier.fillMaxWidth().glassCard().padding(start = 12.dp, top = 6.dp, bottom = 12.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (!item.typed) Badge(item.part.label, Teal)
                BasisBadge(item.basis)
                if (item.guessed) Badge("Weight by eye", Gold)
                if (!item.typed) ConfidenceBadge(item.confidence)
                wasteTag(item.waste)?.let { Badge(it, Muted) }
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
        WasteSection(item.grams, item.macros, Waste(item.waste, item.wasteNote), { change(item.copy(waste = it.grams, wasteNote = it.note)) }) { }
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
