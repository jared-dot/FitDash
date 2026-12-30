package com.example.fitdash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/** One attempt to read steps. Null numbers mean that step wasn't reached. `error` also lists other data that couldn't be read. */
data class SyncAttempt(val at: Long, val why: String, val allowed: Boolean = false, val toNow: Int? = null, val wholeDay: Int? = null, val records: Int? = null,
    val sources: String = "", val shown: Int? = null, val error: String = "") {
    /** Steps were read, even if something else wasn't. */
    val worked get() = shown != null
}

private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')
fun packAttempt(a: SyncAttempt): String = listOf(a.at, clean(a.why), a.allowed, a.toNow ?: "", a.wholeDay ?: "", a.records ?: "", clean(a.sources), a.shown ?: "", clean(a.error)).joinToString("\t")
fun unpackAttempt(line: String): SyncAttempt? = runCatching {
    val p = line.split("\t")
    SyncAttempt(p[0].toLong(), p[1], p[2].toBoolean(), p[3].toIntOrNull(), p[4].toIntOrNull(), p[5].toIntOrNull(), p[6], p[7].toIntOrNull(), p[8])
}.getOrNull()

/** The last few reads of Health Connect, for working out why a number looks wrong. Stays on this phone and out of backups. */
object SyncLog {
    private const val KEEP = 12
    private fun store(c: Context) = c.getSharedPreferences("health_cache", Context.MODE_PRIVATE)
    /** Newest first. */
    fun read(c: Context): List<SyncAttempt> = store(c).getString("log", null).orEmpty().lines().mapNotNull { unpackAttempt(it) }
    /** A timer read that found nothing new replaces the one before it, so the log isn't full of repeats. */
    fun add(c: Context, a: SyncAttempt) = store(c).edit().putString("log", (listOf(a) + read(c).let { old ->
        if (a.why == "Timer" && old.firstOrNull()?.let { it.why == a.why && it.shown == a.shown && it.error == a.error } == true) old.drop(1) else old }).take(KEEP).joinToString("\n") { packAttempt(it) })
        .apply { if (a.worked) putLong("worked_at", a.at) }.apply()
    fun workedAt(c: Context): Long? = store(c).getLong("worked_at", 0).takeIf { it > 0 }
    /** The place in Health Connect's list of changes up to which everything was read. */
    fun place(c: Context): String? = store(c).getString("place", null)
    fun keepPlace(c: Context, token: String) = store(c).edit().putString("place", token).apply()
    /** Health Connect was asked and answered. With a `place`, there was nothing new, and the next question starts from there. */
    fun asked(c: Context, place: String?) = store(c).edit().putLong("asked_at", System.currentTimeMillis()).apply { if (place != null) putString("place", place) }.apply()
    /** The last time FitDash looked, whether or not something was there. */
    fun lookedAt(c: Context): Long? = maxOf(store(c).getLong("asked_at", 0), store(c).getLong("worked_at", 0)).takeIf { it > 0 }
}

private val moment = DateTimeFormatter.ofPattern("MMM d, h:mm:ss a")
private fun time(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(moment)
private fun n(value: Int?) = value?.let { "%,d".format(it) } ?: "not read"

fun attemptText(a: SyncAttempt): String = "${time(a.at)}, ${a.why}: " + (if (a.worked) "showed ${n(a.shown)}" else "failed") +
    ". Aggregate to now ${n(a.toNow)}, whole day ${n(a.wholeDay)}, ${n(a.records)} records" + (if (a.sources.isEmpty()) "" else " (${a.sources})") +
    (if (a.allowed) "" else ". Steps not allowed") + if (a.error.isEmpty()) "." else ". ${a.error}"

/** What the last sync asked Health Connect and what came back, with a button to try again and one to copy it all. */
@Composable
fun DiagnosticsPanel(close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var log by remember { mutableStateOf(SyncLog.read(context)) }
    var busy by remember { mutableStateOf(false) }
    val last = log.firstOrNull()
    Panel("Health Connect Diagnostics", close, listOf("Copy" to {
        val text = "FitDash ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}, ${ZoneId.systemDefault()}\n" + log.joinToString("\n") { attemptText(it) }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("FitDash sync log", text))
        toast(context, "Copied")
    }, "Close" to close)) {
        if (last == null) Text("Nothing has been read yet.", color = Muted, fontSize = 14.sp)
        else {
            Fact("Last attempt", time(last.at))
            Fact("Last success", SyncLog.workedAt(context)?.let { time(it) } ?: "Never")
            Fact("Steps permission", if (last.allowed) "Allowed" else "Not allowed", if (last.allowed) Ink else Orange)
            Fact("Aggregate, midnight to now", n(last.toNow))
            Fact("Aggregate, whole day", n(last.wholeDay))
            Fact("Step records today", n(last.records))
            if (last.sources.isNotEmpty()) Text("By app: ${last.sources}", color = Muted, fontSize = 13.sp)
            Fact("Shown in FitDash", n(last.shown), Teal)
            Text(if (last.error.isEmpty()) "No errors." else last.error, color = if (last.error.isEmpty()) Green else Orange, fontSize = 13.sp)
        }
        QuietButton(if (busy) "Reading…" else "Read again now", Modifier.fillMaxWidth(), enabled = !busy, icon = Ico.Refresh) {
            busy = true
            scope.launch {
                try { Health.sync(context.applicationContext, "Diagnostics", fresh = true) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* It's in the log */ }
                log = SyncLog.read(context)
                busy = false
            }
        }
        if (log.size > 1) {
            Text("Earlier", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            log.drop(1).forEach { Text(attemptText(it), color = Muted, fontSize = 12.sp) }
        }
    }
}
