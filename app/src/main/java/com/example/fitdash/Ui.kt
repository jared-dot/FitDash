package com.example.fitdash

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Bg = Color(0xFF0A0A0D)
val CardBg = Color(0xFF141419)
val Raised = Color(0xFF1C1C23)
val Slate = Color(0xFF1A1F28)
val Track = Color(0xFF33333D)
val Line = Color(0x24FFFFFF)
/** The empty part of a bar that sits on a tinted box. */
val WindowTrack = Color(0x2EFFFFFF)
val Muted = Color(0xFFABABB8)
val Pink = Color(0xFFF2A7C3)
val PinkDeep = Color(0xFF43293A)
val Teal = Color(0xFF7FE3CF)
val Violet = Color(0xFFB9A2FF)
val Gold = Color(0xFFF2D36B)
val Blue = Color(0xFF7FB8FF)
val Orange = Color(0xFFFFA76B)
val Red = Color(0xFFFF6B6B)
val Green = Color(0xFF7DDC8A)

/** Every Material surface role is set, so no dialog, menu or field falls back to the default purple-gray. */
val AppColors = darkColorScheme(
    primary = Pink, onPrimary = Bg, primaryContainer = PinkDeep, onPrimaryContainer = Color.White, inversePrimary = Pink,
    secondary = Teal, onSecondary = Bg, secondaryContainer = Raised, onSecondaryContainer = Color.White,
    tertiary = Violet, onTertiary = Bg, tertiaryContainer = Raised, onTertiaryContainer = Color.White,
    background = Bg, onBackground = Color.White, surface = Bg, onSurface = Color.White,
    surfaceVariant = Raised, onSurfaceVariant = Muted, surfaceTint = Color.Transparent,
    inverseSurface = Color.White, inverseOnSurface = Bg, error = Red, onError = Bg,
    outline = Color(0xFF55555F), outlineVariant = Track, scrim = Color.Black,
    surfaceBright = Raised, surfaceDim = Bg, surfaceContainerLowest = Bg, surfaceContainerLow = CardBg,
    surfaceContainer = Raised, surfaceContainerHigh = Raised, surfaceContainerHighest = Track
)

val CardShape = RoundedCornerShape(14.dp)
val SmallShape = RoundedCornerShape(10.dp)

/** The standard card: dark fill with a hairline border that turns white when it is the active one. */
/** The app's theme. Pressing something lays a soft light veil over it, inside its own rounded shape, instead of Material's growing circle. */
@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = AppColors) {
    // Measured here because some phones report no bars inside a dialog's own window
    val density = LocalDensity.current
    val bars = WindowInsets(top = WindowInsets.systemBars.getTop(density), bottom = WindowInsets.systemBars.getBottom(density))
    CompositionLocalProvider(LocalIndication provides PressVeil(Color.White, 0.13f), LocalScreenBars provides bars, content = content)
}

/** A dark veil, for tappable things that are white or pink themselves. */
@Composable
fun OnLight(content: @Composable () -> Unit) = CompositionLocalProvider(LocalIndication provides PressVeil(Color.Black, 0.2f), content = content)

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

fun Modifier.card(active: Boolean = false): Modifier =
    clip(CardShape).background(CardBg).border(if (active) 2.dp else 1.dp, if (active) Color.White else Line, CardShape)

enum class Ico {
    Left, Right, Down, Up, Calendar, Plus, More, Trophy, Star, StarOutline, Comment, Clock, Info, Pencil, Check, Close, Drag,
    Hourglass, Launch, Trash, Link, Refresh, Copy, Alert, Camera, Barcode, Torch, Person, Trend
}

/** Small line icons drawn in code, on a 24 x 24 grid. */
@Composable
fun Icon24(icon: Ico, label: String?, tint: Color = Color.White, size: Dp = 24.dp) {
    Canvas(Modifier.size(size).semantics { if (label != null) contentDescription = label }) {
        val u = this.size.width / 24f
        val line = Stroke(1.9f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun at(x: Float, y: Float) = Offset(x * u, y * u)
        fun shape(vararg p: Float, close: Boolean = false) = Path().apply {
            moveTo(p[0] * u, p[1] * u)
            for (i in 2 until p.size step 2) lineTo(p[i] * u, p[i + 1] * u)
            if (close) close()
        }
        fun stroke(vararg p: Float, close: Boolean = false) = drawPath(shape(*p, close = close), tint, style = line)
        when (icon) {
            Ico.Left -> stroke(15f, 5f, 8f, 12f, 15f, 19f)
            Ico.Right -> stroke(9f, 5f, 16f, 12f, 9f, 19f)
            Ico.Down -> stroke(6f, 9f, 12f, 15f, 18f, 9f)
            Ico.Up -> stroke(6f, 15f, 12f, 9f, 18f, 15f)
            Ico.Check -> stroke(5f, 12.5f, 10f, 17.5f, 19.5f, 7f)
            Ico.Close -> { stroke(6f, 6f, 18f, 18f); stroke(18f, 6f, 6f, 18f) }
            Ico.Plus -> { stroke(12f, 5f, 12f, 19f); stroke(5f, 12f, 19f, 12f) }
            Ico.More -> for (y in listOf(5.5f, 12f, 18.5f)) drawCircle(tint, 1.8f * u, at(12f, y))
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
fun IconBtn(icon: Ico, label: String, tint: Color = Color.White, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.size(48.dp).padding(3.dp).clip(SmallShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) { Icon24(icon, label, tint) }
}

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, color: Color = Pink, enabled: Boolean = true, onClick: () -> Unit) = OnLight {
    Row(modifier.heightIn(min = 46.dp).clip(SmallShape).background(if (enabled) color else Track).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = if (enabled) Bg else Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, color: Color = Color.White, enabled: Boolean = true,
    icon: Ico? = null, onClick: () -> Unit) {
    val tint = if (enabled) color else Muted
    Row(modifier.heightIn(min = 46.dp).clip(SmallShape).border(1.dp, Line, SmallShape).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon24(icon, null, tint, 18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The slate strip that separates groups, as on the in-game phone. */
@Composable
fun SectionBar(text: String) = Text(text, Modifier.fillMaxWidth().background(Slate, RoundedCornerShape(6.dp))
    .padding(horizontal = 12.dp, vertical = 7.dp), color = Color(0xFFD5DAE3), fontSize = 14.sp, fontWeight = FontWeight.Medium)

@Composable
fun TopBar(title: String, back: () -> Unit, backLabel: String = "Back", subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ico.Left, backLabel, onClick = back)
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = if (title.length > 20) 16.sp else 19.sp, lineHeight = if (title.length > 20) 20.sp else 24.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = Muted, fontSize = 13.sp, maxLines = 1)
        }
        actions()
    }
}

/** White-on-black segmented control. */
@Composable
fun Segments(options: List<String>, selected: Int, modifier: Modifier = Modifier, compact: Boolean = false, pick: (Int) -> Unit) {
    Row(modifier.fillMaxWidth().clip(SmallShape).background(CardBg).border(1.dp, Line, SmallShape).padding(3.dp)) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Text(label, Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) Color.White else Color.Transparent)
                .semantics { this.selected = on }.clickable(role = Role.Tab) { pick(i) }.padding(vertical = if (compact) 7.dp else 10.dp),
                color = if (on) Bg else Muted, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1)
        }
    }
}

@Composable
fun Entry(value: String, change: (String) -> Unit, label: String?, modifier: Modifier = Modifier.fillMaxWidth(),
    keyboard: KeyboardType = KeyboardType.Text, singleLine: Boolean = true, placeholder: String? = null,
    transformation: VisualTransformation = VisualTransformation.None, unit: String? = null) {
    OutlinedTextField(value = value, onValueChange = change, modifier = modifier, singleLine = singleLine, shape = SmallShape,
        label = label?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } }, placeholder = placeholder?.let { { Text(it, color = Muted) } },
        // Always in view, unlike a suffix, which hides while the field is empty
        trailingIcon = unit?.let { { Text(it, Modifier.padding(horizontal = 14.dp), color = Color.White, fontSize = 15.sp) } },
        visualTransformation = transformation, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, unfocusedBorderColor = Track,
            focusedLabelColor = Color.White, unfocusedLabelColor = Muted, cursorColor = Pink,
            focusedContainerColor = CardBg, unfocusedContainerColor = CardBg))
}

/** Tappable field that opens a menu. */
@Composable
fun Picker(options: List<String>, selected: Int, modifier: Modifier = Modifier, pick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.fillMaxWidth().clip(SmallShape).background(CardBg).border(1.dp, if (open) Color.White else Line, SmallShape)
            .clickable(role = Role.DropdownList) { open = true }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(options.getOrElse(selected) { "" }, Modifier.weight(1f), color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon24(Ico.Down, null, Muted, 20.dp)
        }
        Menu(open, { open = false }) {
            options.forEachIndexed { i, label -> MenuItem(label, i == selected) { open = false; pick(i) } }
        }
    }
}

@Composable
fun Menu(open: Boolean, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    DropdownMenu(expanded = open, onDismissRequest = close, shape = SmallShape, containerColor = Raised, tonalElevation = 0.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, Line), content = content)

@Composable
fun MenuItem(label: String, selected: Boolean = false, color: Color = Color.White, action: () -> Unit) =
    Text(label, Modifier.fillMaxWidth().widthIn(min = 112.dp, max = 280.dp).padding(horizontal = 6.dp, vertical = 1.dp).clip(SmallShape).background(if (selected) Color.White else Color.Transparent)
        .clickable(role = Role.Button, onClick = action).padding(horizontal = 12.dp, vertical = 13.dp), color = if (selected) Bg else color, fontSize = 16.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)

/** Lets a tap through unless the same thing was tapped a moment ago, so a double tap logs, saves or deletes once. */
class TapGuard(private val ms: Long = 700, private val now: () -> Long = System::currentTimeMillis) {
    private var last: Any? = null
    private var at = Long.MIN_VALUE / 2
    fun pass(what: Any): Boolean = (what != last || now() - at >= ms).also { if (it) { last = what; at = now() } }
}

/** Set by the food screens, whose dialogs are glass like the cards behind them. */
val LocalGlass = staticCompositionLocalOf { false }

/** The app's one dialog style: title, white rule, scrolling content, and buttons split across the bottom. */
@Composable
fun Panel(title: String, close: () -> Unit, buttons: List<Pair<String, (() -> Unit)?>> = listOf("Close" to close),
    content: @Composable ColumnScope.() -> Unit) {
    // The window covers the screen, so the panel can stay clear of the bars and the keyboard. The body scrolls, and the buttons never move.
    val bars = LocalScreenBars.current
    val tallest = (LocalConfiguration.current.screenHeightDp * 0.84f).dp
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().pointerInput(close) { detectTapGestures { close() } }.windowInsetsPadding(WindowInsets.systemBars.union(bars)).imePadding()
            .padding(horizontal = 24.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        // Taps on the panel itself stay here
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().heightIn(max = tallest).pointerInput(Unit) { detectTapGestures { } }.then(if (LocalGlass.current) Modifier.glassPanel() else Modifier.clip(CardShape).background(Raised).border(1.dp, Line, CardShape))) {
            Text(title, Modifier.padding(horizontal = 18.dp, vertical = 16.dp), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Box(Modifier.fillMaxWidth().height(2.dp).background(Color.White))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
            if (buttons.isNotEmpty()) {
                Rule()
                Row(Modifier.height(IntrinsicSize.Min)) {
                    val taps = remember { TapGuard() }
                    buttons.forEachIndexed { i, (label, action) ->
                        if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(Line))
                        Text(label, Modifier.weight(1f).padding(4.dp).clip(SmallShape).clickable(enabled = action != null) { if (taps.pass(label)) action?.invoke() }.padding(vertical = 13.dp, horizontal = 4.dp),
                            color = if (action == null) Color(0xFF6A6A75) else Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
            }
        }
        }
    }
}

@Composable
fun Rule() = Box(Modifier.fillMaxWidth().height(1.dp).background(Line))

/** A row inside a panel that does something when tapped. */
@Composable
fun ActionRow(icon: Ico, label: String, color: Color = Color.White, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(onClick = action).padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon24(icon, null, if (color == Color.White) Pink else color)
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
            Text(label, color = Color.White, fontSize = 16.sp)
            if (detail != null) Text(detail, color = Muted, fontSize = 13.sp)
        }
    }
}

/** Label and detail with a switch. */
@Composable
fun ToggleRow(label: String, detail: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(SmallShape).clickable(enabled = enabled, role = Role.Switch) { change(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) {
            Text(label, color = if (enabled) Color.White else Muted, fontSize = 16.sp)
            Text(detail, color = Muted, fontSize = 13.sp)
        }
        Switch(checked = on, onCheckedChange = change, enabled = enabled, colors = SwitchDefaults.colors(checkedThumbColor = Bg, checkedTrackColor = Color.White,
            uncheckedThumbColor = Muted, uncheckedTrackColor = Bg, uncheckedBorderColor = Track, disabledUncheckedThumbColor = Track, disabledUncheckedTrackColor = Bg, disabledUncheckedBorderColor = Track))
    }
}

@Composable
fun Tick(on: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(5.dp)
    Box(modifier.size(24.dp).clip(shape).background(if (on) Color.White else Color.Transparent).border(1.5.dp, if (on) Color.White else Color(0xFF6A6A75), shape),
        contentAlignment = Alignment.Center) { if (on) Icon24(Ico.Check, null, Bg, 18.dp) }
}

/** Minus, value, plus: the FitNotes number control. */
@Composable
fun Stepper(label: String, value: String, change: (String) -> Unit, keyboard: KeyboardType, modifier: Modifier = Modifier, step: (Boolean) -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (label.isNotEmpty()) Text(label, color = Muted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StepKey("−", "Less") { step(false) }
            OutlinedTextField(value = value, onValueChange = change, modifier = Modifier.weight(1f), singleLine = true, shape = SmallShape,
                textStyle = TextStyle(color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, unfocusedBorderColor = Track, cursorColor = Pink,
                    focusedContainerColor = Bg, unfocusedContainerColor = Bg))
            StepKey("+", "More") { step(true) }
        }
    }
}

@Composable
private fun StepKey(sign: String, label: String, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).clip(SmallShape).background(Track).clickable(onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(sign, color = Color.White, fontSize = 26.sp)
    }
}

@Composable
fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier.fillMaxWidth().height(10.dp), track: Color = Track) {
    Box(modifier.clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(color, CircleShape))
    }
}

/** Label on the left, value on the right. */
@Composable
fun Fact(label: String, value: String, color: Color = Color.White) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), color = Muted, fontSize = 14.sp)
        Text(value, color = color, fontSize = 14.sp, textAlign = TextAlign.End)
    }
}

private val supersetColors = listOf(Teal, Gold, Violet, Blue, Orange)
fun supersetColor(group: Int) = supersetColors[(group - 1).mod(supersetColors.size)]
fun supersetLetter(group: Int) = ('A' + (group - 1).mod(26)).toString()

@Composable
fun SupersetBadge(group: Int) {
    val color = supersetColor(group)
    Text("Superset ${supersetLetter(group)}", Modifier.border(1.dp, color, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}

/** A column whose rows can be dragged by the handle modifier passed to `row`. Saves the new order on release. */
@Composable
fun <T> ReorderColumn(items: List<T>, id: (T) -> Any, save: (List<T>) -> Unit, spacing: Dp = 0.dp, row: @Composable (T, Modifier) -> Unit) {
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
                    row(item, Modifier.pointerInput(k) {
                        detectVerticalDragGestures(
                            onDragStart = { dragging = k; offset = 0f },
                            onDragEnd = { dragging = null; offset = 0f; saveNow(order) },
                            onDragCancel = { dragging = null; offset = 0f }
                        ) { change, amount ->
                            change.consume()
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
                    })
                }
            }
        }
    }
}

fun toast(context: android.content.Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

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
    return { picker.launch(arrayOf("*/*")) }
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
    rememberSaveFile("text/csv", "FitNotes_Export.csv", "Exported ${sets.count { it.done }} sets") { exportCsv(sets) }
