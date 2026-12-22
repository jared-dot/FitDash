package com.example.fitdash

import kotlin.math.min

data class DashboardData(
    val name: String,
    val rank: String, val strengthLevel: Int, val strengthProgress: Float, // 0..4
    val steps: Int, val stepGoal: Int,
    val sleepMinutes: Int, val sleepGoalMinutes: Int,
    val calories: Int, val calorieGoal: Int,
    val protein: Int, val carbs: Int, val fat: Int
) {
    /** 0..1. Simple average of steps, sleep and calorie adherence. */
    val score: Float get() {
        val s = min(1f, steps / stepGoal.toFloat())
        val z = min(1f, sleepMinutes / sleepGoalMinutes.toFloat())
        val ratio = calories / calorieGoal.toFloat()
        val c = if (ratio <= 1f) ratio else (1f - (ratio - 1f) * 3f).coerceAtLeast(0f)
        return (s + z + c) / 3f
    }
}

val mockDays = listOf(
    DashboardData("Jared", "Novice", 2, 2.6f, 6400, 8000, 435, 480, 1420, 1700, 128, 140, 42),
    DashboardData("Jared", "Novice", 2, 2.6f, 4100, 8000, 340, 480, 1810, 1700, 110, 190, 66),
    DashboardData("Jared", "Novice", 2, 2.6f, 1900, 8000, 250, 480, 2150, 1700, 95, 230, 91)
)
