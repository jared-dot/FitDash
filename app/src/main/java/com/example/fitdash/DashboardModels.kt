package com.example.fitdash

import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import kotlin.math.min

data class Day(
    val steps: Int = 0, val stepStreak: Int = 0, val sleepMin: Int = 0, val sleepScore: Int? = null,
    val sleepStreak: Int = 0, val kcal: Int = 0, val logStreak: Int = 0,
    val protein: Int = 0, val carbs: Int = 0, val fat: Int = 0
)

val samples = listOf(
    Day(6400, 5, 435, 82, 4, 1420, 12, 128, 140, 42),
    Day(3900, 0, 330, 64, 0, 1810, 13, 110, 190, 66),
    Day(1200, 0, 240, 48, 0, 2150, 14, 95, 230, 91)
)

data class Targets(val bw: Double, val gym: Int, val steps: Int, val sleepMin: Int, val kcal: Int)

fun targets(p: SharedPreferences): Targets {
    fun num(key: String, default: Double) = p.getString(key, null)?.toDoubleOrNull()?.takeIf { it > 0 } ?: default
    return Targets(num("bw", 170.0), num("gym", 4.0).toInt().coerceAtLeast(1),
        num("steps", 6500.0).toInt().coerceAtLeast(1), (num("sleep", 8.0) * 60).toInt().coerceAtLeast(1),
        num("kcal", 1700.0).toInt().coerceAtLeast(1))
}

/** Steps and food are judged against how far through the day it is (7 am to 10 pm). Missing data is left out. */
fun status(d: Day, t: Targets, hour: Int): Pair<String, Color> {
    val f = ((hour - 7) / 15f).coerceIn(0.1f, 1f)
    val kr = d.kcal / t.kcal.toFloat()
    val food = if (kr > 1f) (1f - (kr - 1f) * 3f).coerceAtLeast(0f) else min(1f, kr / f)
    val parts = listOfNotNull(
        if (d.steps > 0) min(1f, d.steps / (t.steps * f)) else null,
        if (d.sleepMin > 0) min(1f, d.sleepMin / t.sleepMin.toFloat()) else null,
        if (d.kcal > 0) food else null
    )
    if (parts.isEmpty()) return "No data yet" to Color(0xFFB4B4BC)
    val score = parts.average()
    return when {
        score >= 0.75 -> "Healthy" to Color(0xFF7DDC8A)
        score >= 0.5 -> "Recovering" to Color(0xFFF2D36B)
        else -> "Fatigued" to Color(0xFFFF5D5D)
    }
}
