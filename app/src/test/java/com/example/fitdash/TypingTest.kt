package com.example.fitdash

import org.junit.Assert.*
import org.junit.Test

class TypingTest {
    @Test fun `a field ignores its own keystrokes coming back late`() {
        val e = Echo().apply { type(150.0) }
        for (x in listOf(2.0, 20.0, 200.0)) e.type(x)
        assertFalse("the first digit arrives after the last was typed", e.isNew(2.0)); assertFalse(e.isNew(20.0)); assertFalse(e.isNew(200.0))
    }

    @Test fun `it follows a change from elsewhere, also back to an earlier number`() {
        val e = Echo().apply { type(150.0); type(200.0) }
        assertTrue("scaled by another field", e.isNew(350.0)); assertFalse("the same again", e.isNew(350.0))
        assertTrue("and back", e.isNew(200.0))
    }
}
