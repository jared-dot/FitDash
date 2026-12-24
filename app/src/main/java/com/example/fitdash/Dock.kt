package com.example.fitdash

import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// The bar at the bottom: a lens on glass in Liquid Glass, and a plain row in the templates that look like print.

/** Where a finger is on a bar with this many tabs. 0 is the middle of the first one. */
fun lensSpot(x: Float, width: Float, tabs: Int): Float = if (width <= 0f) 0f else (x / (width / tabs) - 0.5f).coerceIn(0f, tabs - 1f)

/** How much longer and flatter the lens gets on its way, as a share of its size. `speed` is in tabs per second. */
fun lensStretch(speed: Float): Float = if (speed.isFinite()) (abs(speed) * 0.011f).coerceAtMost(0.16f) else 0f

private val barHeight = 62.dp
private val capsuleHeight = 54.dp
private val inset = 5.dp
private val gap = 8.dp
private val above = 12.dp
private val below = 10.dp
/** The lens and its shadow reach a little past the bar. */
private val room = 14.dp

/** The time left stays in sight while you rest, except where the workout shows it already. */
private fun resting(tab: Tab?) = tab != Tab.WORKOUTS && (RestTimer.running || RestTimer.paused)

/** How much room the bar takes at the bottom of a page, down to the edge of the screen. */
@Composable
fun dockRoom(tab: Tab?): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + above + barHeight + below + if (resting(tab)) capsuleHeight + gap else 0.dp

/**
 * What the pages and the bar over them share. The bar outlives the page it was opened with, so going to another tab doesn't build a new one in the middle of the
 * lens's way there. `page` is the picture of whichever page is open, which the bar looks at through its glass.
 */
@Stable
class DockHost(val page: HazeState) {
    var shown by mutableStateOf(false)
        private set
    var tab by mutableStateOf<Tab?>(null)
        private set
    /** Only asked when something is tapped, so changing it redraws nothing. */
    var go: (Tab, Boolean) -> Unit = { _, _ -> }
        private set
    private var owner: Any? = null

    fun show(by: Any, wanted: Boolean, lit: Tab?, to: (Tab, Boolean) -> Unit) { owner = by; shown = wanted; tab = lit; go = to }
    /** A page that closes only takes the bar with it if no other page has it by now. */
    fun leave(by: Any) { if (owner === by) { owner = null; shown = false } }
}

/**
 * Where the lens is and where it's headed. What moves is only ever read while drawing, never while composing, so a frame costs no more than moving a layer:
 * `spot` is its place in tabs, and `lift` how far it's off the bar.
 */
@Stable
class Lens(start: Int, private val scope: CoroutineScope) {
    val spot = Animatable(start.toFloat())
    val lift = Animatable(0f)
    var goal by mutableFloatStateOf(start.toFloat())
        private set
    /** Under a finger. */
    var held by mutableStateOf(false)
        private set
    /** The tab nearest to where it's headed, which is the one that's lit. */
    val near by derivedStateOf { goal.roundToInt() }

    /** Right behind the finger. A stiff spring takes the steps out of a finger that's only reported now and then. */
    fun follow(to: Float) { held = true; goal = to; scope.launch { spot.animateTo(to, spring(1f, 1700f)) } }
    /** To the middle of a tab. A tap does this from the moment the finger is down, and letting go snaps to the nearest one. */
    fun settle(tab: Int, stillHeld: Boolean = false) { held = stillHeld; goal = tab.toFloat(); scope.launch { spot.animateTo(tab.toFloat(), spring(0.76f, 460f)) } }

    /** Off the bar while it's held or on its way, and back down once it's there. */
    suspend fun hover() = snapshotFlow { held || abs(spot.value - goal) > 0.03f }.distinctUntilChanged().collectLatest { up -> lift.animateTo(if (up) 1f else 0f, spring(0.82f, if (up) 900f else 420f)) }

    /** Waits until most of the way is done, and never longer than you'd notice. Building a new screen takes a phone a moment, and that moment shouldn't fall into the glide. */
    suspend fun nearlyThere() {
        val start = withFrameMillis { it }
        while (abs(spot.value - goal) > 0.12f) if (withFrameMillis { it } - start > 150) break
    }
}

/**
 * The lens itself, worked out on the graphics chip from the bar's own icons: larger in the middle, bent and split into a hint of color toward the rim, with light on
 * its edge and a soft shadow around it. One small picture, drawn once a frame and only while the lens is off the bar. Nothing is blurred and nothing is captured.
 */
const val LENS = """
uniform shader content;
uniform float2 at;
uniform float2 reach;
uniform float lift;
uniform float dp;
uniform float dark;

float rim(float2 p) {
    float2 q = abs(p) - reach + reach.y;
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - reach.y;
}

half4 main(float2 xy) {
    float4 under = float4(content.eval(xy));
    float2 p = xy - at;
    float d = rim(p);
    if (lift < 0.01 || d > 16.0 * dp) { return half4(under); }
    float shade = exp(-max(d, 0.0) / (5.0 * dp)) * (0.17 + 0.07 * dark) * lift;
    float4 outside = under + float4(0.0, 0.0, 0.0, shade) * (1.0 - under.a);
    if (d > 1.0) { return half4(outside); }
    float2 way = normalize(float2(rim(p + float2(1.0, 0.0)) - rim(p - float2(1.0, 0.0)), rim(p + float2(0.0, 1.0)) - rim(p - float2(0.0, 1.0))) + float2(0.0001, 0.0));
    float slope = 1.0 - clamp(-d / (15.0 * dp), 0.0, 1.0);
    float bend = (1.0 - sqrt(1.0 - slope * slope * 0.98)) * 17.0 * dp * lift;
    float2 seen = at + p / (1.0 + 0.17 * lift) + way * bend;
    float split = bend * 0.07;
    float4 mid = float4(content.eval(seen));
    float4 warm = float4(content.eval(seen + way * split));
    float4 cool = float4(content.eval(seen - way * split));
    float4 inside = float4(warm.r, mid.g, cool.b, max(mid.a, max(warm.a, cool.a)));
    float veil = mix(0.26, 0.09, dark) * lift;
    float glow = slope * slope * slope * mix(0.30, 0.13, dark) * lift;
    float body = clamp(veil + glow, 0.0, 1.0);
    inside = inside + float4(body, body, body, body) * (1.0 - inside.a);
    float light = 0.30 + 0.70 * pow(abs(dot(way, normalize(float2(-0.45, -0.89)))), 2.0);
    float line = (1.0 - smoothstep(0.2 * dp, 1.6 * dp, abs(d + 0.9 * dp))) * light * mix(0.95, 0.62, dark) * lift;
    inside = inside + float4(line, line, line, line) * (1.0 - inside.a * 0.4);
    inside = min(inside, float4(1.0));
    return half4(mix(outside, inside, clamp(0.5 - d, 0.0, 1.0)));
}
"""

@RequiresApi(33)
private class LensGlass {
    private val shader = RuntimeShader(LENS)
    fun effect(x: Float, y: Float, width: Float, height: Float, lift: Float, density: Float, dark: Boolean): RenderEffect {
        shader.setFloatUniform("at", x, y)
        shader.setFloatUniform("reach", width / 2, height / 2)
        shader.setFloatUniform("lift", lift)
        shader.setFloatUniform("dp", density)
        shader.setFloatUniform("dark", if (dark) 1f else 0f)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}

/** Null before Android 13, and on a phone whose graphics driver won't have it. Then the plate itself follows the finger. */
private fun lensGlass(): LensGlass? = if (Build.VERSION.SDK_INT < 33) null else runCatching { LensGlass() }.onFailure { Log.w("FitDash", "The lens stays flat", it) }.getOrNull()

/**
 * A floating pill of glass with a lens on the tab you're on. At rest the lens is just a soft plate. Under a finger, or on its way to another tab, it lifts off: it grows
 * past the bar, turns into clear glass and bends the icons it passes over. Drag it along the bar and it follows the finger, then snaps to the nearest tab and opens it.
 */
@Composable
fun GlassDock(tab: Tab?, page: HazeState, go: (Tab, Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    val lens = remember { Lens(tab?.ordinal ?: 0, scope) }
    LaunchedEffect(lens) { lens.hover() }
    // Another way led to another tab, such as the phone's back button
    LaunchedEffect(tab) { if (tab != null && !lens.held && lens.goal != tab.ordinal.toFloat()) lens.settle(tab.ordinal) }
    // A finger that slid off the bar, up or down, opened nothing, so the lens goes back
    LaunchedEffect(tab, lens.held) { if (!lens.held) { delay(700); if (tab != null && lens.goal != tab.ordinal.toFloat()) lens.settle(tab.ordinal) } }

    Column(Modifier.navigationBarsPadding().padding(start = 14.dp, end = 14.dp, top = above, bottom = below), verticalArrangement = Arrangement.spacedBy(gap)) {
        if (resting(tab)) RestCapsule(page) { go(Tab.WORKOUTS, false) }
        BoxWithConstraints(Modifier.fillMaxWidth().height(barHeight)) {
            BarGlass(page)
            LensTabs(tab, lens, maxWidth, go)
        }
    }
}

/** Apart from what moves on it, so it's only drawn again when the page behind it changes. */
@Composable
private fun BoxScope.BarGlass(page: HazeState) {
    val p = Look.now
    Box(Modifier.matchParentSize().floating(Pill).glass(page, Pill, p.frost(if (p.dark) 0.50f else 0.54f), blur = 6.dp, bend = 52.dp, edge = 22.dp, shine = 0.62f))
}

/** The plate, the tabs and the lens over them, with everything a finger can do to them. */
@Composable
fun BoxScope.LensTabs(tab: Tab?, lens: Lens, width: Dp, go: (Tab, Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val open by rememberUpdatedState(go)
    val here by rememberUpdatedState(tab)
    val tabs = Tab.entries
    val optics = remember { lensGlass() }
    val p = Look.now
    val cell = width / tabs.size
    val plate = cell - (inset - 1.dp) * 2
    val lit = tab != null

    fun pick(t: Tab) {
        if (t == here) { open(t, true); return }
        lens.settle(t.ordinal)
        scope.launch { lens.nearlyThere(); open(t, false) }
    }

    Box(Modifier.align(Alignment.CenterStart).size(plate, barHeight - inset * 2).graphicsLayer {
        val up = lens.lift.value.coerceIn(0f, 1f)
        val stretch = lensStretch(lens.spot.velocity) * up
        translationX = cell.toPx() * (lens.spot.value + 0.5f) - size.width / 2
        // Without the lens, the plate does its best to look like one
        val grow = if (optics == null) 0.07f else 0.14f
        scaleX = (1f + grow * up) * (1f + stretch)
        scaleY = (1f + grow * up) * (1f - stretch)
        alpha = if (!lit && !lens.held) 0f else if (optics == null) 1f else 1f - up
    }.background(p.ink.copy(alpha = if (p.dark) 0.17f else 0.10f), Pill))

    // Wider and taller than the bar, so the lens has room to reach past it
    Box(Modifier.align(Alignment.Center).requiredSize(width + room * 2, barHeight + room * 2).graphicsLayer {
        val up = lens.lift.value
        renderEffect = if (optics == null || up < 0.01f || Build.VERSION.SDK_INT < 33) null else {
            val stretch = lensStretch(lens.spot.velocity) * up.coerceAtMost(1f)
            val w = lerp(plate, plate * 1.15f + 6.dp, up).toPx() * (1f + stretch)
            val h = lerp(barHeight - inset * 2, barHeight + 10.dp, up).toPx() * (1f - stretch)
            // It may look over the end of the bar, but only a little
            val least = w / 2 - 4.dp.toPx()
            val x = (cell.toPx() * (lens.spot.value + 0.5f)).coerceIn(least, (width.toPx() - least).coerceAtLeast(least))
            runCatching { optics.effect(room.toPx() + x, size.height / 2, w, h, up.coerceIn(0f, 1f), density, p.dark) }.getOrNull()
        }
    }.padding(room)) {
        Row(Modifier.fillMaxSize().pointerInput(lens) {
            awaitEachGesture {
                // Seen before the tabs see it. A plain tap still goes to them.
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                fun at(x: Float) = lensSpot(x, size.width.toFloat(), tabs.size)
                val touched = at(down.position.x).roundToInt()
                var sliding = false
                var landed: Int? = null
                // On its way before the finger is up again. It only leaves the tab's middle once the finger moves.
                lens.settle(touched, stillHeld = true)
                try {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                        if (abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) sliding = true
                        if (sliding) { lens.follow(at(change.position.x)); change.consume() }
                        if (!change.pressed) { landed = if (sliding) at(change.position.x).roundToInt() else touched; break }
                    }
                } finally { lens.settle(landed ?: here?.ordinal ?: touched) }
                // Back where it started is a change of mind, not a tap
                if (sliding) landed?.let { tabs[it] }?.takeIf { it != here }?.let { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); pick(it) }
            }
        }) { tabs.forEach { t -> DockTab(t, lit, lens) { pick(it) } } }
    }
}

@Composable
private fun RowScope.DockTab(t: Tab, lit: Boolean, lens: Lens, pick: (Tab) -> Unit) {
    val on by remember(lens, lit) { derivedStateOf { lens.near == t.ordinal && (lit || lens.held) } }
    val p = Look.now
    val color = if (on) p.ink else p.muted
    Column(Modifier.weight(1f).fillMaxHeight().semantics { selected = on }.clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) { pick(t) },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Icon24(t.icon, null, color, 23.dp, pen = if (on) 2.4f else 1.9f)
        Text(t.label, color = color, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}

/** While you rest: the time left, over whatever screen you're on. */
@Composable
private fun RestCapsule(page: HazeState, open: () -> Unit) {
    val p = Look.now
    val share = (RestTimer.left / (RestTimer.total * 1000f)).coerceIn(0f, 1f)
    Row(Modifier.fillMaxWidth().height(capsuleHeight).floating(Pill).glass(page, Pill, p.frost(if (p.dark) 0.50f else 0.54f), blur = 6.dp, bend = 44.dp, edge = 20.dp, shine = 0.6f)
        .clickable(onClickLabel = "Open the workout", onClick = open).padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = fillOf(Pink)
        val track = p.track
        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val pen = 3.dp.toPx()
                val at = Offset(pen / 2, pen / 2)
                val box = Size(size.width - pen, size.height - pen)
                drawArc(track, 0f, 360f, false, at, box, style = Stroke(pen))
                drawArc(color, -90f, 360f * share, false, at, box, style = Stroke(pen, cap = StrokeCap.Round))
            }
            Icon24(Ico.Hourglass, null, p.ink, 17.dp)
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(if (RestTimer.running) "Resting" else "Paused", color = p.ink, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (RestTimer.label.isNotEmpty()) Text(RestTimer.label, color = p.muted, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(mmss(RestTimer.left), color = p.ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        IconBtn(if (RestTimer.running) Ico.Pause else Ico.Play, if (RestTimer.running) "Pause the rest" else "Go on resting") { if (RestTimer.running) RestTimer.pause() else RestTimer.resume() }
        Text("+30", Modifier.clip(Pill).clickable(onClickLabel = "Rest 30 seconds longer") { RestTimer.add(30) }.padding(horizontal = 12.dp, vertical = 14.dp), color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun FlatDock(tab: Tab?) {
    val go = LocalGoTo.current
    val p = Look.now
    val swiss = p.template == AppTemplate.SWISS
    Column(Modifier.fillMaxWidth().background(if (swiss) p.bg else p.card)) {
        Box(Modifier.fillMaxWidth().height(if (swiss) 2.dp else 1.dp).background(if (swiss) p.ink else p.line))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().heightIn(min = 56.dp).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Tab.entries.forEach { t ->
                val on = t == tab
                // While you rest, the workouts tab counts down
                val resting = t == Tab.WORKOUTS && RestTimer.running
                val color = if (on || resting) Accent else p.muted
                Column(Modifier.weight(1f).clip(SmallShape).semantics { selected = on }.clickable(role = Role.Tab) { go(t, on) }.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Icon24(if (resting) Ico.Hourglass else t.icon, null, color, 22.dp)
                    Text(if (resting) mmss(RestTimer.left) else t.label, color = color, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = if (on || resting) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}
