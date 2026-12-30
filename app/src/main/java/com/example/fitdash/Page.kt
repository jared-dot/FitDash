package com.example.fitdash

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeSourceRetention
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.RefractionProfile
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/*
 * The surfaces every screen is made of, in the style of the chosen template, and the page they sit on.
 *
 * The glass in Liquid Glass is Haze (github.com/chrisbanes/haze, Apache 2.0): it takes what's really behind a pane, bends it at the edges the way
 * thick glass does, and lights the rim. That needs Android 13. On Android 12 it blurs without bending, and before that the panes are a little less clear.
 */

/** The app as dialogs and menus see it through their glass. Null means plain panes. */
private val LocalWhole = staticCompositionLocalOf<HazeState?> { null }
/** Whether something lies on a dialog, which is a pane of glass itself. */
private val LocalInPanel = staticCompositionLocalOf { false }
/** The page as the buttons above it see it through their glass. Null for what's part of the page. */
private val LocalUnder = staticCompositionLocalOf<HazeState?> { null }
/** The bar at the bottom of the glass template, which stays while the pages under it change. Null in the others, where it's part of the page. */
private val LocalDockHost = staticCompositionLocalOf<DockHost?> { null }
/** Whether the bar at the bottom is there to lead home. */
val LocalDocked = staticCompositionLocalOf { false }

private fun behind(state: HazeState) = HazeInput.Sources(state = state, retention = HazeSourceRetention.ClearWhenUnavailable)

/**
 * One kind of pane. `blur` is how frosted it is, `bend` how far its edges pull in what's behind them, and `edge` how wide that edge is.
 * Light and dark come from the template, because the library would go by the phone's own setting.
 */
@OptIn(ExperimentalHazeApi::class)
private fun pane(p: Palette, shape: RoundedCornerShape, tint: Color, blur: Dp, bend: Dp, edge: Dp, shine: Float): GlassStyle = GlassStyle.regular.then {
    shape(shape)
    tint(tint)
    optics(GlassOptics.regular.copy(refractionStrength = 0.8f, refractionDisplacement = bend, refractionProfile = RefractionProfile.Edge(edge), depth = OpticalSizeValue.Fixed(1f), blurRadius = OpticalSizeValue.Fixed(blur)))
    // From above and a little to the left, everywhere in the app
    lightPosition(BiasAlignment(-0.35f, -0.85f))
    specularIntensity(shine)
    rimHighlight(if (p.dark) 0.55f else 0.95f, 1.dp, 0.12f)
    edgeOutline(Color.Black.copy(alpha = if (p.dark) 0.30f else 0.14f), 0.5.dp, 0.2f)
    edgeShadow(Color.Black.copy(alpha = if (p.dark) 0.22f else 0.08f))
    ambientResponse(if (p.dark) 0.22f else 0.28f)
    contrast(0f)
    whitePoint(0f)
    chromaMultiplier(1.25f)
    chromaticAberrationStrength(0.14f)
    fallbackColor(p.frost(0.95f))
}

/** The tint in frosted glass. */
fun Palette.frost(alpha: Float) = (if (dark) Color(0xFF1C1C21) else Color(0xFFF9F9FC)).copy(alpha = alpha)

/** Real glass is for what floats over something: buttons, bars, dialogs and menus. `sharp` keeps every detail of what's behind it, which costs more. */
@OptIn(ExperimentalHazeApi::class)
@Composable
fun Modifier.glass(state: HazeState, shape: RoundedCornerShape, tint: Color, blur: Dp, bend: Dp, edge: Dp, shine: Float = 0.5f, sharp: Boolean = false): Modifier {
    val p = Look.now
    val style = remember(p, shape, tint, blur, bend, edge, shine) { pane(p, shape, tint, blur, bend, edge, shine) }
    return hazeGlass(input = remember(state) { behind(state) }, style = style, performanceMode = if (sharp) HazePerformanceMode.Fixed(1f) else HazePerformanceMode.Default).clip(shape)
}

/** The soft shadow under floating glass, which sets it apart on a page of its own color. */
fun Modifier.floating(shape: Shape): Modifier = dropShadow(shape, Shadow(radius = 14.dp, color = Color.Black.copy(alpha = if (Look.now.dark) 0.34f else 0.13f), offset = DpOffset(0.dp, 3.dp)))

/** Buttons and bars in the glass template. They're glass while they float over the page, and as plain as a card where they're part of it. */
fun Modifier.chrome(shape: RoundedCornerShape): Modifier = composed {
    val p = Look.now
    val under = LocalUnder.current
    if (under == null) clip(shape).background(p.card) else floating(shape).glass(under, shape, p.frost(if (p.dark) 0.44f else 0.48f), blur = 5.dp, bend = 30.dp, edge = 15.dp, shine = 0.58f)
}

/** Whether this is in the glass that floats over a page. */
@Composable
fun floats(): Boolean = LocalUnder.current != null

/** A row in the top bar with a surface of its own, such as the date. */
fun Modifier.barRow(): Modifier = Look.now.let { if (it.glass) chrome(Pill) else if (it.you) clip(Pill).background(it.card) else card() }

val Pill = RoundedCornerShape(50)
/** The shape of buttons. */
val ButtonShape get() = if (Look.now.glass || Look.now.you) Pill else SmallShape

/** Behind everything. */
fun Modifier.backdrop(): Modifier = background(Look.now.bg)

/** The standard card. `active` is the one that's open. */
fun Modifier.card(active: Boolean = false): Modifier = Look.now.let { p ->
    when (p.template) {
        AppTemplate.GTA6 -> clip(CardShape).background(p.card).border(if (active) 2.dp else 1.dp, if (active) p.ink else p.line, CardShape)
        // Only the ground has the smooth corners. Cutting everything on it to them would cost more, and nothing on a card reaches that far.
        AppTemplate.LIQUID_GLASS -> composed { background(if (LocalInPanel.current) p.ink.copy(alpha = 0.06f) else p.card, SmoothCorners(cardRadius)).clip(CardShape) }
        AppTemplate.MATERIAL_YOU -> composed { clip(CardShape).background(if (LocalInPanel.current) p.field else if (active) p.raised else p.card) }
        AppTemplate.SWISS -> clip(CardShape).background(p.card).then(if (active) Modifier.border(2.dp, p.ink, CardShape) else Modifier)
        AppTemplate.WARM_PAPER -> clip(CardShape).background(p.card).border(if (active) 1.5.dp else 1.dp, if (active) p.accent else p.line, CardShape)
    }
}

/** For dialogs. In Liquid Glass they're thick, frosted panes over the app itself. */
fun Modifier.panel(shape: RoundedCornerShape = CardShape): Modifier = Look.now.let { p ->
    if (p.you) clip(shape).background(p.raised)
    else if (!p.glass) clip(shape).background(p.raised).border(1.dp, p.line, shape)
    else composed {
        val whole = LocalWhole.current
        if (whole == null) clip(shape).background(p.raised)
        else glass(whole, shape, p.frost(if (p.dark) 0.66f else 0.74f), blur = 22.dp, bend = 48.dp, edge = 24.dp)
    }
}

/** For the menus of the glass template. One that's opened from a dialog is solid, because it would show the app instead of the dialog. */
fun Modifier.menuGlass(): Modifier = composed {
    val p = Look.now
    val whole = LocalWhole.current
    if (whole == null || LocalInPanel.current) clip(SmallShape).background(p.raised).border(1.dp, p.line, SmallShape)
    else glass(whole, SmallShape, p.frost(if (p.dark) 0.62f else 0.70f), blur = 16.dp, bend = 34.dp, edge = 16.dp)
}

/** Lets dialogs and menus see the app through their glass. Everything in the app goes in here. */
@Composable
fun GlassApp(content: @Composable () -> Unit) {
    // The same boxes in every template, so changing it leaves you where you are
    val whole = rememberHazeState()
    val glass = Look.now.glass
    val page = rememberHazeState()
    val dock = remember(page) { DockHost(page) }
    CompositionLocalProvider(LocalWhole provides whole.takeIf { glass }, LocalDockHost provides dock.takeIf { glass }) {
        Box(if (glass) Modifier.hazeSource(whole) else Modifier) {
            content()
            if (glass) Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) { DockOver(dock) }
            Box(Modifier.matchParentSize()) { UndoBar() }
        }
    }
}

/** The bar, on a page that fades out under it and around the phone's own line for going home. */
@Composable
private fun DockOver(dock: DockHost) {
    if (!dock.shown && !dock.rest) return
    val p = Look.now
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(0.45f to p.bg.copy(alpha = 0f), 0.85f to p.bg.copy(alpha = 0.72f), 1f to p.bg.copy(alpha = 0.9f))))
        CompositionLocalProvider(LocalUnder provides dock.page) { Column(Modifier.navigationBarsPadding()) {
            if (dock.rest) RestPill(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = if (dock.shown) 0.dp else 10.dp), dock.page) { dock.go(Tab.WORKOUTS, dock.tab == Tab.WORKOUTS) }
            if (dock.shown) GlassDock(dock.tab, dock.page, Modifier.padding(top = if (dock.rest) 8.dp else 12.dp)) { tab, again -> dock.go(tab, again) }
        } }
    }
}

/** For what's inside a dialog, which lies on the dialog's own glass. */
@Composable
fun OnPanel(content: @Composable () -> Unit) = CompositionLocalProvider(LocalInPanel provides true, content = content)

// ---- Pages ----

/** The bar at the bottom, in every template but the signature one. There the buttons on the dashboard's cards lead everywhere. */
enum class Tab(val label: String, val icon: Ico, val screen: String) {
    HOME("Home", Ico.Home, "home"), FOOD("Food", Ico.Fork, "food"), WORKOUTS("Workouts", Ico.Dumbbell, "log"), PROGRESS("Progress", Ico.Trend, "progress"), HEALTH("Health", Ico.Heart, "health")
}

/** Takes you to a screen. The flag is true when it's the one you're on already. */
val LocalGoTo = staticCompositionLocalOf<(Tab, Boolean) -> Unit> { { _, _ -> } }

/** Goes up when a tab is tapped while its screen is open. Food then adds a food, and Workouts goes on with your exercise. */
object Again { var taps by mutableIntStateOf(0) }

@Composable
fun OnAgain(act: () -> Unit) {
    val now = Again.taps
    val seen = remember { mutableIntStateOf(now) }
    val latest by rememberUpdatedState(act)
    LaunchedEffect(now) { if (now != seen.intValue) { seen.intValue = now; latest() } }
}

/** Room a scrolling part has to leave at its ends, because a bar lies over it. */
data class PagePad(val top: Dp = 0.dp, val bottom: Dp = 0.dp)

private val LocalPagePad = compositionLocalOf { PagePad() }
val pagePad: PagePad @Composable get() = LocalPagePad.current

/** Scrolls, and starts and ends clear of the bars. */
@Composable
fun Modifier.pageScroll(state: ScrollState = rememberScrollState()): Modifier {
    val scrolled = LocalScrolled.current
    // Also when it got there by itself, because the page became shorter or a new one opened
    LaunchedEffect(state, scrolled) { snapshotFlow { state.value == 0 }.collect { if (it) scrolled.top() } }
    return pagePad.let { verticalScroll(state).padding(top = it.top, bottom = it.bottom) }
}

/**
 * A whole screen. `bar` stays at the top. The dashboard has none, so there only the phone's own status bar is kept clear. The main screens set `main` and get
 * the bar at the bottom, in every template but the signature one. `tab` is the one that's lit up on it.
 * In Liquid Glass the content runs under both, so everything in it that scrolls uses pageScroll or pagePad.
 * `rest` keeps the time that's left between two sets in sight, right above the bar or where it would be.
 */
@Composable
fun Page(bar: (@Composable ColumnScope.() -> Unit)?, tab: Tab? = null, main: Boolean = tab != null, keyboard: Boolean = true, side: Dp = 14.dp, rest: Boolean = tab != null, content: @Composable ColumnScope.() -> Unit) {
    val p = Look.now
    // The keyboard takes the place of the bottom bar
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val typing by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    val dock = main && !p.signature && !typing
    val pill = rest && !typing && RestTimer.showing
    val go = LocalGoTo.current
    // What's at the top follows how far the page is scrolled
    val scrolled = remember { Scrolled() }
    if (!p.glass) {
        val sides = WindowInsets.systemBars.let { if (!dock) it else it.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal) }
        Column(Modifier.fillMaxSize().backdrop().then(if (p.you) Modifier.background(barGround(scrolled)) else Modifier).windowInsetsPadding(sides).then(if (keyboard) Modifier.imePadding() else Modifier)) {
            CompositionLocalProvider(LocalDocked provides dock, LocalScrolled provides scrolled) {
                if (p.you) {
                    if (bar != null) Column(Modifier.padding(horizontal = side)) { bar() }
                    Column(Modifier.weight(1f).backdrop().nestedScroll(scrolled.follow).padding(horizontal = side), content = content)
                } else Column(Modifier.weight(1f).padding(horizontal = side)) { bar?.invoke(this); content() }
            }
            if (pill) RestPill(Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 8.dp)) { go(Tab.WORKOUTS, tab == Tab.WORKOUTS) }
            if (dock) { if (p.you) MaterialDock(tab) else FlatDock(tab) }
        }
        return
    }
    val host = LocalDockHost.current
    val page = host?.page ?: rememberHazeState()
    if (host != null) {
        val me = remember { Any() }
        SideEffect { host.show(me, dock, pill, tab, go) }
        DisposableEffect(me) { onDispose { host.leave(me) } }
    }
    val under = dockRoom(dock, pill)
    SubcomposeLayout(Modifier.fillMaxSize()) { c ->
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val top = subcompose("bar") {
            // The page fades out under the clock and the title. The buttons are glass and look right through this.
            if (bar == null) Spacer(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to p.bg.copy(alpha = 0.92f), 0.6f to p.bg.copy(alpha = 0.7f), 1f to p.bg.copy(alpha = 0f))).statusBarsPadding().height(12.dp))
            else Box(Modifier.fillMaxWidth()) {
                Spacer(Modifier.matchParentSize().drawBehind {
                    // Only the last few pixels let the page through, so no text shows behind a title
                    val solid = 1f - 14.dp.toPx() / size.height
                    drawRect(Brush.verticalGradient(0f to p.bg, solid to p.bg.copy(alpha = 0.97f), 1f to p.bg.copy(alpha = 0f)))
                })
                CompositionLocalProvider(LocalUnder provides page, LocalDocked provides dock, LocalScrolled provides scrolled) {
                    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = side, end = side, bottom = 10.dp)) { bar() }
                }
            }
        }.map { it.measure(loose) }
        // A large title that has given up its room still counts, or the page would move by twice as much as the finger
        val pad = PagePad(((top.maxOfOrNull { it.height } ?: 0) + scrolled.gone).toDp() + if (bar == null) (-6).dp else 0.dp, under)
        val body = subcompose("page") {
            CompositionLocalProvider(LocalPagePad provides pad, LocalScrolled provides scrolled) {
                Box(Modifier.fillMaxSize().hazeSource(page).backdrop().nestedScroll(scrolled.follow)) {
                    Column(Modifier.fillMaxSize().then(if (!dock) Modifier.navigationBarsPadding() else Modifier).then(if (keyboard) Modifier.imePadding() else Modifier).padding(horizontal = side), content = content)
                }
            }
        }.map { it.measure(c) }
        layout(c.maxWidth, c.maxHeight) {
            body.forEach { it.place(0, 0) }
            top.forEach { it.place(0, 0) }
        }
    }
}
