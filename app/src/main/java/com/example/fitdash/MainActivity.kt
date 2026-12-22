package com.example.fitdash

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CancellationException

private const val LOADING = "Loading health data"

class MainActivity : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)
    override fun onResume() { super.onResume(); resumes++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        val dao = database(applicationContext).sets()
        val allSets = dao.all()
        val p = prefs(this)
        setContent {
            MaterialTheme(colorScheme = AppColors) {
                var screen by rememberSaveable { mutableStateOf("home") }
                val sets by allSets.collectAsState(emptyList())
                val t = targets(p)
                val live = p.getBoolean("live", false)
                var liveDay by remember { mutableStateOf(Day()) }
                var note by remember { mutableStateOf<String?>(LOADING) }
                var insight by remember { mutableStateOf(loadInsight(p)) }
                LaunchedEffect(screen, resumes, live) {
                    if (live) try {
                        if (Health.granted(applicationContext).isEmpty()) {
                            liveDay = Day(); note = "Connect Health Connect in Settings"
                        } else { liveDay = Health.read(applicationContext, t); note = null }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        liveDay = Day(); note = "Couldn't read Health Connect"
                    }
                }
                val day = if (live) liveDay else samples[p.getInt("mock", 0) % samples.size]
                // The coach's label counts for the day it was made. After that the app's own score takes over.
                val coached = insight?.takeIf { it.date == LocalDate.now().toString() && it.live == live }
                val label = coached?.status ?: status(day, t, if (live) LocalTime.now().hour else 22)
                val problem = note
                val shown = when {
                    !live -> "$label (mock data)" to statusColor(label)
                    problem != null -> problem to statusColor("")
                    else -> label to statusColor(label)
                }
                if (screen != "home") BackHandler { screen = "home" }
                when (screen) {
                    "log" -> LogScreen(dao, sets, t) { screen = "home" }
                    "settings" -> SettingsScreen(dao, sets, resumes) { screen = "home" }
                    else -> {
                        val key = secrets(applicationContext).getString("gemini", null).orEmpty()
                        DashboardScreen(sets, day, t, shown, insight, key.isNotBlank(), {
                            if (live && problem == LOADING) throw IOException("Health data is still loading. Try again in a moment.")
                            val today = LocalDate.now()
                            val (state, text) = Coach.analyze(key, weekSummary(day, t, sets, today))
                            val fresh = Insight(state, text, today.toString(), live)
                            saveInsight(p, fresh)
                            insight = fresh
                        }, { screen = "log" }, { screen = "settings" })
                    }
                }
            }
        }
    }
}
