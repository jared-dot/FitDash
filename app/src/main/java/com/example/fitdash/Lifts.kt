package com.example.fitdash

import java.time.LocalDate

/** A way of doing a lift. `factor` turns its weight into the barbell equivalent the standards are written for. */
data class Variant(val id: String, val label: String, val factor: Double) {
    val estimate get() = factor != 1.0
}

private fun presses(barbell: String) = listOf(Variant("barbell", barbell, 1.0), Variant("smith", "Smith machine", 0.9), Variant("machine", "Machine", 0.8),
    Variant("db", "Dumbbells, weight per hand", 1.8))

/**
 * The six lifts the level is built from, with bodyweight multiples for Beginner, Novice, Intermediate and Advanced.
 * Bench, squat, deadlift and overhead press follow Strength Level's ratios. Incline and pulls are scaled from its pound
 * tables. Factors for machines sit on the cautious side of the same tables.
 */
enum class Core(val label: String, val men: List<Double>, val women: List<Double>, val variants: List<Variant>) {
    BENCH("Bench Press", listOf(0.5, 0.75, 1.25, 1.75), listOf(0.25, 0.5, 0.75, 1.0), presses("Barbell")),
    INCLINE_BENCH("Incline Bench", listOf(0.45, 0.65, 1.1, 1.55), listOf(0.2, 0.4, 0.65, 0.85), presses("Barbell")),
    SQUAT_HACK("Squat / Hack Squat", listOf(0.75, 1.25, 1.5, 2.25), listOf(0.5, 0.75, 1.25, 1.5),
        listOf(Variant("barbell", "Barbell squat", 1.0), Variant("hack", "Hack squat or squat machine", 0.8), Variant("smith", "Smith machine squat", 0.9))),
    HINGE_RDL("Deadlift / RDL", listOf(1.0, 1.5, 2.0, 2.5), listOf(0.5, 1.0, 1.25, 1.75),
        listOf(Variant("deadlift", "Deadlift", 1.0), Variant("rdl", "Romanian deadlift", 1.2), Variant("smith_rdl", "Smith machine RDL", 1.05), Variant("db", "Dumbbells, weight per hand", 1.8))),
    PULL_ROW("Pulldown / Row", listOf(0.45, 0.65, 1.05, 1.45), listOf(0.3, 0.5, 0.7, 0.9),
        listOf(Variant("cable", "Lat pulldown or cable row", 1.0), Variant("barbell", "Barbell row", 1.0), Variant("machine", "Machine or Smith row", 0.9), Variant("db", "Dumbbell row, weight per hand", 1.5))),
    OHP("Overhead Press", listOf(0.35, 0.55, 0.8, 1.1), listOf(0.2, 0.35, 0.5, 0.75), presses("Barbell"));

    fun variant(id: String) = variants.firstOrNull { it.id == id } ?: variants.first()
    fun ratios(female: Boolean) = if (female) women else men
}

const val OTHER = "OTHER"
const val BY_YOU = "You"
const val BY_RULE = "Auto"
const val BY_GEMINI = "Gemini"
val tiers = listOf("Untrained", "Beginner", "Novice", "Intermediate", "Advanced")

/** What an exercise counts as. `core` is null for exercises that aren't part of the level, such as curls. */
data class Match(val core: Core?, val variant: Variant?, val source: String)

/** "🟥 Lat Pulldown (Primary)" and "Lat Pulldown (Light)" share one key, so one mapping covers both. */
fun mappingKey(name: String): String = plainName(name).lowercase()

private val notCore = Regex("\\b(curls?|raises?|fly|flye|flyes|flies|crossovers?|pec deck|extensions?|push ?downs?|skull ?crushers?|dips?|calf|calves|crunch|crunches|sit ?ups?|plank|" +
    "shrugs?|face pulls?|lunges?|split squats?|step ?ups?|hip thrusts?|glutes?|kick ?backs?|pull ?overs?|abduct\\w*|adduct\\w*|carry|walk|rollout|wrist|leg press|good ?mornings?|upright|" +
    "push press|push ?ups?|pull ?ups?|chin ?ups?|goblet|single leg|one leg|straight arm|rowing|rower|decline|rack pulls?|treadmill|bike|elliptical|stretch\\w*|sissy|twists?|woodchop\\w*)\\b")

/** Plain keyword rules, so the same name always gets the same answer. Null when nothing fits. */
fun ruleFor(name: String): Match? {
    val n = mappingKey(name).replace(Regex("[-/.&]"), " ").replace(Regex("\\s+"), " ")
    fun has(pattern: String) = Regex("\\b($pattern)\\b").containsMatchIn(n)
    if (n.isBlank()) return null
    if (notCore.containsMatchIn(n)) return Match(null, null, BY_RULE)
    val smith = has("smith")
    val dumbbell = has("dumbbells?|db")
    val machine = has("machine|hammer strength|plate loaded|lever")
    fun match(core: Core, id: String) = Match(core, core.variant(id), BY_RULE)
    fun press(core: Core, usual: String = "barbell") = match(core, if (smith) "smith" else if (dumbbell) "db" else if (machine) "machine" else usual)
    return when {
        has("hack|pendulum squat") -> match(Core.SQUAT_HACK, "hack")
        has("squats?") -> match(Core.SQUAT_HACK, if (smith) "smith" else if (machine || has("belt")) "hack" else "barbell")
        has("romanian|rdls?|stiff leg|stiff legged") -> match(Core.HINGE_RDL, if (dumbbell) "db" else if (smith) "smith_rdl" else "rdl")
        has("dead ?lifts?") -> match(Core.HINGE_RDL, if (dumbbell) "db" else if (smith) "smith_rdl" else "deadlift")
        has("pull ?downs?") -> match(Core.PULL_ROW, "cable")
        has("rows?") -> match(Core.PULL_ROW, if (has("cable")) "cable" else if (dumbbell || has("one arm|single arm")) "db" else if (machine || smith) "machine" else if (has("seated|low")) "cable" else "barbell")
        has("incline") && has("bench|press") -> press(Core.INCLINE_BENCH)
        has("(overhead|shoulder|military|strict) press|ohp|arnold|seated dumbbell press") -> press(Core.OHP)
        has("chest press") -> press(Core.BENCH, "machine")
        has("bench|floor press|flat press") -> press(Core.BENCH)
        else -> null
    }
}

/** Your own mapping first, then the rules, then a saved Gemini answer. Null means nobody knows yet. */
fun resolve(name: String, saved: Map<String, ExerciseMapping>): Match? {
    val own = saved[mappingKey(name)]
    fun ExerciseMapping.match(): Match {
        val core = Core.entries.firstOrNull { it.name == lift }
        return Match(core, core?.variant(variant), source)
    }
    if (own?.source == BY_YOU) return own.match()
    return ruleFor(name) ?: own?.match()
}

/** Where one lift stands. `raw` is your e1RM, and `next` how much more of it the next tier takes, both in the pounds you load. */
data class LiftLevel(val core: Core, val set: SetEntry, val variant: Variant, val score: Double, val next: Double?) {
    val raw get() = set.e1rm
    val level get() = score.toInt()
}

data class Strength(val rank: String, val progress: Float, val level: Int, val weekSessions: Int, val pr: String,
    val lifts: List<LiftLevel> = emptyList(), val unmapped: List<String> = emptyList(), val bodyweight: Double = 0.0, val female: Boolean = false) {
    val ranked get() = lifts.isNotEmpty()
    val basis get() = "Based on ${lifts.size} of ${Core.entries.size} lifts"
}

/** The best set of each core lift over the last 90 days it was trained, rated against bodyweight. */
fun liftLevels(done: List<SetEntry>, bodyweight: Double, female: Boolean, saved: Map<String, ExerciseMapping>): List<LiftLevel> {
    val matches = done.map { it.exercise }.distinct().associateWith { resolve(it, saved) }
    val byCore = done.filter { it.weight > 0 }.groupBy { matches[it.exercise]?.core }
    return Core.entries.mapNotNull { core ->
        val sets = byCore[core] ?: return@mapNotNull null
        val from = LocalDate.parse(sets.maxOf { it.date }).minusDays(90).toString()
        fun variant(s: SetEntry) = matches[s.exercise]?.variant ?: core.variants.first()
        val best = sets.filter { it.date >= from }.maxBy { it.e1rm * variant(it).factor }
        val factor = variant(best).factor
        val ratios = core.ratios(female)
        val ratio = best.e1rm * factor / bodyweight
        val k = ratios.count { ratio >= it }
        val lower = if (k == 0) 0.0 else ratios[k - 1]
        LiftLevel(core, best, variant(best), if (k == 4) 4.0 else k + (ratio - lower) / (ratios[k] - lower),
            if (k == 4) null else ratios[k] * bodyweight / factor - best.e1rm)
    }
}

fun strength(all: List<SetEntry>, bodyweight: Double, today: LocalDate = LocalDate.now(), saved: Map<String, ExerciseMapping> = emptyMap(), female: Boolean = false): Strength {
    val sets = all.filter { it.done && it.reps > 0 && it.date <= today.toString() }
    val weekAgo = today.minusDays(6).toString()
    var pr = "No new e1RM PR in the last 7 days"
    var bestGain = 0.0
    for (lift in sets.groupBy { it.exercise.lowercase() }.values) {
        val (recent, older) = lift.partition { it.date >= weekAgo }
        val best = recent.maxByOrNull { it.e1rm } ?: continue
        val previous = older.maxOfOrNull { it.e1rm } ?: continue
        val gain = best.e1rm - previous
        if (gain > bestGain) { bestGain = gain; pr = "+%.1f lbs e1RM on %s in the last 7 days".format(gain, plainName(best.exercise)) }
    }
    val lifts = liftLevels(sets, bodyweight, female, saved)
    val p = if (lifts.isEmpty()) 0.0 else lifts.map { it.score }.average()
    val unknown = sets.map { it.exercise }.distinct().filter { resolve(it, saved) == null }.map { plainName(it).ifEmpty { it } }.distinct()
    return Strength(if (lifts.isEmpty()) "No level yet" else tiers[p.toInt()], p.toFloat(), p.toInt(), workoutsThisWeek(all, today), pr, lifts, unknown, bodyweight, female)
}
