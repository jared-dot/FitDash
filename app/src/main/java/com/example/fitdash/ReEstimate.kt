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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * A second look at one food that's already in the diary. It goes through the same prompt, parser, providers and review as a new meal, but the answer
 * is about one food, and it lands in the row that's already there.
 */

/** An answer about one food as one item, even if the AI took it apart. It keeps the name you know it by, and a weight from the scale counts exactly. */
fun asOne(reading: MealReading, name: String, w: MealWeights, waste: Waste = Waste()): MealReading {
    val all = reading.items
    val item = MealItem(0, name, all.maxBy { it.macros.kcal }.part, all.sumOf { it.grams }, all.map { it.macros }.total(), all.maxOf { it.confidence },
        all.map { it.assumptions }.filter { it.isNotBlank() }.distinct().joinToString(" ").take(160), waste = waste.grams, wasteNote = waste.note)
    val grams = w.meat?.takeIf { it > 0 }
    val sized = if (grams != null) item.withGrams(grams).copy(basis = WeightBasis.SCALE_GRAMS)
        else item.copy(basis = WeightBasis.REFERENCE_ESTIMATE.takeIf { w.reference != null }, confidence = maxOf(item.confidence, Confidence.Medium))
    return reading.copy(items = listOf(sized))
}

/** The entry with a new estimate in it. Same row, day and time, so nothing is added twice here or in Health Connect. */
fun FoodLogEntry.reestimated(x: MealItem, from: FoodSource, into: Meal, photo: String?): FoodLogEntry =
    mealEntries(listOf(x), from, date, into, at).single().copy(id = id, run = run, localImageUri = photo)

@Composable
fun ReEstimateScreen(dao: FoodDao, e: FoodLogEntry, aiReady: Boolean, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // A weight that was judged from a photo isn't worth repeating
    val fields = rememberWeights(MealWeights(meat = e.served?.takeIf { e.basis == WeightBasis.SCALE_GRAMS || !e.source.byAi }, note = e.note))
    var version by remember { mutableIntStateOf(0) }
    var started by rememberSaveable { mutableStateOf(false) }
    var changed by rememberSaveable { mutableStateOf(false) }
    var shooting by rememberSaveable { mutableStateOf(false) }
    var answer by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var pasted by remember { mutableStateOf<MealReading?>(null) }
    LaunchedEffect(Unit) {
        if (started) return@LaunchedEffect
        MealScan.clear()
        withContext(Dispatchers.IO) {
            MealPhoto.clear(context)
            e.localImageUri?.let { DraftPhotos.file(context, it) }?.takeIf { it.exists() }?.copyTo(MealPhoto.file(context), overwrite = true)
        }
        started = true
        version++
    }
    val image = remember(version, started) { if (!started) null else MealPhoto.file(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
    val leave = { MealScan.clear(); MealPhoto.clear(context); back() }
    fun use(uri: Uri) = scope.launch {
        try { MealPhoto.save(context, uri); MealScan.clear(); changed = true; version++ } catch (e: CancellationException) { throw e } catch (e: Exception) { toast(context, "That photo couldn't be used") }
    }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) use(uri) }
    val choose = { gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
    if (shooting) { MealCameraScreen({ shooting = false }, { shooting = false; choose() }) { file -> shooting = false; use(Uri.fromFile(file)) }; return }

    val weights = fields.weights
    val finish = { r: MealReading -> asOne(r, e.name, weights, e.waste) }
    val scanned = MealScan.reading
    (pasted ?: scanned)?.let { r ->
        val source = if (pasted != null) FoodSource.PASTE else MealScan.source
        ReviewMeal(r, source, e.meal, "Update", weights.reference, { pasted = null; MealScan.clear() }, replacing = e) { items, into, _ ->
            val photo = if (!changed) e.localImageUri else if (keepsPhotos(context)) DraftPhotos.keep(context) else null
            if (saved("the new estimate for ${e.name}") { dao.updateEntry(e.reestimated(items.first(), source, into, photo)) == 1 }) {
                if (photo != e.localImageUri) DraftPhotos.drop(context, e.localImageUri)
                leave()
                true
            } else false
        }
        return
    }
    BackHandler(onBack = leave)
    val prompt = { MealPromptBuilder.one(e.name, weights, image != null) }
    fun read(text: String) { problem = null; try { pasted = finish(readMeal(text)) } catch (x: MealProblem) { problem = x.message } }
    Column(Modifier.fillMaxSize().glassBackdrop().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar("Re-estimate", leave, subtitle = e.name)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("In your diary now: ${e.amountText}, ${e.macros.short()}", color = Muted, fontSize = 13.sp)
                if (image != null) Image(image, "Your meal", Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuietButton(if (image == null) "Take Photo" else "Retake", Modifier.weight(1f), icon = Ico.Camera, enabled = !MealScan.running) { shooting = true }
                    QuietButton(if (image == null) "From Gallery" else "Change", Modifier.weight(1f), enabled = !MealScan.running, onClick = choose)
                }
                if (image == null) Text("There's no photo with this entry. You can add one, or go by the weight and note.", color = Muted, fontSize = 13.sp)
            }
            Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) { Weights(fields, one = true) }
            if (aiReady) Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Estimate it right here", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                MealScan.error?.let { Text(it, color = Orange, fontSize = 14.sp) }
                MainButton(if (MealScan.running) "Estimating…" else if (MealScan.error != null) "Try Again" else "Estimate with AI", Modifier.fillMaxWidth(), enabled = started && !MealScan.running && !fields.wrong) { MealScan.start(context, weights, prompt(), finish) }
                Text("Sends ${if (image != null) "the photo, " else ""}the food's name, your weight and note to ${remember { MealAi.first(context)?.preset?.short }}.", color = Muted, fontSize = 13.sp)
            }
            Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text(if (aiReady) "Or use any AI app" else "Use any AI app, no key needed", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                MainButton("Copy Prompt", Modifier.fillMaxWidth(), enabled = !fields.wrong) { copyText(context, "FitDash meal prompt", prompt()); toast(context, if (image != null) "Copied. Send it to your AI app with the photo." else "Copied. Send it to your AI app.") }
                if (image != null) QuietButton("Share Photo and Prompt", Modifier.fillMaxWidth(), icon = Ico.Launch) { prompt().let { copyText(context, "FitDash meal prompt", it); sharePhotos(context, listOf(MealPhoto.file(context)), it) } }
                AnswerBox(answer, { answer = it }, problem, { problem = it }, MealPromptBuilder::repair) { read(it) }
                if (answer.isNotBlank()) MainButton("Review", Modifier.fillMaxWidth()) { read(answer) }
            }
        }
    }
}
