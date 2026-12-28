package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.roundToInt

/** A meal's rows as they're shown: single foods, and the foods of one photo together where the first of them is. */
sealed interface DiaryRow { data class One(val entry: FoodLogEntry) : DiaryRow; data class Plate(val scan: String, val entries: List<FoodLogEntry>) : DiaryRow }

/** A plate with only one food left, because the others were deleted or moved, is a food like any other again. It still knows its scan. */
fun diaryRows(entries: List<FoodLogEntry>): List<DiaryRow> {
    val plates = entries.filter { it.scan != null }.groupBy { it.scan!! }.filterValues { it.size > 1 }
    val seen = HashSet<String>()
    return entries.mapNotNull { e -> plates[e.scan]?.let { l -> if (seen.add(e.scan!!)) DiaryRow.Plate(e.scan, l) else null } ?: if (e.scan in plates) null else DiaryRow.One(e) }
}

/** What's selected in the diary, and what can be done with it. */
@Composable
fun FoodSelectionBar(count: Int, exit: () -> Unit, move: () -> Unit, copy: () -> Unit, delete: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).then(if (Look.now.glass) Modifier.chrome(Pill) else Modifier.clip(CardShape)).background(Accent.copy(alpha = 0.16f)).heightIn(min = 60.dp).padding(horizontal = if (Look.now.glass) 6.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ico.Close, "Done selecting", onTint(Accent), onClick = exit)
        Column(Modifier.weight(1f).padding(start = 2.dp)) {
            Text("$count selected", color = Ink, fontSize = 18.sp, fontFamily = TitleFont, fontWeight = Heavy, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Tap foods to add or remove them", color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconBtn(Ico.Swap, "Move to meal", onClick = move)
        IconBtn(Ico.Copy, "Copy to another day", onClick = copy)
        IconBtn(Ico.Trash, "Delete selected", onClick = delete)
    }

/** Another meal, another day, or both. */
@Composable
fun PlacePanel(title: String, action: String, date: LocalDate, meal: Meal?, close: () -> Unit, done: (LocalDate, Meal?) -> Unit) {
    var day by remember { mutableStateOf(date) }
    var into by remember { mutableStateOf(meal) }
    val all = Meals.and(listOfNotNull(meal))
    Panel(title, close, listOf("Cancel" to close, action to { done(day, into); close() })) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ico.Left, "Day before") { day = day.minusDays(1) }
            Text(dayTitle(day), Modifier.weight(1f), color = Ink, fontSize = 16.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconBtn(Ico.Right, "Day after") { if (day < LocalDate.now().plusDays(7)) day = day.plusDays(1) }
        }
        Text("Meal", color = Muted, fontSize = 14.sp)
        if (meal == null) Picker(listOf("Same meal as now") + all.map { it.name }, into?.let { all.indexOf(it) + 1 } ?: 0) { into = if (it == 0) null else all[it - 1] }
        else Picker(all.map { it.name }, all.indexOf(into)) { into = all[it] }
    }
}

/** The head of a scanned plate: how many foods, what they add up to, and what to do with all of them. */
@Composable
fun PlateHead(plate: DiaryRow.Plate, open: Boolean, flip: () -> Unit, select: () -> Unit, move: () -> Unit, delete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(Violet.copy(alpha = 0.08f)).clickable(onClickLabel = if (open) "Collapse" else "Expand", onClick = flip).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon24(Ico.Camera, null, Violet, 18.dp)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 9.dp)) {
            Text("${if (plate.entries.any { it.localImageUri != null || it.source != FoodSource.PASTE }) "Photo scan" else "AI meal"}, ${plate.entries.size} foods", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(plate.entries.map { it.macros }.total().short(), color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon24(if (open) Ico.Up else Ico.Down, if (open) "Collapse scan" else "Expand scan", Muted, 18.dp)
        Box { IconBtn(Ico.More, "Scan options", Muted) { menu = true }
            Menu(menu, { menu = false }) { MenuItem("Select All") { menu = false; select() }; MenuItem("Move to Meal") { menu = false; move() }; MenuItem("Delete Scan", color = Red) { menu = false; delete() } } }
    }
}

/** A swipe to the side turns to the next or the previous day. Scrolling up and down isn't affected. */
fun Modifier.turnsDays(key: Any, turn: (Int) -> Unit): Modifier = composed {
    val act by rememberUpdatedState(turn)
    pointerInput(key) {
        var way = 0f
        detectHorizontalDragGestures(onDragStart = { way = 0f }, onDragEnd = { if (kotlin.math.abs(way) > 64.dp.toPx()) act(if (way < 0) 1 else -1) }) { change, x -> way += x; change.consume() }
    }
}

/** "P 40 g, C 52 g, F 12 g" under a meal's name. */
fun Macros.macroLine() = "P ${protein.roundToInt()} g, C ${carbs.roundToInt()} g, F ${fat.roundToInt()} g"
