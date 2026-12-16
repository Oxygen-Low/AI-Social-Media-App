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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * Simulation days: pre-v10 rows (all stamped Day 1) are backfilled by real
 * calendar date on first launch; each top-level action (here: publishing a
 * post, with AI reactions disabled so no network is needed) opens the next
 * day; the feed window query returns only days at/after the loaded-from day.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DayTimelineTest {

    private lateinit var context: Context
    private lateinit var db: AiSocialMediaDatabase
    private lateinit var dao: AiSocialMediaDao
    private lateinit var repository: AiSocialMediaRepository

    private val zone: ZoneId = ZoneId.systemDefault()

    private fun millisDaysAgo(daysAgo: Long, hour: Int = 12): Long =
        LocalDate.now(zone).minusDays(daysAgo).atTime(hour, 0)
            .atZone(zone).toInstant().toEpochMilli()

    private val user = UserProfileEntity(
        id = 1, name = "Alex Rivera", username = "alex.rivera", bio = "bio"
    )
    private val maya = AiCharacterEntity(
        id = "char_maya", name = "Maya Chen", username = "maya.atelier",
        bio = "ceramics", loreDescription = "warm", isUserCreated = true,
        createdAt = 500L
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AiSocialMediaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.aiSocialMediaDao()
        val prefs = PreferencesRepository(context)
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

    private suspend fun seedLegacyRows() {
        dao.upsertUserProfile(user)
        dao.upsertCharacter(maya)
        dao.upsertPosts(
            listOf(
                SocialPostEntity(
                    id = "post_2d_ago", authorId = maya.id, isUserAuthor = false,
                    textContent = "two days ago", createdAt = millisDaysAgo(2)
                ),
                SocialPostEntity(
                    id = "post_today", authorId = maya.id, isUserAuthor = false,
                    textContent = "today", createdAt = millisDaysAgo(0)
                )
            )
        )
        dao.upsertComments(
            listOf(
                PostCommentEntity(
                    id = "cmt_old", postId = "post_2d_ago", authorId = maya.id,
                    isUserAuthor = false, authorName = maya.name,
                    authorUsername = maya.username, textContent = "old reply",
                    createdAt = millisDaysAgo(2, hour = 13)
                )
            )
        )
        dao.upsertHistoryEntries(
            listOf(
                HistoryEntryEntity(
                    id = "hist_1d_ago", entryType = HistoryEntryType.EVENT.name,
                    title = "Yesterday's event", description = "d",
                    resultDescription = "r", impactSummary = "i",
                    createdAt = millisDaysAgo(1)
                )
            )
        )
        dao.upsertMessages(
            listOf(
                DirectMessageEntity(
                    id = "dm_today", characterId = maya.id, isFromUser = false,
                    textContent = "today dm", createdAt = millisDaysAgo(0, hour = 14)
                )
            )
        )
    }

    @Test
    fun legacyDayOneRowsAreBackfilledByCalendarDate() {
        runBlocking {
            seedLegacyRows()
            // All rows arrive stamped Day 1, as after the v10 migration.
            repository.ensureSeeded()

            val postsById = dao.getAllPostsOnce().associateBy { it.id }
            assertEquals(1, postsById.getValue("post_2d_ago").dayIndex)
            assertEquals(3, postsById.getValue("post_today").dayIndex)
            assertEquals(2, dao.getAllHistoryEntriesOnce().single().dayIndex)
            assertEquals(1, dao.getAllCommentsOnce().single().dayIndex)
            assertEquals(3, dao.getAllMessagesOnce().single().dayIndex)
            assertEquals(3, dao.getCurrentDayOnce())

            // Feed window: fromDay = current day loads only today's post;
            // expanding to Day 2 adds nothing (event-only day), Day 1 the rest.
            assertEquals(
                listOf("post_today"),
                dao.observePostsFromDay(3).first().map { it.id }
            )
            assertEquals(
                listOf("post_today"),
                dao.observePostsFromDay(2).first().map { it.id }
            )
            assertEquals(
                setOf("post_today", "post_2d_ago"),
                dao.observePostsFromDay(1).first().map { it.id }.toSet()
            )
        }
    }

    @Test
    fun publishingAPostOpensANewDayEachTime() {
        runBlocking {
            dao.upsertUserProfile(user)
            dao.upsertCharacter(maya)
            dao.upsertPost(
                SocialPostEntity(
                    id = "post_seed", authorId = maya.id, isUserAuthor = false,
                    textContent = "seed", createdAt = millisDaysAgo(0), dayIndex = 1
                )
            )
            repository.setAutoReactionsEnabled(false)

            val first = repository.publishUserPost("first user post", null, null)
            assertEquals(2, dao.getPostOnce(first.postId)?.dayIndex)
            assertEquals(2, first.historyEntry.dayIndex)
            assertEquals(2, dao.getCurrentDayOnce())

            val second = repository.publishUserPost("second user post", null, null)
            assertEquals(3, dao.getPostOnce(second.postId)?.dayIndex)
            assertEquals(3, dao.getCurrentDayOnce())

            // The pre-existing seed post stays on Day 1.
            assertEquals(1, dao.getPostOnce("post_seed")?.dayIndex)
        }
    }

    @Test
    fun fillingAnAlreadyOpenDayWithAPulseDoesNotOpenAnotherDay() {
        runBlocking {
            dao.upsertUserProfile(user)
            dao.upsertCharacter(maya)
            dao.upsertPost(
                SocialPostEntity(
                    id = "post_seed", authorId = maya.id, isUserAuthor = false,
                    textContent = "seed", createdAt = millisDaysAgo(0), dayIndex = 1
                )
            )
            repository.setAutoReactionsEnabled(false)
            // An event-like action opens a day...
            val opened = repository.publishUserPost("opens a day", null, null)
            val day = opened.historyEntry.dayIndex
            assertEquals(day, dao.getCurrentDayOnce())

            // ...and the Pulse that follows it fills that same day instead of
            // opening another one. (Blank API key: the AI call fails fast.)
            try {
                repository.simulateFeedPulseForDay(day)
            } catch (_: Exception) {
                // The day assignment is what this test checks.
            }
            assertEquals(day, dao.getCurrentDayOnce())
        }
    }
}
