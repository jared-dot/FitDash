package com.example.fitdash

val groups = listOf("Chest", "Back", "Legs", "Shoulders", "Arms", "Core")

private val builtIn = mapOf(
    "Chest" to "Flat Barbell Bench Press|Incline Barbell Bench Press|Decline Barbell Bench Press|" +
        "Flat Dumbbell Bench Press|Incline Dumbbell Bench Press|Flat Dumbbell Fly|Incline Dumbbell Fly|" +
        "Cable Crossover|Seated Machine Fly|Machine Chest Press|Push Up",
    "Back" to "Deadlift|Barbell Row|Pendlay Row|Dumbbell Row|T-Bar Row|Seated Cable Row|Lat Pulldown|Pull Up|" +
        "Chin Up|Straight-Arm Cable Pushdown|Rack Pull|Barbell Shrug|Good Morning",
    "Legs" to "Barbell Squat|Barbell Front Squat|Leg Press|Romanian Deadlift|Sumo Deadlift|Stiff-Legged Deadlift|" +
        "Leg Extension Machine|Lying Leg Curl Machine|Seated Leg Curl Machine|Barbell Hip Thrust|" +
        "Bulgarian Split Squat|Dumbbell Lunge|Standing Calf Raise Machine|Seated Calf Raise Machine",
    "Shoulders" to "Overhead Press|Push Press|Seated Dumbbell Press|Arnold Dumbbell Press|Lateral Dumbbell Raise|" +
        "Lateral Machine Raise|Front Dumbbell Raise|Rear Delt Dumbbell Raise|Rear Delt Machine Fly|Cable Face Pull",
    "Arms" to "Barbell Curl|EZ-Bar Curl|Dumbbell Curl|Dumbbell Hammer Curl|EZ-Bar Preacher Curl|Cable Curl|" +
        "Seated Incline Dumbbell Curl|Close Grip Barbell Bench Press|EZ-Bar Skullcrusher|Rope Push Down|" +
        "V-Bar Push Down|Cable Overhead Triceps Extension|Parallel Bar Triceps Dip",
    "Core" to "Cable Crunch|Crunch|Decline Crunch|Hanging Leg Raise|Hanging Knee Raise|Ab-Wheel Rollout|Plank"
).mapValues { it.value.split("|") }

/** `category` is what gets saved and exported; `group` is where the exercise is listed. */
data class Lift(val name: String, val category: String, val group: String, val favorite: Boolean)

/** FitNotes splits arms and calls core "Abs", so imported categories are mapped onto the six groups. */
fun groupOf(category: String) = when (category.trim().lowercase()) {
    "biceps", "triceps", "forearms", "arms" -> "Arms"
    "abs", "core" -> "Core"
    else -> groups.firstOrNull { it.equals(category.trim(), ignoreCase = true) } ?: "Other"
}

/** Built-in exercises, plus everything logged or imported, plus custom ones. */
fun library(sets: List<SetEntry>, saved: List<Exercise>): List<Lift> {
    val all = linkedMapOf<String, Lift>()
    for ((group, names) in builtIn) for (n in names) all[n.lowercase()] = Lift(n, group, group, false)
    for (s in sets) if (s.exercise.isNotBlank()) {
        val category = s.category.ifBlank { all[s.exercise.lowercase()]?.category ?: "Other" }
        all[s.exercise.lowercase()] = Lift(s.exercise, category, groupOf(category), false)
    }
    for (e in saved) {
        val known = all[e.name.lowercase()]
        all[e.name.lowercase()] = known?.copy(favorite = e.favorite)
            ?: Lift(e.name, e.category, groupOf(e.category), e.favorite)
    }
    return all.values.sortedBy { it.name.lowercase() }
}

/** FitNotes-style search: every typed term has to appear somewhere, so "dum press" finds dumbbell presses. */
fun search(lifts: List<Lift>, query: String): List<Lift> {
    val terms = query.lowercase().split(" ").filter { it.isNotBlank() }
    return lifts.filter { l -> terms.all { it in l.name.lowercase() } }
}

fun fmt(weight: Double): String = if (weight % 1.0 == 0.0) weight.toLong().toString() else "%.1f".format(weight)
