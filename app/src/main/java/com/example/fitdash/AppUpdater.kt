package com.example.fitdash

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/*
 * Updates from the app's own GitHub releases. Android does the installing and only takes an APK signed with the same key as this one, so the worst a
 * wrong file can do is be refused. The checks here come first so that it's said in plain words.
 */

private const val RELEASES = "https://api.github.com/repos/jared-dot/FitDash/releases/latest"
const val RELEASE_PAGE = "https://github.com/jared-dot/FitDash/releases/latest"

// ---- Versions and releases ----

/** A version such as 0.8.0 or v1.2-beta.1, compared the way semantic versioning does it. */
data class AppVersion(val numbers: List<Int>, val pre: List<String> = emptyList()) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        for (i in 0 until maxOf(numbers.size, other.numbers.size)) numbers.getOrElse(i) { 0 }.compareTo(other.numbers.getOrElse(i) { 0 }).let { if (it != 0) return it }
        // 1.0-beta comes before 1.0
        if (pre.isEmpty() || other.pre.isEmpty()) return other.pre.size.coerceAtMost(1) - pre.size.coerceAtMost(1)
        for (i in 0 until minOf(pre.size, other.pre.size)) {
            val a = pre[i].toIntOrNull()
            val b = other.pre[i].toIntOrNull()
            val c = if (a != null && b != null) a.compareTo(b) else if (a != null) -1 else if (b != null) 1 else pre[i].compareTo(other.pre[i])
            if (c != 0) return c
        }
        return pre.size.compareTo(other.pre.size)
    }
}

private val versionText = Regex("""^\s*[vV]?(\d{1,6}(?:\.\d{1,6}){0,3})(?:-([0-9A-Za-z.-]+))?(?:\+\S*)?\s*$""")
fun appVersion(text: String): AppVersion? = versionText.find(text)?.let { m -> AppVersion(m.groupValues[1].split(".").map { it.toInt() }, m.groupValues[2].split(".").filter { it.isNotEmpty() }) }

/** False too when either can't be read, so a tag like "nightly" never nags. */
fun isNewer(tag: String, installed: String): Boolean {
    val a = appVersion(tag) ?: return false
    val b = appVersion(installed) ?: return false
    return a > b
}

data class ApkFile(val name: String, val url: String, val size: Long, val sha256: String?)
/** `page` is where it can be read on GitHub. */
data class AppRelease(val tag: String, val title: String, val notes: String, val apk: ApkFile?, val page: String = RELEASE_PAGE) { val version get() = tag.trim().removePrefix("v").removePrefix("V") }

/** In GitHub's own form, so what was found can be put aside and read again with `readRelease`. */
fun AppRelease.json(): String = JSONObject().put("tag_name", tag).put("name", title).put("body", notes).put("html_url", page).put("assets", JSONArray().apply {
    apk?.let { put(JSONObject().put("name", it.name).put("browser_download_url", it.url).put("size", it.size).put("digest", it.sha256?.let { s -> "sha256:$s" })) } }).toString()

/** Only from GitHub, over https. */
fun trustedDownload(url: String): Boolean = runCatching { URI(url).let { it.scheme == "https" && it.userInfo == null && (it.host == "github.com" || it.host.endsWith(".githubusercontent.com")) } }.getOrDefault(false)

/** The app among a release's files. Checksums, bundles and unsigned builds don't count, and one named after the app comes first. */
fun pickApk(assets: JSONArray?): ApkFile? = (0 until (assets?.length() ?: 0)).mapNotNull { assets!!.optJSONObject(it) }
    .filter { a -> a.optString("name").let { it.endsWith(".apk", ignoreCase = true) && !it.contains("unsigned", ignoreCase = true) } && a.optString("state", "uploaded") == "uploaded" && trustedDownload(a.optString("browser_download_url")) }
    .sortedByDescending { it.optString("name").startsWith("FitDash", ignoreCase = true) }
    .firstOrNull()?.let { a -> ApkFile(a.optString("name"), a.optString("browser_download_url"), a.optLong("size"), a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()) }

fun readRelease(json: String): AppRelease {
    val o = JSONObject(json)
    val tag = o.optString("tag_name")
    if (tag.isBlank()) throw IOException("GitHub's answer couldn't be read.")
    fun text(key: String) = if (o.isNull(key)) "" else o.optString(key).trim()
    return AppRelease(tag, text("name").ifEmpty { tag }, plainNotes(text("body")), pickApk(o.optJSONArray("assets")), text("html_url").takeIf { it.startsWith("https://github.com/") && trustedDownload(it) } ?: RELEASE_PAGE)
}

/** Release notes are Markdown. This keeps the words and the bullets. */
fun plainNotes(markdown: String): String = markdown.replace("\r", "").lines().joinToString("\n") { line ->
    line.trimEnd().replace(Regex("^#{1,6}\\s+"), "").replace(Regex("^(\\s*)[-*+]\\s+"), "$1• ")
        .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1").replace(Regex("\\*\\*|__|`"), "")
}.replace(Regex("\n{3,}"), "\n\n").trim()

/** Null when the size isn't known. It stays at 99 until everything has arrived and been checked. */
fun percent(done: Long, total: Long): Int? = if (total <= 0) null else (done * 100 / total).toInt().coerceIn(0, 99)

// ---- Checking, downloading, installing ----

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    /** Nothing to install, and why. */
    data class UpToDate(val text: String) : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(val release: AppRelease, val percent: Int?) : UpdateState
    data class Ready(val release: AppRelease, val file: File) : UpdateState
    /** With a release, the download can be tried again. */
    data class Failed(val message: String, val release: AppRelease?) : UpdateState
}

val UpdateState.release: AppRelease? get() = when (this) {
    is UpdateState.Available -> release
    is UpdateState.Downloading -> release
    is UpdateState.Ready -> release
    is UpdateState.Failed -> release
    else -> null
}

private const val HOUR = 3_600_000L

/** Whether opening the app should ask GitHub: when it's allowed, and not more than once an hour. */
fun checksNow(on: Boolean, last: Long, now: Long): Boolean = on && (now - last >= HOUR || now < last)
/** What to note as the last check. Any answer counts, also that GitHub is limiting requests. Without a connection nothing was asked, so ten minutes later is soon enough. */
fun checkedAt(answered: Boolean, now: Long): Long = if (answered) now else now - HOUR + 10 * 60_000
/** "Later" keeps one version quiet for a day. A newer one speaks up right away. */
fun isPutOff(laterTag: String?, laterAt: Long, tag: String, now: Long): Boolean = laterTag == tag && now - laterAt in 0 until 24 * HOUR

object AppUpdater {
    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set
    /** Whether the window with the release notes is open. */
    var open by mutableStateOf(false)
    /** Whether the dashboard mentions it. */
    var shown by mutableStateOf(false)
        private set
    /** A newer version was found without anyone asking, and wants to say so once the dashboard is on screen. */
    var news by mutableStateOf(false)
        private set
    /** The window opened by itself, so it's kept short. */
    var brief by mutableStateOf(false)
        private set
    private val scope = backgroundScope(Dispatchers.Main)
    private var job: Job? = null
    private var started = false
    /** Android only lets an app open the installer while it's on screen. */
    private var inFront = false
    val installed get() = BuildConfig.VERSION_NAME

    fun onStartup(c: Context) = prefs(c).getBoolean("update_check", true)
    fun setOnStartup(c: Context, on: Boolean) = prefs(c).edit().putBoolean("update_check", on).apply()

    /**
     * On every return to the app, because Android can keep it running for days. What was found earlier is there at once, without the internet, and GitHub is
     * asked again after an hour. Coming back from allowing the install carries on where it was, even if Android closed the app for it.
     */
    fun onOpen(c: Context) {
        val app = c.applicationContext
        val p = prefs(c)
        inFront = true
        val first = !started
        started = true
        if (first) tidy(app)
        else if (p.contains("update_waiting") && state is UpdateState.Ready && c.packageManager.canRequestPackageInstalls()) { install(c); return }
        if (first && p.contains("update_waiting") || checksNow(onStartup(c), p.getLong("update_checked_at", 0), System.currentTimeMillis())) check(c, asked = false)
        else if (first && onStartup(c)) scope.launch { recall(app) }
    }

    fun onLeave() { inFront = false }

    /** The file of an update that's been installed by now is only taking up space. */
    private fun tidy(app: Context) = scope.launch(Dispatchers.IO) {
        folder(app).listFiles().orEmpty().filterNot { isNewer(it.name.removePrefix("FitDash-").removeSuffix(".apk"), installed) }.forEach { it.delete() }
    }

    /** Shows what an earlier check found. It's forgotten once that version, or a later one, is installed. */
    private suspend fun recall(app: Context) {
        val r = prefs(app).getString("update_found", null)?.let { runCatching { readRelease(it) }.getOrNull() } ?: return
        if (isNewer(r.tag, installed)) found(app, r, asked = false) else prefs(app).edit().remove("update_found").apply()
    }

    private suspend fun found(app: Context, r: AppRelease, asked: Boolean) {
        val p = prefs(app)
        val apk = r.apk ?: return
        val done = withContext(Dispatchers.IO) { saved(app, r).takeIf { it.exists() && trouble(app, it, apk, digest(it)) == null } }
        // A download may have been started while that file was read
        if (state is UpdateState.Downloading) return
        state = if (done != null) UpdateState.Ready(r, done) else UpdateState.Available(r)
        val quiet = isPutOff(p.getString("update_later", null), p.getLong("update_later_at", 0), r.tag, System.currentTimeMillis())
        shown = asked || !quiet
        val waiting = p.getString("update_waiting", null) == r.tag
        if (!waiting) p.edit().remove("update_waiting").apply()
        if (asked || waiting) { brief = false; open = true } else news = !quiet && !open
    }

    /** Nothing on the screen waits for this. When nobody asked, a check that fails is only noted, and whatever was known before stays. */
    fun check(c: Context, asked: Boolean) {
        val app = c.applicationContext
        if (state is UpdateState.Checking || state is UpdateState.Downloading || !asked && job?.isActive == true) return
        if (asked) { job?.cancel(); state = UpdateState.Checking }
        job = scope.launch {
            val p = prefs(app)
            try {
                if (!asked && state.release == null) recall(app)
                val r = withContext(Dispatchers.IO) { latest() }
                p.edit().putLong("update_checked_at", checkedAt(true, System.currentTimeMillis())).apply()
                if (r == null) { state = UpdateState.UpToDate("No release has been published on GitHub yet."); return@launch }
                if (!isNewer(r.tag, installed)) {
                    p.edit().remove("update_waiting").remove("update_found").apply()
                    withContext(Dispatchers.IO) { folder(app).deleteRecursively() }
                    state = UpdateState.UpToDate("You have the latest version, $installed.")
                    return@launch
                }
                if (r.apk == null) { state = UpdateState.UpToDate("Version ${r.version} is out, but its release has no APK to install."); return@launch }
                p.edit().putString("update_found", r.json()).apply()
                found(app, r, asked)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                val answered = e is IOException && e.message.orEmpty().startsWith("GitHub")
                p.edit().putLong("update_checked_at", checkedAt(answered, System.currentTimeMillis())).apply()
                if (asked) state = UpdateState.Failed(if (answered) e.message!! else "Couldn't reach GitHub. Check your connection.", null)
            }
        }
    }

    /** Called when the dashboard is on screen, with nothing else going on. */
    fun introduce() { if (news && state.release != null) { brief = true; open = true }; news = false }
    fun show() { brief = false; open = true; news = false }

    fun download(c: Context) {
        val app = c.applicationContext
        val r = state.release ?: return
        val apk = r.apk ?: return
        if (state is UpdateState.Downloading || state is UpdateState.Ready) return
        state = UpdateState.Downloading(r, 0)
        brief = false
        job = scope.launch {
            val part = File(folder(app), "download.part")
            try {
                val file = withContext(Dispatchers.IO) {
                    folder(app).apply { deleteRecursively(); mkdirs() }
                    val sum = fetch(apk, part) { p -> scope.launch { if (state is UpdateState.Downloading) state = UpdateState.Downloading(r, p) } }
                    trouble(app, part, apk, sum)?.let { throw IOException(it) }
                    saved(app, r).also { if (!part.renameTo(it)) throw IOException("The update couldn't be saved. Check that the phone has free space.") }
                }
                state = UpdateState.Ready(r, file)
                shown = true
                // Goes straight on to Android's own question if the window is still open
                if (open && inFront) install(c)
            } catch (e: CancellationException) {
                part.delete()
                throw e
            } catch (e: Exception) {
                part.delete()
                state = UpdateState.Failed(if (e is java.net.UnknownHostException || e is java.net.SocketException || e is java.net.SocketTimeoutException) "The download was interrupted. Check your connection and try again."
                    else e.message ?: "The download failed. Try again.", r)
            }
        }
    }

    fun cancel() {
        val r = state.release ?: return
        if (state !is UpdateState.Downloading) return
        job?.cancel()
        state = UpdateState.Available(r)
    }

    fun later(c: Context) {
        open = false
        shown = false
        news = false
        state.release?.let { prefs(c).edit().putString("update_later", it.tag).putLong("update_later_at", System.currentTimeMillis()).remove("update_waiting").apply() }
    }

    fun mayInstall(c: Context) = c.packageManager.canRequestPackageInstalls()

    /** Opens Android's installer, or first the setting that lets FitDash use it. onOpen carries on from there. */
    fun install(c: Context) {
        val ready = state as? UpdateState.Ready ?: return
        if (!ready.file.exists()) { state = UpdateState.Available(ready.release); return }
        val p = prefs(c)
        try {
            if (!mayInstall(c)) {
                p.edit().putString("update_waiting", ready.release.tag).commit()
                c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            p.edit().remove("update_waiting").apply()
            val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", ready.file)
            c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: RuntimeException) { Crashes.note(c, "Android's installer didn't open", e); toast(c, "Android's installer couldn't be opened") }
    }

    private fun folder(c: Context) = File(c.cacheDir, "updates")
    private fun saved(c: Context, r: AppRelease) = File(folder(c), "FitDash-${r.version.replace(Regex("[^0-9A-Za-z.-]"), "_")}.apk")

    /** Null when nothing has been released. */
    private fun latest(): AppRelease? {
        val c = connect(RELEASES)
        try {
            c.setRequestProperty("Accept", "application/vnd.github+json")
            return when (val code = c.responseCode) {
                200 -> readRelease(c.inputStream.bufferedReader().use { it.readText() })
                404 -> null
                403, 429 -> throw IOException("GitHub is limiting requests right now. Try again in an hour.")
                else -> throw IOException("GitHub answered with error $code. Try again later.")
            }
        } finally { c.disconnect() }
    }

    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 30_000; setRequestProperty("User-Agent", "FitDash/$installed") }

    /** Writes the file and returns its SHA-256. */
    private suspend fun fetch(apk: ApkFile, to: File, progress: (Int?) -> Unit): String {
        val c = connect(apk.url)
        try {
            if (c.responseCode != 200) throw IOException("GitHub answered with error ${c.responseCode}. Try again later.")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: apk.size
            val sum = MessageDigest.getInstance("SHA-256")
            var done = 0L
            var last: Int? = -1
            c.inputStream.use { from ->
                to.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        kotlin.coroutines.coroutineContext.ensureActive()
                        val n = from.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        sum.update(buffer, 0, n)
                        done += n
                        percent(done, total).let { if (it != last) { last = it; progress(it) } }
                    }
                }
            }
            return hex(sum.digest())
        } finally { c.disconnect() }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun digest(f: File): String = MessageDigest.getInstance("SHA-256").let { sum -> f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; sum.update(b, 0, n) } }; hex(sum.digest()) }

    /** What would stop this file from being installed, or null. */
    private fun trouble(c: Context, f: File, apk: ApkFile, sum: String): String? {
        if (apk.size > 0 && f.length() != apk.size) return "The download is incomplete. Try again."
        if (apk.sha256 != null && apk.sha256 != sum) return "The download was damaged on the way. Try again."
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val new = c.packageManager.getPackageArchiveInfo(f.path, flags) ?: return "The file in that release isn't a working app."
        val own = c.packageManager.getPackageInfo(c.packageName, flags)
        if (new.packageName != c.packageName) return "The file in that release is a different app."
        if (code(new) < code(own)) return "The file in that release is older than what you have."
        val theirs = signers(new)
        if (theirs.isNotEmpty() && theirs != signers(own)) return "That release is signed with a different key, so Android won't install it over this one."
        return null
    }

    @Suppress("DEPRECATION")
    private fun code(p: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
    /** Empty when Android doesn't say, which leaves it to the installer. */
    @Suppress("DEPRECATION")
    private fun signers(p: PackageInfo): Set<String> = (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures).orEmpty().map { it.toCharsString() }.toSet()
}
