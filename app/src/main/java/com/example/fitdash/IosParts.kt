package com.example.fitdash

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/*
 * What makes Liquid Glass feel like an app on an iPhone: its text sizes, large titles that make room as you scroll, sheets with Cancel and Save at the top, alerts, wheels to pick
 * a time, and its switch. They're drawn here, because Android has none of them. Going back is Android's own swipe from the edge, and a screen reader hears the same words as in every other look.
 */

/** A text size in the glass template, where they follow iOS (11, 12, 13, 15, 16, 17, 20, 22, 28 and 34), and in the others. */
fun fontSp(plain: Int, ios: Int): TextUnit = (if (Look.now.glass) ios else plain).sp

/**
 * The corner of an iPhone's own cards. In the middle it's the same quarter of a circle as any round corner, but it eases into the straight sides over a longer way, so there's no
 * point where a line suddenly bends.
 */
class SmoothCorners(private val radius: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width; val h = size.height; val half = min(w, h) / 2
        val r = min(with(density) { radius.toPx() }, half)
        if (r <= 0f) return Outline.Rectangle(Rect(Offset.Zero, size))
        // How much longer that way is. A small box has less room for it.
        val ease = min(0.6f, half / r - 1).coerceAtLeast(0f)
        val turn = 45.0 * ease; val sweep = (90 * (1 - ease)); val along = (1 + ease) * r
        val c = (r * tan(Math.toRadians(turn / 2)) * cos(Math.toRadians(turn))).toFloat(); val d = c * tan(Math.toRadians(turn)).toFloat()
        val b = (along - (sin(Math.toRadians(sweep / 2.0)) * r * sqrt(2.0)).toFloat() - c - d) / 3; val a = 2 * b
        // From where the side ends: both handles on the line itself, and then into the circle
        val one = along - a; val two = one - b; val end = two - c; val t = turn.toFloat()
        return Outline.Generic(Path().apply {
            moveTo(along, 0f)
            lineTo(w - along, 0f); cubicTo(w - one, 0f, w - two, 0f, w - end, d); arcTo(Rect(w - 2 * r, 0f, w, 2 * r), -90 + t, sweep, false); cubicTo(w, two, w, one, w, along)
            lineTo(w, h - along); cubicTo(w, h - one, w, h - two, w - d, h - end); arcTo(Rect(w - 2 * r, h - 2 * r, w, h), t, sweep, false); cubicTo(w - two, h, w - one, h, w - along, h)
            lineTo(along, h); cubicTo(one, h, two, h, end, h - d); arcTo(Rect(0f, h - 2 * r, 2 * r, h), 90 + t, sweep, false); cubicTo(0f, h - two, 0f, h - one, 0f, h - along)
            lineTo(0f, along); cubicTo(0f, one, 0f, two, d, end); arcTo(Rect(0f, 0f, 2 * r, 2 * r), 180 + t, sweep, false); cubicTo(two, 0f, one, 0f, along, 0f); close()
        })
    }
    override fun equals(other: Any?) = other is SmoothCorners && other.radius == radius
    override fun hashCode() = radius.hashCode()
}

// ---- Titles ----

/**
 * How far a page has scrolled, for what changes at its top: a large title gives up its room, and the bar of Material You gets a surface of its own.
 * Lists don't tell where they are, so this adds up what they moved by. At the very top it starts over, which puts right whatever got lost on the way.
 */
@Stable
class Scrolled {
    private var total = 0f
    /** The height of the large title, in pixels. Nothing changes any more once that's gone. */
    var limit = 1f
    var shown by mutableFloatStateOf(0f)
        private set
    /** What the title gave up when it was last measured. The page still leaves room for all of it, so nothing on it jumps. */
    var gone = 0
    private fun at(y: Float) { total = y.coerceAtLeast(0f); val s = total.coerceAtMost(limit); if (s != shown) shown = s }
    fun top() = at(0f)

    val follow = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (available.y > 0.5f) top() else if (consumed.y != 0f) at(total - consumed.y)
            return Offset.Zero
        }
    }
}

val LocalScrolled = compositionLocalOf { Scrolled() }

/** The name of a main screen, large until the page is scrolled. The lit tab says the same, and a screen reader hears it from the page itself. */
@Composable
fun LargeTitle(text: String) {
    val s = LocalScrolled.current
    DisposableEffect(s) { onDispose { s.gone = 0; s.limit = 1f } }
    Text(text, Modifier.clearAndSetSemantics { }.layout { title, room ->
        val p = title.measure(room)
        s.limit = p.height.toFloat()
        val gone = s.shown.roundToInt().coerceIn(0, p.height)
        s.gone = gone
        layout(p.width, p.height - gone) { p.placeWithLayer(0, -gone) { alpha = (1f - 1.5f * gone / p.height).coerceIn(0f, 1f) } }
    }.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), color = Ink, fontSize = 34.sp, lineHeight = 41.sp, letterSpacing = (-0.6).sp, fontFamily = TitleFont, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The first and the last thing at the ends, and the middle one in the middle of the whole width, or of what's left between the others when it's too long for that. */
@Composable
fun Centered(modifier: Modifier = Modifier, start: @Composable () -> Unit, end: @Composable () -> Unit, middle: @Composable () -> Unit) = Layout({ Box { start() }; Box { end() }; Box { middle() } }, modifier.fillMaxWidth()) { all, c ->
    val loose = Constraints(maxWidth = c.maxWidth, maxHeight = c.maxHeight)
    val a = all[0].measure(loose); val b = all[1].measure(loose)
    val gap = 10.dp.roundToPx()
    val between = (c.maxWidth - a.width - b.width - (if (a.width > 0) gap else 0) - (if (b.width > 0) gap else 0)).coerceAtLeast(0)
    val m = all[2].measure(Constraints(maxWidth = between, maxHeight = c.maxHeight))
    val high = maxOf(a.height, b.height, m.height, c.minHeight)
    val least = a.width + if (a.width > 0) gap else 0
    val x = ((c.maxWidth - m.width) / 2).coerceIn(least, maxOf(least, c.maxWidth - b.width - (if (b.width > 0) gap else 0) - m.width))
    layout(c.maxWidth, high) { a.placeRelative(0, (high - a.height) / 2); b.placeRelative(c.maxWidth - b.width, (high - b.height) / 2); m.placeRelative(x, (high - m.height) / 2) }
}

/** The bar of a page further in. With `large` the title is under it instead, and only moves up here once that one is gone. */
@Composable
fun GlassBar(title: String, back: () -> Unit, backLabel: String, subtitle: String?, large: Boolean, actions: (@Composable RowScope.() -> Unit)?) {
    val s = LocalScrolled.current
    Centered(Modifier.heightIn(min = 60.dp), { LoneBtn(Ico.Left, backLabel, onClick = back) }, { if (actions != null) BarActions(actions) }) {
        Column(Modifier.graphicsLayer { alpha = if (!large) 1f else ((s.shown / s.limit - 0.6f) / 0.4f).coerceIn(0f, 1f) }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = Ink, fontSize = if (title.length > 26) 15.sp else 17.sp, lineHeight = if (title.length > 26) 19.sp else 22.sp, fontFamily = TitleFont, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = Muted, fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (large) LargeTitle(title)
}

// ---- Sheets and alerts ----

private val leaves = setOf("Cancel", "Close")
private val losing = listOf("Delete", "Remove", "Discard", "Clear", "Disconnect", "Sign Out", "Erase", "Forget")
private fun loses(label: String) = losing.any { label.startsWith(it) }

/** What can be pulled down to close it. `follow` is for what scrolls in it: pulled past its start, it takes the sheet along. */
@Stable
class Pull(private val scope: CoroutineScope, private val far: Float, private val quick: Float, private val close: () -> Unit) {
    var y by mutableFloatStateOf(0f)
        private set
    private var over = false
    private var going: Job? = null
    fun by(d: Float) = to(y + d)
    fun to(place: Float) { if (over) return; going?.cancel(); y = place.coerceAtLeast(0f) }
    /** Back up again, or away. */
    fun letGo(speed: Float) {
        if (over || y == 0f) return
        over = y > far || speed > quick
        going?.cancel()
        going = scope.launch { if (over) { animate(y, y + far * 5, animationSpec = tween(170)) { v, _ -> y = v }; close() } else animate(y, 0f, animationSpec = spring(0.86f, 420f)) { v, _ -> y = v } }
    }

    val follow = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y >= 0f || y <= 0f) return Offset.Zero
            val d = available.y.coerceAtLeast(-y); by(d); return Offset(0f, d)
        }
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (available.y <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
            by(available.y); return Offset(0f, available.y)
        }
        override suspend fun onPreFling(available: Velocity): Velocity { if (y <= 0f) return Velocity.Zero; letGo(available.y); return available }
    }
}

@Composable
fun rememberPull(close: () -> Unit): Pull {
    val scope = rememberCoroutineScope()
    val (far, quick) = with(LocalDensity.current) { 120.dp.toPx() to 600.dp.toPx() }
    val latest by rememberUpdatedState(close)
    return remember { Pull(scope, far, quick) { latest() } }
}

/**
 * Follows a finger along one line, up to the very place where it leaves the screen. `at` is where that is, `move` gets the way since it began, and `end` its speed.
 * Counted in the steps that arrive in between, a slow phone lost the last of them, so a sheet went back up and a long swipe was taken for a short one.
 */
private suspend fun PointerInputScope.followFinger(across: Boolean, at: (PointerInputChange) -> Float, begin: () -> Unit, move: (Float) -> Unit, end: (Float) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val start = at(down)
    val speed = VelocityTracker().apply { addPosition(down.uptimeMillis, Offset(0f, start)) }
    val first = (if (across) awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } else awaitVerticalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }) ?: return@awaitEachGesture
    // It doesn't jump by the little way that only told a swipe from a tap
    val from = start + if (at(first) > start) viewConfiguration.touchSlop else -viewConfiguration.touchSlop
    begin()
    var c: PointerInputChange? = first
    while (c != null) {
        val now = at(c); speed.addPosition(c.uptimeMillis, Offset(0f, now)); move(now - from); c.consume()
        c = if (c.pressed) awaitPointerEvent().changes.firstOrNull { it.id == down.id } else null
    }
    end(speed.calculateVelocity().y)
}

/** The part of a sheet that it can be held by. The sheet moves along under the finger, so the way is measured on the window. */
@Composable
fun Modifier.grip(pull: Pull): Modifier {
    val sheet = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onPlaced { sheet[0] = it }.pointerInput(pull) {
        var base = 0f
        followFinger(false, { c -> sheet[0]?.takeIf { it.isAttached }?.localToRoot(c.position)?.y ?: c.position.y }, { base = pull.y }, { pull.to(base + it) }, { pull.letGo(it) })
    }
}

/** Cancel at the start, what it's called in the middle, and the one thing it's for at the end. Whatever else can be done is at the bottom. */
@Composable
fun ColumnScope.GlassSheet(title: String, buttons: List<Pair<String, (() -> Unit)?>>, pull: Pull, content: @Composable ColumnScope.() -> Unit) {
    val taps = remember { TapGuard() }
    val leave = buttons.firstOrNull { it.first in leaves }
    val main = buttons.lastOrNull { it !== leave && !loses(it.first) }
    val rest = buttons.filter { it !== leave && it !== main }
    Column(Modifier.grip(pull).padding(horizontal = 14.dp)) {
        Box(Modifier.padding(top = 6.dp).size(36.dp, 5.dp).background(Ink.copy(alpha = 0.28f), CircleShape).align(Alignment.CenterHorizontally))
        Centered(Modifier.padding(top = 4.dp, bottom = 8.dp).heightIn(min = 52.dp), {
            if (leave != null && leave.first != "Close") Text(leave.first, Modifier.clip(Pill).clickable(role = Role.Button) { if (taps.pass(leave.first)) leave.second?.invoke() }.heightIn(min = 44.dp).padding(horizontal = 6.dp).wrapContentHeight(), color = Accent, fontSize = 17.sp)
            // Where there's something to do as well, the way out moves to the start
            else if (leave != null && main != null) Shut { leave.second?.invoke() }
        }, {
            if (main != null) OnLight { val on = main.second != null
                Text(main.first, Modifier.clip(Pill).background(if (on) buttonFill(Accent) else Ink.copy(alpha = 0.08f)).clickable(on, role = Role.Button) { if (taps.pass(main.first)) main.second?.invoke() }.heightIn(min = 44.dp).padding(horizontal = 16.dp).wrapContentHeight(),
                    color = if (on) textOnButton(buttonFill(Accent)) else Muted, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
            else if (leave?.first == "Close") Shut { leave.second?.invoke() }
        }) { Text(title, color = Ink, fontSize = if (title.length > 26) 15.sp else 17.sp, lineHeight = if (title.length > 26) 19.sp else 22.sp, fontFamily = TitleFont, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
    Column(Modifier.weight(1f, fill = false).nestedScroll(pull.follow).verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OnPanel {
            content()
            rest.forEach { (label, act) -> Text(label, Modifier.fillMaxWidth().clip(Pill).background(Ink.copy(alpha = 0.07f)).clickable(act != null, role = Role.Button) { if (taps.pass(label)) act?.invoke() }.padding(vertical = 13.dp, horizontal = 12.dp),
                color = if (act == null) Faint else if (loses(label)) Red else Accent, fontSize = 17.sp, textAlign = TextAlign.Center, maxLines = 1) }
        }
    }
}

/** The round cross that closes a sheet with nothing to save. */
@Composable
private fun Shut(close: () -> Unit) = Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = close), contentAlignment = Alignment.Center) {
    Box(Modifier.size(32.dp).background(Ink.copy(alpha = 0.10f), CircleShape), contentAlignment = Alignment.Center) { Icon24(Ico.Close, "Close", Muted, 17.dp, pen = 2.6f) }
}

/** A question that has to be answered, in the middle of the screen. */
@Composable
fun ColumnScope.GlassAlert(title: String, buttons: List<Pair<String, (() -> Unit)?>>, content: @Composable ColumnScope.() -> Unit) {
    val taps = remember { TapGuard() }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = Ink, fontSize = 17.sp, lineHeight = 22.sp, fontFamily = TitleFont, fontWeight = FontWeight.SemiBold)
        OnPanel { content() }
    }
    val answer = @Composable { b: Pair<String, (() -> Unit)?>, m: Modifier ->
        val on = b.second != null; val quiet = b.first in leaves || loses(b.first)
        val fill = if (quiet || !on) Ink.copy(alpha = if (Look.now.dark) 0.13f else 0.08f) else buttonFill(Accent)
        Text(b.first, m.clip(Pill).background(fill).clickable(on, role = Role.Button) { if (taps.pass(b.first)) b.second?.invoke() }.padding(vertical = 13.dp, horizontal = 10.dp),
            color = if (!on) Faint else if (loses(b.first)) Red else if (quiet) Ink else textOnButton(fill), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1)
    }
    val m = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
    // Side by side while both fit, and otherwise what it's about first
    if (buttons.size == 2 && buttons.all { it.first.length <= 11 }) Row(m, horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons.forEach { answer(it, Modifier.weight(1f)) } }
    else Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons.reversed().forEach { answer(it, Modifier.fillMaxWidth()) } }
}

private val deeper = HashMap<Color, Color>()
/** A filled button in the glass template is deep enough for white words, whatever its color. */
fun buttonFill(color: Color): Color = if (!Look.now.glass || contrast(color, Color.White) >= 4.5f) color else deeper.getOrPut(color) { Tones.of(color).at(48) }
fun textOnButton(fill: Color): Color = if (Look.now.glass && contrast(fill, Color.White) >= 4.45f) Color.White else textOn(fill)

// ---- Controls ----

/** The switch of iOS: a wide white thumb in a pill that fills with color. */
@Composable
fun GlassSwitch(on: Boolean, modifier: Modifier, enabled: Boolean, change: (Boolean) -> Unit) {
    val at by animateDpAsState(if (on) 22.dp else 2.dp, spring(0.82f, 700f), label = "thumb")
    val haptics = LocalHapticFeedback.current
    Box(modifier.toggleable(on, remember { MutableInteractionSource() }, null, enabled, Role.Switch) { haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff); change(it) }.size(64.dp, 48.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.size(64.dp, 28.dp).clip(CircleShape).background(smooth(if (on) buttonFill(Toggle).copy(alpha = if (enabled) 1f else 0.4f) else Ink.copy(alpha = if (enabled) 0.18f else 0.09f))))
        Box(Modifier.offset { IntOffset(at.roundToPx(), 0) }.size(40.dp, 24.dp).background(Color.White.copy(alpha = if (enabled) 1f else 0.7f), CircleShape))
    }
}

/** A time on three wheels. They snap to what's in the middle, and tick on the way. */
@Composable
fun TimeWheels(minutes: Int, change: (Int) -> Unit) {
    var hour by remember { mutableIntStateOf(minutes / 60 % 12) }; var minute by remember { mutableIntStateOf(minutes % 60) }; var late by remember { mutableIntStateOf(if (minutes >= 720) 1 else 0) }
    fun tell() = change(late * 720 + hour * 60 + minute)
    // What's left of a turn at the end of a wheel stays here, or it would pull the whole sheet along
    val stays = remember { object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
        override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
    } }
    Box(Modifier.fillMaxWidth().height(ROW * 5).nestedScroll(stays), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(ROW - 2.dp).background(Ink.copy(alpha = 0.08f), RoundedCornerShape(12.dp)))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Wheel("Hour", List(12) { if (it == 0) "12" else "$it" }, hour, 84.dp, round = true) { hour = it; tell() }
            Wheel("Minute", List(60) { "%02d".format(it) }, minute, 84.dp, round = true) { minute = it; tell() }
            Wheel("AM or PM", listOf("AM", "PM"), late, 84.dp, round = false) { late = it; tell() }
        }
    }
}

private val ROW = 40.dp

/** `round` goes on from the last one to the first. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Wheel(name: String, options: List<String>, chosen: Int, width: Dp, round: Boolean, pick: (Int) -> Unit) {
    val turns = if (round) 200 else 1
    val list = rememberLazyListState(turns / 2 * options.size + chosen)
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val near by remember { derivedStateOf { val half = list.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 1; list.firstVisibleItemIndex + if (list.firstVisibleItemScrollOffset > half / 2) 1 else 0 } }
    val latest by rememberUpdatedState(pick)
    LaunchedEffect(list) { snapshotFlow { near }.distinctUntilChanged().drop(1).collect { haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick); latest(it.mod(options.size)) } }
    fun step(by: Int): Boolean { scope.launch { list.animateScrollToItem((near + by).coerceIn(0, turns * options.size - 1)) }; return true }
    // Everything on it would be read out one by one, so a screen reader gets the value and two ways to turn it
    LazyColumn(Modifier.size(width, ROW * 5).clearAndSetSemantics { contentDescription = name; stateDescription = options[near.mod(options.size)]; customActions = listOf(CustomAccessibilityAction("Next") { step(1) }, CustomAccessibilityAction("Previous") { step(-1) }) },
        list, contentPadding = PaddingValues(vertical = ROW * 2), flingBehavior = rememberSnapFlingBehavior(list)) {
        items(turns * options.size) { i ->
            Box(Modifier.size(width, ROW).graphicsLayer {
                val info = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i } ?: return@graphicsLayer
                val off = info.offset / info.size.toFloat().coerceAtLeast(1f)
                alpha = (1f - 0.30f * abs(off)).coerceIn(0.16f, 1f); scaleY = (1f - 0.05f * abs(off)).coerceAtLeast(0.8f); scaleX = (1f - 0.03f * abs(off)).coerceAtLeast(0.85f)
            }.pointerInput(i) { detectTapGestures { scope.launch { list.animateScrollToItem(i) } } }, contentAlignment = Alignment.Center) { Text(options[i.mod(options.size)], color = Ink, fontSize = 22.sp, lineHeight = 28.sp) }
        }
    }
}

// ---- Rows ----

/** A row that can be swiped to the left to delete it, on every look. A short swipe shows the button, and a long one does it right away. What it deletes has to come with a way back. */
@Composable
fun SwipeAway(what: String, modifier: Modifier = Modifier, delete: () -> Unit, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val shown = with(LocalDensity.current) { 84.dp.toPx() }
    var x by remember { mutableFloatStateOf(0f) }
    var sure by remember { mutableStateOf(false) }
    val open by remember { derivedStateOf { x < -1f } }
    val width = remember { IntArray(1) }
    var going by remember { mutableStateOf<Job?>(null) }
    fun move(to: Float, then: () -> Unit = {}) { going?.cancel(); going = scope.launch { animate(x, to, animationSpec = spring(0.9f, 500f)) { v, _ -> x = v }; then() } }
    val gone by rememberUpdatedState(delete)
    Layout({
        Box(Modifier.background(fillOf(Red)).clickable(open, role = Role.Button) { delete() }, contentAlignment = Alignment.CenterStart) { if (open) Box(Modifier.padding(start = 30.dp)) { Icon24(Ico.Trash, "Delete $what", textOn(fillOf(Red)), 24.dp) } }
        Box { content() }
        // The button moves along with the row, so a swipe can start on it as well
    }, modifier.clip(SmallShape).pointerInput(Unit) {
        var from = 0f
        followFinger(true, { it.position.x }, { going?.cancel(); from = x }, { way ->
            x = (from + way).coerceIn(-width[0].toFloat(), 0f)
            val far = x < -width[0] * 0.55f
            if (far != sure) { sure = far; haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
        }, { speed -> if (sure) move(-width[0].toFloat()) { gone() } else move(if (x < -shown * 0.5f && speed < 300f) -shown else 0f) })
    }) { both, c ->
        val row = both[1].measure(c)
        width[0] = row.width
        val shift = x.roundToInt()
        val under = both[0].measure(Constraints.fixed((-shift).coerceAtLeast(0), row.height))
        layout(row.width, row.height) { under.placeRelative(row.width + shift, 0); row.placeRelative(shift, 0) }
    }
}
