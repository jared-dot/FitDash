package com.example.fitdash

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.TextAppearanceSpan
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** `ALL`, or the position of one metric in `widgetStats`. */
const val ALL = -1

class AllWidget : GlassWidget()
class StrengthWidget : GlassWidget()
class StepsWidget : GlassWidget()
class SleepWidget : GlassWidget()
class NutritionWidget : GlassWidget()

abstract class GlassWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = redraw(context)
    override fun onDisabled(context: Context) = Widgets.schedule(context)

    private fun redraw(context: Context) {
        val pending = goAsync()
        val app = context.applicationContext
        Widgets.schedule(app)
        Widgets.scope.launch { try { Widgets.draw(app) } finally { pending.finish() } }
    }
}

/** Redraws every half hour, and reads Health Connect first when that's allowed in the background. */
class WidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        // Meal photos only last for the day, even if the app isn't opened on the next one
        runCatching { DraftPhotos.tidy(c) }
        try {
            if (prefs(c).getBoolean("live", false) && Health.inBackground(c)) {
                val dao = database(c).sets()
                Health.sync(c, "Background")
                val fresh = bodyUpdates(Health.readBody(c).first, dao.bodySnapshot())
                if (fresh.isNotEmpty()) dao.saveBody(fresh)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // The widgets keep the last numbers that were read
        }
        // Writing is allowed in the background, so a workout nobody finished by hand still gets there
        HealthSync.push(c)
        Widgets.draw(c)
        return Result.success()
    }
}

object Widgets {
    val kinds = listOf(ALL to AllWidget::class.java, 0 to StrengthWidget::class.java, 1 to StepsWidget::class.java, 2 to SleepWidget::class.java, 3 to NutritionWidget::class.java)
    // Widgets lie on your wallpaper, so they keep the signature colors in every template
    private val hues = Night.main
    private val accents = listOf(hues.pink, hues.teal, hues.violet, hues.gold)
    private val glyphs = listOf(Glyph.Heart, Glyph.Bolt, Glyph.Eye, Glyph.Flame)
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val drawing = Mutex()
    private var waiting: Job? = null

    private fun ids(c: Context, type: Class<*>): IntArray =
        runCatching { AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, type)) }.getOrNull() ?: IntArray(0)
    private fun any(c: Context) = kinds.any { ids(c, it.second).isNotEmpty() }

    /** Redraws shortly, folding a burst of changes into one, or right away with `now`. */
    fun refresh(c: Context, now: Boolean = false) {
        val app = c.applicationContext
        waiting?.cancel()
        waiting = scope.launch { if (!now) delay(250); draw(app) }
    }

    /** Runs the half-hourly refresh only while there's a widget to refresh. */
    fun schedule(c: Context) {
        val work = WorkManager.getInstance(c.applicationContext)
        if (any(c)) work.enqueueUniquePeriodicWork("widgets", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<WidgetWorker>(30, TimeUnit.MINUTES).build())
        else work.cancelUniqueWork("widgets")
    }

    suspend fun load(c: Context): List<Stat> {
        val p = prefs(c)
        val dao = database(c).sets()
        val t = targets(p, latestWeight(dao))
        val today = LocalDate.now()
        val diary = database(c).food().totalsNow().associateBy { it.date }
        val now = LocalTime.now().let { it.hour * 60 + it.minute }
        if (!p.getBoolean("live", false)) return widgetStats(dao.snapshot(), samples[p.getInt("mock", 0).mod(samples.size)], t, today, now, diary = diary)
        val cached = HealthCache.load(c, today)
        val read = cached?.second?.let { it.hour * 60 + it.minute }
        return widgetStats(dao.snapshot(), cached?.first, t, today, now, read?.takeIf { now - it > 45 }, diary)
    }

    suspend fun draw(c: Context) = drawing.withLock {
        if (!any(c)) return@withLock
        val stats = load(c)
        val look = glassLook(prefs(c))
        val dark = darkGlass(c, look.style)
        val manager = AppWidgetManager.getInstance(c)
        for ((kind, type) in kinds) for (id in ids(c, type)) runCatching {
            val views = sizes(manager.getAppWidgetOptions(id), kind).associateWith { build(c, kind, it, stats, look, dark) }
            manager.updateAppWidget(id, if (Build.VERSION.SDK_INT >= 31) RemoteViews(views) else RemoteViews(views.values.last(), views.values.first()))
        }
    }

    /** Portrait first. Launchers report the exact sizes from Android 12, and a range before that. */
    private fun sizes(options: Bundle, kind: Int): List<SizeF> {
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 31) options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)?.filter { it.width > 0 && it.height > 0 }
            ?.distinct()?.takeIf { it.isNotEmpty() }?.let { return it.take(4) }
        fun side(key: String, usual: Int) = (options.getInt(key).takeIf { it > 0 } ?: usual).toFloat()
        val wide = if (kind == ALL) 330 else 155
        return listOf(SizeF(side(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, wide), side(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 155)),
            SizeF(side(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, wide), side(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 155)))
    }

    fun build(c: Context, kind: Int, size: SizeF, stats: List<Stat>, look: GlassLook, dark: Boolean, taps: Boolean = true): RemoteViews =
        Painter(c, size, look, dark, taps).run { if (kind == ALL) all(stats) else one(kind, stats[kind]) }

    private enum class Glass(val dark: Int, val light: Int, val sheen: Int, val darkRim: Int, val lightRim: Int) {
        Large(R.drawable.glass_veil_large_dark, R.drawable.glass_veil_large_light, R.drawable.glass_sheen_large, R.drawable.glass_rim_large_dark, R.drawable.glass_rim_large_light),
        Medium(R.drawable.glass_veil_medium_dark, R.drawable.glass_veil_medium_light, R.drawable.glass_sheen_medium, R.drawable.glass_rim_medium_dark, R.drawable.glass_rim_medium_light),
        Small(R.drawable.glass_veil_small_dark, R.drawable.glass_veil_small_light, R.drawable.glass_sheen_small, R.drawable.glass_rim_small_dark, R.drawable.glass_rim_small_light)
    }

    /** Sizes here are in dp. */
    private class Painter(val c: Context, val size: SizeF, val look: GlassLook, val dark: Boolean, val taps: Boolean) {
        val scale = c.resources.displayMetrics.density
        val density = Density(scale)
        val font = c.resources.configuration.fontScale
        val ink = if (dark) Color.White else Color(0xFF16161A)
        val soft = ink.copy(alpha = if (dark) .78f else .72f)

        /** The dashboard's colors, deepened on light glass so they stay readable. */
        fun tone(color: Color) = if (dark) color else when (color) {
            hues.pink -> Color(0xFFC03A6B); hues.teal -> Color(0xFF0B8571); hues.violet -> Color(0xFF6746CF); hues.gold -> Color(0xFF9A6A00)
            hues.orange -> Color(0xFFBF5300); hues.red -> Color(0xFFCB2431)
            else -> color
        }
        fun hue(kind: Int, flag: Flag?) = tone(if (flag == null) accents[kind] else if (flag.level >= 2) hues.red else hues.orange)

        /** The see-through glass: veil, gloss and rim with the same corners, larger on larger widgets. */
        fun RemoteViews.back(glass: Glass): RemoteViews = apply {
            setImageViewResource(R.id.veil, if (dark) glass.dark else glass.light)
            setInt(R.id.veil, "setImageAlpha", look.opacity * 255 / 100)
            setImageViewResource(R.id.sheen, glass.sheen)
            setImageViewResource(R.id.rim, if (dark) glass.darkRim else glass.lightRim)
        }

        /** The dashboard's callout, cut to what fits next to an icon that already says which metric it is. */
        fun brief(flag: Flag) = flag.label.removePrefix("Workout ").removePrefix("High ")

        /** `wide` includes room for the glow. */
        fun ringPicture(kind: Int, s: Stat, wide: Float) = picture((wide * scale).toInt(), (wide * scale).toInt(), density) {
            val color = hue(kind, s.flag)
            val room = this.size.width * .075f
            inset(room) {
                glow(s.progress, color)
                ring(s.progress, color, glyphs[kind], s.flag?.mark, if (s.flag != null) color else ink, ink.copy(alpha = if (dark) .16f else .13f), null)
            }
        }

        fun DrawScope.glow(progress: Float, color: Color) {
            val w = size.width * .092f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = w; this.color = color.copy(alpha = if (dark) .6f else .35f).toArgb()
                maskFilter = BlurMaskFilter(w * .8f, BlurMaskFilter.Blur.NORMAL)
            }
            drawIntoCanvas { canvas ->
                repeat(4) { i ->
                    val part = (progress - i).coerceIn(0f, 1f)
                    if (part > 0f) canvas.nativeCanvas.drawArc(w / 2, w / 2, size.width - w / 2, size.height - w / 2, -86f + i * 90f, 82f * part, false, paint)
                }
            }
        }

        fun barPicture(fraction: Float, color: Color, wide: Float) = picture((wide * scale).toInt(), (6 * scale).toInt(), density) {
            val round = CornerRadius(this.size.height / 2)
            drawRoundRect(ink.copy(alpha = if (dark) .16f else .13f), cornerRadius = round)
            val fill = this.size.width * fraction.coerceIn(0f, 1f)
            if (fill > 0) drawRoundRect(color, Offset.Zero, Size(fill.coerceAtLeast(this.size.height), this.size.height), round)
        }

        /** Text with a soft shadow on dark glass, so it stays readable over a busy wallpaper. */
        fun RemoteViews.text(id: Int, text: CharSequence, color: Color) {
            setViewVisibility(id, if (text.isEmpty()) View.GONE else View.VISIBLE)
            setTextColor(id, color.toArgb())
            setTextViewText(id, if (dark && Build.VERSION.SDK_INT >= 29) SpannableStringBuilder(text).apply {
                setSpan(TextAppearanceSpan(c, R.style.WidgetShadow), 0, length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
            } else text)
        }

        fun amount(s: Stat, goal: String) = SpannableStringBuilder(s.value).apply {
            append(goal)
            if (goal.isNotEmpty()) {
                setSpan(RelativeSizeSpan(.62f), s.value.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(soft.toArgb()), s.value.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        fun RemoteViews.opens(kind: Int, s: Stat) {
            setContentDescription(R.id.tap, listOfNotNull(s.title, "${s.value} ${s.goal}".trim(), s.flag?.label).joinToString(", "))
            if (taps) setOnClickPendingIntent(R.id.tap, PendingIntent.getActivity(c, 10 + kind, openCard(c, kind), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }

        /** Four in a row, or two by two when the widget is narrow. Short ones keep only the ring and the number. */
        fun all(stats: List<Stat>): RemoteViews {
            val grid = size.height >= 140 && size.width < size.height * 1.35f
            val padH = if (size.width < 200) 6f else 10f
            val padV = if (size.height < 100) 6f else 10f
            val cellW = (size.width - 2 * padH) / if (grid) 2 else 4
            val cellH = (size.height - 2 * padV) / if (grid) 2 else 1
            val full = cellH >= 52 * font + 42
            val lines = (if (full) 52 else 20) * font
            val ring = minOf(cellW - 4, cellH - lines - 4).coerceIn(30f, 104f)
            return RemoteViews(c.packageName, if (grid) R.layout.widget_grid else R.layout.widget_row).apply {
                back(Glass.Large)
                listOf(R.id.first, R.id.second).take(if (grid) 2 else 1).forEach { removeAllViews(it) }
                stats.forEachIndexed { kind, s ->
                    addView(if (grid && kind > 1) R.id.second else R.id.first, RemoteViews(c.packageName, R.layout.widget_cell).apply {
                        setImageViewBitmap(R.id.ring, ringPicture(kind, s, ring))
                        text(R.id.title, if (full) s.title else "", tone(accents[kind]))
                        text(R.id.value, s.value, ink)
                        text(R.id.note, if (!full) "" else s.flag?.let { brief(it) } ?: s.goal.ifEmpty { s.notes.first() }, if (s.flag != null) hue(kind, s.flag) else soft)
                        opens(kind, s)
                    })
                }
            }
        }

        fun one(kind: Int, s: Stat): RemoteViews {
            val tall = size.height >= 118
            val color = hue(kind, s.flag)
            return RemoteViews(c.packageName, if (tall) R.layout.widget_tall else R.layout.widget_short).apply {
                back(if (tall) Glass.Medium else Glass.Small)
                if (tall) {
                    val inner = size.height - 26
                    val notes = s.notes.drop(if (s.badge) 1 else 0).take(if (inner >= 124 * font) 2 else 1)
                    val below = 32 * font + (if (s.bar == null) 0 else 13) + (if (s.badge) 11 + 14 * font else 0f) + notes.size * 16 * font
                    val ring = minOf(inner - below, size.width * .43f).coerceIn(40f, 120f)
                    setImageViewBitmap(R.id.ring, ringPicture(kind, s, ring))
                    text(R.id.title, s.title, tone(accents[kind]))
                    text(R.id.flag, s.flag?.let { brief(it) }.orEmpty(), color)
                    text(R.id.badge, if (s.badge) s.notes.first() else "", ink)
                    setInt(R.id.badge, "setBackgroundResource", if (dark) R.drawable.glass_badge else R.drawable.glass_badge_light)
                    text(R.id.value, amount(s, if (s.goal.isEmpty()) "" else if (kind == 3 && size.width < 180) s.short else " ${s.goal}"), ink)
                    text(R.id.note, notes.firstOrNull().orEmpty(), soft)
                    text(R.id.note2, notes.getOrNull(1).orEmpty(), soft)
                } else {
                    val inner = size.height - 16
                    val narrow = size.width < 185
                    val ring = minOf(inner, size.width * if (narrow) .31f else .36f).coerceIn(34f, 80f)
                    val bar = s.bar != null && inner >= 40 * font + 8
                    setImageViewBitmap(R.id.ring, ringPicture(kind, s, ring))
                    text(R.id.title, if (inner >= 55 * font + (if (bar) 8 else 0)) s.title else "", tone(accents[kind]))
                    text(R.id.value, amount(s, if (kind == 0) " ${s.goal}" else s.short), ink)
                    setTextViewTextSize(R.id.value, TypedValue.COMPLEX_UNIT_SP, if (narrow) 15f else 17f)
                    // Strength's last and next day share the space the other cards use for a bar
                    val two = kind == 0 && s.flag == null && inner >= 70 * font
                    setInt(R.id.note, "setMaxLines", if (two) 2 else 1)
                    val note = s.flag?.let { brief(it) } ?: if (two) s.notes.joinToString("\n") else if (kind == 0) s.notes.last() else s.notes.first()
                    text(R.id.note, if (inner >= 38 * font) note else "", if (s.flag != null) color else soft)
                    if (!bar) setViewVisibility(R.id.bar, View.GONE)
                }
                if (s.bar == null) setViewVisibility(R.id.bar, View.GONE)
                else if (tall || size.height - 16 >= 40 * font + 8) {
                    setViewVisibility(R.id.bar, View.VISIBLE)
                    // Nutrition's bar is protein, so it keeps its own color when calories are over
                    setImageViewBitmap(R.id.bar, barPicture(s.bar, if (kind == 3) tone(hues.gold) else color, if (tall) size.width - 28 else size.width * .5f))
                }
                opens(kind, s)
            }
        }
    }

    const val CARD = "card"
    fun openCard(c: Context, card: Int): Intent = Intent(c, MainActivity::class.java).setAction("com.example.fitdash.CARD$card").putExtra(CARD, card)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}
