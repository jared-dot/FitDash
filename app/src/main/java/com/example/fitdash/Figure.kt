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
 * The body on the Muscle Map, on the routines and in the workout log. It's a flat drawing made for FitDash: a few large plates with one clean line around each, and
 * nothing inside them. Every line of the text below is one shape, as points on the left half of the body that a curve runs through. The right half is its mirror
 * image. A star makes a point a corner. They're drawn from the top of the list down, so a later one lies over its neighbors, and a touch is answered by the same
 * curves that are drawn. See docs/ANATOMY.md.
 */

/**
 * F is the front, K the back and B both. = is a shape that's whole already. What isn't the name of a muscle isn't trained. A plate can stand for two muscles, such as
 * the one cap on each shoulder: it takes the color of the one that got more work.
 */
private const val SHAPES = """
    B|=EAR|101.5,34* 97.6,31.5 97,38 99.4,45 102.8,46.5*
    B|=EAR|138.5,34* 142.4,31.5 143,38 140.6,45 137.2,46.5*
    F|=PELVIS|87,196* 104,196 120,196 136,196 153,196* 149,214 137,236 120,250* 103,236 91,214
    B|LEG|84,320* 95,316 107.5,318* 106.5,330 106.5,341 107,354 104.5,372 99.5,394 95,412 93.5,427* 96.5,437 97,447 92,452.5 82,455.5 70,455.5 63.5,452.5 62.5,446.5 68,440 75.5,434 79.5,426* 79.5,410 77.5,392 75.5,372 78,354 84.5,341 84,330
    F|TRAPS|105.5,62* 102.5,72 94,80 79,85.5* 92,90 106,92*
    B|=NECK|105.8,50* 105.8,64 105,90* 120,98 135,90* 134.2,64 134.2,50*
    B|=HEAD|120,9 110,10.6 103.4,16.5 101.4,28 102,44 104.6,54 111.5,61.5 120,64.5 128.5,61.5 135.4,54 138,44 138.6,28 136.6,16.5 130,10.6
    F|OBLIQUES|77,112* 88,126 102,132* 102,150 102.5,176 107,205* 98,203 87,197* 89,182 89,166 85,146 80,128
    F|ABS|120,130* 112,131.5 103,134.5 101.6,143 101.8,152* 111,153.5 120,152.5*
    F|ABS|120,152.5* 111,153.5 101.8,152* 101.9,164 102.8,176* 111,177.5 120,176.5*
    F|ABS|120,176.5* 111,177.5 102.8,176* 104.4,197 111.5,216 120,226.5*
    F|CHEST|120,99* 117.5,91.5 108,88.5 92,86.5* 82,97 76,111* 77.5,124 87,133.5 102,136 114.5,133.5 120,125*
    F|QUADS+ADDUCTORS|87,197* 96.5,208 107,229 119.6,251* 116.5,275 111.5,301 107.5,320* 103.5,336 95,329 88.5,334.5 84,324* 76.5,303 71.5,277 71.5,248 77.5,220
    F|CALVES|84.5,343* 89.5,350.5 96,353 102.5,349 106.5,341* 107,354 104.5,372 99.5,394 95,412 93.5,427* 86.5,430 79.5,426* 79.5,410 77.5,392 75.5,372 78,354
    B|HAND|27,236* 34,239.5 41,239* 45.5,245 49.5,253 50,261.5 46.5,263 43,256* 42.5,266 39,276.5 33,282 27.5,278.5 24.5,267 24,251
    B|FOREARMS|41,172* 51,176 60.5,173* 61.5,187 56.5,206 48,224 41,239* 34,239.5 27,236* 28.5,220 31,203 35,186
    F|BICEPS|48,122* 60,112 76,108* 78.5,126 75.5,146 68,163 60.5,173* 51,178.5 41,172* 40,155 43,137
    K|TRICEPS|48,122* 60,112 76,108* 78.5,126 75.5,146 68,163 60.5,173* 56,178.5 51,169* 45.5,178 41,172* 40,155 43,137
    F|FRONT_DELTS+SIDE_DELTS|94,86* 80,82 65,84.5 53,95 47,110 47.5,126* 56,121.5 66,117.5 76.5,111* 82,98
    K|OBLIQUES|83,166* 92,184 105,196* 105,209 92,212 80.5,208* 85.5,194
    K|HAMSTRINGS|80.5,208* 75,227 71.5,248 71.5,277 76.5,303 84,324* 89.5,332 94,315* 100,333.5 107.5,320* 111.5,301 116.5,275 119.6,252* 116,236 100,222
    K|=LOWER_BACK|116,140* 113.5,168 108.5,186 102.5,200* 104,210 112,216 120,222* 128,216 136,210 137.5,200* 131.5,186 126.5,168 124,140*
    K|LATS|80,85* 93,102 108,128 116,147* 113.5,168 108.5,186 103.5,200* 92,185 83,165 78,140 76,110*
    K|=TRAPS+UPPER_BACK|105.8,60* 112,67.5 120,70 128,67.5 134.2,60* 136,73 146,80.5 161,85.5* 147,103 131,131 123.5,151 120,154.5 116.5,151 109,131 93,103 79,85.5* 94,80.5 104,73
    K|REAR_DELTS|94,86* 80,82 65,84.5 53,95 47,110 47.5,126* 56,121.5 66,117.5 76.5,111* 84,99
    K|GLUTES|120,220* 115,211.5 104,207.5 92,210 82.5,218 78,233 80,249 89,258.5 104,261 116,258 120,250*
    K|CALVES|84,346* 89.5,350.5 96,349 102,350.5 107.5,344* 110,358 108.5,376 102.5,393* 97,397 92.5,382* 88,395 81.5,391* 76,376 76.5,360
"""

/** The part of the grid the body takes up. */
const val FIGURE_LEFT = 5f
const val FIGURE_TOP = 7f
const val FIGURE_WIDTH = 230f
const val FIGURE_HEIGHT = 452f

/** One shape. `curve` starts with a point, and every six numbers after it are a cubic curve to the next one. */
class BodyPart(val muscles: List<Muscle>, val curve: FloatArray) {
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

    val path: Path by lazy { Path().apply { moveTo(curve[0], curve[1]); for (i in 2 until curve.size step 6) cubicTo(curve[i], curve[i + 1], curve[i + 2], curve[i + 3], curve[i + 4], curve[i + 5]); close() } }

    private companion object { const val STEPS = 8 }
}

private class Dot(val x: Float, val y: Float, val corner: Boolean)

/** A curve through these points that keeps its direction at each of them, except at the corners. */
private fun through(p: List<Dot>): FloatArray {
    val n = p.size
    fun way(i: Int): Pair<Float, Float> { val a = p[(i + n - 1) % n]; val b = p[(i + 1) % n]; val l = hypot(b.x - a.x, b.y - a.y).coerceAtLeast(0.001f); return (b.x - a.x) / l to (b.y - a.y) / l }
    val out = ArrayList<Float>().apply { add(p[0].x); add(p[0].y) }
    for (i in 0 until n) {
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
        val muscles = name.removePrefix("=").split("+").mapNotNull { m -> Muscle.entries.firstOrNull { it.name == m } }
        listOfNotNull(dots, if (name.startsWith("=")) null else dots.map { Dot(2 * MIDDLE - it.x, it.y, it.corner) }).map { BodyPart(muscles, through(it)) }
    }
    private val trained = parts.filter { it.muscles.isNotEmpty() }
    /** Which muscles share a shape. Most have one to themselves. */
    val plates: List<List<Muscle>> = trained.map { it.muscles }.distinct()
    val muscles: Set<Muscle> = plates.flatten().toSet()

    /**
     * The plate under a finger. The one on top wins, and next to all of them it's the closest one within `reach`, or with its box around the finger. So a narrow
     * muscle is as easy to hit as a wide one.
     */
    fun at(x: Float, y: Float, reach: Float): List<Muscle>? = (trained.lastOrNull { it.contains(x, y) }
        ?: trained.map { it to it.away(x, y) }.filter { (p, d) -> d <= reach || (x in p.left..p.right && y in p.top..p.bottom) }.minByOrNull { it.second }?.first)?.muscles

    /** A place well inside each plate, on the left half of the body and with nothing lying over it. */
    val where: Map<List<Muscle>, Pair<Float, Float>> by lazy { plates.associateWith { m ->
        val p = trained.filter { it.muscles == m && it.left < MIDDLE - 1 }.maxBy { (it.right - it.left) * (it.bottom - it.top) }
        val steps = (1..15).map { it / 16f }
        steps.flatMap { a -> steps.map { b -> (p.left + (p.right - p.left) * a) to (p.top + (p.bottom - p.top) * b) } }.filter { (x, y) -> p.contains(x, y) && at(x, y, 0f) == m }.maxBy { (x, y) -> p.away(x, y) }
    } }

    companion object {
        const val MIDDLE = 120f
        val front by lazy { BodySide(false) }
        val rear by lazy { BodySide(true) }
        fun of(back: Boolean) = if (back) rear else front
    }
}

/** What the body is drawn in: its lines, the lines of what stepped back, muscles without sets, and what nobody trains, such as hands and knees. */
class FigureTones(val line: Color, val dim: Color, val muscle: Color, val rest: Color)
/** Charcoal plates with light lines in the dark looks. In the light ones, the same steps between the card and the ink. */
val figureTones: FigureTones get() = Look.now.let { p ->
    if (p.dark) FigureTones(Color(0xFFE0E4EC).copy(alpha = 0.85f), Color(0xFF4A4F5A), Color(0xFF2C2F36), lerp(p.card.copy(alpha = 1f), Color.Black, 0.45f))
    else FigureTones(lerp(p.card, p.ink, 0.85f), lerp(p.card, p.ink, 0.34f), lerp(p.card, p.ink, 0.17f), lerp(p.card, p.ink, 0.05f)) }

/** The names of a plate's muscles together: "Front & Side Delts". */
val List<Muscle>.label: String get() = if (size < 2) firstOrNull()?.label.orEmpty() else { val a = first().label; val b = last().label; if (a.substringAfterLast(' ') == b.substringAfterLast(' ')) "${a.substringBeforeLast(' ')} & $b" else "$a & $b" }

/** What a tap on a plate means: the muscle that's chosen already, so it's let go again, or the one of them that got the most work. */
fun List<Muscle>.toPick(chosen: Muscle?, colors: Map<Muscle, Color>): Muscle = chosen?.takeIf { it in this } ?: colors.keys.firstOrNull { it in this } ?: first()

/** Puts the grid of the drawing onto the canvas. */
private inline fun DrawScope.onGrid(crossinline draw: DrawScope.() -> Unit) { val k = size.height / FIGURE_HEIGHT; withTransform({ scale(k, k, androidx.compose.ui.geometry.Offset.Zero); translate(-FIGURE_LEFT, -FIGURE_TOP) }) { draw() } }

/**
 * One side of the body, with every muscle on it to tap. `colors` are the ones that aren't gray, the ones that got the most work first, because where two share a plate
 * the first one colors it. The ones in `light` are only tinted, with a bright line around them. With one `chosen`, the others step back. `words` is what a screen reader
 * says for a plate. It's as wide as its height asks for.
 */
@Composable
fun BodyFigure(back: Boolean, colors: Map<Muscle, Color>, chosen: Muscle?, words: (List<Muscle>) -> String, modifier: Modifier = Modifier, light: Set<Muscle> = emptySet(), pick: (List<Muscle>) -> Unit) {
    val side = BodySide.of(back)
    val latest by rememberUpdatedState(pick)
    val tones = figureTones
    val faded by animateFloatAsState(if (chosen != null && chosen in side.muscles) 1f else 0f, tween(200), label = "others")
    val fills = side.plates.associateWith { p -> colors.keys.firstOrNull { it in p }.let { m -> animateColorAsState(if (m == null) tones.muscle else if (m in light) lerp(tones.muscle, colors.getValue(m), 0.25f) else colors.getValue(m), tween(260), label = p.label) } }
    val ground = CardBg; val ink = Ink
    BoxWithConstraints(modifier.aspectRatio(FIGURE_WIDTH / FIGURE_HEIGHT).testTag("body").pointerInput(side) {
        // Whatever size it's drawn in, a tap is turned back into a place on the grid
        detectTapGestures { p -> val k = FIGURE_HEIGHT / size.height; side.at(p.x * k + FIGURE_LEFT, p.y * k + FIGURE_TOP, 14.dp.toPx() * k)?.let { latest(it) } }
    }) {
        Canvas(Modifier.matchParentSize()) {
            onGrid {
                val pen = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                side.parts.forEach { p ->
                    drawPath(p.path, if (p.muscles.isEmpty()) tones.rest else lerp(fills.getValue(p.muscles).value, ground.copy(alpha = 1f), faded * 0.5f)); drawPath(p.path, lerp(tones.line, tones.dim, faded), style = pen)
                }
                // Lightly tinted ones get their line from their own color, on top, so it isn't cut by a neighbor's
                side.parts.filter { p -> colors.keys.firstOrNull { it in p.muscles } in light }.forEach { p -> drawPath(p.path, lerp(colors.getValue(colors.keys.first { it in p.muscles }), tones.dim, faded * 0.6f), style = pen) }
                if (chosen != null && faded > 0f) side.parts.filter { chosen in it.muscles }.let { mine -> mine.forEach { drawPath(it.path, fills.getValue(it.muscles).value) }; mine.forEach { drawPath(it.path, ink, style = Stroke(3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
            }
        }
        // For screen readers, which go from one muscle to the next instead of tapping a place
        val unit = maxHeight / FIGURE_HEIGHT
        side.where.forEach { (m, at) ->
            Box(Modifier.offset(unit * (at.first - FIGURE_LEFT) - 14.dp, unit * (at.second - FIGURE_TOP) - 14.dp).size(28.dp).semantics { contentDescription = words(m); role = Role.Button; selected = chosen in m; onClick("Show ${m.label}") { latest(m); true } })
        }
    }
}

/** One side as a small picture. The gaps between the shapes are the color behind it. */
@Composable
fun MiniSide(back: Boolean, colors: Map<Muscle, Color>, height: Dp, modifier: Modifier = Modifier) {
    val side = BodySide.of(back)
    val tones = figureTones
    val gap = CardBg.copy(alpha = 1f)
    // Without lines, charcoal would drown in a dark card, so the small one is a step brighter
    val plain = lerp(tones.muscle, Ink, if (Look.now.dark) 0.22f else 0f); val rest = lerp(tones.muscle, Ink, if (Look.now.dark) 0.08f else 0f)
    Canvas(modifier.size(height * (FIGURE_WIDTH / FIGURE_HEIGHT), height)) {
        onGrid {
            val pen = Stroke((3.2f * 90.dp.toPx() / size.height).coerceIn(2.2f, 5f), join = StrokeJoin.Round)
            side.parts.forEach { p -> drawPath(p.path, if (p.muscles.isEmpty()) rest else colors.keys.firstOrNull { it in p.muscles }?.let { colors.getValue(it) } ?: plain); drawPath(p.path, gap, style = pen) }
        }
    }
}

/** Front and back next to each other: which muscles a workout is for, at a glance. */
@Composable
fun MiniBody(colors: Map<Muscle, Color>, height: Dp, modifier: Modifier = Modifier) {
    val said = if (colors.isEmpty()) "No muscles yet" else "Works ${colors.keys.joinToString { it.label.lowercase() }}"
    Row(modifier.semantics { contentDescription = said }, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) { MiniSide(false, colors, height); MiniSide(true, colors, height) }
}

/** The trained ones, the most trained first. */
private fun ranked(sets: Map<Muscle, Double>): Map<Muscle, Double> = sets.toList().filter { it.second > 0 }.sortedByDescending { it.second }.toMap()

/** What a workout is for in the accent, and what helps along in a softer one. `sets` counts for each muscle, a helping one with less. */
fun workColors(sets: Map<Muscle, Double>): Map<Muscle, Color> {
    val most = sets.values.maxOrNull()?.takeIf { it > 0 } ?: return emptyMap()
    val quiet = figureTones.muscle; val full = fillOf(Accent)
    return ranked(sets).mapValues { (_, n) -> if (n >= most * 0.5) full else lerp(quiet, full, 0.5f) }
}

/**
 * Gray without sets, blue under the target, green on it and coral over it. They mean something, so like warnings they stay the same in every palette. The sign
 * next to each word says the same without color. `fill` is for areas, which can be softer than text.
 */
fun volumeColor(s: VolumeState, fill: Boolean = false): Color = Look.now.dark.let { dark -> when (s) {
    VolumeState.NONE -> Muted
    VolumeState.UNDER -> if (dark) (if (fill) Color(0xFF4D96FF) else Color(0xFF7FB3FF)) else if (fill) Color(0xFF4D96FF) else Color(0xFF1F5FB8)
    VolumeState.IN -> if (dark || fill) Color(0xFF00C896) else Color(0xFF00775A)
    VolumeState.OVER -> if (dark) (if (fill) Color(0xFFFF6B6B) else Color(0xFFFF8A8A)) else if (fill) Color(0xFFFF6B6B) else Color(0xFFB83232)
} }
fun volumeColors(sets: Map<Muscle, Double>, rules: VolumeRules): Map<Muscle, Color> = ranked(sets).mapValues { volumeColor(volumeState(it.value, rules), fill = true) }
/** The ones under the target, which the map only tints. */
fun lightVolume(sets: Map<Muscle, Double>, rules: VolumeRules): Set<Muscle> = sets.filterValues { volumeState(it, rules) == VolumeState.UNDER }.keys

/** Which muscles are meant, by the names in an anatomy book. */
val Muscle.anatomy: String get() = when (this) {
    Muscle.CHEST -> "Pectoralis major"; Muscle.FRONT_DELTS -> "Front part of the deltoid"; Muscle.SIDE_DELTS -> "Middle part of the deltoid"; Muscle.REAR_DELTS -> "Back part of the deltoid"
    Muscle.BICEPS -> "Biceps brachii, brachialis and coracobrachialis"; Muscle.TRICEPS -> "Triceps brachii and anconeus"; Muscle.FOREARMS -> "Brachioradialis, and what bends and stretches your wrist and fingers"
    Muscle.ABS -> "Rectus abdominis"; Muscle.OBLIQUES -> "External and internal obliques"; Muscle.TRAPS -> "Upper part of the trapezius"; Muscle.UPPER_BACK -> "Middle and lower trapezius, rhomboids, infraspinatus and teres"
    Muscle.LATS -> "Latissimus dorsi"; Muscle.LOWER_BACK -> "Erector spinae"; Muscle.GLUTES -> "Gluteus maximus, medius and minimus"; Muscle.QUADS -> "Rectus femoris and the three vastus muscles"
    Muscle.HAMSTRINGS -> "Biceps femoris, semitendinosus and semimembranosus"; Muscle.ADDUCTORS -> "Adductors, gracilis and pectineus"; Muscle.CALVES -> "Gastrocnemius and soleus"
}
