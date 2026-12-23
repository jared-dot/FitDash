package com.example.fitdash

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** `style` is 0 auto, 1 light, 2 dark. `opacity` is the veil's, 0..100. */
data class GlassLook(val style: Int = 2, val opacity: Int = 60)

fun glassLook(p: SharedPreferences) = GlassLook().let {
    GlassLook(p.getInt("glass_style", it.style), p.getInt("glass_opacity", it.opacity))
}

/** Auto reads the wallpaper: a bright one gets light glass with dark text, anything else dark glass. */
fun darkGlass(c: Context, style: Int): Boolean {
    if (style != 0) return style == 2
    val colors = wallpaperColors(c) ?: return c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    return if (Build.VERSION.SDK_INT >= 31) colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT == 0
        else Color(colors.primaryColor.toArgb()).luminance() < 0.4f
}

fun wallpaperColors(c: Context): WallpaperColors? =
    if (Build.VERSION.SDK_INT < 27) null else runCatching { WallpaperManager.getInstance(c).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()

/**
 * The lit edge of BitPrism's Liquid Glass: a dark hairline outside, then a 1 dp rim that is bright at the top left and
 * faint at the bottom right. Strengths follow its Clear material. The rest of the glass is see-through drawables in widget_glass.xml.
 */
fun DrawScope.glassRim(dark: Boolean, radius: Float) {
    fun edge(width: Float, inset: Float, brush: Brush) = drawRoundRect(brush, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset),
        CornerRadius((radius - inset).coerceAtLeast(0f)), style = Stroke(width))
    val hair = .55.dp.toPx()
    val line = 1.dp.toPx()
    edge(hair, hair / 2, SolidColor(Color.Black.copy(alpha = if (dark) .26f else .32f)))
    fun white(alpha: Float) = Color.White.copy(alpha = alpha)
    val bright = if (dark) .62f else .95f
    // Across the corners rather than the exact diagonal, so a wide widget's top edge stays lit for most of its length
    edge(line, hair + line / 2, Brush.linearGradient(0f to white(bright), .45f to white(bright * .42f), 1f to white(bright * .16f),
        start = Offset(size.width * .15f, 0f), end = Offset(size.width * .55f, size.height * 1.05f)))
}

/** Draws into a bitmap with the same tools the app's screens use. */
fun picture(width: Int, height: Int, density: Density, draw: DrawScope.() -> Unit): Bitmap {
    val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), Size(bitmap.width.toFloat(), bitmap.height.toFloat()), draw)
    return bitmap
}
