package com.example.fitdash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One line for whatever the updater is doing, or null when there's nothing to say. */
fun updateLine(s: UpdateState): String? = when (s) {
    UpdateState.Idle -> null
    UpdateState.Checking -> "Checking GitHub…"
    is UpdateState.UpToDate -> s.text
    is UpdateState.Available -> "Version ${s.release.version} is ready to download."
    is UpdateState.Downloading -> "Downloading ${s.release.version}, " + (s.percent?.let { "$it%" } ?: "size unknown")
    is UpdateState.Ready -> "Version ${s.release.version} is downloaded and ready to install."
    is UpdateState.Failed -> s.message
}

/** On the dashboard while there's a newer version that hasn't been put off. */
@Composable
fun UpdateBanner() {
    val context = LocalContext.current
    val s = AppUpdater.state
    val r = s.release
    if (!AppUpdater.shown || r == null) return
    Column(Modifier.fillMaxWidth().glassCard().clickable(onClickLabel = "Show what's new") { AppUpdater.open = true }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("FitDash ${r.version} is out", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(updateLine(s).orEmpty(), color = if (s is UpdateState.Failed) Orange else Muted, fontSize = 13.sp)
            }
            Icon24(Ico.Right, null, Muted, 20.dp)
        }
        if (s is UpdateState.Downloading) Bar((s.percent ?: 0) / 100f, Violet)
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuietButton("Later", Modifier.weight(1f)) { AppUpdater.later(context) }
            MainButton("See What's New", Modifier.weight(1.4f)) { AppUpdater.open = true }
        }
    }
}

/** The release notes, and the way from there to an installed update. */
@Composable
fun UpdatePanel() {
    val context = LocalContext.current
    val s = AppUpdater.state
    val r = s.release
    if (!AppUpdater.open || r == null) return
    // Android's setting may have been changed while this was in the background
    val allowed = AppUpdater.mayInstall(context)
    val close = { AppUpdater.open = false }
    CompositionLocalProvider(LocalGlass provides true) {
        Panel("FitDash ${r.version}", close, when (s) {
            is UpdateState.Downloading -> listOf("Cancel" to AppUpdater::cancel, "Hide" to close)
            else -> listOf("Later" to { AppUpdater.later(context) })
        }) {
            Text("You have ${AppUpdater.installed}." + (r.apk?.size?.takeIf { it > 0 }?.let { " The download is ${"%.0f".format(it / 1_000_000.0)} MB." } ?: ""), color = Muted, fontSize = 14.sp)
            when (s) {
                is UpdateState.Downloading -> {
                    Text(s.percent?.let { "Downloading, $it%" } ?: "Downloading…", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Bar((s.percent ?: 0) / 100f, Violet)
                }
                is UpdateState.Ready -> {
                    MainButton(if (allowed) "Install" else "Allow and Install", Modifier.fillMaxWidth()) { AppUpdater.install(context) }
                    Text(if (allowed) "Android asks you to confirm. Your workouts, food and settings stay as they are, and FitDash closes while it's replaced."
                        else "Android wants your permission once before FitDash can install updates. Turn on \"Allow from this source\", then come back.", color = Muted, fontSize = 13.sp)
                }
                else -> {
                    if (s is UpdateState.Failed) Text(s.message, color = Orange, fontSize = 14.sp)
                    MainButton(if (s is UpdateState.Failed) "Try Again" else "Download & Install", Modifier.fillMaxWidth()) { AppUpdater.download(context) }
                }
            }
            Rule()
            Text(r.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(r.notes.ifEmpty { "This release has no notes." }, color = Muted, fontSize = 14.sp)
        }
    }
}

/** The Settings rows. */
@Composable
fun UpdateSettings() {
    val context = LocalContext.current
    var auto by remember { mutableStateOf(AppUpdater.onStartup(context)) }
    val s = AppUpdater.state
    Fact("Installed version", AppUpdater.installed)
    ToggleRow("Check on Startup", "Asks GitHub for a newer version when the app opens, at most once an hour", auto) { auto = it; AppUpdater.setOnStartup(context, it) }
    if (s.release != null) MainButton(if (s is UpdateState.Ready) "Install Update" else "See What's New", Modifier.fillMaxWidth()) { AppUpdater.open = true }
    else QuietButton(if (s is UpdateState.Checking) "Checking…" else "Check for Updates", Modifier.fillMaxWidth(), enabled = s !is UpdateState.Checking, icon = Ico.Refresh) { AppUpdater.check(context, asked = true) }
    updateLine(s)?.let { Text(it, color = if (s is UpdateState.Failed) Orange else Muted, fontSize = 13.sp) }
}
