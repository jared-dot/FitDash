package com.example.fitdash

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import java.time.LocalTime
import kotlinx.coroutines.CancellationException

class MainActivity : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)
    override fun onResume() { super.onResume(); resumes++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        val dao = database(applicationContext).sets()
        val allSets = dao.all()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                var screen by rememberSaveable { mutableStateOf("home") }
                val sets by allSets.collectAsState(emptyList())
                val p = prefs(this)
                val t = targets(p)
                val live = p.getBoolean("live", false)
                var liveDay by remember { mutableStateOf(Day()) }
                var note by remember { mutableStateOf<String?>("Loading health data") }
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
                val normal = status(day, t, if (live) LocalTime.now().hour else 22)
                val shown = if (!live) "${normal.first} (mock data)" to normal.second
                    else note?.let { it to normal.second } ?: normal
                if (screen != "home") BackHandler { screen = "home" }
                when (screen) {
                    "log" -> LogScreen(dao, sets) { screen = "home" }
                    "settings" -> SettingsScreen(dao, sets, resumes) { screen = "home" }
                    else -> DashboardScreen(sets, day, t, shown, { screen = "log" }, { screen = "settings" })
                }
            }
        }
    }
}
