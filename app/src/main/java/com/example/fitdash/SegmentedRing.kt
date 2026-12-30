package com.example.fitdash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

enum class Glyph { Heart, Bolt, Eye, Flame, Scale, Drop, Clock, Leaf }

/** `reached` counts filled segments, out of `segments`. `words` replaces those numbers when it's read out. `mark` tints the icon and adds a badge. */
@Composable
fun SegmentedRing(reached: Float, color: Color, glyph: Glyph, label: String, mark: Mark? = null, segments: Int = 4, words: String? = null) {
    val said = Modifier.semantics { contentDescription = "$label, ${words ?: "${"%.1f".format(reached)} of $segments segments"}" }
    val p = Look.now
    val progress = smooth(reached)
    val ink = if (mark != null) color else p.ink
    val fill = fillOf(color)
    when (p.template) {
        AppTemplate.GTA6 -> Canvas(said.size(88.dp)) { ring(progress, color, glyph, mark, ink, p.track, p.card, segments) }
        AppTemplate.LIQUID_GLASS -> Canvas(said.size(80.dp)) { closedRing(progress / segments, fill, glyph, mark, ink, p.ink.copy(alpha = if (p.dark) 0.11f else 0.08f), null, 0.105f, p.bg) }
        AppTemplate.MATERIAL_YOU -> Canvas(said.size(76.dp)) { closedRing(progress / segments, fill, glyph, mark, ink, p.track, p.card, 0.095f, p.card) }
        AppTemplate.WARM_PAPER -> Canvas(said.size(76.dp)) { closedRing(progress / segments, fill, glyph, mark, ink, p.track, p.card, 0.07f, p.card) }
        // A number here, and a wide bar along the bottom of the card
        AppTemplate.SWISS -> Text(if (segments == 4) "${(progress / segments * 100).roundToInt().coerceIn(0, 999)}%" else "%.1f / $segments".format(progress), said, color = if (mark != null) color else p.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

/** The same without words and badges, for the row of small ones at the top of the dashboard. `reached` is 1 when the goal is. */
@Composable
fun SmallRing(reached: Float, color: Color, glyph: Glyph) {
    val p = Look.now
    val share = smooth(reached)
    val fill = fillOf(color)
    when (p.template) {
        AppTemplate.GTA6 -> Canvas(Modifier.size(42.dp)) { ring(share * 4, color, glyph, null, p.ink, p.track, p.card) }
        AppTemplate.LIQUID_GLASS -> Canvas(Modifier.size(40.dp)) { closedRing(share, fill, glyph, null, p.ink, p.ink.copy(alpha = if (p.dark) 0.11f else 0.08f), null, 0.105f, p.bg) }
        AppTemplate.MATERIAL_YOU -> Canvas(Modifier.size(40.dp)) { closedRing(share, fill, glyph, null, p.ink, p.track, p.card, 0.10f, p.card) }
        AppTemplate.WARM_PAPER -> Canvas(Modifier.size(40.dp)) { closedRing(share, fill, glyph, null, p.ink, p.track, p.card, 0.08f, p.card) }
        AppTemplate.SWISS -> Canvas(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(5.dp)) {
            drawRect(p.track)
            drawRect(fill, size = Size(size.width * share.coerceIn(0f, 1f), size.height))
        }
    }
}

/** One unbroken ring with round ends that fills up once. */
private fun DrawScope.closedRing(share: Float, color: Color, glyph: Glyph, mark: Mark?, ink: Color, track: Color, around: Color?, width: Float, ground: Color) {
    val w = size.width * width
    val arc = Size(size.width - w, size.height - w)
    val origin = Offset(w / 2, w / 2)
    // The badge is cut out of the ring, so what's behind the glass shows between them
    val whole = Rect(Offset.Zero, size)
    if (around == null && mark != null) drawContext.canvas.saveLayer(whole, Paint())
    drawArc(track, 0f, 360f, false, origin, arc, style = Stroke(w))
    val fill = share.coerceIn(0f, 1f)
    if (fill > 0f) drawArc(color, -90f, 360f * fill, false, origin, arc, style = Stroke(w, cap = StrokeCap.Round))
    symbol(glyph, ink)
    if (mark != null) badge(mark, color, around, ground)
    if (around == null && mark != null) drawContext.canvas.restore()
}

/** The segmented ring of the signature look, on the dashboard and on every widget. `around` is what shows between the badge and the ring, or null to cut it out. */
fun DrawScope.ring(progress: Float, color: Color, glyph: Glyph, mark: Mark?, ink: Color, track: Color, around: Color?, segments: Int = 4) {
    val w = size.width * 0.092f
    val arc = Size(size.width - w, size.height - w)
    val origin = Offset(w / 2, w / 2)
    val sweep = 360f / segments - 8f
    repeat(segments) { i ->
        val start = -90f + i * 360f / segments + 4f
        drawArc(track, start, sweep, false, origin, arc, style = Stroke(w))
        val fill = (progress - i).coerceIn(0f, 1f)
        if (fill > 0f) drawArc(color, start, sweep * fill, false, origin, arc, style = Stroke(w))
    }
    symbol(glyph, ink)
    if (mark != null) badge(mark, color, around, Night.bg)
}

private fun DrawScope.symbol(glyph: Glyph, ink: Color) {
    val u = size.width / 68f
    fun x(v: Float) = v * u
    val p = Path()
    when (glyph) {
        Glyph.Heart -> {
            p.moveTo(x(34f), x(45f))
            p.cubicTo(x(16f), x(33f), x(23f), x(19f), x(34f), x(28f))
            p.cubicTo(x(45f), x(19f), x(52f), x(33f), x(34f), x(45f))
            drawPath(p, ink)
        }
        Glyph.Bolt -> {
            p.moveTo(x(37f), x(20f)); p.lineTo(x(24f), x(37f)); p.lineTo(x(33f), x(37f))
            p.lineTo(x(31f), x(48f)); p.lineTo(x(44f), x(31f)); p.lineTo(x(35f), x(31f))
            p.close()
            drawPath(p, ink)
        }
        Glyph.Flame -> {
            p.moveTo(x(35f), x(19f))
            p.cubicTo(x(36f), x(27f), x(46f), x(30f), x(45f), x(39f))
            p.cubicTo(x(44f), x(46f), x(39f), x(49f), x(34f), x(49f))
            p.cubicTo(x(28f), x(49f), x(23f), x(45f), x(23f), x(38f))
            p.cubicTo(x(23f), x(33f), x(26f), x(31f), x(27f), x(27f))
            p.cubicTo(x(30f), x(29f), x(31f), x(31f), x(31f), x(33f))
            p.cubicTo(x(34f), x(29f), x(35f), x(24f), x(35f), x(19f))
            p.close()
            drawPath(p, ink)
        }
        Glyph.Scale -> {
            val line = Stroke(x(2.5f))
            drawRoundRect(ink, Offset(x(21f), x(21f)), Size(x(26f), x(26f)), CornerRadius(x(6f)), line)
            drawArc(ink, 180f, 180f, true, Offset(x(27f), x(26f)), Size(x(14f), x(14f)), style = line)
        }
        Glyph.Drop -> {
            p.moveTo(x(34f), x(20f))
            p.cubicTo(x(34f), x(20f), x(24f), x(31f), x(24f), x(38f))
            p.cubicTo(x(24f), x(44f), x(28f), x(48f), x(34f), x(48f))
            p.cubicTo(x(40f), x(48f), x(44f), x(44f), x(44f), x(38f))
            p.cubicTo(x(44f), x(31f), x(34f), x(20f), x(34f), x(20f))
            p.close()
            drawPath(p, ink)
        }
        Glyph.Clock -> {
            drawCircle(ink, x(13f), center, style = Stroke(x(2.5f)))
            p.moveTo(x(34f), x(27f)); p.lineTo(x(34f), x(34f)); p.lineTo(x(39f), x(37f))
            drawPath(p, ink, style = Stroke(x(2.5f)))
        }
        Glyph.Leaf -> {
            p.moveTo(x(23f), x(46f))
            p.cubicTo(x(20f), x(28f), x(32f), x(21f), x(46f), x(22f))
            p.cubicTo(x(47f), x(37f), x(38f), x(47f), x(26f), x(42f))
            drawPath(p, ink, style = Stroke(x(2.5f)))
            drawLine(ink, Offset(x(24f), x(46f)), Offset(x(38f), x(30f)), x(2.5f))
        }
        Glyph.Eye -> {
            p.moveTo(x(21f), x(34f))
            p.quadraticTo(x(34f), x(19f), x(47f), x(34f))
            p.quadraticTo(x(34f), x(49f), x(21f), x(34f))
            drawPath(p, ink, style = Stroke(x(2.5f)))
            drawCircle(ink, x(4f), center)
        }
    }
}

/** Sits on the ring's top right. An alarm is solid with a "!", and a heads-up is a quiet outline. `ground` is what a quiet one is filled with. */
private fun DrawScope.badge(mark: Mark, color: Color, around: Color?, ground: Color) {
    val r = size.width * 0.135f
    val c = Offset(size.width - r, r)
    if (around != null) drawCircle(around, r * 1.22f, c) else drawCircle(Color.Black, r * 1.22f, c, blendMode = BlendMode.Clear)
    fun at(dx: Float, dy: Float) = Offset(c.x + r * dx, c.y + r * dy)
    if (mark == Mark.ALARM) {
        drawCircle(color, r, c)
        drawLine(textOn(color), at(0f, -0.55f), at(0f, 0.08f), r * 0.3f, StrokeCap.Round)
        drawCircle(textOn(color), r * 0.17f, at(0f, 0.52f))
    } else {
        drawCircle(lerp(ground, color, 0.2f), r, c)
        val pen = Stroke(r * 0.15f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(points: List<Offset>) = drawPath(Path().apply { moveTo(points[0].x, points[0].y); points.drop(1).forEach { lineTo(it.x, it.y) } }, color, style = pen)
        // The clock's face is the badge itself
        drawCircle(color, r * 0.92f, c, style = Stroke(r * 0.13f))
        if (mark == Mark.CLOCK) line(listOf(at(0f, -0.46f), at(0f, 0f), at(0.32f, 0.2f)))
        else { line(listOf(at(-0.48f, 0.28f), at(-0.14f, -0.08f), at(0.1f, 0.16f), at(0.46f, -0.26f))); line(listOf(at(0.16f, -0.28f), at(0.46f, -0.26f), at(0.46f, 0.04f))) }
    }
}
