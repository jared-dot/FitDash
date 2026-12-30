package com.example.fitdash

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/*
 * Looking for new health data while FitDash is closed. Health Connect tells no app when something arrives, so asking now and then is all there is. A look only asks for
 * the list of changes, which is one short question. Everything is only read again when there is something on it.
 */

/** Every quarter of an hour is the most Android allows. A phone that's asleep or low on battery takes longer. */
class HealthWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        attempt { if (BackgroundSync.on(c) && Health.inBackground(c) && Health.anythingNew(c)) { Health.sync(c, "Background"); Health.syncBody(c) } }
        return Result.success()
    }
}

object BackgroundSync {
    private const val ON = "hc_background"
    fun on(c: Context) = prefs(c).getBoolean("live", false) && prefs(c).getBoolean(ON, false)
    fun set(c: Context, on: Boolean) { prefs(c).edit().putBoolean(ON, on).apply(); schedule(c) }
    fun schedule(c: Context) {
        val work = WorkManager.getInstance(c.applicationContext)
        if (on(c)) work.enqueueUniquePeriodicWork("health", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<HealthWorker>(15, TimeUnit.MINUTES).setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())
        else work.cancelUniqueWork("health")
    }
}

/** The switch for it. Android asks for a permission of its own the first time. */
@Composable
fun BackgroundSyncRow(resumes: Int) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(BackgroundSync.on(context)) }
    var allowed by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(resumes) { allowed = attempt { Health.inBackground(context) }.getOrDefault(false) }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { allowed = Health.BACKGROUND in it; if (allowed == true) { on = true; BackgroundSync.set(context, true) } }
    val offered = remember(resumes) { Health.backgroundOffered(context) }
    if (!offered && allowed == false) { Text("This phone's Health Connect can't share while FitDash is closed. New data comes in as soon as you open it.", color = Muted, fontSize = 13.sp, lineHeight = 18.sp); return }
    ToggleRow("Sync in the Background", if (on && allowed == false) "Health Connect doesn't allow it any more. Switch it off and on again." else "Looks for new data about every 15 minutes while FitDash is closed, and less often while the phone sleeps.", on) {
        if (it && allowed != true) ask.go(context, setOf(Health.BACKGROUND)) else { on = it; BackgroundSync.set(context, it) }
    }
}
