package com.example.fitdash

/** The categories FitNotes starts with. Others found in imported data are added after them. */
val categories = listOf("Abs", "Back", "Biceps", "Chest", "Forearms", "Legs", "Shoulders", "Triceps")

internal val builtIn = mapOf(
    "Abs" to "Cable Crunch|Crunch|Decline Crunch|Hanging Leg Raise|Hanging Knee Raise|Ab-Wheel Rollout|Plank",
    "Back" to "Deadlift|Barbell Row|Pendlay Row|Dumbbell Row|T-Bar Row|Seated Cable Row|Lat Pulldown|Pull Up|" +
        "Chin Up|Straight-Arm Cable Pushdown|Rack Pull|Barbell Shrug|Good Morning",
    "Biceps" to "Barbell Curl|EZ-Bar Curl|Dumbbell Curl|Dumbbell Hammer Curl|EZ-Bar Preacher Curl|Cable Curl|" +
        "Seated Incline Dumbbell Curl",
    "Chest" to "Flat Barbell Bench Press|Incline Barbell Bench Press|Decline Barbell Bench Press|" +
        "Flat Dumbbell Bench Press|Incline Dumbbell Bench Press|Flat Dumbbell Fly|Incline Dumbbell Fly|" +
        "Cable Crossover|Seated Machine Fly|Machine Chest Press|Push Up",
    "Forearms" to "Barbell Wrist Curl|Reverse Barbell Curl|Farmer's Walk",
    "Legs" to "Barbell Squat|Barbell Front Squat|Hack Squat|Leg Press|Romanian Deadlift|Sumo Deadlift|Stiff-Legged Deadlift|" +
        "Leg Extension Machine|Lying Leg Curl Machine|Seated Leg Curl Machine|Barbell Hip Thrust|" +
        "Bulgarian Split Squat|Dumbbell Lunge|Standing Calf Raise Machine|Seated Calf Raise Machine",
    "Shoulders" to "Overhead Press|Push Press|Seated Dumbbell Press|Arnold Dumbbell Press|Lateral Dumbbell Raise|" +
        "Lateral Machine Raise|Front Dumbbell Raise|Rear Delt Dumbbell Raise|Rear Delt Machine Fly|Cable Face Pull",
    "Triceps" to "Close Grip Barbell Bench Press|EZ-Bar Skullcrusher|Rope Push Down|V-Bar Push Down|" +
        "Cable Overhead Triceps Extension|Parallel Bar Triceps Dip"
).mapValues { it.value.split("|") }

private val builtInCategory = builtIn.flatMap { (c, names) -> names.map { it.lowercase() to c } }.toMap()

data class Lift(val name: String, val category: String, val favorite: Boolean)

/** Version 0.2 filed exercises under "Arms" and "Core". This sorts those back into the FitNotes categories. */
fun categoryOf(category: String, name: String): String {
    val c = category.trim()
    return when (c.lowercase()) {
        "core" -> "Abs"
        "arms" -> builtInCategory[name.lowercase()] ?: name.lowercase().let { n ->
            if (listOf("tricep", "push down", "pushdown", "skull", "dip", "close grip").any { it in n }) "Triceps"
            else if (listOf("wrist", "forearm", "reverse").any { it in n }) "Forearms" else "Biceps"
        }
        "" -> builtInCategory[name.lowercase()] ?: "Other"
        else -> categories.firstOrNull { it.equals(c, ignoreCase = true) } ?: c
    }
}

/** Built-in exercises, plus everything logged or imported, plus custom ones. The ones you deleted are left out, unless they're asked for with `deleted`. */
fun library(sets: List<SetEntry>, saved: List<Exercise>, deleted: Boolean = false): List<Lift> {
    val all = linkedMapOf<String, Lift>()
    for ((c, names) in builtIn) for (n in names) all[n.lowercase()] = Lift(n, c, false)
    for (s in sets) if (s.exercise.isNotBlank())
        all[s.exercise.lowercase()] = Lift(s.exercise, categoryOf(s.category, s.exercise), false)
    for (e in saved) {
        val known = all[e.name.lowercase()]
        all[e.name.lowercase()] = known?.copy(favorite = e.favorite) ?: Lift(e.name, categoryOf(e.category, e.name), e.favorite)
    }
    if (!deleted) saved.filter { it.hidden }.forEach { all.remove(it.name.lowercase()) }
    return all.values.sortedBy { plainName(it.name).lowercase() }
}

/** FitNotes-style search: every typed term has to appear somewhere, so "dum press" finds dumbbell presses. */
fun search(lifts: List<Lift>, query: String): List<Lift> {
    val terms = query.lowercase().split(" ").filter { it.isNotBlank() }
    return lifts.filter { l -> terms.all { it in l.name.lowercase() } }
}

/** Up to two decimals, without trailing zeros. */
fun fmt(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString()
    else java.math.BigDecimal(value).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
