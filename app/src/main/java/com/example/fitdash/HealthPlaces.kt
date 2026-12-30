package com.example.fitdash

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.health.connect.client.PermissionController
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- Measurements ----

private val bodyParts = listOf("Waist", "Hips", "Chest", "Neck", "Shoulders", "Left Arm", "Right Arm", "Left Forearm", "Right Forearm", "Left Thigh", "Right Thigh", "Left Calf", "Right Calf")
private const val CM = 2.54
fun metricTape(c: Context) = prefs(c).getString("tape_unit", "in") == "cm"

@Composable
fun MeasuresPlace() {
    val context = LocalContext.current
    val track = rememberTrack()
    val all by remember { track.measures() }.collectAsState(emptyList())
    var cm by remember { mutableStateOf(metricTape(context)) }
    val by = remember(all) { all.groupBy { it.name } }
    val parts = bodyParts + by.keys.filter { it !in bodyParts }.sorted()
    var open by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }
    fun text(inches: Double) = if (cm) "${fmt(tenth(inches * CM))} cm" else "${fmt(tenth(inches))} in"
    Segments(listOf("Inches", "Centimeters"), if (cm) 1 else 0, compact = true) { cm = it == 1; prefs(context).edit().putString("tape_unit", if (cm) "cm" else "in").apply() }
    Rows(*parts.map { p -> @Composable { by[p].let { l -> SettingRow(p, l?.last()?.let { text(it.value) } ?: "Add", detail = l?.takeIf { it.size > 1 }?.let { x -> "${if (x.last().value >= x.first().value) "+" else "−"}${text(abs(x.last().value - x.first().value))} since ${dayTitle(LocalDate.parse(x.first().date))}" }) { open = p } } } }.toTypedArray())
    QuietButton("Add Your Own", Modifier.fillMaxWidth(), icon = Ico.Plus) { naming = true }
    Caption("Measure at the same spot and the same time of day, with the tape snug and not tight.")
    if (naming) NamePanel("Your Own Measurement", "Name", close = { naming = false }) { naming = false; if (it.isNotBlank()) open = it.trim().take(40) }
    open?.let { part ->
        val mine = by[part].orEmpty()
        var value by remember(part) { mutableStateOf("") }; var date by remember(part) { mutableStateOf(LocalDate.now()) }
        val inches = number(value)?.let { if (cm) it / CM else it }?.takeIf { it in 2.0..120.0 }
        Panel(part, { open = null }, listOf("Close" to { open = null }, "Save" to if (inches == null) null else ({ keep { track.add(Tracked(kind = TrackKind.MEASURE + part, date = "$date", at = momentOn(date), value = inches, name = part)) }; value = "" }))) {
            DayBar(date) { date = it }
            Entry(value, { value = it }, "Size (${if (cm) "cm" else "in"})", keyboard = KeyboardType.Decimal)
            TrendChart(mine.groupBy { it.date }.map { (d, l) -> Point(LocalDate.parse(d), if (cm) l.last().value * CM else l.last().value) }, Blue, part) { "${fmt(tenth(it))} ${if (cm) "cm" else "in"}" }
            mine.asReversed().take(20).forEach { m -> LogRow(dayTitle(LocalDate.parse(m.date)), "", text(m.value)) { keep { track.delete(m) } } }
        }
    }
}

// ---- Progress photos ----

val poses = listOf("Front", "Side", "Back")

object ProgressPhotos {
    /** The app's own folder. Galleries, other apps and Android's backups don't get to it. */
    fun file(c: Context, name: String) = File(File(c.filesDir, "progress").apply { mkdirs() }, name)
    suspend fun add(c: Context, uri: Uri, date: LocalDate, pose: String, weight: Double?) {
        val name = "${java.util.UUID.randomUUID()}.jpg"
        // Saved again as a plain picture, which leaves the place and the camera's notes behind
        MealPhoto.save(c, uri, file(c, name), 1600)
        database(c).track().addPhoto(ProgressPhoto(date = "$date", pose = pose, file = name, weight = weight))
    }
    suspend fun delete(c: Context, p: ProgressPhoto) { database(c).track().deletePhoto(p); withContext(Dispatchers.IO) { file(c, p.file).delete() } }
    fun camera(c: Context): Uri = FileProvider.getUriForFile(c, "${c.packageName}.files", File(File(c.cacheDir, "meal").apply { mkdirs() }, "progress.jpg"))
    /** The camera's own copy, which is only needed until it's saved. */
    fun clearCamera(c: Context) { File(File(c.cacheDir, "meal"), "progress.jpg").delete() }
}

@Composable
private fun rememberPhoto(p: ProgressPhoto, wide: Int): ImageBitmap? {
    val context = LocalContext.current
    return produceState<ImageBitmap?>(null, p.file, wide) {
        value = withContext(Dispatchers.IO) { runCatching {
            val path = ProgressPhotos.file(context, p.file).path
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(path, it) }
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = (size.outWidth / wide).coerceAtLeast(1).takeHighestOneBit() })?.asImageBitmap()
        }.getOrNull() }
    }.value
}

@Composable
fun PhotosPlace(w: World) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val track = rememberTrack()
    val all by remember { track.photos() }.collectAsState(emptyList())
    var pose by remember { mutableIntStateOf(0) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var open by remember { mutableStateOf<ProgressPhoto?>(null) }
    var comparing by remember { mutableStateOf(false) }
    val weights = remember(w.body) { w.body.filter { it.weight != null } }
    fun near(d: LocalDate) = weights.filter { abs(daysBetween(LocalDate.parse(it.date), d)) <= 7 }.minByOrNull { abs(daysBetween(LocalDate.parse(it.date), d)) }?.weight
    fun save(uri: Uri) { scope.launch { attempt { ProgressPhotos.add(context, uri, date, poses[pose], near(date)) }.onFailure { toast(context, "That photo couldn't be saved") }; ProgressPhotos.clearCamera(context) } }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let { uri -> save(uri) } }
    val target = remember { ProgressPhotos.camera(context) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) save(target) }
    val allowed = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) runCatching { camera.launch(target) } else toast(context, "The camera isn't allowed. Choose a photo instead.") }
    Group {
        DayBar(date) { date = it }
        Segments(poses, pose, compact = true) { pose = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MainButton("Take Photo", Modifier.weight(1f)) { if (context.checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) runCatching { camera.launch(target) }.onFailure { toast(context, "There's no camera app") } else allowed.launch(android.Manifest.permission.CAMERA) }
            QuietButton("Choose Photo", Modifier.weight(1f)) { gallery.go(context, PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Icon24(Ico.Lock, null, Muted, 16.dp); Caption("Only in FitDash on this phone. They aren't in your gallery or in any backup, and never go to the AI. Uninstalling FitDash deletes them.") }
    }
    val mine = all.filter { it.pose == poses[pose] }
    if (mine.size > 1) MainButton("Compare ${poses[pose]} Photos", Modifier.fillMaxWidth()) { comparing = true }
    if (all.isEmpty()) Caption("No photos yet. The same light, distance and clothes make them easy to compare.")
    all.groupBy { it.date }.toList().sortedByDescending { it.first }.take(40).forEach { (d, l) ->
        Group {
            Row { Text(dayTitle(LocalDate.parse(d)), Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold); l.firstNotNullOfOrNull { it.weight }?.let { Caption("${fmt(tenth(it))} lbs") } }
            l.chunked(3).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { p -> Column(Modifier.weight(1f)) { Box(Modifier.fillMaxWidth().aspectRatio(0.75f).clip(SmallShape).background(Well).semantics { contentDescription = "${p.pose} photo" }.tap { open = p }) { rememberPhoto(p, 300)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }; Caption(p.pose) } }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            } }
        }
    }
    open?.let { p -> Panel("${p.pose}, ${dayTitle(LocalDate.parse(p.date))}", { open = null }, listOf("Delete" to { keep { ProgressPhotos.delete(context, p) }; open = null }, "Close" to { open = null })) { rememberPhoto(p, 1000)?.let { Image(it, "${p.pose} photo", Modifier.fillMaxWidth().clip(SmallShape), contentScale = ContentScale.FillWidth) }; p.weight?.let { Fact("Weight around then", "${fmt(tenth(it))} lbs") } } }
    if (comparing && mine.size > 1) ComparePanel(mine) { comparing = false }
}

@Composable
private fun ComparePanel(photos: List<ProgressPhoto>, close: () -> Unit) {
    var a by remember { mutableIntStateOf(0) }; var b by remember { mutableIntStateOf(photos.lastIndex) }
    var slide by remember { mutableIntStateOf(0) }
    val names = photos.map { dayTitle(LocalDate.parse(it.date)) }
    val before = photos[a.coerceIn(photos.indices)]; val after = photos[b.coerceIn(photos.indices)]
    val one = rememberPhoto(before, 800); val two = rememberPhoto(after, 800)
    Panel("Compare", close) {
        Segments(listOf("Side by side", "Slider"), slide, compact = true) { slide = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Picker(names, a, Modifier.weight(1f)) { a = it }; Picker(names, b, Modifier.weight(1f)) { b = it } }
        if (slide == 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(one, two).forEachIndexed { i, x -> Box(Modifier.weight(1f).aspectRatio(0.6f).clip(SmallShape).background(Well)) { x?.let { Image(it, if (i == 0) "Before" else "After", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } } } }
        else {
            var at by remember { mutableFloatStateOf(0.5f) }
            val line = Color.White
            Box(Modifier.fillMaxWidth().aspectRatio(0.75f).clip(SmallShape).clipToBounds().background(Well).semantics { contentDescription = "Drag to compare" }.pointerInput(Unit) { detectHorizontalDragGestures { c, x -> c.consume(); at = (at + x / size.width).coerceIn(0f, 1f) } }) {
                two?.let { Image(it, "After", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                one?.let { Image(it, "Before", Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * at) { this@drawWithContent.drawContent() }; drawLine(line, Offset(size.width * at, 0f), Offset(size.width * at, size.height), 3.dp.toPx()) }, contentScale = ContentScale.Crop) }
            }
            Caption("Drag to the side. Left is ${names[a.coerceIn(names.indices)]}.")
        }
        if (before.weight != null && after.weight != null) Fact("Weight", "${fmt(tenth(before.weight))} to ${fmt(tenth(after.weight))} lbs, ${signed(after.weight - before.weight, "lbs")}")
    }
}

// ---- On the Body page ----

/** The measurements that have been taken, each with what changed since the first. */
@Composable
fun MeasureTiles(w: World) {
    val context = LocalContext.current
    val track = rememberTrack()
    val all by remember { track.measures() }.collectAsState(emptyList())
    val by = remember(all) { all.groupBy { it.name }.toList().sortedBy { (n, _) -> bodyParts.indexOf(n).let { if (it < 0) 99 else it } } }
    val cm = metricTape(context)
    fun text(inches: Double) = if (cm) "${fmt(tenth(inches * CM))} cm" else "${fmt(tenth(inches))} in"
    Group {
        Row(Modifier.clip(SmallShape).tap { w.go(Place.MEASURES) }, verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { CardHead("Measurements", Blue) }; Icon24(Ico.Right, "Open Measurements", Faint, 17.dp) }
        if (by.isEmpty()) Caption("A tape measure often shows progress before the scale does.")
        by.take(6).chunked(3).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (name, l) -> val change = l.last().value - l.first().value
                Column(Modifier.weight(1f).clip(SmallShape).background(Well).padding(10.dp)) { Text(name, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(text(l.last().value), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1); if (l.size > 1) Text((if (change >= 0) "+" else "−") + text(abs(change)), color = Muted, fontSize = 12.sp, maxLines = 1) } }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        } }
        QuietButton("Add a Measurement", Modifier.fillMaxWidth(), icon = Ico.Plus) { w.go(Place.MEASURES) }
    }
}

/** The first and the latest photo of the same pose, next to each other. */
@Composable
fun PhotoPair(w: World) {
    val track = rememberTrack()
    val all by remember { track.photos() }.collectAsState(emptyList())
    val pair = remember(all) { all.groupBy { it.pose }.values.filter { l -> l.first().date != l.last().date }.maxByOrNull { it.size }?.let { it.first() to it.last() } }
    Group {
        Row(Modifier.clip(SmallShape).tap { w.go(Place.PHOTOS) }, verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { CardHead("Progress Photos", Pink) }; Icon24(Ico.Right, "Open Progress Photos", Faint, 17.dp) }
        if (pair != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { listOf(pair.first, pair.second).forEach { p -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(0.75f).clip(SmallShape).background(Well).semantics { contentDescription = "${p.pose} photo, ${dayTitle(LocalDate.parse(p.date))}" }) { rememberPhoto(p, 500)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
            Caption(dayTitle(LocalDate.parse(p.date)) + (p.weight?.let { ", ${fmt(tenth(it))} lbs" } ?: "")) } } }
        else Caption(if (all.isEmpty()) "Private, on this phone only. Two photos of the same pose show up here side by side." else "Take another one of the same pose on a later day to compare.")
        QuietButton(if (all.isEmpty()) "Take the First Photo" else "Photos & Compare", Modifier.fillMaxWidth(), icon = Ico.Camera) { w.go(Place.PHOTOS) }
    }
}

// ---- Weight outlook ----

@Composable
fun OutlookPlace(w: World) {
    val today = LocalDate.now()
    val b = remember(w.body, w.t) { BodyStats(w.body, w.t, today) }
    val o = remember(b) { weightOutlook(b.weights, w.t.goalWeight, today) }
    val month = java.time.format.DateTimeFormatter.ofPattern("MMMM d, yyyy")
    Group {
        CardHead("Where It's Heading", Blue)
        if (o == null) Caption("This needs at least five weigh-ins over two weeks. You have ${b.weights.count { it.date > today.minusDays(28) }} in the last four weeks.")
        else {
            Big("${fmt(tenth(o.now))} lbs", "smoothed trend")
            Fact("Average change", "${signed(o.perWeek, "lbs")} a week"); Fact("In four weeks, estimated", "${fmt(tenth(o.inFourWeeks))} lbs")
            w.t.goalWeight?.let { g ->
                Fact("Goal", "${fmt(g)} lbs"); Fact("Goal date, estimated", o.goalDate?.format(month) ?: if (abs(g - o.now) < 1) "You're there" else "Not at this pace")
                val want = if (g < o.now) -1 else 1
                val pace = o.perWeek * want
                if (abs(g - o.now) >= 1) Text(when { pace < 0.1 -> "The trend isn't moving toward your goal right now."; pace < w.t.paceLow -> "Slower than your own band of ${fmt(w.t.paceLow)} to ${fmt(w.t.paceHigh)} lbs a week."; pace <= w.t.paceHigh -> "Right in your band of ${fmt(w.t.paceLow)} to ${fmt(w.t.paceHigh)} lbs a week."; else -> "Faster than your band of ${fmt(w.t.paceLow)} to ${fmt(w.t.paceHigh)} lbs a week." }, color = if (pace in w.t.paceLow..w.t.paceHigh) Green else Gold, fontSize = 14.sp)
            } ?: Caption("Set a goal weight to see when you'd get there.")
            Caption("The trend smooths out single days, which swing with water, salt and food. Dates assume the last four weeks simply go on, which they rarely do exactly.")
        }
    }
    o?.plateau?.let { days ->
        Group {
            CardHead("Steady for $days Days", Gold)
            Text("Your weekly average has stayed within a pound for ${days / 7} weeks.", color = Ink, fontSize = 15.sp)
            val food = w.food.filter { it.items > 0 && it.date > "${today.minusDays(28)}" }
            val lines = listOfNotNull(if (food.size < 20) "Food was logged on ${food.size} of the last 28 days, so there may be more calories than the diary shows." else null,
                w.day.avgSteps?.takeIf { it < w.t.steps * 0.8 }?.let { "Steps average %,d a day, under your goal of %,d.".format(it, w.t.steps) },
                if (b.fatChange != null && b.fatChange < -0.4) "Body fat went down ${fmt(tenth(-b.fatChange))} points in four weeks, so you may be building muscle while losing fat." else null,
                "A lighter body needs a little less energy, so the calories that worked before may now just hold your weight.", "New or harder training, salt, stress and little sleep can hide fat loss behind water for a few weeks.")
            lines.forEach { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Icon24(Ico.Info, null, Muted, 16.dp); Text(it, Modifier.weight(1f), color = Muted, fontSize = 14.sp, lineHeight = 20.sp) } }
            Caption("If holding your weight is the goal, this is what success looks like. FitDash doesn't change your calories by itself.")
        }
    }
    Group {
        CardHead("Body Fat Goal", Violet)
        val now = b.fat; val goal = w.t.goalFat
        Fact("Now", now?.let { "${fmt(tenth(it.value))}%, ${dayTitle(it.date)}" } ?: "Not measured"); Fact("Goal", goal?.let { "${fmt(it)}%" } ?: "Not set")
        if (now != null && goal != null) {
            Bar(goalProgress(b.fats.first().value, now.value, goal), Violet)
            Caption("${(goalProgress(b.fats.first().value, now.value, goal) * 100).roundToInt()}% of the way from ${fmt(tenth(b.fats.first().value))}%")
            b.weight?.let { x -> weightAtFat(x.value, now.value, goal)?.let { Fact("Weight at that body fat, estimated", "${fmt(tenth(it))} lbs"); Caption("If you keep all of your lean mass. Scales can be several points off, so treat this as a rough idea.") } }
        }
        QuietButton("Change Goals", Modifier.fillMaxWidth(), icon = Ico.Pencil) { w.settings(SettingsPage.WEIGHT) }
    }
}

// ---- Sleep ----

private val stageColors get() = listOf(fillOf(Violet), fillOf(Blue), fillOf(Teal), Track)

/** One night's stages under their name, as a bar across and as many side by side as fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SleepStages(n: SleepNight) {
    val colors = stageColors
    val stages = listOf("Deep" to n.deep, "REM" to n.rem, "Light" to n.light, "Awake" to n.awake).mapIndexedNotNull { i, (name, min) -> min?.takeIf { it > 0 }?.let { Triple(name, it, colors[i]) } }
    if (stages.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(STAGES, color = Muted, fontSize = 14.sp)
        Row(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) { stages.forEach { (_, min, tint) -> Box(Modifier.weight(min.toFloat()).fillMaxHeight().background(tint)) } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { stages.forEach { (name, min, tint) -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(tint))
            Text(name, color = Muted, fontSize = 14.sp, maxLines = 1, softWrap = false); Text(hm(min), color = Ink, fontSize = 14.sp, maxLines = 1, softWrap = false)
        } } }
    }
}

/** Stages of the nights that have them, newest last, one bar each. */
@Composable
private fun StageBars(nights: List<Pair<LocalDate, List<Double>>>, colors: List<Color>) = Canvas(Modifier.fillMaxWidth().height(130.dp).semantics { contentDescription = "Sleep stages each night" }) {
    val most = nights.maxOf { it.second.sum() }.coerceAtLeast(1.0)
    val gap = 4.dp.toPx(); val wide = (size.width - gap * (nights.size - 1)) / nights.size
    nights.forEachIndexed { i, (_, stages) ->
        var y = size.height
        stages.forEachIndexed { s, m -> val h = (m / most * size.height).toFloat(); if (h > 0) drawRoundRect(colors[s], Offset(i * (wide + gap), y - h), Size(wide, (h - 1.dp.toPx()).coerceAtLeast(1f)), CornerRadius(2.dp.toPx())); y -= h }
    }
}

@Composable
fun SleepPlace(w: World, night: LocalDate, turn: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    val track = rememberTrack()
    val daily by remember { track.daily() }.collectAsState(emptyList())
    val by = remember(daily) { daily.groupBy { it.kind }.mapValues { (_, l) -> l.associate { LocalDate.parse(it.date) to it.value } } }
    fun of(kind: String) = by[kind].orEmpty()
    val nights = of(TrackKind.SLEEP).ifEmpty { w.day.sleepDays.reversed().mapIndexed { i, m -> today.minusDays(i.toLong()) to m.toDouble() }.filter { it.second > 0 }.toMap() }
    val colors = stageColors
    val kinds = listOf(TrackKind.DEEP, TrackKind.REM, TrackKind.LIGHT, TrackKind.AWAKE); val names = listOf("Deep", "REM", "Light", "Awake")
    val latest = nights.keys.maxOrNull()
    val goal = w.t.sleepMin.toDouble()
    val slept = nights[night]
    if (latest == null) Empty(Ico.Clock, "No sleep recorded yet", "Nights from your watch, ring or phone show up here once they arrive in Health Connect.", "Apps & Devices") { w.settings(SettingsPage.APPS) }
    else Group {
        if (slept == null) { Text("Nothing recorded for this night", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium); MoreRow("Show the Latest Night" to { turn(latest) }) }
        else {
            Big(hm(slept.roundToInt()), "of ${hm(goal.roundToInt())}")
            Bar((slept / goal).toFloat(), if (slept >= goal) Green else Violet, Modifier.fillMaxWidth().height(8.dp))
            val stages = kinds.map { of(it)[night] }
            if (stages.any { it != null }) kinds.indices.forEach { i -> stages[i]?.let { Fact(names[i], "${hm(it.roundToInt())}, ${(it / (stages.filterNotNull().sum()) * 100).roundToInt()}%") } } else Caption("Its source didn't record stages.")
            of(TrackKind.AWAKE)[night]?.let { a -> Fact("Sleep efficiency", "${(slept / (slept + a) * 100).roundToInt()}%") }
            of(TrackKind.BED)[night]?.let { b -> Fact("Asleep from", clock(b.roundToInt())) }; of(TrackKind.WAKE)[night]?.let { Fact("Awake at", clock(it.roundToInt())) }
        }
    }
    val staged = nights.keys.filter { d -> kinds.any { of(it)[d] != null } }.sorted().takeLast(14)
    if (staged.isNotEmpty()) Group {
        CardHead("Stages", Violet)
        StageBars(staged.map { d -> d to kinds.map { of(it)[d] ?: 0.0 } }, colors)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { names.forEachIndexed { i, n -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { Box(Modifier.size(10.dp).clip(SmallShape).background(colors[i])); Caption(n) } } }
        kinds.take(3).forEachIndexed { i, k -> staged.mapNotNull { of(k)[it] }.takeIf { it.isNotEmpty() }?.let { Fact("Average ${names[i].lowercase()}", hm(it.average().roundToInt())) } }
        Caption("Watches estimate stages from movement and heart rate, so read them as a trend.")
    }
    Group {
        CardHead("Balance & Rhythm", Violet)
        listOf(7, 30).forEach { n ->
            val l = (0L until n).mapNotNull { nights[today.minusDays(it)] }
            if (l.isNotEmpty()) { val debt = l.sumOf { goal - it }.roundToInt(); Fact(if (debt > 0) "Sleep debt, last $n days" else "Sleep surplus, last $n days", "${hm(abs(debt))} over ${l.size} nights", if (debt > 60) Orange else Green) }
        }
        val beds = (0L..13L).mapNotNull { of(TrackKind.BED)[today.minusDays(it)]?.roundToInt() }; val wakes = (0L..13L).mapNotNull { of(TrackKind.WAKE)[today.minusDays(it)]?.roundToInt() }
        averageClock(beds, 12 * 60)?.let { Fact("Usual bedtime", clock(it)) }; averageClock(wakes, 18 * 60)?.let { Fact("Usual wake time", clock(it)) }
        bedtimeSpread(beds)?.let { s -> Fact("Bedtime varies by", "about ${duration(s)}", if (s <= 30) Green else if (s <= 60) Ink else Orange) }
        Caption("Over the last two weeks. Going to bed within about half an hour of the same time counts as steady here.")
    }
    Group { CardHead("Over Time", Violet); TrendChart(nights.toSortedMap().map { Point(it.key, it.value / 60) }, Violet, "Sleep", goal / 60) { hm((it * 60).roundToInt()) } }
    fun evening(m: Double) = (m - 720 + 1440) % 1440
    rememberNextAlarm().let { a -> Rows({ SettingRow("Wake-Up Alarm", a?.let { clock(it.first.minute) } ?: "Off", detail = a?.let { "Rings ${ringsIn(it.second, System.currentTimeMillis())}" } ?: "Rings until a small task is done") { w.settings(SettingsPage.SLEEP) } }) }
    of(TrackKind.BED).takeIf { it.size > 1 }?.let { l -> Group { CardHead("Bedtime", Violet); TrendChart(l.toSortedMap().map { Point(it.key, evening(it.value)) }, Violet, "Bedtime") { clock(((it.roundToInt() + 720) % 1440)) } } }
}

// ---- Heart and recovery ----

private class Vital(val kind: String, val title: String, val unit: String, val digits: Boolean, val note: String, val upIsGood: Boolean?)
private val vitals = listOf(
    Vital(TrackKind.HRV, "Heart Rate Variability", "ms", false, "Differs a lot between people, so only your own baseline means something. A week well under it often goes with stress, illness or hard training.", true),
    Vital(TrackKind.RESTING, "Resting Heart Rate", "bpm", false, "Tends to fall as you get fitter, and to rise for a few days with illness, alcohol or little sleep.", false),
    Vital(TrackKind.VO2, "VO2 Max", "ml/kg/min", true, "An estimate from your watch or phone, not a lab test. Its trend says more than the number.", true),
    Vital(TrackKind.SPO2, "Blood Oxygen", "%", true, "Wrist sensors are easily off by a few points. If you feel short of breath, get medical help whatever it says.", null),
    Vital(TrackKind.BREATHING, "Breathing Rate", "a minute", true, "Usually steady from night to night.", null))

/** For what a ring or watch only shows in its own app. A reading that arrives by itself for the same day takes its place. */
@Composable
fun ReadingPanel(close: () -> Unit) {
    val track = rememberTrack()
    val kinds = remember { listOf(Triple(TrackKind.HRV, "ms", 5.0..300.0), Triple(TrackKind.RESTING, "bpm", 25.0..130.0), Triple(TrackKind.SPO2, "%", 60.0..100.0), Triple(TrackKind.BREATHING, "a minute", 5.0..40.0)) }
    var kind by remember { mutableIntStateOf(0) }; var value by remember { mutableStateOf("") }; var date by remember { mutableStateOf(LocalDate.now()) }
    val (key, unit, range) = kinds[kind]
    val n = number(value)?.takeIf { it in range }
    Panel("Type In a Reading", close, listOf("Cancel" to close, "Save" to if (n == null) null else ({ keep { track.saveDaily(listOf(DailyMetric("$date", key, n, at = System.currentTimeMillis()))) }; close() }))) {
        Chips(kinds.map { k -> vitals.first { it.kind == k.first }.title }, { it == kind }) { kind = it; value = "" }
        Entry(value, { value = it }, "${vitals.first { it.kind == key }.title} ($unit)", keyboard = KeyboardType.Decimal)
        if (n == null && number(value) != null) Text("Between ${fmt(range.start)} and ${fmt(range.endInclusive)} $unit.", color = Orange, fontSize = 13.sp)
        DayBar(date) { date = it }
    }
}

/** One thing that speaks for or against a hard day, next to what's usual for you. */
@Composable
private fun Sign(title: String, value: String, usual: String, good: Boolean?) = Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Icon24(when (good) { true -> Ico.Check; false -> Ico.Alert; null -> Ico.Info }, when (good) { true -> "Good"; false -> "Worth a look"; null -> "As usual" }, when (good) { true -> Green; false -> Orange; null -> Muted }, 18.dp)
    Ends(Modifier.weight(1f), 10.dp, { Column { Text(title, color = Ink, fontSize = 15.sp); if (usual.isNotEmpty()) Caption(usual) } }) { Text(value, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End) }
}

/** How rested you are, from everything there is: last night, training, how you feel, and what a watch or ring measured. */
@Composable
fun RecoverySection(w: World) {
    val today = LocalDate.now()
    val track = rememberTrack()
    val daily by remember { track.daily() }.collectAsState(emptyList())
    val rows = remember(daily) { daily.groupBy { it.kind } }
    val (load, advice, _) = rememberLoad(w)
    Group {
        CardHead("Today", Pink)
        val slept = w.day.sleepMin; val goal = w.t.sleepMin
        Sign("Sleep", if (slept > 0) hm(slept) else "–", if (slept > 0) "Goal ${hm(goal)}" else "Nothing recorded last night", if (slept <= 0) null else if (slept >= goal * 0.9) true else if (slept < goal * 0.75) false else null)
        listOf(vitals[0], vitals[1]).forEach { v -> rows[v.kind]?.let { l -> baseline(l.map { Point(LocalDate.parse(it.date), it.value) }, today)?.let { b ->
            val off = b.off
            Sign(v.title, "${Math.round(b.latest.value)} ${v.unit}", b.usual?.let { "Usually ${Math.round(it)} ${v.unit}" } ?: "Your baseline is still being learned", if (off == null || abs(off) < 1) (if (b.usual == null) null else true) else (off > 0) == (v.upIsGood == true)) } } }
        val ratio = load.last().ratio
        Sign("Training Load", ratio?.let { "${(it * 100).roundToInt()}%" } ?: "–", loadWords(ratio), if (ratio == null) null else if (ratio > 1.5) false else if (ratio in 0.7..1.3) true else null)
        rows[CheckIn.SORENESS.key]?.lastOrNull()?.takeIf { it.date == "$today" }?.let { x -> val n = x.value.roundToInt(); Sign("Soreness", "$n of 5", "From your check-in", if (n >= 4) false else if (n <= 2) true else null) }
        if (advice.worthIt) Text("Several signs point to an easier week: ${advice.signs.joinToString(". ") { it.replaceFirstChar { c -> c.lowercase() } }}.", color = Orange, fontSize = 14.sp, lineHeight = 20.sp)
        Caption("Each one by itself, without a made-up score. None of this is a diagnosis.")
        MoreRow("Check In" to { w.go(Place.CHECKIN) }, "Training Load" to { w.go(Place.LOAD) })
    }
    RecoveryPlace(w, rows)
    MoreRow("Apps & Devices" to { w.settings(SettingsPage.APPS) })
}

@Composable
private fun RecoveryPlace(w: World, rows: Map<String, List<DailyMetric>>) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val shown = vitals.filter { rows[it.kind].orEmpty().isNotEmpty() }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { w.changed() }
    if (shown.isEmpty()) Group {
        Text("No readings from a watch or ring yet", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text("These need a watch, band or ring that measures them and shares them with Health Connect or Google Health. FitDash keeps every day it sees, so your baseline grows from now on.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
    }
    if (Health.available(context)) QuietButton("Allow Recovery Readings", Modifier.fillMaxWidth(), icon = Ico.Link) { ask.go(context, Health.recoveryPermissions) }
    var typing by remember { mutableStateOf(false) }
    QuietButton("Type In a Reading", Modifier.fillMaxWidth(), icon = Ico.Plus) { typing = true }
    if (typing) ReadingPanel { typing = false }
    shown.forEach { v ->
        val l = rows.getValue(v.kind)
        val points = remember(l) { l.map { Point(LocalDate.parse(it.date), it.value) } }
        fun text(x: Double) = "${fmt(if (v.digits) tenth(x) else Math.round(x).toDouble())} ${v.unit}"
        baseline(points, today)?.let { b ->
            Group {
                CardHead(v.title, Pink)
                Big(fmt(if (v.digits) tenth(b.latest.value) else Math.round(b.latest.value).toDouble()), "${v.unit}, ${dayTitle(b.latest.date).lowercase()}")
                Fact("Week's average", text(b.week))
                if (b.usual == null) Caption("The baseline needs two weeks of readings before this one.")
                else {
                    Fact("Usual, over up to 60 days", text(b.usual))
                    b.off?.let { off -> Text(if (abs(off) < 1) "This week is within your usual range." else "This week is clearly ${if (off > 0) "above" else "below"} your usual.", color = if (abs(off) < 1 || v.upIsGood == null) Ink else if ((off > 0) == v.upIsGood) Green else Orange, fontSize = 14.sp) }
                }
                TrendChart(points, Pink, v.title, b.usual) { text(it) }
                Fact("Source", l.last().source.ifEmpty { "Entered by you" })
                Caption(v.note)
            }
        }
    }
    Caption("Measured by your device and kept by FitDash. None of this is a diagnosis.")
}

// ---- Blood pressure and glucose ----

/** Brings in what a cuff or sensor app has put into Health Connect, after asking for just that one permission. */
@Composable
private fun FromHealthConnect(what: String, permission: String, bring: suspend (Context) -> Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun run() { scope.launch { attempt { bring(context) }.onSuccess { toast(context, if (it == 0) "Nothing new in Health Connect" else "Added $it ${if (it == 1) "reading" else "readings"}") }.onFailure { toast(context, "Health Connect couldn't be read") } } }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { if (permission in it) run() else toast(context, "$what isn't allowed in Health Connect") }
    if (Health.available(context)) QuietButton("Import from Health Connect", Modifier.fillMaxWidth(), icon = Ico.Link) { scope.launch { if (permission in attempt { Health.granted(context) }.getOrDefault(emptySet())) run() else ask.go(context, setOf(permission)) } }
}

/** Where a reading came from. What you typed in and what an app shared never look the same. */
private fun originOf(r: Tracked) = if (r.name.isBlank()) "Typed in" else "Imported from ${r.name}"

@Composable
private fun PressurePanel(close: () -> Unit) {
    val track = rememberTrack()
    var sys by remember { mutableStateOf("") }; var dia by remember { mutableStateOf("") }; var pulse by remember { mutableStateOf("") }; var note by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }; var at by remember { mutableStateOf<Int?>(null) }; var timing by remember { mutableStateOf(false) }
    val s = number(sys)?.takeIf { it in 60.0..260.0 }; val d = number(dia)?.takeIf { it in 30.0..180.0 }
    if (timing) { TimePanel("Time", at ?: java.time.LocalTime.now().let { it.hour * 60 + it.minute }, false, { timing = false }) { timing = false; at = it }; return }
    Panel("Blood Pressure", close, listOf("Cancel" to close, "Save" to if (s == null || d == null || s <= d) null else ({
        val moment = at?.let { date.atStartOfDay().plusMinutes(it.toLong()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() } ?: momentOn(date)
        val row = Tracked(kind = TrackKind.PRESSURE, date = "$date", at = moment, value = s, second = d, third = number(pulse)?.takeIf { it in 25.0..250.0 }, note = note.trim())
        keep { track.add(row) }; close()
    }))) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Entry(sys, { sys = it }, "Systolic", Modifier.weight(1f), KeyboardType.Number); Entry(dia, { dia = it }, "Diastolic", Modifier.weight(1f), KeyboardType.Number); Entry(pulse, { pulse = it }, "Pulse", Modifier.weight(1f), KeyboardType.Number) }
        if (s != null && d != null && s <= d) Text("Systolic is the higher number.", color = Orange, fontSize = 13.sp)
        DayBar(date) { date = it; at = null }
        TimeRow("Time", at, if (date == LocalDate.now()) "Now" else "Noon") { timing = true }
        Entry(note, { note = it.take(120) }, "Note, optional")
    }
}

/** The latest reading and how it has gone, for Vitals and for its own page. */
@Composable
private fun PressureCard(all: List<Tracked>, more: (() -> Unit)?) {
    var adding by remember { mutableStateOf(false) }
    var line by rememberSaveable { mutableIntStateOf(0) }
    Group {
        CardHead("Blood Pressure", Pink)
        val last = all.lastOrNull()
        if (last == null) Caption("No readings yet. Type them in, or bring them over from a cuff that shares with Health Connect.")
        else {
            Big("${last.value.roundToInt()}/${last.second?.roundToInt()}", "mmHg" + (last.third?.let { ", pulse ${it.roundToInt()}" } ?: ""))
            Caption("${dayTitle(LocalDate.parse(last.date))}, ${clockOf(last.at)}. ${originOf(last)}")
            Segments(listOf("Systolic", "Diastolic"), line, compact = true) { line = it }
            val points = remember(all, line) { all.groupBy { it.date }.mapNotNull { (day, l) -> l.mapNotNull { if (line == 0) it.value else it.second }.takeIf { it.isNotEmpty() }?.let { Point(LocalDate.parse(day), it.average()) } } }
            key(line) { TrendChart(points, if (line == 0) Pink else Blue, if (line == 0) "Systolic" else "Diastolic") { "${it.roundToInt()} mmHg" } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { MainButton("Add Reading", Modifier.weight(1f)) { adding = true }; if (more != null && all.isNotEmpty()) QuietButton("History", Modifier.weight(1f), onClick = more) }
        FromHealthConnect("Blood pressure", HealthExtras.pressurePermission) { HealthExtras.importPressure(it) }
    }
    if (adding) PressurePanel { adding = false }
}

@Composable
fun PressurePlace() {
    val track = rememberTrack()
    val all by remember { track.of(TrackKind.PRESSURE) }.collectAsState(emptyList())
    PressureCard(all, null)
    if (all.isNotEmpty()) Group { CardHead("History"); all.asReversed().take(60).forEach { r -> LogRow("${r.value.roundToInt()}/${r.second?.roundToInt()} mmHg", listOfNotNull("${dayTitle(LocalDate.parse(r.date))}, ${clockOf(r.at)}", r.third?.let { "pulse ${it.roundToInt()}" }, originOf(r), r.note.ifBlank { null }).joinToString(", ")) { keep { track.delete(r) } } } }
    Caption("FitDash doesn't rate your readings. Show them to your doctor. Above 180/120 with chest pain, shortness of breath, weakness or trouble seeing or speaking is an emergency: call emergency services.")
}

private const val MMOL = 18.0182
fun mmol(c: Context) = prefs(c).getString("glucose_unit", "mg") == "mmol"

private val glucoseKinds = listOf("Fasting", "After a meal", "Other")
private fun glucoseText(c: Context, mg: Double) = if (mmol(c)) "${fmt(tenth(mg / MMOL))} mmol/L" else "${mg.roundToInt()} mg/dL"

@Composable
private fun GlucosePanel(close: () -> Unit) {
    val context = LocalContext.current
    val track = rememberTrack()
    var mmol by remember { mutableStateOf(mmol(context)) }
    var value by remember { mutableStateOf("") }; var meal by remember { mutableIntStateOf(0) }; var note by remember { mutableStateOf("") }; var date by remember { mutableStateOf(LocalDate.now()) }
    val mg = number(value)?.let { if (mmol) it * MMOL else it }?.takeIf { it in 20.0..700.0 }
    Panel("Blood Glucose", close, listOf("Cancel" to close, "Save" to if (mg == null) null else ({ val row = Tracked(kind = TrackKind.GLUCOSE, date = "$date", at = momentOn(date), value = mg, second = if (meal < 2) meal.toDouble() else null, note = note.trim()); keep { track.add(row) }; close() }))) {
        Segments(listOf("mg/dL", "mmol/L"), if (mmol) 1 else 0, compact = true) { mmol = it == 1; prefs(context).edit().putString("glucose_unit", if (mmol) "mmol" else "mg").apply() }
        Entry(value, { value = it }, "Glucose (${if (mmol) "mmol/L" else "mg/dL"})", keyboard = KeyboardType.Decimal)
        Segments(glucoseKinds, meal, compact = true) { meal = it }
        DayBar(date) { date = it }
        Entry(note, { note = it.take(120) }, "Note, optional")
    }
}

@Composable
private fun GlucoseCard(all: List<Tracked>, more: (() -> Unit)?) {
    val context = LocalContext.current
    var adding by remember { mutableStateOf(false) }
    var kind by rememberSaveable { mutableIntStateOf(0) }
    Group {
        CardHead("Blood Glucose", Gold)
        val last = all.lastOrNull()
        if (last == null) Caption("No readings yet. A sensor works here if its own app shares readings with Health Connect. FitDash doesn't connect to any sensor directly.")
        else {
            Big(glucoseText(context, last.value), glucoseKinds[last.second?.roundToInt()?.coerceIn(0, 1) ?: 2].lowercase())
            Caption("${dayTitle(LocalDate.parse(last.date))}, ${clockOf(last.at)}. ${originOf(last)}")
            Segments(glucoseKinds, kind, compact = true) { kind = it }
            val l = all.filter { it.second == listOf(0.0, 1.0, null)[kind] }
            l.filter { it.date > "${LocalDate.now().minusDays(30)}" }.map { it.value }.takeIf { it.isNotEmpty() }?.let { Fact("Average, last 30 days", glucoseText(context, it.average())) }
            key(kind) { TrendChart(l.groupBy { it.date }.map { (d, x) -> Point(LocalDate.parse(d), x.map { it.value }.average()) }, Gold, "Glucose, ${glucoseKinds[kind].lowercase()}") { glucoseText(context, it) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { MainButton("Add Glucose", Modifier.weight(1f)) { adding = true }; if (more != null && all.isNotEmpty()) QuietButton("History", Modifier.weight(1f), onClick = more) }
        FromHealthConnect("Blood glucose", HealthExtras.glucosePermission) { HealthExtras.importGlucose(it) }
    }
    if (adding) GlucosePanel { adding = false }
}

@Composable
fun GlucosePlace() {
    val context = LocalContext.current
    val track = rememberTrack()
    val all by remember { track.of(TrackKind.GLUCOSE) }.collectAsState(emptyList())
    GlucoseCard(all, null)
    if (all.isNotEmpty()) Group { CardHead("History"); all.asReversed().take(60).forEach { r -> LogRow(glucoseText(context, r.value), listOf(glucoseKinds[r.second?.roundToInt()?.coerceIn(0, 1) ?: 2], "${dayTitle(LocalDate.parse(r.date))}, ${clockOf(r.at)}", originOf(r), r.note).filter { it.isNotBlank() }.joinToString(", ")) { keep { track.delete(r) } } } }
    Caption("FitDash doesn't rate readings or suggest doses. Follow the targets and the plan your care team gave you.")
}

// ---- Vitals and wellness, two parts of the Health tab ----

@Composable
fun VitalsSection(w: World) {
    val today = LocalDate.now()
    val track = rememberTrack()
    val pressure by remember { track.of(TrackKind.PRESSURE) }.collectAsState(emptyList())
    val glucose by remember { track.of(TrackKind.GLUCOSE) }.collectAsState(emptyList())
    val daily by remember { track.daily() }.collectAsState(emptyList())
    PressureCard(pressure) { w.go(Place.PRESSURE) }
    GlucoseCard(glucose) { w.go(Place.GLUCOSE) }
    val latest = remember(daily) { vitals.mapNotNull { v -> daily.lastOrNull { it.kind == v.kind }?.let { v to it } } }
    if (latest.isNotEmpty()) Group {
        CardHead("From Your Devices", Violet)
        latest.forEach { (v, x) -> Fact(v.title, "${fmt(if (v.digits) tenth(x.value) else Math.round(x.value).toDouble())} ${v.unit}"); Caption("${dayTitle(LocalDate.parse(x.date))}, ${x.source.ifEmpty { "typed in" }}") }
        MoreRow("Trends in Recovery" to { w.open(Section.RECOVERY) })
    }
    Caption("FitDash doesn't rate these readings, and a reading that arrives from two apps is kept once. Above 180/120 with chest pain, shortness of breath, weakness or trouble seeing or speaking is an emergency: call emergency services.")
}

/** Today's side of everything you do for yourself: how you feel, doses, a fast and what you drank. */
@Composable
fun WellnessSection(w: World, date: LocalDate) {
    val context = LocalContext.current
    val now = date == LocalDate.now()
    val iso = "$date"
    val track = rememberTrack()
    val every by remember { track.daily() }.collectAsState(emptyList())
    val mine = remember(every, iso) { every.filter { it.date == iso }.associateBy { it.kind } }
    var more by rememberSaveable { mutableStateOf(false) }
    val answers = CheckIn.entries.count { mine[it.key] != null }
    Group {
        CardHead(if (now) "How Are You Today?" else "How Was the Day?", Violet)
        MoodRow(date, mine[TrackKind.MOOD]?.value?.roundToInt())
        if (more || answers > 0) CheckIn.entries.forEach { q -> Five(q.label, mine[q.key]?.value?.roundToInt(), q.low, q.high, Teal) { v -> keep { answer(track, date, q.key, v) } } }
        else QuietButton("Add Energy, Stress and More", Modifier.fillMaxWidth(), icon = Ico.Plus) { more = true }
        val moodsBy = remember(every) { every.filter { it.kind == TrackKind.MOOD }.associate { LocalDate.parse(it.date) to it.value } }
        if (moodsBy.size > 1) { Rule(); Caption("The last two weeks"); Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { (13L downTo 0L).forEach { d -> val x = moodsBy[date.minusDays(d)]; Box(Modifier.weight(1f).height(22.dp).clip(SmallShape).background(x?.let { fillOf(moodColors[it.roundToInt().coerceIn(1, 5) - 1]) } ?: Well)) } } }
        MoreRow("Mood History" to { w.go(Place.MOOD) }, "Check-in Trends" to { w.go(Place.CHECKIN) })
    }
    val meds by remember { track.meds() }.collectAsState(emptyList())
    val doses by remember(iso) { track.since(TrackKind.MED, iso) }.collectAsState(emptyList())
    Group {
        CardHead("Medication & Supplements", Blue)
        val active = meds.filter { it.active }
        if (active.isEmpty()) Caption("Keep track of doses, and get reminded at their times.")
        active.forEachIndexed { i, m -> if (i > 0) Rule(); Text(m.name + if (m.dose.isBlank()) "" else ", ${m.dose}", color = Ink, fontSize = 15.sp); DoseRows(m, iso, doses.filter { it.date == iso }) }
        if (active.isEmpty()) QuietButton("Add the First One", Modifier.fillMaxWidth(), icon = Ico.Plus) { w.go(Place.MEDS) } else MoreRow("Schedules & History" to { w.go(Place.MEDS) })
    }
    val fasts by remember { track.fasts() }.collectAsState(emptyList())
    val going = fasts.lastOrNull { it.end == null }
    val minute = rememberMinute()
    // A fast runs right now, whichever day is open
    if (now) Group {
        CardHead("Fasting", Gold)
        if (going == null) {
            Text(fasts.lastOrNull { it.end != null }?.let { "Your last fast was ${hm(it.minutes!!)}, ${dayTitle(timeOf(it.start).toLocalDate()).lowercase()}." } ?: "Not fasting", color = Ink, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { MainButton("Start ${planName(planned(context))}", Modifier.weight(1f)) { keep { startFast(context) } }; QuietButton("Plans & History", Modifier.weight(1f)) { w.go(Place.FASTING) } }
        } else {
            val gone = remember(minute, going) { ((System.currentTimeMillis() - going.start) / 60_000).toInt().coerceAtLeast(0) }
            Big(hm(abs(going.goal - gone)), if (gone < going.goal) "to go" else "past your goal", if (gone < going.goal) Ink else Green)
            Bar((gone / going.goal.toFloat()).coerceAtMost(1f), if (gone < going.goal) Gold else Green)
            Caption("Since ${clockOf(going.start)}, until ${clockOf(going.start + going.goal * 60_000L)}")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { MainButton("End Fast", Modifier.weight(1f)) { keep { endFast(context) } }; QuietButton("Details", Modifier.weight(1f)) { w.go(Place.FASTING) } }
        }
    }
    DrinksStrip(date, w)
}
