package com.example.fitdash

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation

/* What the barcode scanner and the meal camera share: permission, the live picture, its light, and what to say when any of that doesn't work. */

// ---- The light ----

/** A camera's flash, apart from CameraX so it can be tested. */
interface Flash { val exists: Boolean; fun turn(on: Boolean) }

enum class TorchLook(val label: String) { WAITING("Light"), NONE("No flash"), OFF("Light"), ON("Light on") }

/** The light of whichever camera is running. What's shown is only what the camera reports, never what was asked for, so the button can't be out of step. */
class Torch {
    var look by mutableStateOf(TorchLook.WAITING)
        private set
    private var flash: Flash? = null
    private var asked = false

    fun attach(f: Flash) { flash = f; asked = false; look = if (f.exists) TorchLook.OFF else TorchLook.NONE }
    fun reported(on: Boolean) { if (flash?.exists == true) look = if (on) TorchLook.ON else TorchLook.OFF }
    fun toggle() { flash?.takeIf { it.exists }?.let { asked = look != TorchLook.ON; it.turn(asked) } }
    /** For leaving the app. Also covers a light that was asked for a moment ago and hasn't been reported yet. */
    fun off() { if (asked || look == TorchLook.ON) flash?.takeIf { it.exists }?.turn(false); asked = false }
    /** For leaving the screen: off whatever is shown, and then the camera is forgotten. */
    fun detach() { flash?.takeIf { it.exists }?.turn(false); flash = null; asked = false; look = TorchLook.WAITING }
}

/** Dark in every template, like the picture it lies on. Large and low on the screen, where a thumb reaches it. Without a flash it says so instead of doing nothing. */
@Composable
fun TorchButton(torch: Torch, modifier: Modifier = Modifier) {
    val look = torch.look
    val on = look == TorchLook.ON
    val works = on || look == TorchLook.OFF
    Row(modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(26.dp)).background(if (on) Night.main.gold else Color(0xB31C1C23)).border(1.dp, if (on) Night.main.gold else Color(0x4DFFFFFF), RoundedCornerShape(26.dp))
        .clickable(works, role = Role.Switch, onClick = torch::toggle).semantics { contentDescription = if (on) "Turn light off" else if (works) "Turn light on" else if (look == TorchLook.NONE) "This camera has no flash" else "Starting" }
        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val tint = if (on) Night.bg else if (works) Color.White else Night.muted
        Icon24(Ico.Torch, null, tint, 22.dp)
        Text(look.label, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

// ---- Permission ----

private fun activityOf(c: Context): Activity? { var x: Context? = c; while (x is ContextWrapper) { if (x is Activity) return x; x = x.baseContext }; return null }

private fun access(c: Context) = cameraAccess(ContextCompat.checkSelfPermission(c, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
    prefs(c).getBoolean("camera_asked", false), activityOf(c)?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA) } == true)

/** Camera permission as it stands, looked at again on coming back from Android's settings, and a function that asks for it. */
@Composable
fun rememberCameraAccess(): Pair<CameraAccess, () -> Unit> {
    val context = LocalContext.current
    var now by remember { mutableStateOf(access(context)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) now = access(context) }
        owner.lifecycle.addObserver(watcher)
        onDispose { owner.lifecycle.removeObserver(watcher) }
    }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { prefs(context).edit().putBoolean("camera_asked", true).apply(); now = access(context) }
    return now to { ask.launch(Manifest.permission.CAMERA) }
}

fun openAppSettings(c: Context) = c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

// ---- The picture ----

/**
 * The live picture, or the reason there is none and a button that helps. `use` is what the picture is for, such as reading barcodes, and is made
 * once per try. `ready` says whether the camera is running. `over` is drawn on top of it.
 */
@Composable
fun CameraStage(why: String, instead: String, torch: Torch, use: () -> UseCase, ready: (Boolean) -> Unit, modifier: Modifier = Modifier, over: @Composable BoxScope.() -> Unit) {
    val context = LocalContext.current
    val (camera, ask) = rememberCameraAccess()
    var broken by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    // Asked once on opening. After that it's up to the button.
    LaunchedEffect(Unit) { if (camera == CameraAccess.ASK) ask() }
    val trouble = broken
    val works = camera == CameraAccess.GRANTED && trouble == null
    LaunchedEffect(works) { ready(works) }
    Box(modifier.clip(RoundedCornerShape(20.dp)).background(Color.Black).border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) {
        when {
            camera == CameraAccess.ASK || camera == CameraAccess.DENIED -> Message("FitDash needs the camera", why, "Allow Camera", ask)
            camera == CameraAccess.BLOCKED -> Message("The camera is turned off for FitDash", "Allow it in Android's settings under Permissions, then come back here.", "Open App Settings") { openAppSettings(context) }
            trouble != null -> Message("The camera isn't available", "$trouble $instead", "Try Again") { broken = null; attempt++ }
            else -> key(attempt) { CameraPicture(torch, use) { broken = it } }
        }
        over()
    }
}

@Composable
private fun Message(title: String, text: String, action: String, act: () -> Unit) = Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Icon24(Ico.Camera, null, Night.muted, 34.dp)
    Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    Text(text, color = Night.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
    MainButton(action, onClick = act)
}

@Composable
private fun CameraPicture(torch: Torch, use: () -> UseCase, failed: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    // A view that clips to the rounded corners like everything else
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    LaunchedEffect(owner) {
        val preview = Preview.Builder().build()
        val purpose = use()
        var provider: ProcessCameraProvider? = null
        var camera: Camera? = null
        val light = Observer<Int> { torch.reported(it == TorchState.ON) }
        val health = Observer<CameraState> { s -> s.error?.let { e -> if (e.type == CameraState.ErrorType.CRITICAL) failed(cameraTrouble(e.code)) } }
        val pause = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) torch.off() }
        try {
            val p = ProcessCameraProvider.awaitInstance(context).also { provider = it }
            val side = listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA).firstOrNull { p.hasCamera(it) }
            if (side == null) { failed("This phone has no camera FitDash can use."); return@LaunchedEffect }
            preview.surfaceProvider = view.surfaceProvider
            val c = p.bindToLifecycle(owner, side, preview, purpose).also { camera = it }
            torch.attach(object : Flash {
                override val exists = c.cameraInfo.hasFlashUnit()
                override fun turn(on: Boolean) { c.cameraControl.enableTorch(on) }
            })
            c.cameraInfo.torchState.observe(owner, light)
            c.cameraInfo.cameraState.observe(owner, health)
            owner.lifecycle.addObserver(pause)
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed("Android couldn't start it, perhaps because another app is using it.")
        } finally {
            owner.lifecycle.removeObserver(pause)
            torch.detach()
            camera?.cameraInfo?.torchState?.removeObserver(light)
            camera?.cameraInfo?.cameraState?.removeObserver(health)
            provider?.unbind(preview, purpose)
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

private fun cameraTrouble(code: Int): String = when (code) {
    CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> "Another app is using the camera. Close it, then try again."
    CameraState.ERROR_CAMERA_DISABLED -> "The camera is switched off for all apps, by a setting or by whoever manages this phone."
    CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> "Do Not Disturb is blocking the camera on this Android version."
    else -> "The camera stopped working."
}
