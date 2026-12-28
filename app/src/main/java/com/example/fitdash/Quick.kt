package com.example.fitdash

import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.launch

/* Logging without opening the app: notification buttons, the Quick Settings tile, widgets, NFC tags, launcher shortcuts and other apps such as Tasker. */

object Quick {
    const val WATER = "com.example.fitdash.quick.WATER"; const val END_FAST = "com.example.fitdash.quick.END_FAST"; const val START_FAST = "com.example.fitdash.quick.START_FAST"; const val DOSE = "com.example.fitdash.quick.DOSE"
    /** The notification that was answered, so it goes away. */
    const val NOTE = "note"
    /** Where in the app to go. It only ever opens something, so it doesn't matter which app sent it. */
    const val OPEN = "open"
    /** What other apps send, once you've allowed that. */
    const val FROM_OUTSIDE = "com.example.fitdash.LOG"

    fun opening(c: Context, where: String, code: Int): PendingIntent = PendingIntent.getActivity(c, code, Intent(c, MainActivity::class.java).putExtra(OPEN, where).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun allowed(c: Context) = prefs(c).getBoolean("outside_log", false)
}

/** What a tag or a link asks to have logged. `text` is how it's put to you. */
data class QuickLog(val kind: String, val number: Double, val text: String)

/** "fitdash://water/250", "fitdash://caffeine/95", "fitdash://recipe/12" or "fitdash://food/7". Null for anything else. */
fun readQuick(link: String?): Pair<String, Double>? = Regex("^fitdash://(water|caffeine|recipe|food)/(\\d{1,9}(?:\\.\\d{1,2})?)/?$").find(link.orEmpty())?.let { m -> m.groupValues[1] to m.groupValues[2].toDouble() }?.takeIf { (k, x) -> x > 0 && (k != "water" || x <= 5000) && (k != "caffeine" || x <= 1000) }

/** Looks up what it stands for. Null when the food or recipe is gone. */
suspend fun describeQuick(c: Context, link: String?): QuickLog? {
    val (kind, x) = readQuick(link) ?: return null
    val dao = database(c).food()
    return when (kind) {
        "water" -> QuickLog(kind, x, "${waterText(c, x)} of water"); "caffeine" -> QuickLog(kind, x, "${fmt(x)} mg of caffeine")
        "recipe" -> recipeNow(c, x.toLong())?.let { QuickLog(kind, x, "1 serving of ${it.saved.name}") }
        else -> dao.foodsNow().firstOrNull { it.id == x.toLong() }?.let { f -> QuickLog(kind, x, f.usual.let { (a, u) -> "${f.amountText(a, u)} of ${f.name}" }) }
    }
}
private suspend fun recipeNow(c: Context, id: Long): Recipe? = database(c).food().let { dao -> dao.recipe(id)?.let { Recipe(it, dao.ingredientsOf(id)) }?.takeIf { it.ingredients.isNotEmpty() } }

suspend fun logQuick(c: Context, q: QuickLog) {
    val db = database(c); val today = LocalDate.now(); val now = System.currentTimeMillis(); val meal = mealAt(LocalTime.now().hour)
    when (q.kind) {
        "water" -> addWater(c, q.number); "caffeine" -> db.track().add(Tracked(kind = TrackKind.CAFFEINE, date = "$today", at = now, value = q.number, name = "Caffeine"))
        "recipe" -> recipeNow(c, q.number.toLong())?.let { db.food().logFood(it.food, 1.0, FoodUnit.SERVING, "$today", meal, now) }
        "food" -> db.food().foodsNow().firstOrNull { it.id == q.number.toLong() }?.let { f -> f.usual.let { (a, u) -> db.food().logFood(f, a, u, "$today", meal, now) } }
    }
}

/** Buttons in FitDash's own notifications and widgets. No other app can reach it. */
class QuickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val pending = goAsync()
        HealthSync.scope.launch { try { attempt { when (intent.action) {
            Quick.WATER -> addWater(c, waterCups(c).first()); Quick.END_FAST -> endFast(c); Quick.START_FAST -> startFast(c)
            Quick.DOSE -> database(c).track().let { t -> t.medsNow().firstOrNull { it.id == intent.getLongExtra("med", -1) }?.let { t.dose(it, intent.getStringExtra("date") ?: "${LocalDate.now()}", intent.getIntExtra("minute", -1), intent.getBooleanExtra("taken", false), System.currentTimeMillis()) } }
        } }
            intent.getIntExtra(Quick.NOTE, -1).takeIf { it >= 0 }?.let { c.getSystemService(NotificationManager::class.java)?.cancel(it) }
        } finally { pending.finish() } }
    }
}

/** For Tasker and others: an intent with the same links as a tag. It does nothing until it's switched on in Settings. */
class LogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        if (intent.action != Quick.FROM_OUTSIDE || !Quick.allowed(c)) return
        val link = intent.getStringExtra("log") ?: intent.dataString
        val pending = goAsync()
        HealthSync.scope.launch { try { attempt { describeQuick(c, link)?.let { logQuick(c, it) } } } finally { pending.finish() } }
    }
}

/** Adds your usual glass from Android's Quick Settings. */
class WaterTile : TileService() {
    private fun show() { val c = applicationContext; HealthSync.scope.launch { val sum = attempt { waterToday(c) }.getOrDefault(0.0); qsTile?.apply { state = if (sum >= waterGoal(c)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; label = "Add ${waterText(c, waterCups(c).first())}"; if (Build.VERSION.SDK_INT >= 29) subtitle = waterText(c, sum); updateTile() } } }
    override fun onStartListening() { super.onStartListening(); show() }
    override fun onClick() { super.onClick(); val c = applicationContext; HealthSync.scope.launch { attempt { addWater(c, waterCups(c).first()) }; show() } }
}

// ---- Widgets ----

class WaterWidget : HabitWidget()
class FastWidget : HabitWidget()
abstract class HabitWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) { val pending = goAsync(); val c = context.applicationContext; HealthSync.scope.launch { try { attempt { HabitWidgets.draw(c) } } finally { pending.finish() } } }
}

object HabitWidgets {
    fun refresh(c: Context) { val app = c.applicationContext; HealthSync.scope.launch { attempt { draw(app) } } }
    private fun button(c: Context, action: String, code: Int) = PendingIntent.getBroadcast(c, code, Intent(c, QuickReceiver::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun view(c: Context, title: String, value: String, note: String, share: Int, act: String, press: PendingIntent, open: PendingIntent) = RemoteViews(c.packageName, R.layout.widget_habit).apply {
        setTextViewText(R.id.habit_title, title); setTextViewText(R.id.habit_value, value); setTextViewText(R.id.habit_note, note); setTextViewText(R.id.habit_button, act)
        setProgressBar(R.id.habit_bar, 100, share.coerceIn(0, 100), false); setViewVisibility(R.id.habit_note, if (note.isEmpty()) View.GONE else View.VISIBLE)
        setOnClickPendingIntent(R.id.habit_button, press); setOnClickPendingIntent(R.id.habit_root, open)
    }
    suspend fun draw(c: Context) {
        val manager = AppWidgetManager.getInstance(c) ?: return
        fun ids(type: Class<*>) = runCatching { manager.getAppWidgetIds(ComponentName(c, type)) }.getOrNull() ?: IntArray(0)
        ids(WaterWidget::class.java).takeIf { it.isNotEmpty() }?.let { ids ->
            val sum = waterToday(c); val goal = waterGoal(c)
            manager.updateAppWidget(ids, view(c, "Water", waterText(c, sum), "of ${waterText(c, goal)}", (sum / goal * 100).toInt(), "+ ${waterText(c, waterCups(c).first())}", button(c, Quick.WATER, 700), Quick.opening(c, "place:WATER", 710)))
        }
        ids(FastWidget::class.java).takeIf { it.isNotEmpty() }?.let { ids ->
            val f = database(c).track().fasting()
            val open = Quick.opening(c, "place:FASTING", 711)
            manager.updateAppWidget(ids, if (f == null) view(c, "Fasting", "Not fasting", "Goal ${planName(planned(c))}", 0, "Start", button(c, Quick.START_FAST, 701), open)
                else { val end = f.start + f.goal * 60_000L; val now = System.currentTimeMillis(); view(c, "Fasting", if (now < end) "Until ${clockOf(end)}" else "Goal reached", "Since ${clockOf(f.start)}", ((now - f.start) * 100 / (end - f.start).coerceAtLeast(1)).toInt(), "End", button(c, Quick.END_FAST, 702), open) })
        }
    }
}

// ---- NFC tags and the settings page ----

private fun writeTag(tag: Tag, link: String, c: Context): String? = try {
    val message = NdefMessage(arrayOf(NdefRecord.createUri(Uri.parse(link)), NdefRecord.createApplicationRecord(c.packageName)))
    val ndef = Ndef.get(tag)
    if (ndef != null) ndef.use { it.connect(); if (!it.isWritable) "This tag is locked." else if (it.maxSize < message.toByteArray().size) "This tag is too small." else { it.writeNdefMessage(message); null } }
    else NdefFormatable.get(tag)?.use { it.connect(); it.format(message); null } ?: if (NdefFormatable.get(tag) == null) "This kind of tag can't be written." else null
} catch (e: Exception) { "Writing didn't work. Hold the tag still and try again." }

@Composable
private fun TagPanel(link: String, what: String, close: () -> Unit) {
    val context = LocalContext.current
    val activity = context.activity() as Activity?
    val nfc = remember { NfcAdapter.getDefaultAdapter(context) }
    var said by remember { mutableStateOf<String?>(null) }; var done by remember { mutableStateOf(false) }
    DisposableEffect(link) {
        if (activity != null && nfc?.isEnabled == true) nfc.enableReaderMode(activity, { tag -> val e = writeTag(tag, link, context.applicationContext); activity.runOnUiThread { said = e; done = e == null } }, NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V, null)
        onDispose { if (activity != null) runCatching { nfc?.disableReaderMode(activity) } }
    }
    Panel("Write a Tag", close) {
        Text(if (nfc == null) "This phone has no NFC." else if (!nfc.isEnabled) "Turn on NFC in Android's settings first." else if (done) "Done. Tapping this tag now logs $what." else "Hold a tag to the back of the phone. It will log $what each time you tap it.", color = if (done) Green else Ink, fontSize = 16.sp, lineHeight = 23.sp)
        said?.let { Text(it, color = Orange, fontSize = 14.sp) }
        Caption("What was on the tag before is replaced. The tag only holds this one link, and nothing about you.")
    }
}

@Composable
fun AutomationSettings() {
    val context = LocalContext.current
    val recipes = rememberRecipes().filter { it.ingredients.isNotEmpty() }
    val foods by remember { database(context).food().foods() }.collectAsState(emptyList())
    var writing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var outside by remember { mutableStateOf(Quick.allowed(context)) }
    val cup = waterCups(context).first()
    val choices = listOf("fitdash://water/${fmt(Math.round(cup).toDouble())}" to waterText(context, cup) + " of water") + recipes.sortedByDescending { it.saved.uses }.take(15).map { "fitdash://recipe/${it.saved.id}" to it.saved.name } + recentFoods(foods).take(15).map { "fitdash://food/${it.id}" to it.name }
    var pick by remember { mutableIntStateOf(0) }
    Group {
        CardHead("NFC Tags")
        Text("Stick a tag on your bottle or lunch box, and tapping it with your phone logs it.", color = Muted, fontSize = 14.sp)
        Picker(choices.map { it.second }, pick) { pick = it }
        MainButton("Write a Tag", Modifier.fillMaxWidth()) { writing = choices.getOrNull(pick) }
    }
    Group {
        CardHead("Without Opening FitDash")
        Text("Quick Settings: edit the tiles in Android's quick settings and drag in Add Water.\n\nHome screen: long-press FitDash's icon for shortcuts, or add the Water and Fasting widgets.\n\nReminders: water and medication can be logged right from the notification.", color = Ink, fontSize = 14.sp, lineHeight = 21.sp)
    }
    Group {
        ToggleRow("Let Other Apps Log", "For Tasker, MacroDroid and similar", outside) { outside = it; prefs(context).edit().putBoolean("outside_log", it).apply() }
        if (outside) {
            Text("Send a broadcast intent:", color = Muted, fontSize = 14.sp)
            Fact("Action", Quick.FROM_OUTSIDE); Fact("Package", context.packageName); Fact("Extra", "log: ${choices.first().first}")
            Caption("Other links are fitdash://caffeine/95, fitdash://recipe/… and fitdash://food/…. While this is on, any app on your phone can add entries this way. It can't read or delete anything.")
            choices.getOrNull(pick)?.let { (link, name) -> QuietButton("Copy the Link for $name", Modifier.fillMaxWidth(), icon = Ico.Copy) { context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("FitDash", link)); toast(context, "Copied $link") } }
        }
    }
    writing?.let { (link, what) -> TagPanel(link, what) { writing = null } }
}
