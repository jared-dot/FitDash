package com.example.fitdash

import android.net.Uri
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

val Bg = Color(0xFF121214)
val CardBg = Color(0xFF1C1C1F)
val Track = Color(0xFF3A3A40)
val Pink = Color(0xFFF2A7C3)
val Teal = Color(0xFF7FE3CF)
val Violet = Color(0xFFB9A2FF)
val Gold = Color(0xFFF2D36B)
val Muted = Color(0xFFB4B4BC)

val AppColors = darkColorScheme(
    primary = Pink, onPrimary = Bg, background = Bg, onBackground = Color.White,
    surface = CardBg, onSurface = Color.White, onSurfaceVariant = Muted
)

enum class Ico { Left, Right, Calendar, Plus, More, Trophy, Star, StarOutline, Comment }

/** Small line icons drawn in code, on a 24 x 24 grid. */
@Composable
fun Icon24(icon: Ico, label: String, tint: Color = Color.White) {
    Canvas(Modifier.size(24.dp).semantics { contentDescription = label }) {
        val u = size.width / 24f
        val line = Stroke(2f * u, cap = StrokeCap.Round)
        fun at(x: Float, y: Float) = Offset(x * u, y * u)
        fun shape(vararg p: Float, close: Boolean = false) = Path().apply {
            moveTo(p[0] * u, p[1] * u)
            for (i in 2 until p.size step 2) lineTo(p[i] * u, p[i + 1] * u)
            if (close) close()
        }
        when (icon) {
            Ico.Left -> drawPath(shape(15f, 5f, 8f, 12f, 15f, 19f), tint, style = line)
            Ico.Right -> drawPath(shape(9f, 5f, 16f, 12f, 9f, 19f), tint, style = line)
            Ico.Plus -> {
                drawPath(shape(12f, 5f, 12f, 19f), tint, style = line)
                drawPath(shape(5f, 12f, 19f, 12f), tint, style = line)
            }
            Ico.More -> for (y in listOf(5f, 12f, 19f)) drawCircle(tint, 2f * u, at(12f, y))
            Ico.Calendar -> {
                drawPath(shape(4f, 6f, 20f, 6f, 20f, 20f, 4f, 20f, close = true), tint, style = line)
                drawPath(shape(4f, 10.5f, 20f, 10.5f), tint, style = line)
                drawPath(shape(8f, 3f, 8f, 6f), tint, style = line)
                drawPath(shape(16f, 3f, 16f, 6f), tint, style = line)
            }
            Ico.Comment -> drawPath(shape(4f, 5f, 20f, 5f, 20f, 16f, 11f, 16f, 7f, 20f, 7f, 16f, 4f, 16f, close = true), tint, style = line)
            Ico.Trophy -> {
                drawPath(shape(7f, 4f, 17f, 4f, 16f, 11f, 12f, 14f, 8f, 11f, close = true), tint)
                drawArc(tint, 90f, 180f, false, at(3.5f, 5f), Size(6f * u, 5f * u), style = Stroke(1.5f * u))
                drawArc(tint, 270f, 180f, false, at(14.5f, 5f), Size(6f * u, 5f * u), style = Stroke(1.5f * u))
                drawPath(shape(12f, 13f, 12f, 18f), tint, style = line)
                drawPath(shape(8f, 19.5f, 16f, 19.5f), tint, style = line)
            }
            Ico.Star, Ico.StarOutline -> {
                val star = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) 9f else 4f
                    val a = -PI / 2 + i * PI / 5
                    val x = (12f + r * cos(a).toFloat()) * u
                    val y = (12.5f + r * sin(a).toFloat()) * u
                    if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
                }
                star.close()
                if (icon == Ico.Star) drawPath(star, tint) else drawPath(star, tint, style = Stroke(1.5f * u))
            }
        }
    }
}

@Composable
fun IconBtn(icon: Ico, label: String, tint: Color = Color.White, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon24(icon, label, tint) }
}

@Composable
fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier.fillMaxWidth().height(10.dp)) {
    Box(modifier.clip(RoundedCornerShape(50)).background(Track)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(color))
    }
}

/** Counts by end time, so it stays right while you move between screens or leave the app. */
object RestTimer {
    var endsAt by mutableLongStateOf(0L)
        private set
    fun start(seconds: Int) { endsAt = SystemClock.elapsedRealtime() + seconds * 1000L }
    fun add(seconds: Int) { endsAt += seconds * 1000L }
    fun stop() { endsAt = 0L }
}

@Composable
fun RestBanner() {
    val end = RestTimer.endsAt
    if (end == 0L) return
    val context = LocalContext.current
    var left by remember(end) { mutableLongStateOf(end - SystemClock.elapsedRealtime()) }
    LaunchedEffect(end) {
        while (left > 0) { delay(200); left = end - SystemClock.elapsedRealtime() }
        // Skip the buzz if the rest ran out a while ago, for example with the app in the background
        if (left > -3000) context.getSystemService(Vibrator::class.java)
            ?.vibrate(VibrationEffect.createOneShot(800, VibrationEffect.DEFAULT_AMPLITUDE))
        RestTimer.stop()
    }
    val seconds = ((left + 999) / 1000).coerceAtLeast(0)
    Row(Modifier.fillMaxWidth().background(Color(0xFF4A2F3C), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("Rest %d:%02d".format(seconds / 60, seconds % 60), Modifier.weight(1f), color = Color.White)
        TextButton(onClick = { RestTimer.add(30) }) { Text("+30 s") }
        TextButton(onClick = { RestTimer.stop() }) { Text("Skip") }
    }
}

/** Returns a function that opens the file picker and imports the chosen FitNotes CSV. */
@Composable
fun rememberCsvImport(dao: SetDao): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val message = try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                }
                "Imported ${importCsv(dao, text)} sets"
            } catch (e: Exception) { "Import failed: ${e.message}" }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    return { picker.launch(arrayOf("*/*")) }
}

@Composable
fun rememberCsvExport(sets: List<SetEntry>): () -> Unit {
    val context = LocalContext.current
    val saver = rememberLauncherForActivityResult(CreateDocument("text/csv")) { uri: Uri? ->
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(exportCsv(sets)) }
            }.isSuccess
            Toast.makeText(context, if (ok) "Exported ${sets.size} sets" else "Export failed", Toast.LENGTH_LONG).show()
        }
    }
    return { saver.launch("FitNotes_Export.csv") }
}
