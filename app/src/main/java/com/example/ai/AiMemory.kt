package com.example.ai

import com.example.data.local.AccountThought
import com.example.data.local.AiCharacterEntity
import com.example.data.local.DirectMessageEntity
import com.example.data.local.HistoryEntryEntity
import com.example.data.local.HistoryJsonCodec
import com.example.data.local.PostCommentEntity
import com.example.data.local.SocialPostEntity
import com.example.data.local.UserProfileEntity

/**
 * Everything the AI is allowed to remember, loaded once per operation.
 *
 * Long-term canon lives in Room (events, user posts, relationships); the rest is
 * reconstructed from the timeline and DMs. Nothing here is summarised by a model,
 * so memory stays deterministic, cheap, and easy to reason about.
 */
data class AiMemorySnapshot(
    val userProfile: UserProfileEntity?,
    val characters: List<AiCharacterEntity>,
    val historyEntries: List<HistoryEntryEntity>,
    val posts: List<SocialPostEntity>,
    val comments: List<PostCommentEntity>,
    val messages: List<DirectMessageEntity>,
    val nowMs: Long = System.currentTimeMillis(),
    /** Open simulation day; 0 = derive from the rows' max dayIndex. */
    val currentDay: Int = 0
) {
    fun toMemory(): AiMemory = AiMemory(this)
}

/**
 * Character budgets, not token counts. A token is roughly four English
 * characters; the profiles below therefore cost roughly:
 * LIGHT ~18k, STANDARD ~24k, DEEP ~32k prompt tokens before the rest of the prompt.
 * They deliberately stay below DeepSeek's >128k cold-prefill warning.
 */
data class AiMemoryBudget(
    val totalChars: Int
) {
    companion object {
        val LIGHT = AiMemoryBudget(72_000)
        val STANDARD = AiMemoryBudget(96_000)
        val DEEP = AiMemoryBudget(128_000)
    }
}

class AiMemory(private val snapshot: AiMemorySnapshot) {

    private val nowMs: Long = snapshot.nowMs
    private val currentDay: Int = if (snapshot.currentDay > 0) {
        snapshot.currentDay
    } else {
        (snapshot.posts.map { it.dayIndex } +
            snapshot.historyEntries.map { it.dayIndex } +
            snapshot.messages.map { it.dayIndex })
            .maxOrNull()?.coerceAtLeast(1) ?: 1
    }
    private val user: UserProfileEntity? = snapshot.userProfile
    private val charactersById: Map<String, AiCharacterEntity> =
        snapshot.characters.associateBy { it.id }
    private val postsAscending: List<SocialPostEntity> = snapshot.posts.sortedBy { it.createdAt }
    private val historyAscending: List<HistoryEntryEntity> =
        snapshot.historyEntries.sortedBy { it.createdAt }
    private val commentsByPost: Map<String, List<PostCommentEntity>> =
        snapshot.comments.groupBy { it.postId }
    private val messagesByCharacter: Map<String, List<DirectMessageEntity>> =
        snapshot.messages.groupBy { it.characterId }
            .mapValues { (_, list) -> list.sortedBy { it.createdAt } }

    /** Public, shared history. Never contains another account's private DMs. */
    fun renderPublic(
        budget: AiMemoryBudget = AiMemoryBudget.STANDARD,
        excludePostId: String? = null
    ): String {
        val total = budget.totalChars
        val relationshipCap = (total * 0.20f).toInt()
        val chronicleCap = (total * 0.32f).toInt()
        val timelineCap = total - relationshipCap - chronicleCap

        val sections = listOfNotNull(
            section("RELATIONSHIP LEDGER", renderRelationshipLedger(relationshipCap)),
            section("CANON CHRONICLE (oldest to newest)", renderChronicle(chronicleCap)),
            section("TIMELINE MEMORY", renderTimeline(timelineCap, excludePostId))
        )
        return fitTotal(sections.joinToString("\n\n"), total)
    }

    /**
     * Memory for one character's private chat. Other characters' DM transcripts
     * are never included, so a character cannot quote a conversation they were
     * not part of. The most recent [recentMessagesKeptAsTurns] messages stay in
     * the chat transcript; older ones are compacted here.
     */
    fun renderPrivateDm(
        character: AiCharacterEntity,
        budget: AiMemoryBudget = AiMemoryBudget.DEEP,
        recentMessagesKeptAsTurns: Int = 16
    ): String {
        val total = budget.totalChars
        val relationshipCap = (total * 0.14f).toInt()
        val chronicleCap = (total * 0.24f).toInt()
        val timelineCap = (total * 0.26f).toInt()
        val dmCap = total - relationshipCap - chronicleCap - timelineCap

        val sections = listOfNotNull(
            section(
                "YOUR RELATIONSHIP WITH ${character.name.uppercase()}",
                renderRelationshipLedger(relationshipCap, onlyCharacterId = character.id)
            ),
            section("CANON CHRONICLE (oldest to newest)", renderChronicle(chronicleCap)),
            section("PUBLIC TIMELINE MEMORY", renderTimeline(timelineCap)),
            section(
                "OLDER PRIVATE DM HISTORY (before the live chat turns)",
                renderDmArchive(character, dmCap, excludeRecent = recentMessagesKeptAsTurns)
            )
        )
        return fitTotal(sections.joinToString("\n\n"), total)
    }

    /** Public memory plus compact recent-DM snippets for proactive-DM candidates. */
    fun renderForProactiveDm(
        candidates: List<AiCharacterEntity>,
        budget: AiMemoryBudget = AiMemoryBudget.STANDARD
    ): String {
        val public = renderPublic(AiMemoryBudget((budget.totalChars * 0.78f).toInt()))
        val dmCap = budget.totalChars - public.length - 60
        if (candidates.isEmpty() || dmCap < 200) return public

        val lines = mutableListOf<String>()
        candidates.forEach { c ->
            val snippet = dmSnippet(c.id, limit = 4)
            val relation = relationshipState(c)
            lines += "- ${c.name} (@${c.username})$relation${if (snippet.isBlank()) "" else " | $snippet"}"
        }
        val block = section("RECENT DM IMPRESSIONS (per candidate)", fitLines(lines, dmCap))
        return fitTotal("$public\n\n$block", budget.totalChars)
    }

    /** Last [limit] messages with one account, compacted for candidate selection. */
    fun dmSnippet(characterId: String, limit: Int = 4): String {
        val messages = messagesByCharacter[characterId].orEmpty()
        if (messages.isEmpty()) return "No DMs yet"
        val recent = messages.takeLast(limit.coerceAtLeast(1))
        val olderCount = messages.size - recent.size
        val prefix = if (olderCount > 0) "$olderCount earlier messages; " else ""
        val body = recent.joinToString(" | ") { m ->
            val sender = if (m.isFromUser) "Player" else characterName(characterId)
            "$sender: ${oneLine(m.textContent).take(90)}"
        }
        return prefix + body
    }

    private fun renderRelationshipLedger(maxChars: Int, onlyCharacterId: String? = null): String {
        val relationships = snapshot.characters
            .filter { it.isUserCreated }
            .filter { onlyCharacterId == null || it.id == onlyCharacterId }
            .sortedWith(compareByDescending<AiCharacterEntity> { it.relationshipScore }.thenBy { it.name })

        if (relationships.isEmpty()) {
            return if (onlyCharacterId == null) {
                "(No user-created relationships yet.)"
            } else {
                "(No tracked relationship yet. Treat the player warmly but neutrally.)"
            }
        }

        val thoughtsByCharacter = decodedThoughtsByCharacter()
        val lines = mutableListOf<String>()
        relationships.forEach { c ->
            val signed = if (c.relationshipScore > 0) "+${c.relationshipScore}" else "${c.relationshipScore}"
            val base = "- ${c.name} (@${c.username}) | $signed/100 · \"${softenDashes(c.relationshipTitle)}\""
            val shifts = thoughtsByCharacter[c.id].orEmpty().takeLast(6).joinToString(" | ") { (entry, thought) ->
                val delta = if (thought.scoreDelta > 0) "+${thought.scoreDelta}" else "${thought.scoreDelta}"
                val title = softenDashes(thought.newRelationshipTitle.ifBlank { "shift" })
                val note = oneLine(thought.thought).take(100)
                "$delta \"$title\" after ${oneLine(entry.title).take(42)}: \"$note\""
            }
            lines += if (shifts.isBlank()) "$base | no recorded shifts yet" else "$base | $shifts"
        }
        return fitLines(lines, maxChars)
    }

    private fun renderChronicle(maxChars: Int): String {
        if (historyAscending.isEmpty()) return "(No events or player posts yet.)"

        val lines = historyAscending.map { entry ->
            val age = ageLabel(entry.createdAt, entry.dayIndex)
            val type = if (entry.entryType == "EVENT") "EVENT" else "POST"
            val title = when {
                entry.entryType == "EVENT" -> "\"${oneLine(entry.title).take(100)}\""
                else -> entry.trendingTag?.let { " #$it" }.orEmpty()
            }
            val choice = if (entry.entryType == "EVENT" && entry.selectedOptionLabel.isNotBlank()) {
                " | chose \"${oneLine(entry.selectedOptionLabel).take(70)}\""
            } else {
                ""
            }
            val body = if (entry.entryType == "EVENT") {
                oneLine(entry.description).take(140)
            } else {
                oneLine(entry.description).take(160)
            }
            val result = oneLine(entry.resultDescription).take(150)
            val impact = oneLine(entry.impactSummary).take(110)
            "- [$age] $type $title$choice: $body | outcome: $result | impact: $impact"
        }
        return fitChronological(lines, maxChars, keepFirst = 3)
    }

    private fun renderTimeline(maxChars: Int, excludePostId: String? = null): String {
        val posts = postsAscending.filter { it.id != excludePostId }
        if (posts.isEmpty()) return "(No timeline posts yet.)"

        val detailCap = (maxChars * 0.72f).toInt()
        val detailBlocks = mutableListOf<String>()
        val detailedIds = mutableSetOf<String>()
        var detailUsed = 0

        // Newest first while fitting, then restore chronological order.
        for (post in posts.asReversed()) {
            val block = renderPostBlock(post)
            if (detailUsed + block.length + 1 > detailCap && detailBlocks.isNotEmpty()) break
            detailBlocks.add(0, block)
            detailedIds += post.id
            detailUsed += block.length + 1
        }

        val older = posts.filter { it.id !in detailedIds }
        val remaining = maxChars - detailUsed - 40
        val digest = if (older.isEmpty() || remaining < 120) {
            ""
        } else {
            val lines = older.map { p ->
                val tag = p.trendingTag?.let { " #$it" }.orEmpty()
                "- [${ageLabel(p.createdAt, p.dayIndex)}] ${authorName(p)}$tag: \"${oneLine(p.textContent).take(130)}\""
            }
            "\n\nOLDER TIMELINE DIGEST:\n" + fitChronological(lines, remaining, keepFirst = 2)
        }

        return detailBlocks.joinToString("\n") + digest
    }

    private fun renderPostBlock(post: SocialPostEntity): String {
        val tag = post.trendingTag?.let { " #$it" }.orEmpty()
        val comments = commentsByPost[post.id].orEmpty().takeLast(8)
        val header = "- [${ageLabel(post.createdAt, post.dayIndex)}] ${authorName(post)}$tag: " +
            "\"${oneLine(post.textContent).take(220)}\" (${post.likeCount} likes, ${comments.size} remembered replies)"
        if (comments.isEmpty()) return header
        val replies = comments.joinToString("\n") { c ->
            val who = if (c.isUserAuthor) "Player" else "${c.authorName} (@${c.authorUsername})"
            "    ↳ $who: \"${oneLine(c.textContent).take(150)}\""
        }
        return "$header\n$replies"
    }

    private fun renderDmArchive(
        character: AiCharacterEntity,
        maxChars: Int,
        excludeRecent: Int
    ): String {
        val all = messagesByCharacter[character.id].orEmpty()
        if (all.isEmpty()) {
            return "(No older private messages yet. This is early in the relationship.)"
        }
        val older = if (excludeRecent > 0) all.dropLast(excludeRecent) else all
        if (older.isEmpty()) {
            return "(Everything so far fits in the live chat transcript above.)"
        }
        val lines = older.map { m ->
            val sender = if (m.isFromUser) "Player" else character.name
            "- [${ageLabel(m.createdAt, m.dayIndex)}] $sender: \"${oneLine(m.textContent).take(190)}\""
        }
        return fitChronological(lines, maxChars, keepFirst = 6)
    }

    private fun relationshipState(character: AiCharacterEntity): String {
        if (!character.isUserCreated) return ""
        val signed = if (character.relationshipScore > 0) {
            "+${character.relationshipScore}"
        } else {
            "${character.relationshipScore}"
        }
        return " [$signed/100 \"${softenDashes(character.relationshipTitle)}\"]"
    }

    private fun decodedThoughtsByCharacter(): Map<String, List<Pair<HistoryEntryEntity, AccountThought>>> {
        val result = mutableMapOf<String, MutableList<Pair<HistoryEntryEntity, AccountThought>>>()
        historyAscending.forEach { entry ->
            HistoryJsonCodec.decodeThoughts(entry.accountThoughtsJson).forEach { thought ->
                val id = thought.characterId ?: return@forEach
                result.getOrPut(id) { mutableListOf() } += entry to thought
            }
        }
        return result
    }

    private fun authorName(post: SocialPostEntity): String {
        if (post.isUserAuthor) {
            return user?.let { "${it.name} (@${it.username})" } ?: "Player"
        }
        val c = charactersById[post.authorId]
        return if (c != null) "${c.name} (@${c.username})" else "Community member"
    }

    private fun characterName(characterId: String): String =
        charactersById[characterId]?.name ?: "Them"

    private fun section(title: String, body: String): String? {
        if (body.isBlank()) return null
        return "=== $title ===\n$body"
    }

    private fun fitTotal(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        return trimTo(text, maxChars.coerceAtLeast(0))
    }

    private fun fitLines(lines: List<String>, maxChars: Int): String {
        if (lines.isEmpty()) return ""
        val joined = lines.joinToString("\n")
        if (joined.length <= maxChars) return joined
        val kept = mutableListOf<String>()
        var used = 0
        for (line in lines) {
            if (used + line.length + 1 > maxChars && kept.isNotEmpty()) break
            kept += line
            used += line.length + 1
        }
        val omitted = lines.size - kept.size
        val suffix = if (omitted > 0) "\n… ($omitted more not shown)" else ""
        return trimTo(kept.joinToString("\n") + suffix, maxChars)
    }

    private fun fitChronological(lines: List<String>, maxChars: Int, keepFirst: Int): String {
        if (lines.isEmpty()) return ""
        val joined = lines.joinToString("\n")
        if (joined.length <= maxChars) return joined

        val head = lines.take(keepFirst)
        val marker = "\n… earlier entries omitted …\n"
        val headText = head.joinToString("\n")
        val tailBudget = maxChars - headText.length - marker.length
        if (tailBudget <= 80) return trimTo(headText, maxChars)

        val tail = mutableListOf<String>()
        var used = 0
        for (line in lines.drop(keepFirst).asReversed()) {
            if (used + line.length + 1 > tailBudget && tail.isNotEmpty()) break
            tail.add(0, line)
            used += line.length + 1
        }
        val omitted = lines.size - head.size - tail.size
        val markerText = if (omitted > 0) "\n… ($omitted earlier entries omitted) …\n" else "\n"
        return trimTo(headText + markerText + tail.joinToString("\n"), maxChars)
    }

    // Single funnel for stored prose entering a prompt. Softening here
    // changes only what the model is shown, never the stored/displayed
    // text, and stops legacy dashes from re-seeding new generations.
    private fun oneLine(text: String): String =
        softenDashes(text.replace(Regex("\\s+"), " ").trim())

    /**
     * Simulation-day label. The timeline's clock is days, not wall time:
     * rows know which day they happened on, so memory says "Day 3 ·
     * yesterday" rather than a real-time age. The wall-clock fallback only
     * covers rows stamped with a non-positive day (should not happen).
     */
    private fun ageLabel(thenMs: Long, dayIndex: Int = 1): String {
        if (dayIndex >= 1) {
            val daysAgo = currentDay - dayIndex
            return when {
                daysAgo <= 0 -> "Day $dayIndex · today"
                daysAgo == 1 -> "Day $dayIndex · yesterday"
                else -> "Day $dayIndex · ${daysAgo}d ago"
            }
        }
        val diff = (nowMs - thenMs).coerceAtLeast(0L)
        val minutes = diff / 60_000L
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "${minutes}m ago"
            minutes < 1_440 -> "${minutes / 60}h ago"
            else -> "${minutes / 1_440}d ago"
        }
    }

    private fun trimTo(text: String, maxChars: Int): String {
        if (maxChars <= 0) return ""
        if (text.length <= maxChars) return text
        if (maxChars <= 3) return text.take(maxChars)
        return text.take(maxChars - 3).trimEnd() + "..."
    }
}
