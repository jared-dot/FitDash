package com.example.fitdash

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.room.TypeConverter
import org.json.JSONArray
import org.json.JSONObject

/**
 * One of your meals. `key` is what's stored with every food and never changes, so renaming a meal, moving it or hiding it leaves the whole history where it was.
 * `name` is what it's called now. The four that were always there keep the keys they've always been stored under, and backups from any version still fit.
 */
data class Meal(val key: String) : java.io.Serializable {
    val name: String get() = Meals.label(key)
    val ordinal: Int get() = entries.indexOf(this)
    override fun toString() = name

    companion object {
        val Breakfast = Meal("Breakfast"); val Lunch = Meal("Lunch"); val Dinner = Meal("Dinner"); val Snacks = Meal("Snacks")
        /** The ones in your diary, in your order. */
        val entries: List<Meal> get() = Meals.shown
    }
}

class MealText {
    @TypeConverter fun read(text: String): Meal = Meal(text)
    @TypeConverter fun write(meal: Meal): String = meal.key
}

/** `from` is the hour from which a new food goes to this meal, or null if it's never picked by itself. */
data class MealSlot(val key: String, val label: String, val hidden: Boolean = false, val from: Int? = null)

object Meals {
    val usual = listOf(MealSlot("Breakfast", "Breakfast", from = 0), MealSlot("Lunch", "Lunch", from = 11), MealSlot("Dinner", "Dinner", from = 16), MealSlot("Snacks", "Snacks", from = 21))
    var slots by mutableStateOf(usual)
        private set
    /** Never empty, because a food has to go somewhere. */
    val shown: List<Meal> get() = slots.filter { !it.hidden }.ifEmpty { slots }.map { Meal(it.key) }
    fun label(key: String): String = slots.firstOrNull { it.key == key }?.label ?: key

    /** The diary's meals, and any others that have foods, so nothing that counts for the day is ever out of sight. */
    fun and(used: Collection<Meal>): List<Meal> = shown.let { s -> s + used.distinct().filter { it !in s } }
    fun at(hour: Int): Meal = slots.filter { !it.hidden && it.from != null && it.from <= hour }.maxByOrNull { it.from!! }?.let { Meal(it.key) } ?: shown.last()

    fun write(list: List<MealSlot>): String = JSONArray(list.map { JSONObject().put("key", it.key).put("label", it.label).put("hidden", it.hidden).put("from", it.from ?: -1) }).toString()
    /** Falls back to the usual four when there's nothing to read. */
    fun read(text: String?): List<MealSlot> = runCatching {
        JSONArray(text!!).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) } }.map { o -> MealSlot(o.getString("key"), o.getString("label").ifBlank { o.getString("key") }, o.optBoolean("hidden"), o.optInt("from", -1).takeIf { it in 0..23 }) }.distinctBy { it.key }.takeIf { it.isNotEmpty() }!!
    }.getOrDefault(usual)

    fun load(c: Context) { read(prefs(c).getString("meals", null)).let { if (it != slots) slots = it } }
    fun save(c: Context, list: List<MealSlot>) { if (list.isEmpty()) return; slots = list; prefs(c).edit().putString("meals", write(list)).apply() }
    /** A key of its own for a new meal, also when one with that name was deleted and still has foods. */
    fun fresh(label: String, taken: Collection<String>): String = generateSequence(1) { it + 1 }.map { if (it == 1) label else "$label $it" }.first { it !in taken }
}

/** Picks a meal. One that's hidden stays selectable for a food that's in it. */
@Composable
fun MealPicker(meal: Meal, modifier: Modifier = Modifier, pick: (Meal) -> Unit) {
    val all = Meals.and(listOf(meal))
    Picker(all.map { it.name }, all.indexOf(meal), modifier) { pick(all[it]) }
}

/** Names, order and hours of the meals. Everything is saved as it's changed. */
@Composable
fun MealSettings() {
    val context = LocalContext.current
    var editing by remember { mutableStateOf<MealSlot?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<MealSlot?>(null) }
    val slots = Meals.slots
    Text("Drag to change the order in your diary.", color = Muted, fontSize = 13.sp)
    ReorderColumn(slots, { it.key }, { Meals.save(context, it) }) { slot, handle ->
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clip(SmallShape).clickable(onClickLabel = "Edit ${slot.label}") { editing = slot }.padding(vertical = 8.dp)) {
                Text(slot.label, color = if (slot.hidden) Faint else Ink, fontSize = 16.sp)
                Text(if (slot.hidden) "Hidden" else slot.from?.let { "Picked from ${clock(it * 60)}" } ?: "Only when you pick it", color = Muted, fontSize = 13.sp)
            }
            Box(handle.size(48.dp).semantics { contentDescription = "Drag to move ${slot.label}" }, contentAlignment = Alignment.Center) { Icon24(Ico.Reorder, null, Muted) }
        }
    }
    QuietButton("Add a Meal", Modifier.fillMaxWidth(), icon = Ico.Plus) { adding = true }
    Text("Renaming, hiding or deleting a meal never changes what you logged. Its foods stay on their days.", color = Muted, fontSize = 13.sp)

    if (adding) NamePanel("New Meal", "Name", close = { adding = false }) { name ->
        adding = false
        val label = name.trim().take(30)
        if (label.isNotEmpty()) Meals.save(context, slots + MealSlot(Meals.fresh(label, slots.map { it.key }), label))
    }
    editing?.let { slot ->
        var label by remember(slot) { mutableStateOf(slot.label) }
        var hidden by remember(slot) { mutableStateOf(slot.hidden) }
        var from by remember(slot) { mutableStateOf(slot.from) }
        val custom = Meals.usual.none { it.key == slot.key }
        val last = !slot.hidden && slots.count { !it.hidden } == 1
        Panel(slot.label, { editing = null }, listOfNotNull("Cancel" to { editing = null }, if (custom && !last) "Delete" to { editing = null; deleting = slot } else null, "Save" to if (label.isBlank()) null else ({
            Meals.save(context, slots.map { if (it.key == slot.key) it.copy(label = label.trim().take(30), hidden = hidden, from = from) else it }); editing = null
        }))) {
            Entry(label, { label = it }, "Name")
            CheckRow("Show in the diary", !hidden, if (last) "At least one meal has to stay" else null) { if (!last) hidden = !it }
            Text("New foods go here from", color = Muted, fontSize = 14.sp)
            Picker(listOf("Only when I pick it") + (0..23).map { clock(it * 60) }, from?.plus(1) ?: 0) { from = if (it == 0) null else it - 1 }
        }
    }
    deleting?.let { slot -> ConfirmPanel("Delete ${slot.label}?", "Foods you logged under it stay in your diary on their days.", "Delete", { deleting = null }) { Meals.save(context, slots.filter { it.key != slot.key }) } }
}
