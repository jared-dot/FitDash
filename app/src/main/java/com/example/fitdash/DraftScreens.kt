package com.example.fitdash

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A kept photo by its name. Null while it loads, and when it's gone. */
@Composable
fun draftImage(photo: String?, sample: Int): ImageBitmap? {
    val context = LocalContext.current
    return produceState<ImageBitmap?>(null, photo, sample) {
        value = photo?.let { name -> withContext(Dispatchers.IO) { BitmapFactory.decodeFile(DraftPhotos.file(context, name).path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap() } }
    }.value
}

@Composable
private fun DraftPill(d: MealDraft) = if (d.asked != null) Badge(if (DraftQueue.working.let { it == null || it == d.id }) "Estimating…" else "In line", Violet) else if (d.status == DraftStatus.PARSED) Badge("Ready to check", Green) else if (d.error != null) Badge("Try again", Orange) else Badge("Pending AI", Gold)

private fun describe(d: MealDraft) = listOf(if (d.food != null) listOfNotNull(d.meatGrams?.let { "${fmt(it)} g served" }, d.left.takeIf { it.grams > 0 }?.let { "${fmt(tenth(it.grams))} g ${it.kind?.said ?: "left"}" }).joinToString(", ") else d.measured(), d.note).filter { it.isNotBlank() }.joinToString(". ").ifEmpty { if (d.photo != null) "Photo only, nothing weighed" else "" }

/** A draft in its meal in the diary. The outline and pill set it apart from what's been logged, and it has no calories. */
@Composable
fun DraftRow(d: MealDraft, title: String = d.food?.let { "$it, new estimate" } ?: "Meal to estimate", tap: () -> Unit) {
    val image = draftImage(d.photo, 8)
    Row(Modifier.fillMaxWidth().padding(8.dp).clip(SmallShape).background(Gold.copy(alpha = 0.06f)).border(1.dp, Gold.copy(alpha = 0.45f), SmallShape).clickable(onClickLabel = "Open", onClick = tap).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Track), contentAlignment = Alignment.Center) {
            if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Icon24(Ico.Camera, null, Muted, 20.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Ink, fontSize = 15.sp)
            describe(d).let { if (it.isNotEmpty()) Text(it, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { DraftPill(d); if (d.basis == WeightBasis.REFERENCE_ESTIMATE) BasisBadge(d.basis) }
        }
        Icon24(Ico.Right, null, Muted, 18.dp)
    }
}

/** The counter above the meals, for the drafts of the day that's open. */
@Composable
fun QueueCard(drafts: List<MealDraft>, open: () -> Unit) {
    val ready = drafts.count { it.status == DraftStatus.PARSED }
    Row(Modifier.fillMaxWidth().card().clickable(onClickLabel = "Open the queue", onClick = open).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("${drafts.size}", Modifier.clip(RoundedCornerShape(10.dp)).background(Gold).padding(horizontal = 9.dp, vertical = 3.dp), color = textOn(Gold), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Column(Modifier.weight(1f)) {
            Text("Pending Queue", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(if (ready == 0) if (drafts.any { it.asked != null }) "Estimating in the background" else "Not in your totals until you confirm them" else if (ready == drafts.size) "Estimated and ready to check" else "$ready ready to check, ${drafts.size - ready} to estimate", color = Muted, fontSize = 13.sp)
        }
        Icon24(Ico.Right, null, Muted, 18.dp)
    }
}

/** The meals that are waiting on one day, with ways to estimate them together. Other days have a queue of their own. */
@Composable
fun QueueScreen(dao: FoodDao, date: LocalDate, drafts: List<MealDraft>, aiReady: Boolean, open: (MealDraft) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = back)
    val pending = drafts.filter { it.status == DraftStatus.PENDING }
    // One prompt for several is about whole meals. Another estimate for a single food asks something else.
    val meals = pending.filter { it.food == null && it.asked == null }
    // More angles of a meal count too, because AI apps limit the pictures in a message
    val angles = remember(meals.map { it.id }) { meals.associate { it.id to DraftPhotos.angles(context, it.photo).size } }
    fun more(d: MealDraft) = angles[d.id] ?: 0
    val some = atOnce(meals) { if (it.photo == null) 0 else 1 + more(it) }
    var answer by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    fun read(text: String) {
        problem = null; result = null
        val a = try { readBatch(text, meals) } catch (e: MealProblem) { problem = e.message; return }
        scope.launch {
            a.readings.forEach { (id, r) -> dao.changeDraft(id) { if (it.status == DraftStatus.PENDING) it.parsed(r, FoodSource.PASTE) else it } }
            a.problems.forEach { (id, why) -> dao.changeDraft(id) { it.failed(why) } }
            answer = ""
            result = "${a.readings.size} ${if (a.readings.size == 1) "meal is" else "meals are"} ready to check" + (if (a.problems.isEmpty()) "." else ", ${a.problems.size} couldn't be read.")
        }
    }
    Page({ TopBar("Pending Queue", back, "Back to diary", "${dayTitle(date)}, ${drafts.size} waiting") }) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (drafts.isEmpty()) Text("Nothing is waiting. Save a meal as a draft from Scan Meal, and it shows up here.", Modifier.padding(vertical = 24.dp), color = Muted, fontSize = 15.sp)
            else Column(Modifier.fillMaxWidth().card()) {
                drafts.forEachIndexed { i, d ->
                    if (i > 0) Rule()
                    DraftRow(d, "${dayTitle(LocalDate.parse(d.date))}, ${d.food ?: d.meal}") { open(d) }
                    d.error?.takeIf { d.status == DraftStatus.PENDING }?.let { Text(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), color = Orange, fontSize = 13.sp) }
                }
            }
            if (meals.size > 1) Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text("Estimate ${if (some.size < meals.size) "${some.size} of ${meals.size}" else "all ${meals.size}"} together", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                MainButton("Copy Prompt for ${some.size} Meals", Modifier.fillMaxWidth()) { copyText(context, "FitDash meal prompt", batchPrompt(some, ::more)); toast(context, "Copied. Send it to your AI app with the photos, in the same order.") }
                if (some.any { it.photo != null }) QuietButton("Share Photos and Prompt", Modifier.fillMaxWidth(), icon = Ico.Launch) { batchPrompt(some, ::more).let { copyText(context, "FitDash meal prompt", it); shareDrafts(context, some, it) } }
                AnswerBox(answer, { answer = it }, problem, { problem = it }, { batchRepair(it, some) }) { read(it) }
                if (answer.isNotBlank()) MainButton("Read Answers", Modifier.fillMaxWidth()) { read(answer) }
            }
            val ask = pending.filter { it.asked == null }
            if (aiReady && ask.size > 1) Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                QuietButton("Estimate All with AI", Modifier.fillMaxWidth(), Violet) { DraftQueue.ask(context, ask.map { it.id }) }
                Text("Sends each photo, weights and note to ${remember { AiSetup.first(context)?.preset?.short }}, one after the other. It goes on in the background.", color = Muted, fontSize = 13.sp)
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
    val asking = d.asked != null
    // The food in the diary that gets the new numbers, if this is about one
    val entry by produceState<FoodLogEntry?>(null, d.entryId) { value = d.entryId?.let { dao.entry(it) } }
    // Its answer shows up right here, so there's no need to announce it
    DisposableEffect(d.id) { DraftQueue.open = d.id; AiNotes.seen(context, d.id); onDispose { if (DraftQueue.open == d.id) DraftQueue.open = null } }
    // An estimate that arrives while this is open goes straight to the review. Saved, because Android may have ended the app in the meantime.
    var before by rememberSaveable { mutableStateOf(d.status) }
    LaunchedEffect(d.status) { if (before == DraftStatus.PENDING && d.status == DraftStatus.PARSED) reviewing = true; before = d.status }
    val reading = remember(d.answer, d.status, reviewing) { d.reading() }
    if (reviewing && reading != null && (d.food == null || entry != null)) {
        // Fixed while it's open, so saving changes on the way out doesn't start it over
        val shown = remember { reading }
        ReviewMeal(shown, d.source ?: FoodSource.PASTE, d.meal, if (d.food != null) "Update" else "Confirm & Log to", MealReference.read(d.reference), { items -> scope.launch { dao.changeDraft(d.id) { it.edited(items) }; reviewing = false } }, entry, d.note) { items, to, recipe ->
            val e = entry
            if (e != null) saved("the new estimate for ${e.name}") { dao.replaceWith(d.id, items.first(), to, System.currentTimeMillis(), keepsPhotos(context)) }
                .also { ok -> if (ok) { listOf(e.localImageUri, d.photo, d.afterPhoto).distinct().forEach { DraftPhotos.drop(context, it) }; back() } }
            // Logging it twice is refused, which isn't a failure
            else saved("the draft") { if (dao.logDraft(d.id, items, to, recipe, System.currentTimeMillis(), keepsPhotos(context))) DraftPhotos.drop(context, d.photo); true }.also { if (it) back() }
        }
        return
    }
    fun read(text: String) {
        problem = null
        val r = try { readMeal(text) } catch (e: MealProblem) { problem = e.message; return }
        scope.launch { dao.changeDraft(d.id) { it.parsed(r, FoodSource.PASTE) }; answer = ""; reviewing = true }
    }
    BackHandler(onBack = back)
    var version by remember { mutableIntStateOf(0) }
    var shooting by rememberSaveable { mutableStateOf(false) }
    val angles = remember(d.photo, version) { DraftPhotos.angles(context, d.photo) }
    fun add(uris: List<Uri>) { d.photo?.let { name -> scope.launch { try { DraftPhotos.addAngles(context, name, uris) } catch (e: CancellationException) { throw e } catch (e: Exception) { toast(context, "That photo couldn't be used") } finally { version++ } } } }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> if (uri != null) add(listOf(uri)) }
    if (shooting) { MealCameraScreen({ shooting = false }, { shooting = false; gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }, have = 1 + angles.size) { files -> shooting = false; add(files.map { Uri.fromFile(it) }) }; return }
    val prompt = { d.prompt(angles.size) }
    val several = angles.isNotEmpty() || d.photo != null && d.afterPhoto != null
    val image = draftImage(d.photo, 2)
    Page({
        TopBar(if (d.food != null) "New Estimate" else "Pending Meal", back, subtitle = "${dayTitle(LocalDate.parse(d.date))}, ${d.food ?: d.meal}") {
            IconBtn(Ico.Trash, "Discard Draft", Muted) { discarding = true }
        }
    }) {
        Column(Modifier.weight(1f).pageScroll().padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (image != null) Image(image, "Your meal", Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                // A food that's in the diary shares its pictures with that entry, so they're only changed there
                if (image != null) AngleRow(angles, version, !asking, add = { shooting = true }.takeIf { d.food == null && !asking })
                Row(verticalAlignment = Alignment.CenterVertically) { Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) { DraftPill(d); BasisBadge(d.basis) }; if (d.food == null && !asking) QuietButton("Edit Details") { editing = true } }
                describe(d).let { if (it.isNotEmpty()) Text(it, color = Ink, fontSize = 15.sp) }
            }
            if (asking) Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Estimating…", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("This can take a minute or two, and you don't have to wait for it. It goes on after you leave the app, and the answer will be here, on ${dayTitle(LocalDate.parse(d.date)).let { if (it == "Today" || it == "Yesterday") it.lowercase() + "'s page" else it }}." +
                    if (RestNotes.allowed(context)) " You'll get a notification when it's ready." else "", color = Muted, fontSize = 14.sp)
                MainButton("Continue in Background", Modifier.fillMaxWidth(), onClick = back)
                QuietButton("Stop", Modifier.fillMaxWidth()) { scope.launch { dao.changeDraft(d.id) { it.stopped() } } }
            } else if (d.status == DraftStatus.PARSED) Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                d.reading()?.let { r -> Text(r.items.joinToString(", ") { it.name }, color = Ink, fontSize = 15.sp); Text(mealTotal(r.items).short(), color = Gold, fontSize = 14.sp) }
                MainButton("Review and Confirm", Modifier.fillMaxWidth()) { reviewing = true }
                if (d.food == null && image != null && angles.size < MOST_PHOTOS - 1) Text("Portion looks off? Add an angle above, then get a new estimate.", color = Muted, fontSize = 13.sp)
                QuietButton("Get a New Estimate", Modifier.fillMaxWidth()) { scope.launch { dao.changeDraft(d.id) { it.again() } } }
            } else {
                Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Text("Use any AI app, no key needed", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    MainButton("Copy Prompt", Modifier.fillMaxWidth()) { copyText(context, "FitDash meal prompt", prompt()); toast(context, if (several) "Copied. Send it to your AI app with the photos, in the same order." else if (d.photo != null) "Copied. Send it to your AI app with the photo." else "Copied. Send it to your AI app.") }
                    if (d.photo != null) {
                        QuietButton(if (several) "Share Photos and Prompt" else "Share Photo and Prompt", Modifier.fillMaxWidth(), icon = Ico.Launch) { prompt().let { copyText(context, "FitDash meal prompt", it); shareDrafts(context, listOf(d), it) } }
                        Text("Sharing sends the ${if (several) "photos" else "photo"} along. If the app you pick only takes ${if (several) "those" else "the photo"}, paste the prompt in too. It's copied already.", color = Muted, fontSize = 13.sp)
                    }
                    AnswerBox(answer, { answer = it }, problem, { problem = it }, MealPromptBuilder::repair) { read(it) }
                    if (answer.isNotBlank()) MainButton("Review", Modifier.fillMaxWidth()) { read(answer) }
                }
                Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Or estimate it right here", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    d.error?.let { Text(it, color = Orange, fontSize = 14.sp) }
                    QuietButton(if (d.error != null) "Try Again" else "Estimate with AI", Modifier.fillMaxWidth(), Violet, enabled = aiReady) { DraftQueue.ask(context, listOf(d.id)) }
                    Text(if (aiReady) "Sends the ${if (several) "photos" else "photo"}, weights and note to ${remember { AiSetup.first(context)?.preset?.short }}. It goes on in the background." else "Optional. Set up a free AI in Settings under AI Provider.", color = Muted, fontSize = 13.sp)
                }
            }
        }
    }
    if (editing) DetailsPanel(d, { editing = false }) { date, meal, w -> editing = false; scope.launch { dao.changeDraft(d.id) { it.described(date, meal, w) } } }
    if (discarding) ConfirmPanel("Discard this draft?", if (d.food != null) "${d.food} stays in your diary the way it is." else "The photo and details are deleted. Nothing is logged.", "Discard Draft", { discarding = false }) {
        // Not tied to this screen, which closes at once
        val app = context.applicationContext
        HealthSync.scope.launch { dao.deleteDraft(d.id); DraftPhotos.drop(app, d.photo); DraftPhotos.drop(app, d.afterPhoto) }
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
