package com.example.fitdash

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun draftImage(photo: String?, sample: Int): ImageBitmap? {
    val context = LocalContext.current
    return produceState<ImageBitmap?>(null, photo, sample) {
        value = photo?.let { name -> withContext(Dispatchers.IO) { BitmapFactory.decodeFile(DraftPhotos.file(context, name).path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap() } }
    }.value
}

@Composable
private fun DraftPill(d: MealDraft) = if (d.id in DraftQueue.working) Badge("Estimating…", Violet) else if (d.status == DraftStatus.PARSED) Badge("Ready to check", Green) else if (d.error != null) Badge("Try again", Orange) else Badge("Pending AI", Gold)

private fun describe(d: MealDraft) = listOf(d.measured(), d.note).filter { it.isNotBlank() }.joinToString(". ").ifEmpty { if (d.photo != null) "Photo only, nothing weighed" else "" }

/** A draft in its meal in the diary. The outline and pill set it apart from what's been logged, and it has no calories. */
@Composable
fun DraftRow(d: MealDraft, title: String = "Meal to estimate", tap: () -> Unit) {
    val image = draftImage(d.photo, 8)
    Row(Modifier.fillMaxWidth().padding(8.dp).clip(SmallShape).background(Gold.copy(alpha = 0.06f)).border(1.dp, Gold.copy(alpha = 0.45f), SmallShape).clickable(onClickLabel = "Open", onClick = tap).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Track), contentAlignment = Alignment.Center) {
            if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Icon24(Ico.Camera, null, Muted, 20.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Color.White, fontSize = 15.sp)
            describe(d).let { if (it.isNotEmpty()) Text(it, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { DraftPill(d); if (d.basis == WeightBasis.REFERENCE_ESTIMATE) BasisBadge(d.basis) }
        }
        Icon24(Ico.Right, null, Muted, 18.dp)
    }
}

/** The counter above the meals, for drafts from every day. */
@Composable
fun QueueCard(drafts: List<MealDraft>, open: () -> Unit) {
    val ready = drafts.count { it.status == DraftStatus.PARSED }
    Row(Modifier.fillMaxWidth().glassCard().clickable(onClickLabel = "Open the queue", onClick = open).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("${drafts.size}", Modifier.clip(RoundedCornerShape(10.dp)).background(Gold).padding(horizontal = 9.dp, vertical = 3.dp), color = Bg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Column(Modifier.weight(1f)) {
            Text("Pending Queue", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(if (ready == 0) "Not in your totals until you confirm them" else if (ready == drafts.size) "Estimated and ready to check" else "$ready ready to check, ${drafts.size - ready} to estimate", color = Muted, fontSize = 13.sp)
        }
        Icon24(Ico.Right, null, Muted, 18.dp)
    }
}

/** Every meal that's waiting, whatever its day, with ways to estimate them together. */
@Composable
fun QueueScreen(dao: FoodDao, drafts: List<MealDraft>, aiReady: Boolean, open: (MealDraft) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = back)
    val pending = drafts.filter { it.status == DraftStatus.PENDING }
    val some = pending.take(MOST_AT_ONCE)
    var answer by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    fun read(text: String) {
        problem = null; result = null
        val a = try { readBatch(text, pending) } catch (e: MealProblem) { problem = e.message; return }
        scope.launch {
            a.readings.forEach { (id, r) -> dao.changeDraft(id) { if (it.status == DraftStatus.PENDING) it.parsed(r, FoodSource.PASTE) else it } }
            a.problems.forEach { (id, why) -> dao.changeDraft(id) { it.failed(why) } }
            answer = ""
            result = "${a.readings.size} ${if (a.readings.size == 1) "meal is" else "meals are"} ready to check" + (if (a.problems.isEmpty()) "." else ", ${a.problems.size} couldn't be read.")
        }
    }
    Column(Modifier.fillMaxSize().glassBackdrop().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar("Pending Queue", back, "Back to diary", if (drafts.size == 1) "1 meal, not counted yet" else "${drafts.size} meals, not counted yet")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (drafts.isEmpty()) Text("Nothing is waiting. Save a meal as a draft from Scan Meal, and it shows up here.", Modifier.padding(vertical = 24.dp), color = Muted, fontSize = 15.sp)
            else Column(Modifier.fillMaxWidth().glassCard()) {
                drafts.forEachIndexed { i, d ->
                    if (i > 0) Rule()
                    DraftRow(d, "${dayTitle(LocalDate.parse(d.date))}, ${d.meal}") { open(d) }
                    d.error?.takeIf { d.status == DraftStatus.PENDING }?.let { Text(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), color = Orange, fontSize = 13.sp) }
                }
            }
            if (pending.size > 1) Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text("Estimate ${if (some.size < pending.size) "$MOST_AT_ONCE of ${pending.size}" else "all ${pending.size}"} together", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                MainButton("Copy Prompt for ${some.size} Meals", Modifier.fillMaxWidth()) { copyText(context, "FitDash meal prompt", batchPrompt(some)); toast(context, "Copied. Send it to your AI app with the photos, in the same order.") }
                if (some.any { it.photo != null }) QuietButton("Share Photos and Prompt", Modifier.fillMaxWidth(), icon = Ico.Launch) { batchPrompt(some).let { copyText(context, "FitDash meal prompt", it); shareDrafts(context, some, it) } }
                AnswerBox(answer, { answer = it }, problem, { problem = it }, { batchRepair(it, some) }) { read(it) }
                if (answer.isNotBlank()) MainButton("Read Answers", Modifier.fillMaxWidth()) { read(answer) }
                if (aiReady) {
                    Rule()
                    val busy = pending.any { it.id in DraftQueue.working }
                    QuietButton(if (busy) "Estimating…" else "Estimate All with AI", Modifier.fillMaxWidth(), Violet, enabled = !busy) { DraftQueue.estimate(context, pending.map { it.id }) }
                    Text("Sends each photo, weights and note to ${remember { MealAi.first(context)?.preset?.short }}, one after the other.", color = Muted, fontSize = 13.sp)
                }
            }
            result?.let { Text(it, color = Green, fontSize = 14.sp) }
        }
    }
}

/** One draft: what was captured, both ways to get an estimate, and then the same review as any other AI meal. */
@Composable
fun DraftScreen(dao: FoodDao, d: MealDraft, aiReady: Boolean, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var answer by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewing by rememberSaveable { mutableStateOf(d.status == DraftStatus.PARSED) }
    var editing by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }
    val working = d.id in DraftQueue.working
    // An estimate that arrives while this is open goes straight to the review
    var before by remember { mutableStateOf(d.status) }
    LaunchedEffect(d.status) { if (before == DraftStatus.PENDING && d.status == DraftStatus.PARSED) reviewing = true; before = d.status }
    val reading = remember(d.answer, d.status, reviewing) { d.reading() }
    if (reviewing && reading != null) {
        // Fixed while it's open, so saving changes on the way out doesn't start it over
        val shown = remember { reading }
        ReviewMeal(shown, d.source ?: FoodSource.PASTE, d.meal, "Confirm & Log to", MealReference.read(d.reference), { items -> scope.launch { dao.changeDraft(d.id) { it.edited(items) }; reviewing = false } }) { items, to, recipe ->
            // Logging it twice is refused, which isn't a failure
            saved("the draft") { if (dao.logDraft(d.id, items, to, recipe, System.currentTimeMillis(), keepsPhotos(context))) DraftPhotos.drop(context, d.photo); true }.also { if (it) back() }
        }
        return
    }
    fun read(text: String) {
        problem = null
        val r = try { readMeal(text) } catch (e: MealProblem) { problem = e.message; return }
        scope.launch { dao.changeDraft(d.id) { it.parsed(r, FoodSource.PASTE) }; answer = ""; reviewing = true }
    }
    BackHandler(onBack = back)
    val prompt = { MealPromptBuilder.build(d.weights, d.meal, photo = d.photo != null) }
    val image = draftImage(d.photo, 2)
    Column(Modifier.fillMaxSize().glassBackdrop().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar("Pending Meal", back, subtitle = "${dayTitle(LocalDate.parse(d.date))}, ${d.meal}") {
            IconBtn(Ico.Trash, "Discard Draft", Muted) { discarding = true }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (image != null) Image(image, "Your meal", Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                Row(verticalAlignment = Alignment.CenterVertically) { Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) { DraftPill(d); BasisBadge(d.basis) }; QuietButton("Edit Details") { editing = true } }
                describe(d).let { if (it.isNotEmpty()) Text(it, color = Color.White, fontSize = 15.sp) }
            }
            if (d.status == DraftStatus.PARSED) Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                d.reading()?.let { r -> Text(r.items.joinToString(", ") { it.name }, color = Color.White, fontSize = 15.sp); Text(mealTotal(r.items).short(), color = Gold, fontSize = 14.sp) }
                MainButton("Review and Confirm", Modifier.fillMaxWidth()) { reviewing = true }
                QuietButton("Get a New Estimate", Modifier.fillMaxWidth()) { scope.launch { dao.changeDraft(d.id) { it.again() } } }
            } else {
                Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Text("Use any AI app, no key needed", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    MainButton("Copy Prompt", Modifier.fillMaxWidth()) { copyText(context, "FitDash meal prompt", prompt()); toast(context, if (d.photo != null) "Copied. Send it to your AI app with the photo." else "Copied. Send it to your AI app.") }
                    if (d.photo != null) {
                        QuietButton("Share Photo and Prompt", Modifier.fillMaxWidth(), icon = Ico.Launch) { prompt().let { copyText(context, "FitDash meal prompt", it); shareDrafts(context, listOf(d), it) } }
                        Text("Sharing sends the photo along. If the app you pick only takes the photo, paste the prompt in too. It's copied already.", color = Muted, fontSize = 13.sp)
                    }
                    AnswerBox(answer, { answer = it }, problem, { problem = it }, MealPromptBuilder::repair) { read(it) }
                    if (answer.isNotBlank()) MainButton("Review", Modifier.fillMaxWidth()) { read(answer) }
                }
                Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Or estimate it right here", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    d.error?.let { Text(it, color = Orange, fontSize = 14.sp) }
                    QuietButton(if (working) "Estimating…" else if (d.error != null) "Try Again" else "Estimate with AI", Modifier.fillMaxWidth(), Violet, enabled = aiReady && !working) { DraftQueue.estimate(context, listOf(d.id)) }
                    Text(if (aiReady) "Sends the photo, weights and note to ${remember { MealAi.first(context)?.preset?.short }}. You can leave this screen meanwhile." else "Optional. Set up a free AI in Settings under Meal AI Provider.", color = Muted, fontSize = 13.sp)
                }
            }
        }
    }
    if (editing) DetailsPanel(d, { editing = false }) { date, meal, w -> editing = false; scope.launch { dao.changeDraft(d.id) { it.described(date, meal, w) } } }
    if (discarding) ConfirmPanel("Discard this draft?", "The photo and details are deleted. Nothing is logged.", "Discard Draft", { discarding = false }) {
        // Not tied to this screen, which closes at once
        val app = context.applicationContext
        HealthSync.scope.launch { dao.deleteDraft(d.id); DraftPhotos.drop(app, d.photo) }
    }
}

@Composable
private fun DetailsPanel(d: MealDraft, close: () -> Unit, save: (String, Meal, MealWeights) -> Unit) {
    val fields = rememberWeights(d.weights)
    var meal by remember { mutableStateOf(d.meal) }
    var date by remember { mutableStateOf(LocalDate.parse(d.date)) }
    var picking by remember { mutableStateOf(false) }
    Panel("Edit Details", close, listOf("Cancel" to close, "Save" to if (fields.wrong) null else ({ save(date.toString(), meal, fields.weights.let { it.copy(note = it.note.trim()) }) }))) {
        QuietButton(dayTitle(date), Modifier.fillMaxWidth(), icon = Ico.Calendar) { picking = true }
        Picker(Meal.entries.map { it.name }, meal.ordinal) { meal = Meal.entries[it] }
        Weights(fields)
        if (d.status == DraftStatus.PARSED) Text("New weights rescale the estimate you already have.", color = Muted, fontSize = 13.sp)
    }
    if (picking) CalendarPanel(emptySet(), date, { picking = false }) { date = it; picking = false }
}
