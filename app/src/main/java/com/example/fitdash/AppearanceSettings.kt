package com.example.fitdash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.isSystemInDarkTheme
import kotlinx.coroutines.launch

/** Template, light or dark, and colors. Everything on screen follows right away. `short` leaves out the colors and has bigger pictures, for the setup guide. */
@Composable
fun AppearancePicker(short: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { lookStore(context) }
    val now by store.appearance.collectAsState(Appearance(template = Look.now.template))
    val system = isSystemInDarkTheme()
    val locked = now.template.locked
    remember { Wallpaper.apply { read(context) } }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AppTemplate.entries.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { t ->
                    val on = t == now.template
                    Column(Modifier.weight(1f).clip(SmallShape).semantics { selected = on }.clickable(role = Role.RadioButton) { scope.launch { store.setTemplate(t) } }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Box {
                            Preview(palette(now.copy(template = t), system), Modifier.fillMaxWidth().height(if (short) 104.dp else 88.dp).clip(SmallShape).border(if (on) 2.dp else 1.dp, if (on) Focus else Line, SmallShape))
                            if (on) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(22.dp).background(Focus, CircleShape), contentAlignment = Alignment.Center) { Icon24(Ico.Check, null, textOn(Focus), 15.dp) }
                        }
                        Text(t.label, Modifier.padding(top = 5.dp, start = 2.dp), color = Ink, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                        Text(t.detail, Modifier.padding(start = 2.dp, bottom = 3.dp), color = Muted, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Segments(ThemeMode.entries.map { it.label }, now.usedMode.ordinal, enabled = !locked, compact = true) { i -> scope.launch { store.setMode(ThemeMode.entries[i]) } }
        if (!locked && now.usedMode == ThemeMode.SYSTEM) Text("Follows your phone, which is ${if (system) "dark" else "light"} right now. Many phones turn light during the day. Pick Dark to keep FitDash dark.", color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        if (!short) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Colors", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            // Where the colors come from while none are picked
            val own = if (now.template == AppTemplate.MATERIAL_YOU && Wallpaper.there) "Wallpaper" else "Original"
            (listOf(null) + PalettePreset.entries).chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { p ->
                        val on = p == now.palette
                        val shown = palette(now.copy(palette = p, accent = if (p == null) null else now.accent), system)
                        Column(Modifier.weight(1f).clip(SmallShape).background(shown.card).border(if (on) 2.dp else 1.dp, if (on) Focus else Line, SmallShape).semantics { selected = on; contentDescription = "${p?.label ?: own} colors" }
                            .clickable(role = Role.RadioButton) { scope.launch { store.setPalette(p) } }.padding(horizontal = 6.dp, vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { shown.fills.run { listOf(shown.accent, pink, teal, violet, gold, blue) }.distinct().take(5).forEach { Box(Modifier.size(11.dp).background(it, CircleShape)) } }
                            Text(p?.label ?: own, color = shown.ink, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (locked) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon24(Ico.Lock, null, Muted, 15.dp)
            Text(if (now.palette == null) "Faithful dark palette" else "Always dark", color = Muted, fontSize = 13.sp)
        }
    }
}

/** A little dashboard in the template's own colors and shapes. */
@Composable
private fun Preview(p: Palette, modifier: Modifier) = Canvas(modifier) {
    val u = size.width / 148f
    drawRect(p.bg)
    fun bar(x: Float, y: Float, w: Float, h: Float, color: Color, round: Float = h / 2) = drawRoundRect(color, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(round * u))
    val swiss = p.template == AppTemplate.SWISS
    val round = when (p.template) { AppTemplate.GTA6 -> 5f; AppTemplate.LIQUID_GLASS -> 11f; AppTemplate.SWISS -> 3f; AppTemplate.WARM_PAPER -> 8f; AppTemplate.MATERIAL_YOU -> 7f }
    bar(12f, 11f, 40f, if (swiss) 8f else 6f, p.ink, if (swiss) 0f else 3f)
    fun card(y: Float, h: Float, color: Color, share: Float) {
        if (p.glass || p.you) bar(10f, y, 128f, h, p.card, round)
        else {
            bar(10f, y, 128f, h, p.card, round)
            if (!swiss) drawRoundRect(p.line, Offset(10 * u, y * u), Size(128 * u, h * u), CornerRadius(round * u), Stroke(1.dp.toPx()))
        }
        if (swiss) { bar(18f, y + 8, 34f, 9f, p.ink, 0f); bar(18f, y + h - 9, 112f, 3f, p.track, 0f); bar(18f, y + h - 9, 112f * share, 3f, color, 0f) }
        else {
            bar(19f, y + 8, 30f, 5f, color); bar(19f, y + 18, 48f, 4f, p.muted.copy(alpha = 0.7f))
            val at = Offset(108 * u, (y + h / 2 - 9) * u); val ring = Size(18 * u, 18 * u); val pen = 3.4f * u
            if (p.signature) repeat(4) { i -> drawArc(if (i < share * 4) color else p.track, -86f + i * 90, 82f, false, at, ring, style = Stroke(pen)) }
            else { drawArc(p.track, 0f, 360f, false, at, ring, style = Stroke(pen * 0.8f)); drawArc(color, -90f, 360 * share, false, at, ring, style = Stroke(pen * 0.8f, cap = StrokeCap.Round)) }
        }
    }
    card(25f, 33f, p.accent, 0.74f)
    card(64f, 33f, p.fills.teal, 0.5f)
    if (p.you) {
        val y = size.height / u - 19f
        bar(0f, y, 148f, 19f, p.raised, 0f)
        bar(9f, y + 5, 22f, 10f, p.pick)
        repeat(5) { i -> drawCircle(if (i == 0) p.ink else p.muted, 2.4f * u, Offset((20 + i * 27) * u, (y + 10) * u)) }
    }
    // The floating bar is what this template is about
    if (p.glass) {
        val y = size.height / u - 20f
        bar(24f, y, 100f, 14f, if (p.dark) Color(0xD93A3A42) else Color(0xE6FFFFFF))
        drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (p.dark) 0.6f else 1f), if (p.dark) Color(0x26FFFFFF) else Color(0x3310183A)), y * u, (y + 14) * u), Offset(24 * u, y * u), Size(100 * u, 14 * u), CornerRadius(7 * u), style = Stroke(1.dp.toPx()))
        bar(26f, y + 2, 20f, 10f, p.ink.copy(alpha = 0.16f))
        repeat(5) { i -> drawCircle(if (i == 0) p.ink else p.dim, 2.4f * u, Offset((36 + i * 19) * u, (y + 7) * u)) }
    }
}
