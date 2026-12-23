package com.example.fitdash

import android.content.Intent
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
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val LOADING = "Loading health data"

class MainActivity : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)
    override fun onResume() { super.onResume(); RestTimer.tick(); CoachJob.onOpen(this); resumes++ }
    override fun onStop() { super.onStop(); CoachJob.onLeave(); Widgets.refresh(this) }
    /** The card a widget asked for, until the dashboard has shown it. */
    private var wantedCard by mutableStateOf<Int?>(null)
    private fun readCard(intent: Intent?) { wantedCard = intent?.getIntExtra(Widgets.CARD, -1)?.takeIf { it >= 0 } }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); readCard(intent) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        RestTimer.init(this)
        if (savedInstanceState == null) readCard(intent)
        Widgets.schedule(this)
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
                val cardio = remember(edits) { p.getBoolean("cardio", false) }
                // Keeps the bedtime reminder in step with the settings
                LaunchedEffect(edits) { Bedtime.schedule(applicationContext) }
                val mock = remember(edits) { p.getInt("mock", 0) }
                var liveDay by remember { mutableStateOf(Day()) }
                var note by remember { mutableStateOf<String?>(LOADING) }
                val insight = CoachJob.insight
                var syncs by remember { mutableIntStateOf(0) }
                var asked by remember { mutableStateOf(false) }
                var syncedAt by remember { mutableLongStateOf(0L) }
                var syncFailed by remember { mutableStateOf(false) }
                // Reads on opening, on coming back to the app or the dashboard, on request, and every 2 minutes
                LaunchedEffect(screen, resumes, live, syncs, cardio) {
                    if (!live) {
                        if (asked) { delay(500); asked = false; toast(this@MainActivity, "Mock data is on. Turn on live data in Settings.") }
                        return@LaunchedEffect
                    }
                    while (true) {
                        try {
                            if (Health.granted(applicationContext).isEmpty()) {
                                liveDay = Day(); note = "Connect Health Connect in Settings"
                                HealthCache.clear(applicationContext)
                            } else {
                                liveDay = Health.read(applicationContext, t)
                                note = null
                                HealthCache.save(applicationContext, liveDay)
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
                val day = if (live) liveDay else samples[mock.mod(samples.size)].let { if (cardio) it else it.copy(activities = emptyList()) }
                // The coach's label counts for the day it was made. After that the app's own score takes over.
                val coached = insight?.takeIf { it.date == LocalDate.now().toString() && it.live == live }
                val label = coached?.status ?: status(day, t, if (live) LocalTime.now().hour else 22)
                val problem = note
                val shown = when {
                    !live -> "$label (mock data)" to statusColor(label)
                    problem != null -> problem to statusColor("")
                    else -> label to statusColor(label)
                }
                // Workouts, settings and synced data all end up on the widgets
                LaunchedEffect(sets, body, edits, liveDay, syncedAt) { Widgets.refresh(applicationContext) }
                val card = wantedCard
                LaunchedEffect(card) { if (card != null) screen = "home" }
                val home = { screen = "home" }
                if (screen != "home") BackHandler { screen = "home" }
                when (screen) {
                    "log" -> LogScreen(dao, sets, t, home)
                    "body" -> BodyScreen(dao, body, t, changed, home)
                    "settings" -> SettingsScreen(dao, sets, body, t, resumes, changed, home)
                    else -> DashboardScreen(name, sets, body, day, t, shown, insight, key.isNotBlank(), cardio, {
                        if (live && problem == LOADING) "Health data is still loading. Try again in a moment."
                        else {
                            val today = LocalDate.now()
                            val now = LocalTime.now().let { it.hour * 60 + it.minute }
                            CoachJob.start(this, weekSummary(day, t, sets, today, BodyStats(body, t, today), now), live)
                            null
                        }
                    }, Sync(live, asked, syncedAt, syncFailed) { asked = true; syncs++ }, changed, card, { wantedCard = null }, Go({ screen = "log" }, { screen = "body" }, { screen = "settings" }))
                }
            }
        }
    }
}
