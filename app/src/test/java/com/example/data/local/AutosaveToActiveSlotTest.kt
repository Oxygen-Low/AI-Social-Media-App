package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.SocialAiService
import com.example.data.AiSocialMediaRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every mutating action must autosave the live workspace into the active
 * save slot's snapshot, so switching slots (or reloading one later) never
 * loses work done since the last manual "Save Now".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AutosaveToActiveSlotTest {

    private lateinit var context: Context
    private lateinit var db: AiSocialMediaDatabase
    private lateinit var dao: AiSocialMediaDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repository: AiSocialMediaRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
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
            backupManager = BackupManager(context, dao, mediaStore, prefs)
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    /** One character + one unliked post live; slot_1 active but holding a stale "{}" snapshot. */
    private suspend fun seedWorld() {
        dao.upsertUserProfile(
            UserProfileEntity(
                id = 1, name = "Alex Rivera", username = "alex.rivera",
                bio = "bio", updatedAt = 111L
            )
        )
        dao.upsertCharacter(
            AiCharacterEntity(
                id = "char_1", name = "Maya", username = "maya",
                bio = "maya bio", personalityPrompt = "warm",
                isUserCreated = true, createdAt = 500L
            )
        )
        dao.upsertPost(
            SocialPostEntity(
                id = "post_1", authorId = "char_1", isUserAuthor = false,
                textContent = "hello", likeCount = 3, createdAt = 1_000L
            )
        )
        dao.upsertSaveSlot(
            SaveSlotEntity(
                id = "slot_1", slotNumber = 1, title = "Main Timeline",
                isEmpty = false, snapshotJson = "{}", updatedAt = 222L
            )
        )
        prefs.setActiveSlotId("slot_1")
    }

    private suspend fun activeSlotSnapshot(): WorkspaceSnapshot =
        SlotSnapshotCodec.decode(dao.getSaveSlotOnce("slot_1")!!.snapshotJson)

    @Test
    fun toggleLikeAutosavesToActiveSlot() {
        runBlocking {
            seedWorld()

            repository.toggleLikePost("post_1")

            val slot = dao.getSaveSlotOnce("slot_1")!!
            val snapshot = activeSlotSnapshot()
            assertTrue(snapshot.posts.single().isLikedByUser)
            assertEquals(4, snapshot.posts.single().likeCount)
            assertEquals(1, slot.postCount)
            assertTrue("slot updatedAt should move past the stale 222", slot.updatedAt > 222L)
        }
    }

    @Test
    fun publishUserPostAutosavesToActiveSlot() {
        runBlocking {
            seedWorld()
            // No AI reactions: publishing must not need the network.
            prefs.setAutoReactionsEnabled(false)

            val outcome = repository.publishUserPost("My new post", null, null)

            val snapshot = activeSlotSnapshot()
            assertTrue(
                snapshot.posts.any { it.id == outcome.postId && it.isUserAuthor && it.textContent == "My new post" }
            )
            assertTrue(
                snapshot.historyEntries.any { it.linkedPostId == outcome.postId }
            )
        }
    }

    @Test
    fun updateUserProfileAutosavesToActiveSlot() {
        runBlocking {
            seedWorld()

            repository.updateUserProfile(
                name = "Alex Rivera", username = "alex.rivera",
                bio = "brand new bio", loreDescription = "", avatarPath = null
            )

            assertEquals("brand new bio", activeSlotSnapshot().userProfile?.bio)
        }
    }

    @Test
    fun actionWithoutActiveSlotLeavesSlotsUntouched() {
        runBlocking {
            seedWorld()
            prefs.setActiveSlotId(null)

            repository.toggleLikePost("post_1")

            // The action still happened in the live workspace...
            assertTrue(dao.getPostOnce("post_1")!!.isLikedByUser)
            // ...but with no current slot there is nowhere to autosave to.
            val slot = dao.getSaveSlotOnce("slot_1")!!
            assertEquals("{}", slot.snapshotJson)
            assertEquals(222L, slot.updatedAt)
        }
    }

    @Test
    fun autosaveSkipsWriteWhenWorkspaceUnchanged() {
        runBlocking {
            seedWorld()
            // Make slot_1's snapshot exactly match the live workspace.
            val current = WorkspaceSnapshot(
                userProfile = dao.getUserProfileOnce(),
                characters = dao.getAllCharactersOnce(),
                posts = dao.getAllPostsOnce(),
                comments = dao.getAllCommentsOnce(),
                messages = dao.getAllMessagesOnce(),
                historyEntries = dao.getAllHistoryEntriesOnce(),
                themeName = prefs.activeTheme.first().name
            )
            dao.upsertSaveSlot(
                dao.getSaveSlotOnce("slot_1")!!.copy(
                    snapshotJson = SlotSnapshotCodec.encode(current),
                    updatedAt = 222L
                )
            )

            // Re-saving the identical character changes nothing.
            repository.upsertCharacter(
                existingId = "char_1", name = "Maya", username = "maya",
                bio = "maya bio", personalityPrompt = "warm", loreDescription = "",
                avatarPath = null, accentIndex = 0
            )

            assertEquals(
                "unchanged snapshot must not rewrite the slot",
                222L, dao.getSaveSlotOnce("slot_1")!!.updatedAt
            )
        }
    }
}
