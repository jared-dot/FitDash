package com.example.fitdash

import android.os.RemoteException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A sync that fails is something to show, and never a reason for the app to close. */
class SyncFailureTest {
    private val day = Day(steps = 6200)
    private val body = BodySync(weightAllowed = true, fatAllowed = true, weight = null, fat = null)
    /** Everything a phone has thrown at a sync so far, and a few it could. The last three aren't exceptions but errors, which an ordinary catch lets through. */
    private val troubles = listOf(SecurityException("android.permission.health.READ_STEPS"), RemoteException("dead"), IllegalStateException("A migration from 10 to 9 was required but not found."),
        NullPointerException(), IllegalArgumentException("endTime must be after startTime"), java.io.IOException("binder"), CancellationException("the service went away"),
        NoSuchMethodError("getZoneOffset"), NoClassDefFoundError("android/health/connect/HealthConnectManager"), OutOfMemoryError("a month of steps"))

    @Test fun `every kind of failure becomes a state with the last numbers in it`() = runBlocking {
        val good = HealthNow().next({ 5_000L }) { HealthRead(day, body) }
        assertEquals(HealthNow(day, null, body, 5_000L, null), good); assertFalse(good.failed)
        for (e in troubles) {
            val after = good.next({ 9_000L }) { throw e }
            assertTrue("$e", after.failed); assertNotNull(after.trouble); assertTrue(after.trouble!!.length > 20)
            assertEquals("$e: the numbers from before stay, and so does their time", listOf(day, null, body, 5_000L), listOf(after.day, after.note, after.body, after.syncedAt))
        }
    }

    @Test fun `failing on the very first read says so and shows nothing made up`() = runBlocking {
        for (e in troubles) {
            val after = HealthNow().next { throw e }
            assertTrue(after.failed); assertEquals("Couldn't read Health Connect", after.note); assertEquals(Day(), after.day); assertEquals(0L, after.syncedAt)
        }
    }

    @Test fun `the next good read clears it`() = runBlocking {
        val failed = HealthNow().next { throw SecurityException() }
        val back = failed.next({ 7L }) { HealthRead(day, body) }
        assertFalse(back.failed); assertNull(back.note); assertEquals(day, back.day); assertEquals(7L, back.syncedAt)
        assertEquals("nothing connected isn't a failure", HealthNow(note = "Connect Health Connect in Settings"), failed.next { null })
    }

    @Test fun `trouble with weight alone keeps the rest`() = runBlocking {
        val before = HealthNow(Day(steps = 1), null, body, 5L)
        val after = before.next({ 9L }) { HealthRead(day, null, SecurityException("weight")) }
        assertEquals(day, after.day); assertEquals("the last weight stays", body, after.body); assertTrue(after.failed); assertEquals(5L, after.syncedAt)
    }

    @Test fun `closing the screen still stops a sync`() = runBlocking {
        var went = false
        val job = launch { HealthNow().next { awaitCancellation() }; went = true }
        yield(); job.cancelAndJoin()
        assertFalse("nothing goes on after that", went); assertTrue(job.isCancelled)
    }

    @Test fun `each reason has its own words`() {
        assertTrue("refused" in syncTrouble(SecurityException())); assertTrue("limiting" in syncTrouble(IllegalStateException("API call quota exceeded")))
        assertTrue("own data" in syncTrouble(IllegalStateException("A migration from 10 to 9 was required but not found."))); assertTrue("own data" in syncTrouble(android.database.SQLException("disk I/O error")))
        assertTrue("couldn't be read" in syncTrouble(NoSuchMethodError()))
    }
}
