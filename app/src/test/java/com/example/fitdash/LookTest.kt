package com.example.fitdash

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LookTest {
    @get:Rule val folder = TemporaryFolder()
    @After fun reset() = Look.show(Night)

    /** Opens the store the way a start of the app does, and closes it again. */
    private fun session(file: File, use: suspend (LookStore) -> Unit) = runBlocking {
        val job = Job()
        try { use(LookStore(PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file })) } finally { job.cancelAndJoin() }
    }

    @Test fun `GTA 6 is always dark and ignores the accent`() {
        for (mode in ThemeMode.entries) for (accent in AccentPreset.entries + null) for (system in listOf(true, false)) {
            val a = Appearance(AppTemplate.GTA6, mode, accent)
            assertTrue("$mode", a.isDark(system)); assertEquals(ThemeMode.DARK, a.usedMode); assertNull(a.usedAccent)
            assertEquals("the signature palette, untouched", Night, palette(a, system))
        }
        assertEquals("the only locked one", listOf(AppTemplate.GTA6), AppTemplate.entries.filter { it.locked })
    }

    @Test fun `the signature colors are what they always were`() {
        assertEquals(listOf(Color(0xFF0A0A0D), Color(0xFF141419), Color.White, Color(0xFFF2A7C3), Color(0xFF7FE3CF), Color(0xFFB9A2FF), Color(0xFFF2D36B)), Night.run { listOf(bg, card, ink, accent, main.teal, main.violet, main.gold) })
        // Every one of them, as in 1.1.2
        val pastel = Hues(Color(0xFFF2A7C3), Color(0xFF7FE3CF), Color(0xFFB9A2FF), Color(0xFFF2D36B), Color(0xFF7FB8FF), Color(0xFFFFA76B), Color(0xFFFF6B6B), Color(0xFF7DDC8A))
        assertEquals(Palette(AppTemplate.GTA6, true, Color(0xFF0A0A0D), Color(0xFF141419), Color(0xFF1C1C23), Color(0xFF1A1F28), Color(0xFF141419), Color(0xFF0A0A0D), Color(0xFF33333D), Color(0x24FFFFFF), Color(0x2EFFFFFF),
            Color.White, Color(0xFFD5D5DE), Color(0xFFABABB8), Color(0xFF7A7A86), Color(0xFF6A6A75), pastel, pastel, pastel, pastel.pink, Color(0xFF43293A), Color.White, Color.White, Color.White), Night)
        Look.show(Night)
        assertEquals("dark text on every pastel button", List(8) { Night.bg }, Night.main.run { listOf(pink, teal, violet, gold, blue, orange, red, green) }.map { textOn(it) })
    }

    @Test fun `the other templates follow the mode and the accent`() {
        for (t in AppTemplate.entries - AppTemplate.GTA6) {
            val glass = t == AppTemplate.LIQUID_GLASS
            assertTrue(palette(Appearance(t, ThemeMode.SYSTEM), true).dark); assertFalse(palette(Appearance(t, ThemeMode.SYSTEM), false).dark)
            assertFalse("light stays light at night", palette(Appearance(t, ThemeMode.LIGHT), true).dark); assertTrue(palette(Appearance(t, ThemeMode.DARK), false).dark)
            // Material You takes its colors from the wallpaper or a palette, and has no accents
            if (t == AppTemplate.MATERIAL_YOU) continue
            assertEquals("its own accent until you pick one", if (glass) t.accent.onLightGlass else t.accent.onLight, palette(Appearance(t, ThemeMode.LIGHT), false).accent)
            for (a in AccentPreset.entries) { assertEquals(if (glass) a.onLightGlass else a.onLight, palette(Appearance(t, ThemeMode.LIGHT, a), false).accent); assertEquals(if (t == AppTemplate.LIQUID_GLASS) a.onDarkGlass else a.onDark, palette(Appearance(t, ThemeMode.DARK, a), false).accent) }
        }
        assertEquals("nine looks, none like another", 9, (listOf(Night) + (AppTemplate.entries - AppTemplate.GTA6).flatMap { t -> listOf(true, false).map { palette(Appearance(t), it) } }).map { listOf(it.bg, it.card, it.ink) }.distinct().size)
    }

    @Test fun `the choices are kept, and a locked template can't be changed`() {
        val file = File(folder.root, "look.preferences_pb")
        session(file) { s ->
            assertEquals("a new or updated phone starts on the signature look", Appearance(AppTemplate.GTA6, ThemeMode.SYSTEM, null), s.appearance.first()); assertEquals(MacroMode.GOAL, s.macroMode.first())
            s.setMode(ThemeMode.LIGHT); s.setAccent(AccentPreset.CORAL)
            assertEquals("both are locked", Appearance(), s.appearance.first())
            s.setTemplate(AppTemplate.LIQUID_GLASS); s.setMode(ThemeMode.LIGHT); s.setAccent(AccentPreset.CORAL); s.nextMacroMode(); s.nextMacroMode()
        }
        session(file) { s ->
            assertEquals(Appearance(AppTemplate.LIQUID_GLASS, ThemeMode.LIGHT, AccentPreset.CORAL), s.appearance.first()); assertEquals(MacroMode.SHARE, s.macroMode.first())
            s.setTemplate(AppTemplate.GTA6); s.setAccent(AccentPreset.AMBER)
            s.appearance.first().let { assertTrue(it.isDark(false)); assertNull(it.usedAccent); assertEquals("remembered for later", AccentPreset.CORAL, it.accent) }
            val backup = s.json().toString()
            s.setTemplate(AppTemplate.SWISS); s.setMacroMode(MacroMode.LEFT)
            s.restore(JSONObject(backup))
            assertEquals("a backup brings it back", Appearance(AppTemplate.GTA6, ThemeMode.LIGHT, AccentPreset.CORAL), s.appearance.first()); assertEquals(MacroMode.SHARE, s.macroMode.first())
        }
    }

    /** The worst a template can do: glass over its brightest light, or a plain surface. */
    private fun surfaces(p: Palette): List<Color> = listOf(p.bg, p.card, p.raised)

    @Test fun `text is readable in every template, mode and accent`() {
        for (t in AppTemplate.entries) for (dark in listOf(true, false)) for (a in AccentPreset.entries + PalettePreset.entries) {
            val mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT
            val p = palette(if (a is PalettePreset) Appearance(t, mode, palette = a) else Appearance(t, mode, a as AccentPreset), dark)
            Look.show(p)
            for (s in surfaces(p)) {
                for ((name, c) in mapOf("ink" to p.ink, "soft" to p.soft, "muted" to p.muted, "accent" to p.accent) + p.main.run { mapOf("pink" to pink, "teal" to teal, "violet" to violet, "gold" to gold, "blue" to blue, "orange" to orange, "red" to red, "green" to green) })
                    assertTrue("$name on $s in $t, dark $dark, $a: ${contrast(c, s)}", contrast(c, s) >= 4.5f)
            }
            // Bars and rings need less than text does
            for (c in p.fills.run { listOf(pink, teal, violet, gold, blue, orange, red, green) }) assertTrue("a bar in $t, dark $dark: ${contrast(c, p.card)}", contrast(c, p.card) >= 2.8f)
            for (c in listOf(p.accent, p.pick, p.toggle, p.main.teal, p.main.gold)) assertTrue("text on a filled button in $t, dark $dark, $a", contrast(textOn(c), c) >= 4.5f)
            // Badges and callouts: the color as text on a light tint of itself
            val card = p.card
            for (c in p.main.run { listOf(pink, teal, gold, blue, orange, red, green) }) assertTrue("a badge in $t, dark $dark: ${contrast(onTint(c), c.copy(alpha = 0.15f).compositeOver(card))}", contrast(onTint(c), c.copy(alpha = 0.15f).compositeOver(card)) >= 4.4f)
        }
    }

    @Test fun `Material You makes a whole screen out of one color`() {
        for (seed in PalettePreset.entries.map { it.accent } + AccentPreset.BLUE.onLight) for (dark in listOf(true, false)) {
            val x = rolesFrom(seed, dark)
            assertTrue("the page, a card and a dialog are three different surfaces", listOf(x.surface, x.container, x.high).let { l -> l.zipWithNext().all { (a, b) -> if (dark) a.luminance() < b.luminance() else a.luminance() > b.luminance() } })
            for (ground in listOf(x.surface, x.container, x.high, x.secondaryContainer)) assertTrue("words on any of them", contrast(x.onSurface, ground) >= 7f)
            assertTrue(contrast(x.primary, x.high) >= 4.5f && contrast(x.onVariant, x.high) >= 4.5f)
        }
        // A lightness means the same for every color, or one of them could end up unreadable
        for (hue in listOf(0.0, 90.0, 180.0, 270.0)) for (tone in listOf(6, 40, 80, 94)) assertEquals("hue $hue at $tone", Tones(0.0, 0.0).at(tone).luminance(), Tones(hue, 0.13).at(tone).luminance(), 0.006f)
        assertEquals(Color.Black, Tones(20.0, 0.1).at(0)); assertEquals(Color.White, Tones(20.0, 0.1).at(100))
        val blue = Tones.of(Color(0xFF0A5BC8)); assertEquals("a blue stays blue when it gets lighter", blue.hue, Tones.of(blue.at(80)).hue, 3.0)
        assertEquals("a warning hardly moves", 11.0, hueToward(26.0, 260.0), 0.01); assertEquals(5.0, hueToward(0.0, 10.0), 0.01); assertEquals("the short way round", 355.0, hueToward(350.0, 0.0), 0.01)
        assertNotEquals("a palette of your own recolors all of it", palette(Appearance(AppTemplate.MATERIAL_YOU, ThemeMode.LIGHT, palette = PalettePreset.FOREST), false).card, palette(Appearance(AppTemplate.MATERIAL_YOU, ThemeMode.LIGHT, palette = PalettePreset.BERRY), false).card)
    }

    @Test fun `buttons on glass carry white words, as they do on an iPhone`() {
        for (dark in listOf(true, false)) { val p = palette(Appearance(AppTemplate.LIQUID_GLASS, if (dark) ThemeMode.DARK else ThemeMode.LIGHT), dark); Look.show(p); assertEquals(Color.White, textOnButton(buttonFill(p.accent))) }
        for (a in PalettePreset.entries) { val p = palette(Appearance(AppTemplate.LIQUID_GLASS, ThemeMode.DARK, palette = a), true); Look.show(p); val fill = buttonFill(p.accent); assertTrue("$a", contrast(textOnButton(fill), fill) >= 4.4f) }
        Look.show(Night); assertEquals("and nowhere else", Pink, buttonFill(Pink))
    }

    @Test fun `a card's number comes first`() {
        assertEquals("5,204" to " / 6,500", leadOf("5,204 / 6,500")); assertEquals("7h 48m" to " • Score 82", leadOf("7h 48m • Score 82")); assertEquals("8h" to "", leadOf("8h")); assertEquals("25m" to "", leadOf("25m"))
        assertEquals("2/4" to " workouts this week", leadOf("2/4 workouts this week")); assertEquals("170.8 lbs" to " / 165 lbs", leadOf("170.8 lbs / 165 lbs")); assertEquals("0" to " / 1,700 kcal", leadOf("0 / 1,700 kcal"))
        assertNull(leadOf("No sleep recorded"))
    }
}
