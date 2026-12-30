package com.example.fitdash

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * How things move. Everything answers a touch, starts at once and is over within a quarter of a second, so logging a set never waits for it. Nothing moves when a page
 * opens, because then the numbers are what you came for. With animations turned off in Android's settings, all of it is instant.
 */

/** The time a change of color takes. */
const val COLOR_MS = 160
/** The time it takes to open or close something. */
const val OPEN_MS = 210

/** A color that turns into the next one instead of jumping to it. */
@Composable
fun smooth(color: Color): Color = animateColorAsState(color, tween(COLOR_MS), label = "color").value

/** The same for a share or a length. It starts where it is, so nothing counts up when a page opens. */
@Composable
fun smooth(value: Float): Float = animateFloatAsState(value, tween(240, easing = FastOutSlowInEasing), label = "value").value

/** More of something, which pushes what's below it down. */
@Composable
fun Unfold(open: Boolean, modifier: Modifier = Modifier, gap: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) =
    AnimatedVisibility(open, modifier, expandVertically(tween(OPEN_MS, easing = FastOutSlowInEasing), Alignment.Top) + fadeIn(tween(OPEN_MS, 30)), shrinkVertically(tween(OPEN_MS - 30, easing = FastOutSlowInEasing), Alignment.Top) + fadeOut(tween(110))) {
        Column(verticalArrangement = Arrangement.spacedBy(gap), content = content)
    }

/** One of two sizes of the same thing. */
@Composable
fun Resizing(small: Boolean, content: @Composable (Boolean) -> Unit) = AnimatedContent(small, transitionSpec = {
    (fadeIn(tween(170, 50)) togetherWith fadeOut(tween(90))).using(SizeTransform(clip = true) { _, _ -> tween(OPEN_MS, easing = FastOutSlowInEasing) })
}, label = "size") { Box { content(it) } }

/** What a row of tabs leads to. It comes up softly when another tab is picked, and is simply there when the page opens. */
@Composable
fun Arriving(tab: Any, modifier: Modifier = Modifier, gap: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    var opened by remember { mutableStateOf<Any?>(null) }
    val shown = remember(tab) { Animatable(if (opened == null) 1f else 0f) }
    LaunchedEffect(tab) { opened = tab; shown.animateTo(1f, tween(190)) }
    Column(modifier.graphicsLayer { alpha = shown.value }, verticalArrangement = Arrangement.spacedBy(gap), content = content)
}
