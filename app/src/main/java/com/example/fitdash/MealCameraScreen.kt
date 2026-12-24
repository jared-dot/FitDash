package com.example.fitdash

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.io.File

/** Where to stand for each picture of a meal: a short name, and what to do. */
enum class MealAngle(val label: String, val aim: String) {
    ABOVE("Above", "From above, with the whole plate in view"),
    TILTED("45°", "Tilt to about 45°, so the depth of the bowl or plate shows"),
    SIDE("Side", "Optional: low, almost level with the table, to show the height")
}

/**
 * Takes the photo of a meal, with a light for dim kitchens. It's written straight into this app's cache and never reaches the gallery. One photo is the usual
 * way, done with one tap. With `several` there's also a mode that stays open for up to three angles, for food whose depth one picture can't show. `have` is
 * how many pictures the meal has already when this is only about adding to them.
 */
@Composable
fun MealCameraScreen(back: () -> Unit, gallery: () -> Unit, several: Boolean = false, have: Int = 0, taken: (List<File>) -> Unit) {
    val context = LocalContext.current
    val torch = remember { Torch() }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var running by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var multi by rememberSaveable { mutableStateOf(have > 0) }
    var count by rememberSaveable { mutableIntStateOf(0) }
    val next = have + count
    fun files() = (1..count).map { MealPhoto.camera(context, have + it) }
    // Going back undoes the last picture first
    val leave: () -> Unit = { if (count > 0) { MealPhoto.camera(context, have + count).delete(); count-- } else back() }
    BackHandler(onBack = leave)
    fun shoot() {
        val camera = capture ?: return
        busy = true; problem = null
        val file = MealPhoto.camera(context, next + 1)
        camera.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                busy = false
                count++
                if (!multi || have + count >= MOST_PHOTOS) taken(files())
            }
            override fun onError(e: ImageCaptureException) { busy = false; problem = "The photo couldn't be taken. Try again, or choose one from the gallery." }
        })
    }
    Column(Modifier.fillMaxSize().backdrop().systemBarsPadding().padding(horizontal = 14.dp)) {
        TopBar("Meal Photo", leave, subtitle = if (multi) "Photo ${minOf(next + 1, MOST_PHOTOS)} of up to $MOST_PHOTOS" else MealAngle.ABOVE.aim)
        if (several && have == 0) Segments(listOf("1 Photo", "Multi-Angle"), if (multi) 1 else 0, Modifier.padding(bottom = 10.dp), compact = true, enabled = !busy) { i -> multi = i == 1; files().forEach { it.delete() }; count = 0 }
        CameraStage("It's only used for photos you take here. They stay in FitDash until you send one to an AI.", "You can choose a photo from the gallery instead.", torch,
            { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build().also { capture = it } }, { running = it }, Modifier.fillMaxWidth().weight(1f)) {
            if (multi && running) Column(Modifier.align(Alignment.TopCenter).padding(12.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xB31C1C23)).padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MealAngle.entries.forEachIndexed { i, a -> Text(if (i < next) "✓ ${a.label}" else a.label, color = if (i < next) Night.main.green else if (i == next) Color.White else Night.muted, fontSize = 14.sp, fontWeight = if (i == next) FontWeight.SemiBold else FontWeight.Normal) }
                }
                Text(MealAngle.entries[minOf(next, MOST_PHOTOS - 1)].aim, color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
        problem?.let { Text(it, Modifier.padding(top = 10.dp), color = Orange, fontSize = 14.sp) }
        // Everything a thumb needs, in one row at the bottom
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (count == 0) QuietButton("Gallery", onClick = gallery) else if (next >= 2) MainButton("Done ($next)", enabled = !busy) { taken(files()) }
            }
            val ready = running && !busy
            Box(Modifier.size(76.dp).border(3.dp, if (ready) Ink else Track, CircleShape).padding(7.dp).clip(CircleShape).background(if (ready) Ink else Track)
                .clickable(ready, role = Role.Button) { shoot() }.semantics { contentDescription = "Take the picture" })
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { if (running) TorchButton(torch) }
        }
    }
}

/** The other angles of a meal, under its main picture, and a way to add one. `version` changes when a file does. */
@Composable
fun AngleRow(angles: List<File>, version: Int = 0, enabled: Boolean = true, remove: ((File) -> Unit)? = null, add: (() -> Unit)? = null) {
    if (angles.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        angles.forEachIndexed { i, f ->
            val image = remember(f.path, version) { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap() }
            Box(Modifier.weight(1f).height(110.dp).clip(RoundedCornerShape(12.dp)).background(Track)) {
                if (image != null) Image(image, "Angle ${i + 2} of your meal", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (remove != null && enabled) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).clip(CircleShape).background(Color(0xB31C1C23))) { IconBtn(Ico.Close, "Remove angle ${i + 2}", Color.White) { remove(f) } }
            }
        }
        if (angles.size == 1) Spacer(Modifier.weight(1f))
    }
    if (add != null && angles.size < MOST_PHOTOS - 1) {
        QuietButton(if (angles.isEmpty()) "Add an Angle for Depth" else "Add One More Angle", Modifier.fillMaxWidth(), icon = Ico.Plus, enabled = enabled, onClick = add)
        if (angles.isEmpty()) Text("Optional. For bowls, deep plates and piled food, a second photo from about 45° shows what one from above can't.", color = Muted, fontSize = 13.sp)
    }
}
