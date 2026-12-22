package com.example.fitdash

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

private val Bg = Color(0xFF121214)
private val CardBg = Color(0xFF1C1C1F)
private val Line = Color(0x33D0D0D6)
private val Muted = Color(0xFFB4B4BC)
private val Pink = Color(0xFFF2A7C3)
private val Teal = Color(0xFF7FE3CF)
private val Violet = Color(0xFFB9A2FF)
private val Green = Color(0xFF7DDC8A)
private val Yellow = Color(0xFFF2D36B)
private val Orange = Color(0xFFFF9F45)
private val Red = Color(0xFFFF5D5D)

/** Level 0..4 for a goal: each quarter of the goal fills one segment. */
private fun quarters(value: Int, goal: Int) = min(4f, 4f * value / goal)

@Composable
fun DashboardScreen() {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val d = mockDays[index]
    val (status, statusColor) = when {
        d.score >= 0.75f -> "Healthy" to Green
        d.score >= 0.5f -> "Recovering" to Yellow
        else -> "Fatigued" to Red
    }
    Column(
        Modifier.fillMaxSize().background(Bg).systemBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(d.name, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(status, color = statusColor, fontSize = 17.sp)
            }
            // Mock mode: tap the avatar to cycle through sample days
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(Color(0xFFE8E4DC))
                    .clickable(onClickLabel = "Show next sample day") {
                        index = (index + 1) % mockDays.size
                    },
                contentAlignment = Alignment.Center
            ) { Text(d.name.take(1), color = Bg, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        }
        Text("Fitness", color = Muted, fontSize = 15.sp)

        StatCard("Strength", "${d.rank} • Level ${d.strengthLevel}/4", Pink,
            d.strengthProgress, Glyph.Heart, selected = true) {
            NutritionBar(d)
        }
        val stepLevel = quarters(d.steps, d.stepGoal)
        StatCard("Steps", "%,d / %,d • Level %d/4".format(d.steps, d.stepGoal, stepLevel.toInt()),
            Teal, stepLevel, Glyph.Bolt)
        val sleepLevel = quarters(d.sleepMinutes, d.sleepGoalMinutes)
        StatCard("Focus (Sleep)",
            "${d.sleepMinutes / 60}h ${d.sleepMinutes % 60}m • Level ${sleepLevel.toInt()}/4",
            Violet, sleepLevel, Glyph.Eye)
    }
}

@Composable
private fun StatCard(
    title: String, subtitle: String, accent: Color, progress: Float, glyph: Glyph,
    selected: Boolean = false, extra: @Composable () -> Unit = {}
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().background(CardBg, shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) Color(0xFFE6E6EA) else Line, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = accent, fontSize = 19.sp, fontWeight = FontWeight.Medium)
                Text(subtitle, color = Color.White, fontSize = 15.sp)
            }
            SegmentedRing(progress, accent, glyph, title)
        }
        extra()
    }
}

@Composable
private fun NutritionBar(d: DashboardData) {
    val ratio = d.calories / d.calorieGoal.toFloat()
    // Orange up to 10% over goal, red beyond that
    val bar = when { ratio > 1.1f -> Red; ratio > 1f -> Orange; else -> Color(0xFFFFD6E5) }
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF4A2F3C), RoundedCornerShape(8.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Nutrition", color = Color.White, fontSize = 14.sp)
            Text("%,d / %,d kcal".format(d.calories, d.calorieGoal), color = Color.White, fontSize = 14.sp)
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Color(0xFF1A1116))) {
            Box(Modifier.fillMaxWidth(ratio.coerceIn(0f, 1f)).fillMaxHeight().background(bar))
        }
        Text("Protein ${d.protein} g   Carbs ${d.carbs} g   Fat ${d.fat} g", color = Color(0xFFE3CBD5), fontSize = 13.sp)
    }
}
