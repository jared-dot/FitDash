package com.example.fitdash

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.room.InvalidationTracker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The only thing FitDash may touch in your Drive: a hidden folder of its own. It can't see any of your files. */
private const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
private const val FILES = "https://www.googleapis.com/drive/v3/files"
private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
/** The newest backups that stay in Drive, so a bad one doesn't cost you the last good one. */
private const val KEEP = 3

private class DriveError(val code: Int, message: String) : IOException(message)
/** Google wants to ask you again, and that takes a screen. */
class NeedsYou(val ask: IntentSenderRequest?) : IOException("Google needs you to sign in again.")

/** What the card in Settings shows. */
data class DriveNow(val email: String? = null, val syncedAt: Long = 0, val busy: String? = null, val problem: String? = null, val there: DataInfo? = null, val step: DriveStep = DriveStep.NOTHING, val auto: Boolean = true)

private class DriveFile(val id: String, val info: DataInfo?)

object DriveSync {
    /** The tables that make up what you've entered. What only comes from other apps doesn't start a backup by itself. */
    private val watched = arrayOf("SetEntry", "FoodLogEntry", "FoodItem", "SavedRecipe", "Routine", "RoutineDay", "RoutineExercise", "Program", "ProgramDay", "Tracked", "DailyMetric", "Med", "Exercise", "MuscleMap", "WakeAlarm", "BodyProfile", "ShoppingItem")
    private val one = Mutex()

    var now by mutableStateOf(DriveNow())
        private set
    private fun store(c: Context) = c.applicationContext.getSharedPreferences("drive", Context.MODE_PRIVATE)
    fun load(c: Context) { store(c).let { p -> now = now.copy(email = p.getString("email", null), syncedAt = p.getLong("synced", 0), auto = p.getBoolean("auto", true), problem = now.problem ?: p.getString("problem", null)) } }

    fun clientId(c: Context): String? = clientIdFrom(store(c).getString("client", null), BuildConfig.GOOGLE_WEB_CLIENT_ID)
    fun typedClient(c: Context): String = store(c).getString("client", null).orEmpty()
    fun setClient(c: Context, id: String) = store(c).edit().putString("client", id.trim()).apply()
    fun connected(c: Context) = store(c).getString("email", null) != null
    fun setAuto(c: Context, on: Boolean) { store(c).edit().putBoolean("auto", on).apply(); now = now.copy(auto = on); if (on) changed(c) }
    /** For the main list of the settings. */
    fun short(c: Context): String? = store(c).let { p -> if (p.getString("email", null) == null) null else if (p.getString("problem", null) != null) "Needs a look" else p.getLong("synced", 0).takeIf { it > 0 }?.let { syncedAgo(it, System.currentTimeMillis()) } }

    // ---- Changes on this phone ----

    private var ears: SharedPreferences.OnSharedPreferenceChangeListener? = null
    /** Listens for what you enter, from the first start of the app on, so the time of the last change is right even before you connect. */
    fun watch(c: Context) {
        if (ears != null) return
        val app = c.applicationContext
        ears = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key != null && key !in notInBackup) changed(app) }.also { prefs(app).registerOnSharedPreferenceChangeListener(it) }
        database(app).invalidationTracker.addObserver(object : InvalidationTracker.Observer(watched) { override fun onInvalidated(tables: Set<String>) = changed(app) })
        load(app)
    }

    /** Notes the time, and has a backup made once it's been quiet for a few minutes. */
    fun changed(c: Context) {
        val p = store(c)
        p.edit().putLong("changed", System.currentTimeMillis()).apply()
        if (p.getString("email", null) == null || !p.getBoolean("auto", true)) return
        WorkManager.getInstance(c.applicationContext).enqueueUniqueWork("drive_backup", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<DriveWorker>().setInitialDelay(3, TimeUnit.MINUTES).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }

    private suspend fun here(c: Context): DataInfo {
        val db = database(c).openHelper.readableDatabase
        fun one(sql: String) = db.query(sql).use { if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null }
        fun count(table: String) = one("SELECT COUNT(*) FROM `$table`")?.toIntOrNull() ?: 0
        return withContext(Dispatchers.IO) { DataInfo(store(c).getLong("changed", 0), db.version, "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}", count("SetEntry"), count("FoodLogEntry"), count("BodyEntry"), listOfNotNull(one("SELECT MAX(date) FROM SetEntry"), one("SELECT MAX(date) FROM FoodLogEntry")).maxOrNull()) }
    }

    // ---- Signing in ----

    private suspend fun <T> Task<T>.done(): T = suspendCancellableCoroutine { cont -> addOnSuccessListener { if (cont.isActive) cont.resume(it) }.addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }.addOnCanceledListener { cont.cancel() } }

    private fun request(email: String?) = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).apply { if (email != null) setAccount(Account(email, "com.google")) }.build()

    /** Asks Google who you are, in Android's own sheet. Null when you closed it. Needs the activity itself, not a wrapper around it. */
    suspend fun signIn(activity: Activity): String? {
        val id = clientId(activity) ?: throw SourceTrouble(NOT_SET_UP)
        try {
            val answer = CredentialManager.create(activity).getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(GetSignInWithGoogleOption.Builder(id).build()).build()).credential
            if (answer is CustomCredential && answer.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) return GoogleIdTokenCredential.createFrom(answer.data).id
            throw SourceTrouble("Google answered with something FitDash can't use. Try again.")
        } catch (e: GetCredentialCancellationException) { return null }
        catch (e: NoCredentialException) { throw SourceTrouble("There's no Google account on this phone to sign in with. Add one in Android's settings, and check that the client ID in the setup guide is right.") }
        catch (e: GetCredentialException) { Log.w("FitDash", "Google sign-in", e); throw SourceTrouble("Google didn't accept the sign-in. Check in the setup guide that the package name and SHA-1 are registered and that your account is a test user.") }
    }

    /** The right to use FitDash's own folder. Throws NeedsYou with Google's question the first time. */
    private suspend fun token(c: Context, email: String?): String {
        val r = try { Identity.getAuthorizationClient(c).authorize(request(email)).done() } catch (e: ApiException) { throw SourceTrouble(googleTrouble(e.statusCode)) } catch (e: IllegalStateException) { throw SourceTrouble("Google Play services aren't available on this phone.") }
        if (r.hasResolution()) throw NeedsYou(r.pendingIntent?.let { IntentSenderRequest.Builder(it.intentSender).build() })
        return r.accessToken ?: throw SourceTrouble("Google gave no access to the backup folder. Try signing in again.")
    }
    /** Reads what you answered to that question. False when you said no. */
    fun allowed(c: Context, data: android.content.Intent?): Boolean = try { Identity.getAuthorizationClient(c).getAuthorizationResultFromIntent(data).let { r: AuthorizationResult -> r.accessToken != null } } catch (e: ApiException) { Log.w("FitDash", "Google Drive permission", e); false }

    fun connect(c: Context, email: String) { store(c).edit().putString("email", email).remove("problem").apply(); now = now.copy(email = email, problem = null) }

    suspend fun signOut(c: Context) {
        WorkManager.getInstance(c.applicationContext).cancelUniqueWork("drive_backup")
        runCatching { CredentialManager.create(c).clearCredentialState(ClearCredentialStateRequest()) }
        store(c).edit().remove("email").remove("synced").remove("seen").remove("mark").remove("problem").apply()
        now = DriveNow(auto = now.auto)
    }

    // ---- Drive ----

    private suspend fun call(c: Context, method: String, url: String, body: ByteArray? = null, type: String? = null, again: Boolean = true): ByteArray {
        val key = token(c, store(c).getString("email", null))
        val (code, bytes) = withContext(Dispatchers.IO) {
            val h = URL(url).openConnection() as HttpURLConnection
            try {
                h.requestMethod = method; h.connectTimeout = 15_000; h.readTimeout = 60_000
                h.setRequestProperty("Authorization", "Bearer $key")
                if (body != null) { h.doOutput = true; h.setRequestProperty("Content-Type", type); h.setFixedLengthStreamingMode(body.size); h.outputStream.use { it.write(body) } }
                h.responseCode to ((if (h.responseCode < 400) h.inputStream else h.errorStream)?.use { it.readBytes() } ?: ByteArray(0))
            } finally { h.disconnect() }
        }
        if (code == 401 && again) { runCatching { Identity.getAuthorizationClient(c).clearToken(ClearTokenRequest.builder().setToken(key).build()).done() }; return call(c, method, url, body, type, false) }
        if (code !in 200..299) { Log.w("FitDash", "Google Drive answered $code"); throw DriveError(code, driveTrouble(code, bytes.decodeToString())) }
        return bytes
    }

    /** What's there, the newest first. What each one holds is written next to it, so nothing has to be downloaded to compare. */
    private suspend fun files(c: Context): List<DriveFile> {
        val o = JSONObject(call(c, "GET", "$FILES?spaces=appDataFolder&orderBy=createdTime%20desc&pageSize=20&fields=files(id%2Cname%2Cdescription)").decodeToString())
        return o.optJSONArray("files").let { l -> (0 until (l?.length() ?: 0)).mapNotNull { l!!.optJSONObject(it) } }.filter { it.optString("name") == SNAPSHOT_FILE }
            .map { f -> DriveFile(f.getString("id"), runCatching { DataInfo.read(JSONObject(f.optString("description"))) }.getOrNull()) }
    }

    private suspend fun put(c: Context, info: DataInfo, backup: String, old: List<DriveFile>) {
        val edge = "fitdash-${UUID.randomUUID()}"
        val about = JSONObject().put("name", SNAPSHOT_FILE).put("parents", org.json.JSONArray(listOf("appDataFolder"))).put("mimeType", "application/gzip").put("description", info.json().toString())
        val file = packSnapshot(info, backup, BuildConfig.VERSION_NAME)
        val body = "--$edge\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$about\r\n--$edge\r\nContent-Type: application/gzip\r\n\r\n".toByteArray() + file + "\r\n--$edge--\r\n".toByteArray()
        call(c, "POST", "$UPLOAD?uploadType=multipart&fields=id", body, "multipart/related; boundary=$edge")
        // Only once the new one is safely there
        old.drop(KEEP - 1).forEach { f -> runCatching { call(c, "DELETE", "$FILES/${f.id}") } }
    }

    // ---- The work ----

    private suspend fun <T> busy(c: Context, words: String, work: suspend () -> T): T = one.withLock {
        now = now.copy(busy = words, problem = null)
        try { work().also { store(c).edit().remove("problem").apply() } }
        catch (e: NeedsYou) { fail(c, if (e.ask != null) "Google wants to ask you for access again." else e.message!!); throw e }
        catch (e: SourceTrouble) { fail(c, e.message!!); throw e }
        catch (e: IOException) { (if (e is DriveError) e.message!! else "Google Drive couldn't be reached. Check your connection.").let { fail(c, it); throw SourceTrouble(it) } }
        finally { now = now.copy(busy = null) }
    }
    private fun fail(c: Context, why: String) { store(c).edit().putString("problem", why).apply(); now = now.copy(problem = why) }

    private fun synced(c: Context, seen: Long, mark: String) { val at = System.currentTimeMillis(); store(c).edit().putLong("synced", at).putLong("seen", seen).putString("mark", mark).apply(); now = now.copy(syncedAt = at, step = DriveStep.NOTHING, there = null) }

    /** Looks at both sides and backs up when that's safe. Otherwise it leaves the question for you and changes nothing. */
    suspend fun sync(c: Context): DriveStep = busy(c, "Syncing…") {
        val p = store(c)
        val old = files(c); val there = old.firstNotNullOfOrNull { it.info }
        val backup = writeBackup(c); val mark = dataMark(backup)
        // Data from before FitDash kept the time was changed at some point, so it counts as changed now
        if (p.getLong("changed", 0) == 0L) p.edit().putLong("changed", System.currentTimeMillis()).apply()
        val info = here(c)
        val step = driveStep(info, there, p.getLong("seen", -1).takeIf { it >= 0 }, mark != p.getString("mark", null))
        when (step) {
            DriveStep.UPLOAD -> { put(c, info, backup, old); synced(c, info.updatedAt, mark) }
            DriveStep.NOTHING -> { p.edit().putLong("synced", System.currentTimeMillis()).apply(); now = now.copy(syncedAt = System.currentTimeMillis(), step = step, there = null) }
            else -> now = now.copy(step = step, there = there)
        }
        step
    }

    /** You've said this phone's data counts. The older backups stay in Drive for a while. */
    suspend fun uploadAnyway(c: Context) = busy(c, "Backing up…") {
        val old = files(c)
        if (old.firstNotNullOfOrNull { it.info }?.let { it.schema > here(c).schema } == true) throw SourceTrouble("A later version of FitDash made the backup in Google Drive. Update FitDash first, so it isn't lost.")
        val backup = writeBackup(c); val info = here(c)
        put(c, info, backup, old); synced(c, info.updatedAt, dataMark(backup))
    }

    /** Puts the backup from Drive onto this phone. What was here before is offered back right after. */
    suspend fun restore(c: Context): String = busy(c, "Restoring…") {
        val f = files(c).firstOrNull() ?: throw SourceTrouble("There's no backup in Google Drive yet.")
        val snap = openSnapshot(call(c, "GET", "$FILES/${f.id}?alt=media"))
        if (snap.info.schema > here(c).schema) throw SourceTrouble("A later version of FitDash made this backup. Update FitDash first.")
        val before = writeBackup(c); val was = here(c)
        val said = try { restoreBackup(c, snap.backup) } catch (e: Exception) { Log.e("FitDash", "Couldn't restore from Drive", e); throw SourceTrouble("The backup couldn't be put in place, so nothing was changed.") }
        // Restoring counts as a change on its own, but the time that matters is the backup's
        store(c).edit().putLong("changed", snap.info.updatedAt).apply()
        synced(c, snap.info.updatedAt, dataMark(writeBackup(c)))
        if (!was.empty) Undo.offer("Restored from Google Drive") { restoreBackup(c, before) }
        said
    }

    suspend fun deleteAll(c: Context) = busy(c, "Deleting…") { files(c).forEach { call(c, "DELETE", "$FILES/${it.id}") }; store(c).edit().remove("seen").remove("mark").remove("synced").putBoolean("auto", false).apply(); now = now.copy(syncedAt = 0, auto = false, step = DriveStep.NOTHING, there = null) }

    /** What this phone has, for the choice. */
    suspend fun mine(c: Context) = here(c)
    /** You want both to stay as they are, so nothing goes up by itself any more. */
    fun keepApart(c: Context) { setAuto(c, false); now = now.copy(step = DriveStep.NOTHING, there = null) }

    private fun driveTrouble(code: Int, text: String): String = when {
        code == 403 && ("accessNotConfigured" in text || "SERVICE_DISABLED" in text) -> "The Google Drive API is off in your Google Cloud project. Turn it on, see step 2 of the setup guide."
        code == 403 && "storageQuotaExceeded" in text -> "Your Google storage is full, so the backup couldn't be saved."
        code == 401 || code == 403 -> "Google refused access to the backup folder. Sign out and in again."
        code == 404 -> "The backup isn't in Google Drive any more."
        code == 429 || code >= 500 -> "Google Drive is busy. FitDash tries again later."
        else -> "Google Drive answered with error $code."
    }
    private fun googleTrouble(code: Int): String = when (code) {
        10 -> "Google doesn't know this copy of FitDash. In the setup guide, check the Android client's package name and SHA-1."
        7, 15 -> "Google couldn't be reached. Check your connection."
        17 -> "This phone has no Google Play services, so it can't use Google Drive."
        16, 12501 -> "The sign-in was closed."
        else -> "Google answered with error $code."
    }
}

const val NOT_SET_UP = "Not configured in this build. Use Local Import/Export, or see the Setup Guide."

class DriveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!DriveSync.connected(applicationContext)) return Result.success()
        return try { DriveSync.sync(applicationContext); Result.success() } catch (e: NeedsYou) { Result.success() } catch (e: SourceTrouble) { if (runAttemptCount < 3) Result.retry() else Result.success() }
    }
}
