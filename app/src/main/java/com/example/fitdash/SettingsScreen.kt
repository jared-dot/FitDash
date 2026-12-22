package com.example.fitdash

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ImportButton(dao: SetDao) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val message = runCatching {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                }
                "Imported ${importCsv(dao, text)} sets"
            }.getOrElse { "Import failed: ${it.message}" }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import FitNotes CSV") }
}

@Composable
fun SettingsScreen(dao: SetDao, sets: List<SetEntry>, resumes: Int, back: () -> Unit) {
    val context = LocalContext.current
    val p = prefs(context)
    var live by remember { mutableStateOf(p.getBoolean("live", false)) }
    var granted by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(resumes) { granted = runCatching { Health.granted(context) }.getOrDefault(emptySet()) }
    val connect = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract()) { granted = it }
    val export = rememberLauncherForActivityResult(CreateDocument("text/csv")) { uri: Uri? ->
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(exportCsv(sets)) }
            }.isSuccess
            Toast.makeText(context, if (ok) "Exported ${sets.size} sets" else "Export failed", Toast.LENGTH_LONG).show()
        }
    }
    val fields = listOf("bw" to "Bodyweight (lbs)", "gym" to "Workouts per week", "steps" to "Daily steps",
        "sleep" to "Sleep goal (hours)", "kcal" to "Daily calories")
    val start = targets(p)
    val values = remember {
        mutableStateMapOf("bw" to "${start.bw}", "gym" to "${start.gym}", "steps" to "${start.steps}",
            "sleep" to "${start.sleepMin / 60.0}", "kcal" to "${start.kcal}")
    }

    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding().imePadding()
        .verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = back) { Text("Back without saving targets") }
        Text(if (live) "Live Health Connect data" else "Mock data", color = Color.White)
        Switch(live, { live = it; p.edit().putBoolean("live", it).apply() })
        if (!live) OutlinedButton(onClick = {
            p.edit().putInt("mock", (p.getInt("mock", 0) + 1) % samples.size).apply()
            back()
        }) { Text("Show next sample day") }
        Text(when {
            !Health.available(context) -> "Health Connect is unavailable. Install or update it."
            granted.containsAll(Health.permissions) -> "Connected"
            granted.any { it in Health.permissions } -> "Partly connected"
            else -> "Disconnected"
        }, color = Color.LightGray)
        Button(enabled = Health.available(context), onClick = { connect.launch(Health.permissions) }) {
            Text("Connect Health Connect")
        }
        fields.forEach { (key, label) ->
            OutlinedTextField(values[key].orEmpty(), { values[key] = it }, Modifier.fillMaxWidth(),
                label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
        Button(onClick = {
            val edit = p.edit()
            values.forEach { (k, v) -> edit.putString(k, v) }
            edit.apply(); back()
        }) { Text("Save targets") }
        ImportButton(dao)
        OutlinedButton(onClick = { export.launch("FitNotes_Export.csv") }) { Text("Export FitNotes CSV") }
    }
}
