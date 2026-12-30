package com.example.fitdash

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/*
 * A night from falling asleep to waking up: which stage came when. It's kept as text next to that day's other numbers, so a night you slept weeks ago can still be looked at.
 */

/** From the top of the chart to its bottom. RESTLESS lies over the others, because you can move around in any of them. */
enum class SleepStage(val mark: Char, val label: String) { AWAKE('A', "Total awake"), RESTLESS('S', "Restlessness"), REM('R', "REM"), LIGHT('L', "Light"), DEEP('D', "Deep") }

/** One stretch, in seconds from the start of the night. */
data class NightPart(val stage: SleepStage, val from: Int, val to: Int) { val length get() = to - from }

/** `start` and `end` are in seconds since 1970. */
data class NightLine(val start: Long, val end: Long, val parts: List<NightPart>) {
    val length get() = (end - start).toInt()
    fun minutes(stage: SleepStage): Int = (parts.filter { it.stage == stage }.sumOf { it.length } / 60.0).roundToInt()
    fun text() = "$start;$end;" + parts.joinToString(",") { "${it.stage.mark}${it.from}-${it.to}" }

    companion object {
        fun read(text: String?): NightLine? = runCatching {
            val (a, b, l) = text!!.split(";")
            NightLine(a.toLong(), b.toLong(), l.split(",").map { p -> val (from, to) = p.drop(1).split("-"); NightPart(SleepStage.entries.first { it.mark == p[0] }, from.toInt(), to.toInt()) }).takeIf { it.length > 0 }
        }.getOrNull()

        /** Null when nothing in it says how deep you slept, because then there's nothing to draw. */
        fun of(start: Instant, end: Instant, stages: List<Triple<SleepStage, Instant, Instant>>): NightLine? {
            val from = start.epochSecond; val length = (end.epochSecond - from).toInt()
            val parts = stages.map { (s, a, b) -> NightPart(s, (a.epochSecond - from).toInt().coerceIn(0, length.coerceAtLeast(0)), (b.epochSecond - from).toInt().coerceIn(0, length.coerceAtLeast(0))) }.filter { it.length > 0 }.sortedBy { it.from }
            if (length <= 0 || parts.none { it.stage == SleepStage.REM || it.stage == SleepStage.LIGHT || it.stage == SleepStage.DEEP }) return null
            // Some trackers write one stretch in several pieces
            val joined = mutableListOf<NightPart>()
            for (p in parts) { val i = joined.indexOfLast { it.stage == p.stage }; if (i >= 0 && p.from <= joined[i].to + 1 && joined.drop(i + 1).all { it.stage == SleepStage.RESTLESS || p.stage == SleepStage.RESTLESS }) joined[i] = joined[i].copy(to = maxOf(joined[i].to, p.to)) else joined += p }
            return NightLine(from, end.epochSecond, joined)
        }
    }
}

/** The night of the sample data. */
fun sampleNight(today: java.time.LocalDate = java.time.LocalDate.now()): SleepNight {
    val order = "A4 L26 D24 L14 D12 L38 R52 L30 D38 L12 R14 L70 A12 L44 D18 R52 L41 A5".split(" ").map { x -> SleepStage.entries.first { it.mark == x[0] } to x.drop(1).toInt() * 60 }
    val length = order.sumOf { it.second }; val end = today.atTime(7, 25).atZone(ZoneId.systemDefault()).toEpochSecond()
    var at = 0
    val line = NightLine(end - length, end, order.map { (s, n) -> NightPart(s, at, at + n).also { at += n } } + listOf(1500 to 60, 9300 to 120, 14_460 to 240, 15_000 to 90, 15_600 to 300, 24_000 to 60).map { (from, n) -> NightPart(SleepStage.RESTLESS, from, from + n) })
    fun m(s: SleepStage) = line.minutes(s)
    return SleepNight(m(SleepStage.DEEP) + m(SleepStage.REM) + m(SleepStage.LIGHT), 22 * 60 + 59, 7 * 60 + 25, m(SleepStage.DEEP), m(SleepStage.REM), m(SleepStage.LIGHT), m(SleepStage.AWAKE), line)
}

/** Where one stage goes over into another. */
data class NightStep(val at: Int, val from: SleepStage, val to: SleepStage)

/** Only between stretches of at least `least` seconds. The many tiny ones would turn into a thicket of lines. */
fun nightSteps(l: NightLine, least: Int = maxOf(150, l.length / 90)): List<NightStep> =
    l.parts.filter { it.stage != SleepStage.RESTLESS && it.length >= least }.zipWithNext().filter { (a, b) -> a.stage != b.stage && b.from - a.to <= 240 }.map { (a, b) -> NightStep(b.from, a.stage, b.stage) }

/**
 * FitDash's own score for a night, up to 100: half of it for time asleep against your goal, a quarter for deep and REM sleep, and a quarter for how little of the night you lay awake.
 * The scores of Google Health and RingConn stay in their apps. Null when the night has no stages.
 */
fun sleepScoreOf(asleep: Double, goal: Double, deep: Double?, rem: Double?, awake: Double?): Int? {
    if (deep == null || rem == null || awake == null || asleep <= 0 || goal <= 0) return null
    val long = ((asleep / goal - 0.4) / 0.6).coerceIn(0.0, 1.0); val good = ((deep + rem) / asleep / 0.45).coerceIn(0.0, 1.0); val calm = ((asleep / (asleep + awake) - 0.65) / 0.27).coerceIn(0.0, 1.0)
    return (50 * long + 25 * good + 25 * calm).roundToInt()
}
/** The day with that score, so the Sleep card, the Sleep page and the coach all have the same one. */
fun Day.scored(goal: Int): Day = copy(sleepScore = night?.let { sleepScoreOf(it.minutes.toDouble(), goal.toDouble(), it.deep?.toDouble(), it.rem?.toDouble(), it.awake?.toDouble()) })
fun scoreWord(score: Int) = if (score >= 90) "Excellent" else if (score >= 80) "Good" else if (score >= 60) "Fair" else "Poor"
const val SCORE_NOTE = "FitDash works this out itself, because Google Health and RingConn don't share theirs. Up to 50 points are for time asleep against your goal, 25 for deep and REM sleep, and 25 for how little of the night you lay awake. From 80 it's good, and from 90 excellent.\n\nWatches and rings estimate stages from movement and heart rate, so read it as a trend."

/** The same five colors on every look, because they're about the night and not about the app. */
private fun stageColor(s: SleepStage, dark: Boolean): Color = when (s) {
    SleepStage.AWAKE -> if (dark) Color(0xFFF29BB2) else Color(0xFFDB5479); SleepStage.RESTLESS -> if (dark) Color(0xFF6BCB77) else Color(0xFF2B9A4A)
    SleepStage.REM -> if (dark) Color(0xFFBFE5FB) else Color(0xFF45ABDF); SleepStage.LIGHT -> if (dark) Color(0xFF97B5F8) else Color(0xFF5A80EC); SleepStage.DEEP -> if (dark) Color(0xFF8A63C6) else Color(0xFF6A3FB5)
}

private fun clockAt(second: Long) = Instant.ofEpochSecond(second).atZone(ZoneId.systemDefault()).let { clock(it.hour * 60 + it.minute) }

/** One row for each stage, a block for each stretch of it, and thin lines where one goes over into the next. Restlessness only has a row when the source shares it. */
@Composable
fun Hypnogram(l: NightLine) {
    val dark = Look.now.dark; val track = Ink.copy(alpha = 0.06f)
    val rows = remember(l) { SleepStage.entries.filter { it != SleepStage.RESTLESS || l.parts.any { p -> p.stage == it } } }
    val steps = remember(l) { nightSteps(l) }
    // Where each row's track begins and how wide its words are, as they were last laid out
    val tops = remember(l) { FloatArray(rows.size) }; val words = remember(l) { FloatArray(rows.size) }
    val said = "Sleep stages from ${clockAt(l.start)} to ${clockAt(l.end)}: " + rows.joinToString { "${it.label} ${hm(l.minutes(it))}" }
    Column(Modifier.fillMaxWidth().semantics { contentDescription = said }) {
        Layout({ rows.forEach { s -> Text("${s.label} • ${hm(l.minutes(s))}", color = Ink, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1) } }, Modifier.fillMaxWidth().drawBehind {
            val high = 24.dp.toPx(); val round = CornerRadius(high / 2)
            fun x(second: Int) = size.width * second / l.length
            // The lines first, so the blocks lie over their ends
            steps.forEach { s ->
                val a = rows.indexOf(s.from); val b = rows.indexOf(s.to); val up = minOf(a, b); val down = maxOf(a, b)
                val at = x(s.at).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                val begin = tops[up] + high; val end = tops[down]
                val ink = Brush.verticalGradient(listOf(stageColor(rows[up], dark).copy(alpha = 0.5f), stageColor(rows[down], dark).copy(alpha = 0.5f)), begin, end)
                var y = begin
                for (r in up + 1..down) {
                    // Not through the words of a row
                    val name = tops[r] - 25.dp.toPx()
                    if (at < words[r] + 6.dp.toPx()) { if (name > y) drawRect(ink, Offset(at - 1.dp.toPx(), y), Size(2.dp.toPx(), name - y)); y = tops[r] - 3.dp.toPx() }
                }
                if (end > y) drawRect(ink, Offset(at - 1.dp.toPx(), y), Size(2.dp.toPx(), end - y))
            }
            rows.forEachIndexed { r, s ->
                val top = tops[r]
                val pill = Path().apply { addRoundRect(RoundRect(Rect(0f, top, size.width, top + high), round)) }
                drawPath(pill, track)
                clipPath(pill) {
                    l.parts.filter { it.stage == s }.forEach { p ->
                        val left = x(p.from); val wide = (x(p.to) - left).coerceAtLeast(1.5.dp.toPx())
                        val c = CornerRadius(minOf(9.dp.toPx(), wide / 2))
                        // Square where a line leaves it, and round everywhere else
                        val into = steps.firstOrNull { it.to == s && it.at == p.from }; val out = steps.firstOrNull { it.from == s && it.at in p.to..p.to + 240 }
                        fun corner(other: SleepStage?, above: Boolean) = if (other != null && (other.ordinal < s.ordinal) == above) CornerRadius.Zero else c
                        drawPath(Path().apply { addRoundRect(RoundRect(Rect(left, top, left + wide, top + high), topLeft = corner(into?.from, true), topRight = corner(out?.to, true), bottomRight = corner(out?.to, false), bottomLeft = corner(into?.from, false))) }, stageColor(s, dark))
                    }
                }
            }
        }) { names, c ->
            val texts = names.map { it.measure(Constraints(maxWidth = c.maxWidth)) }
            val high = 24.dp.roundToPx(); val near = 5.dp.roundToPx(); val apart = 15.dp.roundToPx()
            var y = 0
            val at = texts.mapIndexed { i, t -> val here = y; tops[i] = (y + t.height + near).toFloat(); words[i] = t.width.toFloat(); y += t.height + near + high + if (i < texts.lastIndex) apart else 0; here }
            layout(c.maxWidth, y) { texts.forEachIndexed { i, t -> t.placeRelative(0, at[i]) } }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) { listOf(l.start, (l.start + l.end) / 2, l.end).forEach { Text(clockAt(it), color = Muted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1) } }
    }
}

/** The score and the time asleep, side by side, with a word on each. */
@Composable
fun SleepTiles(asleep: Double, goal: Double, score: Int?, explain: () -> Unit) = Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    @Composable fun Tile(name: String, value: String, word: String, good: Boolean, modifier: Modifier) = Column(modifier.weight(1f).fillMaxHeight().card().then(if (name == "Sleep score") Modifier.tap(explain) else Modifier).padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(name, color = Muted, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Text(value, color = Ink, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        val tint = if (good) Green else Gold
        Text(word, Modifier.clip(Pill).background(tint.copy(alpha = if (Look.now.dark) 0.18f else 0.14f)).padding(horizontal = 10.dp, vertical = 4.dp), color = onTint(tint), fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
    if (score != null) Tile("Sleep score", "$score", scoreWord(score), score >= 80, Modifier)
    Tile("Sleep duration", hm(asleep.roundToInt()), if (asleep >= goal) "Goal met" else "Goal not met", asleep >= goal, Modifier)
}
