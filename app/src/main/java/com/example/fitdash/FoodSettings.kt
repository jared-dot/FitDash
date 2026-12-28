package com.example.fitdash

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Which food databases to search, their keys, and how each one is doing. */
@Composable
fun FoodSourceSettings(aiReady: Boolean, changed: () -> Unit) {
    val context = LocalContext.current
    val sources = remember { FoodSources.remotes(context) }
    // Limits run out by themselves, so the labels are looked at again every second
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    fun state(s: FoodSource): SourceState = tick.let { sources.first { p -> p.source == s }.state() }

    Text("Foods you've logged are saved on this phone and always searched first. These are searched after that.", color = Muted, fontSize = 13.sp)
    SourceRow("Open Food Facts", "Packaged foods and barcodes. Free, no key needed.", FoodSource.OFF, state(FoodSource.OFF)) { tick++; changed() }
    Rule()
    SourceRow("Product names from UPCitemdb", "Fills in the name and brand when a barcode has no nutrition anywhere. Free, no key needed.", UpcItemDb.namesOn(context)) { UpcItemDb.setNamesOn(context, it); changed() }
    Rule()
    SourceRow("USDA FoodData Central", "Whole, cooked and branded foods, and barcodes. Works right away.", FoodSource.USDA, state(FoodSource.USDA)) { tick++; changed() }
    if (sourceOn(context, FoodSource.USDA)) {
        val usda = remember { FoodSources.usda(context) }
        val scope = rememberCoroutineScope()
        var checking by remember { mutableStateOf(false) }
        var checked by remember { mutableStateOf<SourceState?>(null) }
        QuietButton("Get a Free USDA Key", Modifier.fillMaxWidth(), icon = Ico.Launch) { openLink(context, "https://fdc.nal.usda.gov/api-key-signup") }
        KeyEntry("usda", "USDA API key, optional") { checked = null; tick++ }
        val now = state(FoodSource.USDA)
        val own = usda.hasKey
        val (line, color) = when {
            now == SourceState.Rejected -> "USDA doesn't accept this key. Copy it again from the email, or clear it to go on with the shared one." to Orange
            now == SourceState.RateLimited && !own -> "The shared demo key is used up for now. A free key of your own fixes that." to Gold
            now == SourceState.RateLimited -> "Your key has reached its 1,000 searches an hour. It opens again by itself." to Gold
            checked != null && checked != SourceState.Ready -> "USDA couldn't be reached. Check your connection." to Orange
            checked == SourceState.Ready -> (if (own) "Your key works." else "The shared demo key works.") to Green
            own -> "Using your own key, good for 1,000 searches an hour." to Muted
            else -> "Using USDA's shared demo key, for about 30 searches an hour and 50 a day. Your own is free, by email from fdc.nal.usda.gov/api-key-signup, and allows 1,000 an hour." to Muted
        }
        Text(line, color = color, fontSize = 13.sp)
        QuietButton(if (checking) "Checking…" else "Check USDA", Modifier.fillMaxWidth(), enabled = !checking, icon = Ico.Refresh) {
            checking = true
            scope.launch { checked = usda.check(); checking = false; tick++ }
        }
    }
    Rule()
    SourceRow("FatSecret", "Restaurant and branded foods. Needs your own free developer account.", FoodSource.FATSECRET, state(FoodSource.FATSECRET)) { tick++; changed() }
    if (sourceOn(context, FoodSource.FATSECRET)) {
        Text("1. Register for a free Basic account and create an application.\n2. Copy its Consumer Key and Consumer Secret from the account page.\n3. Paste both here and check them.", color = Ink, fontSize = 14.sp, lineHeight = 21.sp)
        QuietButton("Open FatSecret Platform", Modifier.fillMaxWidth(), icon = Ico.Launch) { openLink(context, "https://platform.fatsecret.com") }
        KeyEntry("fatsecret_id", "Client ID / Consumer Key") { tick++ }
        KeyEntry("fatsecret_consumer", "Consumer Secret (works on any network)") { tick++ }
        KeyEntry("fatsecret_client", "Client Secret (OAuth 2.0)") { tick++ }
        val work = rememberCoroutineScope()
        var asking by remember { mutableStateOf(false) }; var said by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
        QuietButton(if (asking) "Checking…" else "Check FatSecret", Modifier.fillMaxWidth(), enabled = !asking, icon = Ico.Refresh) {
            asking = true
            work.launch {
                delay(600)
                val source = FoodSources.remotes(context).first { it.source == FoodSource.FATSECRET }
                said = if (source.state() == SourceState.KeyMissing) "Paste the key and a secret first." to false
                    else try { source.search("apple"); "FatSecret answers. Your key works." to true } catch (e: SourceProblem) { "${e.state.label}: ${e.message}" to false }
                asking = false; tick++
            }
        }
        said?.let { (text, ok) -> Text(text, color = if (ok) Green else Orange, fontSize = 13.sp) }
        Text("From platform.fatsecret.com. One secret is enough. The Consumer Secret suits a phone best, because FatSecret only accepts the Client Secret from IP addresses you've listed in your account.", color = Muted, fontSize = 13.sp)
    }
    Rule()
    SourceRow("AI estimates", "For dishes no database has. Uses the same AI Provider as the coach, and only when you tap it.", FoodSource.GEMINI,
        if (!sourceOn(context, FoodSource.GEMINI)) SourceState.Off else if (aiReady) SourceState.Ready else SourceState.KeyMissing) { tick++; changed() }
    Text("Keys are encrypted on this phone and left out of backups. What you type in the search, and the numbers of barcodes, go to the databases that are on. Labels are read on this phone. Open Food Facts data is under the Open Database License.", color = Muted, fontSize = 13.sp)
}

/** One without a state of its own, because it only helps out. */
@Composable
private fun SourceRow(name: String, detail: String, start: Boolean, change: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(start) }
    ToggleRow(name, detail, on) { on = it; change(it) }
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
