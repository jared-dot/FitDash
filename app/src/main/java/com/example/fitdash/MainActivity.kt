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
import kotlinx.coroutines.delay

private const val LOADING = "Loading health data"

class MainActivity : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)
    override fun onResume() { super.onResume(); RestTimer.tick(); resumes++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        RestTimer.init(this)
        val dao = database(applicationContext).sets()
        val allSets = dao.all()
        val allBody = dao.body()
        val p = prefs(this)
        setContent {
            MaterialTheme(colorScheme = AppColors) {
                RestTicker()
                var screen by rememberSaveable { mutableStateOf("home") }
                // Settings live in SharedPreferences, so this counter is what makes the screens re-read them
                var edits by remember { mutableIntStateOf(0) }
                val changed: () -> Unit = { edits++ }
                val sets by allSets.collectAsState(emptyList())
                val body by allBody.collectAsState(emptyList())
                val t = remember(edits, body) { targets(p, body.lastOrNull { it.weight != null }?.weight) }
                val live = remember(edits) { p.getBoolean("live", false) }
                val name = remember(edits) { displayName(this) }
                val key = remember(edits) { secrets(this).getString("gemini", null).orEmpty() }
                val mock = remember(edits) { p.getInt("mock", 0) }
                var liveDay by remember { mutableStateOf(Day()) }
                var note by remember { mutableStateOf<String?>(LOADING) }
                var insight by remember { mutableStateOf(loadInsight(p)) }
                var syncs by remember { mutableIntStateOf(0) }
                var asked by remember { mutableStateOf(false) }
                var syncedAt by remember { mutableLongStateOf(0L) }
                var syncFailed by remember { mutableStateOf(false) }
                // Reads on opening, on coming back to the app or the dashboard, on request, and every 2 minutes
                LaunchedEffect(screen, resumes, live, syncs) {
                    if (!live) {
                        if (asked) { delay(500); asked = false; toast(this@MainActivity, "Mock data is on. Turn on live data in Settings.") }
                        return@LaunchedEffect
                    }
                    while (true) {
                        try {
                            if (Health.granted(applicationContext).isEmpty()) {
                                liveDay = Day(); note = "Connect Health Connect in Settings"
                            } else {
                                liveDay = Health.read(applicationContext, t)
                                note = null
                                val fresh = bodyUpdates(Health.readBody(applicationContext), dao.bodySnapshot())
                                if (fresh.isNotEmpty()) dao.saveBody(fresh)
                                syncedAt = System.currentTimeMillis()
                            }
                            syncFailed = false
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            syncFailed = true
                            if (note != null) { liveDay = Day(); note = "Couldn't read Health Connect" }
                        }
                        // Long enough for the indicator to be seen and to settle
                        if (asked) { delay(500); asked = false }
                        delay(120_000)
                    }
                }
                val day = if (live) liveDay else samples[mock.mod(samples.size)]
                // The coach's label counts for the day it was made. After that the app's own score takes over.
                val coached = insight?.takeIf { it.date == LocalDate.now().toString() && it.live == live }
                val label = coached?.status ?: status(day, t, if (live) LocalTime.now().hour else 22)
                val problem = note
                val shown = when {
                    !live -> "$label (mock data)" to statusColor(label)
                    problem != null -> problem to statusColor("")
                    else -> label to statusColor(label)
                }
                val home = { screen = "home" }
                if (screen != "home") BackHandler { screen = "home" }
                when (screen) {
                    "log" -> LogScreen(dao, sets, t, home)
                    "body" -> BodyScreen(dao, body, t, changed, home)
                    "settings" -> SettingsScreen(dao, sets, body, t, resumes, changed, home)
                    else -> DashboardScreen(name, sets, body, day, t, shown, insight, key.isNotBlank(), {
                        if (live && problem == LOADING) throw IOException("Health data is still loading. Try again in a moment.")
                        val today = LocalDate.now()
                        val (state, text) = Coach.analyze(key, weekSummary(day, t, sets, today))
                        val fresh = Insight(state, text, today.toString(), live)
                        saveInsight(p, fresh)
                        insight = fresh
                    }, Sync(live, asked, syncedAt, syncFailed) { asked = true; syncs++ }, Go({ screen = "log" }, { screen = "body" }, { screen = "settings" }))
                }
            }
        }
    }
}
