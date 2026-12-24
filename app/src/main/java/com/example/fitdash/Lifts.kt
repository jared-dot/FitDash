package com.example.fitdash

import java.time.LocalDate

/** A way of doing a lift. `factor` turns its weight into the barbell equivalent the standards are written for. */
data class Variant(val id: String, val label: String, val factor: Double) {
    val estimate get() = factor != 1.0
}

private fun presses(barbell: String) = listOf(Variant("barbell", barbell, 1.0), Variant("smith", "Smith machine", 0.9), Variant("machine", "Machine", 0.8),
    Variant("db", "Dumbbells, weight per hand", 1.8))

/**
 * The six lifts the level is built from, with bodyweight multiples for Beginner, Novice, Intermediate, Advanced and Elite.
 * Bench, squat, deadlift and overhead press follow Strength Level's ratios. Incline and pulls are scaled from its pound
 * tables. Elite comes from those pound tables, at 150 to 170 lb
 * for men and 140 lb for women, to the nearest 0.05. Factors for machines sit on the cautious side of the same tables.
 */
enum class Core(val label: String, val men: List<Double>, val women: List<Double>, val variants: List<Variant>) {
    BENCH("Bench Press", listOf(0.5, 0.75, 1.25, 1.75, 2.0), listOf(0.25, 0.5, 0.75, 1.0, 1.45), presses("Barbell")),
    INCLINE_BENCH("Incline Bench", listOf(0.45, 0.65, 1.1, 1.55, 1.75), listOf(0.2, 0.4, 0.65, 0.85, 1.25), presses("Barbell")),
    SQUAT_HACK("Squat / Hack Squat", listOf(0.75, 1.25, 1.5, 2.25, 2.75), listOf(0.5, 0.75, 1.25, 1.5, 2.1),
        listOf(Variant("barbell", "Barbell squat", 1.0), Variant("hack", "Hack squat or squat machine", 0.8), Variant("smith", "Smith machine squat", 0.9))),
    HINGE_RDL("Deadlift / RDL", listOf(1.0, 1.5, 2.0, 2.5, 3.0), listOf(0.5, 1.0, 1.25, 1.75, 2.4),
        listOf(Variant("deadlift", "Deadlift", 1.0), Variant("rdl", "Romanian deadlift", 1.2), Variant("smith_rdl", "Smith machine RDL", 1.05), Variant("db", "Dumbbells, weight per hand", 1.8))),
    PULL_ROW("Pulldown / Row", listOf(0.45, 0.65, 1.05, 1.45, 1.75), listOf(0.3, 0.5, 0.7, 0.9, 1.25),
        listOf(Variant("cable", "Lat pulldown or cable row", 1.0), Variant("barbell", "Barbell row", 1.0), Variant("machine", "Machine or Smith row", 0.9), Variant("db", "Dumbbell row, weight per hand", 1.5))),
    OHP("Overhead Press", listOf(0.35, 0.55, 0.8, 1.1, 1.35), listOf(0.2, 0.35, 0.5, 0.75, 0.95), presses("Barbell"));

    fun variant(id: String) = variants.firstOrNull { it.id == id } ?: variants.first()
    fun ratios(female: Boolean) = if (female) women else men
}

const val OTHER = "OTHER"
/** Saved when the AI was asked and couldn't place a name, so the same name isn't sent again. */
const val UNSURE = "UNSURE"
const val BY_YOU = "You"
const val BY_RULE = "Auto"
/** How rows from the AI are marked in the database, whichever AI it was. */
const val BY_GEMINI = "Gemini"
/** "Untrained" is below the first of the five tiers. Without a primary lift to rate there's no tier at all. */
val tiers = listOf("Untrained", "Beginner", "Novice", "Intermediate", "Advanced", "Elite")
val topTier = tiers.lastIndex

/** What an exercise counts as. `core` is null for exercises that aren't part of the level, such as curls. */
data class Match(val core: Core?, val variant: Variant?, val source: String, val movement: Movement? = null)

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

/** Your own mapping first, then the rules, then a saved AI answer. Null means nobody knows yet. */
fun resolve(name: String, saved: Map<String, ExerciseMapping>): Match? {
    val own = saved[mappingKey(name)]
    fun ExerciseMapping.match(): Match {
        val core = Core.entries.firstOrNull { it.name == lift }
        return Match(core, core?.variant(variant), source, Movement.entries.firstOrNull { it.name == movement })
    }
    if (own?.source == BY_YOU) return own.match()
    return ruleFor(name) ?: own?.takeIf { it.lift != UNSURE }?.match()
}

/**
 * What a tier takes, as an estimated one-rep max in the pounds you load on that variant. This is the only place a variant's
 * factor touches a target, and nothing scales the shown e1RM, so targets, e1RM and the gap between them share one basis.
 */
fun tierTarget(core: Core, tier: Int, variant: Variant, bodyweight: Double, female: Boolean): Double = core.ratios(female)[tier - 1] * bodyweight / variant.factor

/** Where one lift stands. `raw` is your e1RM, and `next` how much more e1RM the next tier takes. */
data class LiftLevel(val core: Core, val set: SetEntry, val variant: Variant, val score: Double, val next: Double?) {
    val raw get() = set.e1rm
    val level get() = score.toInt()
}

data class Strength(val rank: String, val progress: Float, val level: Int, val weekSessions: Int, val pr: String,
    val lifts: List<LiftLevel> = emptyList(), val unmapped: List<String> = emptyList(), val bodyweight: Double = 0.0, val female: Boolean = false,
    val secondary: Map<Core, SetEntry> = emptyMap()) {
    val ranked get() = lifts.isNotEmpty()
    /** The next level up, or null at the top and without a level. */
    val nextRank get() = if (ranked && level < topTier) tiers[level + 1] else null
    /** How far through this level you are, from 0 when you've just reached it to 1 when the next one is due. At the top it stays full. */
    val within get() = if (!ranked) 0f else if (nextRank == null) 1f else (progress - level).coerceIn(0f, 1f)
    /** "38% to Intermediate", which is what the ring shows. Rounded down, so it never says 100% before you're there. */
    val way get() = nextRank?.let { "${(within * 100).toInt()}% to $it" } ?: if (ranked) "The highest level" else null
    val basis get() = "Based on ${lifts.size} of ${Core.entries.size} lifts"
    /** The line under the level. Only the bodyweight goes through `format`, because the % in `way` would be read as the start of another number. */
    val standing get() = "$basis at " + "%.1f".format(bodyweight) + " lbs bodyweight. The level is their average." + way?.let { " $it." }.orEmpty()
}

/** Each core lift's sets from the last 90 days it was trained in that way, best first by barbell equivalent. */
private fun bestSets(sets: List<SetEntry>, matches: Map<String, Match?>): Map<Core, SetEntry> =
    sets.filter { it.weight > 0 }.groupBy { matches[it.exercise]?.core }.mapNotNull { (core, mine) ->
        if (core == null) return@mapNotNull null
        val from = LocalDate.parse(mine.maxOf { it.date }).minusDays(90).toString()
        // Only picks which set to show when variants differ. The e1RM itself is never scaled.
        core to mine.filter { it.date >= from }.maxBy { it.e1rm * (matches[it.exercise]?.variant ?: core.variants.first()).factor }
    }.toMap()

/** The best primary set of each core lift, rated against bodyweight. Secondary sets are left out, so a lift done tired can't pull a tier down. */
fun liftLevels(done: List<SetEntry>, bodyweight: Double, female: Boolean, saved: Map<String, ExerciseMapping>): List<LiftLevel> {
    val matches = done.map { it.exercise }.distinct().associateWith { resolve(it, saved) }
    val best = bestSets(done.filter { it.sessionRole == SessionRole.PRIMARY }, matches)
    return Core.entries.mapNotNull { core ->
        val set = best[core] ?: return@mapNotNull null
        val variant = matches[set.exercise]?.variant ?: core.variants.first()
        val targets = (1..topTier).map { tierTarget(core, it, variant, bodyweight, female) }
        val k = targets.count { set.e1rm >= it }
        val lower = if (k == 0) 0.0 else targets[k - 1]
        LiftLevel(core, set, variant, if (k == topTier) k.toDouble() else k + (set.e1rm - lower) / (targets[k] - lower), if (k == topTier) null else targets[k] - set.e1rm)
    }
}

fun strength(all: List<SetEntry>, bodyweight: Double, today: LocalDate = LocalDate.now(), saved: Map<String, ExerciseMapping> = emptyMap(), female: Boolean = false): Strength {
    val sets = all.filter { it.done && it.reps > 0 && it.date <= today.toString() }
    val weekAgo = today.minusDays(6).toString()
    // The biggest gain on a primary lift. A secondary lift's record is only the headline when there's no other.
    val gains = sets.groupBy { it.exercise.lowercase() to it.sessionRole }.values.mapNotNull { lift ->
        val (recent, older) = lift.partition { it.date >= weekAgo }
        val best = recent.maxByOrNull { it.e1rm } ?: return@mapNotNull null
        val gain = best.e1rm - (older.maxOfOrNull { it.e1rm } ?: return@mapNotNull null)
        if (gain > 0) Triple(gain, best, best.sessionRole == SessionRole.SECONDARY) else null
    }
    val top = gains.filter { !it.third }.maxByOrNull { it.first } ?: gains.maxByOrNull { it.first }
    val pr = if (top == null) "No new e1RM PR in the last 7 days"
        else (if (top.third) "Secondary PR: " else "") + "+%.1f lbs e1RM on %s in the last 7 days".format(top.first, plainName(top.second.exercise))
    val lifts = liftLevels(sets, bodyweight, female, saved)
    val matches = sets.map { it.exercise }.distinct().associateWith { resolve(it, saved) }
    val secondary = bestSets(sets.filter { it.sessionRole == SessionRole.SECONDARY }, matches)
    val p = if (lifts.isEmpty()) 0.0 else lifts.map { it.score }.average()
    val unknown = matches.filterValues { it == null }.keys.map { plainName(it) }.distinctBy { it.lowercase() }
    return Strength(if (lifts.isEmpty()) "No level yet" else tiers[p.toInt()], p.toFloat(), p.toInt(), workoutsThisWeek(all, today), pr, lifts, unknown, bodyweight, female, secondary)
}
