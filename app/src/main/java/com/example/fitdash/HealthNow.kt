package com.example.fitdash

const val LOADING = "Loading health data"

/** What one read brought back. `body` is null when weight and body fat couldn't be read, and `trouble` says why. The rest is as good as ever then. */
class HealthRead(val day: Day, val body: BodySync?, val trouble: Throwable? = null)

/** What the dashboard knows from Health Connect. `note` stands in for the status while there's nothing to show, and `trouble` is why the last sync failed, or null. */
data class HealthNow(val day: Day = Day(), val note: String? = LOADING, val body: BodySync? = null, val syncedAt: Long = 0L, val trouble: String? = null) {
    val failed get() = trouble != null

    /**
     * After one more read. `read` gives null while nothing is connected. If it fails, whatever the reason, the last numbers stay and `trouble` says so.
     * It never throws, because a sync that doesn't work is no reason for the app to close.
     */
    suspend fun next(now: () -> Long = System::currentTimeMillis, read: suspend () -> HealthRead?): HealthNow {
        val result = attempt(read)
        result.exceptionOrNull()?.let { e -> return copy(day = if (note == null) day else Day(), note = if (note == null) null else "Couldn't read Health Connect", trouble = syncTrouble(e)) }
        val r = result.getOrNull() ?: return HealthNow(note = "Connect Health Connect in Settings")
        return HealthNow(r.day, null, r.body ?: body, if (r.trouble == null) now() else syncedAt, r.trouble?.let { syncTrouble(it) })
    }
}

/** Why a sync failed, in a sentence. The exact error is in Health Connect Diagnostics. */
fun syncTrouble(e: Throwable): String {
    val said = e.message.orEmpty().lowercase()
    return when {
        e is SecurityException -> "Health Connect refused. Check what FitDash may read, in Settings under Health Connect."
        "quota" in said || "rate limit" in said -> "Health Connect is limiting how often apps can read. It catches up by itself in a while."
        e is android.database.SQLException || "migration" in said -> "FitDash couldn't open its own data on this phone. Nothing was deleted."
        else -> "Health Connect couldn't be read just now."
    }
}
