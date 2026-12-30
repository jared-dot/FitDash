package com.example.fitdash

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.health.connect.client.PermissionController
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * The first-run guide. Every answer is saved as it's given, and every step can be skipped, so leaving halfway loses nothing. `lastWeight` is the
 * latest weigh-in, if there is one, and counts before anything typed here.
 */
@Composable
fun OnboardingScreen(dao: SetDao, profile: BodyProfile, lastWeight: Double?, t: Targets, step: Int, resumes: Int, changed: () -> Unit, goTo: (Int) -> Unit, finish: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var granted by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(resumes) { granted = runCatching { Health.granted(context) }.getOrDefault(emptySet()) }
    val connect = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { all ->
        granted = all
        // Connecting is asking for real numbers instead of the samples
        if (all.isNotEmpty()) prefs(context).edit().putBoolean("live", true).apply()
        changed()
    }
    val connected = !granted.isNullOrEmpty()
    var cardio by remember { mutableStateOf(prefs(context).getBoolean("cardio", false)) }
    val at = SetupStep.entries[step.coerceIn(0, SETUP_STEPS - 1)]
    fun move(to: Int) { focus.clearFocus(); goTo(to) }
    BackHandler(enabled = step > 0) { move(step - 1) }
    Page({
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Step ${step + 1} of $SETUP_STEPS", Modifier.weight(1f), color = Muted, fontSize = 14.sp)
            if (step < SETUP_STEPS - 1) Text("Skip Setup", Modifier.clip(SmallShape).clickable(role = Role.Button) { focus.clearFocus(); finish() }.padding(horizontal = 12.dp, vertical = 13.dp), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        Row(Modifier.fillMaxWidth().semantics { contentDescription = "Step ${step + 1} of $SETUP_STEPS" }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(SETUP_STEPS) { Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (it <= step) Accent else Track)) }
        }
    }, side = 16.dp) {
        // Each step starts at its top
        key(step) {
            Column(Modifier.weight(1f).pageScroll().padding(vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                when (at) {
                    SetupStep.BACKUP -> BackupStep(resumes, changed, { move(step + 1) }, finish)
                    SetupStep.PROFILE -> ProfileStep(dao, profile, lastWeight, t, changed)
                    SetupStep.LOOK -> LookStep()
                    SetupStep.HEALTH -> HealthStep(granted, Health.available(context)) { connect.go(context, Health.permissions(context) + Health.recoveryPermissions + HealthSync.permissions.values) }
                    SetupStep.WEARABLE -> WearableStep(connected, cardio) { cardio = it; prefs(context).edit().putBoolean("cardio", it).apply(); changed() }
                    SetupStep.EXTRAS -> CameraStep(changed)
                    SetupStep.SUMMARY -> SummaryStep(t, connected, resumes)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (step > 0) QuietButton("Back", Modifier.weight(0.7f)) { move(step - 1) }
            when {
                at == SetupStep.SUMMARY -> MainButton("Start Using FitDash", Modifier.weight(1.6f)) { finish() }
                // Both of its cards lead on by themselves
                at == SetupStep.BACKUP -> MainButton("Stay Local for Now", Modifier.weight(1.6f), Ink) { move(step + 1) }
                at == SetupStep.HEALTH && !connected -> MainButton("Skip for Now", Modifier.weight(1.6f), Ink) { move(step + 1) }
                at == SetupStep.WEARABLE && !cardio -> MainButton("Skip", Modifier.weight(1.6f), Ink) { move(step + 1) }
                else -> MainButton("Continue", Modifier.weight(1.6f)) { move(step + 1) }
            }
        }
    }
}

@Composable
private fun Heading(title: String, text: String) {
    Text(title, color = Ink, fontSize = 25.sp, lineHeight = 31.sp, fontFamily = TitleFont, fontWeight = Heavy)
    Text(text, color = Muted, fontSize = 15.sp, lineHeight = 21.sp)
}

@Composable
private fun Glass(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().card().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

@Composable
private fun ProfileStep(dao: SetDao, profile: BodyProfile, lastWeight: Double?, t: Targets, changed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = prefs(context)
    val today = LocalDate.now()
    // Edits build on the last one, even if the database hasn't answered yet
    var latest by remember { mutableStateOf(profile) }
    val sent = remember { mutableSetOf<BodyProfile>() }
    var name by remember { mutableStateOf(displayName(context)) }
    var age by remember { mutableStateOf(ageFrom(p.getString("birth_year", null), today)?.toString().orEmpty()) }
    var feet by remember { mutableStateOf("") }
    var inches by remember { mutableStateOf("") }
    var weight by remember { mutableStateOf(p.getString("bw", null).orEmpty()) }
    var goal by remember { mutableStateOf(p.getString("goal_weight", null).orEmpty()) }
    var activity by remember { mutableStateOf(savedActivity(p)) }
    var pace by remember { mutableStateOf(savedPace(p)) }
    var own by remember { mutableStateOf(!guideOwns(savedTargets(p), p.getString("targets_by_guide", null))) }
    // The profile loads a moment after the screen, and mustn't replace what's being typed
    LaunchedEffect(profile) {
        if (profile in sent) return@LaunchedEffect
        latest = profile
        feet = profile.height?.let { "${(it / 12).toInt()}" }.orEmpty()
        inches = profile.height?.let { fmt(Math.round((it % 12) * 10) / 10.0) }.orEmpty()
    }
    fun save(next: BodyProfile) { latest = next; sent += next; scope.launch { dao.saveProfile(next) } }
    val years = age.trim().toIntOrNull()?.takeIf { it in 13..100 }
    val f = number(feet)
    val i = if (inches.isBlank()) 0.0 else number(inches)
    val tall = if (f != null && i != null && i >= 0 && i < 12) (f * 12 + i).takeIf { it in 48.0..96.0 } else null
    val pounds = lastWeight ?: number(weight)?.takeIf { it in 60.0..900.0 }
    val goalPounds = number(goal)?.takeIf { it in 60.0..900.0 }
    val result = startTargets(SetupAnswers(years, latest.sex, tall, pounds, goalPounds, activity, pace))
    // Every answer is kept as soon as it makes sense, and the targets follow along
    LaunchedEffect(years) { if (years != null) p.edit().putString("birth_year", "${today.year - years}").apply() }
    LaunchedEffect(tall) { if (tall != null && tall != latest.height) save(latest.copy(height = tall)) }
    LaunchedEffect(weight) { if (number(weight)?.let { it in 60.0..900.0 } == true && weight.trim() != p.getString("bw", null)) { p.edit().putString("bw", weight.trim()).apply(); changed() } }
    LaunchedEffect(goal) { if ((goal.isBlank() || goalPounds != null) && goal.trim() != p.getString("goal_weight", null).orEmpty()) { p.edit().putString("goal_weight", goal.trim()).apply(); changed() } }
    LaunchedEffect(result, own) { if (result != null && !own && savedTargets(p).joinToString("/") { it.orEmpty() } != result.saved) { saveTargets(p, result); changed() } }

    Heading("About You", "A few answers set your daily calories and macros. Everything stays on this phone, and you can change it later in Settings.")
    Glass {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            // The label sits above, so what to type, and that it's optional, shows right away
            Text("Display Name", color = Muted, fontSize = 13.sp)
            Entry(name, { name = it.take(40); saveDisplayName(context, name); changed() }, null, Modifier.fillMaxWidth().semantics { contentDescription = "Display Name" }, placeholder = "Your name (optional)")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Entry(age, { age = it }, "Age", Modifier.weight(1f), KeyboardType.Number)
            Entry(feet, { feet = it }, "Feet", Modifier.weight(1f), KeyboardType.Number)
            Entry(inches, { inches = it }, "Inches", Modifier.weight(1f), KeyboardType.Decimal)
        }
        Segments(sexes, sexes.indexOf(latest.sex)) { save(latest.copy(sex = sexes[it])) }
        Text("Sex at birth, because the calorie formula and the strength standards differ.", color = Muted, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (lastWeight == null) Entry(weight, { weight = it }, "Weight (lbs)", Modifier.weight(1f), KeyboardType.Decimal)
            else Column(Modifier.weight(1f).align(Alignment.CenterVertically)) {
                Text("%.1f lbs".format(lastWeight), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Text("Your last weigh-in", color = Muted, fontSize = 13.sp)
            }
            Entry(goal, { goal = it }, "Goal (lbs)", Modifier.weight(1f), KeyboardType.Decimal)
        }
    }
    Glass {
        Text("How active are you?", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        ActivityLevel.entries.forEach { a -> Choice(a.label, a.detail, a == activity) { activity = a; p.edit().putString("activity", a.name).apply() } }
    }
    Glass {
        Text("What are you aiming for?", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        GoalPace.entries.forEach { g -> Choice(g.label, null, g == pace) { pace = g; p.edit().putString("goal_pace", g.name).apply(); save(latest.copy(phase = g.phase)) } }
    }
    Glass {
        Text("Your daily targets", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        if (result == null) Text("They're worked out from your height, weight, age and activity. Without those, FitDash starts with %,d kcal.".format(t.kcal), color = Muted, fontSize = 14.sp)
        else {
            Text("%,d kcal".format(result.kcal), color = Gold, fontSize = 27.sp, fontWeight = FontWeight.SemiBold)
            Text("Protein ${result.protein} g, carbs ${result.carbs} g, fat ${result.fat} g", color = Ink, fontSize = 15.sp)
            result.notes.forEach { Text(it, color = Orange, fontSize = 13.sp) }
            Text("About %,d kcal would keep your weight level. These are estimates from the Mifflin-St Jeor formula, not medical advice, and the Week check-in suggests changes once it sees how your weight really moves.".format(result.upkeep), color = Muted, fontSize = 13.sp)
            if (own) {
                Rule()
                Text("You've set your own: %,d kcal, protein ${t.protein} g, carbs ${t.carbs} g, fat ${t.fat} g. They stay unless you replace them.".format(t.kcal), color = Muted, fontSize = 13.sp)
                MainButton("Use These Targets", Modifier.fillMaxWidth()) { saveTargets(p, result); own = false; changed() }
            }
        }
    }
}

/** The guide itself changes along, so what you see is what you get. */
@Composable
fun LookStep() {
    Heading("Choose Your Look", "Tap one and the whole app follows right away. You can change it anytime in Settings under Appearance.")
    Glass { AppearancePicker(short = true) }
}

@Composable
private fun Choice(label: String, detail: String?, on: Boolean, pick: () -> Unit) = CheckRow(label, on, detail) { pick() }

@Composable
private fun HealthStep(granted: Set<String>?, available: Boolean, connect: () -> Unit) {
    val context = LocalContext.current
    Heading("Your health data", "Health Connect is where Android apps share it. FitDash reads your steps, sleep, food, weight and workouts from it, and can add the meals and workouts you log here.")
    Glass {
        val missing = remember(granted) { Health.missing(context, granted.orEmpty()) }
        when {
            !available -> {
                Text("Health Connect isn't on this phone, or it needs an update.", color = Orange, fontSize = 15.sp)
                MainButton("Get Health Connect", Modifier.fillMaxWidth()) { openApp(context, "com.google.android.apps.healthdata") }
            }
            granted == null -> Text("Checking…", color = Muted, fontSize = 15.sp)
            granted.isEmpty() -> {
                MainButton("Connect Health Connect", Modifier.fillMaxWidth(), onClick = connect)
                Text("Android shows a list. Tap Allow all, or pick only what you want to share. If no list appears, open Health Connect below and allow FitDash there.", color = Muted, fontSize = 13.sp)
                QuietButton("Open Health Connect", Modifier.fillMaxWidth(), icon = Ico.Launch) { openHealthConnect(context) }
            }
            else -> {
                Text(if (missing.isEmpty()) "Connected" else "Connected, but not to ${missing.joinToString(" or ")}", color = if (missing.isEmpty()) Green else Gold, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                if (missing.isNotEmpty()) QuietButton("Allow the Rest", Modifier.fillMaxWidth(), onClick = connect)
            }
        }
    }
    if (granted.isNullOrEmpty()) Text("Without it, the dashboard shows sample numbers for steps and sleep. The workout log and the food diary work either way.", color = Muted, fontSize = 13.sp)
}

@Composable
private fun WearableStep(connected: Boolean, cardio: Boolean, show: (Boolean) -> Unit) {
    val context = LocalContext.current
    Heading("Fitbit or another wearable", "Optional. A watch or band sends its steps, sleep and activities to its own app, and that app passes them on through Health Connect.")
    Glass {
        Text("With a Fitbit", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Text("In Google Health, tap Connections, then Partner apps, then Manage Health Connect. Allow it to share steps, sleep, weight and exercise.", color = Muted, fontSize = 14.sp)
        QuietButton("Open Google Health", Modifier.fillMaxWidth(), icon = Ico.Launch) { openApp(context, GOOGLE_HEALTH) }
        Text("Any other watch works the same way if its app can share with Health Connect.", color = Muted, fontSize = 13.sp)
        Rule()
        ToggleRow("Show Cardio Tracking", "Adds walks, runs and workouts from your watch to the Steps card", cardio, change = show)
        if (!connected) Text("This needs Health Connect, from the step before.", color = Gold, fontSize = 13.sp)
    }
}

@Composable
private fun CameraStep(changed: () -> Unit) {
    val context = LocalContext.current
    val (camera, ask) = rememberCameraAccess()
    Heading("Camera, alerts and AI", "Scan barcodes, estimate a meal from its photo, see your rest timer outside the app, and get a coach that reads your day.")
    Glass {
        Text("Camera", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        when (camera) {
            CameraAccess.GRANTED -> Text("Allowed", color = Green, fontSize = 15.sp)
            CameraAccess.BLOCKED -> {
                Text("The camera is turned off for FitDash. You can still type barcodes and pick photos you've taken.", color = Muted, fontSize = 14.sp)
                QuietButton("Open App Settings", Modifier.fillMaxWidth()) { openAppSettings(context) }
            }
            else -> {
                MainButton("Allow Camera", Modifier.fillMaxWidth(), onClick = ask)
                Text("Only used while a scanner or the meal camera is open.", color = Muted, fontSize = 13.sp)
            }
        }
    }
    Glass {
        var alerts by remember { mutableStateOf(RestNotes.allowed(context)) }
        LifecycleResumeEffect(Unit) { alerts = RestNotes.allowed(context); onPauseOrDispose { } }
        val askAlerts = rememberNotificationRequest { alerts = it }
        Text("Notifications", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        if (alerts) Text("On", color = Green, fontSize = 15.sp)
        else {
            QuietButton("Allow Notifications", Modifier.fillMaxWidth(), onClick = askAlerts)
            Text("Only for the rest timer and, if you turn it on, the bedtime reminder.", color = Muted, fontSize = 13.sp)
        }
    }
    Glass {
        var version by remember { mutableIntStateOf(0) }
        // Copy and paste, unless a key is already there
        var active by remember { mutableStateOf(AiSetup.active(context)?.takeIf { AiSetup.config(context, it).ready }) }
        val free = listOf(AiProviderPreset.GEMINI, AiProviderPreset.OPENROUTER, AiProviderPreset.GROQ)
        Text("AI for meals and coaching", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Segments(listOf("Copy & Paste", "Free API Key"), if (active == null) 0 else 1) { active = if (it == 0) null else active ?: AiProviderPreset.GEMINI; AiSetup.choose(context, active); changed() }
        val a = active
        if (a == null) Text("No key needed. FitDash writes the prompts. You paste them into any AI app, and paste a meal's answer back.", color = Muted, fontSize = 14.sp)
        else {
            if (a == AiProviderPreset.OLLAMA) Text("Your own server is set up. You can change it in Settings under AI Provider.", color = Muted, fontSize = 14.sp)
            else {
                Picker(free.map { it.label }, free.indexOf(a)) { active = free[it]; AiSetup.choose(context, active); changed() }
                key(a) { ProviderFields(a, version, simple = true) { version++; changed() } }
            }
            Text("Copy and paste keeps working as well.", color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SummaryStep(t: Targets, connected: Boolean, resumes: Int) {
    val context = LocalContext.current
    val p = prefs(context)
    val camera = remember(resumes) { context.checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED }
    val ai = remember { AiSetup.first(context) }
    val look by remember { lookStore(context) }.appearance.collectAsState(Appearance(template = Look.now.template))
    Heading("You're set", "Here's what FitDash starts with. All of it can be changed in Settings, and this guide can be opened again from there.")
    Glass {
        displayName(context).let { if (it.isNotEmpty()) Fact("Name", it) }
        Fact("Daily calories", "%,d kcal".format(t.kcal), Gold)
        Fact("Macros", "P ${t.protein}, C ${t.carbs}, F ${t.fat} g")
        t.goalWeight?.let { Fact("Goal weight", "${fmt(it)} lbs") }
        savedPace(p)?.let { Fact("Pace", it.label) }
        Fact("Look", look.template.label + if (look.template.locked) "" else ", ${look.usedMode.label}")
        Rule()
        Fact("Health Connect", if (connected) "Connected" else "Not connected", if (connected) Green else Muted)
        Fact("Cardio from a watch", if (p.getBoolean("cardio", false)) "Shown" else "Off", if (p.getBoolean("cardio", false)) Green else Muted)
        Fact("Camera", if (camera) "Allowed" else "Asked when you need it", if (camera) Green else Muted)
        Fact("AI", ai?.preset?.short ?: "Copy & Paste", if (ai != null) Green else Ink)
    }
    if (!connected) Text("Steps and sleep show sample numbers until you connect Health Connect in Settings.", color = Muted, fontSize = 13.sp)
    CreditsNote()
}
