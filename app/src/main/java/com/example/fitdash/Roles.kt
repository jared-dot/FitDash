package com.example.fitdash

/** Whether sets were done fresh or tired. Only primary sets rate a lift. Secondary ones count as volume and for their own records. */
enum class SessionRole(val label: String) { PRIMARY("Primary"), SECONDARY("Secondary") }

/** Who decided a set's role. AUTO follows the workout's order, IMPORT came with an old marked name, and YOU is a tap. */
enum class RoleFrom { AUTO, IMPORT, YOU }

/** What a lift trains. Two lifts of one movement share the slot for being done fresh, and different movements never compete. */
enum class Movement { SQUAT, HINGE, HORIZONTAL_PUSH, HORIZONTAL_PULL, VERTICAL_PULL, OHP }

/** Null for exercises that aren't part of the strength level. They never take a slot, so push-ups to warm up can't demote a bench press. */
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

/**
 * Gives every set its role. Within a day, sets are grouped by exercise first, so supersets and split blocks count once. The first
 * exercise of a movement is primary and later ones are secondary. Roles from you or an import are never changed, so a light day stays
 * secondary even when the lift comes first, and sets added next to them follow.
 */
fun assignRoles(sets: List<SetEntry>, movements: Movements): List<SetEntry> {
    val roles = HashMap<Long, SessionRole>()
    for (day in sets.groupBy { it.date }.values) {
        val taken = mutableSetOf<Movement>()
        // Planned exercises go last, so one that gets skipped never holds a slot
        val (started, planned) = sessions(day).partition { s -> s.sets.any { it.done } }
        for (s in started + planned) {
            val movement = movements[s.name]
            var role = s.sets.firstOrNull { it.roleFrom != RoleFrom.AUTO }?.sessionRole
                ?: if (movement != null && movement in taken) SessionRole.SECONDARY else SessionRole.PRIMARY
            for (set in s.sets) {
                if (set.roleFrom != RoleFrom.AUTO) role = set.sessionRole
                roles[set.id] = role
                if (role == SessionRole.PRIMARY && movement != null) taken.add(movement)
            }
        }
    }
    return sets.map { s -> roles[s.id]?.takeIf { it != s.sessionRole }?.let { s.copy(sessionRole = it) } ?: s }
}

/** The role an exercise has on a day, or would get if it were added now. */
fun roleOn(date: String, name: String, all: List<SetEntry>, movements: Movements): SessionRole {
    val day = all.filter { it.date == date }
    day.firstOrNull { it.exercise.equals(name, ignoreCase = true) }?.let { return it.sessionRole }
    val next = SetEntry(id = -1, date = date, exercise = name, category = "", weight = 0.0, reps = 1, position = (day.maxOfOrNull { it.position } ?: 0) + 1)
    return assignRoles(day + next, movements).last().sessionRole
}

/** Writes changed roles back. Only automatic ones are touched, and only that column, so an edit made meanwhile is safe. */
suspend fun saveRoles(dao: SetDao, stored: List<SetEntry>, assigned: List<SetEntry>) {
    val was = stored.associate { it.id to it.sessionRole }
    assigned.filter { was[it.id] != it.sessionRole }.groupBy { it.sessionRole }.forEach { (role, sets) ->
        sets.map { it.id }.chunked(500).forEach { dao.saveAutoRoles(it, role) }
    }
}

/** One tap in the workout: primary becomes secondary and back, for that exercise on that day. */
suspend fun flipRole(dao: SetDao, s: Session) =
    dao.setRole(s.sets.first().date, s.name, if (s.role == SessionRole.PRIMARY) SessionRole.SECONDARY else SessionRole.PRIMARY, RoleFrom.YOU)

/** The sets that speak for a lift's strength: the primary ones, or all of them if it's only ever done as a secondary. */
fun headline(sets: List<SetEntry>): List<SetEntry> = sets.filter { it.sessionRole == SessionRole.PRIMARY && it.done }.ifEmpty { sets }
