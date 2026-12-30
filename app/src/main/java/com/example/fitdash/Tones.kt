package com.example.fitdash

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/*
 * The colors of the Material You template. Android makes them out of your wallpaper. Before Android 12, or with a palette of your own, they're made here
 * out of one color: every role is that color, or a neighbor of it, at a fixed lightness, from 0 for black to 100 for white. Two roles that lie on each other
 * are always far enough apart to be read, whatever the color was.
 */

/** One hue with how colorful it is, to take any lightness of. Worked out in OKLab, where a blue stays blue as it gets lighter. */
class Tones(val hue: Double, val chroma: Double) {
    /** As colorful as the screen can show it at this lightness. */
    fun at(tone: Int): Color {
        if (tone <= 0) return Color.Black
        if (tone >= 100) return Color.White
        val want = if (tone > 8) ((tone + 16) / 116.0).pow(3) else tone / 903.3
        var c = chroma
        while (true) {
            var low = 0.0; var high = 1.0
            repeat(22) { val mid = (low + high) / 2; if (bright(linear(mid, c, hue)) < want) low = mid else high = mid }
            val rgb = linear((low + high) / 2, c, hue)
            if (c < 0.002 || rgb.all { it in -0.0005..1.0005 }) return Color(coded(rgb[0]), coded(rgb[1]), coded(rgb[2]))
            c *= 0.94
        }
    }

    companion object {
        fun of(color: Color): Tones {
            val r = plain(color.red); val g = plain(color.green); val b = plain(color.blue)
            val l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b); val m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b); val s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val x = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s; val y = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
            return Tones(Math.toDegrees(atan2(y, x)).mod(360.0), hypot(x, y))
        }

        private fun linear(l: Double, c: Double, hue: Double): DoubleArray {
            val a = c * cos(Math.toRadians(hue)); val b = c * sin(Math.toRadians(hue))
            val x = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3); val y = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3); val z = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
            return doubleArrayOf(4.0767416621 * x - 3.3077115913 * y + 0.2309699292 * z, -1.2684380046 * x + 2.6097574011 * y - 0.3413193965 * z, -0.0041960863 * x - 0.7034186147 * y + 1.7076147010 * z)
        }
        private fun bright(rgb: DoubleArray) = 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]
        private fun plain(c: Float): Double = c.toDouble().let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        private fun coded(c: Double): Float = c.coerceIn(0.0, 1.0).let { if (it <= 0.0031308) 12.92 * it else 1.055 * it.pow(1 / 2.4) - 0.055 }.toFloat()
    }
}

/** `hue` moved toward `to`, by half the way and never by more than 15 degrees. So a red stays a red, and still belongs to the rest of the screen. */
fun hueToward(hue: Double, to: Double): Double {
    val way = (to - hue + 540).mod(360.0) - 180
    return (hue + (way / 2).coerceIn(-15.0, 15.0)).mod(360.0)
}

/** What each color is for, by Material's names. */
data class Roles(val primary: Color, val primaryContainer: Color, val secondaryContainer: Color, val surface: Color, val low: Color, val container: Color, val high: Color, val highest: Color,
    val onSurface: Color, val onVariant: Color, val outline: Color, val outlineVariant: Color)

/** A whole set of roles out of one color. A gray stays gray. */
fun rolesFrom(seed: Color, dark: Boolean): Roles {
    val own = Tones.of(seed)
    val gray = own.chroma < 0.03
    val first = Tones(own.hue, if (gray) 0.012 else own.chroma.coerceIn(0.11, 0.17)); val second = Tones(own.hue, if (gray) 0.008 else 0.04)
    val plain = Tones(own.hue, if (gray) 0.002 else 0.009); val tinted = Tones(own.hue, if (gray) 0.004 else 0.018)
    fun pick(tones: Tones, light: Int, night: Int) = tones.at(if (dark) night else light)
    return Roles(pick(first, 40, 80), pick(first, 90, 30), pick(second, 90, 30), pick(plain, 98, 6), pick(plain, 96, 10), pick(plain, 94, 12), pick(plain, 92, 17), pick(plain, 90, 22),
        pick(plain, 10, 90), pick(tinted, 30, 80), pick(tinted, 50, 60), pick(tinted, 80, 30))
}

private fun rolesFrom(s: ColorScheme) = Roles(s.primary, s.primaryContainer, s.secondaryContainer, s.surface, s.surfaceContainerLow, s.surfaceContainer, s.surfaceContainerHigh, s.surfaceContainerHighest, s.onSurface, s.onSurfaceVariant, s.outline, s.outlineVariant)

/** What Android made out of your wallpaper. Nothing before Android 12, where it doesn't do that. */
object Wallpaper {
    @Volatile private var light: Roles? = null
    @Volatile private var dark: Roles? = null
    val there get() = light != null

    /** Android starts the screen anew when the wallpaper's colors change, so reading them there is enough. */
    fun read(context: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        Crashes.guard(context, "The wallpaper's colors") { val l = rolesFrom(dynamicLightColorScheme(context)); val d = rolesFrom(dynamicDarkColorScheme(context)); light = l; dark = d }
    }
    fun roles(night: Boolean): Roles? = if (night) dark else light
}

/** Surfaces that differ in lightness instead of having edges or shadows, and one color for what can be tapped. */
internal fun materialPalette(dark: Boolean, roles: Roles): Palette {
    val grounds = listOf(roles.surface, roles.container, roles.high)
    fun text(c: Color) = readable(c, grounds, dark, 4.6f)
    val lead = Tones.of(roles.primary)
    // The colors with a meaning keep it, lean a little toward the rest, and stay soft next to the one color that says what can be tapped
    fun hue(degrees: Double, chroma: Double = 0.075, own: Boolean = false) = Tones(if (own || lead.chroma < 0.02) degrees else hueToward(degrees, lead.hue), chroma)
    val tones = listOf(hue(8.0), hue(192.0), hue(300.0), hue(84.0), hue(253.0), hue(52.0, 0.09), hue(25.0, 0.11, own = true), hue(150.0))
    fun hues(of: (Tones) -> Color) = tones.map(of).let { Hues(it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7]) }
    val main = hues { text(it.at(if (dark) 80 else 40)) }
    val accent = text(roles.primary); val muted = text(roles.onVariant)
    return Palette(AppTemplate.MATERIAL_YOU, dark, bg = roles.surface, card = roles.container, raised = roles.high, section = Color.Transparent, field = roles.low, well = roles.low,
        track = if (dark) roles.outlineVariant else Tones.of(roles.outlineVariant).at(86), line = roles.outlineVariant, windowTrack = roles.onSurface.copy(alpha = 0.16f),
        ink = roles.onSurface, soft = text(lerp(roles.onVariant, roles.onSurface, 0.5f)), muted = muted, dim = muted, faint = roles.outline,
        main = main, hues = main, fills = hues { readable(it.at(if (dark) 70 else 55), listOf(roles.container), dark, 3f) },
        accent = accent, accentDeep = roles.primaryContainer, pick = roles.secondaryContainer, toggle = accent, focus = accent)
}
