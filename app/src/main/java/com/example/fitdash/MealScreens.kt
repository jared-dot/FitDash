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
    if (one && mode == SizeMode.SCALE) Entry(w.meat.value, { w.meat.value = it }, "Weight as served (g), if you know it", keyboard = KeyboardType.Decimal)
    else if (mode != SizeMode.REFERENCE) {
        Text("Weigh each part on its own if you can. Leave blank what you didn't weigh.", color = Muted, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Entry(w.meat.value, { w.meat.value = it }, "Cooked Meat (g)", Modifier.weight(1f), KeyboardType.Decimal); Entry(w.veg.value, { w.veg.value = it }, "Vegetables (g)", Modifier.weight(1f), KeyboardType.Decimal)
        }
        Entry(w.sauce.value, { w.sauce.value = it }, "Soup / Sauce (g)", keyboard = KeyboardType.Decimal)
    }
    if (mode != SizeMode.SCALE) {
        Text("What's next to the food in the photo?", color = Ink, fontSize = 15.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Anchor.entries.forEach { a ->
                val on = a in w.anchors
                Text(a.label, Modifier.clip(SmallShape).background(if (on) Pick else FieldBg).border(1.dp, Line, SmallShape).toggleable(on, role = Role.Checkbox) { w.toggle(a) }.padding(horizontal = 13.dp, vertical = 11.dp),
                    color = if (on) textOn(Pick) else Ink, fontSize = 14.sp)
            }
        }
        if (Anchor.OTHER in w.anchors) Entry(w.other.value, { w.other.value = it }, "What it is and its size", placeholder = "Blue bowl, 15 cm across")
        w.anchors.filter { it != Anchor.OTHER }.forEach { a -> w.size(a).let { s ->
            if (s.isNotEmpty()) Text("${a.label}: $s", color = Muted, fontSize = 13.sp)
            else if (a == Anchor.HAND) Text("Add your hand's size in Settings under Portion References for a better estimate.", color = Muted, fontSize = 13.sp)
        } }
        Text(if (mode == SizeMode.BOTH) "How much of what you didn't weigh, if you want to say" else "How much, if you want to say", color = Ink, fontSize = 15.sp)
        if (one) w.portions.getValue(MealPart.MEAT).let { Entry(it.value, { x -> it.value = x }, "Such as 1.5 palms or 1 fist") }
        else w.portions.forEach { (part, text) -> Entry(text.value, { text.value = it }, when (part) { MealPart.MEAT -> "Meat, such as 1 palm"; MealPart.VEG -> "Vegetables, such as 1 fist"; else -> "Soup or sauce, such as 2 thumbs" }) }
    }
    Entry(w.note.value, { w.note.value = it }, "Optional Note", placeholder = "Fat trimmed, soy and vinegar base, no rice")
    Text("Counting pieces? Say so here, such as \"per 1 pc\" or \"I ate 3 slices\".", color = Muted, fontSize = 13.sp)
    if (w.wrong) Text("Weights should be plain numbers in grams.", color = Red, fontSize = 13.sp)
}

/**
 * Photo and weights in, foods out. The app itself asks the AI you've set up. The meal is put on its day first, so the AI can take its time: `asked` gets the
 * draft that's being estimated, which can be watched or left alone.
 */
@Composable
fun ScanMealScreen(dao: FoodDao, date: String, meal: Meal, aiReady: Boolean, paste: () -> Unit, drafted: () -> Unit, asked: (Long) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fields = rememberWeights()
    var slot by rememberSaveable { mutableStateOf(meal) }
    var version by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    val image = remember(version) { MealPhoto.file(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
    val angles = remember(version) { MealPhoto.angles(context) }
    val leave = { MealPhoto.clear(context); back() }
    // Whether the camera and gallery are for another angle, and not for the main picture
    var adding by rememberSaveable { mutableStateOf(false) }
    fun use(uris: List<Uri>) {
        // Until the pictures are in place, the meal can't be sent without them
        saving = true
        scope.launch { try { MealPhoto.take(context, uris, adding) } catch (e: CancellationException) { throw e } catch (e: Exception) { toast(context, "That photo couldn't be used") } finally { version++; saving = false } }
    }
    var shooting by rememberSaveable { mutableStateOf(false) }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) use(listOf(uri)) }
    val choose = { gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
    if (shooting) { MealCameraScreen({ shooting = false }, { shooting = false; choose() }, several = true, have = if (adding) 1 + angles.size else 0) { files -> shooting = false; use(files.map { Uri.fromFile(it) }) }; return }

    BackHandler(onBack = leave)
    Page({ TopBar("Scan Meal (AI)", leave, subtitle = dayTitle(LocalDate.parse(date))) }) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!aiReady) Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("No API key needed: save the meal as a draft now, and estimate it later with any AI app. With a free AI set up in Settings under AI Provider, it can be analyzed right here.", color = Muted, fontSize = 14.sp)
                QuietButton("Use Paste AI Log Instead", Modifier.fillMaxWidth(), onClick = paste)
            }
            Column(Modifier.fillMaxWidth().card().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (image != null) Image(image, "Your meal", Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuietButton(if (image == null) "Take Photo" else "Retake", Modifier.weight(1f), icon = Ico.Camera, enabled = !saving) { adding = false; shooting = true }
                    QuietButton(if (image == null) "From Gallery" else "Change", Modifier.weight(1f), enabled = !saving) { adding = false; choose() }
                }
                if (image != null) AngleRow(angles, version, !saving, { MealPhoto.dropAngle(context, it); version++ }) { adding = true; shooting = true }
            }
            Picker(Meal.entries.map { it.name }, slot.ordinal) { slot = Meal.entries[it] }
            Weights(fields)
            if (aiReady) Text("The ${if (angles.isEmpty()) "photo" else "photos"}, sizes and note go to ${remember { AiSetup.first(context)?.preset?.short }} when you tap Estimate. The location and other details in them are removed first, and FitDash ${if (keepsPhotos(context)) "keeps a small copy on this phone for $PHOTO_DAYS days" else "deletes its copy once you're done"}.", color = Muted, fontSize = 13.sp)
        }
        // Stays above the keyboard, outside the part that scrolls
        Column(Modifier.padding(top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val something = image != null || fields.said
            fun put(ask: Boolean) {
                saving = true
                scope.launch {
                    val now = System.currentTimeMillis()
                    val id = dao.addDraft(draftOf(date, slot, DraftPhotos.keep(context, angles = MealPhoto.angles(context)), fields.weights, now).copy(asked = now.takeIf { ask }))
                    MealPhoto.clear(context)
                    if (ask) { DraftQueue.go(context); asked(id) } else { toast(context, "Saved to the Pending Queue"); drafted() }
                }
            }
            val canDraft = something && !fields.wrong && !saving
            if (aiReady) {
                MainButton("Estimate with AI", Modifier.fillMaxWidth(), enabled = image != null && !fields.wrong && !saving) { put(true) }
                QuietButton("Save as Draft (Estimate Later)", Modifier.fillMaxWidth(), enabled = canDraft) { put(false) }
            } else MainButton("Save as Draft (Estimate Later)", Modifier.fillMaxWidth(), enabled = canDraft) { put(false) }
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
        try { reading = holdToScale(readMeal(text), fields.weights).asAsked(fields.note.value) } catch (e: MealProblem) { problem = e.message }
    }
    reading?.let { r ->
        ReviewMeal(r, FoodSource.PASTE, r.meal ?: slot, "Log to", fields.weights.reference, { reading = null }, said = fields.note.value) { items, to, recipe -> 
            saved("the pasted meal") { dao.logMeal(mealEntries(items, FoodSource.PASTE, date, to, System.currentTimeMillis(), said = fields.note.value), recipe, mealIngredients(items)); true }.also { if (it) back() }
        }
        return
    }
    BackHandler(onBack = back)
    Page({ TopBar("Paste AI Log", back, subtitle = "No API key needed") }) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text("1. Copy the prompt", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Picker(Meal.entries.map { it.name }, slot.ordinal) { slot = Meal.entries[it] }
                Weights(fields)
                MainButton("Copy Prompt", Modifier.fillMaxWidth(), enabled = !fields.wrong) {
                    copyText(context, "FitDash meal prompt", MealPromptBuilder.build(fields.weights, slot))
                    toast(context, "Copied. Send it to your AI app with the photo.")
                }
                Text("Paste it into any AI app, such as Gemini or ChatGPT, together with a photo of your meal.", color = Muted, fontSize = 13.sp)
            }
            Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text("2. Paste the answer", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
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
            Column(Modifier.fillMaxWidth().clip(SmallShape).background(Well).border(1.dp, Line, SmallShape).clickable(onClickLabel = "Show all of it") { inspecting = true }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Raw Clipboard: ${rawFacts(answer)}", color = Muted, fontSize = 12.sp)
                Text(rawPreview(answer), color = Ink, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
            }
            MainButton("Sanitize & Retry", Modifier.fillMaxWidth()) { try { sanitizeMeal(answer).let { change(it); read(it) } } catch (e: MealProblem) { setProblem(e.message) } }
            QuietButton("Copy Repair Prompt", Modifier.fillMaxWidth()) { copyText(context, "FitDash repair prompt", repair(problem)); toast(context, "Copied. Send it in the same chat.") }
        }
    }
    Entry(answer, { change(it); setProblem(null) }, "Paste AI Response", Modifier.fillMaxWidth().heightIn(min = 130.dp, max = 260.dp), singleLine = false)
    if (inspecting) Panel("Raw Clipboard", { inspecting = false }) {
        Text(rawFacts(answer), color = Muted, fontSize = 13.sp)
        SelectionContainer { Text(rawMarked(answer), color = Ink, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace) }
    }
}

/** What the AI found, to check and correct. Nothing is logged until the button at the bottom, which starts with `action`. `replacing` is the entry that gets the new numbers, and `said` the note that went along. */
@Composable
fun ReviewMeal(reading: MealReading, source: FoodSource, meal: Meal, action: String, reference: MealReference?, back: (List<MealItem>) -> Unit, replacing: FoodLogEntry? = null, said: String = "", save: suspend (List<MealItem>, Meal, SavedRecipe?) -> Boolean) {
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
    Page({
        TopBar(if (replacing != null) "Review Estimate" else "Review Meal", leave) { SourceBadge(source.label); Spacer(Modifier.width(6.dp)) }
        // Above the scrolling part, so it's still there when you reach the button
        val byReference = items.count { it.basis == WeightBasis.REFERENCE_ESTIMATE }
        if (byReference > 0) Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(SmallShape).background(Gold.copy(alpha = 0.12f)).border(1.dp, Gold.copy(alpha = 0.6f), SmallShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Estimate (no scale)", color = Gold, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text((if (byReference == items.size) "These weights were" else "$byReference of ${items.size} weights were") + " judged from ${reference?.names() ?: "a reference"}, not weighed. Check the grams before you log.", color = Ink, fontSize = 13.sp)
        }
    }) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (reading.assumptions.isNotBlank()) Text("Assumed: ${reading.assumptions}", color = Violet, fontSize = 14.sp)
            reading.warnings.forEach { Text(it, color = Orange, fontSize = 14.sp) }
            if (replacing != null) Text("In your diary now: ${replacing.macros.short()}", color = Ink, fontSize = 14.sp)
            Text(if (items.any { it.serving != null }) "These are AI estimates. Set how many you ate, or pick another unit, and the numbers follow. Grams is what they weigh together." else "These are AI estimates. Changing the grams scales the rest of that food with it.", color = Muted, fontSize = 13.sp)
            items.forEachIndexed { i, item -> key(item.key) { ItemCard(item, said, { items[i] = it }) { items.removeAt(i) } } }
            if (replacing == null) QuietButton("Add a Row", Modifier.fillMaxWidth(), icon = Ico.Plus) { items.add(MealItem((items.maxOfOrNull { it.key } ?: 0) + 1, "", MealPart.OTHER, 100.0, Macros(), Confidence.High, typed = true)) }
            if (replacing == null) CheckRow("Save as Recipe", keep, "Log this dish again later with one tap") { keep = it }
            if (keep) Entry(name, { name = it }, "Recipe name")
        }
        Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (failed) Text("That couldn't be saved. Nothing was changed. Try again.", color = Red, fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("%,d kcal".format(total.kcal.roundToInt()), color = Gold, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("P ${total.protein.roundToInt()} g, C ${total.carbs.roundToInt()} g, F ${total.fat.roundToInt()} g", color = Ink, fontSize = 13.sp)
                }
                Picker(Meal.entries.map { it.name }, slot.ordinal, Modifier.width(142.dp)) { slot = Meal.entries[it] }
            }
            MainButton(if (replacing != null) action else "$action $slot", Modifier.fillMaxWidth(), enabled = !saving && items.isNotEmpty() && items.all { it.name.isNotBlank() } && (!keep || name.isNotBlank())) {
                // The second half of a double tap can get here before the button is switched off
                if (saving) return@MainButton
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
private fun ItemCard(item: MealItem, said: String, change: (MealItem) -> Unit, remove: () -> Unit) {
    Column(Modifier.fillMaxWidth().card().padding(start = 12.dp, top = 6.dp, bottom = 12.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (!item.typed) Badge(item.part.label, Teal)
                BasisBadge(item.basis)
                if (item.guessed) Badge("Weight by eye", Gold)
                if (!item.typed) ConfidenceBadge(item.confidence)
                wasteTag(item.left)?.let { Badge(it, Muted) }
            }
            IconBtn(Ico.Trash, "Delete ${item.name}", Muted, onClick = remove)
        }
        Entry(item.name, { change(item.copy(name = it)) }, "Food")
        if (item.servings.isNotEmpty()) {
            val sizes = sizesOf(item.servings)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                NumberField("Amount", item.amount, Modifier.weight(1f)) { if (it > 0) change(item.amounting(it)) }
                Picker(sizes.map { it.label }, sizes.indexOf(item.size), Modifier.weight(1.5f).padding(top = 6.dp)) { change(item.inUnit(sizes[it])) }
            }
            item.one?.let { Text("1 ${item.counted} is ${it.short()}", color = Muted, fontSize = 13.sp) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // In grams the amount above is the weight already
            if (item.servings.isEmpty() || item.serving != null) NumberField("Grams", item.grams, Modifier.weight(1f)) { if (it > 0) change(item.withGrams(it)) }
            NumberField("Calories", item.macros.kcal, Modifier.weight(1f)) { change(item.copy(macros = item.macros.copy(kcal = it))) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Protein", item.macros.protein, Modifier.weight(1f)) { change(item.copy(macros = item.macros.copy(protein = it))) }
            NumberField("Carbs", item.macros.carbs, Modifier.weight(1f)) { change(item.copy(macros = item.macros.copy(carbs = it))) }
            NumberField("Fat", item.macros.fat, Modifier.weight(1f)) { change(item.copy(macros = item.macros.copy(fat = it))) }
        }
        if (item.assumptions.isNotBlank()) Text(item.assumptions, color = Violet, fontSize = 13.sp)
        WasteSection(item.grams, item.macros, item.left, { change(item.leaving(it)) }, ai = !item.typed, said = "${item.name}. ${item.assumptions}. $said") { }
        if (item.odd) Text("The calories and macros don't add up. Check this one.", color = Orange, fontSize = 13.sp)
    }
}

/** Shows a number to a tenth and keeps what's being typed. When the value changes from elsewhere, such as by scaling, the text follows. */
@Composable
private fun NumberField(label: String, value: Double, modifier: Modifier, change: (Double) -> Unit) {
    var text by remember { mutableStateOf(fmt(tenth(value))) }
    val echo = remember { Echo().apply { type(value) } }
    LaunchedEffect(value) { if (echo.isNew(value) && number(text)?.let { abs(it - value) < 0.051 } != true) text = fmt(tenth(value)) }
    Entry(text, { text = it; number(it)?.takeIf { x -> x in 0.0..20_000.0 }?.let { x -> echo.type(x); change(x) } }, label, modifier, KeyboardType.Decimal)
}
