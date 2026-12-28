package com.example.ai

import android.graphics.Bitmap
import com.example.data.local.AccountThought
import com.example.data.local.AiCharacterEntity
import com.example.data.local.DEFAULT_UNIVERSE_DESCRIPTION
import com.example.data.local.DirectMessageEntity
import com.example.data.local.EventCategory
import com.example.data.local.EventOptionSpec
import com.example.data.local.HistoryEntryEntity
import com.example.data.local.PhotoGenMode
import com.example.data.local.PostCommentEntity
import com.example.data.local.RandomEventDraft
import com.example.data.local.RelationshipTitleType
import com.example.data.local.SocialPostEntity
import com.example.data.local.UserProfileEntity
import com.example.data.local.d20TierLabel
import org.json.JSONObject
import kotlin.random.Random

private const val TAG = "SocialAiService"

/** Number of ready-to-post options shown in the composer's post suggestions. */
const val POST_SUGGESTION_COUNT = 3

data class AutoAccountSpec(
    val name: String,
    val username: String,
    val bio: String,
    val loreDescription: String,
    val isNewsOutlet: Boolean = false
)

data class GeneratedCommentDraft(
    val characterId: String?,
    val autoAccount: AutoAccountSpec?,
    val textContent: String
)

data class GeneratedPostDraft(
    val characterId: String?,
    val autoAccount: AutoAccountSpec?,
    val textContent: String,
    val trendingTag: String?,
    val shouldGeneratePhoto: Boolean,
    val photoScenePrompt: String?,
    val initialComments: List<GeneratedCommentDraft>
)

data class RelationshipImpact(
    val characterId: String,
    val scoreDelta: Int,
    val newTitle: String,
    val sentiment: String,
    val thought: String
)

data class GeneratedReactionBatch(
    val extraLikes: Int,
    val comments: List<GeneratedCommentDraft>,
    val resultSummary: String = "",
    val impactSummary: String = "",
    val relationshipImpacts: List<RelationshipImpact> = emptyList()
)

data class EventResolutionDraft(
    val resultDescription: String,
    val impactSummary: String,
    val shortPopupSummary: String,
    val relationshipImpacts: List<RelationshipImpact>
)

data class ThreadReplyResult(
    val replies: List<GeneratedCommentDraft>,
    val relationshipImpacts: List<RelationshipImpact>
)

data class ProactiveDmDraft(
    val characterId: String,
    val messageText: String
)

private val D20_TEXT_PATTERNS = listOf(
    Regex("""(?i)\bd20\b"""),
    Regex("""(?i)\bd\s*20\b"""),
    Regex("""(?i)\b(?:[1-9]|1[0-9])/20\b"""),
    Regex("""(?i)\b(?:rolled|rolling|rolls)\s+(?:a\s+)?(?:d20|[1-9]|1[0-9]|20)\b"""),
    Regex("""(?i)\b(?:critical failure|critical success|critical triumph|mixed twist)\b""")
)

/**
 * The d20 is a private directing device. Even with prompt instructions a model
 * can slip "rolled a 15" into prose, which would then be visible to every account
 * through history/memory. Strip explicit references before anything is saved.
 */
internal fun stripD20References(text: String): String {
    var cleaned = text
    D20_TEXT_PATTERNS.forEach { pattern ->
        cleaned = cleaned.replace(pattern, "a dramatic turn")
    }
    // The replacement can land next to an existing article
    // ("at a critical success" -> "at a a dramatic turn"); collapse any
    // run of consecutive articles down to the first one.
    val repeatedArticle = Regex(
        """\b(the|a|an)\s+(?:the|a|an)\b""",
        RegexOption.IGNORE_CASE
    )
    while (repeatedArticle.containsMatchIn(cleaned)) {
        cleaned = repeatedArticle.replace(cleaned) { it.groupValues[1] }
    }
    return cleaned
        .replace(Regex("""\s{2,}"""), " ")
        .replace(Regex("""\s+([.,;!?])"""), "$1")
        .trim()
}

private val MENTION_HANDLE_REGEX = Regex("(?<=^|\\s|[(\\[\"'])@([a-zA-Z0-9._]+)")

private fun allowedMentionHandles(
    characters: List<AiCharacterEntity>,
    allowedHandles: Set<String>
): Set<String> {
    return (characters.filter { it.isUserCreated }.map { it.username } + allowedHandles)
        .map { it.trim().removePrefix("@").lowercase() }
        .filter { it.isNotEmpty() }
        .toSet()
}

private fun nonCustomMentionNames(characters: List<AiCharacterEntity>): List<String> {
    val customNames = characters
        .filter { it.isUserCreated }
        .map { it.name.trim().lowercase() }
        .toSet()
    return characters
        .filter { !it.isUserCreated }
        .map { it.name.trim() }
        .filter { it.isNotEmpty() && it.lowercase() !in customNames }
        .distinctBy { it.lowercase() }
        .sortedByDescending { it.length }
}

private fun mentionNamePattern(name: String): Regex =
    Regex("""(?i)\b${Regex.escape(name)}\b""")

/**
 * Generated post/event prose must never mention non-custom accounts (starter
 * cast, auto-generated locals, news outlets) by @handle or full name. Custom
 * accounts and the extra [allowedHandles] (the player) may be mentioned.
 * Handles use an allowlist, so handles invented by the model are stripped too;
 * names come from [characters], so callers should pass every known account.
 */
internal fun containsNonCustomMention(
    text: String,
    characters: List<AiCharacterEntity>,
    allowedHandles: Set<String> = emptySet()
): Boolean {
    if (text.isBlank()) return false
    val allowed = allowedMentionHandles(characters, allowedHandles)
    val hasDisallowedHandle = MENTION_HANDLE_REGEX.findAll(text).any { match ->
        val core = match.groupValues[1].trimEnd('.')
        core.isNotEmpty() && core.lowercase() !in allowed
    }
    if (hasDisallowedHandle) return true
    return nonCustomMentionNames(characters).any { mentionNamePattern(it).containsMatchIn(text) }
}

internal fun stripNonCustomMentions(
    text: String,
    characters: List<AiCharacterEntity>,
    allowedHandles: Set<String> = emptySet(),
    dropMentionSentences: Boolean = false
): String {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return ""
    val allowed = allowedMentionHandles(characters, allowedHandles)

    var cleaned = trimmed
    if (dropMentionSentences) {
        val sentences = splitSentences(cleaned)
        val kept = sentences.filter { !containsNonCustomMention(it, characters, allowedHandles) }
        if (kept.isNotEmpty() && kept.size < sentences.size) {
            cleaned = kept.joinToString(" ")
        }
    }

    cleaned = MENTION_HANDLE_REGEX.replace(cleaned) { match ->
        val raw = match.groupValues[1]
        val core = raw.trimEnd('.')
        if (core.isNotEmpty() && core.lowercase() in allowed) {
            match.value
        } else {
            // Keep trailing sentence punctuation captured with the handle.
            raw.substring(core.length)
        }
    }
    nonCustomMentionNames(characters).forEach { name ->
        cleaned = mentionNamePattern(name).replace(cleaned, "")
    }

    val repeatedArticle = Regex(
        """\b(the|a|an)\s+(?:the|a|an)\b""",
        RegexOption.IGNORE_CASE
    )
    while (repeatedArticle.containsMatchIn(cleaned)) {
        cleaned = repeatedArticle.replace(cleaned) { it.groupValues[1] }
    }
    return cleaned
        .replace(Regex("""\(\s*\)"""), "")
        .replace(Regex("""\[\s*]"""), "")
        .replace(Regex("""\s{2,}"""), " ")
        .replace(Regex("""\s+([.,;!?])"""), "$1")
        .trim()
        .trimStart(',', ';', ':')
        .trim()
}

internal const val MAX_POST_SENTENCES = 4
internal const val MAX_POST_CHARS = 320
internal const val MAX_COMMENT_SENTENCES = 2
internal const val MAX_COMMENT_CHARS = 240
internal const val MAX_EVENT_DESCRIPTION_SENTENCES = 5
internal const val MAX_EVENT_DESCRIPTION_CHARS = 600
internal const val MAX_EVENT_NOTE_CHARS = 180
internal const val MAX_EVENT_OPTION_SENTENCES = 3
internal const val MAX_EVENT_OPTION_CHARS = 260
internal const val MAX_EVENT_RESULT_SENTENCES = 3
internal const val MAX_EVENT_RESULT_CHARS = 480
internal const val MAX_SUMMARY_SENTENCES = 2
internal const val MAX_SUMMARY_CHARS = 240
internal const val MAX_POPUP_SUMMARY_CHARS = 260

private val SENTENCE_END_ABBREVIATIONS = setOf(
    "mr", "mrs", "ms", "dr", "st", "prof", "sr", "jr", "vs", "etc", "approx",
    "dept", "est", "fig", "no", "inc", "ltd", "corp",
    "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
    "e.g", "i.e", "u.s", "u.s.a", "u.k", "a.m", "p.m", "ph.d", "m.d"
)

/**
 * Hard backstop for generated prose length. The prompts ask for short posts,
 * comments, and events, but models drift longer as long examples accumulate in
 * memory; clamping at parse time keeps what is saved (and later fed back into
 * prompts) within the requested sentence/character budgets. Whole sentences
 * are dropped first; only a single over-long sentence is cut, at a word
 * boundary. Text already within both limits is returned unchanged.
 */
internal fun limitSentences(text: String, maxSentences: Int, maxChars: Int): String {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return ""
    val sentenceCap = maxSentences.coerceAtLeast(1)
    val charCap = maxChars.coerceAtLeast(1)

    val sentences = splitSentences(trimmed)
    if (trimmed.length <= charCap && sentences.size <= sentenceCap) return trimmed
    if (trimmed.length <= charCap) return sentences.take(sentenceCap).joinToString(" ")

    val kept = mutableListOf<String>()
    var used = 0
    for (sentence in sentences) {
        if (kept.size >= sentenceCap) break
        val needed = sentence.length + if (kept.isEmpty()) 0 else 1
        if (used + needed <= charCap) {
            kept += sentence
            used += needed
        } else if (kept.isEmpty()) {
            return truncateAtWordBoundary(sentence, charCap)
        } else {
            break
        }
    }
    return kept.joinToString(" ")
}

private fun splitSentences(text: String): List<String> {
    val sentences = mutableListOf<String>()
    var start = 0
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch != '.' && ch != '!' && ch != '?') {
            i++
            continue
        }
        var end = i + 1
        while (end < text.length && text[end] in ".!?") end++
        val terminatorEnd = end
        while (end < text.length && text[end] in "\"'”’)}]") end++
        // No whitespace after the punctuation (decimals, URLs, "U.S.A.") is
        // never a sentence boundary.
        if (end < text.length && !text[end].isWhitespace()) {
            i = end
            continue
        }
        if (ch == '.' && terminatorEnd == i + 1) {
            var tokenStart = i - 1
            while (tokenStart >= 0 && (text[tokenStart].isLetter() || text[tokenStart] == '.')) tokenStart--
            val token = text.substring(tokenStart + 1, i)
            // Abbreviations ("Dr.", "e.g.") and initials ("J. Smith") do not
            // end a sentence.
            if (token.lowercase() in SENTENCE_END_ABBREVIATIONS ||
                (token.length == 1 && token[0].isUpperCase())
            ) {
                i = end
                continue
            }
        }
        sentences += text.substring(start, end).trim()
        start = end
        i = end
    }
    val tail = text.substring(start).trim()
    if (tail.isNotBlank()) sentences += tail
    return sentences.filter { it.isNotBlank() }
}

private fun truncateAtWordBoundary(text: String, maxChars: Int): String {
    if (text.length <= maxChars) return text
    if (maxChars <= 1) return text.take(maxChars)
    val budget = maxChars - 1
    val cutIndex = text.lastIndexOf(' ', budget)
    val head = (if (cutIndex > 0) text.substring(0, cutIndex) else text.substring(0, budget))
        .trimEnd()
        .trimEnd(',', ';', ':')
    return head + "…"
}

/**
 * Distinct speech fingerprints. When an account's stored description is too
 * vague to anchor a real voice (or a model invents yet another "friendly
 * local"), one of these is assigned deterministically from the account's id so
 * neighbors stop sounding interchangeable.
 */
private val DISTINCT_VOICE_STYLES = listOf(
    "clipped and casual: short fragments, lowercase starts, punctuation often left off",
    "dry and deadpan: one-liners, almost no exclamation marks or emoji",
    "warm and effusive: genuine compliments, one or two emoji, asks a friendly question",
    "formal and precise: complete sentences, no slang, polite and a little old-fashioned",
    "chaotic and playful: run-on lowercase, exaggerated reactions, absurd comparisons",
    "loud and hyped: ALL-CAPS bursts, short punchy sentences, high energy",
    "nerdy and exact: names the specific detail, number, or technique involved",
    "skeptical and probing: polite pushback, pointed questions, dry wit",
    "soft-spoken and supportive: gentle reassurance, focuses on how people feel",
    "local and slangy: universe-specific in-jokes and shorthand",
    "self-deprecating: turns the topic into a personal mishap or confession",
    "newsy and analytical: detached observation, context, cause and effect",
    "poetic and sensory: image-heavy, rhythm-focused, notices small details",
    "blunt and practical: gives advice or a verdict in as few words as possible",
    "over-enthusiastic fan: repeated letters, keysmash-adjacent excitement, exclamation marks",
    "polite but confused: asks for clarification in a measured way"
)

private val GENERIC_VOICE_MARKERS = listOf(
    "authentic local voice",
    "friendly, casual",
    "casual neighborhood regular",
    "short, witty local",
    "witty local replies",
    "neighborhood regular",
    "generic personality",
    "typical local"
)

private val COMMENT_COMPARISON_STOPWORDS = setOf(
    "a", "an", "the", "this", "that", "these", "those", "is", "are", "was", "were",
    "be", "been", "being", "it", "its", "to", "of", "in", "on", "for", "with", "and",
    "or", "but", "so", "just", "really", "very", "i", "you", "we", "they", "he", "she",
    "my", "your", "our", "their", "me", "us", "them", "at", "as", "by", "from",
    "about", "like", "im", "dont", "cant", "thats", "lol", "omg", "yes", "yeah",
    "no", "not", "do", "does", "did", "have", "has", "had", "will", "would", "can",
    "could", "should", "get", "got", "go", "going", "here", "there", "what", "who",
    "how", "why", "when", "where", "all", "too", "than"
)

private val DISTINCT_COMMENT_STRUCTURES = listOf(
    "very short burst (2-6 words), no emoji",
    "one dry joke or deadpan observation",
    "warm two-sentence reaction with one specific compliment",
    "question to the author or another commenter",
    "lowercase reaction with no end punctuation",
    "mild disagreement or skeptical follow-up",
    "reply to an earlier commenter using their @username",
    "personal anecdote or confession sparked by the post",
    "universe-specific in-joke or local reference",
    "an ALL-CAPS or repeated-letter burst of excitement",
    "newsy context or factual add-on",
    "emoji-only or almost-emoji-only reaction (use at most once)"
)

internal fun isGenericVoice(description: String): Boolean {
    val clean = description.trim().lowercase()
    if (clean.isBlank() || clean.length < 35) return true
    return GENERIC_VOICE_MARKERS.any { clean.contains(it) }
}

internal fun derivedVoiceStyle(seed: String): String {
    val index = (seed.hashCode() and 0x7fffffff) % DISTINCT_VOICE_STYLES.size
    return DISTINCT_VOICE_STYLES[index]
}

internal fun distinctiveFallbackVoice(seed: String): String =
    "Specific local voice: ${derivedVoiceStyle(seed)}."

/** Lowercased word tokens used only to spot format echo between comments. */
internal fun commentComparisonWords(text: String): List<String> =
    text.lowercase()
        .replace(Regex("""@[a-z0-9._]+"""), " ")
        .replace(Regex("""https?://\S+"""), " ")
        .replace(Regex("""[^a-z0-9\s']+"""), " ")
        .replace(Regex("""[\s']+"""), " ")
        .trim()
        .split(' ')
        .filter { it.isNotBlank() }

/**
 * True when two comments are effectively the same format: identical wording,
 * the same opening phrase, or almost all the same content words. Kept fairly
 * conservative so genuinely different voices are not filtered out.
 */
internal fun commentsTooSimilar(first: String, second: String): Boolean {
    val a = commentComparisonWords(first)
    val b = commentComparisonWords(second)
    if (a.isEmpty() || b.isEmpty()) return false
    if (a == b) return true

    val shortest = minOf(a.size, b.size)
    if (shortest >= 2) {
        val openerSize = minOf(3, shortest)
        if (a.take(openerSize) == b.take(openerSize)) return true
    }

    // Same bookends + same length reads as the same template even when the
    // middle words change ("The lighting is unreal." / "The framing is unreal.").
    if (a.size == b.size && a.size <= 10 && a.first() == b.first() && a.last() == b.last()) {
        return true
    }

    // Same emoji punctuation around a similarly-sized remark is another common
    // batch-generation echo.
    val emojiA = emojiSignature(first)
    val emojiB = emojiSignature(second)
    if (emojiA.isNotEmpty() && emojiA == emojiB &&
        a.first() == b.first() && kotlin.math.abs(a.size - b.size) <= 2
    ) {
        return true
    }

    val contentA = a.filterNot { it in COMMENT_COMPARISON_STOPWORDS }.toSet()
    val contentB = b.filterNot { it in COMMENT_COMPARISON_STOPWORDS }.toSet()
    if (contentA.isEmpty() || contentB.isEmpty()) return false
    val union = contentA.union(contentB).size
    return contentA.intersect(contentB).size.toDouble() / union >= 0.75
}

private fun emojiSignature(text: String): String =
    text.filter { ch ->
        ch.code !in 32..126 && !ch.isLetterOrDigit() && !ch.isWhitespace()
    }

/**
 * Drops comments that echo an earlier comment's format. [existingTexts] covers
 * comments already on the post (top-ups) and comments already generated for
 * other posts in the same batch; [maxComments] caps the result.
 */
internal fun filterDistinctComments(
    drafts: List<GeneratedCommentDraft>,
    existingTexts: List<String> = emptyList(),
    maxComments: Int = Int.MAX_VALUE
): List<GeneratedCommentDraft> {
    if (drafts.isEmpty() || maxComments <= 0) return emptyList()
    val kept = mutableListOf<GeneratedCommentDraft>()
    val seen = existingTexts.toMutableList()
    for (draft in drafts) {
        if (kept.size >= maxComments) break
        val echoes = seen.any { commentsTooSimilar(draft.textContent, it) }
        // Compare later candidates against rejected echoes too, so a whole
        // family of "The X is unreal." comments cannot slip through.
        seen += draft.textContent
        if (echoes) continue
        kept += draft
    }
    return kept
}

/**
 * Turns a model's `{"suggestions":[...]}` response into clean, distinct
 * ready-to-post texts. Applies the same prose limits and mention rules as
 * generated feed posts, since suggestions are published by the player.
 */
internal fun parsePostSuggestionTexts(
    rawJson: String,
    characters: List<AiCharacterEntity>,
    allowedHandles: Set<String> = emptySet(),
    maxCount: Int = POST_SUGGESTION_COUNT
): List<String> {
    if (rawJson.isBlank() || maxCount <= 0) return emptyList()
    val root = runCatching { JSONObject(extractJsonObject(rawJson)) }.getOrNull() ?: return emptyList()
    val arr = root.optJSONArray("suggestions") ?: return emptyList()
    val results = mutableListOf<String>()
    for (i in 0 until arr.length()) {
        val item = arr.opt(i)
        val raw = when (item) {
            is String -> item
            is JSONObject -> item.optString("text", "").ifBlank { item.optString("textContent", "") }
            else -> ""
        }.trim()
        if (raw.isBlank() || raw == "null") continue
        val cleaned = stripNonCustomMentions(
            generatedProse(raw, MAX_POST_SENTENCES, MAX_POST_CHARS),
            characters,
            allowedHandles = allowedHandles
        )
        if (cleaned.isBlank()) continue
        if (results.any { it.equals(cleaned, ignoreCase = true) || commentsTooSimilar(it, cleaned) }) continue
        results += cleaned
        if (results.size >= maxCount) break
    }
    return results
}

internal fun commentDiversityBlock(commentCount: Int, hasExisting: Boolean = false): String {
    val structures = DISTINCT_COMMENT_STRUCTURES.shuffled()
        .take(commentCount.coerceIn(1, DISTINCT_COMMENT_STRUCTURES.size))
        .mapIndexed { index, structure -> "  ${index + 1}. $structure" }
        .joinToString("\n")
    val echoRule = if (hasExisting) {
        "The comments already on this thread show the current rhythm: deliberately break it. Do not reuse their openers, emoji, capitalization, sentence length, or punctuation."
    } else {
        "No two comments may share the same template (two \"This is X!\" reactions, two \"The X is Y\" observations, two identical emoji endings, etc.)."
    }
    val replyRule = if (commentCount >= 4) {
        "- At most one comment may open with an @mention. At least one must reply directly to an earlier commenter by @username; the rest should react to the post itself."
    } else {
        "- Do not have both comments open with an @mention or share the same sentence shape."
    }
    // Built line-by-line (not a raw string + trimIndent): a multiline
    // interpolation inside trimIndent() defeats the common-indent trim and
    // leaves the first numbered line indented while the rest are not.
    return buildString {
        appendLine("COMMENT DIVERSITY (CRITICAL: accounts must not all sound like one predictable AI):")
        appendLine("- Each account comments in its own established voice. Never borrow another account's words, cadence, slang, punctuation, or emoji habits.")
        appendLine("- Assign one of these structures to each comment; use each at most once and vary them:")
        appendLine(structures)
        appendLine("- $echoRule")
        appendLine("- Do not start more than one comment with the same word or phrase. Mix lengths: at least one very short burst, at least one one-sentence remark, and no more than one or two two-sentence comments.")
        append(replyRule)
    }
}

internal fun newAccountVoiceBlock(): String = """
    NEW-ACCOUNT VOICE RULES (critical):
    - Every `newAccount` is a specific person, not a generic archetype. Its `loreDescription` (the account's Description: who they are, their personality and speaking voice, backstory, and appearance) must include a concrete speaking style: typical sentence length, formality, favorite words/slang, emoji/punctuation habits, and 1-2 specific obsessions.
    - Never reuse another account's description, bio template, verbal tic, or opener style. Generic lines such as "friendly local", "casual neighborhood regular", or "authentic universe voice" are forbidden.
    - New accounts in the same response must sound unmistakably different from each other when read side by side.
""".trimIndent()

/**
 * Extra prompt line forcing the event genre, or "" for
 * [EventCategory.RANDOM] (which must keep the original prompt).
 */
internal fun eventCategoryPromptLine(category: EventCategory): String =
    category.promptDirective?.let { directive ->
        "- The event MUST be a ${category.label.uppercase()} event: $directive. " +
            "Keep the title, description, involvedNote, and all 3 options inside that genre."
    }.orEmpty()

class SocialAiService(
    private val beaverApiKeyProvider: suspend () -> String,
    private val hordeApiKeyProvider: suspend () -> String,
    // Invoked (and awaited) when a BeaverNet key-usage issue must pause generation
    // until the user re-checks/resets their key in the UI. See BeaverNetClient.
    private val keyIssuePauseHandler: suspend (String) -> Unit = {}
) {

    private val beaverNetClient = BeaverNetClient(beaverApiKeyProvider, keyIssuePauseHandler)
    private val aiHordeClient = AiHordeClient(hordeApiKeyProvider)

    /**
     * Runs one JSON-producing BeaverNet request through the model fallback chain.
     * [imageBitmap] is only ever passed when generating comments that respond to
     * the specific post carrying that image; it is never attached to unrelated
     * generations (feed pulses, events, DMs, titles).
     */
    private suspend fun generateJsonText(
        prompt: String,
        jsonHint: String,
        maxTokens: Int,
        imageBitmap: Bitmap? = null
    ): String = beaverNetClient.completeJson(
        system = "You are a structured-data generator for a social-media simulation app. " +
            "Respond with ONLY a single valid JSON object matching this shape: $jsonHint " +
            "Do not add markdown fences, explanations, or fields outside the shape " +
            "(except explicitly optional ones described in the request). " +
            PROSE_STYLE_RULE,
        userPrompt = "$prompt\n\n$PROSE_STYLE_RULE",
        imageBitmap = imageBitmap,
        maxTokens = maxTokens
    )

    private suspend fun streamChatReply(
        messages: List<BeaverChatMessage>,
        onPartialText: (String) -> Unit
    ): String = beaverNetClient.streamChat(messages, onPartialText)

    private fun parseAutoAccount(obj: JSONObject?): AutoAccountSpec? {
        if (obj == null) return null
        val name = softenDashes(obj.optString("name", "").trim())
        if (name.isBlank() || name == "null") return null
        val username = obj.optString("username", "").trim()
            .removePrefix("@")
            .lowercase()
            .replace(Regex("[^a-z0-9._]"), "")
            .ifBlank { name.lowercase().replace(Regex("[^a-z0-9]"), "").take(16).ifBlank { "member" } }
        val bio = softenDashes(obj.optString("bio", "").trim().takeIf { it != "null" }.orEmpty())
        // The Description carries personality/voice now. Accept the legacy
        // `personalityPrompt` key too and merge it in, in case a model still
        // emits the old shape.
        val rawDescription = listOf(
            softenDashes(obj.optString("loreDescription", "").trim()),
            softenDashes(obj.optString("personalityPrompt", "").trim())
        )
            .filter { it.isNotBlank() && it != "null" }
            .distinct()
            .joinToString(" ")
        // A generic voice is what makes a whole crowd of accounts sound like one
        // person. Replace it with a stable, specific speech style derived from
        // this account's identity so newly created accounts stay distinct.
        val description = if (isGenericVoice(rawDescription)) {
            distinctiveFallbackVoice("$name|$username")
        } else {
            rawDescription
        }
        val isNews = obj.optBoolean("isNewsOutlet", false)
        return AutoAccountSpec(
            name = name,
            username = username,
            bio = bio,
            loreDescription = description,
            isNewsOutlet = isNews
        )
    }

    // --- Voice & comment diversity ------------------------------------------------

    /**
     * Problems this guards against:
     *  - New accounts arriving with interchangeable "friendly local" descriptions.
     *  - One commenter's format bleeding into every comment below it in a batch.
     *
     * The prompt rules below demand distinct voices; the helpers are the
     * deterministic backstop. A style card is stable for a given account, so an
     * account keeps the same speech pattern across posts and sessions. The
     * Description is the single source for personality/voice and backstory, so
     * prompts receive it once, as `description=`.
     */
    private fun descriptionDescriptor(c: AiCharacterEntity): String {
        val base = c.loreDescription.trim()
        if (base.isBlank()) {
            return softenDashes(distinctiveFallbackVoice(c.id + c.username))
        }
        // Never rewrite a user-authored description; only fill in vague
        // model-generated ones. The stored value is untouched either way:
        // softening only affects this prompt-side copy, so legacy accounts
        // (created before generated prose was de-dashed) stop re-teaching
        // the em dash habit.
        if (c.isUserCreated || !isGenericVoice(base)) return softenDashes(base)
        return softenDashes("$base Natural speech style: ${derivedVoiceStyle(c.id + c.username)}.")
    }

    private fun commentVarietyDirective(commentCount: Int, hasExisting: Boolean = false): String =
        commentDiversityBlock(commentCount, hasExisting)

    private fun newAccountVoiceDirective(): String = newAccountVoiceBlock()

    private fun parseCommentDraft(
        item: JSONObject,
        validIds: Set<String>
    ): GeneratedCommentDraft? {
        val text = generatedProse(
            item.optString("textContent", ""),
            MAX_COMMENT_SENTENCES,
            MAX_COMMENT_CHARS
        )
        if (text.isBlank() || text == "null") return null
        val rawId = item.optString("characterId", "").trim()
            .takeIf { it.isNotBlank() && it != "null" && it in validIds }
        val autoSpec = if (rawId == null) parseAutoAccount(item.optJSONObject("newAccount")) else null
        if (rawId == null && autoSpec == null) return null
        return GeneratedCommentDraft(
            characterId = rawId,
            autoAccount = autoSpec,
            textContent = text
        )
    }

    private fun formatUniverseBlock(universeDescription: String): String {
        return universeDescription.trim().ifBlank { DEFAULT_UNIVERSE_DESCRIPTION }
    }

    private fun relationshipDescriptor(c: AiCharacterEntity): String {
        if (!c.isUserCreated) return ""
        val signed = if (c.relationshipScore > 0) "+${c.relationshipScore}" else "${c.relationshipScore}"
        return ", relationshipWithUser=\"${promptField(softenDashes(c.relationshipTitle))}\" (score=$signed/100)"
    }

    private fun loreDescriptor(lore: String): String {
        val clean = lore.trim()
        if (clean.isBlank()) return ""
        return ", backgroundDescription=\"${clean.replace("\"", "'")}\""
    }

    private fun playerLoreSuffix(userProfile: UserProfileEntity): String {
        val clean = userProfile.loreDescription.trim()
        if (clean.isBlank()) return ""
        return ", backgroundDescription (origin, abilities, appearance)=\"${clean.replace("\"", "'")}\""
    }

    private fun extractMentionHandles(text: String): List<String> {
        return MENTION_HANDLE_REGEX
            .findAll(text)
            // Trailing sentence punctuation ("@alice.") is not part of the
            // handle; other mention helpers already trim it.
            .map { it.groupValues[1].trimEnd('.') }
            .distinctBy { it.lowercase() }
            .toList()
    }

    /** Makes free text safe to interpolate inside a quoted prompt field:
     *  a newline or a quote in a bio/title would otherwise break the field
     *  delimiters (or fabricate id="..."-shaped text). */
    private fun promptField(value: String): String =
        value.replace("\r", " ").replace("\n", " ").replace("\"", "'")

    suspend fun generateFeedPulse(
        userProfile: UserProfileEntity,
        eligibleCharacters: List<AiCharacterEntity>,
        memory: AiMemory,
        photoGenMode: PhotoGenMode = PhotoGenMode.BALANCED
    ): List<GeneratedPostDraft> =
        generatePosts(userProfile, eligibleCharacters, memory, photoGenMode, null)

    suspend fun regeneratePost(
        userProfile: UserProfileEntity,
        eligibleCharacters: List<AiCharacterEntity>,
        memory: AiMemory,
        photoGenMode: PhotoGenMode,
        original: SocialPostEntity,
        pinnedTag: String?
    ): GeneratedPostDraft {
        val draft = generatePosts(userProfile, eligibleCharacters, memory, photoGenMode, original, pinnedTag)
            .firstOrNull { it.characterId == original.authorId &&
                !it.textContent.equals(original.textContent.trim(), ignoreCase = true) }
            ?: error("No fresh post returned for this author. Try again.")
        return draft.copy(trendingTag = pinnedTag ?: draft.trendingTag)
    }

    private suspend fun generatePosts(
        userProfile: UserProfileEntity,
        eligibleCharacters: List<AiCharacterEntity>,
        memory: AiMemory,
        photoGenMode: PhotoGenMode,
        original: SocialPostEntity?,
        pinnedTag: String? = null
    ): List<GeneratedPostDraft> {
        val universe = formatUniverseBlock(userProfile.universeDescription)
        val mainCast = eligibleCharacters.filter { !it.isAutoGenerated && !it.isNewsAccount }
        val newsOutlets = eligibleCharacters.filter { it.isNewsAccount }
        val autoRegulars = eligibleCharacters.filter { it.isAutoGenerated && !it.isNewsAccount }
        val memoryBlock = memory.renderPublic(AiMemoryBudget.STANDARD, excludePostId = original?.id)

        val castSummary = buildString {
            if (mainCast.isNotEmpty()) {
                appendLine("USER-MADE / MAIN CAST (aim for 6 to 12 comments on their posts):")
                mainCast.forEach { c ->
                    val tag = if (c.isUserCreated) "USER-CREATED" else "Starter Cast"
                    appendLine("- [$tag] id=\"${c.id}\", name=\"${promptField(c.name)}\", username=\"@${c.username}\", bio=\"${promptField(c.bio)}\", description=\"${descriptionDescriptor(c)}\"${relationshipDescriptor(c)}")
                }
            } else {
                appendLine("USER-MADE / MAIN CAST: (None yet)")
            }
            if (newsOutlets.isNotEmpty()) {
                appendLine("NEWS ACCOUNTS (post realistic universe & timeline news; aim for 6 to 12 comments):")
                newsOutlets.forEach { c ->
                    appendLine("- id=\"${c.id}\", name=\"${promptField(c.name)}\", username=\"@${c.username}\", bio=\"${promptField(c.bio)}\", description=\"${descriptionDescriptor(c)}\"")
                }
            } else if (original == null) {
                appendLine("NEWS ACCOUNTS: (None yet. Create a realistic news outlet with newAccount + isNewsOutlet=true!)")
            }
            if (autoRegulars.isNotEmpty()) {
                appendLine("RECURRING COMMUNITY ACCOUNTS (auto-generated locals; aim for 2 to 5 comments on their posts):")
                autoRegulars.forEach { c ->
                    appendLine("- id=\"${c.id}\", name=\"${promptField(c.name)}\", username=\"@${c.username}\", bio=\"${promptField(c.bio)}\", description=\"${descriptionDescriptor(c)}\"")
                }
            }
        }.trimEnd()

        val postRequest = if (original == null) {
            """
            Generate 2 or 3 fresh, varied posts strictly grounded in the UNIVERSE DESCRIPTION:
              1. Include at least 1 realistic NEWS post from a News Account: either pick a matching existing NEWS ACCOUNT via characterId, OR (especially if none match the universe yet) invent a realistic universe news outlet via newAccount with `isNewsOutlet = true` (e.g., local paper, cultural wire, city bulletin, tech/colony desk). The news post must read like a brief real journalism/breaking dispatch (2 to 4 short sentences; see LENGTH LIMITS below) referencing BOTH the UNIVERSE DESCRIPTION and happenings/trends from TIMELINE MEMORY.
              2. Include 1 post from a USER-MADE / MAIN CAST account (if any exist) OR another account.
              3. Include 1 post from a brand-new auto-generated community account (`newAccount` with `isNewsOutlet = false`) or recurring community account.
            """.trimIndent()
        } else {
            val author = eligibleCharacters.first { it.id == original.authorId }
            val format = if (author.isNewsAccount) "a brief news dispatch" else "a post in this account's voice"
            val topic = pinnedTag?.let { "Choose a fresh angle on #${promptField(it)}." }
                ?: "Choose a different topic."
            "Generate exactly ONE new post, $format by @${author.username} " +
                "with characterId=${author.id} and newAccount=null for day ${original.dayIndex}. " +
                "$topic Include fresh comments. Avoid repeating this discarded draft: " +
                promptField(original.textContent)
        }

        val prompt = """
            You are simulating a lively, realistic social media feed (blend of Status and Aspect) set in the universe described below.
            Active user: ${userProfile.name} (@${userProfile.username}, bio: "${userProfile.bio}"${playerLoreSuffix(userProfile)}).
            
            UNIVERSE DESCRIPTION:
            $universe
            
            EXISTING ACCOUNTS:
            $castSummary
            
            LONG-TERM MEMORY (established canon; respect relationships, past events, and prior posts):
            $memoryBlock
            
            INSTRUCTIONS:
            - $postRequest
            - LENGTH LIMITS (strict; always follow; shorter is better):
              * Each post `textContent`: **2 to 4 SHORT sentences** (aim for 2-3; NEVER more than 4). Even news posts are a brief dispatch, not a full article with extra scenes, quotes, or background.
              * Each comment `textContent`: **1 to 2 SHORT sentences** (aim for 1; NEVER more than 2). A quick reaction, not a paragraph.
            - POST VOICE DIVERSITY (strict): every post must sound unmistakably like its author's own voice: different rhythm, vocabulary, punctuation, and emoji habits. Never reuse another account's post template, opener, or sentence shape. MEMORY IS CONTEXT, NOT A STYLE TEMPLATE: do not copy phrasing or formatting from LONG-TERM MEMORY.
            - COMMENT COUNTS PER POST (IMPORTANT; follow closely):
              * If the post author is USER-MADE / MAIN CAST or a NEWS ACCOUNT -> include **6 to 12** distinct, natural comments in `comments`.
              * If the post author is an AUTO-GENERATED COMMUNITY ACCOUNT -> include **2 to 5** distinct, natural comments in `comments`.
              * Mix commenters across Main Cast, Recurring Community accounts, and brand-new auto-generated universe commenters (`newAccount` with `isNewsOutlet = false`).
            ${commentVarietyDirective(commentCount = 12)}
            ${newAccountVoiceDirective()}
            - Keep posts and comments authentic and grounded in the universe, never robotic or meta.
            - ACCOUNT MENTIONS (@handle) IN POSTS: In POST text, accounts may only `@mention` USER-CREATED accounts or the active user (`@${userProfile.username}`) using their exact `@username` handle. NEVER `@mention` or name a Starter Cast, News, or Community account in post text, even when such an account authored the post. (Any account above may still AUTHOR posts and COMMENTS; this restriction is only about mentions inside post text.)
              * Posts can shout out, call out, question, or quote only a USER-CREATED account or the active user by `@username`.
              * Comments are unrestricted: comments can `@mention` the post author, `@mention` another commenter on the same post to reply to them, or tag another `@username` from EXISTING ACCOUNTS. Use comment mentions organically where social banter makes sense, but do not put the same @mention at the start of every comment.
            - Set visualSuitabilityScore (0-100): high (70-95) for visual scenes or news events with clear imagery; low (10-35) for pure text opinions.
            - Whenever visualSuitabilityScore >= 40, provide a vivid photoScenePrompt grounded in the UNIVERSE DESCRIPTION.
        """.trimIndent()

        val jsonText = generateJsonText(
            prompt = prompt,
            jsonHint = """{"posts":[{"characterId":string|null,"newAccount":{"name":string,"username":string,"bio":string,"loreDescription":string,"isNewsOutlet":boolean (optional)}|null,"textContent":string,"trendingTag":string|null,"visualSuitabilityScore":integer,"photoScenePrompt":string|null,"comments":[{"characterId":string|null,"newAccount":object|null,"textContent":string}]}]}""",
            maxTokens = 8192
        )

        if (jsonText.isBlank()) {
            throw IllegalStateException("Model returned an empty response while generating feed posts.")
        }

        val root = JSONObject(jsonText)
        val postsArr = root.optJSONArray("posts")
            ?: throw IllegalStateException(
                "Model returned an unusable shape (no posts array) while generating feed posts."
            )
        val validIds = eligibleCharacters.map { it.id }.toSet()
        val results = mutableListOf<GeneratedPostDraft>()
        // Cross-post guard: one pulse should not repeat the same comment format
        // on every post either.
        val usedCommentTexts = mutableListOf<String>()

        for (i in 0 until postsArr.length()) {
            // Skip malformed elements instead of throwing away every good
            // post that was parsed before (and after) this one.
            val item = postsArr.optJSONObject(i) ?: continue
            val rawId = item.optString("characterId", "").trim()
                .takeIf { it.isNotBlank() && it != "null" && it in validIds }
            val autoSpec = if (rawId == null) parseAutoAccount(item.optJSONObject("newAccount")) else null
            // If neither resolves, skip: never re-attribute the text to a
            // random account (it was written for someone else).
            val resolvedId = rawId
            if (resolvedId == null && autoSpec == null) continue

            val text = stripNonCustomMentions(
                generatedProse(
                    item.optString("textContent", ""),
                    MAX_POST_SENTENCES,
                    MAX_POST_CHARS
                ),
                eligibleCharacters,
                allowedHandles = setOf(userProfile.username)
            )
            if (text.isBlank()) continue

            val tag = item.optString("trendingTag", "").trim()
                .removePrefix("#")
                .replace(Regex("[–—―]"), "")
                .takeIf { it.isNotBlank() && it != "null" }
            val score = item.optInt("visualSuitabilityScore", 0).coerceIn(0, 100)
            val scene = item.optString("photoScenePrompt", "").trim()
                .takeIf { it.isNotBlank() && it != "null" }

            val triggerPhoto = if (scene != null) {
                when (photoGenMode) {
                    PhotoGenMode.TEXT_ONLY -> false
                    PhotoGenMode.FREQUENT -> score >= 40 && Random.nextFloat() < 0.90f
                    PhotoGenMode.BALANCED -> when {
                        score >= 70 -> Random.nextFloat() < 0.72f
                        score >= 45 -> Random.nextFloat() < 0.35f
                        else -> false
                    }
                }
            } else {
                false
            }

            val commentsArr = item.optJSONArray("comments")
            val parsedComments = mutableListOf<GeneratedCommentDraft>()
            if (commentsArr != null) {
                for (cIdx in 0 until commentsArr.length()) {
                    val commentObj = commentsArr.optJSONObject(cIdx) ?: continue
                    parseCommentDraft(commentObj, validIds)?.let {
                        parsedComments.add(it)
                    }
                }
            }
            // Drop echo comments (same wording/opening/template as a neighbor or
            // an earlier post in this pulse) before they ever reach the feed.
            val distinctComments = filterDistinctComments(
                drafts = parsedComments,
                existingTexts = usedCommentTexts,
                maxComments = 12
            )
            usedCommentTexts += distinctComments.map { it.textContent }

            results.add(
                GeneratedPostDraft(
                    characterId = resolvedId,
                    autoAccount = autoSpec,
                    textContent = text,
                    trendingTag = tag,
                    shouldGeneratePhoto = triggerPhoto,
                    photoScenePrompt = if (triggerPhoto) scene else null,
                    initialComments = distinctComments
                )
            )
        }
        return results
    }

    suspend fun generatePostSuggestions(
        userProfile: UserProfileEntity,
        characters: List<AiCharacterEntity>,
        memory: AiMemory,
        dayIndex: Int,
        previousSuggestions: List<String> = emptyList()
    ): List<String> {
        val universe = formatUniverseBlock(userProfile.universeDescription)
        val activeCharacters = characters.filter {
            (!it.isAutoGenerated && !it.isNewsAccount) || it.isRetained
        }
        val castSummary = if (activeCharacters.isEmpty()) {
            "(No other accounts yet.)"
        } else {
            activeCharacters.joinToString("\n") { c ->
                val kind = when {
                    c.isUserCreated -> "USER-CREATED"
                    c.isNewsAccount -> "News Account"
                    c.isAutoGenerated -> "Community Regular"
                    else -> "Starter Cast"
                }
                "- [$kind] ${c.name} (@${c.username}): ${softenDashes(c.bio).take(120)}" +
                    " | voice=${descriptionDescriptor(c).take(150)}${relationshipDescriptor(c)}"
            }
        }
        val memoryBlock = memory.renderPublic(AiMemoryBudget.STANDARD)
        val previousBlock = if (previousSuggestions.isNotEmpty()) {
            "\nPREVIOUS SUGGESTIONS (replace them with entirely new ideas; do not reuse their wording, topic, or opening):\n" +
                previousSuggestions.joinToString("\n") { "- \"${it.take(MAX_POST_CHARS)}\"" }
        } else {
            ""
        }

        val prompt = """
            UNIVERSE DESCRIPTION:
            $universe
            
            ACTIVE USER (write posts as this person, in their own first-person voice):
            - Name: ${userProfile.name} (@${userProfile.username})
            - Bio: "${softenDashes(userProfile.bio)}"${playerLoreSuffix(userProfile)}
            
            CURRENT SIMULATION DAY: Day $dayIndex
            
            KNOWN ACCOUNTS IN THIS UNIVERSE:
            $castSummary
            
            LONG-TERM MEMORY (established canon, recent events, relationships, and timeline posts):
            $memoryBlock
            
            INSTRUCTIONS:
            - Generate exactly $POST_SUGGESTION_COUNT ready-to-post post suggestions for ${userProfile.name} to publish on their own feed.
            - Ground them in the UNIVERSE DESCRIPTION, the active user's profile/background, the known accounts, and what is happening around Day $dayIndex in LONG-TERM MEMORY (reference recent events, posts, or relationships when natural).
            - Make the 3 options clearly different from each other:
              1. A personal update or small observation about the user's day.
              2. A question, hot take, or playful prompt that could spark replies.
              3. A shout-out, plan, or thought tied to the universe and its community.
            - Each suggestion is the exact post text the user would publish: first person, natural social-media voice, 1 to 3 short sentences, at most $MAX_POST_CHARS characters. No labels, no numbering, no surrounding quotation marks, no hashtags, never mention AI, prompts, or suggestions.
            - MENTIONS: In the post text, only @mention USER-CREATED accounts or the active user (@${userProfile.username}) using exact handles. NEVER @mention or name Starter Cast, News, or Community accounts in the post text.
            $previousBlock
        """.trimIndent()

        val jsonText = generateJsonText(
            prompt = prompt,
            jsonHint = """{"suggestions":[string,string,string]}""",
            maxTokens = 1024
        )
        if (jsonText.isBlank()) {
            throw IllegalStateException("Model returned an empty response while generating post suggestions.")
        }
        val suggestions = parsePostSuggestionTexts(
            rawJson = jsonText,
            characters = characters,
            allowedHandles = setOf(userProfile.username)
        )
        if (suggestions.size < POST_SUGGESTION_COUNT) {
            throw IllegalStateException(
                "Model returned fewer than $POST_SUGGESTION_COUNT usable post suggestions."
            )
        }
        return suggestions.take(POST_SUGGESTION_COUNT)
    }

    suspend fun generatePostReactions(
        userProfile: UserProfileEntity,
        eligibleCharacters: List<AiCharacterEntity>,
        memory: AiMemory,
        postAuthorName: String,
        postAuthorHandle: String,
        post: SocialPostEntity,
        postBitmap: Bitmap?,
        minComments: Int = 6,
        maxComments: Int = 12,
        existingCommentTexts: List<String> = emptyList()
    ): GeneratedReactionBatch {
        val universe = formatUniverseBlock(userProfile.universeDescription)
        val memoryBlock = memory.renderPublic(
            budget = AiMemoryBudget.STANDARD,
            excludePostId = post.id
        )
        val castSummary = if (eligibleCharacters.isEmpty()) {
            "(No existing accounts. Invent brand-new universe commenters via newAccount with isNewsOutlet=false.)"
        } else {
            eligibleCharacters.joinToString("\n") { c ->
                val kind = when {
                    c.isUserCreated -> "USER-CREATED"
                    c.isNewsAccount -> "News Account"
                    c.isAutoGenerated -> "Community Regular"
                    else -> "Starter Cast"
                }
                "- [$kind] id=\"${c.id}\", name=\"${c.name}\", username=\"@${c.username}\", bio=\"${c.bio}\", description=\"${descriptionDescriptor(c)}\"${relationshipDescriptor(c)}"
            }
        }
        val userCreatedList = eligibleCharacters.filter { it.isUserCreated }
        val userCreatedSummary = if (userCreatedList.isEmpty()) {
            "(None. Return an empty `relationshipImpacts` array.)"
        } else {
            userCreatedList.joinToString("\n") { c ->
                "- id=\"${c.id}\", name=\"${c.name}\" (@${c.username}), currentScore=${c.relationshipScore}/100, currentTitle=\"${c.relationshipTitle}\"${loreDescriptor(c.loreDescription)}"
            }
        }
        val existingBlock = if (existingCommentTexts.isEmpty()) {
            ""
        } else {
            "\nALREADY POSTED COMMENTS (these show the echo pattern to avoid: do NOT repeat their wording, opener, punctuation, emoji, or sentence shape; add clearly different voices):\n" +
                existingCommentTexts.joinToString("\n") { "- \"$it\"" }
        }

        val mentionedInPost = extractMentionHandles(post.textContent)
            .mapNotNull { h -> eligibleCharacters.find { it.username.equals(h, ignoreCase = true) } }
        val mentionedPostBlock = if (mentionedInPost.isEmpty()) {
            ""
        } else {
            "\nACCOUNTS EXPLICITLY @MENTIONED IN THIS POST (prioritize having them respond!):\n" +
                mentionedInPost.joinToString("\n") { c ->
                    "- ${c.name} (@${c.username}, id=\"${c.id}\"${relationshipDescriptor(c)})"
                }
        }

        val promptText = """
            UNIVERSE DESCRIPTION:
            $universe
            
            Active player: ${userProfile.name} (@${userProfile.username}, bio: "${userProfile.bio}"${playerLoreSuffix(userProfile)}).
            
            LONG-TERM MEMORY (established canon; reactions must fit these relationships and past events):
            $memoryBlock
            
            EXISTING ACCOUNTS:
            $castSummary
            
            USER-CREATED ACCOUNTS FOR RELATIONSHIP TRACKING:
            $userCreatedSummary
            
            THIS POST:
            $postAuthorName (@$postAuthorHandle) posted on the social feed:
            "${post.textContent}"
            ${if (postBitmap != null) "They also attached the photo shown above. React naturally to what is visible in the photo too." else ""}
            $mentionedPostBlock
            $existingBlock
            
            Generate between $minComments and $maxComments authentic, distinct comments from accounts who fit the UNIVERSE DESCRIPTION, plus a realistic like count (10 to 90).
            - LENGTH LIMIT (strict): each comment `textContent` is **1 to 2 SHORT sentences** (aim for 1; never more than 2). A quick reaction, not a paragraph.
            ${commentVarietyDirective(commentCount = maxComments, hasExisting = existingCommentTexts.isNotEmpty())}
            ${newAccountVoiceDirective()}
            - IMPORTANT: Whenever a USER-CREATED account comments or reacts, match their tone directly to their `relationshipWithUser` title and `-100..+100` score (warm/supportive if positive, skeptical/guarded near 0 or conflicted titles like "Disliked Friend", sharp/hostile if negative).
            - ACCOUNT-TO-ACCOUNT MENTIONS: Commenters may naturally `@mention` the post author (`@$postAuthorHandle`), other commenters in ALREADY POSTED COMMENTS, each other, or other accounts from EXISTING ACCOUNTS using their exact `@username` handle (e.g., agreeing, teasing, calling someone in, or replying directly to another commenter). Do not have most comments open with the same @mention.
            - Mix existing accounts (using exact characterId) AND brand-new auto-generated universe accounts (set characterId to null and populate newAccount with isNewsOutlet=false). MEMORY IS CONTEXT, NOT A STYLE TEMPLATE: never copy phrasing or formatting from LONG-TERM MEMORY or ALREADY POSTED COMMENTS.
            - Also populate `resultSummary` (1-2 SHORT sentences describing how the feed responded), `impactSummary` (1-2 SHORT sentences on the impact on the user's standing/timeline mood, under 240 chars). In `resultSummary`, `impactSummary`, and relationship `thought`/`newTitle` fields, NEVER `@mention` or name a Starter Cast, News, or Community account (comments themselves are unrestricted).
            - For `relationshipImpacts`: ONLY include accounts from USER-CREATED ACCOUNTS above that were genuinely impacted by this post (including any USER-CREATED account `@mentioned` by the player; empty array if none exist or none were impacted). Provide `characterId`, `scoreDelta` (-25 to +25), a fresh random `newTitle` (e.g. "Disliked Friend", "Loyal Cheerleader", "Annoyed Rival"), `sentiment`, and `thought` (1-2 SHORT sentences).
        """.trimIndent()

        // The post's image is attached only here, for comments reacting to that exact post.
        val jsonText = generateJsonText(
            prompt = promptText,
            jsonHint = """{"comments":[{"characterId":string|null,"newAccount":{"name":string,"username":string,"bio":string,"loreDescription":string,"isNewsOutlet":boolean (optional)}|null,"textContent":string}],"extraLikes":integer,"resultSummary":string,"impactSummary":string,"relationshipImpacts":[{"characterId":string,"scoreDelta":integer,"newTitle":string,"sentiment":string,"thought":string}]}""",
            maxTokens = 4096,
            imageBitmap = postBitmap
        )

        if (jsonText.isBlank()) {
            throw IllegalStateException("Model returned an empty response while generating reactions.")
        }

        val root = JSONObject(jsonText)
        val extraLikes = root.optInt("extraLikes", 18).coerceIn(3, 120)
        val commentsArr = root.optJSONArray("comments")
            ?: throw IllegalStateException(
                "Model returned an unusable shape (no comments array) while generating reactions."
            )
        val validIds = eligibleCharacters.map { it.id }.toSet()
        val userCreatedIds = userCreatedList.map { it.id }.toSet()
        val comments = mutableListOf<GeneratedCommentDraft>()

        for (i in 0 until commentsArr.length()) {
            val commentObj = commentsArr.optJSONObject(i) ?: continue
            parseCommentDraft(commentObj, validIds)?.let {
                comments.add(it)
            }
        }
        val distinctComments = filterDistinctComments(
            drafts = comments,
            existingTexts = existingCommentTexts,
            maxComments = maxComments
        )
        val resultSummary = stripNonCustomMentions(
            generatedProse(
                root.optString("resultSummary", ""),
                MAX_SUMMARY_SENTENCES,
                MAX_SUMMARY_CHARS
            ),
            eligibleCharacters,
            allowedHandles = setOf(userProfile.username)
        )
        val impactSummary = stripNonCustomMentions(
            generatedProse(
                root.optString("impactSummary", ""),
                MAX_SUMMARY_SENTENCES,
                MAX_SUMMARY_CHARS
            ),
            eligibleCharacters,
            allowedHandles = setOf(userProfile.username)
        )
        val impacts = parseRelationshipImpacts(root.optJSONArray("relationshipImpacts"), userCreatedIds)
            .map { impact ->
                impact.copy(
                    thought = stripNonCustomMentions(
                        impact.thought,
                        eligibleCharacters,
                        allowedHandles = setOf(userProfile.username)
                    ),
                    newTitle = stripNonCustomMentions(
                        impact.newTitle,
                        eligibleCharacters,
                        allowedHandles = setOf(userProfile.username)
                    )
                )
            }
        return GeneratedReactionBatch(
            extraLikes = extraLikes,
            comments = distinctComments,
            resultSummary = resultSummary,
            impactSummary = impactSummary,
            relationshipImpacts = impacts
        )
    }

    private fun parseRelationshipImpacts(
        arr: org.json.JSONArray?,
        userCreatedIds: Set<String>
    ): List<RelationshipImpact> {
        if (arr == null || userCreatedIds.isEmpty()) return emptyList()
        val seenIds = mutableSetOf<String>()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val charId = obj.optString("characterId", "").trim()
                if (charId.isBlank() || charId !in userCreatedIds || charId in seenIds) continue
                val rawThought = obj.optString("thought", "").trim()
                // Validate BEFORE claiming the dedup slot: an empty first impact
                // must not make a later valid one for the same character drop.
                if (rawThought.isBlank() || rawThought == "null") continue
                seenIds.add(charId)
                val thought = generatedProse(
                    rawThought,
                    MAX_SUMMARY_SENTENCES,
                    MAX_SUMMARY_CHARS
                )
                val delta = obj.optInt("scoreDelta", 0).coerceIn(-35, 35)
                val newTitle = softenDashes(obj.optString("newTitle", "").trim().takeIf { it != "null" }.orEmpty())
                val sentiment = softenDashes(obj.optString("sentiment", "Impacted").trim())
                    .takeIf { it.isNotBlank() && it != "null" } ?: "Impacted"
                add(
                    RelationshipImpact(
                        characterId = charId,
                        scoreDelta = delta,
                        newTitle = newTitle,
                        sentiment = sentiment,
                        thought = thought
                    )
                )
            }
        }
    }

    suspend fun generateRandomEvent(
        userProfile: UserProfileEntity,
        eligibleCharacters: List<AiCharacterEntity>,
        memory: AiMemory,
        eventCategory: EventCategory = EventCategory.RANDOM
    ): RandomEventDraft {
        val universe = formatUniverseBlock(userProfile.universeDescription)
        val memoryBlock = memory.renderPublic(AiMemoryBudget.DEEP)
        val accountList = eligibleCharacters.filter { it.isUserCreated }.take(16).joinToString("\n") { c ->
            "- [USER-CREATED] ${c.name} (@${c.username}): ${c.bio}${loreDescriptor(c.loreDescription)}"
        }.ifBlank { "(No custom accounts yet. Center the event on the active user, the universe, and named places/groups rather than specific accounts)" }

        // RANDOM contributes nothing, keeping the prompt identical to the
        // pre-picker behavior.
        val categoryRequirement = eventCategoryPromptLine(eventCategory)
            .takeIf { it.isNotBlank() }
            ?.let { "\n$it" }
            .orEmpty()

        val prompt = """
            Generate a fresh, unexpected random social/world EVENT for the user inside this universe.
            Active user: ${userProfile.name} (@${userProfile.username}, bio: "${userProfile.bio}"${playerLoreSuffix(userProfile)}).
            
            UNIVERSE DESCRIPTION:
            $universe
            
            KEY ACCOUNTS IN UNIVERSE:
            $accountList
            
            LONG-TERM MEMORY (all canon so far; build on it, and do NOT repeat any event already listed):
            $memoryBlock
            
            REQUIREMENTS:
            - Create 1 compelling random event that feels natural and exciting for this specific universe, weaving in player/character origins, abilities, or appearance from their backgroundDescription where relevant:
              * `title`: one short phrase.
              * `description`: **3 to 5 sentences total** (aim for 4; NEVER more than 5). Vivid but tight: the setup, what just changed / the twist, and why it matters now. No extra backstory paragraphs or scene-setting padding.
              * `involvedNote`: at most 1 short sentence naming who or what is involved (or empty if none).
            - Only name or `@mention` USER-CREATED accounts or the active user in `title`, `description`, `involvedNote`, and `options`: NEVER name or `@mention` a Starter Cast, News, or Community account.
            - Continue established storylines where it feels natural, and escalate consequences of past player choices instead of ignoring them.$categoryRequirement
            - Provide **exactly 3** distinct `options` representing meaningfully different ways ${userProfile.name} can respond. Each option: `title` one short phrase; `description` **1 to 3 SHORT sentences** (aim for 1-2) saying what the player does and its immediate hook. Do NOT narrate the outcome (that comes after they choose); `toneHint` a word or two.
            - Keep everything tight, vivid, and grounded in the universe. Brevity is strict: when in doubt, cut a sentence rather than add one.
        """.trimIndent()

        val jsonText = generateJsonText(
            prompt = prompt,
            jsonHint = """{"title":string,"description":string,"involvedNote":string,"options":[{"title":string,"description":string,"toneHint":string}]}""",
            maxTokens = 2048
        )

        if (jsonText.isBlank()) {
            throw IllegalStateException("Model returned an empty response while generating an event.")
        }

        val root = JSONObject(jsonText)
        val allowedHandles = setOf(userProfile.username)
        val title = stripNonCustomMentions(
            softenDashes(root.optString("title", "Unexpected Twist").trim().ifBlank { "Unexpected Twist" }),
            eligibleCharacters,
            allowedHandles = allowedHandles
        ).ifBlank { "Unexpected Twist" }
        val description = stripNonCustomMentions(
            generatedProse(
                root.optString("description", ""),
                MAX_EVENT_DESCRIPTION_SENTENCES,
                MAX_EVENT_DESCRIPTION_CHARS
            ),
            eligibleCharacters,
            allowedHandles = allowedHandles,
            dropMentionSentences = true
        )
        val rawInvolvedNote = generatedProse(
            root.optString("involvedNote", "").trim().takeIf { it != "null" }.orEmpty(),
            MAX_SUMMARY_SENTENCES,
            MAX_EVENT_NOTE_CHARS
        )
        val involvedNote = if (containsNonCustomMention(rawInvolvedNote, eligibleCharacters, allowedHandles)) {
            ""
        } else {
            rawInvolvedNote
        }
        val optionsArr = root.optJSONArray("options")
        val options = mutableListOf<EventOptionSpec>()
        if (optionsArr != null) {
            for (i in 0 until optionsArr.length()) {
                val obj = optionsArr.optJSONObject(i) ?: continue
                val optTitle = stripNonCustomMentions(
                    softenDashes(obj.optString("title", "").trim()),
                    eligibleCharacters,
                    allowedHandles = allowedHandles
                )
                val optDesc = stripNonCustomMentions(
                    generatedProse(
                        obj.optString("description", ""),
                        MAX_EVENT_OPTION_SENTENCES,
                        MAX_EVENT_OPTION_CHARS
                    ),
                    eligibleCharacters,
                    allowedHandles = allowedHandles
                )
                val tone = softenDashes(obj.optString("toneHint", "").trim().takeIf { it != "null" }.orEmpty())
                if (optTitle.isNotBlank()) {
                    options.add(EventOptionSpec(optTitle, optDesc, tone))
                }
            }
        }
        while (options.size < 3) {
            val idx = options.size + 1
            options.add(
                EventOptionSpec(
                    title = when (idx) {
                        1 -> "Step in directly"
                        2 -> "Spin it playfully online"
                        else -> "Hold back & observe"
                    },
                    description = "Respond in your own style to see how the community reacts.",
                    toneHint = if (idx == 1) "Bold" else if (idx == 2) "Clever" else "Cautious"
                )
            )
        }
        return RandomEventDraft(
            title = title,
            description = description.ifBlank { "Something unexpected just rippled across the local timeline." },
            options = options.take(3),
            involvedNote = involvedNote
        )
    }

    suspend fun resolveEventOutcome(
        userProfile: UserProfileEntity,
        eligibleCharacters: List<AiCharacterEntity>,
        memory: AiMemory,
        eventTitle: String,
        eventDescription: String,
        chosenOption: EventOptionSpec,
        d20Value: Int?,
        previousResultDescription: String? = null
    ): EventResolutionDraft {
        val universe = formatUniverseBlock(userProfile.universeDescription)
        val memoryBlock = memory.renderPublic(AiMemoryBudget.DEEP)
        val clampedD20 = d20Value?.coerceIn(1, 20)
        val tier = clampedD20?.let(::d20TierLabel)
        // The roll is a private directing device for this call only. It must never
        // surface in the saved outcome, account reactions, or later prompts.
        val diceInfluenceBlock = if (clampedD20 != null) {
            """
            PRIVATE D20 INFLUENCE: $clampedD20/20 ($tier)
            - Let this roll strongly shape the outcome:
              * 1 (Critical Failure): dramatic misfire, awkward backlash, or comedic disaster.
              * 2-7 (Setback): complication, misunderstanding, or friction with unexpected side effects.
              * 8-13 (Mixed Twist): partial win with a catch, debate, or intriguing compromise.
              * 14-19 (Strong Success): smooth payoff, praise, momentum, and positive attention.
              * 20 (Critical Triumph): unforgettable viral win, major admiration, or game-changing breakthrough.
            - NEVER mention the d20, the number, dice, rolls, or tier labels in any output field.
              Write it as an organic in-universe outcome that only you know was shaped by the roll.
            """.trimIndent()
        } else {
            """
            REGENERATION: The original private roll was not kept. Preserve the established
            direction and consequences of the previous outcome while finding a fresh angle.
            """.trimIndent()
        }

        val accountSummary = eligibleCharacters.filter { it.isUserCreated }.take(16).joinToString("\n") { c ->
            "- [USER-CREATED] id=\"${c.id}\", ${c.name} (@${c.username}): ${descriptionDescriptor(c).take(300)}${relationshipDescriptor(c)}"
        }.ifBlank { "(No custom accounts yet. Center the outcome on the active user and the universe)" }

        val userCreatedList = eligibleCharacters.filter { it.isUserCreated }
        val userCreatedSummary = if (userCreatedList.isEmpty()) {
            "(None. Return an empty `relationshipImpacts` array.)"
        } else {
            userCreatedList.joinToString("\n") { c ->
                "- id=\"${c.id}\", name=\"${c.name}\" (@${c.username}), currentScore=${c.relationshipScore}/100, currentTitle=\"${c.relationshipTitle}\"${loreDescriptor(c.loreDescription)}"
            }
        }

        val regenHint = if (!previousResultDescription.isNullOrBlank()) {
            "\nREGENERATION REQUEST: Produce a fresh, meaningfully different outcome angle and different account reactions than this previous take:\n\"${softenDashes(stripD20References(previousResultDescription)).take(240)}\"\n"
        } else {
            ""
        }

        val prompt = """
            Resolve an interactive universe EVENT for ${userProfile.name} (@${userProfile.username}${playerLoreSuffix(userProfile)}).
            
            UNIVERSE DESCRIPTION:
            $universe
            
            LONG-TERM MEMORY (established canon; outcomes must respect prior events, posts, and relationships):
            $memoryBlock
            
            ACCOUNTS IN UNIVERSE:
            $accountSummary
            
            USER-CREATED ACCOUNTS FOR RELATIONSHIP TRACKING:
            $userCreatedSummary
            
            EVENT: "$eventTitle"
            $eventDescription
            
            CHOSEN OPTION: "${chosenOption.title}" (${chosenOption.toneHint})
            ${chosenOption.description}
            
            $diceInfluenceBlock
            $regenHint
            
            Return:
            - `resultDescription`: 2-3 SHORT, vivid sentences detailing how the choice played out (never more than 3; reflecting existing relationship titles/scores of user-created characters where involved, and optionally referencing/tagging only USER-CREATED accounts or the active user by `@username`. NEVER name or `@mention` a Starter Cast, News, or Community account in any output field).
            - `impactSummary`: 1-2 SHORT sentences describing the lasting social/universe impact (reputation, cast dynamics, buzz).
            - `shortPopupSummary`: Under 260 characters and at most 2 short sentences, capturing the gist of the result & impact for a top notification banner.
            - `relationshipImpacts`: ONLY include USER-CREATED accounts from the tracking list above who were genuinely impacted by this event (empty array if none exist or none were impacted). Provide exact `characterId`, `scoreDelta` (-35 to +35), a fresh random `newTitle` reflecting the updated relationship (e.g. "Disliked Friend", "Shaken Ally", "Sworn Rival", "Ride-or-Die"), `sentiment`, and `thought` (1-2 SHORT sentences).
        """.trimIndent()

        val jsonText = generateJsonText(
            prompt = prompt,
            jsonHint = """{"resultDescription":string,"impactSummary":string,"shortPopupSummary":string,"relationshipImpacts":[{"characterId":string,"scoreDelta":integer,"newTitle":string,"sentiment":string,"thought":string}]}""",
            maxTokens = 4096
        )

        if (jsonText.isBlank()) {
            throw IllegalStateException("Model returned an empty response while resolving the event.")
        }

        val root = JSONObject(jsonText)
        val allowedHandles = setOf(userProfile.username)
        val resultDescription = stripNonCustomMentions(
            generatedProse(
                stripD20References(root.optString("resultDescription", "")),
                MAX_EVENT_RESULT_SENTENCES,
                MAX_EVENT_RESULT_CHARS
            ),
            eligibleCharacters,
            allowedHandles = allowedHandles,
            dropMentionSentences = true
        ).ifBlank { "Your decision sent a ripple across the timeline as the community reacted." }
        val impactSummary = stripNonCustomMentions(
            generatedProse(
                stripD20References(root.optString("impactSummary", "")),
                MAX_SUMMARY_SENTENCES,
                MAX_SUMMARY_CHARS
            ),
            eligibleCharacters,
            allowedHandles = allowedHandles,
            dropMentionSentences = true
        ).ifBlank { "The community took notice of how ${chosenOption.title} unfolded." }
        val shortPopup = stripNonCustomMentions(
            generatedProse(
                stripD20References(root.optString("shortPopupSummary", ""))
                    .ifBlank { resultDescription },
                MAX_SUMMARY_SENTENCES,
                MAX_POPUP_SUMMARY_CHARS
            ),
            eligibleCharacters,
            allowedHandles = allowedHandles
        )
        val userCreatedIds = userCreatedList.map { it.id }.toSet()
        val impacts = parseRelationshipImpacts(root.optJSONArray("relationshipImpacts"), userCreatedIds)
            .map { impact ->
                impact.copy(
                    thought = stripNonCustomMentions(
                        stripD20References(impact.thought),
                        eligibleCharacters,
                        allowedHandles = allowedHandles
                    ),
                    newTitle = stripNonCustomMentions(
                        stripD20References(impact.newTitle),
                        eligibleCharacters,
                        allowedHandles = allowedHandles
                    )
                )
            }

        return EventResolutionDraft(
            resultDescription = resultDescription,
            impactSummary = impactSummary,
            shortPopupSummary = shortPopup,
            relationshipImpacts = impacts
        )
    }

    suspend fun regenerateComment(
        user: UserProfileEntity,
        author: AiCharacterEntity,
        memory: AiMemory,
        post: SocialPostEntity,
        postAuthor: String?,
        comments: List<PostCommentEntity>,
        original: PostCommentEntity,
        postBitmap: Bitmap?
    ): String {
        val index = comments.indexOf(original)
        fun render(rows: List<PostCommentEntity>) = rows.joinToString("\n") {
            "@${it.authorUsername}: ${it.textContent.take(240)}"
        }
        val prompt = """
            Universe: ${formatUniverseBlock(user.universeDescription)}
            Player: ${user.name} (@${user.username}${playerLoreSuffix(user)})
            Established context:
            ${memory.renderPublic(AiMemoryBudget.STANDARD, excludePostId = post.id)}

            Post by @${postAuthor ?: "member"}: ${post.textContent}
            Earlier comments:
            ${render(comments.take(index).takeLast(25))}
            Comment to rewrite: @${original.authorUsername}: ${original.textContent}
            Later comments (for continuity only, do not respond to these):
            ${render(comments.drop(index + 1).take(5))}

            Rewrite only that comment as ${author.name} (@${author.username}, characterId="${author.id}").
            Voice: ${descriptionDescriptor(author)}${relationshipDescriptor(author)}
            Give a meaningfully different take in 1 or 2 short sentences. Preserve the original
            intent, addressee and relevant @mentions. Keep later responses coherent.
            Return only this author's new comment.
        """.trimIndent()
        val json = generateJsonText(
            prompt, """{"characterId":string,"textContent":string}""", maxTokens = 512,
            imageBitmap = postBitmap
        )
        return parseRegeneratedComment(json, original, comments)
    }

    internal fun parseRegeneratedComment(
        json: String, original: PostCommentEntity, comments: List<PostCommentEntity>
    ): String {
        val item = JSONObject(json)
        require(item.opt("textContent") is String)
        val draft = parseCommentDraft(item, setOf(original.authorId))
        check(draft != null && draft.characterId == original.authorId)
        check(comments.none {
            it.textContent.trim().equals(draft.textContent, ignoreCase = true) ||
                commentsTooSimilar(it.textContent, draft.textContent)
        }) { "No fresh comment returned." }
        return draft.textContent
    }

    suspend fun generateThreadReply(
        userProfile: UserProfileEntity,
        eligibleCharacters: List<AiCharacterEntity>,
        allCharacters: List<AiCharacterEntity>,
        memory: AiMemory,
        post: SocialPostEntity,
        existingComments: List<PostCommentEntity>,
        userReplyText: String,
        // Only supplied when replying in the thread of a post that has this image.
        postBitmap: Bitmap? = null
    ): ThreadReplyResult {
        val universe = formatUniverseBlock(userProfile.universeDescription)
        val postAuthor = if (post.isUserAuthor) {
            "${userProfile.name} (@${userProfile.username})"
        } else {
            val c = allCharacters.find { it.id == post.authorId }
            "${c?.name ?: "Someone"} (@${c?.username ?: "member"}, id=${post.authorId})"
        }

        val castSummary = if (eligibleCharacters.isEmpty()) {
            "(No existing accounts. Invent 1 to 2 universe commenters via newAccount.)"
        } else {
            eligibleCharacters.joinToString("\n") { c ->
                val kind = when {
                    c.isUserCreated -> "USER-CREATED"
                    c.isNewsAccount -> "News Account"
                    c.isAutoGenerated -> "Community Regular"
                    else -> "Starter Cast"
                }
                "- [$kind] id=\"${c.id}\", name=\"${c.name}\", username=\"@${c.username}\", description=\"${descriptionDescriptor(c)}\"${relationshipDescriptor(c)}"
            }
        }
        val userCreatedList = eligibleCharacters.filter { it.isUserCreated }
        val userCreatedSummary = if (userCreatedList.isEmpty()) {
            "(None. Return empty `relationshipImpacts`)"
        } else {
            userCreatedList.joinToString("\n") { c ->
                "- id=\"${c.id}\", name=\"${c.name}\", currentScore=${c.relationshipScore}/100, currentTitle=\"${c.relationshipTitle}\"${loreDescriptor(c.loreDescription)}"
            }
        }
        val memoryBlock = memory.renderPublic(
            budget = AiMemoryBudget.STANDARD,
            excludePostId = post.id
        )
        val threadHistory = existingComments.takeLast(30).joinToString("\n") { c ->
            "${c.authorName} (@${c.authorUsername}): ${c.textContent.take(240)}"
        }

        val mentionedInReply = extractMentionHandles(userReplyText)
            .mapNotNull { h ->
                eligibleCharacters.find { it.username.equals(h, ignoreCase = true) }
                    ?: allCharacters.find { it.username.equals(h, ignoreCase = true) }
            }
        val mentionedReplyBlock = if (mentionedInReply.isEmpty()) {
            ""
        } else {
            "\nACCOUNTS DIRECTLY @MENTIONED IN PLAYER'S REPLY (prioritize having them respond directly!):\n" +
                mentionedInReply.joinToString("\n") { c ->
                    "- ${c.name} (@${c.username}, id=\"${c.id}\"${relationshipDescriptor(c)})"
                }
        }

        val prompt = """
            UNIVERSE DESCRIPTION:
            $universe
            
            Active player: ${userProfile.name} (@${userProfile.username}${playerLoreSuffix(userProfile)}).
            
            LONG-TERM MEMORY (established canon; respect prior relationships, events, and posts):
            $memoryBlock
            
            ELIGIBLE EXISTING ACCOUNTS:
            $castSummary
            
            USER-CREATED ACCOUNTS FOR RELATIONSHIP TRACKING:
            $userCreatedSummary
            
            Original post by $postAuthor:
            "${post.textContent}"
            ${if (postBitmap != null) "The post includes the attached photo; replies may naturally refer to what is visible in it." else ""}
            
            Comment thread so far:
            $threadHistory
            
            ${userProfile.name} (@${userProfile.username}) just replied:
            "$userReplyText"
            $mentionedReplyBlock
            
            Generate 1 or 2 natural follow-up replies grounded in the UNIVERSE DESCRIPTION (either from the `@mentioned` account above, the original poster if eligible, another existing account via characterId, or a brand-new auto-generated universe commenter via newAccount with isNewsOutlet=false).
            - If the player `@mentioned` a specific account in their reply, strongly prioritize having that mentioned account reply directly (and they can `@${userProfile.username}` back!).
            - Accounts may also naturally `@mention` `@${userProfile.username}`, the post author, other commenters in the thread, or other existing accounts by `@username` handle.
            ${commentVarietyDirective(commentCount = 2, hasExisting = existingComments.isNotEmpty())}
            ${newAccountVoiceDirective()}
            - Match any USER-CREATED character's reply tone directly to their `relationshipWithUser` title and `-100..+100` score, and respect character/player backstory, abilities, and appearance from `backgroundDescription`.
            - In `relationshipImpacts`, include any USER-CREATED account whose relationship shifted because of the user's comment or `@mention` (with `scoreDelta` -20..+20, a fresh random `newTitle`, `sentiment`, and `thought` in 1-2 SHORT sentences), or empty array if none shifted.
            - LENGTH LIMIT (strict): each reply `textContent` is **1 to 2 SHORT sentences** (aim for 1; never more than 2). A quick conversational reaction, not a paragraph.
        """.trimIndent()

        val jsonText = generateJsonText(
            prompt = prompt,
            jsonHint = """{"comments":[{"characterId":string|null,"newAccount":{"name":string,"username":string,"bio":string,"loreDescription":string,"isNewsOutlet":boolean (optional)}|null,"textContent":string}],"relationshipImpacts":[{"characterId":string,"scoreDelta":integer,"newTitle":string,"sentiment":string,"thought":string}]}""",
            maxTokens = 2048,
            imageBitmap = postBitmap
        )

        if (jsonText.isBlank()) return ThreadReplyResult(emptyList(), emptyList())
        val root = JSONObject(jsonText)
        val commentsArr = root.optJSONArray("comments")
            ?: return ThreadReplyResult(emptyList(), emptyList())
        val validIds = eligibleCharacters.map { it.id }.toSet()
        val replies = mutableListOf<GeneratedCommentDraft>()

        for (i in 0 until commentsArr.length()) {
            val commentObj = commentsArr.optJSONObject(i) ?: continue
            parseCommentDraft(commentObj, validIds)?.let {
                replies.add(it)
            }
        }
        val distinctReplies = filterDistinctComments(
            drafts = replies,
            existingTexts = existingComments.map { it.textContent },
            maxComments = 2
        )
        // Same sanitization the reactions and event paths apply: these fields
        // are stored in history/memory verbatim.
        val impacts = parseRelationshipImpacts(
            root.optJSONArray("relationshipImpacts"),
            userCreatedList.map { it.id }.toSet()
        ).map { impact ->
            impact.copy(
                thought = stripNonCustomMentions(
                    impact.thought,
                    eligibleCharacters,
                    allowedHandles = setOf(userProfile.username)
                ),
                newTitle = stripNonCustomMentions(
                    impact.newTitle,
                    eligibleCharacters,
                    allowedHandles = setOf(userProfile.username)
                )
            )
        }
        return ThreadReplyResult(replies = distinctReplies, relationshipImpacts = impacts)
    }

    suspend fun generateRelationshipTitleForType(
        userProfile: UserProfileEntity,
        character: AiCharacterEntity,
        titleType: RelationshipTitleType
    ): String {
        val universe = formatUniverseBlock(userProfile.universeDescription)
        val signedScore = if (character.relationshipScore > 0) "+${character.relationshipScore}" else "${character.relationshipScore}"
        val prompt = """
            Generate a punchy, memorable 2 to 4 word random relationship title for ${character.name} (@${character.username}) toward ${userProfile.name} (@${userProfile.username}).
            Universe: $universe
            Character bio: ${character.bio}
            Character description (personality & voice, backstory, appearance): ${descriptionDescriptor(character)}
            ${if (userProfile.loreDescription.isNotBlank()) "Player background description: ${userProfile.loreDescription}" else ""}
            Current relationship bar: $signedScore / 100 (previous title: "${character.relationshipTitle}")
            Requested archetype/type: ${titleType.label}
            
            Make the title unmistakably fit "${titleType.label}" with personality/flavor suited to the character and score (e.g., "Chaotic Best Friend", "Disliked Friend", "Petty Art Rival", "Sworn Timeline Nemesis", "Secret Coffee Crush", "Grudging Ally").
            Return only the title in JSON.
        """.trimIndent()

        val jsonText = generateJsonText(
            prompt = prompt,
            jsonHint = """{"title":string}""",
            maxTokens = 256
        )

        val parsedJson = runCatching { JSONObject(jsonText) }.getOrNull()
        val parsed = if (parsedJson != null) {
            // Parsed but blank title -> the requested archetype, never the
            // raw JSON payload as a "title".
            parsedJson.optString("title", "").trim()
        } else {
            jsonText.trim().trim('"')
        }
        return softenDashes(
            parsed.takeIf { it.isNotBlank() && it != "null" }?.take(60) ?: titleType.label
        )
    }

    suspend fun streamDirectMessageReply(
        userProfile: UserProfileEntity,
        character: AiCharacterEntity,
        otherAccounts: List<AiCharacterEntity> = emptyList(),
        memory: AiMemory,
        recentMessages: List<DirectMessageEntity>,
        userMessage: String,
        onPartialText: (String) -> Unit
    ): String {
        val universe = formatUniverseBlock(userProfile.universeDescription)
        val privateMemoryBlock = memory.renderPrivateDm(
            character = character,
            budget = AiMemoryBudget.DEEP,
            // The live transcript below shows the last 16 of these plus the
            // current user message (appended separately, and already saved to
            // the DB before memory was loaded). Excluding one more than the
            // transcript keeps the archive from repeating its boundary message.
            recentMessagesKeptAsTurns = recentMessages.size.coerceAtMost(16) + 1
        )
        val relationshipBlock = if (character.isUserCreated) {
            val signed = if (character.relationshipScore > 0) "+${character.relationshipScore}" else "${character.relationshipScore}"
            """
            Your current relationship with ${userProfile.name}:
            - Title: "${character.relationshipTitle}"
            - Score: $signed / 100 (scale from -100 hostile/enemy to 0 neutral to +100 deeply loyal/close)
            Let BOTH your relationship title and score strongly shape your tone, warmth, snark, distance, affection, or hostility toward ${userProfile.name}!
            """.trimIndent()
        } else {
            ""
        }
        val otherAccountsBlock = if (otherAccounts.isEmpty()) {
            ""
        } else {
            val lines = otherAccounts.take(12).joinToString("\n") { other ->
                "- ${other.name} (@${other.username}): ${other.bio.take(90)}"
            }
            "\nOTHER ACCOUNTS YOU KNOW IN THIS UNIVERSE:\n$lines"
        }

        val systemInstruction = """
            UNIVERSE DESCRIPTION:
            $universe
            
            You are ${character.name} (@${character.username}), living in the universe above and chatting in a private social media DM.
            Your bio: "${character.bio}"
            Your description (personality & voice, backstory, abilities, appearance): ${descriptionDescriptor(character)}
            
            You are chatting with ${userProfile.name} (@${userProfile.username}).
            Their bio: "${userProfile.bio}"
            ${if (userProfile.loreDescription.isNotBlank()) "Their factual background description (origin, abilities, appearance): \"${userProfile.loreDescription}\"" else ""}
            $relationshipBlock
            $otherAccountsBlock
            
            LONG-TERM MEMORY (your persistent knowledge; never contradict it, and never quote another account's private DMs):
            $privateMemoryBlock
            
            Rules:
            - Stay completely in character as ${character.name} within this universe.
            - You can naturally `@mention` or talk about other known accounts using their `@username` handle (especially if the player mentions them or timeline drama connects to them).
            - Reply naturally like real direct messages: concise (1 to 4 short sentences), expressive, personal, never breaking character or mentioning AI/prompts.
            - $PROSE_STYLE_RULE
        """.trimIndent()

        val history = recentMessages.takeLast(16).map { msg ->
            BeaverChatMessage(
                role = if (msg.isFromUser) "user" else "assistant",
                // The player's own words stay verbatim; only prior AI replies
                // are softened, so legacy messages stop re-teaching the habit.
                content = if (msg.isFromUser) msg.textContent else softenDashes(msg.textContent)
            )
        }

        val replyText = streamChatReply(
            messages = listOf(BeaverChatMessage("system", systemInstruction)) +
                history +
                BeaverChatMessage("user", userMessage),
            // Partials are cumulative snapshots, so softening each one keeps
            // even the live preview free of em dashes.
            onPartialText = { partial -> onPartialText(softenDashes(partial)) }
        )

        val cleanedReply = softenDashes(replyText)
        if (cleanedReply.isBlank()) {
            throw IllegalStateException("Model returned an empty reply.")
        }
        return cleanedReply
    }

    suspend fun generateProactiveDm(
        userProfile: UserProfileEntity,
        candidates: List<AiCharacterEntity>,
        memory: AiMemory,
        triggerContext: String
    ): ProactiveDmDraft {
        // Only custom accounts may start a DM, whoever the caller is:
        // starter cast, auto-generated regulars, and news outlets are
        // never offered as proactive senders.
        val eligibleCandidates = candidates.filter { it.isUserCreated && !it.isNewsAccount }
        if (eligibleCandidates.isEmpty()) {
            throw IllegalStateException("No custom accounts are available to send a proactive DM.")
        }
        val universe = formatUniverseBlock(userProfile.universeDescription)
        val shuffledCandidates = eligibleCandidates.shuffled().take(10)
        val memoryBlock = memory.renderForProactiveDm(
            candidates = shuffledCandidates,
            budget = AiMemoryBudget.STANDARD
        )

        val candidateBlock = shuffledCandidates.joinToString("\n") { c ->
            val kind = when {
                c.isUserCreated -> "USER-CREATED"
                c.isAutoGenerated -> "Community Regular"
                else -> "Starter Cast"
            }
            "- [$kind] id=\"${c.id}\", name=\"${promptField(c.name)}\" (@${c.username}), bio=\"${promptField(c.bio)}\", description=\"${descriptionDescriptor(c)}\"${relationshipDescriptor(c)}"
        }

        val prompt = """
            Choose ONE account from CANDIDATE ACCOUNTS to proactively DM the player FIRST as the current day ends.
            Trigger moment: $triggerContext
            
            UNIVERSE DESCRIPTION:
            $universe
            
            PLAYER PROFILE:
            - Name: ${userProfile.name} (@${userProfile.username})
            - Bio (public): "${userProfile.bio}"
            - Description (backstory, abilities, appearance): "${userProfile.loreDescription.ifBlank { "(None specified)" }}"
            
            LONG-TERM MEMORY (public canon + recent DM impressions; use it to choose someone with a real reason to reach out):
            $memoryBlock
            
            CANDIDATE ACCOUNTS:
            $candidateBlock
            
            INSTRUCTIONS:
            - Pick ONE fitting account from CANDIDATE ACCOUNTS (prefer variety: do not pick someone just to repeat their recentDmSnippet; if they have a strong or shifting relationship, bio/description hook, or relevant ability/origin, pick them!).
            - Write a natural, unprompted first DM (`messageText`, 1 to 3 short sentences) sent TO ${userProfile.name}:
              * Ask a specific question, follow up on something the player posted/commented/chose in an event, OR bring up something tied to their bio+description (backstory, abilities, appearance) and the universe.
              * Strongly reflect the sender's `relationshipWithUser` title and `-100..+100` score (e.g., affectionate/hyped for friends/crushes, playful/snarky for rivals/frenemies, sharp/suspicious/confrontational for enemies/nemeses, curious icebreaker for acquaintances).
              * You can naturally `@mention` other accounts from CANDIDATE ACCOUNTS using their `@username` handle when asking about mutuals, gossip, or recent timeline moments.
              * Keep it conversational like a real text/DM, never robotic or meta.
        """.trimIndent()

        val jsonText = generateJsonText(
            prompt = prompt,
            jsonHint = """{"characterId":string,"messageText":string}""",
            maxTokens = 1024
        )

        if (jsonText.isBlank()) {
            throw IllegalStateException("Model returned an empty response while generating proactive DM.")
        }

        val root = JSONObject(jsonText)
        val validIds = shuffledCandidates.map { it.id }.toSet()
        val requestedId = root.optString("characterId", "").trim()
        val chosenId = when {
            requestedId in validIds -> requestedId
            // The model omitted the id: any candidate is as good as another.
            requestedId.isBlank() || requestedId == "null" -> shuffledCandidates.first().id
            // It named someone we never offered: sending the message as a
            // different person would be wrong, so fail instead.
            else -> throw IllegalStateException(
                "Model chose an unknown account for the proactive DM."
            )
        }
        val messageText = softenDashes(root.optString("messageText", "").trim())
        if (messageText.isBlank() || messageText == "null") {
            throw IllegalStateException("Model returned an empty proactive DM message.")
        }

        return ProactiveDmDraft(
            characterId = chosenId,
            messageText = messageText
        )
    }

    suspend fun generateCharacterImageForPost(
        character: AiCharacterEntity,
        characterAvatarBitmap: Bitmap?,
        scenePrompt: String,
        universeDescription: String
    ): Bitmap {
        val universe = formatUniverseBlock(universeDescription)
        val loreSnippet = character.loreDescription.trim()
            .takeIf { it.isNotBlank() }
            ?.let { " Character appearance, abilities & background details: $it." }
            .orEmpty()
        // AI Horde is text-to-image: there is no reference-portrait input, so a
        // character with an avatar is described from their bio/lore instead of
        // being matched to the reference photo. The avatar bitmap parameter is
        // kept for call-site compatibility but is no longer sent anywhere.
        val prompt = if (character.isNewsAccount) {
            "Realistic editorial photojournalism image accompanying a news report by ${character.name} (${character.bio}). " +
                "Universe setting: $universe. " +
                "Scene: $scenePrompt. Candid news photography, authentic lighting, no text overlays, banners, or watermarks."
        } else if (characterAvatarBitmap != null) {
            "Candid natural lifestyle photograph for a social media post featuring ${character.name} (${character.bio}). " +
                "Universe setting: $universe.$loreSnippet " +
                "Show this same person naturally in this new scene: $scenePrompt. " +
                "Natural lighting, realistic photography, editorial social feed quality, no text overlays or watermarks."
        } else {
            "Candid natural lifestyle photograph for a social media post by ${character.name} (${character.bio}). " +
                "Universe setting: $universe.$loreSnippet " +
                "Scene: $scenePrompt. Natural lighting, realistic photography, no text overlays."
        }

        return aiHordeClient.generateImage(
            prompt = prompt,
            width = 640,
            height = 640,
            timeoutMs = 300_000L
        )
    }

    suspend fun generateCharacterPortrait(
        name: String,
        bio: String,
        loreDescription: String,
        visualStyleHint: String,
        universeDescription: String
    ): Bitmap {
        val universe = formatUniverseBlock(universeDescription)
        val prompt = """
            Editorial candid portrait photograph of $name for a social media profile avatar.
            Universe setting: $universe
            Bio context: $bio
            ${if (loreDescription.isNotBlank()) "Character description (personality, background, appearance & abilities): $loreDescription" else ""}
            Visual details: ${visualStyleHint.ifBlank { "soft natural lighting, shallow depth of field, authentic warm expression matching the universe" }}
            Square headshot/bust portrait, crisp natural photography, no text or borders.
        """.trimIndent()

        return aiHordeClient.generateImage(
            prompt = prompt,
            width = 640,
            height = 640,
            timeoutMs = 240_000L
        )
    }
}
