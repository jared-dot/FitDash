package com.example.fitdash

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

/*
 * The body on the Muscle Map, on the routines and in the workout log. It's a flat drawing made for FitDash: every line of the text below is one shape, as points on
 * the left half of the body that a curve runs through. The right half is its mirror image. A star makes a point a corner. Shapes next to each other share
 * their points, so there's one line between them, and a touch is answered by the same curves that are drawn. See docs/ANATOMY.md.
 */

/** F is the front, K the back and B both. = is a shape that's whole already, and ~ a fine line inside a muscle. What isn't the name of a muscle isn't trained. */
private const val SHAPES = """
    B|=HEAD|120,11 110,13 102,22 99.5,37 102,51 110,63 120,68 130,63 138,51 140.5,37 138,22 130,13
    F|=NECK|107.5,61* 108,73 105.5,83* 111,90 120,97.5* 129,90 134.5,83* 132,73 132.5,61* 126,67 120,69 114,67
    F|TRAPS|108,73* 104,81 96,87 82,90.5* 94,93.5 106,95.5 120,97.5* 111,90 105.5,83*
    F|CHEST|120,98* 106,95.5 94,93.5 86,94.5* 79.5,106 76,120* 78,133 87,144 101,149 112,147.5 120,142*
    F|FRONT_DELTS|82,90.5* 86,94.5* 79.5,106 76,120* 71,128 62,134.5* 63.5,125 66.5,112 73,99
    F|SIDE_DELTS|82,90.5* 70,89 59,96 53,108 52.5,122 57,135.5* 62,134.5* 63.5,125 66.5,112 73,99
    F|BICEPS|62,134.5* 71,128 76,120* 77.5,133 75,148 69,164 62,180* 56,185 50.5,181* 53,166 57,150
    F|ARM|57,135.5* 62,134.5* 57,150 53,166 50.5,181* 46.5,177* 46,164 49.5,149
    F|FOREARMS|46.5,177* 50.5,181* 56,185 62,180* 62.5,194 57.5,209 47.5,227 39,242* 33.5,243 28,241* 29,226 32,209 38,193
    B|HAND|28,241* 33.5,243 39,242* 42.5,249 46.5,258 46,267 42,267 38.5,261 37.5,270 33,280 26,284 20,277 18,264 21.5,251
    F|ABS|120,142* 112,147.5 101,149* 100,158 99.8,166* 109,168 120,167*
    F|ABS|120,167* 109,168 99.8,166* 99.4,176 100,185* 109,187 120,186*
    F|ABS|120,186* 109,187 100,185* 100.6,195 102.2,204* 110,206 120,205*
    F|ABS|120,205* 110,206 102.2,204* 105,217 110.5,230 120,242*
    F|OBLIQUES|78,133* 87,144 101,149* 100,163 99.4,180 101,198 104.5,215 110.5,230* 98,221 82,212* 84,199 86,184 84.5,169 81,152
    F|QUADS|82,212* 75,230 70,254 71,284 76,312 82.5,332* 88,336 95,329 102,336 107.5,331* 111,318 112,306* 112,286 108,266 100,248 92,230
    F|ADDUCTORS|82,212* 98,221 110.5,230 120,242* 119.4,262 116,286 112,306* 112,286 108,266 100,248 92,230
    F|KNEE|82.5,332* 88,336 95,329 102,336 107.5,331* 108,344 104.5,356* 95,361 85.5,356* 82,344
    F|CALVES|85.5,356* 78.5,369 77,385 80.5,402 86.5,416* 88,398 87,381 89.5,359.5*
    F|CALVES|104.5,356* 112,369 112.5,384 108,402 101.5,416* 103.5,398 104,381 101,359.5*
    F|SHIN|89.5,359.5* 95,361 101,359.5* 104,381 103.5,398 101.5,416* 100.5,427* 94,429 88,427* 86.5,416* 88,398 87,381
    F|FOOT|88,427* 94,429 100.5,427* 102,438 104,449 98,454.5 86,455 77,453 77,446 84,437
    K|=NECK|107.5,61* 108,72 106.5,81* 120,78 133.5,81* 132,72 132.5,61* 126,67 120,69 114,67
    K|TRAPS|120,78* 106.5,81* 102,86 92,90 82,90.5* 92,97 106,107 120,124*
    K|UPPER_BACK|82,90.5* 92,97 106,107 120,124* 120,173* 112,160 103,151 90,145 78,137* 75,126* 77.5,115 79,103
    K|LATS|78,137* 90,145 103,151 112,160 120,173* 112,188 104,204* 95,201 87.5,195* 82,180 78,160
    K|LOWER_BACK|120,173* 112,188 104,204* 101.5,215 103,224* 111,230 120,238*
    K|SIDE|87.5,195* 95,201 104,204* 101.5,215 103,224* 92,217 81,213* 85,205
    K|SIDE_DELTS|82,90.5* 70,89 59,96 53,108 52.5,122 57,135.5* 60.5,124 62,111 69,99
    K|REAR_DELTS|82,90.5* 79,103 77.5,115 75,126* 67,133 57,135.5* 60.5,124 62,111 69,99
    K|TRICEPS|57,135.5* 67,133 75,126* 77.5,136 75.5,148 69.5,164 62,180* 55,186 46.5,178* 46,164 49.5,149
    K|FOREARMS|46.5,178* 55,186 62,180* 62.5,194 57.5,209 47.5,227 39,242* 33.5,243 28,241* 29,226 32,209 38,193
    K|GLUTES|120,238* 111,230 103,224* 92,217 81,213* 73.5,230 70,249 73,268* 85,274.5 101,276 115,270 120,258*
    K|HAMSTRINGS|73,268* 85,274.5 101,276 115,270* 116.5,288 113.5,308 108.5,328 107.5,340* 102,332 95,329 88,332 83.5,340* 77.5,316 72.5,292
    K|KNEEPIT|83.5,340* 88,332 95,329 102,332 107.5,340* 106.5,353* 101,348 95,347 89,348 84.5,353*
    K|CALVES|84.5,353* 89,348 95,347* 95,372 95,398* 91,407* 82,400 77,384 78,368
    K|CALVES|106.5,353* 101,348 95,347* 95,372 95,398* 99.5,407* 108,399 113,383 112.5,368
    K|HEEL|91,407* 95,398* 99.5,407* 101,424 103.5,440 102.5,451 95,454.5 86,452.5 84,443 87.5,427
    F|~|91,236* 97,262 98,292 95,322*
    F|~|80,238* 78,268 81,300 85,322*
    F|~|81.5,155* 90,161 99,160*
    F|~|85,171* 92,176 99,175*
    F|~|57,190* 47,208 37,232*
    K|~|96,278* 96,302 95,326*
    K|~|66,137* 60,152 57,166*
    K|~|73,133* 69,150 60,166*
    K|~|56,192* 46,210 37,232*
    K|~|86,99* 94,112 95,130 84,139*
"""

/** The part of the grid the body takes up. */
const val FIGURE_LEFT = 14f
const val FIGURE_TOP = 7f
const val FIGURE_WIDTH = 212f
const val FIGURE_HEIGHT = 452f

/** One shape. `curve` starts with a point, and every six numbers after it are a cubic curve to the next one. */
class BodyPart(val muscle: Muscle?, val fine: Boolean, val curve: FloatArray) {
    /** The curve as many short lines, for finding out what's under a finger: x, y, x, y. */
    val outline: FloatArray = FloatArray((curve.size - 2) / 6 * STEPS * 2).also { out ->
        var x = curve[0]; var y = curve[1]; var at = 0
        for (i in 2 until curve.size step 6) {
            for (s in 1..STEPS) {
                val t = s / STEPS.toFloat(); val u = 1 - t
                fun on(a: Float, b: Float, c: Float, d: Float) = u * u * u * a + 3 * u * u * t * b + 3 * u * t * t * c + t * t * t * d
                out[at++] = on(x, curve[i], curve[i + 2], curve[i + 4]); out[at++] = on(y, curve[i + 1], curve[i + 3], curve[i + 5])
            }
            x = curve[i + 4]; y = curve[i + 5]
        }
    }
    val left get() = outline.filterIndexed { i, _ -> i % 2 == 0 }.min(); val right get() = outline.filterIndexed { i, _ -> i % 2 == 0 }.max()
    val top get() = outline.filterIndexed { i, _ -> i % 2 == 1 }.min(); val bottom get() = outline.filterIndexed { i, _ -> i % 2 == 1 }.max()

    /** Whether a line from here to the right crosses the edge an odd number of times. */
    fun contains(x: Float, y: Float): Boolean {
        var inside = false
        var j = outline.size - 2
        for (i in outline.indices step 2) {
            val ax = outline[i]; val ay = outline[i + 1]; val bx = outline[j]; val by = outline[j + 1]
            if ((ay > y) != (by > y) && x < (bx - ax) * (y - ay) / (by - ay) + ax) inside = !inside
            j = i
        }
        return inside
    }

    /** How far this point is from the edge. */
    fun away(x: Float, y: Float): Float {
        var least = Float.MAX_VALUE
        var j = outline.size - 2
        for (i in outline.indices step 2) {
            val ax = outline[j]; val ay = outline[j + 1]; val dx = outline[i] - ax; val dy = outline[i + 1] - ay
            val long = dx * dx + dy * dy
            val t = if (long == 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / long).coerceIn(0f, 1f)
            least = minOf(least, hypot(x - ax - t * dx, y - ay - t * dy))
            j = i
        }
        return least
    }

    val path: Path by lazy { Path().apply { moveTo(curve[0], curve[1]); for (i in 2 until curve.size step 6) cubicTo(curve[i], curve[i + 1], curve[i + 2], curve[i + 3], curve[i + 4], curve[i + 5]); if (!fine) close() } }

    private companion object { const val STEPS = 8 }
}

private class Dot(val x: Float, val y: Float, val corner: Boolean)

/** A curve through these points that keeps its direction at each of them, except at the corners. */
private fun through(p: List<Dot>, closed: Boolean): FloatArray {
    val n = p.size
    fun way(i: Int): Pair<Float, Float> { val a = p[(i + n - 1) % n]; val b = p[(i + 1) % n]; val l = hypot(b.x - a.x, b.y - a.y).coerceAtLeast(0.001f); return (b.x - a.x) / l to (b.y - a.y) / l }
    val out = ArrayList<Float>().apply { add(p[0].x); add(p[0].y) }
    for (i in 0 until if (closed) n else n - 1) {
        val a = p[i]; val b = p[(i + 1) % n]
        val k = hypot(b.x - a.x, b.y - a.y) / 3
        var ax = a.x + (b.x - a.x) / 3; var ay = a.y + (b.y - a.y) / 3; var bx = b.x - (b.x - a.x) / 3; var by = b.y - (b.y - a.y) / 3
        if (!a.corner) way(i).let { (x, y) -> ax = a.x + x * k; ay = a.y + y * k }
        if (!b.corner) way((i + 1) % n).let { (x, y) -> bx = b.x - x * k; by = b.y - y * k }
        // Out of a corner, the curve heads for where it's going next
        if (a.corner && !b.corner) { ax = (a.x + bx * 2) / 3; ay = (a.y + by * 2) / 3 } else if (b.corner && !a.corner) { bx = (b.x + ax * 2) / 3; by = (b.y + ay * 2) / 3 }
        listOf(ax, ay, bx, by, b.x, b.y).forEach { out.add(it) }
    }
    return out.toFloatArray()
}

/** Everything on one side of the body, in the order it's drawn. */
class BodySide(val back: Boolean) {
    val parts: List<BodyPart> = SHAPES.lines().map { it.trim().split("|") }.filter { it.size == 3 && it[0] in listOf("B", if (back) "K" else "F") }.flatMap { (_, name, text) ->
        val dots = text.split(" ").map { t -> t.removeSuffix("*").split(",").let { (x, y) -> Dot(x.toFloat(), y.toFloat(), t.endsWith("*")) } }
        val muscle = Muscle.entries.firstOrNull { it.name == name }
        val fine = name == "~"
        listOfNotNull(dots, if (name.startsWith("=")) null else dots.map { Dot(2 * MIDDLE - it.x, it.y, it.corner) }).map { BodyPart(muscle, fine, through(it, !fine)) }
    }
    private val trained = parts.filter { it.muscle != null }
    val muscles: Set<Muscle> = trained.mapNotNull { it.muscle }.toSet()

    /** The muscle under a finger, or the closest one within `reach`, because some are thinner than a finger. */
    fun at(x: Float, y: Float, reach: Float): Muscle? = trained.firstOrNull { it.contains(x, y) }?.muscle ?: trained.map { it to it.away(x, y) }.filter { it.second <= reach }.minByOrNull { it.second }?.first?.muscle

    /** A place well inside a muscle, on the left half of the body. */
    val where: Map<Muscle, Pair<Float, Float>> by lazy { muscles.associateWith { m ->
        val p = trained.filter { it.muscle == m && it.left < MIDDLE - 1 }.maxBy { (it.right - it.left) * (it.bottom - it.top) }
        val steps = (1..15).map { it / 16f }
        steps.flatMap { a -> steps.map { b -> (p.left + (p.right - p.left) * a) to (p.top + (p.bottom - p.top) * b) } }.filter { (x, y) -> p.contains(x, y) }.maxBy { (x, y) -> p.away(x, y) }
    } }

    companion object {
        const val MIDDLE = 120f
        val front by lazy { BodySide(false) }
        val rear by lazy { BodySide(true) }
        fun of(back: Boolean) = if (back) rear else front
    }
}

/** What the body is drawn in: its lines, muscles without sets, and what nobody trains, such as hands and knees. */
class FigureTones(val line: Color, val muscle: Color, val rest: Color)
/** One color over another, a share of the way there, so it fits every look, light or dark. */
val figureTones: FigureTones get() = Look.now.let { p -> FigureTones(lerp(p.card, p.ink, if (p.dark) 0.94f else 0.88f), lerp(p.card, p.ink, if (p.dark) 0.34f else 0.20f), lerp(p.card, p.ink, if (p.dark) 0.17f else 0.08f)) }

/** Puts the grid of the drawing onto the canvas. */
private inline fun DrawScope.onGrid(crossinline draw: DrawScope.() -> Unit) { val k = size.height / FIGURE_HEIGHT; withTransform({ scale(k, k, androidx.compose.ui.geometry.Offset.Zero); translate(-FIGURE_LEFT, -FIGURE_TOP) }) { draw() } }

/**
 * One side of the body, with every muscle on it to tap. `colors` are the ones that aren't gray. With one `chosen`, the others step back. `words` is what a screen
 * reader says for a muscle. It's as wide as its height asks for.
 */
@Composable
fun BodyFigure(back: Boolean, colors: Map<Muscle, Color>, chosen: Muscle?, words: (Muscle) -> String, modifier: Modifier = Modifier, pick: (Muscle) -> Unit) {
    val side = BodySide.of(back)
    val latest by rememberUpdatedState(pick)
    val tones = figureTones
    val faded by animateFloatAsState(if (chosen != null && chosen in side.muscles) 0.62f else 0f, tween(200), label = "others")
    val fills = Muscle.entries.associateWith { m -> animateColorAsState(colors[m] ?: tones.muscle, tween(260), label = m.label) }
    val ground = CardBg; val ink = Ink
    BoxWithConstraints(modifier.aspectRatio(FIGURE_WIDTH / FIGURE_HEIGHT).testTag("body").pointerInput(side) {
        // Whatever size it's drawn in, a tap is turned back into a place on the grid
        detectTapGestures { p -> val k = FIGURE_HEIGHT / size.height; side.at(p.x * k + FIGURE_LEFT, p.y * k + FIGURE_TOP, 14.dp.toPx() * k)?.let { latest(it) } }
    }) {
        Canvas(Modifier.matchParentSize()) {
            onGrid {
                val pen = Stroke(2.3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val fine = Stroke(1.3f, cap = StrokeCap.Round)
                fun quiet(c: Color) = lerp(c, ground, faded)
                side.parts.forEach { p ->
                    if (p.fine) drawPath(p.path, quiet(tones.line).copy(alpha = 0.32f), style = fine)
                    else { drawPath(p.path, quiet(p.muscle?.let { fills.getValue(it).value } ?: tones.rest)); drawPath(p.path, quiet(tones.line), style = pen) }
                }
                // On top of its neighbors, so its line is whole
                if (chosen != null && faded > 0f) side.parts.filter { it.muscle == chosen }.let { mine -> mine.forEach { drawPath(it.path, fills.getValue(chosen).value) }; mine.forEach { drawPath(it.path, ink, style = Stroke(3.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
            }
        }
        // For screen readers, which go from one muscle to the next instead of tapping a place
        val unit = maxHeight / FIGURE_HEIGHT
        side.where.forEach { (m, at) ->
            Box(Modifier.offset(unit * (at.first - FIGURE_LEFT) - 14.dp, unit * (at.second - FIGURE_TOP) - 14.dp).size(28.dp).semantics { contentDescription = words(m); role = Role.Button; selected = m == chosen; onClick("Show ${m.label}") { latest(m); true } })
        }
    }
}

/** One side as a small picture, without the lines inside. The gaps between the shapes are the color behind it. */
@Composable
fun MiniSide(back: Boolean, colors: Map<Muscle, Color>, height: Dp, modifier: Modifier = Modifier) {
    val side = BodySide.of(back)
    val tones = figureTones
    val gap = CardBg
    Canvas(modifier.size(height * (FIGURE_WIDTH / FIGURE_HEIGHT), height)) {
        onGrid {
            val pen = Stroke((3.2f * 90.dp.toPx() / size.height).coerceIn(2.2f, 5f), join = StrokeJoin.Round)
            side.parts.forEach { p -> if (!p.fine) { drawPath(p.path, p.muscle?.let { colors[it] } ?: if (p.muscle == null) tones.rest else tones.muscle); drawPath(p.path, gap, style = pen) } }
        }
    }
}

/** Front and back next to each other: which muscles a workout is for, at a glance. */
@Composable
fun MiniBody(colors: Map<Muscle, Color>, height: Dp, modifier: Modifier = Modifier) {
    val said = if (colors.isEmpty()) "No muscles yet" else "Works ${colors.keys.joinToString { it.label.lowercase() }}"
    Row(modifier.semantics { contentDescription = said }, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) { MiniSide(false, colors, height); MiniSide(true, colors, height) }
}

/** What a workout is for in the accent, and what helps along in a softer one. `sets` counts for each muscle, a helping one with less. */
fun workColors(sets: Map<Muscle, Double>): Map<Muscle, Color> {
    val most = sets.values.maxOrNull()?.takeIf { it > 0 } ?: return emptyMap()
    val quiet = figureTones.muscle; val full = fillOf(Accent)
    return sets.filterValues { it > 0 }.mapValues { (_, n) -> if (n >= most * 0.5) full else lerp(quiet, full, 0.5f) }
}

/**
 * Gray without sets, soft blue under the target, teal on it and coral over it. They mean something, so like warnings they stay the same in every palette. The sign
 * next to each word says the same without color. `fill` is for areas, which can be softer than text.
 */
fun volumeColor(s: VolumeState, fill: Boolean = false): Color = Look.now.dark.let { dark -> when (s) {
    VolumeState.NONE -> Muted
    VolumeState.UNDER -> if (dark) Color(0xFF86B6F2) else if (fill) Color(0xFF8DBAEE) else Color(0xFF2A66AB)
    VolumeState.IN -> if (dark) Color(0xFF4FCFB0) else if (fill) Color(0xFF55C6A9) else Color(0xFF0B7A62)
    VolumeState.OVER -> if (dark) Color(0xFFFF9670) else if (fill) Color(0xFFFFA07C) else Color(0xFFB4451F)
} }
fun volumeColors(sets: Map<Muscle, Double>, rules: VolumeRules): Map<Muscle, Color> = sets.mapValues { volumeState(it.value, rules) }.filterValues { it != VolumeState.NONE }.mapValues { volumeColor(it.value, fill = true) }

/** Which muscles are meant, by the names in an anatomy book. */
val Muscle.anatomy: String get() = when (this) {
    Muscle.CHEST -> "Pectoralis major"; Muscle.FRONT_DELTS -> "Front part of the deltoid"; Muscle.SIDE_DELTS -> "Middle part of the deltoid"; Muscle.REAR_DELTS -> "Back part of the deltoid"
    Muscle.BICEPS -> "Biceps brachii, brachialis and coracobrachialis"; Muscle.TRICEPS -> "Triceps brachii and anconeus"; Muscle.FOREARMS -> "Brachioradialis, and what bends and stretches your wrist and fingers"
    Muscle.ABS -> "Rectus abdominis"; Muscle.OBLIQUES -> "External and internal obliques"; Muscle.TRAPS -> "Upper part of the trapezius"; Muscle.UPPER_BACK -> "Middle and lower trapezius, rhomboids, infraspinatus and teres"
    Muscle.LATS -> "Latissimus dorsi"; Muscle.LOWER_BACK -> "Erector spinae"; Muscle.GLUTES -> "Gluteus maximus, medius and minimus"; Muscle.QUADS -> "Rectus femoris and the three vastus muscles"
    Muscle.HAMSTRINGS -> "Biceps femoris, semitendinosus and semimembranosus"; Muscle.ADDUCTORS -> "Adductors, gracilis and pectineus"; Muscle.CALVES -> "Gastrocnemius and soleus"
}
