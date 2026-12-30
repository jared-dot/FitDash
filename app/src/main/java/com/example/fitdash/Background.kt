package com.example.fitdash

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** For work that goes on apart from the screens. Trouble in it is logged and ends only that piece of work. Without this, it would close the whole app. */
fun backgroundScope(on: CoroutineDispatcher): CoroutineScope =
    CoroutineScope(SupervisorJob() + on + CoroutineExceptionHandler { _, e -> Log.e("FitDash", "Work in the background failed", e); Crashes.note("Work in the background failed", e) })

/** For a background job whose trouble has no message of its own. The details go to Android's log. */
fun unexpected(e: Throwable): String { Log.e("FitDash", "Unexpected", e); Crashes.note("Something unexpected", e); return "That didn't work, and FitDash doesn't know why. Try again. Settings, Updates & Setup, Crash Log has the details." }

/**
 * Runs `work` and hands back what went wrong instead of throwing it, whatever it is: a permission that was taken away, Health Connect restarting, a database
 * that doesn't open, or a phone that lacks something its Health Connect should have. Only being cancelled still ends the caller, which is how a screen stops its work.
 */
suspend fun <T> attempt(work: suspend () -> T): Result<T> = try {
    Result.success(work())
} catch (e: Throwable) {
    // Someone else's cancellation, such as a connection that gave up, is a failure like any other
    currentCoroutineContext().ensureActive()
    Result.failure(e)
}
