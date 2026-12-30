package com.example.fitdash

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The countdown in the notification shade and the service behind it, on the oldest and the newest rules for background work that these tests can run. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 34], application = Application::class)
class RestTimerTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private fun shown(id: Int): Notification? = shadowOf(manager).getNotification(id)
    private val Notification.title get() = extras.getString(Notification.EXTRA_TITLE)
    private val Notification.text get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    @Before fun begin() { shadowOf(app).grantPermissions("android.permission.POST_NOTIFICATIONS"); RestTimer.init(app); RestTimer.visible = false; RestTimer.reset() }
    @After fun end() { RestTimer.reset(); prefs(app).edit().remove(RestNotes.BIG).commit() }

    /** Runs the service that was asked for, the way Android does. */
    private fun service() = Robolectric.buildService(RestService::class.java, shadowOf(app).nextStartedService ?: error("no service was started")).create().startCommand(0, 1)

    /** The big numbers themselves, closed and open. */
    private fun numbers(n: Notification) = listOf(n.contentView, n.bigContentView).map { v -> assertNotNull(v); v.apply(app, FrameLayout(app)) }

    @Test fun `the time is large, closed and open, and stands still when paused`() {
        RestTimer.start(176, "Hack Squat")
        val on = RestNotes.countdown(app)
        for (v in numbers(on)) {
            val time = v.findViewById<Chronometer>(R.id.rest_ticking)
            assertEquals(View.VISIBLE, time.visibility); assertTrue(time.isCountDown); assertEquals("it ends when the timer does", (RestTimer.endsAt - System.currentTimeMillis()).toDouble(), (time.base - SystemClock.elapsedRealtime()).toDouble(), 1500.0)
            assertTrue("far larger than ordinary text", time.textSize >= 34 * app.resources.displayMetrics.density - 1)
            assertEquals("Hack Squat", v.findViewById<TextView>(R.id.rest_name).text.toString()); assertEquals("Resting for 2:56", v.findViewById<TextView>(R.id.rest_about).text.toString())
        }
        assertEquals(listOf("+30 s", "Pause", "Stop"), on.actions.map { it.title.toString() }); assertEquals("Hack Squat", on.title)
        RestTimer.pause()
        for (v in numbers(RestNotes.countdown(app))) {
            assertEquals(View.GONE, v.findViewById<View>(R.id.rest_ticking).visibility); assertTrue(v.findViewById<TextView>(R.id.rest_still).let { it.visibility == View.VISIBLE && it.text.startsWith("02:5") })
            assertEquals("Paused", v.findViewById<TextView>(R.id.rest_about).text.toString())
        }
        assertEquals("Resume", RestNotes.countdown(app).actions[1].title.toString())
    }

    @Test fun `a started timer counts down in the shade, in Android's own layout if you want that`() {
        prefs(app).edit().putBoolean(RestNotes.BIG, false).commit()
        RestTimer.start(90, "Bench Press")
        val note = shadowOf(service().get()).lastForegroundNotification
        assertEquals("Bench Press", note.title); assertEquals("Resting for 1:30", note.text)
        assertEquals("the end is what Android counts down to", RestTimer.endsAt, note.`when`)
        assertTrue(note.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)); assertTrue(note.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertTrue("can't be swiped away", note.flags and Notification.FLAG_ONGOING_EVENT != 0); assertTrue("changes don't buzz", note.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(Notification.CATEGORY_PROGRESS, note.category); assertEquals(listOf("+30 s", "Pause", "Stop"), note.actions.map { it.title.toString() })
        assertNotNull("a tap opens the app", note.contentIntent)
    }

    @Test fun `the channels are quiet while counting and high at the end`() {
        RestNotes.channels(app)
        manager.getNotificationChannel(RestNotes.RUNNING_CHANNEL).let { assertEquals(NotificationManager.IMPORTANCE_DEFAULT, it.importance); assertNull(it.sound); assertFalse(it.shouldVibrate()) }
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(RestNotes.DONE_CHANNEL).importance)
    }

    @Test fun `its buttons work, also after the app was closed`() {
        RestTimer.start(60, "Squat"); val s = service()
        val end = RestTimer.endsAt
        fun press(action: String) = RestReceiver().onReceive(app, Intent(action))
        press(RestReceiver.ADD); assertEquals("give or take the clock moving on meanwhile", 30_000.0, (RestTimer.endsAt - end).toDouble(), 500.0)
        press(RestReceiver.PAUSE); assertTrue(RestTimer.paused)
        shown(RestNotes.RUNNING)!!.let { assertTrue(it.text, it.text.startsWith("Paused with 1:")); assertEquals("nothing is running, so it can be swiped away", 0, it.flags and Notification.FLAG_ONGOING_EVENT); assertEquals("Resume", it.actions[1].title.toString()) }
        assertTrue("and no service is kept", shadowOf(s.get()).isStoppedBySelf); assertFalse("which mustn't take the notification along", shadowOf(s.get()).notificationShouldRemoved)
        press(RestReceiver.RESUME); assertTrue(RestTimer.running)
        press(RestReceiver.STOP); assertFalse(RestTimer.running || RestTimer.paused); assertNull(shown(RestNotes.RUNNING))
    }

    @Test fun `stopping right after starting leaves nothing behind`() {
        RestTimer.start(60, "Squat"); RestTimer.reset()
        val s = service()
        assertTrue("the late service shows itself once and leaves", shadowOf(s.get()).isStoppedBySelf); assertTrue(shadowOf(s.get()).isForegroundStopped)
    }

    @Test fun `the end is announced once`() {
        RestTimer.start(60, "Row"); val end = RestTimer.endsAt
        RestTimer.ring(app, end)
        assertEquals("Rest is over", shown(RestNotes.DONE)!!.title); assertEquals("Next set: Row", shown(RestNotes.DONE)!!.text); assertFalse(RestTimer.running); assertNull(shown(RestNotes.RUNNING))
        manager.cancel(RestNotes.DONE); RestTimer.ring(app, end)
        assertNull("the service noticing it as well says nothing", shown(RestNotes.DONE))
    }

    @Test fun `an alarm from before a change is ignored`() {
        RestTimer.start(60, "Row"); val old = RestTimer.endsAt
        RestTimer.add(30); RestTimer.ring(app, old); assertTrue("still counting", RestTimer.running); assertNull(shown(RestNotes.DONE))
        RestTimer.pause(); RestTimer.ring(app, old + 30_000); assertTrue(RestTimer.paused); assertNull(shown(RestNotes.DONE))
    }

    @Test fun `with the app open there's no pop-up over it`() { RestTimer.visible = true; RestTimer.start(60, "Row"); RestTimer.ring(app, RestTimer.endsAt); assertNull(shown(RestNotes.DONE)); assertFalse(RestTimer.running); assertTrue("but the pill says so", RestTimer.overAt > 0 && RestTimer.showing); RestTimer.seen(); assertFalse(RestTimer.showing) }

    @Test @Config(sdk = [34]) fun `without permission it still runs and says so in Settings`() {
        shadowOf(app).denyPermissions("android.permission.POST_NOTIFICATIONS")
        RestTimer.start(60, "Row"); service(); assertTrue(RestTimer.running); assertFalse(RestNotes.allowed(app))
    }

    @Test @Config(sdk = [34]) fun `the end buzzes three times, and three more in a pocket`() {
        assertEquals(listOf(0L, 250L, 130L, 250L, 130L, 250L), buzz(false).toList()); assertEquals("on at every second place", 6, buzz(true).filterIndexed { i, _ -> i % 2 == 1 }.count { it == 250L }); assertEquals(12, buzz(true).size)
        val bell = chime(); val loud = bell.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("loud, without clipping", loud in 30_000..Short.MAX_VALUE.toInt()); assertTrue("under two seconds", bell.size < CHIME_RATE * 2); assertTrue("it rings out instead of stopping", bell.takeLast(400).all { kotlin.math.abs(it.toInt()) < loud / 12 })
        fun power(from: Double) = (0 until 4_000).sumOf { kotlin.math.abs(bell[(from * CHIME_RATE).toInt() + it].toDouble()) }
        assertTrue("the second pair of notes strikes again", power(0.90) > 2 * power(0.62))
    }

    @Test @Config(sdk = [34]) fun `the screen only stays on in the middle of a workout`() {
        val now = 1_000_000_000L
        fun set(done: Boolean, ago: Long, date: String = "2026-12-28") = SetEntry(date = date, exercise = "Row", category = "Back", weight = 100.0, reps = 8, done = done, at = if (done) now - ago else null)
        fun on(resting: Boolean, vararg sets: SetEntry) = training(sets.toList(), "2026-12-28", now, resting)
        assertTrue(on(true)); assertTrue(on(false, set(true, 60_000), set(false, 0))); assertFalse("everything is done", on(false, set(true, 60_000))); assertFalse("not started yet", on(false, set(false, 0)))
        assertFalse("long over", on(false, set(true, 3_600_000), set(false, 0))); assertFalse("another day", on(false, set(true, 60_000, "2026-12-27"), set(false, 0, "2026-12-27")))
    }

    @Test @Config(sdk = [34]) fun `putting the pill away leaves the rest alone, and the next one brings it back`() {
        RestTimer.start(60, "Row"); val end = RestTimer.endsAt
        RestTimer.hide(); assertFalse(RestTimer.showing); assertTrue(RestTimer.tucked && RestTimer.running); assertEquals(end, RestTimer.endsAt)
        RestTimer.pause(); assertTrue("also when it's paused from the shade", RestTimer.tucked); RestTimer.resume(); RestTimer.reveal(); assertTrue(RestTimer.showing); assertFalse(RestTimer.tucked)
        RestTimer.hide(); RestTimer.visible = true; RestTimer.ring(app, RestTimer.endsAt); assertTrue("its end still shows", RestTimer.showing); assertFalse(RestTimer.tucked)
        RestTimer.start(60, "Row"); assertTrue(RestTimer.showing)
    }
}
