package com.example.fitdash

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The list with one entry taken out and put back at another place. */
fun <T> List<T>.moved(from: Int, to: Int): List<T> = if (from == to || from !in indices || to !in indices) this else toMutableList().apply { add(to, removeAt(from)) }

/** Where a row is in the list right now. */
data class RowSpot(val key: String, val index: Int, val top: Int, val height: Int) { val middle get() = top + height / 2f }

/**
 * The row whose place a dragged one takes, when its top edge is at `top`: the farthest one with its middle passed. Null while it's still over its own place.
 * Measured against the middle, a swap never leads straight to the opposite swap, also when one row is much taller than the other.
 */
fun dropTarget(held: RowSpot, top: Float, rows: List<RowSpot>): RowSpot? =
    rows.filter { it.index > held.index && top + held.height > it.middle }.maxByOrNull { it.index } ?: rows.filter { it.index < held.index && top < it.middle }.minByOrNull { it.index }

/** How fast the list scrolls by itself, in pixels per second. It starts gently where the zone at an edge begins and is fastest at the edge. Up is negative. */
fun edgeSpeed(top: Float, bottom: Float, start: Float, end: Float, zone: Float, fastest: Float): Float {
    val up = ((start + zone - top) / zone).coerceIn(0f, 1f)
    val down = ((bottom - end + zone) / zone).coerceIn(0f, 1f)
    return if (up >= down) -fastest * up * up else fastest * down * down
}

/**
 * Drags rows of a LazyColumn. Only the finger decides where the dragged row is drawn: its shift is measured from where the list has put it at that moment,
 * so neither a swap nor the list scrolling makes it jump. The new order is kept here until the saved one has caught up with it.
 */
@Stable
class Mover(private val list: LazyListState, private val scope: CoroutineScope, private val zone: Float, private val fastest: Float, private val slop: Float) {
    var keys: List<String> = emptyList()
    var save: (List<String>) -> Unit = {}
    var held by mutableStateOf<String?>(null); private set
    private var landing by mutableStateOf<String?>(null)
    private var landingShift by mutableFloatStateOf(0f)
    private var order by mutableStateOf<List<String>?>(null)
    /** The order the list was last composed with. */
    private var composed: List<String> = emptyList()
    private var firstMoves = false
    private var grabbedAt = 0f
    private var pulled by mutableFloatStateOf(0f)
    private var free = false
    private var scrolling: Job? = null
    private var settling: Job? = null

    fun current(): List<String> = order ?: keys

    /** The items in the order they have on screen. */
    fun <T> view(items: List<T>, id: (T) -> String): List<T> = order?.let { now -> items.sortedBy { i -> now.indexOf(id(i)).let { if (it < 0) Int.MAX_VALUE else it } } } ?: items

    /** Whether the row is in the hand or still gliding into its place. */
    fun loose(key: String) = key == held || key == landing

    /** How far from its place in the list a row is drawn. */
    fun shift(key: String): Float = when (key) {
        held -> spot(key)?.let { grabbedAt + pulled - it.offset } ?: 0f
        landing -> landingShift
        else -> 0f
    }

    private fun spot(key: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    fun pickUp(key: String) {
        val row = spot(key) ?: return
        settling?.cancel()
        if (order == null) order = keys
        // Caught again while it was still gliding, it stays where it was seen
        grabbedAt = row.offset + if (key == landing) landingShift else 0f
        landing = null
        pulled = 0f
        free = false
        held = key
        scrolling?.cancel()
        scrolling = scope.launch {
            var last = 0L
            while (isActive) {
                val now = withFrameNanos { it }
                val step = if (last == 0L) 0f else pace() * ((now - last) / 1e9f).coerceAtMost(0.05f)
                last = now
                // Scrolling lays the list out at once, which has to happen in the new order. In the old one it would hold on to the wrong row.
                if (step != 0f && composed == order) try { list.scrollBy(step) } catch (e: CancellationException) { ensureActive() }
                swap()
            }
        }
    }

    fun pull(by: Float) { pulled += by; swap() }

    private fun pace(): Float {
        val row = spot(held ?: return 0f) ?: return 0f
        val top = grabbedAt + pulled
        val speed = edgeSpeed(top, top + row.size, 0f, (list.layoutInfo.viewportEndOffset - list.layoutInfo.afterContentPadding).toFloat(), zone, fastest)
        if (speed == 0f) free = true
        // A row picked up right at an edge only scrolls the list once it's pulled that way
        return if (free || (abs(pulled) > slop && pulled * speed > 0)) speed else 0f
    }

    private fun swap() {
        val key = held ?: return
        val now = order ?: return
        val rows = list.layoutInfo.visibleItemsInfo.filter { it.key in now }.map { RowSpot(it.key as String, it.index, it.offset, it.size) }
        // The list hasn't been laid out since the last swap, so these places are old
        val seen = rows.map { it.key }.toSet()
        if (rows.map { it.key } != now.filter { it in seen }) return
        val me = rows.firstOrNull { it.key == key } ?: return
        val other = dropTarget(me, grabbedAt + pulled, rows) ?: return
        if (list.firstVisibleItemIndex in minOf(me.index, other.index)..maxOf(me.index, other.index)) firstMoves = true
        order = now.moved(now.indexOf(key), now.indexOf(other.key))
    }

    /** The list has been composed in this order and is about to be laid out. */
    fun composed(now: List<String>) {
        composed = now
        // It holds on to its first row and would scroll along with it when that one moves. Any sooner than here, it would still do so.
        if (firstMoves) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        firstMoves = false
    }

    fun drop() {
        val key = held ?: return
        val from = shift(key)
        scrolling?.cancel()
        held = null
        landing = key
        landingShift = from
        settling = scope.launch {
            animate(from, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> landingShift = v }
            landing = null
        }
        order?.let { if (it == keys) order = null else save(it) }
    }

    /** One place up or down, for TalkBack. */
    fun step(key: String, by: Int): Boolean {
        val now = current()
        val next = now.moved(now.indexOf(key), now.indexOf(key) + by)
        if (next == now) return false
        order = next
        save(next)
        return true
    }

    /** The saved order has arrived, or the rows themselves have changed. */
    fun caughtUp() { if (held == null && order?.let { it == keys || it.toSet() != keys.toSet() } == true) order = null }
}

/** `keys` are the rows as they're saved, and `save` gets the new order as soon as a row is let go. */
@Composable
fun rememberMover(list: LazyListState, keys: List<String>, save: (List<String>) -> Unit): Mover {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val mover = remember(list, density) { with(density) { Mover(list, scope, 88.dp.toPx(), 1100.dp.toPx(), 8.dp.toPx()) } }
    mover.keys = keys
    val now = mover.current()
    SideEffect { mover.save = save; mover.composed(now) }
    LaunchedEffect(keys, mover.held) { mover.caughtUp() }
    return mover
}

/** The part of a row that picks it up. It follows the finger from the first touch, without a delay. */
fun Modifier.dragHandle(mover: Mover, key: String): Modifier = semantics {
    customActions = listOf(CustomAccessibilityAction("Move up") { mover.step(key, -1) }, CustomAccessibilityAction("Move down") { mover.step(key, 1) })
}.pointerInput(mover, key) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        mover.pickUp(key)
        try {
            drag(down.id) { mover.pull(it.positionChange().y); it.consume() }
        } finally {
            mover.drop()
        }
    }
}
