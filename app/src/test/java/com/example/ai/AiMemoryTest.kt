package com.example.ai

import com.example.data.local.AccountThought
import com.example.data.local.AiCharacterEntity
import com.example.data.local.DirectMessageEntity
import com.example.data.local.HistoryEntryEntity
import com.example.data.local.HistoryEntryType
import com.example.data.local.HistoryJsonCodec
import com.example.data.local.PostCommentEntity
import com.example.data.local.SocialPostEntity
import com.example.data.local.UserProfileEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiMemoryTest {

    private val now = 1_700_000_000_000L
    private val user = UserProfileEntity(
        id = 1,
        name = "Alex Rivera",
        username = "alex.rivera",
        bio = "Collecting quiet mornings.",
        universeDescription = "A creative harbor neighborhood."
    )
    private val maya = AiCharacterEntity(
        id = "char_maya",
        name = "Maya Chen",
        username = "maya.atelier",
        bio = "Ceramics and coffee.",
        loreDescription = "Warm and observant.",
        isUserCreated = true,
        relationshipScore = 42,
        relationshipTitle = "Close Friend",
        createdAt = now - 900_000L
    )
    private val leo = AiCharacterEntity(
        id = "char_leo",
        name = "Leo Park",
        username = "leopark",
        bio = "Film and design.",
        loreDescription = "Dry and witty.",
        createdAt = now - 800_000L
    )

    private val event = HistoryEntryEntity(
        id = "hist_event",
        entryType = HistoryEntryType.EVENT.name,
        title = "Pier Art Walk",
        description = "A pop-up gallery opened on the pier.",
        resultDescription = "The player joined in and the crowd loved it.",
        impactSummary = "The local art scene started buzzing.",
        selectedOptionIndex = 1,
        selectedOptionLabel = "Join in",
        accountThoughtsJson = HistoryJsonCodec.encodeThoughts(
            listOf(
                AccountThought(
                    characterId = maya.id,
                    accountName = maya.name,
                    accountHandle = maya.username,
                    sentiment = "Proud",
                    thought = "I am proud of how you showed up.",
                    scoreDelta = 8,
                    newRelationshipTitle = "Warm Ally"
                )
            )
        ),
        createdAt = now - 7_200_000L
    )

    private val userPost = HistoryEntryEntity(
        id = "hist_post",
        entryType = HistoryEntryType.USER_POST.name,
        title = "Post · #Ceramics",
        description = "Threw a new mug before sunrise.",
        resultDescription = "Maya and Leo both replied.",
        impactSummary = "The studio crowd noticed.",
        trendingTag = "Ceramics",
        accountThoughtsJson = HistoryJsonCodec.encodeThoughts(
            listOf(
                AccountThought(
                    characterId = maya.id,
                    accountName = maya.name,
                    accountHandle = maya.username,
                    sentiment = "Delighted",
                    thought = "That glaze is gorgeous.",
                    scoreDelta = 3,
                    newRelationshipTitle = "Close Friend"
                )
            )
        ),
        createdAt = now - 3_600_000L
    )

    private val recentPost = SocialPostEntity(
        id = "post_recent",
        authorId = maya.id,
        isUserAuthor = false,
        textContent = "New mugs are cooling on the studio shelf.",
        likeCount = 24,
        trendingTag = "Ceramics",
        createdAt = now - 1_800_000L
    )
    private val oldPost = SocialPostEntity(
        id = "post_old",
        authorId = leo.id,
        isUserAuthor = false,
        textContent = "An old film-stock opinion from last week.",
        likeCount = 8,
        createdAt = now - 7 * 24 * 3_600_000L
    )
    private val comments = listOf(
        PostCommentEntity(
            id = "c1",
            postId = recentPost.id,
            authorId = leo.id,
            isUserAuthor = false,
            authorName = leo.name,
            authorUsername = leo.username,
            textContent = "The glaze on the tall one is perfect.",
            createdAt = now - 1_700_000L
        )
    )

    private val mayaMessages = (1..6).map { i ->
        DirectMessageEntity(
            id = "m$i",
            characterId = maya.id,
            isFromUser = i % 2 == 1,
            textContent = "Maya message number $i",
            createdAt = now - (10 - i) * 60_000L
        )
    }
    private val leoMessages = listOf(
        DirectMessageEntity(
            id = "leo_secret",
            characterId = leo.id,
            isFromUser = false,
            textContent = "SECRET LEO MESSAGE",
            createdAt = now - 5_000L
        )
    )

    private fun memory(
        history: List<HistoryEntryEntity> = listOf(event, userPost),
        posts: List<SocialPostEntity> = listOf(oldPost, recentPost),
        messages: List<DirectMessageEntity> = mayaMessages + leoMessages
    ): AiMemory = AiMemorySnapshot(
        userProfile = user,
        characters = listOf(maya, leo),
        historyEntries = history,
        posts = posts,
        comments = comments,
        messages = messages,
        nowMs = now
    ).toMemory()

    @Test
    fun `public memory contains canon relationships and timeline detail`() {
        val text = memory().renderPublic(AiMemoryBudget.STANDARD)

        assertTrue(text.contains("RELATIONSHIP LEDGER"))
        assertTrue(text.contains("Maya Chen"))
        assertTrue(text.contains("+42/100"))
        assertTrue(text.contains("Close Friend"))
        assertTrue(text.contains("I am proud of how you showed up."))
        assertTrue(text.contains("Pier Art Walk"))
        assertTrue(text.contains("Join in"))
        assertTrue(text.contains("#Ceramics"))
        assertTrue(text.contains("New mugs are cooling"))
        assertTrue(text.contains("The glaze on the tall one is perfect."))
    }

    @Test
    fun `older posts are compressed into a digest when the budget is tight`() {
        val manyOldPosts = (1..80).map { i ->
            SocialPostEntity(
                id = "old_$i",
                authorId = leo.id,
                isUserAuthor = false,
                textContent = "Archive memory number $i about film stock and studio light.",
                likeCount = i,
                createdAt = now - (30L + i) * 24 * 3_600_000L
            )
        }
        val text = memory(posts = listOf(recentPost) + manyOldPosts)
            .renderPublic(AiMemoryBudget(4_000))

        assertTrue(text.contains("OLDER TIMELINE DIGEST"))
        assertTrue(text.contains("Archive memory"))
    }

    @Test
    fun `public memory never leaks direct messages`() {
        val text = memory().renderPublic(AiMemoryBudget.STANDARD)

        assertFalse(text.contains("SECRET LEO MESSAGE"))
        assertFalse(text.contains("Maya message number"))
    }

    @Test
    fun `private dm memory only includes that character's archive`() {
        val text = memory().renderPrivateDm(
            character = maya,
            budget = AiMemoryBudget.DEEP,
            recentMessagesKeptAsTurns = 2
        )

        assertTrue(text.contains("OLDER PRIVATE DM HISTORY"))
        assertTrue(text.contains("Maya message number 4"))
        assertFalse(text.contains("Maya message number 5"))
        assertFalse(text.contains("Maya message number 6"))
        assertFalse(text.contains("SECRET LEO MESSAGE"))
    }

    @Test
    fun `small budget truncates every public and private section`() {
        val small = AiMemoryBudget(1_200)
        val publicText = memory().renderPublic(small)
        val privateText = memory().renderPrivateDm(
            character = maya,
            budget = small,
            recentMessagesKeptAsTurns = 2
        )

        assertTrue(publicText.length <= small.totalChars)
        assertTrue(privateText.length <= small.totalChars)
    }

    @Test
    fun `dm snippet keeps recent messages and reports older count`() {
        val snippet = memory().dmSnippet(maya.id, limit = 2)

        assertTrue(snippet.contains("4 earlier messages"))
        assertTrue(snippet.contains("Maya message number 5"))
        assertTrue(snippet.contains("Maya message number 6"))
        assertFalse(snippet.contains("Maya message number 1"))
    }

    @Test
    fun `stored em dashes never reach rendered memory`() {
        val dashPost = recentPost.copy(textContent = "New mugs — still warm from the kiln.")
        val dashComment = comments.single().copy(textContent = "That glaze — gorgeous.")
        val dashEvent = event.copy(
            title = "Pier Art Walk — opening night",
            description = "A pop-up gallery opened — and everyone came.",
            resultDescription = "The crowd loved it — loudly.",
            impactSummary = "The scene buzzed — all week."
        )
        val dashMessages = mayaMessages.mapIndexed { index, message ->
            if (index == 0) message.copy(textContent = "hello — there, early days") else message
        }
        val mem = AiMemorySnapshot(
            userProfile = user,
            characters = listOf(maya, leo),
            historyEntries = listOf(dashEvent, userPost),
            posts = listOf(oldPost, dashPost),
            comments = listOf(dashComment),
            messages = dashMessages + leoMessages,
            nowMs = now
        ).toMemory()

        val public = mem.renderPublic(AiMemoryBudget.STANDARD)
        assertFalse(public.contains('—'))
        assertFalse(public.contains('–'))
        assertTrue(public.contains("New mugs, still warm"))
        assertTrue(public.contains("That glaze, gorgeous."))

        val privateText = mem.renderPrivateDm(
            character = maya,
            budget = AiMemoryBudget.DEEP,
            recentMessagesKeptAsTurns = 2
        )
        assertFalse(privateText.contains('—'))
        assertFalse(privateText.contains('–'))
        assertTrue(privateText.contains("hello, there, early days"))
    }

    @Test
    fun `memory labels entries by simulation day not wall-clock age`() {
        val mem = AiMemorySnapshot(
            userProfile = user,
            characters = listOf(maya, leo),
            historyEntries = listOf(event.copy(dayIndex = 4)),
            posts = listOf(
                oldPost.copy(dayIndex = 2),
                recentPost.copy(dayIndex = 5)
            ),
            comments = comments.map { it.copy(dayIndex = 5) },
            messages = mayaMessages.map { it.copy(dayIndex = 5) },
            nowMs = now,
            currentDay = 5
        ).toMemory()

        val text = mem.renderPublic(AiMemoryBudget.STANDARD)
        assertTrue(text.contains("Day 5 · today"))
        assertTrue(text.contains("Day 2 · 3d ago"))
        assertTrue(text.contains("Day 4 · yesterday"))
    }

    @Test
    fun `excluded post is not repeated in timeline memory`() {
        val text = memory().renderPublic(AiMemoryBudget.STANDARD, excludePostId = recentPost.id)

        assertFalse(text.contains("New mugs are cooling"))
        assertTrue(text.contains("An old film-stock opinion"))
    }
}
