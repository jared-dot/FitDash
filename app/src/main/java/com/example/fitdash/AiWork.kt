package com.example.fitdash

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Asking an AI can take a minute or two. The question starts the moment you tap, and this makes sure it goes on after you leave the app: Android is told
 * that there's work to finish, which keeps the app running and online, and starts it again if it was closed. The answer waits where it belongs, and a
 * notification says so when you're not looking.
 */

/** Whether FitDash is what's on the screen. */
object Front { @Volatile var visible = false }

class AiWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /** Waits for the work that's going on already, or takes it up where it was left. */
    override suspend fun doWork(): Result {
        val app = applicationContext
        val (meals, coach) = withContext(Dispatchers.Main) { DraftQueue.run(app) to CoachJob.resume(app) }
        meals.join()
        coach?.join()
        return if (CoachJob.waiting(app) && runAttemptCount < 3) Result.retry() else Result.success()
    }

    /** Only Android 11 and older ask for this. They show it while the work is going on. */
    override suspend fun getForegroundInfo() = ForegroundInfo(AiNotes.WORKING, AiNotes.working(applicationContext))

    companion object {
        fun start(c: Context) {
            // Without it the work still runs for as long as the app is open
            try {
                WorkManager.getInstance(c.applicationContext).enqueueUniqueWork("ai", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<AiWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build())
            } catch (e: IllegalStateException) { Log.w("FitDash", "No background work", e) }
        }
    }
}

/** "Lunch is ready to check", with the day when it isn't today, and what to say below it. */
fun readyNote(d: MealDraft, today: LocalDate): Pair<String, String> = (if (d.food != null) "${d.food} has a new estimate" else "${d.meal} is ready to check") to
    listOfNotNull(dayOf(d, today), d.reading()?.let { mealTotal(it.items).short() }, "Tap to check it").joinToString(". ")
/** `count` is how many stopped for the same reason. */
fun failedNote(d: MealDraft, count: Int, today: LocalDate): Pair<String, String> =
    (if (count > 1) "$count meals couldn't be estimated" else "${d.food ?: d.meal} couldn't be estimated") to listOfNotNull(dayOf(d, today).takeIf { count == 1 }, d.error).joinToString(". ")
private fun dayOf(d: MealDraft, today: LocalDate) = LocalDate.parse(d.date).let { if (it == today) null else if (it == today.minusDays(1)) "From yesterday" else "From ${it.dayOfWeek.name.lowercase().replaceFirstChar { c -> c.uppercase() }}, $it" }

object AiNotes {
    private const val CHANNEL = "ai"
    const val WORKING = 30
    private const val COACH = 31
    /** Every meal has a notification of its own. */
    private const val MEALS = 10_000
    const val DRAFT = "draft"
    const val COACH_CARD = "coach"

    private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)
    private fun base(c: Context, open: Intent?): NotificationCompat.Builder {
        manager(c)?.createNotificationChannel(NotificationChannel(CHANNEL, "AI results", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "When a meal estimate or the coach is done while you're away" })
        val tap = (open ?: Intent(c, MainActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_notify).setColor(0xFFF2A7C3.toInt()).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(c, tap.action.hashCode(), tap, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
    }
    private fun post(c: Context, id: Int, n: Notification) { if (RestNotes.allowed(c)) try { manager(c)?.notify(id, n) } catch (e: SecurityException) { Log.w("FitDash", "Couldn't post", e) } }

    fun working(c: Context): Notification = base(c, null).setContentTitle("Asking the AI").setOngoing(true).setSilent(true).build()

    fun ready(c: Context, d: MealDraft) = tell(c, d, readyNote(d, LocalDate.now()))
    fun failed(c: Context, d: MealDraft, count: Int) = tell(c, d, failedNote(d, count, LocalDate.now()))
    private fun tell(c: Context, d: MealDraft, note: Pair<String, String>) {
        if (Front.visible) { if (DraftQueue.open != d.id) toast(c, note.first); return }
        post(c, MEALS + d.id.toInt(), base(c, Intent(c, MainActivity::class.java).setAction("com.example.fitdash.DRAFT${d.id}").putExtra(DRAFT, d.id))
            .setContentTitle(note.first).setContentText(note.second).setStyle(NotificationCompat.BigTextStyle().bigText(note.second)).build())
    }
    fun seen(c: Context, draft: Long) { manager(c)?.cancel(MEALS + draft.toInt()) }

    fun coach(c: Context, mode: Mode) {
        if (Front.visible) return
        post(c, COACH, base(c, Intent(c, MainActivity::class.java).setAction("com.example.fitdash.COACH").putExtra(COACH_CARD, mode.name))
            .setContentTitle(when (mode) { Mode.Today -> "Your coach looked at today"; Mode.Week -> "Your coach looked at the week"; Mode.Workout -> "Your workout analysis is ready"; Mode.Food -> "Your food analysis is ready" }).setContentText("Tap to read it").build())
    }
    fun coachSeen(c: Context) { manager(c)?.cancel(COACH) }
}
