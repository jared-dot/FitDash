package com.example.fitdash

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** What to buy for a recipe, for this many servings. */
fun shoppingFor(r: Recipe, servings: Double = r.saved.servings): List<ShoppingItem> {
    val x = servings / r.saved.servings.coerceAtLeast(0.01)
    return r.ingredients.filter { it.name != SITE_NUMBERS }.map { i -> ShoppingItem(name = i.name, amount = i.grams?.takeIf { it > 0 }?.let { shopGrams(it * x) } ?: if (x == 1.0 || i.amountText.isBlank()) i.amountText else "${fmt(tenth(x))} × ${i.amountText}") }
}

private fun shopGrams(g: Double) = "${fmt(if (g >= 50) Math.round(g).toDouble() else tenth(g))} g"
private val onlyGrams = Regex("^(\\d+(?:\\.\\d+)?) g$")

/**
 * Puts more things on a list. One that's on it already gets one line with both amounts together, and one that was ticked off is left alone, because it was bought
 * for something else. The first are the lines to change and the second the new ones.
 */
fun joinShopping(list: List<ShoppingItem>, more: List<ShoppingItem>): Pair<List<ShoppingItem>, List<ShoppingItem>> {
    val open = list.filter { !it.checked }.associateBy { it.name.trim().lowercase() }
    val all = LinkedHashMap<String, ShoppingItem>()
    more.forEach { m ->
        val key = m.name.trim().lowercase()
        val old = all[key] ?: open[key]
        all[key] = if (old == null) m else old.copy(amount = listOf(old.amount, m.amount).filter { it.isNotBlank() }.let { l ->
            val grams = l.map { onlyGrams.find(it)?.groupValues?.get(1)?.toDouble() }
            if (l.size == 2 && grams.all { it != null }) shopGrams(grams.sumOf { it!! }) else l.joinToString(" + ") })
    }
    return all.values.partition { it.id > 0 }
}

suspend fun shopFor(track: TrackDao, r: Recipe, servings: Double) { joinShopping(track.shoppingNow(), shoppingFor(r, servings)).let { (old, new) -> old.forEach { track.updateShopping(it) }; track.addShopping(new) } }

@Composable
fun ShoppingPlace() {
    val context = LocalContext.current
    val track = rememberTrack()
    val all by remember { track.shopping() }.collectAsState(emptyList())
    var text by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Entry(text, { text = it }, null, Modifier.weight(1f), placeholder = "Add something")
        IconBtn(Ico.Plus, "Add to the list", Accent) { text.trim().take(80).takeIf { it.isNotEmpty() }?.let { t -> keep { track.addShopping(listOf(ShoppingItem(name = t))) }; text = "" } }
    }
    if (all.isEmpty()) Caption("Nothing on the list. Type above, or open a recipe and tap Add to Shopping List.")
    else {
        Group { all.forEach { i -> CheckRow(i.name, i.checked, i.amount.ifBlank { null }) { on -> keep { track.updateShopping(i.copy(checked = on)) } } } }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuietButton("Share", Modifier.weight(1f), icon = Ico.Launch) { shareText(context, "Shopping list", all.filter { !it.checked }.joinToString("\n") { "• ${it.name}" + if (it.amount.isBlank()) "" else " (${it.amount})" }) }
            QuietButton("Clear Ticked", Modifier.weight(1f), enabled = all.any { it.checked }) { keep { val gone = all.filter { it.checked }; track.clearChecked(); Undo.offer("${plural(gone.size, "item")} cleared") { track.addShopping(gone) } } }
        }
    }
}

fun shareText(c: android.content.Context, title: String, text: String) = c.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_SUBJECT, title).putExtra(android.content.Intent.EXTRA_TEXT, text), title))
