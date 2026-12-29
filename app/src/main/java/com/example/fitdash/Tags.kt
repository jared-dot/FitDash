package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Primary and Secondary, and what they mean. The words never stand alone: next to a label it says in plain words what it is, and wherever you choose one it
 * also says what that does.
 */

/** In one sentence, for the places that explain it. */
const val TAGS_WORDS = "Primary is a main lift you did fresh. Secondary is one you did later in the workout, when you were already tired, such as a second press after your main one. Only Secondary changes anything: its sets stay out of your strength level."

private fun SessionRole.short() = when (this) { SessionRole.PRIMARY -> "main lift"; SessionRole.SECONDARY -> "done tired"; SessionRole.NONE -> "" }
val SessionRole.words get() = if (this == SessionRole.NONE) label else "$label: ${short()}"

/** The tag of an exercise in one workout. A full dot is primary and a ring secondary, so it doesn't take color to tell them apart. */
@Composable
fun TagChip(role: SessionRole, mixed: Boolean = false, tap: (() -> Unit)? = null) {
    val color = if (mixed) Gold else if (role == SessionRole.PRIMARY) Pink else Teal
    Row(Modifier.clip(SmallShape).then(if (tap != null) Modifier.clickable(onClickLabel = "Change the tag", role = Role.Button, onClick = tap).heightIn(min = 34.dp) else Modifier).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(9.dp).then(if (!role.tired || mixed) Modifier.background(color, CircleShape) else Modifier.border(2.dp, color, CircleShape)))
        Text(if (mixed) "Some sets primary, some secondary" else role.words, color = onTint(color), fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The three choices, each with what it means and what it does. */
@Composable
fun TagPanel(name: String, now: SessionRole?, close: () -> Unit, note: String = "This is for this workout only.", pick: (SessionRole) -> Unit) = Panel("Main Lift or Done Tired?", close, sheet = true) {
    Caption("$name. $note")
    SessionRole.entries.forEach { r ->
        Choice(if (r == SessionRole.NONE) r.label else "${r.label}: ${r.plain}", r.effect, now == r) { close(); if (now != r) pick(r) }
    }
    Caption("FitDash never tags an exercise by itself. Tag one only if you want to.")
}

/** "3 workouts tagged Primary, 5 Secondary". Null without any. */
fun tagCount(all: List<SetEntry>, exercise: String? = null): String? {
    fun days(r: SessionRole) = taggedSets(all, exercise).filter { it.sessionRole == r }.map { it.date to it.exercise }.distinct().size
    val fresh = days(SessionRole.PRIMARY); val tired = days(SessionRole.SECONDARY)
    val what = if (exercise == null) "exercise" else "workout"
    return listOfNotNull("${plural(fresh, what)} tagged Primary".takeIf { fresh > 0 }, "${if (fresh > 0) "$tired" else plural(tired, what) + " tagged"} Secondary".takeIf { tired > 0 }).joinToString(", ").ifEmpty { null }
}

/** The page about tags in Settings: what they mean, how many there are, and taking them off. */
@Composable
fun ColumnScope.TagSettings(dao: SetDao, sets: List<SetEntry>) {
    var asking by remember { mutableStateOf<Pair<String, List<SetEntry>>?>(null) }
    val byOrder = remember(sets) { taggedSets(sets, byOrder = true) }; val all = remember(sets) { taggedSets(sets) }
    Group {
        SessionRole.entries.forEachIndexed { i, r ->
            if (i > 0) Rule()
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { if (r == SessionRole.NONE) Text(r.label, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium) else { TagChip(r); Text(r.plain.replaceFirstChar { it.uppercase() }, color = Ink, fontSize = 15.sp) }; Caption(r.effect) }
        }
    }
    Caption("You tag an exercise from its menu in the workout log, or in a routine to have it tagged every time. New exercises have no tag.")
    Group {
        CardHead("Your Tags")
        Text(tagCount(sets)?.let { "$it, counted once per workout" } ?: "Nothing is tagged.", color = Ink, fontSize = 15.sp, lineHeight = 21.sp)
        if (byOrder.isNotEmpty()) { QuietButton("Clear Automatic Tags", Modifier.fillMaxWidth()) { asking = "Clear the automatic tags?" to byOrder }; Caption("Versions before 1.1.1 tagged exercises by their order in a workout. This takes those off and keeps the ones you chose or imported.") }
        if (all.isNotEmpty()) QuietButton("Clear All Tags", Modifier.fillMaxWidth(), Red) { asking = "Clear all tags?" to all }
        Caption("To clear just one exercise, open its details.")
    }
    asking?.let { (title, l) -> ConfirmPanel(title, "${plural(l.size, "set")} will have no tag, and your sets themselves stay. Sets that were Secondary then count toward your strength level.", "Clear", { asking = null }) { keep { clearTags(dao, l) } } }
}
