package com.example.fitdash

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The parts of Material You that the other looks draw differently: the bar at the bottom with a pill around the icon you're on, a bar at the top that gets a surface of its own
 * once something scrolls under it, dialogs with their answers at the lower end, sheets, and connected buttons to pick one of a few. Sizes, shapes and roles are Material 3's.
 */

/** Dialogs, and the upper corners of a sheet. */
val DialogShape = RoundedCornerShape(28.dp)
val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/** What's behind the bar at the top. It only stands out from the page while the page lies under it. */
@Composable
fun barGround(scrolled: Scrolled): Color {
    val under by remember(scrolled) { derivedStateOf { scrolled.shown > 0f } }
    return animateColorAsState(if (under) Look.now.card else Look.now.bg, tween(200), label = "bar").value
}

@Composable
fun MaterialDock(tab: Tab?) {
    val go = LocalGoTo.current
    val p = Look.now
    Row(Modifier.fillMaxWidth().background(p.card).navigationBarsPadding().heightIn(min = 72.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Tab.entries.forEach { t ->
            val on = t == tab
            val touch = remember { MutableInteractionSource() }
            Column(Modifier.weight(1f).semantics { selected = on }.clickable(touch, null, role = Role.Tab) { go(t, on) }.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val tucked = t == Tab.WORKOUTS && RestTimer.tucked
                // The whole cell can be tapped, and the pill shows it
                Box(Modifier.size(56.dp, 32.dp).clip(CircleShape).background(if (on) p.pick else Color.Transparent).indication(touch, LocalIndication.current), contentAlignment = Alignment.Center) {
                    Icon24(if (tucked) Ico.Hourglass else t.icon, null, if (on) p.ink else p.muted, 24.dp, pen = if (on) 2.5f else 1.9f)
                }
                Text(if (tucked) mmss(RestTimer.left) else t.label, color = if (on) p.ink else p.muted, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

/** One of a few, in a row of buttons that belong together. */
@Composable
fun ConnectedButtons(options: List<String>, chosen: Int, modifier: Modifier, compact: Boolean, enabled: Boolean, pick: (Int) -> Unit) {
    val p = Look.now
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEachIndexed { i, label ->
            val on = i == chosen
            val fill by animateColorAsState(if (on) p.pick else p.ink.copy(alpha = 0.07f), tween(160), label = "fill")
            // Round at the ends of the row, and all around the one that's chosen
            val start by animateDpAsState(if (on || i == 0) 24.dp else 6.dp, label = "start"); val end by animateDpAsState(if (on || i == options.lastIndex) 24.dp else 6.dp, label = "end")
            Text(label, Modifier.weight(1f).clip(RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end)).background(fill).semantics { selected = on }
                .clickable(enabled, role = Role.Tab) { pick(i) }.heightIn(min = if (compact) 44.dp else 48.dp).padding(horizontal = 4.dp).wrapContentHeight(),
                color = if (!enabled) p.faint else if (on) p.ink else p.muted, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The answers of a dialog and of a sheet: words at the lower end, the one that does something last. */
@Composable
private fun Answers(buttons: List<Pair<String, (() -> Unit)?>>, modifier: Modifier) {
    val taps = remember { TapGuard() }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        buttons.forEach { (label, act) ->
            Text(label, Modifier.clip(CircleShape).clickable(act != null, role = Role.Button) { if (taps.pass(label)) act?.invoke() }.heightIn(min = 48.dp).padding(horizontal = 14.dp).wrapContentHeight(),
                color = if (act == null) Faint else Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
fun ColumnScope.MaterialDialog(title: String, buttons: List<Pair<String, (() -> Unit)?>>, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp), color = Ink, fontSize = 24.sp, lineHeight = 32.sp)
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { OnPanel { content() } }
    if (buttons.isNotEmpty()) Answers(buttons, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp))
}

@Composable
fun ColumnScope.MaterialSheet(title: String, buttons: List<Pair<String, (() -> Unit)?>>, pull: Pull, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.grip(pull).fillMaxWidth()) {
        Box(Modifier.padding(vertical = 14.dp).size(32.dp, 4.dp).background(Muted.copy(alpha = 0.6f), CircleShape).align(Alignment.CenterHorizontally))
        Text(title, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp), color = Ink, fontSize = 22.sp, lineHeight = 28.sp)
    }
    Column(Modifier.weight(1f, fill = false).nestedScroll(pull.follow).verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { OnPanel { content() } }
    if (buttons.isNotEmpty()) Answers(buttons, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
}
