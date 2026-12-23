package com.example.fitdash

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.launch

/** Everything here saves as it is changed. `changed` tells the rest of the app to re-read the settings. */
@Composable
fun SettingsScreen(dao: SetDao, sets: List<SetEntry>, raw: List<BodyEntry>, me: Me, t: Targets, resumes: Int, changed: () -> Unit, openImport: () -> Unit, openSetup: () -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var secretEdits by remember { mutableIntStateOf(0) }
    var restored by remember { mutableIntStateOf(0) }
    val p = prefs(context)
    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().imePadding().padding(horizontal = 14.dp)) {
        TopBar("Settings", back, "Back to dashboard", "Changes save as you make them")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {

            SectionBar("Profile")
            Group {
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
                        QuietButton(if (hasPhoto) "Change photo" else "Choose photo", Modifier.fillMaxWidth()) { photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                        if (hasPhoto) QuietButton("Remove photo", Modifier.fillMaxWidth(), Muted) { Photo.remove(context) }
                    }
                }
                Entry(name, { name = it.take(40); saveDisplayName(context, name); changed() }, "Display Name", placeholder = "Your name (optional)")
                Text("Without a name, the dashboard greets you by the time of day. Your photo is copied into the app. Both stay on this phone.", color = Muted, fontSize = 13.sp)
            }

            SectionBar("Body Profile & DEXA Baseline")
            Group {
                ProfileFields(dao, me.profile)
                TwoSettings("goal_weight", "Goal weight (lbs)", "None", changed, "goal_fat", "Goal body fat (%)", "None")
                goalCheck(t.goalWeight, t.goalFat, me.fatFreeMassLbs)?.let { Text(it, color = Gold, fontSize = 13.sp) }
                TwoSettings("pace_low", "Slowest cut (lb/wk)", "0.5", changed, "pace_high", "Fastest cut (lb/wk)", "1")
                Text("The Week check-in compares your two-week weight trend with this band before it says to raise, hold or lower calories. A recomp aims to stay level, and a lean bulk for +0.25 to +0.5 lb/wk.", color = Muted, fontSize = 13.sp)
            }
            DexaCard(dao, me, raw)
            Calibration(me, raw, t, changed)

            SectionBar("Strength Level")
            Group {
                var standards by remember { mutableStateOf(false) }
                var mapping by remember { mutableStateOf(false) }
                val s = remember(sets, t, me) { strength(sets, t.bw, saved = me.mapping, female = me.female) }
                Text(if (s.ranked) "${s.rank}, level ${s.level} of $topTier. ${s.basis}." else "No level yet. Log a core lift to get one.", color = Color.White, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuietButton("Standards", Modifier.weight(1f), icon = Ico.Trophy) { standards = true }
                    QuietButton("Mapping", Modifier.weight(1f), icon = Ico.Link) { mapping = true }
                }
                if (standards) StandardsPanel(dao, sets, s, me) { standards = false }
                if (mapping) MappingPanel(dao, sets, me.mapping) { mapping = false }
            }

            SectionBar("Targets & Macros")
            Group {
                TwoSettings("gym", "Workouts per week", "4", changed, "steps", "Daily steps", "6500")
                TwoSettings("sleep", "Sleep goal (hours)", "8", changed, "kcal", "Daily calories", "1700")
                TwoSettings("protein", "Protein (g)", "${t.protein} auto", changed, "carbs", "Carbs (g)", "${t.carbs} auto")
                TwoSettings("fat", "Fat (g)", "${t.fat} auto", changed, "bw", "Bodyweight (lbs)", "170")
                Text("Food you log in FitDash counts first, and days without any use Health Connect. " +
                    "Blank macros are split from your calories. Bodyweight is only used until you log a weigh-in.", color = Muted, fontSize = 13.sp)
                Rule()
                TwoSettings("inc", "Weight step (lbs)", "5", changed, "rest", "Rest timer (sec)", "90")
                Text("These are the workout defaults. Any exercise can have its own under its info button.", color = Muted, fontSize = 13.sp)
            }

            SectionBar("Steps & Pace")
            Group { StepPaceSettings(t, changed) }

            SectionBar("Sleep & Bedtime")
            Group { BedtimeSettings(t, changed) }

            SectionBar("Connected Apps & Launchers")
            Group { Connections(resumes, changed, back) }
            AppLaunchers()

            SectionBar("Home Screen Widgets")
            Group { WidgetSettings(resumes) }


            SectionBar("AI Coach")
            Group {
                KeyEntry("gemini", "Gemini API key (optional)", secretEdits) { secretEdits++; changed() }
                Text("Get a free key at aistudio.google.com. It stays on this phone. Tapping Analyze sends a summary of your " +
                    "workouts, activities, steps, sleep, the foods you logged today, nutrition, body profile and DEXA results to Google. When a new exercise isn't recognized, its name is sent once with your other exercise names, to match and clean it up. Google may use free-tier content to improve its products.", color = Muted, fontSize = 13.sp)
            }

            SectionBar("Meal AI Provider")
            Group { MealAiSettings(secretEdits) { secretEdits++; changed() } }

            SectionBar("Portion References")
            Group { PortionSettings(restored) }

            SectionBar("API Keys & Food Sources")
            Group { FoodSourceSettings(remember(secretEdits) { MealAi.first(context) != null }) { secretEdits++; changed() } }

            SectionBar("Updates & Setup")
            Group {
                UpdateSettings()
                Rule()
                QuietButton("Re-run Setup Guide", Modifier.fillMaxWidth(), onClick = openSetup)
                Text("Goes through your profile, targets and connections again. What you've already set stays unless you change it.", color = Muted, fontSize = 13.sp)
            }

            SectionBar("Backup / CSV")
            Group {
                var confirming by remember { mutableStateOf(false) }
                val importCsv = rememberCsvImport(dao)
                val exportCsv = rememberCsvExport(sets)
                val backup = rememberSaveFile("application/json", "FitDash_Backup.json", "Backup saved") { writeBackup(context) }
                val restore = rememberOpen { text -> restoreBackup(context, text).also { restored++; changed() } }
                Text("Full backup", color = Color.White, fontSize = 16.sp)
                Text("Workouts, routines, exercise notes, food diary, recipes, imported activities, weigh-ins, DEXA scans, your profile, portion references and settings. Your API keys and photos aren't included.", color = Muted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MainButton("Back up", Modifier.weight(1f), onClick = backup)
                    QuietButton("Restore", Modifier.weight(1f)) { confirming = true }
                }
                Rule()
                Text("Import from other apps", color = Color.White, fontSize = 16.sp)
                Text("Meals, workouts and weight from Health Connect's history, or from a CSV, JSON or zip file such as MyFitnessPal's export.", color = Muted, fontSize = 13.sp)
                MainButton("Import Data", Modifier.fillMaxWidth(), onClick = openImport)
                Rule()
                Text("FitNotes CSV", color = Color.White, fontSize = 16.sp)
                Text("Finished sets only. Importing skips sets you already have.", color = Muted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuietButton("Import", Modifier.weight(1f), onClick = importCsv)
                    QuietButton("Export", Modifier.weight(1f), onClick = exportCsv)
                }
                if (confirming) ConfirmPanel("Restore a backup?", "This replaces every workout, routine, food, recipe, weigh-in, scan and setting in the app with what's in the file.", "Choose file",
                    { confirming = false }, restore)
            }
        }
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().card().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

/** Two number settings side by side. The placeholder shows what applies when a field is blank. */
@Composable
private fun TwoSettings(key1: String, label1: String, blank1: String, changed: () -> Unit, key2: String, label2: String, blank2: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Setting(key1, label1, blank1, Modifier.weight(1f), changed)
        Setting(key2, label2, blank2, Modifier.weight(1f), changed)
    }
}

@Composable
private fun Setting(key: String, label: String, blank: String, modifier: Modifier, changed: () -> Unit) {
    val p = prefs(LocalContext.current)
    val stored = p.getString(key, null).orEmpty()
    var text by remember { mutableStateOf(stored) }
    // Picks up values changed elsewhere, such as by restoring a backup
    LaunchedEffect(stored) { if (stored != text.trim()) text = stored }
    // The label sits above the field so the placeholder, which is the value in use, always shows
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, color = Muted, fontSize = 13.sp)
        Entry(text, { text = it; p.edit().putString(key, it.trim()).apply(); changed() }, null, Modifier.fillMaxWidth().semantics { contentDescription = label },
            KeyboardType.Decimal, placeholder = blank)
    }
}

@Composable
private fun ColumnScope.Connections(resumes: Int, changed: () -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val p = prefs(context)
    var live by remember { mutableStateOf(p.getBoolean("live", false)) }
    var granted by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(resumes) { granted = runCatching { Health.granted(context) }.getOrDefault(emptySet()) }
    val connect = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted = it; changed() }
    val available = Health.available(context)
    var cardio by remember { mutableStateOf(p.getBoolean("cardio", false)) }
    val wanted = remember(cardio) { Health.permissions(context) }
    val missing = remember(cardio, granted) { Health.missing(context, granted.orEmpty()) }

    ToggleRow(if (live) "Live data" else "Mock data",
        if (live) "From Health Connect. Checks for new data every 2 minutes, or pull down on the dashboard." else "Sample steps, sleep and nutrition", live) {
        live = it; p.edit().putBoolean("live", it).apply(); changed()
    }
    if (!live) QuietButton("Show next sample day", Modifier.fillMaxWidth()) {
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
        MainButton(if (missing.size == wanted.size) "Connect Health Connect" else "Allow the rest", Modifier.fillMaxWidth(), enabled = available) { connect.launch(wanted + HealthSync.permissions.values) }
        Text("If no permission screen appears, open Health Connect with the button further down and allow FitDash there.", color = Muted, fontSize = 13.sp)
    }
    if (available) {
        Rule()
        HealthSyncSettings(granted, { connect.launch(HealthSync.permissions.values.toSet()) }, changed)
    }
    if (live && available) {
        var diagnosing by remember { mutableStateOf(false) }
        QuietButton("Health Connect Diagnostics", Modifier.fillMaxWidth(), icon = Ico.Info) { diagnosing = true }
        if (diagnosing) DiagnosticsPanel { diagnosing = false; changed() }
    }
    Rule()
    ToggleRow("Show Cardio Tracking", "Adds walks, runs and workouts from your Fitbit to the Steps card", cardio) { on ->
        cardio = on
        p.edit().putBoolean("cardio", on).apply()
        changed()
        // Asks right away, so turning it on is all there is to do
        if (on && live && available && Health.missing(context, granted.orEmpty()).isNotEmpty()) connect.launch(Health.permissions(context))
    }
    Rule()
    Text("For smart scale readings, turn on Health Connect in the app your scale uses, or in Google Health if they go there first. Allow body fat as well as weight. The Weight card shows what has arrived.", color = Muted, fontSize = 13.sp)
}
