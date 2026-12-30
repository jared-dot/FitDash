package com.example.fitdash

import android.content.Context
import android.content.ContextWrapper
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Every Material surface role is set, so no dialog, menu or field falls back to the default purple-gray. */
private fun material(p: Palette): ColorScheme = (if (p.dark) darkColorScheme() else lightColorScheme()).copy(
    primary = p.accent, onPrimary = textOn(p.accent), primaryContainer = p.accentDeep, onPrimaryContainer = p.ink, inversePrimary = p.accent,
    secondary = p.main.teal, onSecondary = textOn(p.main.teal), secondaryContainer = if (p.you) p.pick else p.raised, onSecondaryContainer = p.ink,
    tertiary = p.main.violet, onTertiary = textOn(p.main.violet), tertiaryContainer = p.raised, onTertiaryContainer = p.ink,
    background = p.bg, onBackground = p.ink, surface = p.bg, onSurface = p.ink,
    surfaceVariant = p.raised, onSurfaceVariant = p.muted, surfaceTint = Color.Transparent,
    inverseSurface = p.ink, inverseOnSurface = p.bg, error = p.main.red, onError = textOn(p.main.red),
    outline = p.faint, outlineVariant = p.track, scrim = Color.Black,
    surfaceBright = p.raised, surfaceDim = p.bg, surfaceContainerLowest = p.bg, surfaceContainerLow = p.card,
    surfaceContainer = p.raised, surfaceContainerHigh = p.raised, surfaceContainerHighest = p.track
)

val CardShape get() = RoundedCornerShape(cardRadius)
val SmallShape get() = RoundedCornerShape(smallRadius)

private val inter = FontFamily(Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_medium, FontWeight.Medium), Font(R.font.inter_semibold, FontWeight.SemiBold), Font(R.font.inter_bold, FontWeight.Bold))
@OptIn(ExperimentalTextApi::class)
private fun lora(weight: FontWeight) = Font(R.font.lora, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
private val serif = FontFamily(lora(FontWeight.Medium), lora(FontWeight.SemiBold), lora(FontWeight.Bold))

/** For titles. Null is the phone's own font. */
val TitleFont: FontFamily? get() = when (Look.now.template) { AppTemplate.GTA6 -> null; AppTemplate.LIQUID_GLASS, AppTemplate.SWISS -> inter; AppTemplate.WARM_PAPER -> serif; AppTemplate.MATERIAL_YOU -> null }
/** How heavy a title or a big number is. */
val Heavy: FontWeight get() = if (Look.now.signature) FontWeight.SemiBold else if (Look.now.you) FontWeight.Medium else FontWeight.Bold

/** What text looks like unless it says otherwise. Digits are all as wide as each other outside the signature look, so columns of numbers line up. */
private fun typography(p: Palette): Typography = Typography().let { t ->
    if (p.signature || p.you) t else t.copy(bodyLarge = t.bodyLarge.copy(fontFamily = if (p.template == AppTemplate.WARM_PAPER) null else inter,
        // Android's own font has them already, and in the serif the setting would stretch the spaces too
        fontFeatureSettings = if (p.template == AppTemplate.WARM_PAPER) null else "tnum",
        letterSpacing = if (p.template == AppTemplate.SWISS) (-0.1).sp else 0.sp))
}

/** The activity a screen is in, also from inside a dialog. */
fun Context.activity(): ComponentActivity? { var c: Context? = this; while (c is ContextWrapper) { if (c is ComponentActivity) return c; c = c.baseContext }; return null }

/** The app's theme, which follows what's chosen in Settings as it changes. Pressing something lays a soft veil over it, inside its own rounded shape, instead of Material's growing circle. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val store = remember { lookStore(context) }
    // Read once before anything is drawn. It's one tiny file, and otherwise a light screen would open with a dark flash.
    val first = remember { runCatching { runBlocking { store.appearance.first() } }.getOrDefault(Appearance()) }
    val chosen by store.appearance.collectAsState(first)
    val system = isSystemInDarkTheme()
    // Set right here, ahead of the content below that reads it
    val p = remember(chosen, system) {
        if (chosen.template == AppTemplate.MATERIAL_YOU) Wallpaper.read(context)
        palette(if (Crashes.safe && chosen.template == AppTemplate.LIQUID_GLASS) chosen.copy(template = AppTemplate.GTA6) else chosen, system).also { Look.show(it) } }
    val activity = remember { context.activity() }
    LaunchedEffect(p.dark, p.bg) {
        val bar = if (p.dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        activity?.enableEdgeToEdge(bar, bar)
        activity?.window?.setBackgroundDrawable(ColorDrawable(p.bg.toArgb()))
        // The next start opens on the right color too
        if (Build.VERSION.SDK_INT >= 31) Crashes.guard(context, "The opening screen") { activity?.splashScreen?.setSplashScreenTheme(if (p.dark) R.style.FitDash else R.style.FitDash_Light) }
    }
    MaterialTheme(colorScheme = remember(p) { material(p) }, typography = remember(p.template) { typography(p) }) {
        // Measured here because some phones report no bars inside a dialog's own window
        val density = LocalDensity.current
        val bars = WindowInsets(top = WindowInsets.systemBars.getTop(density), bottom = WindowInsets.systemBars.getBottom(density))
        // Lines as far apart as the text is tall. Only here and not in the typography, where a field's label would mix it with a fixed height, and that's a crash.
        val text = LocalTextStyle.current.let { if (p.signature) it else it.copy(lineHeight = 1.42.em) }
        CompositionLocalProvider(LocalTextStyle provides text, LocalIndication provides if (p.you) ripple() else PressVeil(p.ink, if (p.dark) 0.13f else 0.09f), LocalScreenBars provides bars) {
            GlassApp(content)
        }
    }
}

/** A dark veil, for tappable things that are white or pink themselves. */
@Composable
fun OnLight(content: @Composable () -> Unit) = CompositionLocalProvider(LocalIndication provides if (Look.now.you) ripple() else PressVeil(Color.Black, 0.2f), content = content)

/** The status and navigation bars as the main screen sees them. */
private val LocalScreenBars = staticCompositionLocalOf { WindowInsets(0) }

/** Fades in fast, stays long enough to be seen on a quick tap, then fades out. The clip on the element gives it its shape. */
private data class PressVeil(val color: Color, val strength: Float) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = VeilNode(interactionSource, color, strength)
}

private class VeilNode(private val source: InteractionSource, private val color: Color, private val strength: Float) : Modifier.Node(), DrawModifierNode {
    private val alpha = Animatable(0f)
    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collectLatest { i ->
                when (i) {
                    is PressInteraction.Press -> alpha.animateTo(strength, tween(60))
                    is PressInteraction.Release -> { alpha.animateTo(strength, tween(60)); delay(70); alpha.animateTo(0f, tween(260)) }
                    is PressInteraction.Cancel, is FocusInteraction.Unfocus, is HoverInteraction.Exit -> alpha.animateTo(0f, tween(160))
                    is FocusInteraction.Focus, is HoverInteraction.Enter -> alpha.animateTo(strength * 0.6f, tween(120))
                }
            }
        }
    }
    override fun ContentDrawScope.draw() {
        drawContent()
        if (alpha.value > 0f) drawRect(color, alpha = alpha.value)
    }
}

enum class Ico {
    Back, Bell, Left, Right, Down, Up, Calendar, Plus, More, Trophy, Star, StarOutline, Comment, Clock, Info, Pencil, Check, Close, Drag,
    Hourglass, Launch, Trash, Link, Refresh, Copy, Alert, Camera, Barcode, Torch, Person, Trend, Swap, Lock, Home, Fork, Dumbbell, Spark, Reorder, SelectAll, Pause, Play, Label, Search, Drop, Heart, Eye, Bolt, Smile, Dose, Return, Skip
}

/** Small line icons drawn in code, on a 24 x 24 grid. */
@Composable
fun Icon24(icon: Ico, label: String?, tint: Color = Ink, size: Dp = 24.dp, pen: Float = 1.9f) {
    Canvas(Modifier.size(size).semantics { if (label != null) contentDescription = label }) {
        val u = this.size.width / 24f
        val line = Stroke(pen * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun at(x: Float, y: Float) = Offset(x * u, y * u)
        fun shape(vararg p: Float, close: Boolean = false) = Path().apply {
            moveTo(p[0] * u, p[1] * u)
            for (i in 2 until p.size step 2) lineTo(p[i] * u, p[i + 1] * u)
            if (close) close()
        }
        fun stroke(vararg p: Float, close: Boolean = false) = drawPath(shape(*p, close = close), tint, style = line)
        when (icon) {
            Ico.Bell -> { drawPath(Path().apply { moveTo(5f * u, 17f * u); cubicTo(6.8f * u, 15f * u, 6.6f * u, 13f * u, 6.6f * u, 10.4f * u); cubicTo(6.6f * u, 7f * u, 8.8f * u, 4.6f * u, 12f * u, 4.6f * u); cubicTo(15.2f * u, 4.6f * u, 17.4f * u, 7f * u, 17.4f * u, 10.4f * u)
                cubicTo(17.4f * u, 13f * u, 17.2f * u, 15f * u, 19f * u, 17f * u); close() }, tint, style = line); drawArc(tint, 20f, 140f, false, at(9.6f, 16.4f), Size(4.8f * u, 4.4f * u), style = line); stroke(12f, 4.6f, 12f, 3.2f) }
            Ico.Back -> { stroke(20f, 12f, 4.5f, 12f); stroke(11f, 5.5f, 4.5f, 12f, 11f, 18.5f) }
            Ico.Left -> stroke(15f, 5f, 8f, 12f, 15f, 19f)
            Ico.Swap -> { stroke(4f, 8f, 20f, 8f); stroke(16.5f, 4.5f, 20f, 8f, 16.5f, 11.5f); stroke(20f, 16f, 4f, 16f); stroke(7.5f, 12.5f, 4f, 16f, 7.5f, 19.5f) }
            Ico.Lock -> { stroke(5.5f, 11f, 18.5f, 11f, 18.5f, 20.5f, 5.5f, 20.5f, close = true); drawArc(tint, 180f, 180f, false, at(8f, 4f), Size(8f * u, 8f * u), style = line); stroke(8f, 8f, 8f, 11f); stroke(16f, 8f, 16f, 11f) }
            Ico.Home -> { stroke(3.5f, 11.5f, 12f, 4f, 20.5f, 11.5f); stroke(6f, 10f, 6f, 20f, 18f, 20f, 18f, 10f); stroke(12f, 20f, 12f, 15f) }
            Ico.Fork -> { stroke(8f, 11f, 8f, 21f); stroke(4.5f, 3.5f, 4.5f, 8f, 8f, 11f, 11.5f, 8f, 11.5f, 3.5f); stroke(8f, 3.5f, 8f, 8f); stroke(17f, 21f, 17f, 3.5f, 20f, 7.5f, 20f, 13f, 17f, 13f) }
            Ico.Dumbbell -> { stroke(8f, 12f, 16f, 12f); stroke(7.5f, 6.5f, 7.5f, 17.5f); stroke(16.5f, 6.5f, 16.5f, 17.5f); stroke(4f, 9f, 4f, 15f); stroke(20f, 9f, 20f, 15f) }
            Ico.Spark -> {
                fun star(x: Float, y: Float, r: Float) = Path().apply {
                    moveTo(x * u, (y - r) * u); quadraticTo(x * u, y * u, (x + r) * u, y * u); quadraticTo(x * u, y * u, x * u, (y + r) * u); quadraticTo(x * u, y * u, (x - r) * u, y * u); quadraticTo(x * u, y * u, x * u, (y - r) * u); close()
                }
                drawPath(star(10f, 13f, 8f), tint, style = line); drawPath(star(18.5f, 5.5f, 3.6f), tint)
            }
            Ico.Right -> stroke(9f, 5f, 16f, 12f, 9f, 19f)
            Ico.Down -> stroke(6f, 9f, 12f, 15f, 18f, 9f)
            Ico.Up -> stroke(6f, 15f, 12f, 9f, 18f, 15f)
            Ico.Check -> stroke(5f, 12.5f, 10f, 17.5f, 19.5f, 7f)
            Ico.Close -> { stroke(6f, 6f, 18f, 18f); stroke(18f, 6f, 6f, 18f) }
            Ico.Plus -> { stroke(12f, 5f, 12f, 19f); stroke(5f, 12f, 19f, 12f) }
            Ico.More -> for (y in listOf(5.5f, 12f, 18.5f)) drawCircle(tint, 1.8f * u, at(12f, y))
            Ico.Search -> { drawCircle(tint, 6f * u, at(10.5f, 10.5f), style = line); stroke(15f, 15f, 20f, 20f) }
            Ico.Drop -> drawPath(Path().apply { moveTo(12f * u, 3.5f * u); cubicTo(12f * u, 3.5f * u, 5.5f * u, 10.5f * u, 5.5f * u, 14.5f * u); cubicTo(5.5f * u, 18.5f * u, 8.5f * u, 20.5f * u, 12f * u, 20.5f * u); cubicTo(15.5f * u, 20.5f * u, 18.5f * u, 18.5f * u, 18.5f * u, 14.5f * u); cubicTo(18.5f * u, 10.5f * u, 12f * u, 3.5f * u, 12f * u, 3.5f * u); close() }, tint, style = line)
            Ico.Heart -> drawPath(Path().apply { moveTo(12f * u, 20f * u); cubicTo(3.6f * u, 14.6f * u, 3.4f * u, 9.6f * u, 4.6f * u, 7.4f * u); cubicTo(6.3f * u, 4.3f * u, 10.6f * u, 4.5f * u, 12f * u, 8f * u)
                cubicTo(13.4f * u, 4.5f * u, 17.7f * u, 4.3f * u, 19.4f * u, 7.4f * u); cubicTo(20.6f * u, 9.6f * u, 20.4f * u, 14.6f * u, 12f * u, 20f * u); close() }, tint, style = line)
            Ico.Eye -> { drawPath(Path().apply { moveTo(3f * u, 12f * u); cubicTo(7f * u, 5.6f * u, 17f * u, 5.6f * u, 21f * u, 12f * u); cubicTo(17f * u, 18.4f * u, 7f * u, 18.4f * u, 3f * u, 12f * u); close() }, tint, style = line); drawCircle(tint, 2.6f * u, at(12f, 12f), style = line) }
            Ico.Bolt -> stroke(13f, 3.5f, 6f, 13.5f, 11.5f, 13.5f, 10.5f, 20.5f, 18f, 10f, 12.5f, 10f, close = true)
            Ico.Smile -> { drawCircle(tint, 8.5f * u, at(12f, 12f), style = line); drawCircle(tint, 1.1f * u, at(9f, 10f)); drawCircle(tint, 1.1f * u, at(15f, 10f)); drawPath(Path().apply { moveTo(8f * u, 14.2f * u); quadraticTo(12f * u, 17.8f * u, 16f * u, 14.2f * u) }, tint, style = line) }
            Ico.Dose -> { rotate(-45f, at(12f, 12f)) { drawRoundRect(tint, at(3.5f, 7.8f), Size(17f * u, 8.4f * u), CornerRadius(4.2f * u), style = line) }; stroke(9.2f, 9.2f, 14.8f, 14.8f) }
            Ico.Return -> { stroke(8.5f, 4.5f, 4f, 9f, 8.5f, 13.5f); drawPath(Path().apply { moveTo(4f * u, 9f * u); lineTo(14f * u, 9f * u); cubicTo(18f * u, 9f * u, 20f * u, 11.5f * u, 20f * u, 14.2f * u); cubicTo(20f * u, 17f * u, 18f * u, 19.5f * u, 14f * u, 19.5f * u); lineTo(9f * u, 19.5f * u) }, tint, style = line) }
            Ico.Skip -> { stroke(6.5f, 5.5f, 15.5f, 12f, 6.5f, 18.5f, close = true); stroke(18.5f, 5.5f, 18.5f, 18.5f) }
            Ico.Pause -> { stroke(8.5f, 6f, 8.5f, 18f); stroke(15.5f, 6f, 15.5f, 18f) }
            Ico.Play -> stroke(8f, 5.5f, 18.5f, 12f, 8f, 18.5f, close = true)
            Ico.Reorder -> { stroke(12f, 4f, 12f, 20f); stroke(7.5f, 8.5f, 12f, 4f, 16.5f, 8.5f); stroke(7.5f, 15.5f, 12f, 20f, 16.5f, 15.5f) }
            Ico.SelectAll -> { stroke(8.5f, 4f, 20f, 4f, 20f, 15.5f); stroke(4f, 8f, 16f, 8f, 16f, 20f, 4f, 20f, close = true); stroke(7f, 14f, 9.2f, 16.2f, 13.2f, 11.6f) }
            Ico.Drag -> {
                stroke(4f, 12f, 20f, 12f)
                drawPath(shape(12f, 4f, 15.5f, 8.5f, 8.5f, 8.5f, close = true), tint)
                drawPath(shape(12f, 20f, 15.5f, 15.5f, 8.5f, 15.5f, close = true), tint)
            }
            Ico.Calendar -> {
                stroke(4f, 6f, 20f, 6f, 20f, 20f, 4f, 20f, close = true)
                stroke(4f, 10.5f, 20f, 10.5f); stroke(8f, 3f, 8f, 6f); stroke(16f, 3f, 16f, 6f)
            }
            Ico.Comment -> stroke(4f, 5f, 20f, 5f, 20f, 16f, 11f, 16f, 7f, 20f, 7f, 16f, 4f, 16f, close = true)
            Ico.Clock -> {
                drawCircle(tint, 8f * u, at(12f, 13f), style = line)
                stroke(12f, 9f, 12f, 13f, 15f, 15f); stroke(4f, 6f, 6.5f, 3.8f); stroke(20f, 6f, 17.5f, 3.8f)
            }
            Ico.Info -> {
                drawCircle(tint, 9f * u, at(12f, 12f), style = line)
                stroke(12f, 11.5f, 12f, 16.5f); drawCircle(tint, 1.3f * u, at(12f, 7.8f))
            }
            Ico.Pencil -> {
                stroke(5f, 19f, 5.8f, 15f, 16f, 4.8f, 19.2f, 8f, 9f, 18.2f, close = true); stroke(13.8f, 7f, 17f, 10.2f)
            }
            Ico.Hourglass -> {
                stroke(6f, 4f, 18f, 4f); stroke(6f, 20f, 18f, 20f)
                stroke(7.5f, 4f, 7.5f, 7f, 16.5f, 17f, 16.5f, 20f); stroke(16.5f, 4f, 16.5f, 7f, 7.5f, 17f, 7.5f, 20f)
            }
            Ico.Launch -> { stroke(13f, 5f, 19f, 5f, 19f, 11f); stroke(19f, 5f, 11f, 13f); stroke(9f, 6f, 5f, 6f, 5f, 19f, 18f, 19f, 18f, 15f) }
            Ico.Alert -> {
                stroke(12f, 3.5f, 21.5f, 20f, 2.5f, 20f, close = true)
                stroke(12f, 10f, 12f, 14f); drawCircle(tint, 1.3f * u, at(12f, 17f))
            }
            Ico.Refresh -> {
                // Runs clockwise from the right and ends in an arrowhead at the top
                drawArc(tint, -25f, 290f, false, at(4.5f, 5.5f), Size(15f * u, 15f * u), style = line)
                drawPath(shape(11f, 1.6f, 16.4f, 5.6f, 11f, 9.6f, close = true), tint)
            }
            Ico.Camera -> {
                stroke(3.5f, 7.5f, 8f, 7.5f, 9.5f, 5f, 14.5f, 5f, 16f, 7.5f, 20.5f, 7.5f, 20.5f, 19f, 3.5f, 19f, close = true)
                drawCircle(tint, 3.6f * u, at(12f, 13f), style = line)
            }
            Ico.Trend -> { stroke(3.5f, 16.5f, 9f, 11f, 13f, 15f, 20.5f, 7.5f); stroke(15f, 7.5f, 20.5f, 7.5f, 20.5f, 13f) }
            Ico.Person -> { drawCircle(tint, 3.7f * u, at(12f, 8f), style = line); drawArc(tint, 180f, 180f, false, at(5f, 14f), Size(14f * u, 13f * u), style = line); stroke(5f, 20.5f, 19f, 20.5f) }
            Ico.Torch -> { stroke(7.5f, 3.5f, 16.5f, 3.5f, 16.5f, 6.5f, 14f, 10.5f, 14f, 20.5f, 10f, 20.5f, 10f, 10.5f, 7.5f, 6.5f, close = true); stroke(7.5f, 6.5f, 16.5f, 6.5f); stroke(12f, 12.5f, 12f, 14.5f) }
            Ico.Barcode -> { stroke(4f, 6f, 4f, 18f); stroke(7.5f, 6f, 7.5f, 18f); stroke(10.5f, 6f, 10.5f, 18f); stroke(14.5f, 6f, 14.5f, 18f); stroke(17f, 6f, 17f, 18f); stroke(20f, 6f, 20f, 18f) }
            // A table with a heading, like the one on the back of a package
            Ico.Label -> { stroke(5f, 3.5f, 19f, 3.5f, 19f, 20.5f, 5f, 20.5f, close = true); stroke(8f, 8f, 16f, 8f); stroke(8f, 12f, 12.5f, 12f); stroke(15.5f, 12f, 16f, 12f); stroke(8f, 16f, 11.5f, 16f); stroke(15.5f, 16f, 16f, 16f) }
            Ico.Copy -> { stroke(9f, 9f, 19f, 9f, 19f, 20f, 9f, 20f, close = true); stroke(5.5f, 15f, 5f, 15f, 5f, 4f, 15f, 4f, 15f, 5.5f) }
            Ico.Trash -> {
                stroke(5f, 7f, 19f, 7f); stroke(9.5f, 7f, 10f, 4f, 14f, 4f, 14.5f, 7f)
                stroke(6.5f, 7f, 7.5f, 20f, 16.5f, 20f, 17.5f, 7f)
            }
            Ico.Link -> {
                drawArc(tint, 90f, 180f, false, at(3f, 8f), Size(8f * u, 8f * u), style = line)
                drawArc(tint, 270f, 180f, false, at(13f, 8f), Size(8f * u, 8f * u), style = line)
                stroke(7f, 8f, 9.5f, 8f); stroke(7f, 16f, 9.5f, 16f); stroke(14.5f, 8f, 17f, 8f); stroke(14.5f, 16f, 17f, 16f)
                stroke(8.5f, 12f, 15.5f, 12f)
            }
            Ico.Trophy -> {
                drawPath(shape(7f, 4f, 17f, 4f, 16f, 11f, 12f, 14f, 8f, 11f, close = true), tint)
                drawArc(tint, 90f, 180f, false, at(3.5f, 5f), Size(6f * u, 5f * u), style = Stroke(1.5f * u))
                drawArc(tint, 270f, 180f, false, at(14.5f, 5f), Size(6f * u, 5f * u), style = Stroke(1.5f * u))
                stroke(12f, 13f, 12f, 18f); stroke(8f, 19.5f, 16f, 19.5f)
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
fun IconBtn(icon: Ico, label: String, tint: Color = Ink, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.size(48.dp).padding(3.dp).clip(ButtonShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) { Icon24(icon, label, tint) }
}

/** An icon that stands alone, such as the way back. In the glass template it's a round button of its own. */
@Composable
fun LoneBtn(icon: Ico, label: String, tint: Color = Ink, onClick: () -> Unit) =
    if (Look.now.glass) Box(Modifier.size(46.dp).chrome(Pill), contentAlignment = Alignment.Center) { IconBtn(icon, label, tint, onClick = onClick) } else IconBtn(if (icon == Ico.Left && Look.now.you) Ico.Back else icon, label, tint, onClick = onClick)

/** The icons at the end of a top bar. In the glass template they share one capsule. */
@Composable
fun BarActions(content: @Composable RowScope.() -> Unit) =
    if (Look.now.glass) Row(Modifier.height(46.dp).chrome(Pill), verticalAlignment = Alignment.CenterVertically, content = content) else Row(verticalAlignment = Alignment.CenterVertically, content = content)

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, color: Color = Accent, enabled: Boolean = true, onClick: () -> Unit) = OnLight {
    val fill = buttonFill(color)
    Row(modifier.heightIn(min = if (Look.now.glass || Look.now.you) 48.dp else 46.dp).clip(ButtonShape).background(smooth(if (enabled) fill else Track)).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = if (enabled) textOnButton(fill) else Muted, fontSize = fontSp(14, 16), fontWeight = if (Look.now.you) FontWeight.Medium else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, color: Color = Ink, enabled: Boolean = true,
    icon: Ico? = null, onClick: () -> Unit) {
    // On an iPhone it's the words in the color of the app that say a gray button can be tapped
    val tint = if (!enabled) Muted else if (Look.now.glass && color == Ink) Accent else color
    Row(modifier.heightIn(min = if (Look.now.glass || Look.now.you) 48.dp else 46.dp).clip(ButtonShape).quiet().clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon24(icon, null, tint, 18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, color = tint, fontSize = fontSp(14, 15), fontWeight = if (Look.now.glass) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A button like that with a sign alone. It has the same height and shape, so a row of both lines up. */
@Composable
fun QuietSign(icon: Ico, said: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Box(modifier.heightIn(min = 48.dp).clip(ButtonShape).quiet().clickable(enabled, role = Role.Button, onClickLabel = said, onClick = onClick), contentAlignment = Alignment.Center) { Icon24(icon, said, if (!enabled) Faint else if (Look.now.glass) Accent else Ink, 20.dp) }

/** An outline in the signature look and in print, a faint fill in the glass template, and the second color in Material You. */
private fun Modifier.quiet(): Modifier = if (Look.now.you) background(Look.now.pick) else if (Look.now.glass) background(Ink.copy(alpha = if (Look.now.dark) 0.11f else 0.07f)) else border(1.dp, Line, ButtonShape)

/** What separates groups: the slate strip of the in-game phone, or a heading in the template's own style. */
@Composable
fun SectionBar(text: String) = when (Look.now.template) {
    AppTemplate.GTA6 -> Text(text, Modifier.fillMaxWidth().background(Slate, RoundedCornerShape(6.dp)).padding(horizontal = 12.dp, vertical = 7.dp), color = Color(0xFFD5DAE3), fontSize = 14.sp, fontWeight = FontWeight.Medium)
    AppTemplate.LIQUID_GLASS -> Text(text, Modifier.fillMaxWidth().padding(start = 6.dp, top = 12.dp), color = Ink, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp, fontWeight = FontWeight.Bold)
    AppTemplate.MATERIAL_YOU -> Text(text, Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp), color = Ink, fontSize = 22.sp, lineHeight = 28.sp)
    AppTemplate.SWISS -> Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(Ink))
        Text(text, color = Ink, fontSize = 22.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.Bold)
    }
    AppTemplate.WARM_PAPER -> Text(text, Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp), color = Ink, fontSize = 20.sp, fontFamily = TitleFont, fontWeight = FontWeight.SemiBold)
}

/** The quiet heading above a group, in words like any other. */
@Composable
fun GroupTitle(text: String) = Text(text, Modifier.fillMaxWidth().padding(start = if (Look.now.template == AppTemplate.SWISS) 0.dp else 16.dp, top = 14.dp, bottom = 1.dp), color = Muted, fontSize = fontSp(14, 15), lineHeight = 20.sp,
    fontWeight = if (Look.now.template == AppTemplate.SWISS) FontWeight.Bold else if (Look.now.glass) FontWeight.SemiBold else FontWeight.Medium)

/** `large` is for a main page with rows of its own, such as Settings: in the glass template its title is large until you scroll. */
@Composable
fun TopBar(title: String, back: () -> Unit, backLabel: String = "Back", subtitle: String? = null, large: Boolean = false, actions: (@Composable RowScope.() -> Unit)? = null) {
    if (Look.now.glass) { GlassBar(title, back, backLabel, subtitle, large, actions); return }
    val you = Look.now.you
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
        LoneBtn(Ico.Left, backLabel, onClick = back)
        Column(Modifier.weight(1f).padding(start = if (you) 4.dp else 0.dp)) {
            val size = if (title.length > 20) (if (you) 18 else 16) else if (you) 22 else 19
            Text(title, color = Ink, fontSize = size.sp, lineHeight = (size * 1.26f).sp, fontFamily = TitleFont, fontWeight = if (you) FontWeight.Normal else Heavy, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = Muted, fontSize = if (you) 14.sp else 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (actions != null) BarActions(actions)
    }
}

/** Segmented control, white on black in the signature look. In the glass template it's a capsule with a plate on it, like the bar at the bottom. */
@Composable
fun Segments(options: List<String>, selected: Int, modifier: Modifier = Modifier, compact: Boolean = false, enabled: Boolean = true, from: Int = selected, pick: (Int) -> Unit) {
    if (Look.now.you) { ConnectedButtons(options, selected, modifier, compact, enabled, pick); return }
    val glass = Look.now.glass
    val inBar = floats()
    val round = (smallRadius - 2.dp).coerceAtLeast(6.dp)
    val inner = if (glass) Pill else RoundedCornerShape(round)
    val fill = if (!enabled) Track else if (glass && inBar) Ink.copy(alpha = if (Look.now.dark) 0.18f else 0.11f) else Pick
    // One plate that slides to what's picked. `from` is where it was, for tabs that open a page of their own.
    val at = remember { Animatable(from.toFloat()) }
    LaunchedEffect(selected) { at.animateTo(selected.toFloat(), gently()) }
    Row(modifier.fillMaxWidth().then(if (!glass) Modifier.clip(SmallShape).background(FieldBg).border(1.dp, Line, SmallShape) else if (inBar) Modifier.chrome(Pill) else Modifier.clip(Pill).background(Ink.copy(alpha = 0.07f))).padding(3.dp)
        .drawBehind { if (selected >= 0) { val wide = size.width / options.size; drawRoundRect(fill, Offset(wide * at.value.coerceIn(0f, options.size - 1f), 0f), Size(wide, size.height), CornerRadius(if (glass) size.height / 2 else round.toPx())) } }) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Text(label, Modifier.weight(1f).clip(inner)
                .semantics { this.selected = on }.clickable(enabled, role = Role.Tab) { pick(i) }.heightIn(min = if (compact) 40.dp else 44.dp).padding(horizontal = 2.dp).wrapContentHeight(),
                color = smooth(if (on) (if (glass && enabled) Ink else textOn(fill)) else if (enabled) Muted else Faint), fontSize = 14.sp, fontWeight = if (glass && on) FontWeight.SemiBold else FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1)
        }
    }
}

@Composable
fun Entry(value: String, change: (String) -> Unit, label: String?, modifier: Modifier = Modifier.fillMaxWidth(),
    keyboard: KeyboardType = KeyboardType.Text, singleLine: Boolean = true, placeholder: String? = null,
    transformation: VisualTransformation = VisualTransformation.None) {
    // iOS has no outlines around what you type in. The name of the field is inside it, small once there's something in it.
    if (Look.now.glass) { TextField(value, change, modifier, singleLine = singleLine, shape = SmallShape, textStyle = LocalTextStyle.current.copy(fontSize = 17.sp), label = label?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        placeholder = placeholder?.let { { Text(it, color = Muted, fontSize = 17.sp) } }, visualTransformation = transformation, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = TextFieldDefaults.colors(focusedTextColor = Ink, unfocusedTextColor = Ink, focusedLabelColor = Muted, unfocusedLabelColor = Muted, cursorColor = Accent, focusedContainerColor = Well, unfocusedContainerColor = Well,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent)); return }
    OutlinedTextField(value = value, onValueChange = change, modifier = modifier, singleLine = singleLine, shape = SmallShape,
        label = label?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } }, placeholder = placeholder?.let { { Text(it, color = Muted) } },
        visualTransformation = transformation, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Focus, unfocusedBorderColor = Track, focusedTextColor = Ink, unfocusedTextColor = Ink,
            focusedLabelColor = Focus, unfocusedLabelColor = Muted, cursorColor = Accent,
            focusedContainerColor = FieldBg, unfocusedContainerColor = FieldBg))
}

/** Tappable field that opens a menu. */
@Composable
fun Picker(options: List<String>, selected: Int, modifier: Modifier = Modifier, pick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.fillMaxWidth().clip(SmallShape).background(FieldBg).border(1.dp, if (open) Focus else if (Look.now.glass) Color.Transparent else Line, SmallShape)
            .clickable(role = Role.DropdownList) { open = true }.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(options.getOrElse(selected) { "" }, Modifier.weight(1f), color = Ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon24(Ico.Down, null, Muted, 20.dp)
        }
        Menu(open, { open = false }) {
            options.forEachIndexed { i, label -> MenuItem(label, i == selected) { open = false; pick(i) } }
        }
    }
}

@Composable
fun Menu(open: Boolean, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Look.now.glass.let { glass ->
    DropdownMenu(expanded = open, onDismissRequest = close, modifier = if (glass) Modifier.menuGlass() else Modifier, shape = SmallShape, containerColor = if (glass) Color.Transparent else Raised, tonalElevation = 0.dp,
        shadowElevation = if (glass) 0.dp else MenuDefaults.ShadowElevation, border = if (glass || Look.now.you) null else androidx.compose.foundation.BorderStroke(1.dp, Line), content = content)
}

@Composable
fun MenuItem(label: String, selected: Boolean = false, color: Color = Ink, action: () -> Unit) =
    // A tick on an iPhone, and a plate in the others
    if (Look.now.glass) Row(Modifier.fillMaxWidth().widthIn(min = 168.dp, max = 290.dp).semantics { this.selected = selected }.clickable(role = Role.Button, onClick = action).heightIn(min = 46.dp).padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = color, fontSize = 17.sp)
        if (selected) Icon24(Ico.Check, null, Accent, 20.dp, pen = 2.4f)
    } else Text(label, Modifier.fillMaxWidth().widthIn(min = 112.dp, max = 280.dp).padding(horizontal = 6.dp, vertical = 1.dp).clip(SmallShape).background(if (selected) Pick else Color.Transparent)
        .clickable(role = Role.Button, onClick = action).padding(horizontal = 12.dp, vertical = 13.dp), color = if (selected) textOn(Pick) else color, fontSize = 16.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)

/** Lets a tap through unless the same thing was tapped a moment ago, so a double tap logs, saves or deletes once. */
class TapGuard(private val ms: Long = 700, private val now: () -> Long = System::currentTimeMillis) {
    private var last: Any? = null
    private var at = Long.MIN_VALUE / 2
    fun pass(what: Any): Boolean = (what != last || now() - at >= ms).also { if (it) { last = what; at = now() } }
}

/**
 * For a field whose number can also change from elsewhere, such as by scaling. Tells its own keystrokes, which come back a moment later, from a
 * change it has to follow. Without that, typing quickly could put an earlier number back.
 */
class Echo {
    private val typed = HashSet<Double>()
    fun type(x: Double) { typed += x }
    fun isNew(x: Double): Boolean = if (x in typed) false else { typed.clear(); typed += x; true }
}

/**
 * The app's one kind of dialog, in the style of each look. A `sheet` comes up from the bottom edge, for a closer look at what was tapped, and an `alert` asks before something is lost.
 * On an iPhone everything but an alert is a sheet, with Cancel and Save at its top. Material You has dialogs and sheets, and the others a panel with a rule under its title.
 */
@Composable
fun Panel(title: String, close: () -> Unit, buttons: List<Pair<String, (() -> Unit)?>> = listOf("Close" to close), sheet: Boolean = false, alert: Boolean = false,
    content: @Composable ColumnScope.() -> Unit) {
    // The window covers the screen, so the panel can stay clear of the bars and the keyboard. The body scrolls, and the buttons never move.
    val bars = LocalScreenBars.current
    val p = Look.now
    val rises = if (p.glass) !alert else sheet && !alert
    val high = LocalConfiguration.current.screenHeightDp
    val tallest = (high * if (p.glass && rises) 0.9f else 0.84f).dp
    val shape = if (p.glass) RoundedCornerShape(if (rises) 34.dp else 30.dp) else if (p.you) (if (rises) SheetShape else DialogShape) else CardShape
    // A field on the page behind it lets go, or closing this would bring the keyboard back and jump up to that field
    val page = LocalFocusManager.current
    LaunchedEffect(Unit) { page.clearFocus() }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val dim = if (p.glass) (if (p.dark) 0.45f else 0.2f) else if (p.you) 0.32f else if (p.dark) 0.6f else 0.42f
        SideEffect { window?.setDimAmount(dim) }
        val pull = rememberPull(close)
        // A sheet of Material You goes down to the very edge, and keeps what's on it clear of the phone's own line
        val low = p.you && rises
        val safe = WindowInsets.systemBars.union(bars)
        Box(Modifier.fillMaxSize().pointerInput(close) { detectTapGestures { close() } }.windowInsetsPadding(if (low) safe.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal) else safe).then(if (low) Modifier else Modifier.imePadding())
            .padding(start = if (!rises) 24.dp else if (low) 0.dp else 10.dp, end = if (!rises) 24.dp else if (low) 0.dp else 10.dp, top = 12.dp, bottom = if (low) 0.dp else if (rises && p.glass) 4.dp else 12.dp), contentAlignment = if (rises) Alignment.BottomCenter else Alignment.Center) {
        // It rises the last bit of the way
        val rise = remember { Animatable(if (rises) 1f else 0f) }
        LaunchedEffect(Unit) { rise.animateTo(0f, gently()) }
        // Taps on the panel itself stay here
        Column((if (rises) Modifier.graphicsLayer { translationY = rise.value * 90.dp.toPx() + pull.y; alpha = 1f - rise.value * 0.6f } else Modifier).widthIn(max = if (p.glass && alert) 320.dp else if (rises) 560.dp else 460.dp).fillMaxWidth().heightIn(max = tallest)
            .pointerInput(Unit) { detectTapGestures { } }.panel(shape).then(if (low) Modifier.windowInsetsPadding(safe.only(WindowInsetsSides.Bottom)).imePadding() else Modifier)) {
            if (p.glass && alert) GlassAlert(title, buttons, content)
            else if (p.glass) GlassSheet(title, buttons, pull, content)
            else if (p.you && rises) MaterialSheet(title, buttons, pull, content)
            else if (p.you) MaterialDialog(title, buttons, content)
            else {
            Text(title, Modifier.padding(horizontal = 18.dp, vertical = 16.dp), color = Ink, fontSize = 20.sp, fontFamily = TitleFont, fontWeight = Heavy)
            if (p.signature || p.template == AppTemplate.SWISS) Box(Modifier.fillMaxWidth().height(2.dp).background(Ink)) else Rule()
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) { OnPanel { content() } }
            if (buttons.isNotEmpty()) {
                Rule()
                Row(Modifier.height(IntrinsicSize.Min)) {
                    val taps = remember { TapGuard() }
                    buttons.forEachIndexed { i, (label, action) ->
                        if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(Line))
                        Text(label, Modifier.weight(1f).padding(4.dp).clip(SmallShape).clickable(enabled = action != null) { if (taps.pass(label)) action?.invoke() }.padding(vertical = 13.dp, horizontal = 4.dp),
                            color = if (action == null) Faint else if (p.signature) Ink else Accent, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
            }
            }
        }
        }
    }
}

@Composable
fun Rule() = Box(Modifier.fillMaxWidth().height(if (Look.now.glass) 0.6.dp else 1.dp).background(if (Look.now.glass) Ink.copy(alpha = if (Look.now.dark) 0.22f else 0.17f) else Line))

/** A row inside a panel that does something when tapped. */
@Composable
fun ActionRow(icon: Ico, label: String, color: Color = Ink, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClick = action).padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon24(icon, null, if (color == Ink) Accent else color)
        Text(label, Modifier.padding(start = 16.dp), color = color, fontSize = 17.sp)
    }
}

/** Checkbox row in the app's white-on-dark style. */
@Composable
fun CheckRow(label: String, on: Boolean, detail: String? = null, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(role = Role.Checkbox) { change(!on) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Tick(on)
        Column(Modifier.padding(start = 12.dp)) {
            Text(label, color = Ink, fontSize = fontSp(16, 17))
            if (detail != null) Text(detail, color = Muted, fontSize = 13.sp)
        }
    }
}

/** Label and detail with a switch. */
@Composable
fun ToggleRow(label: String, detail: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(enabled = enabled, role = Role.Switch) { change(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) {
            Text(label, color = if (enabled) Ink else Muted, fontSize = fontSp(16, 17))
            Text(detail, color = Muted, fontSize = 13.sp)
        }
        Switcher(on, null, enabled, change)
    }
}

/** The switch alone, for a row that does something else when it's tapped. */
@Composable
fun Switcher(on: Boolean, said: String?, enabled: Boolean = true, change: (Boolean) -> Unit) =
        if (Look.now.glass) GlassSwitch(on, if (said != null) Modifier.semantics { contentDescription = said } else Modifier, enabled, change)
        else Switch(checked = on, onCheckedChange = change, modifier = if (said != null) Modifier.semantics { contentDescription = said } else Modifier, enabled = enabled, colors = SwitchDefaults.colors(checkedThumbColor = textOn(Toggle), checkedTrackColor = Toggle, checkedBorderColor = Toggle,
            uncheckedThumbColor = if (Look.now.you) Faint else Muted, uncheckedTrackColor = if (Look.now.you) Track.copy(alpha = 0.5f) else Well, uncheckedBorderColor = if (Look.now.you) Faint else Track, disabledUncheckedThumbColor = Track, disabledUncheckedTrackColor = Well, disabledUncheckedBorderColor = Track))

@Composable
fun Tick(on: Boolean, modifier: Modifier = Modifier) {
    // Round on an iPhone, and nearly square in Material
    val glass = Look.now.glass
    val shape = if (glass) CircleShape else if (Look.now.you) RoundedCornerShape(3.dp) else RoundedCornerShape(5.dp)
    // In glass it's a tint with the sign in color. A whole column of filled ones would be the loudest thing on the page.
    val fill = if (glass) Toggle.copy(alpha = 0.2f) else Toggle
    val there by animateFloatAsState(if (on) 1f else 0f, spring(0.62f, 900f), label = "tick")
    Box(modifier.size(if (Look.now.you) 20.dp else 24.dp).clip(shape).background(smooth(if (on) fill else fill.copy(alpha = 0f))).border(1.5.dp, smooth(if (on) (if (glass) Color.Transparent else Toggle) else Faint), shape),
        contentAlignment = Alignment.Center) { if (there > 0.01f) Box(Modifier.graphicsLayer { alpha = there.coerceIn(0f, 1f); val s = 0.5f + 0.5f * there; scaleX = s; scaleY = s }) { Icon24(Ico.Check, null, if (glass) Toggle else textOn(Toggle), if (glass) 16.dp else 18.dp, pen = if (glass) 2.5f else 1.9f) } }
}

/** Minus, value, plus: the FitNotes number control. */
@Composable
fun Stepper(label: String, value: String, change: (String) -> Unit, keyboard: KeyboardType, modifier: Modifier = Modifier, step: (Boolean) -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (label.isNotEmpty()) Text(label, color = Muted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StepKey("−", "Less") { step(false) }
            OutlinedTextField(value = value, onValueChange = change, modifier = Modifier.weight(1f), singleLine = true, shape = SmallShape,
                textStyle = TextStyle(color = Ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Focus, unfocusedBorderColor = if (Look.now.glass) Color.Transparent else Track, cursorColor = Accent,
                    focusedContainerColor = Well, unfocusedContainerColor = Well))
            StepKey("+", "More") { step(true) }
        }
    }
}

@Composable
private fun StepKey(sign: String, label: String, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).clip(SmallShape).background(Track).clickable(onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(sign, color = Ink, fontSize = 26.sp)
    }
}

@Composable
fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier.fillMaxWidth().height(10.dp), track: Color = Track) {
    Box(modifier.clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxWidth(smooth(fraction.coerceIn(0f, 1f))).fillMaxHeight().background(fillOf(color), CircleShape))
    }
}

/** How a name and its value share a line, in pixels. What fits keeps its width. When it doesn't, the name keeps two fifths, so a long value goes on below itself and never squeezes the name into single letters. */
fun shareLine(name: Int, value: Int, room: Int): Pair<Int, Int> {
    val left = if (name + value <= room) room - value else maxOf(minOf(name, room * 2 / 5), room - value)
    return left to room - left
}

/** A name at the start of a line and its value at the end, with room for both. */
@Composable
fun Ends(modifier: Modifier = Modifier, gap: Dp = 12.dp, name: @Composable () -> Unit, value: @Composable () -> Unit) = Layout({ Box { name() }; Box { value() } }, modifier.fillMaxWidth()) { both, c ->
    val a = both[0]; val b = both[1]; val space = gap.roundToPx()
    val wide = if (c.hasBoundedWidth) c.maxWidth else a.maxIntrinsicWidth(Constraints.Infinity) + b.maxIntrinsicWidth(Constraints.Infinity) + space
    val (left, right) = shareLine(a.maxIntrinsicWidth(Constraints.Infinity), b.maxIntrinsicWidth(Constraints.Infinity), (wide - space).coerceAtLeast(0))
    val first = a.measure(Constraints(maxWidth = left)); val last = b.measure(Constraints(maxWidth = right))
    val high = maxOf(first.height, last.height, c.minHeight)
    layout(wide, high) { first.placeRelative(0, (high - first.height) / 2); last.placeRelative(wide - last.width, (high - last.height) / 2) }
}

/** Label on the left, value on the right. */
@Composable
fun Fact(label: String, value: String, color: Color = Ink) = Ends(name = { Text(label, color = Muted, fontSize = 14.sp) }, value = { Text(value, color = color, fontSize = 14.sp, textAlign = TextAlign.End) })

fun supersetColor(group: Int) = Look.now.hues.let { listOf(it.teal, it.gold, it.violet, it.blue, it.orange) }.let { it[(group - 1).mod(it.size)] }
fun supersetLetter(group: Int) = ('A' + (group - 1).mod(26)).toString()

@Composable
fun SupersetBadge(group: Int) {
    val color = supersetColor(group)
    Text("Superset ${supersetLetter(group)}", Modifier.border(1.dp, color, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}

/** A column whose rows can be dragged by whatever gets the modifier passed to `row`. With `hold` that takes a long press first, so a whole row can be the handle. Saves the new order on release. */
@Composable
fun <T> ReorderColumn(items: List<T>, id: (T) -> Any, save: (List<T>) -> Unit, spacing: Dp = 0.dp, hold: Boolean = false, row: @Composable (T, Modifier) -> Unit) {
    val haptics = LocalHapticFeedback.current
    var order by remember(items) { mutableStateOf(items) }
    var dragging by remember { mutableStateOf<Any?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableMapOf<Any, Int>() }
    val saveNow by rememberUpdatedState(save)
    Column {
        order.forEach { item ->
            val k = id(item)
            key(k) {
                val active = dragging == k
                Box(Modifier.zIndex(if (active) 1f else 0f).graphicsLayer { translationY = if (active) offset else 0f }
                    .onSizeChanged { heights[k] = it.height }.background(if (active) Raised else Color.Transparent, SmallShape).padding(bottom = spacing)) {
                    // TalkBack and switch access can't drag, so the handle offers the same as actions
                    fun step(by: Int): Boolean { val i = order.indexOfFirst { id(it) == k }; if (i < 0 || i + by !in order.indices) return false; order = order.toMutableList().apply { add(i + by, removeAt(i)) }; saveNow(order); return true }
                    row(item, Modifier.semantics { customActions = listOf(CustomAccessibilityAction("Move up") { step(-1) }, CustomAccessibilityAction("Move down") { step(1) }) }.pointerInput(k, hold) {
                        val begin = { _: Offset -> if (hold) haptics.performHapticFeedback(HapticFeedbackType.LongPress); dragging = k; offset = 0f }
                        val end = { dragging = null; offset = 0f; saveNow(order) }
                        val stop = { dragging = null; offset = 0f }
                        fun move(amount: Float) {
                            offset += amount
                            val i = order.indexOfFirst { id(it) == k }
                            val next = if (offset > 0) i + 1 else i - 1
                            val other = order.getOrNull(next)
                            if (i >= 0 && other != null) {
                                val h = heights[id(other)] ?: 0
                                if (kotlin.math.abs(offset) > h / 2f) {
                                    order = order.toMutableList().apply { add(next, removeAt(i)) }
                                    offset += if (offset > 0) -h else h
                                }
                            }
                        }
                        if (hold) detectDragGesturesAfterLongPress(begin, end, stop) { change, by -> change.consume(); move(by.y) }
                        else detectVerticalDragGestures(begin, end, stop) { change, by -> change.consume(); move(by) }
                    })
                }
            }
        }
    }
}

/** Can be called from anywhere. Android itself only takes these from the main thread, and throws otherwise. */
fun toast(context: android.content.Context, text: String) {
    fun show() = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) show() else android.os.Handler(android.os.Looper.getMainLooper()).post { show() }
}

/** Returns a function that opens a file and hands its text to `use`, which returns the message to show. */
@Composable
fun rememberOpen(use: suspend (String) -> String): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val message = try {
                use(withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() } })
            } catch (e: Exception) { "That file couldn't be read: ${e.message}" }
            toast(context, message)
        }
    }
    return { picker.go(context, arrayOf("*/*")) }
}

@Composable
fun rememberSaveFile(type: String, name: String, done: String, text: suspend () -> String): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saver = rememberLauncherForActivityResult(CreateDocument(type)) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ok = runCatching {
                val body = text()
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(body) } }
            }.isSuccess
            toast(context, if (ok) done else "The file couldn't be saved")
        }
    }
    return { saver.launch(name) }
}

@Composable
fun rememberCsvImport(dao: SetDao) = rememberOpen { "Imported ${importCsv(dao, it)} sets" }

@Composable
fun rememberCsvExport(sets: List<SetEntry>) =
    rememberSaveFile("text/csv", "FitDash_Workouts.csv", "Exported ${sets.count { it.done }} sets") { exportCsv(sets) }
