package com.example.fitdash

import android.content.Context
import android.net.Uri
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text as Recognized
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.atan2

/** Recognizes printed text on this phone. ML Kit's model is part of the app, so it works without a connection, and no AI service is involved. */
fun labelRecognizer(): TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

private fun linesOf(text: Recognized): List<TextLine> = text.textBlocks.flatMap { it.lines }.mapNotNull { l ->
    // The corners go around from the top left, so the first two say how the line is tilted
    val tilt = l.cornerPoints?.takeIf { it.size > 1 }?.let { Math.toDegrees(atan2((it[1].y - it[0].y).toDouble(), (it[1].x - it[0].x).toDouble())).toFloat() } ?: 0f
    l.boundingBox?.let { b -> TextLine(l.text, b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), tilt) } }

/** Gives camera frames to ML Kit one after the other. Each one goes back when it's done, and that's when CameraX sends the next. */
private class LabelAnalyzer(private val reader: TextRecognizer, private val read: (NutritionLabel) -> Unit) : ImageAnalysis.Analyzer {
    @OptIn(ExperimentalGetImage::class)
    override fun analyze(image: ImageProxy) {
        val frame = image.image
        if (frame == null) { image.close(); return }
        try {
            reader.process(InputImage.fromMediaImage(frame, image.imageInfo.rotationDegrees)).addOnSuccessListener { read(readLabel(labelRows(linesOf(it)))) }.addOnCompleteListener { image.close() }
        } catch (e: Exception) { image.close() }
    }
}

/** Reads a photo from the gallery. An unreadable file gives an empty label. */
private suspend fun labelIn(context: Context, reader: TextRecognizer, uri: Uri): NutritionLabel {
    val image = withContext(Dispatchers.IO) { runCatching { InputImage.fromFilePath(context, uri) }.getOrNull() } ?: return NutritionLabel()
    val text = suspendCancellableCoroutine<Recognized?> { cont ->
        reader.process(image).addOnSuccessListener { if (cont.isActive) cont.resume(it) }.addOnFailureListener { if (cont.isActive) cont.resume(null) }
    }
    return if (text == null) NutritionLabel() else withContext(Dispatchers.Default) { readLabel(labelRows(linesOf(text))) }
}

/**
 * Point the camera at a Nutrition Facts label, and it's read while you hold it. Each value lights up once it's found. When all of them were seen twice it goes on by
 * itself, and until then a button takes what there is. `done` gets the label for you to check, because even a sharp picture can be misread.
 */
@Composable
fun LabelScannerScreen(back: () -> Unit, byHand: () -> Unit, done: (NutritionLabel) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    BackHandler(onBack = back)
    val torch = remember { Torch() }
    val reader = remember { labelRecognizer() }
    val worker = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { reader.close(); worker.shutdown() } }
    val votes = remember { LabelReader() }
    var label by remember { mutableStateOf(NutritionLabel()) }
    var running by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun finish(l: NutritionLabel) {
        if (finished) return
        finished = true
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        done(l)
    }
    val seen by rememberUpdatedState<(NutritionLabel) -> Unit> { l ->
        if (!finished) { votes.add(l); label = votes.label; if (votes.settled) finish(votes.label) }
    }
    val gallery = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { labelIn(context, reader, uri).let { if (it.anything) finish(it) else problem = "No Nutrition Facts were found in that photo. The table has to be sharp and upright." } }
    }

    Column(Modifier.fillMaxSize().backdrop().systemBarsPadding().padding(horizontal = 14.dp)) {
        TopBar("Scan Nutrition Label", back, subtitle = "Nutrition Facts, in English or French")
        CameraStage("It's only used to read the label, on this phone. No picture is saved or sent.", "You can choose a photo of the label instead.", torch, {
            // Small print needs more pixels than a barcode. Only the newest frame is kept, so it never falls behind.
            ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()).build()
                .also { it.setAnalyzer(worker, LabelAnalyzer(reader) { l -> seen(l) }) }
        }, { running = it }, Modifier.fillMaxWidth().weight(1f)) {
            if (running) {
                Box(Modifier.fillMaxWidth(0.82f).fillMaxHeight(0.86f).border(2.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(16.dp)))
                TorchButton(torch, Modifier.align(Alignment.BottomEnd).padding(14.dp))
            }
        }
        Column(Modifier.padding(top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Part("Serving", label.amount?.let { "${fmt(it)} ${if (label.ml) "ml" else "g"}" } ?: label.serving.ifEmpty { null })
                Part("Calories", label.kcal?.let { fmt(it) })
                Part("Fat", label.fat?.let { "${fmt(it)} g" })
                Part("Carbs", label.carbs?.let { "${fmt(it)} g" })
                Part("Protein", label.protein?.let { "${fmt(it)} g" })
            }
            Text(problem ?: if (label.more.isNotEmpty()) "Also read: " + label.more.keys.joinToString { it.label.lowercase() } else if (label.anything) "Hold still. What can't be read you can fill in next." else "Fill the frame with the table, flat and well lit", color = if (problem != null) Orange else Muted, fontSize = 13.sp)
            MainButton("Use These Values", Modifier.fillMaxWidth(), enabled = label.anything) { finish(label) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("Choose a Photo", Modifier.weight(1f)) { problem = null; gallery.go(context, PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                QuietButton("Type It In", Modifier.weight(1f), onClick = byHand)
            }
        }
    }
}

/** One thing to find on the label, and what it says once it's found. */
@Composable
private fun RowScope.Part(name: String, value: String?) = Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(value ?: "–", color = if (value == null) Muted else Green, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    Text(name, color = Muted, fontSize = 11.sp, maxLines = 1)
}
