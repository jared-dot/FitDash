package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.floor

/** What the macros show. The button on the macros goes round these three, on the dashboard and in the diary alike. */
enum class MacroMode(val label: String) {
    GOAL("Consumed / Goal"), LEFT("Remaining"), SHARE("Percent Share");
    fun next() = entries[(ordinal + 1) % entries.size]
}

/** "185 g / 162", or "26 g left" and "23 g over". Without a goal there's only what was eaten. */
fun macroText(mode: MacroMode, p: GoalProgress): String = when {
    p.goal <= 0 -> "${p.eaten} g"
    mode == MacroMode.LEFT -> if (p.isOver) "%,d g over".format(p.over) else "%,d g left".format(p.left)
    else -> "%,d g / %,d".format(p.eaten, p.goal)
}

/** Each macro's part of the calories, in whole percent. */
data class MacroShare(val carbs: Int, val fat: Int, val protein: Int)

/** Carbs and protein count 4 kcal a gram and fat 9. The three add up to 100, and are null while there's nothing to share out. */
fun macroShare(carbs: Double, fat: Double, protein: Double): MacroShare? {
    val kcal = listOf(carbs * 4, fat * 9, protein * 4).map { if (it.isFinite()) it.coerceAtLeast(0.0) else 0.0 }
    val total = kcal.sum()
    if (total <= 0) return null
    val exact = kcal.map { it / total * 100 }
    val whole = exact.map { floor(it).toInt() }.toMutableList()
    // What rounding down left over goes to the ones that lost the most by it
    exact.indices.sortedByDescending { exact[it] - whole[it] }.take(100 - whole.sum()).forEach { whole[it]++ }
    return MacroShare(whole[0], whole[1], whole[2])
}

/** A heading with the button that switches what's shown, and the three macros below it. `wide` puts them in rows instead of side by side. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MacroSection(protein: Double, carbs: Double, fat: Double, t: Targets, wide: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { lookStore(context) }
    val mode by store.macroMode.collectAsState(MacroMode.GOAL)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Macros", Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(mode.label, color = Muted, fontSize = 13.sp)
            // Named for screen readers by what a tap does next
            IconBtn(Ico.Swap, "Show ${mode.next().label}", Accent, Modifier.offset(x = 10.dp).size(44.dp)) { scope.launch { store.nextMacroMode() } }
        }
        val rows = listOf(Triple("Protein", GoalProgress(protein, t.protein), Pink), Triple("Carbs", GoalProgress(carbs, t.carbs), Teal), Triple("Fat", GoalProgress(fat, t.fat), Violet))
        if (mode == MacroMode.SHARE) {
            val share = macroShare(carbs, fat, protein)
            val parts = listOf(Triple("Carbs", share?.carbs ?: 0, Teal), Triple("Fat", share?.fat ?: 0, Violet), Triple("Protein", share?.protein ?: 0, Pink))
            StackedBar(parts.map { it.second to it.third }, parts.joinToString(", ") { "${it.first} ${it.second}%" })
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                parts.forEach { (name, percent, color) -> Text("$name • $percent%", color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
            }
            Text(if (share == null) "Shares show up once something is logged." else "Share of the calories from macros", color = Muted, fontSize = 12.sp)
        } else if (wide) rows.forEach { (name, p, color) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.width(60.dp), color = Muted, fontSize = 14.sp)
                GoalBar(p, color, modifier = Modifier.weight(1f).height(7.dp), track = Track)
                Column(Modifier.width(100.dp), horizontalAlignment = Alignment.End) {
                    Text(macroText(mode, p), color = if (mode == MacroMode.LEFT && p.isOver) color else Ink, fontSize = 14.sp, maxLines = 1)
                    if (mode == MacroMode.GOAL) p.overText("g")?.let { Text(it, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            rows.forEach { (name, p, color) ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(macroText(mode, p), color = Ink, fontSize = 13.sp, maxLines = 1)
                    GoalBar(p, color, modifier = Modifier.fillMaxWidth().height(7.dp))
                    // Below the bar, so the three bars stay level when only one of them is over
                    if (mode == MacroMode.GOAL) p.overText("g")?.let { Text(it, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
                }
            }
        }
    }
}

/** One bar split by share. A part with nothing in it takes no room, and with nothing at all only the empty bar shows. */
@Composable
private fun StackedBar(parts: List<Pair<Int, Color>>, said: String) = Row(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(if (parts.all { it.first == 0 }) WindowTrack else Color.Transparent).semantics { contentDescription = said },
    horizontalArrangement = Arrangement.spacedBy(2.dp)) {
    parts.filter { it.first > 0 }.forEach { (percent, color) -> Box(Modifier.weight(percent.toFloat()).fillMaxHeight().background(fillOf(color), RoundedCornerShape(2.dp))) }
}
