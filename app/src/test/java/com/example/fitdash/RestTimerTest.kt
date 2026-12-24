package com.example.fitdash

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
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
    @After fun end() { RestTimer.reset() }

    /** Runs the service that was asked for, the way Android does. */
    private fun service() = Robolectric.buildService(RestService::class.java, shadowOf(app).nextStartedService ?: error("no service was started")).create().startCommand(0, 1)

    @Test fun `a started timer counts down in the shade`() {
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

    @Test fun `with the app open there's no pop-up over it`() { RestTimer.visible = true; RestTimer.start(60, "Row"); RestTimer.ring(app, RestTimer.endsAt); assertNull(shown(RestNotes.DONE)); assertFalse(RestTimer.running) }

    @Test @Config(sdk = [34]) fun `without permission it still runs and says so in Settings`() {
        shadowOf(app).denyPermissions("android.permission.POST_NOTIFICATIONS")
        RestTimer.start(60, "Row"); service(); assertTrue(RestTimer.running); assertFalse(RestNotes.allowed(app))
    }
}
