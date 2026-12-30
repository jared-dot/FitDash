package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private const val STAYS_MS = 12_000L

/** The last thing that can be taken back. A newer one takes its place. */
object Undo {
    class Offer(val text: String, val back: suspend () -> Unit)
    var now by mutableStateOf<Offer?>(null)
        private set
    fun offer(text: String, back: suspend () -> Unit) { now = Offer(text, back) }
    /** Works on after the page is gone, so nothing is left half put back. */
    fun take() { val o = now ?: return; now = null; keep { o.back() } }
    fun drop(o: Offer) { if (now === o) now = null }
}

/** Says what was just done, with a way back, over whichever page is open. It leaves by itself. */
@Composable
fun UndoBar() {
    val o = Undo.now ?: return
    LaunchedEffect(o) { delay(STAYS_MS); Undo.drop(o) }
    // Material's snackbar is dark on a light screen and light on a dark one
    val you = Look.now.you
    val shape = if (you) SmallShape else if (Look.now.glass) Pill else CardShape
    val ground = if (you) lerp(Ink, Bg, 0.12f) else Raised
    // Above the bar at the bottom, where there is one
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Row(Modifier.navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = if (Look.now.signature) 24.dp else 96.dp).widthIn(max = 520.dp).fillMaxWidth().floating(shape).clip(shape).background(ground).then(if (you) Modifier else Modifier.border(1.dp, Line, shape)).heightIn(min = 54.dp).padding(start = if (Look.now.glass) 20.dp else 16.dp, end = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically) {
            Text(o.text, Modifier.weight(1f).padding(vertical = 10.dp), color = if (you) Bg else Ink, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("Undo", Modifier.clip(SmallShape).clickable(role = Role.Button) { Undo.take() }.padding(horizontal = 14.dp, vertical = 14.dp), color = if (you) readable(Accent, listOf(ground), !Look.now.dark, 4.5f) else Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
