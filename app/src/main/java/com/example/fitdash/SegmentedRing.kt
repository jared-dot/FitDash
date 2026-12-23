package com.example.fitdash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

enum class Glyph { Heart, Bolt, Eye, Flame, Scale }

/** progress counts filled segments, out of `segments`. `alert` tints the icon and adds a "!" badge. */
@Composable
fun SegmentedRing(progress: Float, color: Color, glyph: Glyph, label: String, alert: Boolean = false, segments: Int = 4) {
    Canvas(Modifier.size(88.dp).semantics {
        contentDescription = "$label, ${"%.1f".format(progress)} of $segments segments"
    }) { ring(progress, color, glyph, alert, if (alert) color else Color.White, Track, CardBg, segments) }
}

/** Shared by the dashboard and the widgets. `around` is what shows between the badge and the ring, or null to cut it out. */
fun DrawScope.ring(progress: Float, color: Color, glyph: Glyph, alert: Boolean, ink: Color, track: Color, around: Color?, segments: Int = 4) {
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
        Glyph.Eye -> {
            p.moveTo(x(21f), x(34f))
            p.quadraticTo(x(34f), x(19f), x(47f), x(34f))
            p.quadraticTo(x(34f), x(49f), x(21f), x(34f))
            drawPath(p, ink, style = Stroke(x(2.5f)))
            drawCircle(ink, x(4f), center)
        }
    }
    // The attention badge sits on the ring's top right
    if (alert) {
        val r = size.width * 0.135f
        val c = Offset(size.width - r, r)
        if (around != null) drawCircle(around, r * 1.22f, c) else drawCircle(Color.Black, r * 1.22f, c, blendMode = BlendMode.Clear)
        drawCircle(color, r, c)
        drawLine(Bg, Offset(c.x, c.y - r * 0.55f), Offset(c.x, c.y + r * 0.08f), r * 0.3f, StrokeCap.Round)
        drawCircle(Bg, r * 0.17f, Offset(c.x, c.y + r * 0.52f))
    }
}
