package com.example.ai

import com.example.data.local.AiCharacterEntity
import com.example.data.local.EventCategory
import com.example.data.local.UserProfileEntity
import kotlinx.coroutines.test.runTest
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

    @Test
    fun `stripNonCustomMentions removes starter news and auto handles but keeps custom and player`() {
        val characters = listOf(
            account("Casey Rivers", "casey.custom", isUserCreated = true),
            account("Maya Chen", "maya.atelier"),
            account("Harbor Ledger", "harbor.ledger", isNewsAccount = true),
            account("Nina Morales", "ninam.ceramics", isAutoGenerated = true)
        )

        val result = stripNonCustomMentions(
            "Thanks @maya.atelier for coming. @casey.custom agrees, @harbor.ledger reported it, and @ninam.ceramics cheered. Shoutout to @harbor.ledger.",
            characters,
            allowedHandles = setOf("alex.player")
        )

        assertEquals(
            "Thanks for coming. @casey.custom agrees, reported it, and cheered. Shoutout to.",
            result
        )
        for (handle in listOf("@maya.atelier", "@harbor.ledger", "@ninam.ceramics")) {
            assertFalse("Expected $handle stripped from: $result", result.contains(handle))
        }
    }

    @Test
    fun `stripNonCustomMentions strips unknown handles and keeps custom handles case-insensitively`() {
        val characters = listOf(account("Casey Rivers", "casey.custom", isUserCreated = true))

        val result = stripNonCustomMentions(
            "Hello @invented.person and @CASEY.CUSTOM, cc @alex.player",
            characters,
            allowedHandles = setOf("alex.player")
        )

        assertEquals("Hello and @CASEY.CUSTOM, cc @alex.player", result)
        // The handle allowlist applies even with no character rows to match against.
        assertEquals(
            "Hi @alex.player and",
            stripNonCustomMentions("Hi @alex.player and @someone.else", emptyList(), setOf("alex.player"))
        )
    }

    @Test
    fun `stripNonCustomMentions removes full names but not custom names`() {
        val characters = listOf(
            account("Casey Rivers", "casey.custom", isUserCreated = true),
            account("Maya Chen", "maya.atelier"),
            account("Nina Morales", "ninam.ceramics", isAutoGenerated = true)
        )

        val result = stripNonCustomMentions(
            "Maya Chen opened the booth while Casey Rivers covered it. Nina Morales took photos.",
            characters,
            allowedHandles = setOf("alex.player")
        )

        assertFalse(result.contains("Maya Chen"))
        assertFalse(result.contains("Nina Morales"))
        assertTrue(result.contains("Casey Rivers"))
    }

    @Test
    fun `stripNonCustomMentions does not partially match longer names`() {
        val characters = listOf(
            account("Leo Park", "leopark"),
            account("Leo Park Gazette", "leopark.gazette", isNewsAccount = true)
        )

        val result = stripNonCustomMentions(
            "Leo Parker arrived with the Leo Park Gazette crew and Leo Park.",
            characters
        )

        assertTrue(result.contains("Leo Parker arrived"))
        assertFalse(result.contains("Leo Park Gazette"))
        assertFalse(result.contains("Leo Park."))
    }

    @Test
    fun `stripNonCustomMentions can drop whole sentences for event prose`() {
        val characters = listOf(account("Maya Chen", "maya.atelier"))

        val result = stripNonCustomMentions(
            "The market opens Friday. Maya Chen will judge the booths. Everyone is excited about it.",
            characters,
            dropMentionSentences = true
        )

        assertEquals("The market opens Friday. Everyone is excited about it.", result)

        // When every sentence mentions a non-custom account, fall back to
        // stripping just the mentions instead of returning empty text.
        val fallback = stripNonCustomMentions(
            "Maya Chen arrived. @maya.atelier smiled.",
            characters,
            dropMentionSentences = true
        )
        assertEquals("arrived. smiled.", fallback)
    }

    @Test
    fun `containsNonCustomMention and no-op inputs`() {
        val characters = listOf(
            account("Casey Rivers", "casey.custom", isUserCreated = true),
            account("Maya Chen", "maya.atelier")
        )

        assertTrue(containsNonCustomMention("Thanks @maya.atelier", characters, setOf("alex.player")))
        assertTrue(containsNonCustomMention("Thanks @unknown.handle", characters, setOf("alex.player")))
        assertTrue(containsNonCustomMention("Maya Chen was there", characters, setOf("alex.player")))
        assertFalse(containsNonCustomMention("Thanks @casey.custom and @alex.player", characters, setOf("alex.player")))
        assertFalse(containsNonCustomMention("", characters))

        assertEquals("", stripNonCustomMentions("", characters))
        assertEquals("Plain text.", stripNonCustomMentions("Plain text.", characters, setOf("alex.player")))
    }

    @Test
    fun `proactive DM generation refuses to start a DM from non-custom accounts`() = runTest {
        val service = SocialAiService(
            beaverApiKeyProvider = { "" },
            hordeApiKeyProvider = { "" }
        )
        val memory = AiMemorySnapshot(
            userProfile = null,
            characters = emptyList(),
            historyEntries = emptyList(),
            posts = emptyList(),
            comments = emptyList(),
            messages = emptyList()
        ).toMemory()
        val user = UserProfileEntity(name = "Alex Rivera", username = "alex.rivera", bio = "")

        // Starter cast, auto-generated regulars, and news outlets are all
        // non-custom: with only those offered, no DM may be started and the
        // failure must happen before any model call.
        val candidates = listOf(
            account("Maya Chen", "maya.atelier"),
            account("Nina Morales", "ninam.ceramics", isAutoGenerated = true),
            account("Harbor Ledger", "harbor.ledger", isNewsAccount = true)
        )

        val error = try {
            service.generateProactiveDm(user, candidates, memory, "test trigger")
            null
        } catch (e: IllegalStateException) {
            e
        }

        assertEquals(
            "No custom accounts are available to send a proactive DM.",
            error?.message
        )
    }

    @Test
    fun `post suggestion parser cleans dashes strips non-custom mentions and drops duplicates`() {
        val characters = listOf(
            account("Casey Rivers", "casey.custom", isUserCreated = true),
            account("Maya Chen", "maya.atelier")
        )
        val raw = """
            {"suggestions":[
                "Morning at the pier — the light is unreal.",
                "Morning at the pier, the light is unreal.",
                "Thanks @maya.atelier and @casey.custom for the help!",
                "Trying @alex.player's recipe tonight.",
                "What should I try at the night market?"
            ]}
        """.trimIndent()

        val three = parsePostSuggestionTexts(raw, characters, allowedHandles = setOf("alex.player"))

        assertEquals(
            listOf(
                "Morning at the pier, the light is unreal.",
                "Thanks and @casey.custom for the help!",
                "Trying @alex.player's recipe tonight."
            ),
            three
        )
        val all = parsePostSuggestionTexts(
            raw,
            characters,
            allowedHandles = setOf("alex.player"),
            maxCount = 10
        )
        assertEquals(4, all.size)
        assertEquals("What should I try at the night market?", all.last())
    }

    @Test
    fun `post suggestion parser clamps long text and tolerates malformed responses`() {
        val longText = "word ".repeat(120).trim()
        val raw = org.json.JSONObject().put(
            "suggestions",
            org.json.JSONArray().put(longText).put("").put("null")
        ).toString()

        val result = parsePostSuggestionTexts(raw, emptyList())

        assertEquals(1, result.size)
        assertTrue(result.single().length <= MAX_POST_CHARS)
        assertTrue(result.single().endsWith("…"))
        assertTrue(parsePostSuggestionTexts("not json", emptyList()).isEmpty())
        assertTrue(parsePostSuggestionTexts("""{"suggestions":[]}""", emptyList()).isEmpty())
        assertTrue(parsePostSuggestionTexts("", emptyList()).isEmpty())
    }

    @Test
    fun `random event category adds no prompt directive`() {
        assertEquals("", eventCategoryPromptLine(EventCategory.RANDOM))
    }

    @Test
    fun `forced event categories add a genre directive to the prompt`() {
        EventCategory.entries.filter { it != EventCategory.RANDOM }.forEach { category ->
            val line = eventCategoryPromptLine(category)
            assertTrue(line.contains(category.label.uppercase()))
            assertTrue(line.contains(category.promptDirective!!))
        }
        assertTrue(
            eventCategoryPromptLine(EventCategory.COMBAT)
                .startsWith("- The event MUST be a COMBAT event")
        )
    }

    private fun account(
        name: String,
        username: String,
        isUserCreated: Boolean = false,
        isAutoGenerated: Boolean = false,
        isNewsAccount: Boolean = false
    ) = AiCharacterEntity(
        id = "char_$username",
        name = name,
        username = username,
        bio = "bio",
        loreDescription = "voice",
        isAutoGenerated = isAutoGenerated,
        isNewsAccount = isNewsAccount,
        isUserCreated = isUserCreated
    )

    private fun draft(text: String) = GeneratedCommentDraft(
        characterId = "char_test",
        autoAccount = null,
        textContent = text
    )
}
