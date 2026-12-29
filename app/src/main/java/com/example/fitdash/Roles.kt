package com.example.fitdash

/**
 * Whether an exercise was done fresh or tired that day. You're the one who says so: nothing here follows from the order of a workout. Sets without a tag count
 * like primary ones, and only the ones marked secondary stay out of the strength level. They still count as volume and for their own records.
 * `plain` says it in everyday words, and it's always shown next to the label. `effect` is what it does.
 */
enum class SessionRole(val label: String, val plain: String, val effect: String) {
    PRIMARY("Primary", "main lift, done fresh", "Counts toward your strength level."),
    SECONDARY("Secondary", "done later, already tired", "Stays out of your strength level, so a tired lift can't pull it down."),
    NONE("No tag", "nothing marked", "Counts toward your strength level, just like Primary.");
    val tired get() = this == SECONDARY
}

/** Who decided a set's role. AUTO is one that a version before 1.1.1 gave by the order of the workout, IMPORT came with a file or a marked name, and YOU is a tap. */
enum class RoleFrom { AUTO, IMPORT, YOU }

/** What a lift trains. */
enum class Movement { SQUAT, HINGE, HORIZONTAL_PUSH, HORIZONTAL_PULL, VERTICAL_PULL, OHP }

/** Null for exercises that aren't part of the strength level. Only the ones that are show the tag an older version gave them. */
fun movementOf(name: String, match: Match?): Movement? {
    fun has(pattern: String) = Regex("\\b($pattern)\\b").containsMatchIn(mappingKey(name).replace('-', ' '))
    return when (match?.core) {
        null -> null
        Core.BENCH, Core.INCLINE_BENCH -> Movement.HORIZONTAL_PUSH
        Core.SQUAT_HACK -> Movement.SQUAT
        Core.HINGE_RDL -> Movement.HINGE
        Core.OHP -> Movement.OHP
        Core.PULL_ROW -> match.movement?.takeIf { it == Movement.VERTICAL_PULL || it == Movement.HORIZONTAL_PULL } ?: if (has("pull ?(downs?|ups?)|chin ?ups?")) Movement.VERTICAL_PULL else if (has("rows?")) Movement.HORIZONTAL_PULL
            else if (match.variant?.id == "cable") Movement.VERTICAL_PULL else Movement.HORIZONTAL_PULL
    }
}

/** Looks up each exercise's movement once. */
class Movements(private val mapping: Map<String, ExerciseMapping> = emptyMap()) {
    private val known = HashMap<String, Movement?>()
    operator fun get(name: String): Movement? {
        // getOrPut would look up exercises without a movement every time
        if (name !in known) known[name] = movementOf(name, resolve(name, mapping))
        return known[name]
    }
}

/** The tag an exercise has on a day. Sets added to it later get the same one. */
fun roleOn(date: String, name: String, all: List<SetEntry>): SessionRole = all.firstOrNull { it.date == date && it.exercise.equals(name, ignoreCase = true) }?.sessionRole ?: SessionRole.NONE

/** Tags every set of an exercise on that day. */
suspend fun tag(dao: SetDao, s: Session, role: SessionRole) = dao.setRole(s.sets.first().date, s.name, role, if (role == SessionRole.NONE) RoleFrom.AUTO else RoleFrom.YOU)

/** Which tags to take off: all of them, or only the ones that came from the order of a workout. `exercise` narrows it down to one. */
fun taggedSets(all: List<SetEntry>, exercise: String? = null, byOrder: Boolean = false): List<SetEntry> =
    all.filter { it.sessionRole != SessionRole.NONE && (exercise == null || it.exercise.equals(exercise, ignoreCase = true)) && (!byOrder || it.roleFrom == RoleFrom.AUTO) }

/** Takes the tags off, and offers to put every one of them back. */
suspend fun clearTags(dao: SetDao, sets: List<SetEntry>) {
    dao.tagAll(sets, SessionRole.NONE, RoleFrom.AUTO)
    Undo.offer("${plural(sets.size, "set")} no longer tagged") { sets.groupBy { it.sessionRole to it.roleFrom }.forEach { (was, l) -> dao.tagAll(l, was.first, was.second) } }
}

/** The sets that speak for a lift's strength: the ones done fresh, or all of them if it's only ever done tired. Warm-ups never do. */
fun headline(sets: List<SetEntry>): List<SetEntry> = sets.filter { !it.warmup }.let { l -> l.filter { !it.sessionRole.tired && it.done }.ifEmpty { l } }
