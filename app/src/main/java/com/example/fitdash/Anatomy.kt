package com.example.fitdash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.lang.ref.SoftReference
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * The body on the Muscle Map. Each side comes as two pictures of the same size. body_front is only light and shadow, in gray. body_front_map says what every pixel
 * belongs to. The colors are put on here, so the same body fits every look and any week, and a tap is answered by the very map that colored the muscle.
 *
 * The shapes are real anatomy from BodyParts3D, © The Database Center for Life Science, CC BY 4.0. See docs/ANATOMY.md, and tools/anatomy for how they're made.
 */

const val BODY_WIDTH = 828
const val BODY_HEIGHT = 2006

/** What the numbers in the map stand for, from 1. Kept apart from the order of `Muscle`, so nothing moves on the body when that changes. */
private val drawn = listOf(Muscle.CHEST, Muscle.FRONT_DELTS, Muscle.SIDE_DELTS, Muscle.REAR_DELTS, Muscle.BICEPS, Muscle.TRICEPS, Muscle.FOREARMS, Muscle.ABS, Muscle.OBLIQUES, Muscle.TRAPS, Muscle.UPPER_BACK, Muscle.LATS,
    Muscle.LOWER_BACK, Muscle.GLUTES, Muscle.QUADS, Muscle.HAMSTRINGS, Muscle.ADDUCTORS, Muscle.CALVES)
private const val OTHER_MUSCLE = 19
private const val TENDON = 20
private const val BONE = 21
private const val SKIN = 22

/** The colors of what isn't trained here: muscles nobody counts sets for, tendons, bones and skin. */
data class BodyTones(val other: Int, val tendon: Int, val bone: Int, val skin: Int)
fun bodyTones(dark: Boolean) = if (dark) BodyTones(0x77747C, 0xB9B2AE, 0xC9C3BE, 0x8E8B93) else BodyTones(0xA7A4AB, 0xDDD7D2, 0xE6E1DC, 0xC3C0C6)

/** Where a muscle is on one side of the body. `x` and `y` are well inside it, on the left half. The box is around all of it, or around the left one of a pair that's apart. */
class Spot(val x: Int, val y: Int, val left: Int, val top: Int, val right: Int, val bottom: Int)

/** `region` is what a pixel belongs to, `skin` how far it has faded into skin, `cover` how much of it is body at all, and `tone` its light: 128 is the plain color. */
class BodyMap(val width: Int, val height: Int, private val region: ByteArray, private val skin: ByteArray, private val cover: ByteArray, private val tone: ByteArray) {
    fun muscle(x: Int, y: Int): Muscle? = if (x < 0 || y < 0 || x >= width || y >= height) null else drawn.getOrNull(region[y * width + x] - 1)

    /** The muscle under a finger, or the closest one within `reach` pixels, because some are thinner than a finger. */
    fun at(x: Int, y: Int, reach: Int): Muscle? {
        muscle(x, y)?.let { return it }
        var best: Muscle? = null
        var least = reach * reach + 1
        for (dy in -reach..reach) for (dx in -reach..reach) { val far = dx * dx + dy * dy; if (far < least) muscle(x + dx, y + dy)?.let { best = it; least = far } }
        return best
    }

    val where: Map<Muscle, Spot> by lazy {
        val n = drawn.size + 1
        val count = IntArray(n); val sumX = LongArray(n); val sumY = LongArray(n)
        val left = IntArray(n) { width }; val right = IntArray(n) { -1 }; val top = IntArray(n) { height }; val bottom = IntArray(n) { -1 }
        val half = width / 2
        for (y in 0 until height) for (x in 0 until half) {
            val id = region[y * width + x].toInt()
            if (id in 1 until n) { count[id]++; sumX[id] += x.toLong(); sumY[id] += y.toLong(); if (x < left[id]) left[id] = x; if (x > right[id]) right[id] = x; if (y < top[id]) top[id] = y; if (y > bottom[id]) bottom[id] = y }
        }
        // The middle of a bent muscle can lie outside of it, so the closest place that's well inside is taken
        val best = IntArray(n) { -1 }; val least = LongArray(n) { Long.MAX_VALUE }
        fun same(x: Int, y: Int, id: Int) = x in 0 until width && y in 0 until height && region[y * width + x].toInt() == id
        for (y in 0 until height) for (x in 0 until half) {
            val id = region[y * width + x].toInt()
            if (id !in 1 until n) continue
            val dx = x - sumX[id] / count[id]; val dy = y - sumY[id] / count[id]
            var far = dx * dx + dy * dy
            if (far >= least[id]) continue
            if (!(same(x - 7, y, id) && same(x + 7, y, id) && same(x, y - 7, id) && same(x, y + 7, id))) far += 10_000_000
            if (far < least[id]) { least[id] = far; best[id] = y * width + x }
        }
        drawn.withIndex().filter { count[it.index + 1] > 0 }.associate { (i, m) ->
            val id = i + 1
            m to Spot(best[id] % width, best[id] / width, left[id], top[id], if (right[id] > half - width / 16) width - left[id] else right[id], bottom[id])
        }
    }

    /** The body with these colors. A tone of half is the color itself. Below that it gets darker, and above lighter. */
    fun paint(fill: Map<Muscle, Int>, rest: BodyTones): IntArray {
        val colors = IntArray(SKIN + 1) { id -> when (id) { OTHER_MUSCLE -> rest.other; TENDON -> rest.tendon; BONE -> rest.bone; else -> drawn.getOrNull(id - 1)?.let { fill[it] } ?: rest.skin } }
        val shades = IntArray(colors.size * 256) { i ->
            val c = colors[i / 256]; val t = i % 256 / 255f
            fun part(shift: Int): Int { val v = c shr shift and 255; return (if (t < 0.5f) v * t * 2 else v + (255 - v) * (t - 0.5f) * 2).roundToInt() shl shift }
            part(16) or part(8) or part(0)
        }
        return IntArray(width * height) { i ->
            val a = cover[i].toInt() and 255
            if (a == 0) 0 else {
                val t = tone[i].toInt() and 255
                val own = shades[(region[i].toInt().takeIf { it in 1..SKIN } ?: SKIN) * 256 + t]
                val s = skin[i].toInt() and 255
                a shl 24 or if (s == 0) own else mix(own, shades[SKIN * 256 + t], s)
            }
        }
    }
    private fun mix(a: Int, b: Int, share: Int): Int {
        fun part(shift: Int) = ((a shr shift and 255) * (255 - share) + (b shr shift and 255) * share) / 255 shl shift
        return part(16) or part(8) or part(0)
    }

    /** What goes over the body when one muscle is chosen: a line around it, and a veil over everything else. */
    fun mark(m: Muscle, line: Int, veil: Int): IntArray {
        val id = drawn.indexOf(m) + 1
        val out = IntArray(width * height) { i -> if (region[i].toInt() == id) 0 else ((cover[i].toInt() and 255) * 120 / 255 shl 24) or (veil and 0xFFFFFF) }
        for (y in 2 until height - 2) for (x in 2 until width - 2) {
            val i = y * width + x
            val here = region[i].toInt() == id
            // Only along the edge, where a pixel two steps away is on the other side
            if ((region[i - 2].toInt() == id) == here && (region[i + 2].toInt() == id) == here && (region[i - 2 * width].toInt() == id) == here && (region[i + 2 * width].toInt() == id) == here) continue
            var inside = 0
            for (dy in -2..2) for (dx in -2..2) if (region[i + dy * width + dx].toInt() == id) inside++
            val strength = ((1f - abs(inside / 12.5f - 1f)) * 1.7f).coerceIn(0f, 1f)
            if (strength > 0.15f) out[i] = ((strength * 255).roundToInt() shl 24) or (line and 0xFFFFFF)
        }
        return out
    }
}

private val kept = arrayOfNulls<SoftReference<BodyMap>>(2)

/** One side of the body, or null if the phone can't read its pictures. */
suspend fun loadBody(c: Context, back: Boolean): BodyMap? = withContext(Dispatchers.Default) {
    val side = if (back) 1 else 0
    kept[side]?.get() ?: run {
        fun pixels(@DrawableRes id: Int): IntArray? = BitmapFactory.decodeResource(c.resources, id, BitmapFactory.Options().apply { inScaled = false })?.let { b ->
            if (b.width != BODY_WIDTH || b.height != BODY_HEIGHT) null else IntArray(BODY_WIDTH * BODY_HEIGHT).also { b.getPixels(it, 0, BODY_WIDTH, 0, 0, BODY_WIDTH, BODY_HEIGHT); b.recycle() } }
        val light = pixels(if (back) R.drawable.body_back else R.drawable.body_front) ?: return@run null
        val map = pixels(if (back) R.drawable.body_back_map else R.drawable.body_front_map) ?: return@run null
        fun part(of: IntArray, shift: Int, scale: Int = 1) = ByteArray(of.size) { ((of[it] shr shift and 255) / scale).toByte() }
        BodyMap(BODY_WIDTH, BODY_HEIGHT, part(map, 16, 8), part(map, 8), part(map, 0), part(light, 8)).also { it.where; kept[side] = SoftReference(it) }
    }
}

/** One side of the body in its colors, ready to draw. */
class BodyLook(val map: BodyMap, val image: ImageBitmap)
private fun picture(pixels: IntArray): ImageBitmap = Bitmap.createBitmap(pixels, BODY_WIDTH, BODY_HEIGHT, Bitmap.Config.ARGB_8888).asImageBitmap()

/** Painted away from the screen. Until new colors are ready, the body keeps the ones it has. */
@Composable
fun rememberBody(back: Boolean, colors: Map<Muscle, Int>, rest: BodyTones): BodyLook? {
    val context = LocalContext.current
    val look = produceState<BodyLook?>(null, back, colors, rest) { loadBody(context, back)?.let { map -> value = withContext(Dispatchers.Default) { BodyLook(map, picture(map.paint(colors, rest))) } } }
    return look.value
}

@Composable
private fun Layer(image: ImageBitmap?) = Canvas(Modifier.fillMaxSize()) {
    if (image != null) drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.High)
}

/** The body, with every muscle on it to tap. `words` is what a screen reader says for a muscle. */
@Composable
fun BodyFigure(look: BodyLook?, back: Boolean, chosen: Muscle?, words: (Muscle) -> String, modifier: Modifier = Modifier, pick: (Muscle) -> Unit) {
    val latest by rememberUpdatedState(pick)
    val line = Ink.toArgb(); val veil = CardBg.toArgb()
    val map = look?.map
    val mark by produceState<ImageBitmap?>(null, map, chosen, line, veil) { value = if (map == null || chosen == null) null else withContext(Dispatchers.Default) { picture(map.mark(chosen, line, veil)) } }
    BoxWithConstraints(modifier.aspectRatio(BODY_WIDTH.toFloat() / BODY_HEIGHT).pointerInput(map) {
        // Whatever size it's drawn in, a tap is turned back into a place on the map
        detectTapGestures { p -> map?.let { m -> val k = BODY_WIDTH / size.width.toFloat(); m.at((p.x * k).toInt(), (p.y * k).toInt(), (12.dp.toPx() * k).roundToInt())?.let { latest(it) } } }
    }) {
        val unit = maxWidth / BODY_WIDTH
        Crossfade(look?.image, Modifier.matchParentSize(), tween(220), "body") { Layer(it) }
        Crossfade(mark, Modifier.matchParentSize(), tween(180), "chosen muscle") { Layer(it) }
        // For screen readers, which go from one muscle to the next instead of tapping a place
        map?.where?.filterKeys { if (back) it.back else it.front }?.forEach { (m, at) ->
            Box(Modifier.offset(unit * at.x - 14.dp, unit * at.y - 14.dp).size(28.dp).semantics { contentDescription = words(m); role = Role.Button; selected = m == chosen; onClick("Show ${m.label}") { latest(m); true } })
        }
    }
}

/** Only that muscle, close up. */
@Composable
fun MuscleCloseUp(look: BodyLook, m: Muscle, modifier: Modifier) {
    val at = look.map.where[m] ?: return
    Canvas(modifier.clip(SmallShape).background(Look.now.well)) {
        val side = (maxOf(at.right - at.left, at.bottom - at.top) * 1.14f).roundToInt().coerceIn(1, BODY_WIDTH)
        val x = ((at.left + at.right - side) / 2).coerceIn(0, BODY_WIDTH - side); val y = ((at.top + at.bottom - side) / 2).coerceIn(0, BODY_HEIGHT - side)
        drawImage(look.image, IntOffset(x, y), IntSize(side, side), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.High)
    }
}

/** The colors for a week. A muscle without sets stays a dull red, so it still looks like one, and gold gets stronger on the way to the target. */
fun volumeColors(sets: Map<Muscle, Double>, rules: VolumeRules): Map<Muscle, Int> {
    val none = if (Look.now.dark) Color(0xFF7D5C5A) else Color(0xFFCBA39D)
    return sets.mapValues { (_, n) -> when (volumeState(n, rules)) {
        VolumeState.NONE -> none; VolumeState.UNDER -> lerp(none, fillOf(Gold), (0.4f + 0.6f * (n / rules.low).toFloat()).coerceAtMost(1f)); VolumeState.IN -> fillOf(Green); VolumeState.OVER -> fillOf(Orange)
    }.toArgb() }
}

/** Which muscles are meant, by the names in an anatomy book. */
val Muscle.anatomy: String get() = when (this) {
    Muscle.CHEST -> "Pectoralis major"; Muscle.FRONT_DELTS -> "Front part of the deltoid"; Muscle.SIDE_DELTS -> "Middle part of the deltoid"; Muscle.REAR_DELTS -> "Back part of the deltoid"
    Muscle.BICEPS -> "Biceps brachii, brachialis and coracobrachialis"; Muscle.TRICEPS -> "Triceps brachii and anconeus"; Muscle.FOREARMS -> "Brachioradialis, and what bends and stretches your wrist and fingers"
    Muscle.ABS -> "Rectus abdominis"; Muscle.OBLIQUES -> "External and internal obliques"; Muscle.TRAPS -> "Upper part of the trapezius"; Muscle.UPPER_BACK -> "Middle and lower trapezius, rhomboids, infraspinatus and teres"
    Muscle.LATS -> "Latissimus dorsi"; Muscle.LOWER_BACK -> "Erector spinae"; Muscle.GLUTES -> "Gluteus maximus, medius and minimus"; Muscle.QUADS -> "Rectus femoris and the three vastus muscles"
    Muscle.HAMSTRINGS -> "Biceps femoris, semitendinosus and semimembranosus"; Muscle.ADDUCTORS -> "Adductors, gracilis and pectineus"; Muscle.CALVES -> "Gastrocnemius and soleus"
}
