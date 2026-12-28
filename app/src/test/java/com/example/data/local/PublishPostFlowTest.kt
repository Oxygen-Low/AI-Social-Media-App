package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.SocialAiService
import com.example.data.AiSocialMediaRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Publishing saves the post first, then fills the same simulation day like a
 * Pulse (reactions to the post, then the day's other posts). These tests use
 * a blank API key so the AI phase fails fast without network access.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PublishPostFlowTest {

    private lateinit var db: AiSocialMediaDatabase
    private lateinit var dao: AiSocialMediaDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repository: AiSocialMediaRepository

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AiSocialMediaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.aiSocialMediaDao()
        prefs = PreferencesRepository(context)
        val mediaStore = LocalMediaStore(context)
        repository = AiSocialMediaRepository(
            dao = dao,
            mediaStore = mediaStore,
            preferences = prefs,
            aiService = SocialAiService(
                beaverApiKeyProvider = { "" },
                hordeApiKeyProvider = { "" }
            ),
            backupManager = BackupManager(context, dao, mediaStore, prefs),
            // Deterministic: never roll a day-end DM in these tests.
            proactiveDmDayEndProbability = 0f
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun seedUserAndCast() {
        dao.upsertUserProfile(
            UserProfileEntity(id = 1, name = "Alex Rivera", username = "alex.rivera", bio = "bio")
        )
        dao.upsertCharacter(
            AiCharacterEntity(
                id = "char_maya", name = "Maya Chen", username = "maya.atelier",
                bio = "ceramics", loreDescription = "warm", isUserCreated = true,
                createdAt = 500L
            )
        )
    }

    @Test
    fun regenerateOnlySelectedCommentAndRejectStaleWrites() = runBlocking {
        seedUserAndCast()
        val post = SocialPostEntity("post", "user", true, "Original")
        val first = PostCommentEntity("first", post.id, "char_maya", false, "Maya", "maya",
            textContent = "Nice!", createdAt = 100, dayIndex = 2, checkpoint = 7)
        val mine = PostCommentEntity("mine", post.id, "user", true, "Me", "me",
            textContent = "Thanks", createdAt = 200)
        val later = first.copy(id = "later", textContent = "See you soon", createdAt = 300)
        val thread = listOf(first, mine, later)
        dao.upsertPost(post)
        dao.upsertComments(thread)
        assertTrue(runCatching { repository.regenerateComment(post.id, first.id) }.isFailure)
        assertEquals(thread, dao.getCommentsForPostOnce(post.id))
        val before = dao.captureBackupRows("dark").workspace
        suspend fun replace(target: PostCommentEntity, parent: SocialPostEntity = post) =
            dao.replaceAiComment(parent.id, parent.authorId, parent.textContent,
                target.id, target.authorId, target.textContent, "Fresh")
        assertEquals(0, replace(mine))
        assertEquals(0, replace(later, post.copy(textContent = "Changed")))
        assertEquals(1, replace(first))
        assertEquals(0, replace(first))
        val after = dao.captureBackupRows("dark").workspace
        dao.replaceWorkspace(after)
        assertEquals(before.copy(comments = listOf(first.copy(textContent = "Fresh"), mine, later)),
            dao.captureBackupRows("dark").workspace)
    }

    @Test
    fun regeneratedCommentMustBeFreshAndFromSameAuthor() {
        val service = SocialAiService({ "" }, { "" })
        val original = PostCommentEntity("a", "p", "maya", false, "Maya", "maya", textContent = "Nice!")
        val thread = listOf(original, original.copy(id = "b", textContent = "Goodbye"))
        fun parse(id: String, text: String) = service.parseRegeneratedComment(
            """{"characterId":"$id","textContent":"$text"}""", original, thread)
        assertEquals("Love the colors!", parse("maya", "Love the colors!"))
        assertTrue(runCatching { parse("other", "Love the colors!") }.isFailure)
        for (text in listOf("", "NICE!", "Goodbye")) {
            assertTrue(runCatching { parse("maya", text) }.isFailure)
        }
    }

    @Test
    fun failedRegenerationKeepsPostAndReplies() = runBlocking {
        seedUserAndCast()
        val post = SocialPostEntity("post", "char_maya", false, "Original")
        val reply = PostCommentEntity("reply", post.id, "me", true, "Me", "me", textContent = "Hi")
        dao.upsertPost(post)
        dao.upsertComment(reply)
        val result = runCatching { repository.regeneratePost(post.id, confirmedReplies = true) }
        assertTrue(result.isFailure)
        assertEquals(post, dao.getPostOnce(post.id))
        assertEquals(listOf(reply), dao.getCommentsForPostOnce(post.id))
    }

    @Test
    fun replacementRequiresConsentAndPreservesTimelinePosition() = runBlocking {
        val post = SocialPostEntity("post", "char_maya", false, "Original", createdAt = 60,
            dayIndex = 2, checkpoint = 7)
        val reply = PostCommentEntity("reply", post.id, "me", true, "Me", "me", textContent = "Hi")
        val fresh = post.copy(textContent = "Fresh", checkpoint = null)
        val comment = reply.copy(id = "fresh", isUserAuthor = false, textContent = "New", dayIndex = 2)
        dao.upsertPosts(listOf(post.copy(id = "before", createdAt = 90), post, post.copy(id = "after", createdAt = 10)))
        dao.upsertComment(reply)
        val result = runCatching { dao.replaceAiPost(post, false) { fresh to listOf(comment) } }
        assertTrue(result.isFailure)
        assertEquals(listOf(reply), dao.getCommentsForPostOnce(post.id))
        dao.replaceAiPost(post, true) { fresh to listOf(comment) }
        assertEquals(listOf("before", "post", "after"), dao.getAllPostsOnce().map { it.id })
        assertEquals(fresh.copy(checkpoint = 7), dao.getPostOnce(post.id))
        assertEquals(listOf(comment.copy(checkpoint = 7)), dao.getCommentsForPostOnce(post.id))
    }

    @Test
    fun publishingWithReactionsDisabledSkipsDayGeneration() {
        runBlocking {
            seedUserAndCast()
            prefs.setAutoReactionsEnabled(false)

            var callbackGenerating: Boolean? = null
            val outcome = repository.publishUserPost("first user post", null, null) { generating ->
                callbackGenerating = generating
            }

            assertEquals(false, callbackGenerating)
            assertNull(outcome.generationError)
            val posts = dao.getAllPostsOnce()
            assertEquals(1, posts.size)
            assertTrue(posts.single().isUserAuthor)
            assertEquals("first user post", posts.single().textContent)
            assertTrue(dao.getAllCommentsOnce().isEmpty())
            assertEquals(outcome.historyEntry.dayIndex, dao.getCurrentDayOnce())
        }
    }

    @Test
    fun publishingSavesThePostBeforeFillingTheDayAndReportsGenerationFailure() {
        runBlocking {
            seedUserAndCast()
            prefs.setAutoReactionsEnabled(true)

            var callbackGenerating: Boolean? = null
            var postVisibleAtCallback = false
            val outcome = repository.publishUserPost("test post", null, null) { generating ->
                callbackGenerating = generating
                postVisibleAtCallback = dao.getAllPostsOnce().any { it.textContent == "test post" }
            }

            // The UI is told to close the composer only after the post is saved,
            // and the AI phase then runs against the same day.
            assertEquals(true, callbackGenerating)
            assertTrue(postVisibleAtCallback)
            assertNotNull(outcome.generationError)

            val post = dao.getPostOnce(outcome.postId)
            assertNotNull(post)
            assertEquals(outcome.historyEntry.dayIndex, post!!.dayIndex)
            // A failed AI phase must not open another day or drop the post.
            assertEquals(post.dayIndex, dao.getCurrentDayOnce())
            assertEquals(1, dao.getAllPostsOnce().size)
        }
    }
}
