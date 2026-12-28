package com.example.fitdash

import android.content.Context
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
import kotlinx.coroutines.launch

/** An encrypted key, saved a moment after typing stops or when the screen closes. `version` goes up when the same key was changed elsewhere. */
@Composable
fun KeyEntry(name: String, label: String, version: Int = 0, saved: () -> Unit) {
    val context = LocalContext.current
    // What's stored as far as this field knows. Only a key that was changed somewhere else replaces what's being typed.
    var known by remember(name) { mutableStateOf(apiKey(context, name)) }
    var text by remember(name) { mutableStateOf(known) }
    LaunchedEffect(name, version) { apiKey(context, name).let { if (it != known) { known = it; text = it } } }
    var failed by remember(name) { mutableStateOf(false) }
    fun save() { if (text.trim() != known) { known = text.trim(); failed = !SecretBox.put(context, name, text); saved() } }
    val saveNow by rememberUpdatedState { save() }
    LaunchedEffect(name, text) { delay(500); save() }
    DisposableEffect(name) { onDispose { saveNow() } }
    Entry(text, { text = it }, label, keyboard = KeyboardType.Password, transformation = PasswordVisualTransformation())
    if (failed) Text("This phone couldn't encrypt the key, so it's only kept until the app closes.", color = Orange, fontSize = 13.sp)
}

/** Which AI does the work, with its address, model and key, and a button that asks it something small. */
@Composable
fun AiProviderSettings(version: Int, changed: () -> Unit) {
    val context = LocalContext.current
    var active by remember { mutableStateOf(AiSetup.active(context)) }
    val choices = listOf<AiProviderPreset?>(null) + AiProviderPreset.entries
    Picker(choices.map { it?.label ?: "Copy & Paste (no key)" }, choices.indexOf(active)) { active = choices[it]; AiSetup.choose(context, active); changed() }
    val p = active
    if (p == null) Text("Use any AI app you like: copy the coach's or a meal's prompt, and paste a meal's answer back. FitDash itself sends nothing to an AI.", color = Muted, fontSize = 13.sp)
    else key(p) { ProviderFields(p, version, changed = changed) }
    if (p != null) {
        var fallback by remember { mutableStateOf(AiSetup.fallback(context)) }
        ToggleRow("Auto-Fallback", "If it fails or is over its limit, the next provider that's set up is asked", fallback) { fallback = it; AiSetup.setFallback(context, it); changed() }
        if (fallback) {
            val others = remember(version, p) { aiChain(AiProviderPreset.entries.map { AiSetup.config(context, it) }, p, true).map { it.preset }.distinct() - p }
            Text(if (others.isEmpty()) "No other provider is set up yet. Choose one above to add its key, then switch back." else "After ${p.short}: ${others.joinToString(", ") { it.short }}.", color = if (others.isEmpty()) Gold else Muted, fontSize = 13.sp)
        }
        Text("Copying a prompt and pasting the answer always works as well.", color = Muted, fontSize = 13.sp)
    }
}

/** `simple` leaves out the address and the model, which the preset already fills in. */
@Composable
fun ProviderFields(p: AiProviderPreset, version: Int, simple: Boolean = false, changed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val start = remember { AiSetup.config(context, p) }
    var url by remember { mutableStateOf(start.url) }
    var model by remember { mutableStateOf(start.model) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<String, String?>?>(null) }
    val wrong = if (url.isBlank()) null else try { chatUrl(url); null } catch (e: AiProblem) { e.message }
    fun save() { AiSetup.save(context, p, url, model); result = null; changed() }
    if (!simple) Entry(url, { url = it; save() }, "Base URL", keyboard = KeyboardType.Uri, placeholder = p.url.ifEmpty { "http://100.x.y.z:11434/v1/" })
    if (wrong != null) Text(wrong, color = Orange, fontSize = 13.sp)
    if (!simple) Entry(model, { model = it; save() }, "Model ID", placeholder = p.model)
    if (!simple && (url != p.url || model != p.model) && p.url.isNotEmpty()) QuietButton("Use the Usual Address and Model", Modifier.fillMaxWidth()) { url = p.url; model = p.model; save() }
    if (p.keyPage.isNotEmpty()) {
        Text("1. Open the page below and sign in.\n2. Create an API key and copy it.\n3. Paste it here. It's saved by itself.\n4. Test the connection.", color = Ink, fontSize = 14.sp, lineHeight = 21.sp)
        QuietButton("Get an API Key", Modifier.fillMaxWidth(), icon = Ico.Launch) { openLink(context, "https://${p.keyPage}") }
    } else if (!simple) Text("1. Install Ollama on your computer and download a model that can see images.\n2. Let other devices reach it, for example over Tailscale.\n3. Type its address and the model's name above.\n4. Test the connection.", color = Ink, fontSize = 14.sp, lineHeight = 21.sp)
    KeyEntry(p.secret, if (p.needsKey) "${p.short} API key" else "API key, optional", version) { result = null; changed() }
    Text((if (p.keyPage.isEmpty()) "" else "Get a free key at ${p.keyPage}. ") + p.hint, color = Muted, fontSize = 13.sp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        QuietButton(if (busy) "Testing…" else "Test Connection", Modifier.weight(1f), enabled = !busy && wrong == null && url.isNotBlank()) {
            busy = true; result = null
            scope.launch {
                // What's in the boxes right now, even if the key hasn't been saved yet
                delay(600)
                val c = AiSetup.config(context, p)
                result = if (p.needsKey && c.key.isBlank()) "Key Missing" to "Paste your key first."
                    else try { AiClient.ask(c, "Reply with the word OK and nothing else."); "OK" to null } catch (e: AiProblem) { e.kind.label to e.message }
                busy = false
            }
        }
        result?.let { (label, _) -> Badge(label, if (label == "OK") Green else Orange) }
    }
    result?.second?.let { Text(it, color = Orange, fontSize = 13.sp) }
    var removing by remember { mutableStateOf(false) }
    if (!simple && remember(version, result) { SecretBox.get(context, p.secret) }.isNotEmpty()) QuietButton("Remove This Key", Modifier.fillMaxWidth(), Red) { removing = true }
    if (removing) ConfirmPanel("Remove the ${p.short} key?", "FitDash forgets it on this phone. To make it useless everywhere, delete it on ${p.keyPage.ifEmpty { "your server" }} as well.", "Remove", { removing = false }) { SecretBox.put(context, p.secret, ""); result = null; changed() }
}

/** Whether FitDash keeps a small copy of meal photos for a week. */
fun savePhotoChoice(c: Context, on: Boolean) {
    prefs(c).edit().putBoolean("keep_photos", on).apply()
    val app = c.applicationContext
    if (!on) HealthSync.scope.launch { DraftPhotos.tidy(app) }
}
