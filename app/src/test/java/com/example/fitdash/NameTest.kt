package com.example.fitdash

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class NameTest {
    @Test fun `a new install has no name`() {
        for (saved in listOf(null, "", "   ")) assertEquals("", cleanName(saved))
        assertEquals("Sam", cleanName("  Sam ")); assertEquals(40, cleanName("x".repeat(200)).length)
    }

    @Test fun `without a name it greets by the time of day`() {
        assertEquals("Good morning", headline("", 5)); assertEquals("Good morning", headline("  ", 11)); assertEquals("Good afternoon", headline("", 12)); assertEquals("Good evening", headline("", 17)); assertEquals("Good evening", headline("", 2))
        assertEquals("Sam", headline("Sam", 9))
    }

    /** The app is shared as an APK, so it may not greet everyone with one person's name. Only the repository's address and the credits have one. */
    @Test fun `no name is built in`() {
        val sources = File("src/main").walk().filter { it.extension in setOf("kt", "xml") }.toList()
        assertTrue("the sources were found", sources.size > 40)
        for (f in sources) {
            // The credits keep the maker's name and page in one place, and everything else may only say who built it
            val allowed = listOf("jared-dot/") + if (f.name == "Credits.kt") listOf("const val MAKER = \"Jared Alasa-as\"", "const val KO_FI = \"https://ko-fi.com/jarednazarethalasaas\"") else emptyList()
            val rest = allowed.fold(f.readText()) { text, known -> text.replace(known, "") }
            assertFalse(f.name, Regex("jared", RegexOption.IGNORE_CASE).containsMatchIn(rest))
            assertFalse("${f.name} uses it for something else", Regex("""\bMAKER\b""").containsMatchIn(rest.replace("Built by \$MAKER", "")))
        }
    }
}
