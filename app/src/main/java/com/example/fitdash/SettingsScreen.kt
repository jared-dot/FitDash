package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.launch


/** The main list, and what its rows open. */
enum class SettingsPage(val title: String) {
    MAIN("Settings"),
    // One page for each row of the main list, with what belongs together on it
    HUB_GOALS("Goals & Body"), HUB_WORKOUTS("Workouts"), HUB_FOOD("Food"), HUB_LOOK("Appearance"), HUB_NOTES("Notifications"), HUB_AI("AI & Coach"), HUB_APP("Updates & Setup"), ABOUT("Credits & Support"),
    PROFILE("Profile"), GOALS("Calories & Macros"), WEIGHT("Target Weight"), BODY("Body Profile & DEXA"), STRENGTH("Strength Level"),
    ACTIVITY("Daily & Weekly Goals"), ACTIVE_DAY("Active Day"), SLEEP("Sleep & Bedtime"), WORKOUT("Workout Defaults"), PORTIONS("Portion References"),
    AI("AI Provider"), NO_KEY("Without an API Key"), FOODS("Food Databases"),
    APPS("Apps & Devices"), HEALTH("Health Connect"), GOOGLE("Google Health"), RENPHO("Renpho Health"), RINGCONN("RingConn"), SHORTCUTS("App Shortcuts"), WIDGETS("Home Screen Widgets"), BACKUP("Backup & Sync"),
    MEALS("Meals"), NUTRIENTS("Nutrient Goals"), DIET("Allergies & Diet"), REMINDERS("Reminders"), DASHBOARD("Dashboard Cards"), AUTOMATION("Quick Logging & Automation"), UNITS("Units"),
    ALARM("Alarms"), TAGS("Main Lift or Done Tired"), MUSCLES("Exercise Muscles"), DELETED("Deleted Exercises"), CRASHES("Crash Log");

    /** The page this one is on, which is where back leads. */
    val parent: SettingsPage get() = when (this) {
        GOALS, WEIGHT, BODY, STRENGTH, ACTIVITY, ACTIVE_DAY -> HUB_GOALS
        WORKOUT, TAGS, MUSCLES, DELETED -> HUB_WORKOUTS
        MEALS, NUTRIENTS, DIET, PORTIONS, FOODS -> HUB_FOOD
        DASHBOARD, WIDGETS, UNITS -> HUB_LOOK
        REMINDERS, AUTOMATION -> HUB_NOTES
        AI, NO_KEY -> HUB_AI
        HEALTH, GOOGLE, RENPHO, RINGCONN, SHORTCUTS -> APPS
        CRASHES -> HUB_APP
        else -> MAIN
    }
}

/** Everything here saves as it is changed. `changed` tells the rest of the app to re-read the settings. `start` is the page to open on, and back leaves from there. */
@Composable
fun SettingsScreen(dao: SetDao, sets: List<SetEntry>, raw: List<BodyEntry>, me: Me, t: Targets, resumes: Int, start: SettingsPage, changed: () -> Unit, openImport: () -> Unit, openSetup: () -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableStateOf(start) }
    var secretEdits by remember { mutableIntStateOf(0) }
    var restored by remember { mutableIntStateOf(0) }
    // Kept here, so the list is where you left it when you come back from a page
    val scroll = rememberScrollState()
    var granted by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(resumes) { granted = runCatching { Health.granted(context) }.getOrDefault(emptySet()) }
    val connect = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted = it; changed() }
    // The way here, because a page can be reached from more than one other
    var trail by rememberSaveable { mutableStateOf(arrayListOf<SettingsPage>()) }
    fun open(p: SettingsPage) { trail = ArrayList(trail + page); page = p }
    fun up() { if (trail.isNotEmpty()) { page = trail.last(); trail = ArrayList(trail.dropLast(1)) } else if (page == start) back() else page = page.parent }
    var newAlarm by remember { mutableStateOf(false) }
    if (page != SettingsPage.MAIN) BackHandler { up() }
    var query by rememberSaveable { mutableStateOf("") }
    val secretsChanged = { secretEdits++; changed() }

    if (page == SettingsPage.MAIN) Page({ TopBar("Settings", back, "Back to dashboard", large = true); SearchBar(query, "Search settings", Modifier.padding(bottom = 10.dp)) { query = it } }, main = true) {
        Column(Modifier.weight(1f).pageScroll(scroll).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val found = findSettings(query)
            if (query.isNotBlank()) { if (found.isEmpty()) Text("No setting found for \"${query.trim()}\".", color = Muted, fontSize = 15.sp) else Rows(*found.map { p -> @Composable { SettingRow(p.title, detail = if (p.parent == SettingsPage.MAIN) null else p.parent.title) { open(p) } } }.toTypedArray()) }
            else MainSettings(t, resumes, restored + secretEdits, granted) { open(it) }
        }
    } else key(page) {
        Page({ TopBar(page.title, { up() }, actions = if (page == SettingsPage.ALARM) ({ IconBtn(Ico.Plus, "Add an alarm") { newAlarm = true } }) else null) }) {
            Column(Modifier.weight(1f).pageScroll().padding(top = 4.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (page) {
                    SettingsPage.MAIN -> {}
                    SettingsPage.HUB_GOALS, SettingsPage.HUB_WORKOUTS, SettingsPage.HUB_FOOD, SettingsPage.HUB_LOOK, SettingsPage.HUB_NOTES, SettingsPage.HUB_AI, SettingsPage.HUB_APP, SettingsPage.ABOUT ->
                        HubPage(page, dao, sets, me, t, resumes, restored + secretEdits, granted, { connect.go(context, it) }, { open(it) }, changed, openSetup)
                    SettingsPage.ALARM -> AlarmSettings(resumes, newAlarm, { newAlarm = it }, changed)
                    SettingsPage.TAGS -> Group { TagSettings(dao, sets) }
                    SettingsPage.MUSCLES -> Group { MuscleSettings(dao, sets) }
                    SettingsPage.DELETED -> DeletedExercises(dao)
                    SettingsPage.PROFILE -> Group { ProfileSettings(restored, changed) }
                    SettingsPage.GOALS -> {
                        Group {
                            TwoSettings("kcal", "Daily calories", "1700", changed, "protein", "Protein (g)", "${t.protein} auto")
                            TwoSettings("carbs", "Carbs (g)", "${t.carbs} auto", changed, "fat", "Fat (g)", "${t.fat} auto")
                            Text("Blank macros are split from your calories.", color = Muted, fontSize = 13.sp)
                        }
                        Group { MacroPick() }
                    }
                    SettingsPage.WEIGHT -> Group {
                        TwoSettings("goal_weight", "Goal weight (lbs)", "None", changed, "goal_fat", "Goal body fat (%)", "None")
                        Rule()
                        TwoSettings("pace_low", "Slowest cut (lb/wk)", "0.5", changed, "pace_high", "Fastest cut (lb/wk)", "1")
                        Help("How the pace is used", "The Week check-in compares your two-week weight trend with this band before it says to raise, hold or lower calories. A recomp aims to stay level, and a lean bulk for +0.25 to +0.5 lb a week.")
                        Rule()
                        Setting("bw", "Bodyweight (lbs)", "170", Modifier.fillMaxWidth(), changed)
                        Text("Only used until you log a weigh-in.", color = Muted, fontSize = 13.sp)
                    }
                    SettingsPage.BODY -> { Group { ProfileFields(dao, me.profile) }; DexaCard(dao, me, raw); Calibration(me, raw, t, changed) }
                    SettingsPage.STRENGTH -> Group { StrengthSettings(dao, sets, me, t) }
                    SettingsPage.ACTIVITY -> Group {
                        TwoSettings("steps", "Daily steps", "6500", changed, "gym", "Workouts per week", "4")
                        TwoSettings("sleep", "Sleep goal (hours)", "8", changed, null, "", "")
                    }
                    SettingsPage.ACTIVE_DAY -> Group { ActiveDaySettings(t, changed) }
                    SettingsPage.SLEEP -> { Group { BedtimeSettings(t, changed) }; AlarmsRow { open(SettingsPage.ALARM) } }
                    SettingsPage.WORKOUT -> { Group {
                        TwoSettings("inc", "Weight step (lbs)", "5", changed, "rest", "Rest timer (sec)", "90")
                        EffortSettings()
                        Rule()
                        Text("Any exercise can have its own under its info button.", color = Muted, fontSize = 13.sp)
                    }
                    GroupTitle("When a Rest Ends")
                    Group { RestAlerts(); NotificationNote() }
                    GroupTitle("In Your Notifications")
                    Group { var big by remember { mutableStateOf(RestNotes.big(context)) }
                        ToggleRow("Large Countdown", if (android.os.Build.VERSION.SDK_INT >= 36) "Big numbers you can read at a glance. Turn it off to have the time in the status bar instead: Android allows one or the other." else "Big numbers you can read at a glance. Turn it off for Android's usual layout.", big) {
                            big = it; prefs(context).edit().putBoolean(RestNotes.BIG, it).apply(); if (RestTimer.running || RestTimer.paused) RestService.sync(context) } }
                    GroupTitle("Screen")
                    Group { var awake by remember { mutableStateOf(prefs(context).getBoolean(AWAKE, false)) }
                        ToggleRow("Keep Screen On", "While you rest and between the sets of a workout", awake) { awake = it; prefs(context).edit().putBoolean(AWAKE, it).apply() } }
                    Group {
                        Help("If the timer stops in the background", "Some phones close apps to save power, even while a timer runs. On HONOR and Huawei, open Settings, Apps, App launch, find FitDash, turn off automatic management and allow all three switches. On Samsung, set Battery to Unrestricted in the app's settings. On Xiaomi, allow Autostart.")
                        QuietButton("Open App Settings", Modifier.fillMaxWidth()) { openAppSettings(context) }
                    } }
                    SettingsPage.PORTIONS -> Group { PortionSettings(restored) }
                    SettingsPage.AI -> {
                        Text("One setup for the coach, meals, food estimates and exercise names.", Modifier.padding(horizontal = 4.dp), color = Muted, fontSize = 14.sp)
                        Group { AiProviderSettings(secretEdits, secretsChanged) }
                        Group {
                            Help("What gets sent", "Every analysis sends the same things: your workouts with their effort and notes, your routine and program, cardio, steps, sleep and recovery, the foods and drinks of today and the week before, nutrients, goals, weight, measurements, body profile and DEXA results, and your mood and check-ins. A meal estimate sends its photo without the location, its weights and your note. " +
                                "When an exercise isn't recognized, its name is sent once with your other exercise names.\n\nYour name, your photos, your keys, medication, blood pressure and glucose never go along. Keys are encrypted and stay on this phone.")
                        }
                    }
                    SettingsPage.NO_KEY -> { NoKeyCard("1. Copy", "Coach: open AI Coach on the dashboard and tap Copy Prompt.\nMeals: in the Food Diary, tap Paste AI Log, then Copy Prompt."); NoKeyCard("2. Ask", "Paste it into any AI app, such as Gemini or ChatGPT. For a meal, add the photo."); NoKeyCard("3. Paste", "Copy the whole answer and paste it into Paste AI Log. FitDash reads the numbers out of it, and you check them before anything is saved.") }
                    SettingsPage.FOODS -> { Group { FoodSourceSettings(remember(secretEdits) { AiSetup.first(context) != null }, secretsChanged) }; FoodSharingCard() }
                    SettingsPage.APPS -> { AppsAndDevices(granted, resumes, changed) { open(it) }; AppLinks(granted, changed) { open(it) } }
                    SettingsPage.GOOGLE -> GoogleHealthPage(resumes, changed)
                    SettingsPage.CRASHES -> CrashLogPage()
                    SettingsPage.RINGCONN -> RingConnPage(granted, resumes, changed) { connect.go(context, it) }
                    SettingsPage.RENPHO -> RenphoPage(granted, resumes) { connect.go(context, it) }
                    SettingsPage.HEALTH -> Group { Connections(granted, resumes, { connect.go(context, it) }, changed, back) }
                    SettingsPage.SHORTCUTS -> AppLaunchers()
                    SettingsPage.WIDGETS -> Group { WidgetSettings(resumes) }
                    SettingsPage.MEALS -> Group { MealSettings() }
                    SettingsPage.NUTRIENTS -> NutrientSettings()
                    SettingsPage.DIET -> DietSettings()
                    SettingsPage.REMINDERS -> ReminderSettings { open(it) }
                    SettingsPage.DASHBOARD -> DashboardSettings(changed)
                    SettingsPage.AUTOMATION -> AutomationSettings()
                    SettingsPage.UNITS -> UnitSettings()
                    SettingsPage.BACKUP -> BackupSettings(dao, sets, resumes, openImport) { restored++; changed() }
                }
            }
        }
    }
}

/** The list itself: a few groups, with one row for each part of the app. What a row leads to has everything about it on one page. `edits` goes up when keys or a backup changed something the rows show. */
@Composable
private fun MainSettings(t: Targets, resumes: Int, edits: Int, granted: Set<String>?, open: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val name = remember(edits, resumes) { displayName(context) }
    @Composable fun Hub(page: SettingsPage, icon: Ico, tint: Color, value: String? = null, color: Color = Muted) = SettingRow(page.title, value, color = color, icon = { IconTile(icon, tint) }) { open(page) }
    Rows({ SettingRow(name.ifEmpty { "Add your name" }, detail = "Display name and photo", icon = { Avatar(name, 52.dp) }) { open(SettingsPage.PROFILE) } })
    Spacer(Modifier.height(6.dp))
    val alarm = rememberNextAlarm()
    Rows({ Hub(SettingsPage.HUB_GOALS, Ico.Trend, Gold, "%,d kcal".format(t.kcal)) }, { Hub(SettingsPage.HUB_WORKOUTS, Ico.Dumbbell, Pink, "${t.restSec} s rest") }, { Hub(SettingsPage.HUB_FOOD, Ico.Fork, Green) },
        { Hub(SettingsPage.SLEEP, Ico.Clock, Violet, t.bedTarget?.let { "Bed ${clock(it)}" }) }, { Hub(SettingsPage.ALARM, Ico.Bell, Orange, alarm?.let { clock(it.first.minute) } ?: "Off") })
    Spacer(Modifier.height(6.dp))
    val ai = remember(edits, resumes) { AiSetup.active(context) }
    val live = prefs(context).getBoolean("live", false)
    Rows({ Hub(SettingsPage.HUB_AI, Ico.Spark, Violet, ai?.short ?: "Copy & Paste") },
        { Hub(SettingsPage.APPS, Ico.Link, Teal, if (granted == null) null else if (granted.isEmpty()) "Not connected" else if (!live) "Sample data" else "Connected", if (!granted.isNullOrEmpty() && live) Green else Muted) },
        { Hub(SettingsPage.BACKUP, Ico.Refresh, Blue, remember(edits, resumes) { DriveSync.short(context) }) })
    Spacer(Modifier.height(6.dp))
    val notes = remember(resumes) { RestNotes.allowed(context) }
    Rows({ Hub(SettingsPage.HUB_LOOK, Ico.Eye, Accent) }, { Hub(SettingsPage.HUB_NOTES, Ico.Alert, Orange, if (notes) null else "Off", Orange) })
    Spacer(Modifier.height(6.dp))
    Rows({ Hub(SettingsPage.HUB_APP, Ico.Launch, Muted, if (AppUpdater.state.release != null) "Update ready" else AppUpdater.installed, if (AppUpdater.state.release != null) Green else Muted) }, { Hub(SettingsPage.ABOUT, Ico.Heart, Pink) })
}

/** A small colored square with a white sign in it, so a row is found by its color. Material You has the sign alone. */
@Composable
private fun IconTile(icon: Ico, tint: Color) = if (Look.now.you) Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) { Icon24(icon, null, Muted) } else fillOf(tint).let { ground -> Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(ground), contentAlignment = Alignment.Center) { Icon24(icon, null, if (Look.now.glass) Color.White else textOn(ground), 18.dp, pen = 2.2f) } }

/** What a row of the main list leads to. */
@Composable
private fun HubPage(hub: SettingsPage, dao: SetDao, sets: List<SetEntry>, me: Me, t: Targets, resumes: Int, edits: Int, granted: Set<String>?, ask: (Set<String>) -> Unit, open: (SettingsPage) -> Unit, changed: () -> Unit, openSetup: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = prefs(context)
    when (hub) {
        SettingsPage.HUB_GOALS -> {
            GroupTitle("Food")
            Rows({ SettingRow("Calories & Macros", "%,d kcal".format(t.kcal)) { open(SettingsPage.GOALS) } }, {
                val store = remember { lookStore(context) }
                val mode by store.macroMode.collectAsState(MacroMode.GOAL)
                var picking by remember { mutableStateOf(false) }
                Box {
                    SettingRow("Macro Display", mode.label) { picking = true }
                    Box(Modifier.align(Alignment.BottomEnd)) { Menu(picking, { picking = false }) { MacroMode.entries.forEach { m -> MenuItem(m.label, m == mode) { picking = false; scope.launch { store.setMacroMode(m) } } } } }
                }
            })
            GroupTitle("Body")
            Rows({ SettingRow("Target Weight", t.goalWeight?.let { "${fmt(it)} lbs" } ?: "Not set") { open(SettingsPage.WEIGHT) } },
                { SettingRow("Body Profile & DEXA", listOfNotNull(me.profile.height?.let { "${(it / 12).toInt()}'${fmt(Math.round((it % 12) * 10) / 10.0)}\"" }, me.profile.sex).joinToString(", ").ifEmpty { "Not set" }) { open(SettingsPage.BODY) } },
                { val s = remember(sets, t, me) { strength(sets, t.bw, saved = me.mapping, female = me.female) }; SettingRow("Strength Level", if (s.ranked) "${s.level} of $topTier" else "Not yet") { open(SettingsPage.STRENGTH) } })
            GroupTitle("Every Day")
            Rows({ SettingRow("Daily & Weekly Goals", "%,d steps, ${t.gym} workouts".format(t.steps)) { open(SettingsPage.ACTIVITY) } }, { SettingRow("Active Day", "${clock(t.activeDay.from)} to ${clock(t.activeDay.to)}") { open(SettingsPage.ACTIVE_DAY) } },
                { SettingSwitch("Smart Pace Warnings", "No alarm once the day is nearly over", t.smartPace) { p.edit().putBoolean("smart_pace", it).apply(); changed() } })
        }
        SettingsPage.HUB_WORKOUTS -> {
            val kept by remember { dao.exercises() }.collectAsState(emptyList())
            val gone = kept.count { it.hidden }
            Rows({ SettingRow("Workout Defaults", "${fmt(t.increment)} lbs, ${t.restSec} s rest", detail = "Weight step, rest timer, effort and screen") { open(SettingsPage.WORKOUT) } })
            GroupTitle("Exercises")
            Rows({ SettingRow("Main Lift or Done Tired", detail = "What the tags mean, and clearing them") { open(SettingsPage.TAGS) } }, { SettingRow("Exercise Muscles", detail = "What each exercise counts for on the muscle map") { open(SettingsPage.MUSCLES) } },
                { SettingRow("Deleted Exercises", if (gone == 0) "None" else "$gone") { open(SettingsPage.DELETED) } })
            GroupTitle("Cardio")
            var cardio by remember(edits) { mutableStateOf(p.getBoolean("cardio", false)) }
            Rows({ SettingSwitch("Show Cardio Tracking", "Activities from your Fitbit or watch", cardio) { on ->
                cardio = on
                p.edit().putBoolean("cardio", on).apply()
                changed()
                // Asks right away, so turning it on is all there is to do
                if (on && p.getBoolean("live", false) && Health.available(context) && (Health.missing(context, granted.orEmpty()).isNotEmpty() || !granted.orEmpty().containsAll(HealthExtras.activityPermissions))) ask(Health.permissions(context) + HealthExtras.activityPermissions)
            } })
        }
        SettingsPage.HUB_FOOD -> {
            Rows({ SettingRow("Meals", detail = "Names, order and your own") { open(SettingsPage.MEALS) } }, { SettingRow("Nutrient Goals", detail = "Fiber, sodium, vitamins and more") { open(SettingsPage.NUTRIENTS) } },
                { SettingRow("Allergies & Diet", diet(context).let { d -> if (d.empty) "None" else "${d.avoid.size + d.own.size} set" }, detail = "Warnings when a food may not fit") { open(SettingsPage.DIET) } })
            GroupTitle("Where Foods Come From")
            Rows({ SettingRow("Food Databases", detail = "Open Food Facts, USDA and FatSecret") { open(SettingsPage.FOODS) } }, { SettingRow("Portion References", detail = "Your hand and objects, for meal photos") { open(SettingsPage.PORTIONS) } }, {
                var keeping by remember(edits) { mutableStateOf(keepsPhotos(context)) }
                SettingSwitch("Keep Meal Photos", "On this phone only, deleted after $PHOTO_DAYS days", keeping) { keeping = it; savePhotoChoice(context, it) }
            })
        }
        SettingsPage.HUB_LOOK -> {
            Rows({ Box(Modifier.padding(16.dp)) { AppearancePicker() } })
            Rows({ SettingRow("Dashboard Cards", "${dashCards(context).size} shown", detail = "Order, hiding and presets") { open(SettingsPage.DASHBOARD) } }, { SettingRow("Home Screen Widgets") { open(SettingsPage.WIDGETS) } }, { SettingRow("Units", detail = "Water, distance, tape and glucose") { open(SettingsPage.UNITS) } })
        }
        SettingsPage.HUB_NOTES -> {
            var allowed by remember(resumes) { mutableStateOf(RestNotes.allowed(context)) }
            val request = rememberNotificationRequest { allowed = it }
            Rows({ SettingRow("Notifications", if (allowed) "On" else "Off", detail = "Rest timer, alarms, reminders and AI results", color = if (allowed) Muted else Orange) { if (allowed) openNotificationSettings(context) else request() } },
                { SettingRow("Reminders", "${Reminder.entries.count { Reminders.on(context, it) }} on", detail = "Water, meals, workouts, medication and more") { open(SettingsPage.REMINDERS) } },
                { SettingRow("Quick Logging & Automation", detail = "NFC tags, Quick Settings, Tasker") { open(SettingsPage.AUTOMATION) } })
        }
        SettingsPage.HUB_AI -> {
            val ai = remember(edits, resumes) { AiSetup.active(context) }
            Rows({ SettingRow("AI Provider", ai?.short ?: "Copy & Paste", detail = "For the coach, meals, recipes and food estimates") { open(SettingsPage.AI) } }, { SettingRow("Without an API Key", detail = "Copy a prompt, paste the answer") { open(SettingsPage.NO_KEY) } })
        }
        SettingsPage.HUB_APP -> {
            val s = AppUpdater.state
            Rows(
                { SettingRow(if (s.release != null) "Install Update" else "Check for Updates", s.release?.version ?: if (s is UpdateState.Checking) "Checking…" else null, detail = updateLine(s), detailColor = if (s is UpdateState.Failed) Orange else Muted) {
                    if (s.release != null) AppUpdater.show() else if (s !is UpdateState.Checking) AppUpdater.check(context, asked = true)
                } },
                { var auto by remember { mutableStateOf(AppUpdater.onStartup(context)) }; SettingSwitch("Check on Startup", "When you open FitDash, at most once an hour", auto) { auto = it; AppUpdater.setOnStartup(context, it) } },
                { SettingRow("Version", "${AppUpdater.installed} (${BuildConfig.VERSION_CODE})") })
            Rows({ SettingRow("Re-run Setup Guide", detail = "Nothing you've logged is lost", onClick = openSetup) })
            GroupTitle("Diagnostics")
            Rows({ val last = remember(resumes) { Crashes.all(context).firstOrNull { it.closed } }; SettingRow("Crash Log", if (last == null) "None" else null, detail = if (last == null) "What went wrong, if FitDash ever closes by itself" else "Last one: ${Crashes.stamp(last.at)}") { open(SettingsPage.CRASHES) } })
        }
        else -> {
            var thanks by remember { mutableStateOf(false) }
            Rows({ SettingRow("Built by $MAKER") }, { SettingRow("Open Source & Inspirations") { thanks = true } }, { SettingRow("Support on Ko-fi", detail = KO_FI.removePrefix("https://")) { openLink(context, KO_FI) } })
            if (thanks) Panel("Open Source & Inspirations", { thanks = false }) { THANKS.forEach { (what, who) -> Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { CardHead(what); Text(who, color = Muted, fontSize = 14.sp, lineHeight = 20.sp) } } }
        }
    }
}

/** Under Apps & Devices: what's wrong when nothing arrives, and which app a card opens. */
@Composable
private fun AppLinks(granted: Set<String>?, changed: () -> Unit, open: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    var diagnosing by remember { mutableStateOf(false) }
    Rows({ SettingRow("App Shortcuts", detail = "Which app a card on the dashboard opens") { open(SettingsPage.SHORTCUTS) } }, if (granted != null && prefs(context).getBoolean("live", false) && Health.available(context)) ({ SettingRow("Sync Diagnostics", detail = "What arrived, and what didn't") { diagnosing = true } }) else null)
    if (diagnosing) DiagnosticsPanel { diagnosing = false; changed() }
}

/** Exercises you took out of the library, to bring back. Their sets are only here if you kept them. */
@Composable
private fun DeletedExercises(dao: SetDao) {
    val all by remember { dao.exercises() }.collectAsState(null)
    val gone = all?.filter { it.hidden }?.sortedBy { it.name.lowercase() } ?: return
    if (gone.isEmpty()) { Empty(Ico.Dumbbell, "Nothing was deleted", "An exercise you delete from the library or a workout can be brought back here."); return }
    Rows(*gone.map { e -> @Composable { Row(Modifier.heightIn(min = 54.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(e.name, color = Ink, fontSize = 16.sp); Text(e.category, color = Muted, fontSize = 13.sp) }
        Text("Bring Back", Modifier.clip(SmallShape).clickable(role = Role.Button) { keep { dao.saveExercise(e.copy(hidden = false)) } }.padding(horizontal = 12.dp, vertical = 12.dp), color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    } } }.toTypedArray())
    Caption("Brings it back to the library. Routines it was taken out of stay as they are.")
}

// ---- What the list is made of ----

/** A card of rows with a thin line between them. Nulls are left out. In Material You the rows lie on the page itself, without lines. */
@Composable
fun Rows(vararg rows: (@Composable () -> Unit)?) = Column(if (Look.now.you) Modifier.fillMaxWidth().clip(CardShape) else Modifier.fillMaxWidth().card()) {
    rows.filterNotNull().forEachIndexed { i, row -> if (i > 0 && !Look.now.you) Box(Modifier.padding(start = 16.dp)) { Rule() }; row() }
}

/** What it's called, what it's set to, and an arrow if tapping it leads somewhere. */
@Composable
fun SettingRow(title: String, value: String? = null, detail: String? = null, color: Color = Muted, detailColor: Color = Muted, icon: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).heightIn(min = if (Look.now.you) 60.dp else 54.dp).padding(start = 16.dp, end = if (onClick != null) 10.dp else 16.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { icon(); Spacer(Modifier.width(13.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink, fontSize = fontSp(16, 17), fontWeight = if (icon != null && !Look.now.glass && !Look.now.you) FontWeight.SemiBold else null)
            if (detail != null) Text(detail, color = detailColor, fontSize = if (Look.now.you) 14.sp else 13.sp, lineHeight = 18.sp)
        }
        if (value != null) Text(value, Modifier.padding(start = 12.dp).widthIn(max = 168.dp), color = color, fontSize = fontSp(14, 16), textAlign = TextAlign.End, maxLines = 2, lineHeight = fontSp(18, 20), overflow = TextOverflow.Ellipsis)
        // Android's own settings do without the arrow
        if (onClick != null && !Look.now.you) { Spacer(Modifier.width(5.dp)); Icon24(Ico.Right, null, Faint, if (Look.now.glass) 15.dp else 18.dp, pen = if (Look.now.glass) 2.6f else 1.9f) }
    }

@Composable
fun SettingSwitch(title: String, detail: String, on: Boolean, change: (Boolean) -> Unit) = Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { ToggleRow(title, detail, on, change = change) }

/** A row that opens a longer explanation, so the page itself stays short. */
@Composable
fun Help(title: String, text: String) {
    var open by remember { mutableStateOf(false) }
    ActionRow(Ico.Info, title) { open = true }
    if (open) Panel(title, { open = false }) { Text(text, color = Ink, fontSize = 15.sp, lineHeight = 22.sp) }
}

@Composable
private fun NoKeyCard(title: String, text: String) = Group { Text(title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold); Text(text, color = Muted, fontSize = 14.sp, lineHeight = 21.sp) }

@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

// ---- The pages ----

@Composable
private fun ProfileSettings(restored: Int, changed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember(restored) { mutableStateOf(displayName(context)) }
    val photo = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            try { Photo.save(context, uri) } catch (e: Exception) { toast(context, "That photo couldn't be used") }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Avatar(name, 64.dp)
        val hasPhoto = remember(Photo.version) { Photo.file(context).exists() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton(if (hasPhoto) "Change Photo" else "Choose Photo", Modifier.fillMaxWidth()) { photo.go(context, PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
            if (hasPhoto) QuietButton("Remove Photo", Modifier.fillMaxWidth(), Muted) { Photo.remove(context) }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Entry(name, { name = it.take(40); saveDisplayName(context, name); changed() }, "Display Name", Modifier.weight(1f), placeholder = "Your name (optional)")
        if (name.isNotEmpty()) IconBtn(Ico.Close, "Clear name", Muted) { name = ""; saveDisplayName(context, ""); changed() }
    }
    Text("Without a name, the dashboard greets you by the time of day. Both stay on this phone.", color = Muted, fontSize = 13.sp)
}

@Composable
private fun MacroPick() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { lookStore(context) }
    val mode by store.macroMode.collectAsState(MacroMode.GOAL)
    Text("Macro Display", color = Ink, fontSize = 16.sp)
    Picker(MacroMode.entries.map { it.label }, mode.ordinal) { scope.launch { store.setMacroMode(MacroMode.entries[it]) } }
    Text("The arrows next to the macros switch it as well.", color = Muted, fontSize = 13.sp)
}

@Composable
private fun StrengthSettings(dao: SetDao, sets: List<SetEntry>, me: Me, t: Targets) {
    var standards by remember { mutableStateOf(false) }
    var mapping by remember { mutableStateOf(false) }
    val s = remember(sets, t, me) { strength(sets, t.bw, saved = me.mapping, female = me.female) }
    Text(if (s.ranked) "${s.rank}, level ${s.level} of $topTier. ${s.basis}." else "No level yet. Log a core lift to get one.", color = Ink, fontSize = 15.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        QuietButton("Standards", Modifier.weight(1f), icon = Ico.Trophy) { standards = true }
        QuietButton("Mapping", Modifier.weight(1f), icon = Ico.Link) { mapping = true }
    }
    if (standards) StandardsPanel(dao, sets, s, me) { standards = false }
    if (mapping) MappingPanel(dao, sets, me.mapping) { mapping = false }
}

@Composable
private fun BackupSettings(dao: SetDao, sets: List<SetEntry>, resumes: Int, openImport: () -> Unit, restored: () -> Unit) {
    val context = LocalContext.current
    var confirming by remember { mutableStateOf(false) }
    val importCsv = rememberCsvImport(dao)
    val exportCsv = rememberCsvExport(sets)
    val backup = rememberSaveFile("application/json", "FitDash_Backup.json", "Backup saved") { writeBackup(context) }
    val restore = rememberOpen { text -> restoreBackup(context, text).also { restored() } }
    GroupTitle("Google Drive")
    DriveCard(resumes, restored)
    GroupTitle("On This Phone")
    Group {
        Text("Everything you've logged and set up, in one file. Your API keys, sign-ins and photos aren't in it.", color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MainButton("Back Up", Modifier.weight(1f), onClick = backup)
            QuietButton("Restore", Modifier.weight(1f)) { confirming = true }
        }
    }
    GroupTitle("Workouts as a Spreadsheet")
    Group {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuietButton("Import CSV", Modifier.weight(1f), onClick = importCsv)
            QuietButton("Export CSV", Modifier.weight(1f), onClick = exportCsv)
        }
        Text("Finished sets only, and importing skips the ones you already have. Files from FitNotes work, and FitNotes can read these.", color = Muted, fontSize = 13.sp)
    }
    Rows({ SettingRow("Import From Another App", detail = "Meals and workouts through Health Connect, or a file", onClick = openImport) })
    if (confirming) ConfirmPanel("Restore a backup?", "This replaces every workout, routine, food, recipe, weigh-in, scan and setting in the app with what's in the file.", "Choose File",
        { confirming = false }, restore)
}

/** Two number settings side by side. The placeholder shows what applies when a field is blank. */
@Composable
private fun TwoSettings(key1: String, label1: String, blank1: String, changed: () -> Unit, key2: String?, label2: String, blank2: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Setting(key1, label1, blank1, Modifier.weight(1f), changed)
        if (key2 == null) Spacer(Modifier.weight(1f)) else Setting(key2, label2, blank2, Modifier.weight(1f), changed)
    }
}

@Composable
private fun Setting(key: String, label: String, blank: String, modifier: Modifier, changed: () -> Unit) {
    val p = prefs(LocalContext.current)
    val stored = p.getString(key, null).orEmpty()
    var text by remember { mutableStateOf(stored) }
    // Picks up values changed elsewhere, such as by restoring a backup
    // Read again here, because `stored` can be a keystroke old by now and would take back what was just typed
    LaunchedEffect(stored) { p.getString(key, null).orEmpty().let { if (it != text.trim()) text = it } }
    // The label sits above the field so the placeholder, which is the value in use, always shows
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, color = Muted, fontSize = 13.sp)
        Entry(text, { text = it; p.edit().putString(key, it.trim()).apply(); changed() }, null, Modifier.fillMaxWidth().semantics { contentDescription = label },
            KeyboardType.Decimal, placeholder = blank)
    }
}

@Composable
private fun Connections(granted: Set<String>?, resumes: Int, ask: (Set<String>) -> Unit, changed: () -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val p = prefs(context)
    var live by remember { mutableStateOf(p.getBoolean("live", false)) }
    val available = Health.available(context)
    val cardio = p.getBoolean("cardio", false)
    val wanted = remember(cardio) { Health.permissions(context) }
    val missing = remember(cardio, granted) { Health.missing(context, granted.orEmpty()) }

    ToggleRow(if (live) "Live data" else "Mock data",
        if (live) "From Health Connect. Looks for new data when you open FitDash and every minute while it's open. You can also pull down on the dashboard." else "Sample steps, sleep and nutrition", live) {
        live = it; p.edit().putBoolean("live", it).apply(); changed()
    }
    if (!live) QuietButton("Show Next Sample Day", Modifier.fillMaxWidth()) {
        p.edit().putInt("mock", (p.getInt("mock", 0) + 1) % samples.size).apply()
        changed()
        back()
    }
    Rule()
    val (label, color) = when {
        !available -> "Health Connect is unavailable. Install or update it." to Orange
        granted == null -> "Checking…" to Muted
        missing.isEmpty() -> "Connected" to Green
        missing.size == wanted.size -> "Disconnected" to Orange
        else -> "Connected, but not to ${missing.joinToString(" or ")}" to Gold
    }
    Text(label, color = color, fontSize = 15.sp)
    if (missing.isNotEmpty()) {
        MainButton(if (missing.size == wanted.size) "Connect Health Connect" else "Allow the Rest", Modifier.fillMaxWidth(), enabled = available) { ask(wanted + Health.recoveryPermissions + HealthSync.permissions.values) }
        Text("If no permission screen appears, open Health Connect with the button further down and allow FitDash there.", color = Muted, fontSize = 13.sp)
    }
    // Only worth offering once the basics are connected
    if (available && missing.size < wanted.size && !granted.orEmpty().containsAll(Health.recoveryPermissions)) {
        QuietButton("Allow Recovery Readings", Modifier.fillMaxWidth()) { ask(Health.recoveryPermissions) }
        Text("Resting heart rate, heart rate variability, blood oxygen and breathing rate. They only show if your watch or ring records them.", color = Muted, fontSize = 13.sp)
    }
    if (available) {
        Rule()
        HealthSyncSettings(granted, { ask(HealthSync.permissions.values.toSet()) }, changed)
        if (live && missing.size < wanted.size) { Rule(); BackgroundSyncRow(resumes) }
    }
    if (live && available) {
        var diagnosing by remember { mutableStateOf(false) }
        QuietButton("Health Connect Diagnostics", Modifier.fillMaxWidth(), icon = Ico.Info) { diagnosing = true }
        if (diagnosing) DiagnosticsPanel { diagnosing = false; changed() }
    }
    Rule()
    Help("Readings from a smart scale", "Turn on Health Connect in the app your scale uses, or in Google Health if they go there first. Allow body fat as well as weight. The Weight card shows what has arrived.")
}

/** Everything that can be shown another way. Weight stays in pounds, which every chart and record is kept in. */
@Composable
private fun UnitSettings() {
    val p = prefs(LocalContext.current)
    listOf(listOf("Water", "water_unit", "ml", "Milliliters", "oz", "Fluid ounces"), listOf("Distance", "distance_unit", "km", "Kilometers", "mi", "Miles"), listOf("Body measurements", "tape_unit", "in", "Inches", "cm", "Centimeters"), listOf("Blood glucose", "glucose_unit", "mg", "mg/dL", "mmol", "mmol/L"), listOf("Plate calculator", "plate_unit", "lb", "Pounds", "kg", "Kilograms")).forEach { (title, key, a, first, b, second) ->
        var on by remember { mutableStateOf(p.getString(key, a) == b) }
        Group { CardHead(title); Segments(listOf(first, second), if (on) 1 else 0, compact = true) { on = it == 1; p.edit().putString(key, if (on) b else a).apply() } }
    }
    Text("Weights in the log and on the scale are in pounds. The plate calculator can work in kilograms.", color = Muted, fontSize = 13.sp)
}
private operator fun <T> List<T>.component6() = this[5]

/** How hard a set was: off, as RPE, or as reps in reserve. */
@Composable
private fun EffortSettings() {
    val p = prefs(LocalContext.current)
    var mode by remember { mutableStateOf(p.getString("effort", "off") ?: "off") }
    var tips by remember { mutableStateOf(p.getBoolean("next_target", true)) }
    Text("Effort for each set", color = Ink, fontSize = 16.sp)
    val modes = listOf("off", "rpe", "rir")
    Segments(listOf("Off", "RPE", "Reps in reserve"), modes.indexOf(mode).coerceAtLeast(0), compact = true) { mode = modes[it]; p.edit().putString("effort", mode).apply() }
    Text("RPE 10 is nothing left, and 8 is two more reps. Reps in reserve count those reps directly.", color = Muted, fontSize = 13.sp)
    ToggleRow("Suggest the Next Step", "Weight and reps to try, from your last workout", tips) { tips = it; p.edit().putBoolean("next_target", it).apply() }
}
