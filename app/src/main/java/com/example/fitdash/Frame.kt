package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/*
 * What the parts of every tab have in common, so all of them start the same way: the tabs at the very top, under them the time a page is about, and next to that
 * what can be done there. There's no title, because the lit tabs say it already. A screen reader still hears one.
 * Only Liquid Glass has a large one, the way an iPhone does, until you scroll.
 */

/** The top of a part of a tab. The tabs stay where they are from one part to the next. `period` and `actions` share the row under them, on the parts that have them. */
@Composable
fun SectionTop(section: Section, open: (Section) -> Unit, back: () -> Unit, period: (@Composable () -> Unit)? = null, actions: (@Composable RowScope.() -> Unit)? = null) {
    val docked = LocalDocked.current
    if (docked && Look.now.glass) { Spacer(Modifier.height(6.dp)); LargeTitle(section.tab.label) }
    Row(Modifier.fillMaxWidth().padding(top = if (docked && Look.now.glass) 0.dp else 6.dp, bottom = 8.dp).semantics { paneTitle = section.title }, verticalAlignment = Alignment.CenterVertically) {
        // Where a bar at the bottom leads home, there's no need for a way back
        if (!docked) { LoneBtn(Ico.Left, "Back to dashboard", onClick = back); Spacer(Modifier.width(if (Look.now.glass) 8.dp else 2.dp)) }
        SectionTabs(section, Modifier.weight(1f), open)
    }
    if (period != null) Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { period() }
        if (actions != null) Row(Modifier.barRow(), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** The way from one part of a tab to the next. */
@Composable
fun SectionTabs(now: Section, modifier: Modifier = Modifier, open: (Section) -> Unit) {
    val all = Section.of(now.tab)
    // Each part is a page of its own, so where the plate comes from has to be kept outside of them
    val from = remember { LastPart.at[now.tab] ?: all.indexOf(now) }
    SideEffect { LastPart.at[now.tab] = all.indexOf(now) }
    Segments(all.map { it.label }, all.indexOf(now), modifier, compact = true, from = from) { if (all[it] != now) open(all[it]) }
}

private object LastPart { val at = HashMap<Tab, Int>() }

/**
 * The time a page is about, with a step to either side of it. It looks the same for a day, a night or a week, on every tab. `later` is off where the next one is out of
 * reach. `reset` is there while it's away from now, and leads back. `tap` is what the words do, such as opening a calendar. `marks` puts a dot on an arrow that leads somewhere worth a look.
 * `menu` opens under the words.
 */
@Composable
fun PeriodBar(label: String, unit: String, modifier: Modifier = Modifier, later: Boolean = true, color: Color = Ink, marks: Pair<Boolean, Boolean> = false to false, reset: (() -> Unit)? = null, tap: (() -> Unit)? = null, menu: @Composable () -> Unit = {}, step: (Int) -> Unit) =
    Row(modifier.fillMaxWidth().barRow(), verticalAlignment = Alignment.CenterVertically) {
        Arrow(Ico.Left, "Previous $unit", true, marks.first) { step(-1) }
        Box(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().clip(SmallShape).then(if (tap != null) Modifier.clickable(onClickLabel = "Pick a $unit", role = Role.Button, onClick = tap) else Modifier).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f, fill = false), color = color, fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // Only where the words lead somewhere
                if (tap != null) Icon24(Ico.Down, null, Muted, 14.dp)
            }
            menu()
        }
        if (reset != null) Box(Modifier.size(34.dp, 48.dp).clip(SmallShape).clickable(role = Role.Button, onClick = reset), contentAlignment = Alignment.Center) { Icon24(Ico.Return, if (unit == "week") "Go to this week" else "Go to today", Accent, 19.dp) }
        Arrow(Ico.Right, "Next $unit", later, marks.second) { step(1) }
    }

@Composable
private fun Arrow(icon: Ico, label: String, on: Boolean, mark: Boolean, step: () -> Unit) = Box {
    if (on) IconBtn(icon, label, onClick = step) else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Icon24(icon, null, Faint) }
    if (mark) Box(Modifier.align(Alignment.TopEnd).padding(9.dp).size(7.dp).clip(CircleShape).background(Gold).semantics { contentDescription = "Meals are waiting there" })
}

/** One day, with a calendar behind its name. Tomorrow can't be reached, unless `ahead` allows it. */
@Composable
fun DayBar(date: LocalDate, ahead: Long = 0, title: (LocalDate) -> String = ::dayTitle, change: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    var calendar by remember { mutableStateOf(false) }
    PeriodBar(title(date), "day", later = date < today.plusDays(ahead), reset = if (date != today) ({ change(today) }) else null, tap = { calendar = true }) { change(date.plusDays(it.toLong())) }
    if (calendar) CalendarPanel(emptySet(), date, { calendar = false }) { calendar = false; change(minOf(it, today.plusDays(ahead))) }
}

private val weekStart = DateTimeFormatter.ofPattern("MMM d")
fun weekTitle(monday: LocalDate): String = when (daysBetween(startOfWeek(LocalDate.now()), monday) / 7) { 0 -> "This Week"; -1 -> "Last Week"; 1 -> "Next Week"; else -> "Week of ${monday.format(weekStart)}" }
/** The same inside a sentence. */
fun weekWords(monday: LocalDate): String = weekTitle(monday).let { if (it.startsWith("Week of")) it.replaceFirstChar { c -> c.lowercase() } else it.lowercase() }

/** The first and the last day of a week, such as "Dec 22 – 28". */
fun weekRange(monday: LocalDate): String = monday.plusDays(6).let { "${monday.format(weekStart)} – ${if (it.month == monday.month) "${it.dayOfMonth}" else it.format(weekStart)}" }

/** "This Week", "Last Week", and the days of any other one, which say which week it is without counting. */
fun weekName(monday: LocalDate): String = if (daysBetween(startOfWeek(LocalDate.now()), monday) / 7 in -1..0) weekTitle(monday) else weekRange(monday)

/** One week, with a calendar behind its name. `at` counts from this one, so -1 is the last. The weeks ahead are only there where something can be planned. */
@Composable
fun WeekBar(at: Int, ahead: Boolean = false, change: (Int) -> Unit) {
    val now = startOfWeek(LocalDate.now()); val monday = now.plusWeeks(at.toLong())
    var calendar by remember { mutableStateOf(false) }
    PeriodBar(weekTitle(monday), "week", later = ahead || at < 0, reset = if (at != 0) ({ change(0) }) else null, tap = { calendar = true }) { change(at + it) }
    if (calendar) CalendarPanel(emptySet(), monday, { calendar = false }) { calendar = false; change((daysBetween(now, startOfWeek(it)) / 7).let { n -> if (ahead) n else minOf(n, 0) }) }
}

/** One day or a whole week. The words open a short list: which of the two, the way back to now, and a calendar. So it takes one row, where it used to take three. */
@Composable
fun SpanBar(date: LocalDate, week: Boolean, ahead: Long, span: (Boolean) -> Unit, change: (LocalDate) -> Unit) {
    val today = LocalDate.now(); val monday = startOfWeek(date); val current = startOfWeek(today)
    var open by remember { mutableStateOf(false) }; var calendar by remember { mutableStateOf(false) }
    PeriodBar(if (week) weekName(monday) else dayTitle(date), if (week) "week" else "day", later = if (week) monday < current else date < today.plusDays(ahead), tap = { open = true }, menu = {
        Menu(open, { open = false }) {
            MenuItem("Day", selected = !week) { open = false; span(false) }
            MenuItem("Week", selected = week) { open = false; span(true) }
            if (if (week) monday != current else date != today) MenuItem(if (week) "Go to This Week" else "Go to Today", color = Accent) { open = false; change(today) }
            MenuItem("Pick Date…", color = Accent) { open = false; calendar = true }
        }
    }) { step -> change(if (week) minOf(date.plusWeeks(step.toLong()), today) else date.plusDays(step.toLong())) }
    if (calendar) CalendarPanel(emptySet(), date, { calendar = false }) { calendar = false; change(minOf(it, if (week) today else today.plusDays(ahead))) }
}

/** A search field in the same shape and material as the bars next to it. */
@Composable
fun SearchBar(query: String, hint: String, modifier: Modifier = Modifier, go: (() -> Unit)? = null, change: (String) -> Unit) = Row(modifier.fillMaxWidth().barRow().heightIn(min = 48.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon24(Ico.Search, null, Muted, 19.dp)
    BasicTextField(query, change, Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 12.dp).semantics { contentDescription = hint }, singleLine = true, textStyle = LocalTextStyle.current.copy(color = Ink, fontSize = 16.sp), cursorBrush = SolidColor(Accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { if (go != null) go() else defaultKeyboardAction(ImeAction.Search) }), decorationBox = { field -> Box(contentAlignment = Alignment.CenterStart) { if (query.isEmpty()) Text(hint, color = Muted, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); field() } })
    if (query.isNotEmpty()) IconBtn(Ico.Close, "Clear the search", Muted) { change("") }
}

/** Leads to a page with more about a card. It's a line of text, so the buttons that do something stand out from the ways that lead on. */
@Composable
fun More(text: String, modifier: Modifier = Modifier, color: Color = Accent, open: () -> Unit) = Row(modifier.clip(SmallShape).clickable(role = Role.Button, onClick = open).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
    Text(text, color = color, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis); Icon24(Ico.Right, null, color, 14.dp)
}

/** Two of them share a line, one at each end. */
@Composable
fun MoreRow(vararg links: Pair<String, () -> Unit>) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { links.forEach { (text, act) -> More(text, Modifier.weight(1f, fill = false), open = act) } }

/** The heading over some cards, with what adds another one at its end. */
@Composable
fun AreaTitle(text: String, add: String? = null, act: () -> Unit = {}) = Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f), color = Ink, fontSize = 20.sp, lineHeight = 26.sp, fontFamily = TitleFont, fontWeight = Heavy)
    if (add != null) Row(Modifier.clip(ButtonShape).clickable(role = Role.Button, onClick = act).heightIn(min = 44.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Icon24(Ico.Plus, null, Accent, 17.dp); Text(add, color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
}

/** Where there's nothing yet: what will be there, and the one thing that starts it. */
@Composable
fun Empty(icon: Ico, title: String, text: String, action: String? = null, second: Pair<String, () -> Unit>? = null, act: () -> Unit = {}) = Group {
    Box(Modifier.size(42.dp).clip(CircleShape).background(Accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon24(icon, null, Accent, 21.dp) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) { Text(title, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Text(text, color = Muted, fontSize = 14.sp, lineHeight = 20.sp) }
    if (action != null) MainButton(action, Modifier.fillMaxWidth(), onClick = act)
    if (second != null) QuietButton(second.first, Modifier.fillMaxWidth(), onClick = second.second)
}
