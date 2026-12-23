package com.example.fitdash

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Which food databases to search, their keys, and how each one is doing. */
@Composable
fun FoodSourceSettings(hasGemini: Boolean, changed: () -> Unit) {
    val context = LocalContext.current
    val sources = remember { FoodSources.remotes(context) }
    // Limits run out by themselves, so the labels are looked at again every second
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    fun state(s: FoodSource): SourceState = tick.let { sources.first { p -> p.source == s }.state() }

    Text("Foods you've logged are saved on this phone and always searched first. These are searched after that.", color = Muted, fontSize = 13.sp)
    SourceRow("Open Food Facts", "Packaged foods and barcodes. Free, no key needed.", FoodSource.OFF, state(FoodSource.OFF)) { tick++; changed() }
    Rule()
    SourceRow("USDA FoodData Central", "Whole and cooked foods. Needs a free key.", FoodSource.USDA, state(FoodSource.USDA)) { tick++; changed() }
    if (sourceOn(context, FoodSource.USDA)) {
        SecretEntry("usda", "USDA API key") { tick++ }
        Text("Get one by email at fdc.nal.usda.gov/api-key-signup. It allows 1,000 searches an hour.", color = Muted, fontSize = 13.sp)
    }
    Rule()
    SourceRow("FatSecret", "Restaurant and branded foods. Needs your own free developer account.", FoodSource.FATSECRET, state(FoodSource.FATSECRET)) { tick++; changed() }
    if (sourceOn(context, FoodSource.FATSECRET)) {
        SecretEntry("fatsecret_id", "Client ID / Consumer Key") { tick++ }
        SecretEntry("fatsecret_consumer", "Consumer Secret (works on any network)") { tick++ }
        SecretEntry("fatsecret_client", "Client Secret (OAuth 2.0)") { tick++ }
        Text("From platform.fatsecret.com. One secret is enough. The Consumer Secret suits a phone best, because FatSecret only accepts the Client Secret from IP addresses you've listed in your account.", color = Muted, fontSize = 13.sp)
    }
    Rule()
    SourceRow("Gemini estimates", "For dishes no database has. Uses the key under AI Coach, and only when you tap it.", FoodSource.GEMINI,
        if (!sourceOn(context, FoodSource.GEMINI)) SourceState.Off else if (hasGemini) SourceState.Ready else SourceState.KeyMissing) { tick++; changed() }
    Text("Keys are encrypted on this phone and left out of backups. What you type in the search goes to the databases that are on. Open Food Facts data is under the Open Database License.", color = Muted, fontSize = 13.sp)
}

@Composable
private fun SourceRow(name: String, detail: String, source: FoodSource, state: SourceState, changed: () -> Unit) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(sourceOn(context, source)) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ToggleRow(name, detail, on) { on = it; prefs(context).edit().putBoolean("food_${source.name.lowercase()}", it).apply(); changed() }
        if (on) Badge(state.label, stateColor(state))
    }
}

/** Saved a moment after typing stops, or when the screen closes. */
@Composable
private fun SecretEntry(name: String, label: String, saved: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(SecretBox.get(context, name)) }
    var failed by remember { mutableStateOf(false) }
    fun save() { if (text.trim() != SecretBox.get(context, name)) { failed = !SecretBox.put(context, name, text); saved() } }
    val saveNow by rememberUpdatedState(::save)
    LaunchedEffect(text) { delay(500); save() }
    DisposableEffect(Unit) { onDispose { saveNow() } }
    Entry(text, { text = it }, label, keyboard = KeyboardType.Password, transformation = PasswordVisualTransformation())
    if (failed) Text("This phone couldn't encrypt the key, so it's only kept until the app closes.", color = Orange, fontSize = 13.sp)
}
