package com.example.fitdash

import android.app.Activity
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Opens instead of the app when the app couldn't open the last times. It's drawn with Android's plainest parts on purpose: no theme, no fonts, no glass and no database,
 * because any of those could be what fails.
 */
class RecoveryActivity : Activity() {
    private lateinit var said: TextView
    private val scope = backgroundScope(Dispatchers.Main)
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun line(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); setPadding(0, 0, 0, dp(12)); setLineSpacing(0f, 1.15f)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(text: String, main: Boolean = false, tap: () -> Unit) = Button(this).apply {
        this.text = text; isAllCaps = false; textSize = 16f; setTextColor(if (main) Color.BLACK else Color.WHITE); stateListAnimator = null
        background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(if (main) Color.rgb(242, 167, 195) else Color.rgb(46, 46, 58)) }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)).apply { bottomMargin = dp(10) }
        setOnClickListener { try { tap() } catch (e: RuntimeException) { Crashes.note(this@RecoveryActivity, text, e); said.text = "That didn't work: ${e.message ?: e.javaClass.simpleName}" } }
    }

    private fun open() { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); finish() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(null)
        val data = intent.getBooleanExtra(DATA, false)
        val soft = Color.rgb(170, 170, 185)
        said = line("", 14f, Color.rgb(242, 167, 195))
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.TOP
            addView(line(if (data) "FitDash can't read your data" else "FitDash couldn't open", 26f, Color.WHITE, bold = true))
            addView(line(if (data) "Nothing is lost. What you logged is still on this phone, so don't uninstall FitDash or clear its data. A newer version may be able to open it." else
                "It closed by itself while it was opening. Your workouts, food and settings are still on this phone.", 16f, soft))
            addView(button("Try Again", main = true) { Crashes.tryAgain(this@RecoveryActivity); open() })
            if (!data) {
                addView(button("Open in Safe Mode") { Crashes.tryAgain(this@RecoveryActivity); Crashes.safe = true; open() })
                addView(line("Safe mode leaves out glass, syncing and everything in the background. Your data is all there.", 13f, soft))
            }
            addView(button("Copy Crash Log") { copyText(this@RecoveryActivity, "FitDash crash log", Crashes.text(this@RecoveryActivity)); said.text = "Copied. Paste it into a message to whoever gave you FitDash." })
            addView(if (data) button("Save a Copy of My Data") { ask(RAW, "application/octet-stream", DB_FILE) } else button("Save a Backup") { ask(BACKUP, "application/json", "FitDash_Backup.json") })
            addView(button("Get the Latest Version") { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASE_PAGE))) })
            addView(said)
            addView(line(runCatching { Crashes.text(this@RecoveryActivity) }.getOrDefault("").take(6000), 11f, soft).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) })
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.rgb(16, 16, 22)); clipToPadding = false; addView(page) }
        // Clear of the bars at the top and the bottom, and of a camera cutout
        scroll.setOnApplyWindowInsetsListener { v: View, i ->
            @Suppress("DEPRECATION") v.setPadding(dp(22) + i.systemWindowInsetLeft, dp(26) + i.systemWindowInsetTop, dp(22) + i.systemWindowInsetRight, dp(26) + i.systemWindowInsetBottom); i }
        // Where Android keeps the page clear of the bars by itself, it doesn't say anything about them
        scroll.setPadding(dp(22), dp(26), dp(22), dp(26))
        setContentView(scroll)
    }

    /** The last changes can still be in a file next to it. */
    private fun saveRaw() { runCatching { SQLiteDatabase.openDatabase(getDatabasePath(DB_FILE).path, null, SQLiteDatabase.OPEN_READWRITE, leaveIt).use { db -> db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } } } }

    @Suppress("DEPRECATION")
    private fun ask(code: Int, type: String, name: String) = startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_TITLE, name), code)

    @Deprecated("Android's own way, which needs nothing else to work")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val to = data?.data?.takeIf { result == RESULT_OK } ?: return
        said.text = "Saving…"
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    if (code == BACKUP) { val all = writeBackup(applicationContext); contentResolver.openOutputStream(to, "wt")!!.use { it.write(all.toByteArray()) }; "Backup saved. A new install of FitDash can restore it under Backup & Sync." }
                    else { saveRaw(); contentResolver.openOutputStream(to, "wt")!!.use { out -> getDatabasePath(DB_FILE).inputStream().use { it.copyTo(out) } }; "Saved. Keep this file. It has everything you logged." }
                } catch (e: Exception) { Crashes.note(applicationContext, "The backup couldn't be saved", e); null }
            }
            said.text = text ?: "The backup couldn't be made. You can save the raw data instead."
            // The next best thing: the file as it is, for repairing later
            if (text == null && code == BACKUP) runCatching { ask(RAW, "application/octet-stream", DB_FILE) }
        }
    }

    companion object { private const val BACKUP = 1; private const val RAW = 2; const val DATA = "data"
    }
}
