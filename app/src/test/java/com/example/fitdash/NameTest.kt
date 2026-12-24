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

    /** The app is shared as an APK, so it may not greet everyone with one person's name. Only the repository's address and the credits in Settings have one. */
    @Test fun `no name is built in`() {
        val sources = File("src/main").walk().filter { it.extension in setOf("kt", "xml") }.toList()
        assertTrue("the sources were found", sources.size > 40)
        val credits = listOf("jared-dot/", "\"Built by Jared Alasa-as\"", "\"https://ko-fi.com/jarednazarethalasaas\"")
        for (f in sources) assertFalse(f.name, Regex("jared", RegexOption.IGNORE_CASE).containsMatchIn(credits.fold(f.readText()) { text, line -> text.replace(line, "") }))
    }
}
