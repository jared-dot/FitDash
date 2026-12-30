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
import androidx.lifecycle.lifecycleScope
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How often Health Connect is asked for news while the app is open, in milliseconds. */
private const val LOOK_EVERY = 60_000L

class MainActivity : ComponentActivity() {
    private var resumes by mutableIntStateOf(0)
    // An answer that comes in while the app is on its way out counts as one you didn't see. `onStop` can be a second later than that.
    override fun onPause() { super.onPause(); RestTimer.visible = false; Front.visible = false }
    override fun onResume() { super.onResume(); RestTimer.visible = true; Front.visible = true; RestTimer.tick(); resumes++
        Crashes.guard(this, "What runs on opening") { Wake.front(this); DraftQueue.open?.let { AiNotes.seen(this, it) }; RestNotes.cancel(this, RestNotes.DONE); if (!Crashes.safe) CoachJob.onOpen(this); AppUpdater.onOpen(this); tidyPhotos() } }
    /** The day the photos of earlier days were last cleared out. */
    private var tidied: LocalDate? = null
    private fun tidyPhotos() { LocalDate.now().let { if (it != tidied) { tidied = it; HealthSync.scope.launch { runCatching { DraftPhotos.tidy(applicationContext) } } } } }
    override fun onStop() { super.onStop(); CoachJob.onLeave(); AppUpdater.onLeave(); if (!Crashes.safe && ready) Crashes.guard(this, "What runs on leaving") { Widgets.refresh(this); HealthSync.later(this) } }
    /** Whether the data could be opened. Until then only the background shows. */
    private var ready by mutableStateOf(false)
    /** A plain page instead of this one, because this one can't open. */
    private fun recover(data: Boolean) { startActivity(Intent(this, RecoveryActivity::class.java).putExtra(RecoveryActivity.DATA, data)); finish() }

    /** An update that can't bring the data along must never close the app each time it's opened, which is what 1.1.1 did. So the data is opened on its own first, and nothing asks for it before that. */
    private fun openData() = lifecycleScope.launch {
        val app = applicationContext
        val trouble = withContext(Dispatchers.IO) { attempt { database(app).openHelper.writableDatabase }.exceptionOrNull() }
        if (trouble != null) { Crashes.note(app, "The data couldn't be opened", trouble); recover(data = true); return@launch }
        ready = true
        if (Crashes.safe) { toast(app, "Safe mode: glass, syncing and background work are off."); return@launch }
        withContext(Dispatchers.IO) {
            attempt { Wake.restore(app) }.onFailure { Crashes.note(app, "Alarms", it) }
            Crashes.guard(app, "Drive backup") { DriveSync.watch(app) }
        }
        // Estimates that were asked for before the app was closed
        Crashes.guard(app, "Waiting estimates") { DraftQueue.run(app) }
    }
    /** The card a widget asked for, until the dashboard has shown it. */
    private var wantedCard by mutableStateOf<Int?>(null)
    /** The draft a notification leads to, and whether it leads to the coach. */
    private var wantedDraft by mutableStateOf<Long?>(null)
    private var wantedCoach by mutableStateOf<Mode?>(null)
    /** Where a shortcut, a widget or a reminder leads, such as "food:scan" or "place:WATER". */
    private var wantedPlace by mutableStateOf<String?>(null)
    /** What a tag or a link asks to have logged, until you've said yes. */
    private var asksToLog by mutableStateOf<QuickLog?>(null)
    private fun readCard(intent: Intent?) {
        wantedCard = intent?.getIntExtra(Widgets.CARD, -1)?.takeIf { it >= 0 }
        intent?.getLongExtra(AiNotes.DRAFT, -1)?.takeIf { it >= 0 }?.let { wantedDraft = it }
        intent?.getStringExtra(AiNotes.COACH_CARD)?.let { name -> wantedCoach = Mode.entries.firstOrNull { it.name == name } }
        intent?.getStringExtra(Quick.OPEN)?.let { wantedPlace = it }
        intent?.dataString?.takeIf { it.startsWith("fitdash://") }?.let { link -> HealthSync.scope.launch {
            val q = attempt { describeQuick(applicationContext, link) }.getOrNull()
            // You touched the tag yourself, so that's the yes. A link can come from anywhere, so it asks first.
            val touched = intent.action == android.nfc.NfcAdapter.ACTION_NDEF_DISCOVERED
            if (q != null && touched) attempt { logQuick(applicationContext, q) }
            runOnUiThread { if (q == null) toast(this@MainActivity, "That isn't something FitDash can log any more.") else if (touched) toast(this@MainActivity, "Logged ${q.text}") else asksToLog = q }
        } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); readCard(intent) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // It closed while it was opening the last times, so something simpler opens now
        if (!Crashes.safe && Crashes.failing(this)) { recover(data = false); return }
        Crashes.opening()
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        Crashes.guard(this, "The rest timer") {
            RestTimer.init(this)
            RestNotes.channels(this)
            // Brings the countdown back into the shade after an update or a crash
            if (RestTimer.running || RestTimer.paused) RestService.sync(this)
        }
        if (savedInstanceState == null) readCard(intent)
        if (!Crashes.safe) { Crashes.guard(this, "Widgets") { Widgets.schedule(this) }; Crashes.guard(this, "Background sync") { BackgroundSync.schedule(this) }; Crashes.guard(this, "Reminders") { Reminders.schedule(this) } }
        if (madeByNewer(this)) { setContent { AppTheme { NewerData() } }; return }
        openData()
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
        Crashes.guard(this, "AI settings") { AiSetup.join(this) }
        setContent {
            AppTheme {
                if (!ready) { Box(Modifier.fillMaxSize().backdrop()); return@AppTheme }
                // It has stayed open, so this version gets along with what's here
                LaunchedEffect(Unit) { delay(20_000); Crashes.stayed(applicationContext) }
                RestTicker()
                RestPermission()
                val scope = rememberCoroutineScope()
                var screen by rememberSaveable { mutableStateOf("home") }
                // Settings live in SharedPreferences, so this counter is what makes the screens re-read them
                var edits by remember { mutableIntStateOf(0) }
                var settingsPage by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
                val changed: () -> Unit = { edits++ }
                val stored by allSets.collectAsState(emptyList())
                val raw by allBody.collectAsState(emptyList())
                val scans by allScans.collectAsState(emptyList())
                val profile by myProfile.collectAsState(null)
                // Null until it has loaded
                val mappings by myMappings.collectAsState(null)
                val me = remember(profile, scans, mappings) { Me(profile ?: BodyProfile(), scans, mappings.orEmpty().associateBy { it.name }) }
                val movements = remember(mappings) { Movements(me.mapping) }
                val sets = stored
                val muscles by remember { dao.muscles() }.collectAsState(null)
                LaunchedEffect(muscles) { muscles?.let { OwnMuscles.load(it) } }
                val body = remember(raw, scans) { timeline(raw, scans) }
                val t = remember(edits, body) { targets(p, body.lastOrNull { it.weight != null }?.weight) }
                val live = remember(edits) { p.getBoolean("live", false) }
                val name = remember(edits) { displayName(this) }
                val aiReady = remember(edits) { AiSetup.first(this) != null }
                val cardio = remember(edits) { p.getBoolean("cardio", false) }
                // A name nobody knows is asked about once, when it first shows up. Every later look uses the saved answer.
                LaunchedEffect(sets, mappings, aiReady, resumes) { if (!Crashes.safe && mappings != null && aiReady && namesToAsk(sets, me.mapping).isNotEmpty()) NameCheck.start(applicationContext, dao) }
                // Keeps the bedtime reminder in step with the settings
                LaunchedEffect(edits) { Crashes.guard(applicationContext, "The bedtime reminder") { Bedtime.schedule(applicationContext) } }
                val mock = remember(edits) { p.getInt("mock", 0) }
                var health by remember { mutableStateOf(HealthNow()) }
                val insights = CoachJob.insights
                var syncs by remember { mutableIntStateOf(0) }
                var asked by remember { mutableStateOf(false) }
                var lastResume by remember { mutableIntStateOf(-1) }
                // Reads on opening, on coming back to the app or the dashboard, on request, and every minute
                val atHome = screen == "home"
                LaunchedEffect(atHome, resumes, live, syncs, cardio) {
                    if (!live) {
                        if (asked) { delay(500); asked = false; toast(this@MainActivity, "Mock data is on. Turn on live data in Settings.") }
                        return@LaunchedEffect
                    }
                    if (Crashes.safe) return@LaunchedEffect
                    // Coming back to the app reads right away, wherever you are in it: you may have just opened the app of your ring or watch. Going to another tab isn't a reason to.
                    val back = resumes != lastResume; lastResume = resumes
                    if (!atHome && !asked && !back) delay((health.syncedAt + LOOK_EVERY - System.currentTimeMillis()).coerceIn(0L, LOOK_EVERY))
                    var opened = false
                    while (true) {
                        // Always asks Health Connect again. A pull or the refresh button also drops what's remembered of older days. A read that fails is a banner, and never a crash.
                        val (why, fresh) = (if (asked) "Refresh" else if (opened) "Timer" else "Opened") to asked
                        health = health.next { Health.readAll(applicationContext, why, fresh) }
                        opened = opened || health.note == null
                        // Long enough for the indicator to be seen and to settle
                        if (asked) { delay(500); asked = false }
                        delay(LOOK_EVERY)
                    }
                }
                val reported = (if (live) health.day else samples[mock.mod(samples.size)].let { if (cardio) it else it.copy(activities = emptyList()) }).scored(t.sleepMin)
                val details by myDetails.collectAsState(emptyList())
                // What the coach gets to see of today and the week before it, item by item
                val iso = LocalDate.now().toString()
                val eaten by remember(iso) { database(applicationContext).food().entriesBetween("${LocalDate.parse(iso).minusDays(7)}", iso) }.collectAsState(emptyList())
                val exercises by remember { dao.exercises() }.collectAsState(emptyList())
                val pending by remember(iso) { database(applicationContext).food().draftCount(iso) }.collectAsState(0)
                val tracks = remember { database(applicationContext).track() }
                val daily by remember { tracks.daily() }.collectAsState(emptyList())
                val water by remember(iso) { tracks.since(TrackKind.WATER, "${LocalDate.parse(iso).minusDays(7)}") }.collectAsState(emptyList())
                val caffeine by remember(iso) { tracks.since(TrackKind.CAFFEINE, "${LocalDate.parse(iso).minusDays(7)}") }.collectAsState(emptyList())
                val routines = rememberBook(dao)
                val programs by remember { tracks.programs() }.collectAsState(emptyList())
                val programDays by remember { tracks.programDays() }.collectAsState(emptyList())
                val measures by remember { tracks.measures() }.collectAsState(emptyList())
                val fasts by remember { tracks.fasts() }.collectAsState(emptyList())
                val ownCardio by remember { database(applicationContext).sync().activities() }.collectAsState(emptyList())
                val log = remember(eaten, reported, pending, sets, details, exercises, cardio, daily, water, caffeine, routines, programs, programDays, measures, fasts, ownCardio) {
                    val items = foodItems(eaten, reported.sharedFoods)
                    val byDate = details.associateBy { it.date }
                    CoachLog(items.filter { it.date == iso }, pending, workoutMinutes(workoutParts(sets, byDate, java.time.Instant.now(), java.time.ZoneId.systemDefault())), cardio,
                        items.filter { it.date < iso }, byDate, exercises.associate { it.name to it.notes },
                        trackedText(sets, daily, water, waterGoal(applicationContext), caffeine, eaten, nutrientGoals(applicationContext), volumeRules(applicationContext), t, LocalDate.now()),
                        contextText(CoachData(sets, eaten, water, waterGoal(applicationContext), caffeine, caffeineMost(applicationContext), nutrientGoals(applicationContext), volumeRules(applicationContext), routines, programs, programDays, ownCardio, measures, daily, fasts), LocalDate.now()))
                }
                // The food diary comes before Health Connect on every date it has something for
                val food by myFood.collectAsState(emptyList())
                val day = remember(reported, food) { reported.withDiary(food.associateBy { it.date }, LocalDate.now()) }
                // The coach's label counts for the day it was made. After that the app's own score takes over.
                val coached = insights.filterKeys { it.general }.values.filter { it.date == LocalDate.now().toString() && it.live == live }.maxByOrNull { it.at }
                val label = coached?.status ?: status(day, t, if (live) LocalTime.now().hour else 22)
                val problem = if (Crashes.safe) "Safe mode" else health.note
                val shown = when {
                    !live -> "$label (mock data)" to statusColor(label)
                    problem != null -> problem to statusColor("")
                    else -> label to statusColor(label)
                }
                // Workouts, settings and synced data all end up on the widgets
                LaunchedEffect(sets, body, edits, health, food) { if (!Crashes.safe) Widgets.refresh(applicationContext) }
                // Meals and workouts go to Health Connect shortly after they change. The repeat catches a workout ending.
                LaunchedEffect(stored, food, details, edits, resumes) { delay(1500); while (!Crashes.safe) { HealthSync.push(applicationContext); delay(300_000) } }
                // The guide opens once, for new users. Until that's known, only the background shows.
                val guide by setup.state.collectAsState(null)
                LaunchedEffect(guide) {
                    if (guide != null && guide?.completed == null) if (alreadyUsed(p, dao.snapshot().size, dao.bodySnapshot().size)) setup.finish() else setup.begin()
                }
                var foodStart by rememberSaveable { mutableStateOf<String?>(null) }
                // Which part of each tab is open. Leaving a tab and coming back finds it as it was.
                var parts by rememberSaveable { mutableStateOf(hashMapOf<Tab, Section>()) }
                fun part(tab: Tab) = parts[tab] ?: Section.of(tab).first()
                fun open(s: Section) { parts = HashMap(parts).apply { put(s.tab, s) }; screen = s.tab.screen }
                // The page behind a tab that's open, and where it was opened from
                var place by rememberSaveable { mutableStateOf(Place.WATER) }
                var placeFrom by rememberSaveable { mutableStateOf("home") }
                fun goTo(p: Place) { if (p.section != null) open(p.section) else { if (screen != "place") placeFrom = screen; place = p; screen = "place" } }
                // The day the diary and its nutrition show. A new visit starts with today.
                val foodDay = rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
                LaunchedEffect(screen) { if (screen != "food" && screen != "place") foodDay.longValue = LocalDate.now().toEpochDay() }
                val card = wantedCard
                LaunchedEffect(card) { if (card != null) screen = "home" }
                val draft = wantedDraft
                LaunchedEffect(draft) { if (draft != null) open(Section.DIARY) }
                val lead = wantedPlace
                LaunchedEffect(lead) {
                    if (lead == null) return@LaunchedEffect
                    if (lead.startsWith("food:")) { foodStart = lead.removePrefix("food:"); open(Section.DIARY) } else if (lead == "log") open(Section.LOG)
                    else if (lead.startsWith("settings:")) SettingsPage.entries.firstOrNull { it.name == lead.removePrefix("settings:") }?.let { settingsPage = it; screen = "settings" }
                    else Place.entries.firstOrNull { it.name == lead.removePrefix("place:") }?.let { screen = "home"; goTo(it) }
                    wantedPlace = null
                }
                // What the coach's own page opens with
                var coachMode by rememberSaveable { mutableStateOf(Mode.Today) }
                LaunchedEffect(wantedCoach) { wantedCoach?.let { coachMode = it; screen = "coach"; wantedCoach = null } }
                // A newer version introduces itself on the dashboard, so it never covers a set or a meal you're in the middle of
                val resting = RestTimer.running || RestTimer.paused
                LaunchedEffect(AppUpdater.news, screen, resting, card, draft, guide?.completed) { if (AppUpdater.news && screen == "home" && !resting && card == null && draft == null && guide?.completed == true) AppUpdater.introduce() }
                val home = { screen = "home" }
                val g = guide
                if (g?.completed != true) {
                    if (g?.completed == false) {
                        OnboardingScreen(dao, me.profile, raw.lastOrNull { it.weight != null }?.weight, t, g.step, resumes, changed, { scope.launch { setup.goTo(it) } }) { screen = "home"; scope.launch { setup.finish() } }
                    } else Box(Modifier.fillMaxSize().backdrop())
                    return@AppTheme
                }
                UpdatePanel()
                var startedOver by remember { mutableStateOf(damagedCopy(applicationContext).exists() && !p.getBoolean("damaged_told", false)) }
                if (startedOver) ConfirmPanel("FitDash had to start over", "The file with your data was damaged, so Android cleared it away. A copy was kept: you can save it under Settings, Updates & Setup, Crash Log. If you have a backup, restore it under Backup & Sync.", "Open Backup & Sync",
                    { p.edit().putBoolean("damaged_told", true).apply(); startedOver = false }) { p.edit().putBoolean("damaged_told", true).apply(); startedOver = false; settingsPage = SettingsPage.BACKUP; screen = "settings" }
                AwakeWhileTraining(sets)
                val settings = { page: SettingsPage -> settingsPage = page; screen = "settings" }
                val analyze: (Mode) -> String? = { mode ->
                    if (live && problem == LOADING) "Health data is still loading. Try again in a moment."
                    else {
                        val today = LocalDate.now()
                        val now = LocalTime.now().let { it.hour * 60 + it.minute }
                        val stats = BodyStats(body, t, today)
                        CoachJob.start(this, mode, summaryFor(mode, day, t, sets, today, now, stats, me, log), live)
                        null
                    }
                }
                val desk = CoachDesk(insights, aiReady, day, t, sets, body, me, log, live, analyze, changed) { settings(SettingsPage.AI) }
                val world = World(dao, sets, raw, body, food, me, t, day, movements, live, changed, { open(Section.LOG) }, { foodStart = it ?: "diary"; open(Section.DIARY) }, settings, { goTo(it) }, { open(it) }, desk)
                asksToLog?.let { q -> ConfirmPanel("Add ${q.text}?", "A link asked FitDash to log this for today.", "Add", { asksToLog = null }) { keep { logQuick(applicationContext, q) } } }
                if (screen != "home") BackHandler { screen = "home" }
                // Tapping the tab that's lit goes to its first part, and once there it does what's next in it
                CompositionLocalProvider(LocalGoTo provides { tab, again -> val first = Section.of(tab).firstOrNull()
                    if (!again || screen != tab.screen) screen = tab.screen else if (first != null && part(tab) != first) open(first) else Again.taps++ }) { when (screen) {
                    "log" -> part(Tab.WORKOUTS).let { p -> when (p) { Section.LOG -> LogScreen(dao, sets, t, movements, world, home); Section.PROGRAMS -> ProgramsScreen(world, home); else -> SectionScreen(p, world, LocalDate.now(), {}, home) } }
                    "food" -> part(Tab.FOOD).let { p -> when (p) {
                        Section.DIARY -> NutritionScreen(reported, t, live, aiReady, draft, { wantedDraft = null }, foodStart, { foodStart = null }, foodDay, world, home)
                        Section.RECIPES -> RecipesScreen(world, aiReady, home)
                        else -> SectionScreen(p, world, LocalDate.ofEpochDay(foodDay.longValue), { foodDay.longValue = it.toEpochDay() }, home)
                    } }
                    "progress" -> part(Tab.PROGRESS).let { p -> when (p) {
                        Section.OVERVIEW -> ProgressScreen(dao, sets, raw, body, food, t, day, live, health.syncedAt, world, home)
                        Section.BODY -> BodyScreen(dao, raw, me, health.body.takeIf { live }, t, changed, world, home)
                        else -> SectionScreen(p, world, LocalDate.now(), {}, home)
                    } }
                    "health" -> SectionScreen(part(Tab.HEALTH), world, LocalDate.now(), {}, home)
                    "coach" -> CoachScreen(desk, coachMode, { coachMode = it }, home)
                    "settings" -> SettingsScreen(dao, sets, raw, me, t, resumes, settingsPage, changed, { settingsPage = SettingsPage.MAIN; screen = "import" }, { scope.launch { setup.begin() } }, home)
                    "import" -> ImportScreen { screen = "settings" }
                    "place" -> key(place) { PlaceScreen(place, world) { screen = placeFrom.takeIf { it != "place" } ?: "home" } }
                    else -> DashboardScreen(dao, name, sets, body, me, health.body.takeIf { live }, day, t, shown, cardio, desk,
                        Sync(live, asked, health.syncedAt, health.trouble) { asked = true; syncs++ }, changed, card, { wantedCard = null }, Go({ open(Section.LOG) }, { open(Section.BODY) }, settings, { open(Section.DIARY) }, { coachMode = it; screen = "coach" }), world)
                } }
            }
        }
    }
}
