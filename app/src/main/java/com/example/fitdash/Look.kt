package com.example.fitdash

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

/*
 * How the app looks. A template sets shapes, surfaces and type, and a palette of colors comes out of the template, light or dark, and your accent.
 * Every screen asks Look.now for its colors through the names at the end of this file, so changing one setting redraws all of them at once.
 */

/** `locked` means the template has one faithful look: always dark, with its own accent. */
enum class AppTemplate(val label: String, val detail: String, val locked: Boolean, val accent: AccentPreset) {
    GTA6("GTA 6", "Signature dark HUD", true, AccentPreset.BLUE),
    LIQUID_GLASS("Liquid Glass", "The look of iOS, with real glass", false, AccentPreset.BLUE),
    SWISS("Swiss Editorial", "Big type, flat blocks, one color", false, AccentPreset.SCARLET),
    WARM_PAPER("Warm Paper", "Soft paper tones and a serif", false, AccentPreset.CORAL),
    MATERIAL_YOU("Material You", "Android's own style, in your wallpaper's colors", false, AccentPreset.BLUE)
}

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/**
 * Each accent comes in a deeper shade for light screens and a brighter one for dark screens, so text in it stays readable on both. Glass lets light
 * through, which takes a brighter one still. Its blue is the one of iOS, a little deeper.
 */
enum class AccentPreset(val label: String, val onLight: Color, val onDark: Color, val onDarkGlass: Color, val onLightGlass: Color = onLight) {
    BLUE("Blue", Color(0xFF0A5BC8), Color(0xFF5EA8FF), Color(0xFF60A2FA), Color(0xFF005FBF)),
    EMERALD("Emerald", Color(0xFF0A6E4C), Color(0xFF34CF8C), Color(0xFF45DB9B)),
    CORAL("Coral", Color(0xFFB2351F), Color(0xFFFF8266), Color(0xFFFFA592)),
    INDIGO("Indigo", Color(0xFF5146D9), Color(0xFFA39CFF), Color(0xFFB9B4FF)),
    AMBER("Amber", Color(0xFF7F5000), Color(0xFFFFB52E), Color(0xFFFFC04D)),
    SCARLET("Scarlet", Color(0xFFC0001A), Color(0xFFFF5A4E), Color(0xFFFF9E9E));

    fun shade(dark: Boolean, glass: Boolean) = if (!dark) { if (glass) onLightGlass else onLight } else if (glass) onDarkGlass else onDark
}

/**
 * A set of colors that belong together: one for buttons and what's selected, and one each for strength, steps, sleep, nutrition and weight, which the charts, rings
 * and macros use as well. They're only where each color starts from. `Palette.wearing` moves every one of them lighter or darker until it can be read on the
 * template it's used in. Warnings, errors and what went well keep their own colors in all of them.
 */
enum class PalettePreset(val label: String, val accent: Color, val strength: Color, val steps: Color, val sleep: Color, val food: Color, val weight: Color) {
    VIBRANT("Vibrant", Color(0xFFFF2E7E), Color(0xFFFF3B6B), Color(0xFF00C2A8), Color(0xFF8B5CF6), Color(0xFFFFB020), Color(0xFF2F80FF)),
    OCEAN("Ocean", Color(0xFF0EA5C6), Color(0xFF3B82D6), Color(0xFF14B8A6), Color(0xFF7180E8), Color(0xFFD9B45B), Color(0xFF22A7E0)),
    SUNSET("Sunset", Color(0xFFFF6B4A), Color(0xFFF0476B), Color(0xFFFF9F45), Color(0xFFA864D8), Color(0xFFFFC94D), Color(0xFFE066A6)),
    FOREST("Forest", Color(0xFF3F9B5A), Color(0xFFC07243), Color(0xFF4CAF6D), Color(0xFF8E9A4B), Color(0xFFD0A03A), Color(0xFF3E9A94)),
    MONOCHROME("Monochrome", Color(0xFF8A8F98), Color(0xFF9AA0A8), Color(0xFFB9BDC4), Color(0xFF7D828B), Color(0xFFCDD0D6), Color(0xFFA6ABB3)),
    PASTEL("Pastel", Color(0xFFF2A3C4), Color(0xFFF7A8B8), Color(0xFF9BE3D0), Color(0xFFC7B6FF), Color(0xFFF5DC8E), Color(0xFFA8D0FF)),
    BERRY("Berry", Color(0xFFC2417C), Color(0xFFD6336C), Color(0xFF8A6BF2), Color(0xFFA64BC4), Color(0xFFEE8AAE), Color(0xFF5C7CFA)),
    CITRUS("Citrus", Color(0xFF8DBB2A), Color(0xFFF2803A), Color(0xFF8DBB2A), Color(0xFF3FAE8C), Color(0xFFF5C518), Color(0xFF4AA3D8));
    val colors get() = listOf(strength, steps, sleep, food, weight)
}

/** What's chosen in Settings. Without a picked `accent`, each template uses the one that suits it. A locked template keeps the choices but doesn't use them. */
data class Appearance(val template: AppTemplate = AppTemplate.GTA6, val mode: ThemeMode = ThemeMode.SYSTEM, val accent: AccentPreset? = null,
    /** Works in every template, the locked one too. Null leaves each template its own colors. */
    val palette: PalettePreset? = null) {
    /** The mode in effect. */
    val usedMode get() = if (template.locked) ThemeMode.DARK else mode
    /** The accent in effect, or null where the template has its own. */
    val usedAccent get() = if (template.locked) null else accent ?: template.accent
    fun isDark(system: Boolean) = when (usedMode) { ThemeMode.SYSTEM -> system; ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
}

// ---- Saved in DataStore ----

class LookStore(private val data: DataStore<Preferences>) {
    private val template = stringPreferencesKey("appTemplate")
    private val mode = stringPreferencesKey("themeMode")
    private val accent = stringPreferencesKey("accentPreset")
    private val macros = stringPreferencesKey("macroMode")
    private val colors = stringPreferencesKey("palette")

    private fun read(p: Preferences) = Appearance(AppTemplate.entries.firstOrNull { it.name == p[template] } ?: AppTemplate.GTA6,
        ThemeMode.entries.firstOrNull { it.name == p[mode] } ?: ThemeMode.SYSTEM, AccentPreset.entries.firstOrNull { it.name == p[accent] }, PalettePreset.entries.firstOrNull { it.name == p[colors] })

    val appearance: Flow<Appearance> = data.data.map(::read)
    val macroMode: Flow<MacroMode> = data.data.map { p -> MacroMode.entries.firstOrNull { it.name == p[macros] } ?: MacroMode.GOAL }

    suspend fun setTemplate(t: AppTemplate) { data.edit { it[template] = t.name } }
    /** Neither of these does anything while a locked template is on. */
    suspend fun setMode(m: ThemeMode) { data.edit { if (!read(it).template.locked) it[mode] = m.name } }
    suspend fun setAccent(a: AccentPreset) { data.edit { if (!read(it).template.locked) it[accent] = a.name } }
    /** Null goes back to what the template came with, without a leftover accent either. */
    suspend fun setPalette(p: PalettePreset?) { data.edit { if (p == null) { it.remove(colors); it.remove(accent) } else it[colors] = p.name } }
    suspend fun setMacroMode(m: MacroMode) { data.edit { it[macros] = m.name } }
    /** Works on what's saved, so two quick taps go two steps. */
    suspend fun nextMacroMode() { data.edit { p -> p[macros] = (MacroMode.entries.firstOrNull { it.name == p[macros] } ?: MacroMode.GOAL).next().name } }

    /** For backups. */
    suspend fun json(): JSONObject = JSONObject().apply { data.data.first().let { p -> listOf(template, mode, accent, macros, colors).forEach { k -> p[k]?.let { put(k.name, it) } } } }
    suspend fun restore(o: JSONObject) { data.edit { p -> listOf(template, mode, accent, macros, colors).forEach { k -> o.optString(k.name).let { if (it.isEmpty()) p.remove(k) else p[k] = it } } } }
}

private val Context.lookData: DataStore<Preferences> by preferencesDataStore("appearance", ReplaceFileCorruptionHandler { emptyPreferences() })
fun lookStore(c: Context) = LookStore(c.applicationContext.lookData)

// ---- Colors ----

/** The colors that carry meaning: macros, cards, warnings. */
data class Hues(val pink: Color, val teal: Color, val violet: Color, val gold: Color, val blue: Color, val orange: Color, val red: Color, val green: Color)

/**
 * Everything a screen needs to draw itself. `hues` keeps its colors apart even in a template that shows most things in one color.
 */
data class Palette(
    val template: AppTemplate, val dark: Boolean,
    val bg: Color, val card: Color, val raised: Color, val section: Color,
    /** Fields and pickers, and the sunken boxes inside panels. */
    val field: Color, val well: Color,
    val track: Color, val line: Color, val windowTrack: Color,
    val ink: Color, val soft: Color, val muted: Color, val dim: Color, val faint: Color,
    val main: Hues, val hues: Hues,
    /** `main` again for bars and rings. On a light screen those can be livelier than text, which has to be dark enough to read. */
    val fills: Hues,
    val accent: Color, val accentDeep: Color,
    /** What's chosen in a row of options, what's ticked or switched on, and the edge of a field you're typing in. */
    val pick: Color, val toggle: Color, val focus: Color
) {
    val glass get() = template == AppTemplate.LIQUID_GLASS
    val signature get() = template == AppTemplate.GTA6
    /** Material You. */
    val you get() = template == AppTemplate.MATERIAL_YOU
}

private val pastel = Hues(Color(0xFFF2A7C3), Color(0xFF7FE3CF), Color(0xFFB9A2FF), Color(0xFFF2D36B), Color(0xFF7FB8FF), Color(0xFFFFA76B), Color(0xFFFF6B6B), Color(0xFF7DDC8A))
private val bright = Hues(Color(0xFFFFB3CE), Color(0xFF7FE3CF), Color(0xFFC9B8FF), Color(0xFFF7D774), Color(0xFF9ACAFF), Color(0xFFFFBB8A), Color(0xFFFFA0A0), Color(0xFF8FE69B))
private val deep = Hues(Color(0xFFAE2C66), Color(0xFF006E62), Color(0xFF6242CF), Color(0xFF7F5900), Color(0xFF1A5DC4), Color(0xFF9F3F00), Color(0xFFB8242A), Color(0xFF196B33))
private val lively = Hues(Color(0xFFDB3F80), Color(0xFF009C89), Color(0xFF7C5CF0), Color(0xFFBC8100), Color(0xFF2F7CF0), Color(0xFFDD6500), Color(0xFFDE363C), Color(0xFF2C984C))
/**
 * The colors with a meaning in Liquid Glass and Swiss Editorial, the way Apple's own health apps have them: clear and deep, and all about equally strong, so they read as one set. The first
 * two are for text and icons, and the others, fuller still, for rings and bars. Glowing ones look like a toy, and grayed ones like dust.
 */
private val richDark = Hues(Color(0xFFFB808F), Color(0xFF42C3B7), Color(0xFFAD97FA), Color(0xFFE9AB47), Color(0xFF69A8FC), Color(0xFFF58A48), Color(0xFFFB8277), Color(0xFF5FC576))
private val richLight = Hues(Color(0xFFC21646), Color(0xFF136F67), Color(0xFF7149CA), Color(0xFF865B07), Color(0xFF0D62BF), Color(0xFFA04B06), Color(0xFFC31B1F), Color(0xFF00732F))
private val richDarkFills = Hues(Color(0xFFF44F6D), Color(0xFF07AEA2), Color(0xFF9874F8), Color(0xFFE5A123), Color(0xFF398BF4), Color(0xFFF17A29), Color(0xFFF5524A), Color(0xFF36B159))
private val richLightFills = Hues(Color(0xFFDE395C), Color(0xFF11968C), Color(0xFF8761E4), Color(0xFFBA800C), Color(0xFF2479DF), Color(0xFFDF6A0A), Color(0xFFDF3D38), Color(0xFF0B9842))
/** The same idea in natural dyes, for Warm Paper: madder, pine, plum, ochre and indigo. */
private val earthDark = Hues(Color(0xFFFC8999), Color(0xFF6CBAA2), Color(0xFFCE97DF), Color(0xFFE5AC57), Color(0xFF77B0EA), Color(0xFFF19462), Color(0xFFFE8A78), Color(0xFF83B977))
private val earthLight = Hues(Color(0xFFA72646), Color(0xFF0E6551), Color(0xFF7C428D), Color(0xFF7B5100), Color(0xFF1A5C97), Color(0xFF944104), Color(0xFFAA271A), Color(0xFF2C661E))
private val earthDarkFills = Hues(Color(0xFFEA657C), Color(0xFF46A086), Color(0xFFB67AC9), Color(0xFFD99A34), Color(0xFF5695D4), Color(0xFFDB753C), Color(0xFFED6654), Color(0xFF649F57))
private val earthLively = Hues(Color(0xFFBF3E59), Color(0xFF177B63), Color(0xFF9056A2), Color(0xFFB47B14), Color(0xFF3170AC), Color(0xFFC36023), Color(0xFFC23F30), Color(0xFF407A33))

/** The signature look, as it has always been. Also used where the background is dark whatever the template: over the camera, and on the widgets. */
val Night = Palette(AppTemplate.GTA6, dark = true,
    bg = Color(0xFF0A0A0D), card = Color(0xFF141419), raised = Color(0xFF1C1C23), section = Color(0xFF1A1F28), field = Color(0xFF141419), well = Color(0xFF0A0A0D),
    track = Color(0xFF33333D), line = Color(0x24FFFFFF), windowTrack = Color(0x2EFFFFFF),
    ink = Color.White, soft = Color(0xFFD5D5DE), muted = Color(0xFFABABB8), dim = Color(0xFF7A7A86), faint = Color(0xFF6A6A75),
    main = pastel, hues = pastel, fills = pastel, accent = pastel.pink, accentDeep = Color(0xFF43293A),
    pick = Color.White, toggle = Color.White, focus = Color.White)

/** `color` with only as much white or black in it as it takes to be read on all of `grounds`. */
fun readable(color: Color, grounds: List<Color>, dark: Boolean, least: Float): Color {
    val end = if (dark) Color.White else Color.Black
    return (0..40).asSequence().map { lerp(color, end, it / 40f) }.firstOrNull { c -> grounds.all { contrast(c, it) >= least } } ?: end
}

/** The same template in another set of colors. Its shapes, surfaces and type stay as they are. */
fun Palette.wearing(p: PalettePreset): Palette {
    val grounds = listOf(bg, card, raised)
    fun text(c: Color) = readable(c, grounds, dark, 5.7f)
    fun fill(c: Color) = readable(c, listOf(card), dark, 3f)
    fun dressed(from: Hues, change: (Color) -> Color) = from.copy(pink = change(p.strength), teal = change(p.steps), violet = change(p.sleep), gold = change(p.food), blue = change(p.weight))
    val main = dressed(hues, ::text)
    val strong = text(p.accent)
    return copy(main = main, hues = main, fills = dressed(fills, ::fill), accent = strong, accentDeep = strong.copy(alpha = 0.2f).compositeOver(card),
        // Glass shows what's picked by its shape, because its panes take their color from what's behind them
        pick = if (glass) pick else strong, toggle = strong, focus = strong)
}

fun palette(a: Appearance, systemDark: Boolean): Palette = plain(a, systemDark).let { p ->
    val colors = a.palette ?: return p
    // Here the whole screen was made out of the palette's first color already
    if (p.you) p.wearing(colors).copy(accent = p.accent, accentDeep = p.accentDeep, pick = p.pick, toggle = p.toggle, focus = p.focus) else p.wearing(colors)
}

private fun plain(a: Appearance, systemDark: Boolean): Palette {
    val dark = a.isDark(systemDark)
    val preset = a.usedAccent ?: return Night
    val accent = preset.shade(dark, a.template == AppTemplate.LIQUID_GLASS)
    return when (a.template) {
        AppTemplate.GTA6 -> Night
        AppTemplate.LIQUID_GLASS -> glassPalette(dark, accent)
        AppTemplate.SWISS -> swissPalette(dark, accent)
        AppTemplate.WARM_PAPER -> paperPalette(dark, accent)
        AppTemplate.MATERIAL_YOU -> (a.palette?.accent ?: AccentPreset.BLUE.onLight).let { seed -> materialPalette(dark, (if (a.palette == null) Wallpaper.roles(dark) else null) ?: rolesFrom(seed, dark)) }
    }
}

/**
 * The grays of iOS: a black page with dark gray groups on it, or a light gray page with white ones. Text and icons are in its shades for more contrast. Everything that
 * floats above is real glass, and neutral, so it takes its color from what's behind it.
 */
private fun glassPalette(dark: Boolean, accent: Color): Palette {
    val hues = if (dark) richDark else richLight
    val card = if (dark) Color(0xFF1C1C1E) else Color.White
    return Palette(AppTemplate.LIQUID_GLASS, dark, bg = if (dark) Color.Black else Color(0xFFF2F2F7), card = card, raised = if (dark) Color(0xFF2C2C2E) else Color.White, section = Color.Transparent,
        field = if (dark) Color(0xFF2C2C2E) else Color(0xFFEEEEF0), well = if (dark) Color(0x3D767680) else Color(0x1F767680),
        track = if (dark) Color(0xFF444446) else Color(0xFFD8D8DC), line = if (dark) Color(0x24FFFFFF) else Color(0x1F3C3C43), windowTrack = if (dark) Color(0x5C787880) else Color(0x33787880),
        ink = if (dark) Color.White else Color.Black, soft = if (dark) Color(0xFFE5E5EA) else Color(0xFF3A3A3C), muted = if (dark) Color(0xFFAEAEB2) else Color(0xFF636368),
        dim = if (dark) Color(0xFF98989D) else Color(0xFF6C6C70), faint = if (dark) Color(0xFF7C7C80) else Color(0xFF8E8E93),
        main = hues, hues = hues, fills = if (dark) richDarkFills else richLightFills, accent = accent, accentDeep = accent.copy(alpha = 0.13f).compositeOver(card),
        pick = if (dark) Color(0xFF636366) else Color.White, toggle = accent, focus = accent)
}

/** Black, white and one accent for everything you can tap, and a clear color for each thing it measures. */
private fun swissPalette(dark: Boolean, accent: Color): Palette {
    val hues = if (dark) richDark else richLight
    val ink = if (dark) Color(0xFFFAFAFA) else Color(0xFF0A0A0A)
    val card = if (dark) Color(0xFF1A1A1A) else Color(0xFFF2F2F0)
    return Palette(AppTemplate.SWISS, dark, bg = if (dark) Color(0xFF0B0B0B) else Color.White, card = card, raised = if (dark) Color(0xFF242424) else Color.White, section = Color.Transparent,
        field = if (dark) Color(0xFF0F0F0F) else Color.White, well = if (dark) Color(0xFF0F0F0F) else Color(0xFFF2F2F0),
        track = if (dark) Color(0xFF3A3A3A) else Color(0xFFD6D6D2), line = if (dark) Color(0x2EFFFFFF) else Color(0x29000000), windowTrack = if (dark) Color(0x33FFFFFF) else Color(0x24000000),
        ink = ink, soft = if (dark) Color(0xFFDCDCDC) else Color(0xFF2E2E2E), muted = if (dark) Color(0xFFA8A8A8) else Color(0xFF565656), dim = if (dark) Color(0xFF9A9A9A) else Color(0xFF666666), faint = if (dark) Color(0xFF808080) else Color(0xFF7A7A7A),
        main = hues, hues = hues, fills = if (dark) richDarkFills else richLightFills,
        accent = accent, accentDeep = accent.copy(alpha = 0.16f).compositeOver(card), pick = ink, toggle = ink, focus = ink)
}

private fun paperPalette(dark: Boolean, accent: Color): Palette {
    val hues = if (dark) earthDark else earthLight
    val card = if (dark) Color(0xFF272019) else Color(0xFFFFFBF3)
    return Palette(AppTemplate.WARM_PAPER, dark, bg = if (dark) Color(0xFF1B1612) else Color(0xFFF6EFE3), card = card, raised = if (dark) Color(0xFF322A21) else Color(0xFFFFFDF8), section = Color.Transparent,
        field = if (dark) Color(0xFF1F1914) else Color(0xFFF6EFE3), well = if (dark) Color(0xFF1F1914) else Color(0xFFF6EFE3),
        track = if (dark) Color(0xFF4B4035) else Color(0xFFDFD3C0), line = if (dark) Color(0x24F3E9DA) else Color(0x293B2A1A), windowTrack = if (dark) Color(0x33F3E9DA) else Color(0x293B2A1A),
        ink = if (dark) Color(0xFFF3E9DA) else Color(0xFF2B2118), soft = if (dark) Color(0xFFDCCFBC) else Color(0xFF4A3D30), muted = if (dark) Color(0xFFBBAA96) else Color(0xFF655646), dim = if (dark) Color(0xFFA99884) else Color(0xFF75654F), faint = if (dark) Color(0xFF8F7F6C) else Color(0xFF8A7963),
        main = hues, hues = hues, fills = if (dark) earthDarkFills else earthLively, accent = accent, accentDeep = accent.copy(alpha = 0.18f).compositeOver(card), pick = accent, toggle = accent, focus = accent)
}

object Look {
    var now by mutableStateOf(Night)
        private set
    fun show(p: Palette) { if (p != now) now = p }
}

val Bg get() = Look.now.bg
val CardBg get() = Look.now.card
val Raised get() = Look.now.raised
val Slate get() = Look.now.section
/** Behind what you type or pick. */
val FieldBg get() = Look.now.field
val Well get() = Look.now.well
val Track get() = Look.now.track
val Line get() = Look.now.line
/** The empty part of a bar that sits on a tinted box. */
val WindowTrack get() = Look.now.windowTrack
/** Text and icons. White on dark screens. */
val Ink get() = Look.now.ink
val Soft get() = Look.now.soft
val Muted get() = Look.now.muted
val Dim get() = Look.now.dim
/** For things that are there but don't matter right now. */
val Faint get() = Look.now.faint
val Accent get() = Look.now.accent
val AccentDeep get() = Look.now.accentDeep
val Pick get() = Look.now.pick
val Toggle get() = Look.now.toggle
val Focus get() = Look.now.focus
val Pink get() = Look.now.main.pink
val Teal get() = Look.now.main.teal
val Violet get() = Look.now.main.violet
val Gold get() = Look.now.main.gold
val Blue get() = Look.now.main.blue
val Orange get() = Look.now.main.orange
val Red get() = Look.now.main.red
val Green get() = Look.now.main.green

/** From 1, the same color, to 21, black on white. 4.5 is the usual minimum for text. */
fun contrast(a: Color, b: Color): Float { val x = a.luminance() + 0.05f; val y = b.luminance() + 0.05f; return if (x > y) x / y else y / x }

/** The text color for something filled with `fill`: near-black or white, whichever reads better. */
fun textOn(fill: Color): Color = if (contrast(Night.bg, fill) >= contrast(Color.White, fill)) Night.bg else Color.White

/** The shade of a text color to fill a bar or a ring with. */
fun fillOf(color: Color): Color = Look.now.let { p -> when (color) {
    p.main.pink -> p.fills.pink; p.main.teal -> p.fills.teal; p.main.violet -> p.fills.violet; p.main.gold -> p.fills.gold
    p.main.blue -> p.fills.blue; p.main.orange -> p.fills.orange; p.main.red -> p.fills.red; p.main.green -> p.fills.green
    else -> color
} }

/** A color as text on a light tint of itself, a little closer to the ink. The signature colors are bright enough as they are. */
fun onTint(color: Color): Color = if (Look.now.signature) color else lerp(color, Look.now.ink, 0.28f)

/** For what stands out in a pink box: today's rest, and the days you trained. */
val PinkSoft: Color get() = if (!Look.now.signature) onTint(Pink) else if (Pink == Night.main.pink) Color(0xFFFFD6E5) else lerp(Pink, Color.White, 0.45f)

/** The rounding of cards and panels, and of what's inside them. */
val cardRadius: Dp get() = when (Look.now.template) { AppTemplate.GTA6 -> 14.dp; AppTemplate.LIQUID_GLASS -> 24.dp; AppTemplate.SWISS -> 10.dp; AppTemplate.WARM_PAPER -> 20.dp; AppTemplate.MATERIAL_YOU -> 12.dp }
val smallRadius: Dp get() = when (Look.now.template) { AppTemplate.GTA6 -> 10.dp; AppTemplate.LIQUID_GLASS -> 15.dp; AppTemplate.SWISS -> 8.dp; AppTemplate.WARM_PAPER -> 12.dp; AppTemplate.MATERIAL_YOU -> 8.dp }
