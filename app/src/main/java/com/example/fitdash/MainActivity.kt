package com.example.fitdash

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val LOADING = "Loading health data"

class MainActivity : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)
    override fun onPause() { super.onPause(); RestTimer.visible = false }
    override fun onResume() { super.onResume(); RestTimer.visible = true; RestNotes.cancel(this, RestNotes.DONE); RestTimer.tick(); CoachJob.onOpen(this); AppUpdater.onOpen(this); tidyPhotos(); resumes++ }
    /** The day the photos of earlier days were last cleared out. */
    private var tidied: LocalDate? = null
    private fun tidyPhotos() { LocalDate.now().let { if (it != tidied) { tidied = it; HealthSync.scope.launch { runCatching { DraftPhotos.tidy(applicationContext) } } } } }
    override fun onStop() { super.onStop(); CoachJob.onLeave(); AppUpdater.onLeave(); Widgets.refresh(this); HealthSync.later(this) }
    /** The card a widget asked for, until the dashboard has shown it. */
    private var wantedCard by mutableStateOf<Int?>(null)
    private fun readCard(intent: Intent?) { wantedCard = intent?.getIntExtra(Widgets.CARD, -1)?.takeIf { it >= 0 } }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); readCard(intent) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        RestTimer.init(this)
        RestNotes.channels(this)
        // Brings the countdown back into the shade after an update or a crash
        if (RestTimer.running || RestTimer.paused) RestService.sync(this)
        if (savedInstanceState == null) readCard(intent)
        Widgets.schedule(this)
        val dao = database(applicationContext).sets()
        val allSets = dao.all()
        val allBody = dao.body()
        val allScans = dao.scans()
        val myProfile = dao.profile()
        val myMappings = dao.mappings()
        val myFood = database(applicationContext).food().totals()
        val myDetails = database(applicationContext).sync().details()
        val p = prefs(this)
        val setup = setupStore(this)
        AiSetup.join(this)
        setContent {
            AppTheme {
                RestTicker()
                RestPermission()
                val scope = rememberCoroutineScope()
                var screen by rememberSaveable { mutableStateOf("home") }
                // Settings live in SharedPreferences, so this counter is what makes the screens re-read them
                var edits by remember { mutableIntStateOf(0) }
                var settingsPage by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
                // Where the weight page was opened from, and leads back to
                var bodyFrom by rememberSaveable { mutableStateOf("home") }
                val changed: () -> Unit = { edits++ }
                val stored by allSets.collectAsState(emptyList())
                val raw by allBody.collectAsState(emptyList())
                val scans by allScans.collectAsState(emptyList())
                val profile by myProfile.collectAsState(null)
                // Null until it has loaded
                val mappings by myMappings.collectAsState(null)
                val me = remember(profile, scans, mappings) { Me(profile ?: BodyProfile(), scans, mappings.orEmpty().associateBy { it.name }) }
                // Primary or secondary follows from each workout's order, so any change to a workout or a mapping settles it again
                val movements = remember(mappings) { Movements(me.mapping) }
                val sets = remember(stored, movements) { assignRoles(stored, movements) }
                LaunchedEffect(stored, mappings) { if (mappings != null) saveRoles(dao, stored, sets) }
                val body = remember(raw, scans) { timeline(raw, scans) }
                val t = remember(edits, body) { targets(p, body.lastOrNull { it.weight != null }?.weight) }
                val live = remember(edits) { p.getBoolean("live", false) }
                val name = remember(edits) { displayName(this) }
                val aiReady = remember(edits) { AiSetup.first(this) != null }
                val cardio = remember(edits) { p.getBoolean("cardio", false) }
                // A name nobody knows is asked about once, when it first shows up. Every later look uses the saved answer.
                LaunchedEffect(sets, mappings, aiReady, resumes) { if (mappings != null && aiReady && namesToAsk(sets, me.mapping).isNotEmpty()) NameCheck.start(applicationContext, dao) }
                // Keeps the bedtime reminder in step with the settings
                LaunchedEffect(edits) { Bedtime.schedule(applicationContext) }
                val mock = remember(edits) { p.getInt("mock", 0) }
                var liveDay by remember { mutableStateOf(Day()) }
                var note by remember { mutableStateOf<String?>(LOADING) }
                val insights = CoachJob.insights
                var syncs by remember { mutableIntStateOf(0) }
                var asked by remember { mutableStateOf(false) }
                var syncedAt by remember { mutableLongStateOf(0L) }
                var syncFailed by remember { mutableStateOf(false) }
                // Reads on opening, on coming back to the app or the dashboard, on request, and every 2 minutes
                var bodySync by remember { mutableStateOf<BodySync?>(null) }
                LaunchedEffect(screen, resumes, live, syncs, cardio) {
                    if (!live) {
                        if (asked) { delay(500); asked = false; toast(this@MainActivity, "Mock data is on. Turn on live data in Settings.") }
                        return@LaunchedEffect
                    }
                    var opened = false
                    while (true) {
                        try {
                            if (Health.granted(applicationContext).isEmpty()) {
                                liveDay = Day(); note = "Connect Health Connect in Settings"
                                HealthCache.clear(applicationContext)
                                bodySync = null
                            } else {
                                // Always asks Health Connect again. A pull or the refresh button also drops what's remembered of older days
                                liveDay = Health.sync(applicationContext, if (asked) "Refresh" else if (opened) "Timer" else "Opened", fresh = asked)
                                opened = true
                                note = null
                                val (readings, found) = Health.readBody(applicationContext)
                                bodySync = found
                                val fresh = bodyUpdates(readings, dao.bodySnapshot())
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
                val reported = if (live) liveDay else samples[mock.mod(samples.size)].let { if (cardio) it else it.copy(activities = emptyList()) }
                val details by myDetails.collectAsState(emptyList())
                // What the coach gets to see of today, item by item
                val iso = LocalDate.now().toString()
                val foods by remember(iso) { database(applicationContext).food().entries(iso) }.collectAsState(emptyList())
                val pending by remember { database(applicationContext).food().draftCount() }.collectAsState(0)
                val log = remember(foods, pending, sets, details, cardio) { CoachLog(foods, pending, workoutMinutes(workoutParts(sets, details.associateBy { it.date }, java.time.Instant.now(), java.time.ZoneId.systemDefault())), cardio) }
                // The food diary comes before Health Connect on every date it has something for
                val food by myFood.collectAsState(emptyList())
                val day = remember(reported, food) { reported.withDiary(food.associateBy { it.date }, LocalDate.now()) }
                // The coach's label counts for the day it was made. After that the app's own score takes over.
                val coached = insights.values.filter { it.date == LocalDate.now().toString() && it.live == live }.maxByOrNull { it.at }
                val label = coached?.status ?: status(day, t, if (live) LocalTime.now().hour else 22)
                val problem = note
                val shown = when {
                    !live -> "$label (mock data)" to statusColor(label)
                    problem != null -> problem to statusColor("")
                    else -> label to statusColor(label)
                }
                // Workouts, settings and synced data all end up on the widgets
                LaunchedEffect(sets, body, edits, liveDay, syncedAt, food) { Widgets.refresh(applicationContext) }
                // Meals and workouts go to Health Connect shortly after they change. The repeat catches a workout ending.
                LaunchedEffect(stored, food, details, edits, resumes) { delay(1500); while (true) { HealthSync.push(applicationContext); delay(300_000) } }
                // The guide opens once, for new users. Until that's known, only the background shows.
                val guide by setup.state.collectAsState(null)
                LaunchedEffect(guide) {
                    if (guide != null && guide?.completed == null) if (alreadyUsed(p, dao.snapshot().size, dao.bodySnapshot().size)) setup.finish() else setup.begin()
                }
                val card = wantedCard
                LaunchedEffect(card) { if (card != null) screen = "home" }
                val home = { screen = "home" }
                val g = guide
                if (g?.completed != true) {
                    if (g?.completed == false) {
                        OnboardingScreen(dao, me.profile, raw.lastOrNull { it.weight != null }?.weight, t, g.step, resumes, changed, { scope.launch { setup.goTo(it) } }) { screen = "home"; scope.launch { setup.finish() } }
                    } else Box(Modifier.fillMaxSize().backdrop())
                    return@AppTheme
                }
                UpdatePanel()
                val settings = { page: SettingsPage -> settingsPage = page; screen = "settings" }
                val openBody = { bodyFrom = screen; screen = "body" }
                val analyze: (Mode) -> String? = { mode ->
                    if (live && problem == LOADING) "Health data is still loading. Try again in a moment."
                    else {
                        val today = LocalDate.now()
                        val now = LocalTime.now().let { it.hour * 60 + it.minute }
                        val stats = BodyStats(body, t, today)
                        CoachJob.start(this, mode, if (mode == Mode.Today) todaySummary(day, t, sets, today, now, stats, me, log)
                            else weekSummary(day, t, sets, today, stats, now, me, strength(sets, t.bw, today, me.mapping, me.female), log), live)
                        null
                    }
                }
                val desk = CoachDesk(insights, aiReady, day, t, sets, body, me, log, live, analyze) { settings(SettingsPage.AI) }
                if (screen != "home") BackHandler { screen = "home" }
                CompositionLocalProvider(LocalGoTo provides { tab, again -> if (again) Again.taps++ else screen = tab.screen }) { when (screen) {
                    "log" -> LogScreen(dao, sets, t, movements, home)
                    "body" -> BodyScreen(dao, raw, me, bodySync.takeIf { live }, t, changed) { screen = bodyFrom }
                    "food" -> NutritionScreen(reported, t, live, aiReady, home)
                    "progress" -> ProgressScreen(dao, sets, raw, body, food, me, t, day, live, syncedAt, openBody, home)
                    "coach" -> CoachScreen(desk, home)
                    "settings" -> SettingsScreen(dao, sets, raw, me, t, resumes, settingsPage, changed, { settingsPage = SettingsPage.MAIN; screen = "import" }, { scope.launch { setup.begin() } }, home)
                    "import" -> ImportScreen { screen = "settings" }
                    else -> DashboardScreen(dao, name, sets, body, me, bodySync.takeIf { live }, day, t, shown, cardio, desk,
                        Sync(live, asked, syncedAt, syncFailed) { asked = true; syncs++ }, changed, card, { wantedCard = null }, Go({ screen = "log" }, openBody, settings, { screen = "food" }))
                } }
            }
        }
    }
}
