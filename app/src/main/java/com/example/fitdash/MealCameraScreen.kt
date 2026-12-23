package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.io.File

/** Takes the photo of a meal, with a light for dim kitchens. It's written straight into this app's cache and never reaches the gallery. */
@Composable
fun MealCameraScreen(back: () -> Unit, gallery: () -> Unit, taken: (File) -> Unit) {
    val context = LocalContext.current
    BackHandler(onBack = back)
    val torch = remember { Torch() }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var running by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun shoot() {
        val camera = capture ?: return
        busy = true; problem = null
        val file = MealPhoto.camera(context)
        camera.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) { busy = false; taken(file) }
            override fun onError(e: ImageCaptureException) { busy = false; problem = "The photo couldn't be taken. Try again, or choose one from the gallery." }
        })
    }
    Column(Modifier.fillMaxSize().glassBackdrop().systemBarsPadding().padding(horizontal = 14.dp)) {
        TopBar("Meal Photo", back, subtitle = "From above, with the whole plate in view")
        CameraStage("It's only used for photos you take here. They stay in FitDash until you send one to an AI.", "You can choose a photo from the gallery instead.", torch,
            { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build().also { capture = it } }, { running = it }, Modifier.fillMaxWidth().weight(1f)) {}
        problem?.let { Text(it, Modifier.padding(top = 10.dp), color = Orange, fontSize = 14.sp) }
        // Everything a thumb needs, in one row at the bottom
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { QuietButton("Gallery", onClick = gallery) }
            val ready = running && !busy
            Box(Modifier.size(76.dp).border(3.dp, if (ready) Color.White else Track, CircleShape).padding(7.dp).clip(CircleShape).background(if (ready) Color.White else Track)
                .clickable(ready, role = Role.Button) { shoot() }.semantics { contentDescription = "Take the picture" })
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { if (running) TorchButton(torch) }
        }
    }
}
