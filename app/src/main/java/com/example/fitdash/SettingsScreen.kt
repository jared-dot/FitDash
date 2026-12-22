package com.example.fitdash

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController

private val goalFields = listOf("bw" to "Bodyweight (lbs)", "gym" to "Workouts per week", "steps" to "Daily steps",
    "sleep" to "Sleep goal (hours)", "kcal" to "Daily calories", "protein" to "Protein goal (g), blank for automatic",
    "carbs" to "Carbs goal (g), blank for automatic", "fat" to "Fat goal (g), blank for automatic")
private val logFields = listOf("inc" to "Weight step for + and - (lbs)", "rest" to "Rest timer (seconds)")

@Composable
fun SettingsScreen(dao: SetDao, sets: List<SetEntry>, resumes: Int, back: () -> Unit) {
    val context = LocalContext.current
    val p = prefs(context)
    var live by remember { mutableStateOf(p.getBoolean("live", false)) }
    var granted by remember { mutableStateOf(emptySet<String>()) }
    var key by remember { mutableStateOf(secrets(context).getString("gemini", null).orEmpty()) }
    LaunchedEffect(resumes) { granted = runCatching { Health.granted(context) }.getOrDefault(emptySet()) }
    val connect = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract()) { granted = it }
    val importCsv = rememberCsvImport(dao)
    val exportCsv = rememberCsvExport(sets)
    val values = remember {
        val now = targets(p)
        val shown = mapOf("bw" to fmt(now.bw), "gym" to "${now.gym}", "steps" to "${now.steps}",
            "sleep" to "${now.sleepMin / 60.0}", "kcal" to "${now.kcal}", "inc" to fmt(now.increment), "rest" to "${now.restSec}")
        mutableStateMapOf<String, String>().apply {
            (goalFields + logFields).forEach { (k, _) -> put(k, shown[k] ?: p.getString(k, null).orEmpty()) }
        }
    }
    @Composable
    fun field(name: String, label: String) = OutlinedTextField(value = values[name].orEmpty(),
        onValueChange = { values[name] = it }, modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))

    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().imePadding()
        .verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ico.Left, "Back without saving", onClick = back)
            Text("Settings", Modifier.weight(1f), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Button(onClick = {
                val edit = p.edit()
                values.forEach { (k, v) -> edit.putString(k, v.trim()) }
                edit.apply()
                secrets(context).edit().putString("gemini", key.trim()).apply()
                back()
            }) { Text("Save") }
        }

        Heading("Health data")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (live) "Live Health Connect data" else "Mock data", Modifier.weight(1f), color = Color.White)
            Switch(checked = live, onCheckedChange = { live = it; p.edit().putBoolean("live", it).apply() })
        }
        if (!live) OutlinedButton(onClick = {
            p.edit().putInt("mock", (p.getInt("mock", 0) + 1) % samples.size).apply()
            back()
        }) { Text("Show next sample day") }
        Text(when {
            !Health.available(context) -> "Health Connect is unavailable. Install or update it."
            granted.containsAll(Health.permissions) -> "Connected"
            granted.any { it in Health.permissions } -> "Partly connected"
            else -> "Disconnected"
        }, color = Muted)
        Button(enabled = Health.available(context), onClick = { connect.launch(Health.permissions) }) {
            Text("Connect Health Connect")
        }

        Heading("Goals")
        goalFields.forEach { (k, label) -> field(k, label) }

        Heading("Workout log")
        logFields.forEach { (k, label) -> field(k, label) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = importCsv) { Text("Import CSV") }
            OutlinedButton(onClick = exportCsv) { Text("Export CSV") }
        }

        Heading("AI Coach (optional)")
        OutlinedTextField(value = key, onValueChange = { key = it }, modifier = Modifier.fillMaxWidth(),
            label = { Text("Gemini API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Text("Get a free key at aistudio.google.com. The key stays on this phone. Tapping Analyze My Week sends a 7-day " +
            "summary of your workouts, steps, sleep and nutrition to Google, which may use free-tier content to improve its products.",
            color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, Modifier.padding(top = 10.dp), color = Pink, fontSize = 17.sp, fontWeight = FontWeight.Medium)
