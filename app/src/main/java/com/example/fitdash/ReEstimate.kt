package com.example.fitdash

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/*
 * A second look at one food that's already in the diary. It goes through the same prompt, parser, queue and review as a new meal, but the answer
 * is about one food, and it lands in the row that's already there.
 */

/**
 * An answer about one food as one item, even if the AI took it apart. It keeps the name you know it by, and a weight from the scale counts exactly. With
 * something `left`, the answer is about what was eaten.
 */
fun asOne(reading: MealReading, name: String, w: MealWeights, left: Waste = Waste()): MealReading {
    val all = reading.items
    val item = MealItem(0, name, all.maxBy { it.macros.kcal }.part, all.sumOf { it.grams }, all.map { it.macros }.total(), all.maxOf { it.confidence },
        all.map { it.assumptions }.filter { it.isNotBlank() }.distinct().joinToString(" ").take(160), inedible = all.mapNotNull { it.inedible }.takeIf { it.isNotEmpty() }?.sum())
        // Several foods in one answer have no single unit
        .let { x -> all.singleOrNull()?.let { x.copy(servings = it.servings, unit = it.unit, counted = it.counted, whole = it.whole) } ?: x }
    val grams = w.meat?.takeIf { it > 0 }
    // The weight is either for what's logged or for everything there was, whichever the answer comes closer to
    fun MealItem.held(g: Double) = if (whole != null && abs(whole - g) < abs(this.grams - g)) weighed(this.grams * g / whole) else weighed(g)
    val sized = (if (left.grams > 0) item.ate(left, grams) else item.withBonesIn().let { if (grams != null) it.held(grams) else it }).asAsked(w.note, weighed = grams != null)
    return reading.copy(items = listOf(if (grams != null) sized.copy(basis = WeightBasis.SCALE_GRAMS)
        else sized.copy(basis = WeightBasis.REFERENCE_ESTIMATE.takeIf { w.reference != null }, confidence = maxOf(item.confidence, Confidence.Medium))))
}

/**
 * An answer about what was eaten, put together with what was left. Its numbers already are what counts, so they're written down as what the whole portion
 * would have had, in a way that taking off what was left gives exactly the answer's own numbers again. That way nothing comes off twice, and the
 * adjustment can still be changed later.
 */
private fun MealItem.ate(left: Waste, served: Double?): MealItem {
    val kind = left.kind ?: WasteKind.BOTH
    val said = (inedible ?: left.bones).coerceAtLeast(0.0)
    val bones = when (kind) {
        WasteKind.BONES -> left.grams
        WasteKind.BOTH -> minOf(said, left.grams)
        WasteKind.FOOD -> if (served == null) said else minOf(said, (served - left.grams).coerceAtLeast(0.0))
    }
    val w = left.copy(kind = kind, inedible = bones)
    val whole = served ?: (grams + w.uneaten)
    val eaten = netGrams(whole, w)!!
    // An answer that repeats the whole weight still has the numbers it was asked for, which are for what was eaten
    val own = if (eaten <= 0 || abs(grams - whole) <= whole * 0.02) macros else macros * (eaten / grams)
    // As many as were eaten weigh what's gone from the plate and their own bones. What was left makes up the rest of the portion.
    val n = serving?.let { amount } ?: 0.0
    val each = if (n > 0 && eaten > 0) (eaten + bones) / n else 0.0
    return copy(grams = whole, macros = if (eaten <= 0) own else own * ((whole - bones) / eaten), whole = null,
        servings = if (each <= 0) servings else servings.map { if (it.label == counted && !it.measure) it.copy(grams = each) else it }).leaving(w)
}

/** An answer without units leaves the entry's own. There are still as many pieces, so a new weight is about what one weighs. */
private fun MealItem.countedLike(e: FoodLogEntry): MealItem = if (servings.isNotEmpty() || e.servings == null) this else
    copy(servings = readServings(e.servings).map { if (it.label == e.counted && !it.measure && e.amount > 0) it.copy(grams = grams / e.amount) else it }, unit = if (e.counted != null) e.unit else FoodUnit.GRAM, counted = e.counted)

/** The entry with a new estimate in it. Same row, day and time, so nothing is added twice here or in Health Connect. */
fun FoodLogEntry.reestimated(x: MealItem, from: FoodSource, into: Meal, photo: String?, said: String = ""): FoodLogEntry =
    mealEntries(listOf(x.countedLike(this)), from, date, into, at, photo, withoutPortion(said)).single().copy(id = id, run = run, scan = scan)

/** `left` is what was typed under Adjust Leftovers / Bones, saved or not. `asked` gets the draft that's being estimated. */
@Composable
fun ReEstimateScreen(dao: FoodDao, e: FoodLogEntry, aiReady: Boolean, left: Waste = e.waste, asked: (Long) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // A weight that was judged from a photo isn't worth repeating
    val fields = rememberWeights(MealWeights(meat = e.served?.takeIf { e.basis == WeightBasis.SCALE_GRAMS || !e.source.byAi }, note = portionNote(e)))
    var leftText by rememberSaveable { mutableStateOf(if (left.grams > 0) fmt(tenth(left.grams)) else "") }
    var kind by rememberSaveable { mutableStateOf(left.kind ?: if (left.bones >= 1 || mentionsBones("${e.name}. ${e.mealNote.orEmpty()} ${e.note}")) WasteKind.BONES else WasteKind.BOTH) }
    var leftNote by rememberSaveable { mutableStateOf(left.note.orEmpty()) }
    val rest = Waste(number(leftText)?.takeIf { it in 0.0..20_000.0 } ?: 0.0, leftNote.trim().ifEmpty { null }, kind = kind, inedible = left.inedible)
    val badRest = leftText.isNotBlank() && number(leftText)?.let { it in 0.0..20_000.0 } != true
    var version by remember { mutableIntStateOf(0) }
    var started by rememberSaveable { mutableStateOf(false) }
    var changed by rememberSaveable { mutableStateOf(false) }
    var shooting by rememberSaveable { mutableStateOf(false) }
    // Whether the camera and gallery are for what was left, or for another angle, and not for the meal itself
    var forRest by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var answer by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var pasted by remember { mutableStateOf<MealReading?>(null) }
    LaunchedEffect(Unit) {
        if (started) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            MealPhoto.clear(context)
            e.localImageUri?.let { DraftPhotos.file(context, it) }?.takeIf { it.exists() }?.copyTo(MealPhoto.file(context), overwrite = true)
            DraftPhotos.angles(context, e.localImageUri).forEachIndexed { i, f -> f.copyTo(MealPhoto.angle(context, i + 2), overwrite = true) }
        }
        started = true
        version++
    }
    fun picture(f: File) = if (!started) null else f.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap()
    val image = remember(version, started) { picture(MealPhoto.file(context)) }
    val angles = remember(version, started) { if (started && image != null) MealPhoto.angles(context) else emptyList() }
    val after = remember(version, started) { picture(MealPhoto.after(context)) }
    val withAfter = after != null && rest.grams > 0
    var saving by remember { mutableStateOf(false) }
    val leave = { MealPhoto.clear(context); back() }
    fun use(uris: List<Uri>) {
        saving = true
        scope.launch {
            try { if (forRest) MealPhoto.save(context, uris.first(), MealPhoto.after(context)) else { MealPhoto.take(context, uris, adding); changed = true } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { toast(context, "That photo couldn't be used") } finally { version++; saving = false }
        }
    }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) use(listOf(uri)) }
    val choose = { gallery.go(context, PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
    if (shooting) { MealCameraScreen({ shooting = false }, { shooting = false; choose() }, several = !forRest, have = if (adding && !forRest) 1 + angles.size else 0) { files -> shooting = false; use(files.map { Uri.fromFile(it) }) }; return }

    val weights = fields.weights
    val finish = { r: MealReading -> asOne(r, e.name, weights, rest) }
    pasted?.let { r ->
        ReviewMeal(r, FoodSource.PASTE, e.meal, "Update", weights.reference, { pasted = null }, replacing = e, said = weights.note) { items, into, _ ->
            val photo = if (!changed) e.localImageUri else if (keepsPhotos(context)) DraftPhotos.keep(context, angles = MealPhoto.angles(context)) else null
            if (saved("the new estimate for ${e.name}") { dao.updateEntry(e.reestimated(items.first(), FoodSource.PASTE, into, photo, weights.note)) == 1 }) {
                if (photo != e.localImageUri) DraftPhotos.drop(context, e.localImageUri)
                leave()
                true
            } else false
        }
        return
    }
    BackHandler(onBack = leave)
    val photos = (if (image != null) 1 + angles.size else 0) + if (withAfter) 1 else 0
    val prompt = { MealPromptBuilder.one(e.name, weights, image != null, rest, withAfter, angles.size) }
    val wrong = fields.wrong || badRest
    fun read(text: String) { problem = null; try { pasted = finish(readMeal(text)) } catch (x: MealProblem) { problem = x.message } }
    Page({ TopBar("Re-estimate", leave, subtitle = e.name) }) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("In your diary now: ${e.amountText}, ${e.macros.short()}", color = Muted, fontSize = 13.sp)
                if (image != null) Image(image, "Your meal", Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuietButton(if (image == null) "Take Photo" else "Retake", Modifier.weight(1f), icon = Ico.Camera, enabled = !saving) { forRest = false; adding = false; shooting = true }
                    QuietButton(if (image == null) "From Gallery" else "Change", Modifier.weight(1f), enabled = !saving) { forRest = false; adding = false; choose() }
                }
                if (image != null) AngleRow(angles, version, !saving, { MealPhoto.dropAngle(context, it); changed = true; version++ }) { forRest = false; adding = true; shooting = true }
                if (image == null) Text("There's no photo with this entry. You can add one, or go by the weight and note.", color = Muted, fontSize = 13.sp)
            }
            Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) { Weights(fields, one = true) }
            Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Anything left on the plate?", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Entry(leftText, { leftText = it }, "Left on the plate (g)", keyboard = KeyboardType.Decimal)
                if (badRest) Text("Weights should be plain numbers in grams.", color = Red, fontSize = 13.sp)
                if (rest.grams > 0) {
                    KindChips(kind) { kind = it }
                    Entry(leftNote, { leftNote = it.take(60) }, "What it was, optional", placeholder = "Trimmed fat, half the skin")
                    if (after != null) Image(after, "What was left", Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        QuietButton(if (after == null) "Photo of It" else "Retake", Modifier.weight(1f), icon = Ico.Camera, enabled = !saving) { forRest = true; shooting = true }
                        QuietButton(if (after == null) "From Gallery" else "Change", Modifier.weight(1f), enabled = !saving) { forRest = true; choose() }
                    }
                    weights.meat?.let { s -> if (kind != WasteKind.FOOD) Text(wasteSum(s, rest), color = Teal, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                    Text("The AI is asked about what you ate, so nothing comes off its answer a second time.", color = Muted, fontSize = 13.sp)
                }
            }
            if (aiReady) Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Estimate it right here", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                MainButton("Estimate with AI", Modifier.fillMaxWidth(), enabled = started && !saving && !wrong) {
                    saving = true
                    scope.launch {
                        val now = System.currentTimeMillis()
                        val photo = if (image == null) null else if (!changed) e.localImageUri else DraftPhotos.keep(context, angles = MealPhoto.angles(context))
                        val id = dao.askAgain(draftOf(e.date, e.meal, photo, weights, now).copy(asked = now, entryId = e.id, food = e.name, leftover = rest.takeIf { it.grams > 0 }?.json(),
                            afterPhoto = if (withAfter) DraftPhotos.keep(context, MealPhoto.after(context)) else null))
                        MealPhoto.clear(context)
                        DraftQueue.go(context)
                        asked(id)
                    }
                }
                Text("Sends ${if (photos > 1) "the $photos photos, " else if (photos == 1) "the photo, " else ""}the food's name, your weights and notes to ${remember { AiSetup.first(context)?.preset?.short }}. It goes on in the background, and nothing changes until you've checked the answer.", color = Muted, fontSize = 13.sp)
            }
            Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text(if (aiReady) "Or use any AI app" else "Use any AI app, no key needed", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                MainButton("Copy Prompt", Modifier.fillMaxWidth(), enabled = !wrong) { copyText(context, "FitDash meal prompt", prompt()); toast(context, if (photos > 1) "Copied. Send it to your AI app with the $photos photos, the meal first." else if (photos == 1) "Copied. Send it to your AI app with the photo." else "Copied. Send it to your AI app.") }
                if (photos > 0) QuietButton(if (photos > 1) "Share Photos and Prompt" else "Share Photo and Prompt", Modifier.fillMaxWidth(), icon = Ico.Launch) { prompt().let { copyText(context, "FitDash meal prompt", it); sharePhotos(context, listOf(MealPhoto.file(context)) + angles + listOfNotNull(MealPhoto.after(context).takeIf { withAfter }), it) } }
                AnswerBox(answer, { answer = it }, problem, { problem = it }, MealPromptBuilder::repair) { read(it) }
                if (answer.isNotBlank()) MainButton("Review", Modifier.fillMaxWidth()) { read(answer) }
            }
        }
    }
}
