package com.example.fitdash

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/*
 * The rest timer in the notification shade. RestTimer does the counting. This shows it, and keeps the app alive while it runs: a foreground service
 * is what stops Android, and phones that are strict about background apps, from putting FitDash to sleep between two sets.
 */

object RestNotes {
    const val RUNNING_CHANNEL = "workout_timer_channel"
    const val DONE_CHANNEL = "workout_timer_done_channel"
    const val RUNNING = 10
    const val DONE = 11

    /** Making a channel that's there already changes nothing, so this is safe to call any time. */
    fun channels(c: Context) {
        val manager = c.getSystemService(NotificationManager::class.java) ?: return
        // Default importance, because some phones hide anything lower. Without a sound or a buzz it's still quiet.
        manager.createNotificationChannel(NotificationChannel(RUNNING_CHANNEL, "Rest timer", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "The countdown between sets"; setSound(null, null); enableVibration(false); setShowBadge(false)
        })
        // Pops up at the end. The beep and the buzz come from the timer itself, the way they're set there.
        manager.createNotificationChannel(NotificationChannel(DONE_CHANNEL, "Rest is over", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "When the countdown reaches zero"; setSound(null, null); enableVibration(false)
        })
    }

    fun allowed(c: Context) = Bedtime.allowed(c)

    private fun open(c: Context) = PendingIntent.getActivity(c, 20, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun act(c: Context, action: String) = PendingIntent.getBroadcast(c, action.hashCode(), Intent(c, RestReceiver::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun base(c: Context, channel: String) = NotificationCompat.Builder(c, channel).setSmallIcon(R.drawable.ic_notify).setColor(0xFFF2A7C3.toInt()).setContentIntent(open(c)).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

    /** The countdown. Android moves the numbers itself, so it's posted once and not every second. */
    fun countdown(c: Context): Notification = base(c, RUNNING_CHANNEL)
        .setContentTitle(RestTimer.label.ifEmpty { "Rest" })
        .setContentText(if (RestTimer.running) "Resting for ${mmss(RestTimer.total * 1000L)}" else "Paused with ${mmss(RestTimer.left)} left")
        .setOngoing(RestTimer.running).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setShowWhen(RestTimer.running).setUsesChronometer(RestTimer.running).setChronometerCountDown(RestTimer.running)
        .apply { if (RestTimer.running) setWhen(RestTimer.endsAt) }
        // Without this, Android 12 and later may wait ten seconds before showing it
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        // From Android 16 on, the time can also stay in the status bar
        .setRequestPromotedOngoing(RestTimer.running)
        .addAction(0, "+30 s", act(c, RestReceiver.ADD))
        .addAction(0, if (RestTimer.running) "Pause" else "Resume", act(c, if (RestTimer.running) RestReceiver.PAUSE else RestReceiver.RESUME))
        .addAction(0, "Stop", act(c, RestReceiver.STOP))
        .build()

    fun over(c: Context): Notification = base(c, DONE_CHANNEL).setContentTitle("Rest is over").setContentText(RestTimer.label.ifEmpty { "Time for your next set" }.let { if (RestTimer.label.isEmpty()) it else "Next set: $it" })
        .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_ALARM).setAutoCancel(true).setTimeoutAfter(10 * 60_000L)
        .addAction(0, "Rest again", act(c, RestReceiver.RESUME)).build()

    fun post(c: Context, id: Int, n: Notification) {
        channels(c)
        if (allowed(c)) try { c.getSystemService(NotificationManager::class.java)?.notify(id, n) } catch (e: SecurityException) { Log.w("FitDash", "Couldn't post the timer", e) }
    }
    fun cancel(c: Context, id: Int) { c.getSystemService(NotificationManager::class.java)?.cancel(id) }
}

class RestService : Service() {
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        live = this
        RestTimer.init(this)
        RestNotes.channels(this)
        show()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android wants to see the notification after every start, even if the timer was stopped a moment later
        show()
        if (!RestTimer.running) { leave(); return START_NOT_STICKY }
        // The alarm ends the countdown. This is for phones that hold alarms back.
        val end = RestTimer.endsAt
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ RestTimer.ring(this, end) }, (end - System.currentTimeMillis()).coerceAtLeast(0L) + 400)
        return START_STICKY
    }

    private fun show() {
        try {
            ServiceCompat.startForeground(this, RestNotes.RUNNING, RestNotes.countdown(this), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        } catch (e: RuntimeException) {
            // Not allowed right now, such as when Android restarts it in the background. The alarm still goes off, and the time shows as an ordinary notification.
            Log.w("FitDash", "The timer runs without its service", e)
            if (RestTimer.running) RestNotes.post(this, RestNotes.RUNNING, RestNotes.countdown(this))
        }
    }

    private fun leave() {
        main.removeCallbacksAndMessages(null)
        // A pause changes the notification and keeps it. Removing it here would also take away the new one, because Android does that a moment later.
        ServiceCompat.stopForeground(this, if (RestTimer.paused) ServiceCompat.STOP_FOREGROUND_DETACH else ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { main.removeCallbacksAndMessages(null); live = null; super.onDestroy() }

    companion object {
        private var live: RestService? = null

        /** Makes the shade match the timer. Called after every change to it. */
        fun sync(context: Context) {
            val c = context.applicationContext
            RestNotes.channels(c)
            if (RestTimer.running) {
                RestNotes.cancel(c, RestNotes.DONE)
                // Android refuses this from the background, for example when an old alarm wakes the app
                try { ContextCompat.startForegroundService(c, Intent(c, RestService::class.java)) }
                catch (e: RuntimeException) { Log.w("FitDash", "The timer's service couldn't start", e); RestNotes.post(c, RestNotes.RUNNING, RestNotes.countdown(c)) }
                return
            }
            // Never stopService: if the service was only just asked for, that would crash the app. It leaves by itself once it's up.
            live?.leave()
            // A paused timer needs nothing kept alive, so an ordinary notification does
            fun paused() = RestNotes.post(c, RestNotes.RUNNING, RestNotes.countdown(c))
            if (!RestTimer.paused) { RestNotes.cancel(c, RestNotes.RUNNING); return }
            paused()
            // While Android lets go of the service, it now and then puts the running countdown back on top of this. Then this one is right a moment later.
            Handler(Looper.getMainLooper()).postDelayed({ if (RestTimer.paused) paused() }, 600)
        }
    }
}

fun openNotificationSettings(c: Context) = c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

/** Asks for notifications, or opens Android's settings once it no longer lets the app ask. `answered` gets the result, also when nothing had to be asked. */
@Composable
fun rememberNotificationRequest(answered: (Boolean) -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        prefs(context).edit().putBoolean("notify_asked", true).apply()
        if (granted) RestService.sync(context)
        answered(granted && RestNotes.allowed(context))
    }
    return {
        // After a second no, Android doesn't show its question any more
        val canAsk = Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (!prefs(context).getBoolean("notify_asked", false) || context.activity()?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true)
        if (RestNotes.allowed(context)) answered(true) else if (canAsk) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotificationSettings(context)
    }
}

/** Asks the first time a timer starts, when it's clear what it's for. A no is only asked about again from Settings. */
@Composable
fun RestPermission() {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(RequestPermission()) { granted -> prefs(context).edit().putBoolean("notify_asked", true).apply(); if (granted) RestService.sync(context) }
    LaunchedEffect(RestTimer.running) {
        if (RestTimer.running && Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !prefs(context).getBoolean("notify_asked", false))
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
