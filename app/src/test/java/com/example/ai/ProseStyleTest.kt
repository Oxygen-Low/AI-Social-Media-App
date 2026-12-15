package com.example.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProseStyleTest {

    @Test
    fun `spaced and unspaced em dashes become commas`() {
        assertEquals("She paused, then laughed.", softenDashes("She paused — then laughed."))
        assertEquals("It worked, barely.", softenDashes("It worked—barely."))
    }

    @Test
    fun `en dashes and horizontal bars are replaced`() {
        assertEquals("cold, bright morning", softenDashes("cold–bright morning"))
        assertEquals("cold, bright morning", softenDashes("cold―bright morning"))
    }

    @Test
    fun `numeric dash ranges become plain hyphens`() {
        assertEquals("It lasted 2-7 days.", softenDashes("It lasted 2–7 days."))
        assertEquals("It lasted 2-7 days.", softenDashes("It lasted 2 — 7 days."))
        assertEquals("from -5 to -1 degrees", softenDashes("from -5 to -1 degrees"))
    }

    @Test
    fun `hyphenated compounds are preserved`() {
        assertEquals("a ride-or-die friend", softenDashes("a ride-or-die friend"))
        assertEquals("self-made and well-known", softenDashes("self-made and well-known"))
    }

    @Test
    fun `spaced double hyphen becomes a comma`() {
        assertEquals("He lied, and she knew it.", softenDashes("He lied -- and she knew it."))
    }

    @Test
    fun `leading and trailing dashes leave no dangling punctuation`() {
        assertEquals("and then it broke.", softenDashes("— and then it broke."))
        assertEquals("It just stopped", softenDashes("It just stopped —"))
        assertEquals("A, B", softenDashes("A — , B"))
    }

    @Test
    fun `multiple dashes in one string produce clean punctuation`() {
        assertEquals("Wait, what, really?", softenDashes("Wait — what — really?"))
        assertEquals("Wait, what, really?", softenDashes("Wait — — what — really?"))
    }

    @Test
    fun `softenDashes is idempotent and handles blank input`() {
        val once = softenDashes("She paused — then laughed, barely—until dawn.")
        assertEquals(once, softenDashes(once))
        assertEquals("", softenDashes(""))
        assertEquals("", softenDashes("   "))
        assertEquals("", softenDashes("—"))
        assertFalse(once.contains('—'))
        assertFalse(once.contains('–'))
    }

    @Test
    fun `generatedProse softens dashes and applies the clamp`() {
        val text = "One — bright idea. Two — bold move. Three. Four. Five."

        val result = generatedProse(text, MAX_POST_SENTENCES, MAX_POST_CHARS)

        assertEquals("One, bright idea. Two, bold move. Three. Four.", result)
        assertFalse(result.contains('—'))
    }

    @Test
    fun `generatedProse keeps long generated text within budget`() {
        val text = "word — ".repeat(120)

        val result = generatedProse(text, MAX_POST_SENTENCES, MAX_POST_CHARS)

        assertTrue(result.length <= MAX_POST_CHARS)
        assertFalse(result.contains('—'))
    }

    @Test
    fun `style rule names the characters without showing them`() {
        assertTrue(PROSE_STYLE_RULE.contains("do not use em dashes"))
        assertFalse(PROSE_STYLE_RULE.contains('—'))
        assertFalse(PROSE_STYLE_RULE.contains('–'))
    }

    @Test
    fun `voice styles and fallback voices contain no em dashes`() {
        // distinctiveFallbackVoice is what generic auto-accounts get stored
        // with; it must stay dash-free for every seed.
        for (i in 1..20) {
            val voice = distinctiveFallbackVoice("auto_$i|user$i")
            assertFalse("Dash found in: $voice", voice.contains('—'))
            assertFalse("Dash found in: $voice", voice.contains('–'))
        }
    }
}
