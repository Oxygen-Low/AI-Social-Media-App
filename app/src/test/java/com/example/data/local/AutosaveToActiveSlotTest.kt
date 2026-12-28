package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.SocialAiService
import com.example.data.AiSocialMediaRepository
import com.example.data.OxygenItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

    private val maya = OxygenItem("maya", false, "Maya", "Maya", "Artist", "Loves ink")
    private val world = OxygenItem("world", true, "Harbor", "Harbor", "A port", "Tides")

    @Test
    fun repeatedUniverseImportsCreateDistinctSavesAndKeepOriginalTimeline() = runBlocking {
        seedWorld()
        repository.importOxygen(db, listOf(world, maya))
        val first = checkNotNull(prefs.activeSlotId.first())
        assertTrue(first != "slot_1")
        assertTrue(dao.getAllPostsOnce().isEmpty())
        assertEquals("Harbor\n\nA port\n\nTides", dao.getUserProfileOnce()?.universeDescription)
        assertEquals("Loves ink", dao.getAllCharactersOnce().single().loreDescription)
        repository.importOxygen(db, listOf(world))
        assertTrue(first != prefs.activeSlotId.first())
        assertEquals(3, dao.getAllSaveSlotsOnce().size)
        assertTrue(dao.getAllCharactersOnce().isEmpty())
        repository.loadSlot(first)
        assertEquals("Maya", dao.getAllCharactersOnce().single().name)
        repository.loadSlot("slot_1")
        assertEquals("post_1", dao.getAllPostsOnce().single().id)
        assertEquals("char_1", dao.getAllCharactersOnce().single().id)
        assertEquals(DEFAULT_UNIVERSE_DESCRIPTION, dao.getUserProfileOnce()?.universeDescription)
    }

    @Test
    fun characterImportKeepsActiveSlotAndResolvesDuplicateHandles() = runBlocking {
        seedWorld()
        repository.importOxygen(db, listOf(maya, maya.copy(id = "another")))
        assertEquals("slot_1", prefs.activeSlotId.first())
        assertEquals(setOf("maya", "maya_2", "maya_3"), activeSlotSnapshot().characters.map { it.username }.toSet())
        assertEquals(1, activeSlotSnapshot().posts.size)
    }

    @Test
    fun failedUniverseWriteRollsBackWorkspaceAndActiveSlot() = runBlocking {
        seedWorld()
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_import BEFORE INSERT ON save_slots " +
                "WHEN NEW.title = 'Harbor' BEGIN SELECT RAISE(ABORT, 'Rejected'); END"
        )
        assertTrue(runCatching { repository.importOxygen(db, listOf(world, maya)) }.isFailure)
        assertEquals("slot_1", prefs.activeSlotId.first())
        assertEquals(1, dao.getAllSaveSlotsOnce().size)
        assertEquals("char_1", dao.getAllCharactersOnce().single().id)
        assertEquals("post_1", dao.getAllPostsOnce().single().id)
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
                bio = "maya bio", loreDescription = "warm",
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
    fun deletingActiveSlotDoesNotRepointAutosaveAtAnotherSlot() {
        runBlocking {
            seedWorld()
            // More than 3 slots so the active one is deleted, not cleared.
            for (n in 2..4) {
                dao.upsertSaveSlot(
                    SaveSlotEntity(
                        id = "slot_$n", slotNumber = n, title = "Timeline $n",
                        isEmpty = false, snapshotJson = "{}", updatedAt = 300L + n
                    )
                )
            }
            repository.deleteOrClearSlot("slot_1")

            // No active slot: the open timeline stays live but autosave no-ops.
            assertEquals(null, prefs.activeSlotId.first())
            repository.toggleLikePost("post_1")
            assertEquals("{}", dao.getSaveSlotOnce("slot_2")!!.snapshotJson)
        }
    }

    @Test
    fun concurrentLikeTogglesLoseNoTap() {
        runBlocking {
            seedWorld()
            kotlinx.coroutines.coroutineScope {
                repeat(10) {
                    launch(Dispatchers.Default) { repository.toggleLikePost("post_1") }
                }
            }
            // 10 toggles from (unliked, 3) = even count -> back to unliked, 3.
            val post = dao.getPostOnce("post_1")!!
            assertEquals(false, post.isLikedByUser)
            assertEquals(3, post.likeCount)
        }
    }

    @Test
    fun loadingSlotFirstSavesUnsavedLiveDivergence() {
        runBlocking {
            seedWorld()
            // A write that bypassed autosave (e.g. a swallowed autosave failure).
            dao.upsertPost(
                SocialPostEntity(
                    id = "post_live_only", authorId = "char_1", isUserAuthor = false,
                    textContent = "unsaved", createdAt = 2_000L
                )
            )
            dao.upsertSaveSlot(
                SaveSlotEntity(
                    id = "slot_2", slotNumber = 2, title = "Other",
                    isEmpty = false,
                    snapshotJson = SlotSnapshotCodec.encode(
                        WorkspaceSnapshot(
                            userProfile = null, characters = emptyList(), posts = emptyList(),
                            comments = emptyList(), messages = emptyList(), themeName = "MIDNIGHT"
                        )
                    )
                )
            )

            repository.loadSlot("slot_2")

            val saved = SlotSnapshotCodec.decode(dao.getSaveSlotOnce("slot_1")!!.snapshotJson)
            assertTrue(saved.posts.any { it.id == "post_live_only" })
        }
    }

    @Test
    fun deletePostAlsoRemovesItsHistoryEntry() {
        runBlocking {
            seedWorld()
            dao.upsertHistoryEntry(
                HistoryEntryEntity(
                    id = "hist_1", entryType = HistoryEntryType.USER_POST.name,
                    title = "Post", description = "d", resultDescription = "r",
                    impactSummary = "i", linkedPostId = "post_1"
                )
            )

            repository.deletePost("post_1")

            assertEquals(null, dao.getHistoryEntryOnce("hist_1"))
            assertEquals(null, dao.getPostOnce("post_1"))
        }
    }

    @Test
    fun deleteCharacterAlsoRemovesCommentsOnItsPosts() {
        runBlocking {
            seedWorld()
            dao.upsertComment(
                PostCommentEntity(
                    id = "cmt_1", postId = "post_1", authorId = "char_2",
                    isUserAuthor = false, authorName = "Leo", authorUsername = "leo",
                    textContent = "hi"
                )
            )

            repository.deleteCharacter("char_1")

            assertEquals(emptyList<PostCommentEntity>(), dao.getCommentsForPostOnce("post_1"))
            assertEquals(null, dao.getCharacterOnce("char_1"))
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
                bio = "maya bio", loreDescription = "warm",
                avatarPath = null, accentIndex = 0
            )

            assertEquals(
                "unchanged snapshot must not rewrite the slot",
                222L, dao.getSaveSlotOnce("slot_1")!!.updatedAt
            )
        }
    }
}
