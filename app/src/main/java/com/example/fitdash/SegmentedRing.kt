package com.example.fitdash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

enum class Glyph { Heart, Bolt, Eye }

/** progress is 0..4: whole numbers are filled segments. */
@Composable
fun SegmentedRing(progress: Float, color: Color, glyph: Glyph, label: String) {
    Canvas(Modifier.size(68.dp).semantics {
        contentDescription = "$label, ${"%.1f".format(progress)} of 4 segments"
    }) {
        val w = 6.dp.toPx()
        val arc = Size(size.width - w, size.height - w)
        val origin = Offset(w / 2, w / 2)
        repeat(4) { i ->
            val start = -90f + i * 90f + 4f
            drawArc(Color(0xFF3A3A40), start, 82f, false, origin, arc, style = Stroke(w))
            val fill = (progress - i).coerceIn(0f, 1f)
            if (fill > 0f) drawArc(color, start, 82f * fill, false, origin, arc, style = Stroke(w))
        }
        val u = size.width / 68f
        fun x(v: Float) = v * u
        val p = Path()
        when (glyph) {
            Glyph.Heart -> {
                p.moveTo(x(34f), x(45f))
                p.cubicTo(x(16f), x(33f), x(23f), x(19f), x(34f), x(28f))
                p.cubicTo(x(45f), x(19f), x(52f), x(33f), x(34f), x(45f))
                drawPath(p, Color.White)
            }
            Glyph.Bolt -> {
                p.moveTo(x(37f), x(20f)); p.lineTo(x(24f), x(37f)); p.lineTo(x(33f), x(37f))
                p.lineTo(x(31f), x(48f)); p.lineTo(x(44f), x(31f)); p.lineTo(x(35f), x(31f))
                p.close()
                drawPath(p, Color.White)
            }
            Glyph.Eye -> {
                p.moveTo(x(21f), x(34f))
                p.quadraticTo(x(34f), x(19f), x(47f), x(34f))
                p.quadraticTo(x(34f), x(49f), x(21f), x(34f))
                drawPath(p, Color.White, style = Stroke(x(2.5f)))
                drawCircle(Color.White, x(4f), center)
            }
        }
    }
}
