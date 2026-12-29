package com.example.fitdash

import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import kotlinx.coroutines.launch

private val kinds = mapOf(Barcode.FORMAT_EAN_8 to CodeKind.EAN_8, Barcode.FORMAT_EAN_13 to CodeKind.EAN_13, Barcode.FORMAT_UPC_A to CodeKind.UPC_A, Barcode.FORMAT_UPC_E to CodeKind.UPC_E)

/** Reads the four kinds of barcode on food, on this phone. */
fun foodBarcodeReader(): BarcodeScanner =
    BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_EAN_8, Barcode.FORMAT_EAN_13, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E).build())

/** The numbers worth looking up. Misreads are dropped by their check digit. */
fun productCodes(found: List<Barcode>): List<String> = found.mapNotNull { b -> kinds[b.format]?.let { kind -> b.rawValue?.let { productCode(it, kind) } } }

/** Gives every camera frame to ML Kit. The frame goes back when ML Kit is done with it, and right away if there was nothing to read. */
private class BarcodeAnalyzer(lock: ScanLock, reader: BarcodeScanner, found: (String) -> Unit) : ImageAnalysis.Analyzer {
    @OptIn(ExperimentalGetImage::class)
    private val gate = FrameGate<ImageProxy>(lock, { frame, codes, done ->
        val image = frame.image
        if (image == null) done()
        // The complete listener runs after success, failure and cancelling alike
        else reader.process(InputImage.fromMediaImage(image, frame.imageInfo.rotationDegrees)).addOnSuccessListener { codes(productCodes(it)) }.addOnCompleteListener { done() }
    }, { it.close() }, found)
    override fun analyze(image: ImageProxy) = gate.frame(image)
}

private sealed interface ScanState {
    data object Looking : ScanState
    data class Asking(val code: String) : ScanState
    /** Nobody has its nutrition. `food` has the number, and the name and brand if anyone knew those. */
    data class Missing(val code: String, val food: FoodItem, val doubt: String?) : ScanState
    data class Failed(val codes: List<String>, val why: String) : ScanState
}

/**
 * Scans a product and looks it up, first among your own foods and then in the databases. The number can always be typed instead, so a dark kitchen,
 * a torn label or a phone without a camera is never the end of it. When no database has the numbers, `label` reads them off the package and `create`
 * is for typing them. Both get a food that already has the barcode and whatever name is known.
 */
@Composable
fun BarcodeScannerScreen(foods: List<FoodItem>, back: () -> Unit, label: (FoodItem) -> Unit, create: (FoodItem) -> Unit, found: (FoodItem) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    BackHandler(onBack = back)
    val lock = remember { ScanLock() }
    val torch = remember { Torch() }
    var state by remember { mutableStateOf<ScanState>(ScanState.Looking) }
    var typed by rememberSaveable { mutableStateOf("") }
    var typo by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    val mine by rememberUpdatedState(foods)

    fun look(codes: List<String>) {
        if (state is ScanState.Asking) return
        state = ScanState.Asking(codes.first())
        scope.launch {
            state = try {
                var named: Product? = null
                val doubts = LinkedHashMap<FoodSource, SourceState>()
                for (code in codes) {
                    val r = FoodSources.search(context).barcode(code, mine)
                    r.product?.food?.let { f -> haptics.performHapticFeedback(HapticFeedbackType.LongPress); found(f); return@launch }
                    named = named ?: r.product
                    doubts += r.troubles
                }
                ScanState.Missing(codes.first(), blankFood(named?.name.orEmpty()).copy(brand = named?.brand.orEmpty(), barcode = codes.first()), searchTrouble(doubts, FoodSources.usda(context).hasKey))
            } catch (e: SourceProblem) { ScanState.Failed(codes, lookupTrouble(e.state)) }
        }
    }
    val scanned by rememberUpdatedState<(String) -> Unit> { look(listOf(it)) }
    fun again() { state = ScanState.Looking; lock.release() }

    val worker = remember { Executors.newSingleThreadExecutor() }
    val reader = remember { foodBarcodeReader() }
    DisposableEffect(Unit) { onDispose { reader.close(); worker.shutdown() } }

    Column(Modifier.fillMaxSize().backdrop().systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar("Scan Barcode", back, subtitle = "EAN and UPC codes on food")
        CameraStage("It's only used to read the barcode. No picture is saved or sent. You can also type the number below.", "You can type the number instead.", torch, {
            // 1280 x 720 gives the thin bars of an EAN-13 enough pixels at arm's length. Only the newest frame is kept, so it never falls behind.
            ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()).build()
                .also { it.setAnalyzer(worker, BarcodeAnalyzer(lock, reader) { code -> scanned(code) }) }
        }, { running = it }, Modifier.fillMaxWidth().weight(1f)) {
            when (val s = state) {
                ScanState.Looking -> if (running) {
                    Box(Modifier.fillMaxWidth(0.78f).aspectRatio(1.7f).border(2.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(16.dp)))
                    TorchButton(torch, Modifier.align(Alignment.BottomEnd).padding(14.dp))
                }
                is ScanState.Asking -> Over { Text("Looking up ${s.code}…", color = Ink, fontSize = 16.sp) }
                is ScanState.Missing -> Over {
                    val name = listOf(s.food.brand, s.food.name).filter { it.isNotBlank() }.joinToString(", ")
                    Text(if (name.isEmpty()) "No product found" else "Only the name was found", color = Gold, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    if (name.isNotEmpty()) Text(name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                    Text("No database has nutrition facts for ${s.code}. Take them from the label once, and it scans from then on.", color = Ink, fontSize = 14.sp, textAlign = TextAlign.Center)
                    s.doubt?.let { Text(it, color = Orange, fontSize = 13.sp, textAlign = TextAlign.Center) }
                    MainButton("Scan Nutrition Label", Modifier.fillMaxWidth()) { label(s.food) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuietButton("Type It In", Modifier.weight(1f)) { create(s.food) }
                        QuietButton("Scan Again", Modifier.weight(1f)) { again() }
                    }
                }
                is ScanState.Failed -> Over {
                    Text(s.why, color = Orange, fontSize = 15.sp, textAlign = TextAlign.Center)
                    MainButton("Try Again", Modifier.fillMaxWidth()) { look(s.codes) }
                    QuietButton("Scan Another", Modifier.fillMaxWidth()) { again() }
                }
            }
        }
        Column(Modifier.padding(top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (running) "Hold the barcode inside the frame, or type its number" else "Type the number under the bars", color = Muted, fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Entry(typed, { typed = it; typo = false }, "Manual Barcode", Modifier.weight(1f), KeyboardType.Number)
                MainButton("Look Up", enabled = typed.count { it.isDigit() } >= 6 && state !is ScanState.Asking) { typedCodes(typed).let { if (it.isEmpty()) typo = true else look(it) } }
            }
            if (typo) Text("Those digits don't add up to a barcode. Check them against the label, including the small ones at each end.", color = Orange, fontSize = 13.sp)
        }
    }
}

/** A panel over the picture. */
@Composable
private fun Over(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.padding(20.dp).widthIn(max = 380.dp).clip(CardShape).background(Raised).verticalScroll(rememberScrollState()).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

/** A small camera that only reads a barcode's number. `found` says whether it was the right one, and if not, it goes on looking. */
@Composable
fun ScanCode(why: String, found: (String) -> Boolean, modifier: Modifier = Modifier) {
    val lock = remember { ScanLock() }
    val torch = remember { Torch() }
    var running by remember { mutableStateOf(false) }
    var other by remember { mutableStateOf(false) }
    val answer by rememberUpdatedState(found)
    val worker = remember { Executors.newSingleThreadExecutor() }
    val reader = remember { foodBarcodeReader() }
    DisposableEffect(Unit) { onDispose { reader.close(); worker.shutdown() } }
    CameraStage(why, "Without the camera, pick another task.", torch, {
        ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()).build()
            .also { it.setAnalyzer(worker, BarcodeAnalyzer(lock, reader) { code -> if (!answer(code)) { other = true; lock.release() } }) }
    }, { running = it }, modifier) {
        if (running) {
            Box(Modifier.fillMaxWidth(0.78f).aspectRatio(1.7f).border(2.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(16.dp)))
            if (other) Text("That's another barcode", Modifier.align(Alignment.TopCenter).padding(12.dp).clip(SmallShape).background(Color(0xB31C1C23)).padding(horizontal = 12.dp, vertical = 7.dp), color = Color.White, fontSize = 14.sp)
            TorchButton(torch, Modifier.align(Alignment.BottomEnd).padding(14.dp))
        }
    }
}
