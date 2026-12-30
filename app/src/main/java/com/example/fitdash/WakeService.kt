package com.example.fitdash

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.launch

/** The sound and the buzz of an alarm, for all of them together. */
/** How an alarm rings. Without a sound of its own it's the phone's. */
data class AlarmTone(val sound: String?, val buzz: Boolean, val rise: Int)

/** Kept in the settings under the alarm's own number. One without any goes by what was set for all of them before each had its own. */
object WakeSound {
    fun of(c: Context, id: Long): AlarmTone = prefs(c).let { p -> AlarmTone(p.getString("wake_sound_$id", null)?.ifEmpty { null } ?: p.getString("wake_sound", null), p.getBoolean("wake_buzz_$id", p.getBoolean("wake_buzz", true)), (p.getString("wake_rise_$id", null) ?: p.getString("wake_rise", null))?.toIntOrNull() ?: 45) }
    fun save(c: Context, id: Long, x: AlarmTone) = prefs(c).edit().putString("wake_sound_$id", x.sound.orEmpty()).putBoolean("wake_buzz_$id", x.buzz).putString("wake_rise_$id", "${x.rise}").apply()
    fun uri(c: Context, sound: String?): Uri? = sound?.let { Uri.parse(it) } ?: RingtoneManager.getActualDefaultRingtoneUri(c, RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
    fun name(c: Context, sound: String?): String = uri(c, sound)?.let { runCatching { RingtoneManager.getRingtone(c, it)?.getTitle(c) }.getOrNull() } ?: "Your phone's alarm sound"
}

/** How loud it is, from 0 to 1. While a task is being worked on it steps back, so there's room to think. */
fun wakeVolume(ms: Long, riseSec: Int, thinking: Boolean): Float { val full = if (riseSec <= 0) 1f else (0.08f + 0.92f * (ms / (riseSec * 1000f))).coerceIn(0.08f, 1f); return if (thinking) minOf(full, 0.15f) else full }

/**
 * Rings. As a foreground service, it goes on when the screen is off or FitDash is swiped away. It looks after the sound once a second: a little louder each time, back up
 * when the phone's alarm volume is turned down, and quieter while you're busy with the task.
 */
class WakeService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null
    private var held: PowerManager.WakeLock? = null
    private var began = 0L
    private val tuned get() = WakeSound.of(this, Wake.alarm?.id ?: 0)
    /** The phone's own alarm volume from before, to go back to. */
    private var before: Int? = null
    private val audio get() = getSystemService(AudioManager::class.java)
    private val buzzer get() = getSystemService(Vibrator::class.java)

    override fun onBind(intent: Intent?) = null

    override fun onCreate() { super.onCreate(); live = this; Wake.channels(this); show() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        show()
        // Started again by Android after it was stopped to free up memory
        if (Wake.now == null || Wake.alarm == null) HealthSync.scope.launch { attempt { Wake.restore(applicationContext) }; if (Wake.now?.phase != WakePhase.RINGING) main.post { stopSelf() } }
        begin()
        return START_STICKY
    }

    private fun show() = try { ServiceCompat.startForeground(this, Wake.NOTE, Wake.ringing(this), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0) } catch (e: RuntimeException) { Log.w("FitDash", "The alarm rings without its service", e) }

    private fun begin() {
        if (began > 0) return
        began = System.currentTimeMillis()
        held = getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fitdash:wake")?.apply { setReferenceCounted(false); acquire(RINGS_FOR_MS + 60_000) }
        before = runCatching { audio.getStreamVolume(AudioManager.STREAM_ALARM) }.getOrNull()
        player = play()
        if (player == null) tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()
        beat.run()
    }

    private fun play(): MediaPlayer? = listOfNotNull(WakeSound.uri(this, tuned.sound), RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)).distinct().firstNotNullOfOrNull { uri ->
        val p = MediaPlayer()
        try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            p.setDataSource(this, uri); p.isLooping = true; p.setVolume(0.08f, 0.08f); p.prepare(); p.start(); p
        } catch (e: Exception) { Log.w("FitDash", "That alarm sound can't be played", e); p.release(); null }
    }

    private val beat: Runnable = object : Runnable { override fun run() {
        val now = System.currentTimeMillis()
        if (now - began > RINGS_FOR_MS) { Wake.over(applicationContext, missed = true); return }
        val thinking = now < busyUntil
        val loud = wakeVolume(now - began, tuned.rise, thinking)
        runCatching { player?.setVolume(loud, loud) }
        tone?.let { if ((now / 1000) % 2 == 0L) runCatching { it.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, if (thinking) 120 else 700) } }
        // At least two thirds of what the phone can do. An alarm that was turned all the way down wakes nobody.
        runCatching { val most = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM); val least = (most * 2 + 2) / 3; if (audio.getStreamVolume(AudioManager.STREAM_ALARM) < least) audio.setStreamVolume(AudioManager.STREAM_ALARM, least, 0) }
        if (!thinking && tuned.buzz) runCatching { buzzer?.vibrate(VibrationEffect.createOneShot(550, VibrationEffect.DEFAULT_AMPLITUDE), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()) }
        main.postDelayed(this, 1000)
    } }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        runCatching { player?.stop() }; player?.release(); player = null
        tone?.release(); tone = null
        runCatching { buzzer?.cancel() }
        before?.let { runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, it, 0) } }
        held?.let { if (it.isHeld) it.release() }
        live = null; busyUntil = 0
        super.onDestroy()
    }

    companion object {
        private var live: WakeService? = null
        val ringing get() = live != null
        @Volatile private var busyUntil = 0L
        /** Every tap on the task keeps it quiet for a little longer. Putting the phone down doesn't. */
        fun busy() { busyUntil = System.currentTimeMillis() + 15_000 }
        fun stop(c: Context) { c.stopService(Intent(c, WakeService::class.java)) }
    }
}
