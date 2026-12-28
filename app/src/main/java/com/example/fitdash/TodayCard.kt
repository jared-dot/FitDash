package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.roundToInt

/** A line of the day: what it is, how it stands, and what can be done about it right here. */
@Composable
private fun DayRow(icon: Ico, color: Color, title: String, detail: String, open: () -> Unit, bar: Float? = null, act: (@Composable RowScope.() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open", onClick = open).heightIn(min = 56.dp).padding(start = 16.dp, end = if (act == null) 14.dp else 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon24(icon, null, color, 21.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (bar != null) Bar(bar, color, Modifier.padding(top = 3.dp).fillMaxWidth().height(5.dp))
        }
        if (act != null) act() else Icon24(Ico.Right, null, Faint, 17.dp)
    }

/** The day at a glance, to be done from here: the workout that's planned, water, how you are, doses that are due, and a fast that's running. */
@Composable
fun TodayCard(w: World, f: CardFacts, placed: (Int) -> Unit) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val iso = "$today"
    val minute = rememberMinute()
    val track = rememberTrack()
    val planned = rememberPlanned()
    val book = rememberBook(w.dao)
    val meals by remember(iso) { track.planned(iso, iso) }.collectAsState(emptyList())
    val lines = mutableListOf<@Composable () -> Unit>()
    fun line(draw: @Composable () -> Unit) { lines.add(draw) }

    val done = remember(w.sets, iso) { w.sets.filter { it.date == iso && it.done } }
    val plan = planned[today]?.takeIf { !it.done }
    val trained = remember(w.sets, today) { startOfWeek(today).let { m -> workoutDays(w.sets).count { it >= m && it <= today } } }
    line {
        if (done.isNotEmpty()) DayRow(Ico.Dumbbell, Pink, "Workout Logged", "${done.map { it.exercise }.distinct().size.let { if (it == 1) "1 exercise" else "$it exercises" }}, ${done.size} sets", w.openLog)
        else if (plan != null) DayRow(Ico.Dumbbell, Pink, book.nameOf(plan.day), plan.title, w.openLog) { QuietButton("Start") { keep { startPlanned(context, w.dao, book, plan.day, w.sets, w.movements) }; w.openLog() } }
        else DayRow(Ico.Dumbbell, Pink, if (planned.isEmpty()) "Workout" else "Rest Day", "$trained of ${w.t.gym} workouts this week" + (planned.filterKeys { it > today }.minByOrNull { it.key }?.let { ", next ${dayTitle(it.key)}" } ?: ""), w.openLog)
    }

    val cup = waterCups(context).first()
    line { DayRow(Ico.Drop, Blue, "Water", "${waterText(context, f.water)} of ${waterText(context, f.waterGoal)}", { w.go(Place.WATER) }, (f.water / f.waterGoal).toFloat()) {
        IconBtn(Ico.Plus, "Add ${waterText(context, cup)} of water", Blue) { keep { addWater(context, cup) } } } }

    val mine = f.daily.filter { it.date == iso }
    val mood = mine.firstOrNull { it.kind == TrackKind.MOOD }
    val answers = mine.count { r -> CheckIn.entries.any { it.key == r.kind } }
    line {
        if (mood == null) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon24(Ico.Smile, null, Violet, 21.dp); Text("How are you today?", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
            MoodRow(today, null)
        } else DayRow(Ico.Smile, Violet, moods[mood.value.roundToInt().coerceIn(1, 5) - 1] + " Day", if (answers == 0) "Add energy, stress or soreness" else if (answers == 1) "1 check-in answer" else "$answers check-in answers", { w.open(Section.WELLNESS) })
    }

    // Doses from an hour ahead on, until they're answered
    val due = f.meds.filter { it.active }.flatMap { m -> m.minutes.map { m to it } }.filter { (m, at) -> at <= minute + 60 && f.taken.none { it.second == m.id.toDouble() && it.third == at.toDouble() } }.sortedBy { it.second }
    due.take(3).forEach { (m, at) -> line { DayRow(Ico.Dose, Teal, m.name + if (m.dose.isBlank()) "" else ", ${m.dose}", clock(at), { w.go(Place.MEDS) }) {
        IconBtn(Ico.Close, "Skip ${m.name}", Muted) { keep { track.dose(m, iso, at, false, System.currentTimeMillis()) } }
        IconBtn(Ico.Check, "Take ${m.name}", Teal) { keep { track.dose(m, iso, at, true, System.currentTimeMillis()) } } } } }

    f.fast?.let { fast -> val gone = ((System.currentTimeMillis() - fast.start) / 60_000).toInt().coerceAtLeast(0)
        line { DayRow(Ico.Clock, Gold, if (gone < fast.goal) "Fasting, ${hm(fast.goal - gone)} to go" else "Fasting Goal Reached", "Since ${clockOf(fast.start)}", { w.go(Place.FASTING) }, gone / fast.goal.toFloat()) } }

    meals.filter { !it.logged }.takeIf { it.isNotEmpty() }?.let { l -> line { DayRow(Ico.Fork, Gold, if (l.size == 1) "Planned: ${l.first().name}" else "${l.size} Planned Meals", l.map { it.macros }.total().short(), { w.open(Section.PLAN) }) } }

    Column(Modifier.onGloballyPositioned { placed(it.positionInParent().y.roundToInt()) }.fillMaxWidth().card()) { lines.forEachIndexed { i, line -> if (i > 0) Rule(); line() } }
}

/** Five answers side by side. A second tap on the same one takes it back. */
@Composable
fun MoodRow(date: LocalDate, now: Int?) {
    val track = rememberTrack()
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        moods.forEachIndexed { i, m ->
            val on = now == i + 1
            val fill = fillOf(moodColors[i])
            Column(Modifier.weight(1f).clip(SmallShape).background(if (on) fill else Well).semantics { contentDescription = "Mood $m" }.tap { keep { answer(track, date, TrackKind.MOOD, if (on) null else i + 1) } }.padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${i + 1}", color = if (on) textOn(fill) else Ink, fontSize = 17.sp, textAlign = TextAlign.Center); Text(m, color = if (on) textOn(fill) else Muted, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}
