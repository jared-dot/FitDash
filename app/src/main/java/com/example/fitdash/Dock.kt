package com.example.fitdash

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.abs
import kotlin.math.roundToInt

// The bar at the bottom: a lens on glass in Liquid Glass, and a plain row in the templates that look like print.

/** Where a finger is on a bar with this many tabs. 0 is the middle of the first one. */
fun lensSpot(x: Float, width: Float, tabs: Int): Float = if (width <= 0f) 0f else (x / (width / tabs) - 0.5f).coerceIn(0f, tabs - 1f)

/** How much longer and flatter the lens gets on its way, as a share of its size. `speed` is in tabs per second. */
fun lensStretch(speed: Float): Float = if (speed.isFinite()) (abs(speed) * 0.011f).coerceAtMost(0.16f) else 0f

/** Every screen has its own bar. This is where the last one left the lens, so it glides on instead of jumping. */
private object LastLens { var spot = 0f; var lift = 0f }

private val barHeight = 62.dp
private val inset = 5.dp

/**
 * A floating pill of glass with a lens on the tab you're on. At rest the lens is just a soft plate. Under a finger, or on its way to another tab, it lifts
 * off: it grows past the bar, turns into clear glass and bends the icons it passes over. It can also be dragged along, and picks the tab where it's let go.
 */
@Composable
fun GlassDock(tab: Tab?, page: HazeState) {
    val go by rememberUpdatedState(LocalGoTo.current)
    val here by rememberUpdatedState(tab)
    val tabs = Tab.entries
    // Bending needs Android 13. Before that the plate itself follows the finger.
    val optical = Build.VERSION.SDK_INT >= 33
    val onBar = rememberHazeState()
    var finger by remember { mutableStateOf<Float?>(null) }
    val spot = remember { Animatable(LastLens.spot) }
    val lift = remember { Animatable(LastLens.lift) }
    val goal = finger ?: tab?.ordinal?.toFloat()
    LaunchedEffect(goal) { if (goal != null) spot.animateTo(goal, if (finger != null) spring(0.9f, Spring.StiffnessMedium) else spring(0.76f, 520f)) }
    val up by remember(tab) { derivedStateOf { finger != null || (tab != null && abs(spot.value - tab.ordinal) > 0.04f) } }
    LaunchedEffect(up) { lift.animateTo(if (up) 1f else 0f, spring(0.74f, 620f)) }
    LaunchedEffect(Unit) { snapshotFlow { spot.value to lift.value }.collect { (s, l) -> LastLens.spot = s; LastLens.lift = l } }
    val lifted by remember { derivedStateOf { optical && lift.value > 0.01f } }
    val near = goal?.roundToInt()
    val p = Look.now

    Column(Modifier.navigationBarsPadding().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (tab != Tab.WORKOUTS && (RestTimer.running || RestTimer.paused)) RestCapsule(page) { go(Tab.WORKOUTS, false) }
        BoxWithConstraints(Modifier.fillMaxWidth().height(barHeight)) {
            val cell = maxWidth / tabs.size
            // The lens looks at the bar with everything on it, so it can't be on there itself
            Box(Modifier.matchParentSize().then(if (lifted) Modifier.hazeSource(onBar) else Modifier)) {
                Box(Modifier.matchParentSize().floating(Pill).glass(page, Pill, p.frost(if (p.dark) 0.50f else 0.54f), blur = 6.dp, bend = 52.dp, edge = 22.dp, shine = 0.62f))
                if (tab != null || finger != null) Box(Modifier.graphicsLayer { translationX = cell.toPx() * spot.value; alpha = if (optical) 1f - lift.value.coerceIn(0f, 1f) else 1f }
                    .padding(start = inset - 1.dp, top = inset).size(cell - (inset - 1.dp) * 2, barHeight - inset * 2).background(p.ink.copy(alpha = if (p.dark) 0.17f else 0.10f), Pill))
                Row(Modifier.matchParentSize().pointerInput(Unit) {
                    awaitEachGesture {
                        // Seen before the tabs see it. A tap still goes to them.
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        fun at(x: Float) = lensSpot(x, size.width.toFloat(), tabs.size)
                        var sliding = false
                        finger = at(down.position.x)
                        try {
                            while (true) {
                                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                                if (abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) sliding = true
                                if (sliding) { finger = at(change.position.x); change.consume() }
                                if (!change.pressed) {
                                    // Back where it started is a change of mind, not a tap
                                    val picked = tabs[at(change.position.x).roundToInt()]
                                    if (sliding && picked != here) go(picked, false)
                                    break
                                }
                            }
                        } finally { finger = null }
                    }
                }) {
                    tabs.forEachIndexed { i, t ->
                        val on = i == near
                        val color = if (on) p.ink else p.muted
                        Column(Modifier.weight(1f).fillMaxHeight().semantics { selected = t == tab }.clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) { go(t, t == tab) },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                            Icon24(t.icon, null, color, 23.dp, pen = if (on) 2.4f else 1.9f)
                            Text(t.label, color = color, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
            }
            if (lifted) LiftedLens(spot, lift, cell, onBar)
        }
    }
}

/** The lens off the bar. It takes no touches, those belong to the tabs under it. */
@Composable
private fun BoxScope.LiftedLens(spot: Animatable<Float, AnimationVector1D>, lift: Animatable<Float, AnimationVector1D>, cell: Dp, onBar: HazeState) {
    val high = lift.value.coerceIn(0f, 1.15f)
    val stretch = lensStretch(spot.velocity) * high.coerceAtMost(1f)
    val flat = cell - (inset - 1.dp) * 2
    val w = lerp(flat, flat * 1.15f + 6.dp, high) * (1f + stretch)
    val h = lerp(barHeight - inset * 2, barHeight + 10.dp, high) * (1f - stretch)
    // It may look over the end of the bar, but only a little
    val x = (cell * (spot.value + 0.5f) - w / 2).coerceIn((-4).dp, cell * Tab.entries.size - w + 4.dp)
    val p = Look.now
    Box(Modifier.align(Alignment.CenterStart).wrapContentSize(Alignment.CenterStart, unbounded = true).offset(x).size(w, h).graphicsLayer { alpha = high.coerceAtMost(1f) }
        .glass(onBar, Pill, (if (p.dark) Color.White else Color(0xFF10183A)).copy(alpha = 0.05f), blur = 0.dp, bend = 30.dp, edge = 20.dp, shine = 0.8f, sharp = true))
}

/** While you rest: the time left, over whatever screen you're on. */
@Composable
private fun RestCapsule(page: HazeState, open: () -> Unit) {
    val p = Look.now
    val share = (RestTimer.left / (RestTimer.total * 1000f)).coerceIn(0f, 1f)
    Row(Modifier.fillMaxWidth().height(54.dp).floating(Pill).glass(page, Pill, p.frost(if (p.dark) 0.50f else 0.54f), blur = 6.dp, bend = 44.dp, edge = 20.dp, shine = 0.6f)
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
