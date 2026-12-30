package com.example.fitdash

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/** `style` is 0 auto, 1 light, 2 dark. `opacity` is the veil's, 0..100. */
data class GlassLook(val style: Int = 2, val opacity: Int = 60)

fun glassLook(p: SharedPreferences) = GlassLook().let {
    GlassLook(p.getInt("glass_style", it.style), p.getInt("glass_opacity", it.opacity))
}

/** Auto reads the wallpaper: a bright one gets light glass with dark text, anything else dark glass. */
fun darkGlass(c: Context, style: Int): Boolean {
    if (style != 0) return style == 2
    val colors = wallpaperColors(c)
    return if (Build.VERSION.SDK_INT < 27 || colors == null) c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        else if (Build.VERSION.SDK_INT >= 31) colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT == 0
        else Color(colors.primaryColor.toArgb()).luminance() < 0.4f
}

fun wallpaperColors(c: Context): WallpaperColors? =
    if (Build.VERSION.SDK_INT < 27) null else runCatching { WallpaperManager.getInstance(c).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()

/** Draws into a bitmap with the same tools the app's screens use. */
fun picture(width: Int, height: Int, density: Density, draw: DrawScope.() -> Unit): Bitmap {
    val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), Size(bitmap.width.toFloat(), bitmap.height.toFloat()), draw)
    return bitmap
}
