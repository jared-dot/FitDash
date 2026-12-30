package com.example.fitdash

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * What went wrong when FitDash closed by itself. It's written to this phone and nowhere else, and it's left out of backups. When opening the app is what fails, the next
 * start opens a plain page that can still copy this, save a backup and start without the extras.
 */

/** The app itself. It listens for crashes before anything else has started. */
class FitApp : Application() {
    override fun attachBaseContext(base: Context) { super.attachBaseContext(base); Crashes.listen(this) }
}

/** `closed` is false for trouble the app went on from. */
data class CrashNote(val at: Long, val title: String, val text: String, val closed: Boolean)

/** The part of a trace that says what went wrong: the start, and the start of each cause. */
fun shortTrace(trace: String, lines: Int = 34, cause: Int = 14): String {
    val out = mutableListOf<String>()
    var left = lines
    for (line in trace.lines()) {
        if (line.startsWith("Caused by") || line.trimStart().startsWith("Suppressed")) left = maxOf(left, cause)
        if (left > 0) { out.add(line.take(400)); left-- } else if (out.last() != "\t…") out.add("\t…")
        if (out.size > 160) break
    }
    return out.joinToString("\n").trim()
}

/**
 * Whether to open the plain page instead of the app. `early` are the times opening it failed. Twice within ten minutes is enough, and right after an update once is,
 * because then it's most likely the new version that can't start with what's here.
 */
fun keepsFailing(early: List<Long>, now: Long, settled: Boolean): Boolean = early.count { now - it in 0..10 * 60_000L } >= if (settled) 2 else 1

object Crashes {
    private const val KEEP = 6
    /** Closing this soon after it was opened counts as failing to open. */
    private const val EARLY = 20_000L
    @Volatile private var openedAt = 0L
    @Volatile private var app: Application? = null
    /** Set for this run only: no glass, no syncing and nothing in the background, so that whatever fails is left alone. */
    @Volatile var safe = false

    private fun folder(c: Context) = File(c.filesDir, "crashes").apply { mkdirs() }
    private fun early(c: Context) = File(folder(c), "early")
    private fun settled(c: Context) = File(folder(c), "settled")
    fun version(c: Context): String = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "?"
    @Suppress("DEPRECATION")
    private fun code(c: Context): Long = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() } }.getOrDefault(0)
    private fun phone() = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})"

    fun listen(app: Application) {
        this.app = app
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            // Whatever happens here, Android still gets to end the app its own way
            try {
                val open = SystemClock.elapsedRealtime() - openedAt
                val opening = openedAt > 0 && open < EARLY
                write(app, if (openedAt == 0L) "Closed in the background" else if (opening) "Closed ${open / 1000} s after it was opened" else "Closed while it was open", e, thread.name, closed = true)
                if (opening) early(app).appendText("${System.currentTimeMillis()}\n")
            } catch (_: Throwable) {}
            next?.uncaughtException(thread, e)
        }
    }

    private fun write(c: Context, title: String, e: Throwable, thread: String, closed: Boolean) {
        val at = System.currentTimeMillis()
        File(folder(c), "$at.${if (closed) "crash" else "note"}").writeText("$title\nFitDash ${version(c)}${if (safe) ", safe mode" else ""}\n${phone()}\nThread $thread\n\n${shortTrace(e.stackTraceToString())}")
        for (kind in listOf("crash", "note")) folder(c).listFiles { f -> f.extension == kind }.orEmpty().sortedByDescending { it.name }.drop(KEEP).forEach { it.delete() }
    }

    /** Trouble the app can go on from. It's kept as well, because it can be the first sign. */
    fun note(c: Context, what: String, e: Throwable) {
        Log.w("FitDash", what, e)
        runCatching { write(c.applicationContext, what, e, Thread.currentThread().name, closed = false) }
    }

    /** The same from where there's no context at hand. */
    fun note(what: String, e: Throwable) { app?.let { note(it, what, e) } }

    /** Does something the app can start without. If that fails, it's written down and the rest goes on. */
    inline fun guard(c: Context, what: String, work: () -> Unit) { try { work() } catch (e: Exception) { note(c, "$what didn't start", e) } catch (e: LinkageError) { note(c, "$what didn't start", e) } }

    /** The app's own page is being opened. From here on, closing early counts. */
    fun opening() { openedAt = SystemClock.elapsedRealtime() }
    /** It stayed open, so this version can start with what's on this phone. */
    fun stayed(c: Context) { runCatching { early(c).delete(); settled(c).writeText("${code(c)}") } }
    fun failing(c: Context): Boolean = runCatching {
        val times = early(c).takeIf { it.exists() }?.readLines().orEmpty().mapNotNull { it.toLongOrNull() }
        keepsFailing(times, System.currentTimeMillis(), settled(c).takeIf { it.exists() }?.readText()?.trim() == "${code(c)}")
    }.getOrDefault(false)
    fun tryAgain(c: Context) { runCatching { early(c).delete() } }

    /** Newest first. */
    fun all(c: Context): List<CrashNote> = runCatching {
        folder(c).listFiles { f -> f.extension == "crash" || f.extension == "note" }.orEmpty().mapNotNull { f ->
            f.nameWithoutExtension.toLongOrNull()?.let { at -> f.readText().let { CrashNote(at, it.lineSequence().first(), it.substringAfter('\n'), f.extension == "crash") } } }
    }.getOrDefault(emptyList()).sortedByDescending { it.at }

    fun clear(c: Context) { runCatching { folder(c).listFiles { f -> f.extension == "crash" || f.extension == "note" }?.forEach { it.delete() } } }

    /** What Android itself remembers about the last times the app ended. It goes back to before an update, so it also knows about versions that kept no log. */
    fun android(c: Context): List<String> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        return runCatching {
            c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(c.packageName, 0, 12).mapNotNull { x ->
                val why = when (x.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "Crash"; ApplicationExitInfo.REASON_CRASH_NATIVE -> "Crash in a system library"; ApplicationExitInfo.REASON_ANR -> "Stopped responding"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "Ended to free memory"; ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Couldn't start"; ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Used too much battery or memory"
                    ApplicationExitInfo.REASON_OTHER -> if ("Memory" in x.description.orEmpty()) "Used too much memory" else return@mapNotNull null
                    else -> return@mapNotNull null
                }
                val trace = if (x.reason == ApplicationExitInfo.REASON_ANR) runCatching { x.traceInputStream?.bufferedReader()?.use { r -> r.lineSequence().dropWhile { "\"main\"" !in it }.take(30).joinToString("\n") } }.getOrNull() else null
                "${stamp(x.timestamp)}: $why${x.description?.takeIf { it.isNotBlank() }?.let { ". ${it.take(300)}" } ?: ""}${if (x.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) ", while open" else ""}${trace?.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: ""}"
            }
        }.getOrDefault(emptyList())
    }

    fun stamp(at: Long): String = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d, h:mm:ss a"))

    /** Everything as one text, for copying. */
    fun text(c: Context): String = buildString {
        appendLine("FitDash ${version(c)} on ${phone()}")
        all(c).let { l -> if (l.isEmpty()) appendLine("\nNo crash was written down.") else l.forEach { appendLine("\n== ${stamp(it.at)}: ${it.title}\n${it.text}") } }
        android(c).let { l -> if (l.isNotEmpty()) appendLine("\n== What Android remembers\n" + l.joinToString("\n")) }
    }.trim()
}

// ---- Opening things that a phone may not have ----

/** Asks Android for something. A phone without a page for it says so, and the app stays open. */
fun <I> ActivityResultLauncher<I>.go(c: Context, what: I) {
    try { launch(what) } catch (e: RuntimeException) { Crashes.note(c, "Android couldn't open what was asked for", e); toast(c, "Your phone has no page for that.") }
}
/** Opens another app or one of Android's own pages. False when there's none, and then it has said so. */
fun Context.go(intent: android.content.Intent): Boolean = try {
    // Only an activity can open something on top of itself
    startActivity(if (activity() == null) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) else intent); true
} catch (e: RuntimeException) { Crashes.note(this, "Android couldn't open what was asked for", e); toast(this, "Your phone has no page for that."); false }

// ---- Settings, Crash Log ----

@Composable
fun CrashLogPage() {
    val context = LocalContext.current
    var turn by remember { mutableIntStateOf(0) }
    val all = remember(turn) { Crashes.all(context) }
    val android = remember(turn) { Crashes.android(context) }
    var open by remember { mutableStateOf<Long?>(null) }
    var asking by remember { mutableStateOf(false) }
    if (Crashes.safe) Group { Text("Safe mode is on until FitDash is closed. Glass, syncing and background work are off.", color = Orange, fontSize = 14.sp, lineHeight = 20.sp) }
    if (all.isEmpty() && android.isEmpty()) Empty(Ico.Check, "No crashes", "If FitDash ever closes by itself, what went wrong shows up here.")
    if (all.isNotEmpty()) Rows(*all.map { n -> @Composable {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (open == n.at) "Close" else "Show what went wrong") { open = if (open == n.at) null else n.at }.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(n.title, color = if (n.closed) Ink else Muted, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(Crashes.stamp(n.at), color = Muted, fontSize = 13.sp)
            if (open == n.at) SelectionContainer { Text(n.text, Modifier.fillMaxWidth().clip(SmallShape).background(Well).padding(10.dp), color = Ink, fontSize = 11.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace) }
        } } }.toTypedArray())
    if (android.isNotEmpty()) { GroupTitle("What Android Remembers"); Group { android.forEach { Text(it, color = Muted, fontSize = 13.sp, lineHeight = 18.sp) } } }
    val damaged = remember { damagedCopy(context).takeIf { it.exists() } }
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { to ->
        if (to != null && damaged != null) scope.launch { val ok = withContext(Dispatchers.IO) { attempt { context.contentResolver.openOutputStream(to, "wt")!!.use { out -> damaged.inputStream().use { it.copyTo(out) } } } }.isSuccess; toast(context, if (ok) "Saved" else "The file couldn't be saved") }
    }
    if (damaged != null) QuietButton("Save the Damaged Data File", Modifier.fillMaxWidth()) { save.go(context, damaged.name) }
    MainButton("Copy Crash Log", Modifier.fillMaxWidth()) { copyText(context, "FitDash crash log", Crashes.text(context)); toast(context, "Copied") }
    if (all.isNotEmpty()) QuietButton("Clear", Modifier.fillMaxWidth(), Red) { asking = true }
    Caption("This stays on your phone and isn't in backups. It has the app's version, your phone's model and Android version, and the lines of code that failed. Nothing is sent anywhere.")
    if (asking) ConfirmPanel("Clear the crash log?", "What went wrong so far can't be looked up afterwards.", "Clear", { asking = false }) { Crashes.clear(context); asking = false; turn++ }
}
