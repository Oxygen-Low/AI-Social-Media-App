package com.example.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialAiServiceTest {

    @Test
    fun `length budgets match the requested sentence targets`() {
        assertEquals(4, MAX_POST_SENTENCES)
        assertEquals(2, MAX_COMMENT_SENTENCES)
        assertEquals(5, MAX_EVENT_DESCRIPTION_SENTENCES)
        assertEquals(3, MAX_EVENT_OPTION_SENTENCES)
        assertEquals(3, MAX_EVENT_RESULT_SENTENCES)
        assertEquals(2, MAX_SUMMARY_SENTENCES)
    }

    @Test
    fun `long post is clamped to four sentences`() {
        val text = (1..12).joinToString(" ") { "Sentence number $it is here." }

        val result = limitSentences(text, MAX_POST_SENTENCES, MAX_POST_CHARS)

        assertEquals(
            (1..4).joinToString(" ") { "Sentence number $it is here." },
            result
        )
        assertTrue(result.length <= MAX_POST_CHARS)
    }

    @Test
    fun `text within both limits is returned unchanged`() {
        val text = "One line here.\nTwo lines here! And more?"

        assertEquals(text, limitSentences(text, MAX_POST_SENTENCES, MAX_POST_CHARS))
        assertEquals("just a fragment", limitSentences("  just a fragment  ", 4, 320))
        assertEquals("", limitSentences("   ", 4, 320))
    }

    @Test
    fun `comment is clamped to two sentences`() {
        val text = "Love this. The glaze is perfect. I want three. " +
            "Also the handle is gorgeous. Where did you learn that?"

        assertEquals(
            "Love this. The glaze is perfect.",
            limitSentences(text, MAX_COMMENT_SENTENCES, MAX_COMMENT_CHARS)
        )
    }

    @Test
    fun `event description is clamped to five sentences`() {
        val text = (1..8).joinToString(" ") { "Beat $it lands now." }

        assertEquals(
            (1..5).joinToString(" ") { "Beat $it lands now." },
            limitSentences(
                text,
                MAX_EVENT_DESCRIPTION_SENTENCES,
                MAX_EVENT_DESCRIPTION_CHARS
            )
        )
    }

    @Test
    fun `event option description is clamped to three sentences`() {
        val text = (1..6).joinToString(" ") { "Action step $it happens." }

        assertEquals(
            (1..3).joinToString(" ") { "Action step $it happens." },
            limitSentences(
                text,
                MAX_EVENT_OPTION_SENTENCES,
                MAX_EVENT_OPTION_CHARS
            )
        )
    }

    @Test
    fun `event result is clamped to three sentences`() {
        val text = (1..6).joinToString(" ") { "Outcome beat $it landed." }

        assertEquals(
            (1..3).joinToString(" ") { "Outcome beat $it landed." },
            limitSentences(
                text,
                MAX_EVENT_RESULT_SENTENCES,
                MAX_EVENT_RESULT_CHARS
            )
        )
    }

    @Test
    fun `single overlong sentence is cut at a word boundary`() {
        val text = "word ".repeat(120).trim()

        val result = limitSentences(text, MAX_POST_SENTENCES, MAX_POST_CHARS)

        assertTrue(result.length <= MAX_POST_CHARS)
        assertTrue(result.startsWith("word word"))
        assertTrue(result.endsWith("…"))
        assertFalse(result.contains(" …"))
    }

    @Test
    fun `over the character cap drops whole sentences instead of cutting mid-sentence`() {
        val sentence = "word ".repeat(20).trim() + "."
        val text = listOf(sentence, sentence, sentence).joinToString(" ")

        val result = limitSentences(text, maxSentences = 10, maxChars = 210)

        assertEquals("$sentence $sentence", result)
        assertFalse(result.endsWith("…"))
    }

    @Test
    fun `abbreviations decimals and initials are not sentence ends`() {
        assertEquals(
            "Dr. Maya paid 3.50 at the pier. She smiled.",
            limitSentences(
                "Dr. Maya paid 3.50 at the pier. She smiled. Everyone clapped. The band played on.",
                maxSentences = 2,
                maxChars = 1_000
            )
        )
        assertEquals(
            "J. R. Smith arrived early. The room went quiet.",
            limitSentences(
                "J. R. Smith arrived early. The room went quiet. Then the music started.",
                maxSentences = 2,
                maxChars = 1_000
            )
        )
    }

    @Test
    fun `lowercase sentence starts still split`() {
        assertEquals(
            "we arrived at dawn. the pier was quiet.",
            limitSentences(
                "we arrived at dawn. the pier was quiet. gulls circled overhead. everyone smiled.",
                maxSentences = 2,
                maxChars = 1_000
            )
        )
    }

    @Test
    fun `question exclamation and quoted ends count as sentence ends`() {
        assertEquals(
            "Really? Yes!",
            limitSentences(
                "Really? Yes! Absolutely. Maybe later. Definitely not.",
                maxSentences = 2,
                maxChars = 1_000
            )
        )
        assertEquals(
            """She whispered "wow." Then she left.""",
            limitSentences(
                """She whispered "wow." Then she left. The crowd cheered.""",
                maxSentences = 2,
                maxChars = 1_000
            )
        )
    }

    @Test
    fun `generic auto-account voices are detected and replaced with stable specific styles`() {
        assertTrue(isGenericVoice(""))
        assertTrue(isGenericVoice("Friendly, casual neighborhood regular."))
        assertTrue(isGenericVoice("Short, witty local replies."))
        assertTrue(isGenericVoice("Authentic local voice in this universe."))
        assertFalse(
            isGenericVoice(
                "Dry, clipped bike courier. One-liners and deadpan observations, no emoji."
            )
        )

        val first = distinctiveFallbackVoice("auto_123|someone")
        val second = distinctiveFallbackVoice("auto_123|someone")
        assertEquals(first, second)
        assertFalse(isGenericVoice(first))

        val styles = (1..10)
            .map { distinctiveFallbackVoice("auto_$it|user$it") }
            .toSet()
        assertTrue("Expected more than one style, got $styles", styles.size > 1)
    }

    @Test
    fun `comment echo formats are detected`() {
        // Same opener.
        assertTrue(commentsTooSimilar("The lighting is unreal.", "The lighting is perfect."))
        // Same bookends and length.
        assertTrue(commentsTooSimilar("The lighting is unreal.", "The framing is unreal."))
        // Same emoji + same opener, similar length.
        assertTrue(commentsTooSimilar("Honestly this is wild 😂", "Honestly same energy 😂"))
        // Same wording.
        assertTrue(commentsTooSimilar("wait the market is open??", "Wait, the market is open??"))

        // Genuinely different voices survive.
        assertFalse(commentsTooSimilar("The lighting is unreal.", "My sourdough finally rose."))
        assertFalse(commentsTooSimilar("Wait, is the market open Friday?", "I'll bring the good camera."))
        assertFalse(commentsTooSimilar("lol this is chaos", "Sourcing permits downtown is a nightmare."))
    }

    @Test
    fun `filterDistinctComments drops echoes against existing and rejected drafts`() {
        val drafts = listOf(
            draft("The lighting is unreal."),
            draft("The lighting is perfect."),
            draft("My sourdough finally rose."),
            draft("Wait, is the market open Friday?")
        )

        val kept = filterDistinctComments(
            drafts = drafts,
            existingTexts = listOf("The colors are unreal."),
            maxComments = 10
        )

        assertEquals(
            listOf("My sourdough finally rose.", "Wait, is the market open Friday?"),
            kept.map { it.textContent }
        )
    }

    @Test
    fun `filterDistinctComments respects the comment cap`() {
        val drafts = listOf(
            draft("The lighting is unreal."),
            draft("My sourdough finally rose."),
            draft("Wait, is the market open Friday?")
        )

        val kept = filterDistinctComments(drafts, maxComments = 2)

        assertEquals(2, kept.size)
        assertEquals("The lighting is unreal.", kept[0].textContent)
        assertEquals("My sourdough finally rose.", kept[1].textContent)
    }

    @Test
    fun `comment diversity block includes one distinct structure per requested comment`() {
        val block = commentDiversityBlock(commentCount = 6)

        assertTrue(block.contains("COMMENT DIVERSITY"))
        assertEquals(6, Regex("""^\s*\d+\. """, RegexOption.MULTILINE).findAll(block).count())
        assertTrue(block.contains("reply directly to an earlier commenter"))
    }

    private fun draft(text: String) = GeneratedCommentDraft(
        characterId = "char_test",
        autoAccount = null,
        textContent = text
    )
}
