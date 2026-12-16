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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Daily post suggestions are cached per active save slot + simulation day +
 * calendar day. Cached sets load without touching the network (the AI service
 * below has a blank API key, so any generation attempt would fail), and any
 * key mismatch forces regeneration.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PostSuggestionsCacheTest {

    private lateinit var db: AiSocialMediaDatabase
    private lateinit var dao: AiSocialMediaDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var repository: AiSocialMediaRepository

    private val today = LocalDate.now().toEpochDay()
    private val sample = listOf("First idea.", "Second idea.", "Third idea.")

    @Before
    fun setUp() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AiSocialMediaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.aiSocialMediaDao()
        prefs = PreferencesRepository(context)
        prefs.clearPostSuggestions()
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
            proactiveDmDayEndProbability = 0f
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun cachedSuggestionsRequireMatchingSlotSimulationDayAndCalendarDay() = runBlocking {
        prefs.setActiveSlotId("slot_a")
        val day = dao.getCurrentDayOnce()

        prefs.setPostSuggestions(StoredPostSuggestions("slot_a", day, today, sample))

        assertEquals(sample, prefs.postSuggestions.first()?.suggestions)
        assertEquals(sample, repository.cachedPostSuggestions())
        // Non-forced lookup returns the cache without attempting AI generation.
        assertEquals(sample, repository.getOrGeneratePostSuggestions(forceRegenerate = false))

        // Different simulation day invalidates the cache.
        prefs.setPostSuggestions(StoredPostSuggestions("slot_a", day + 1, today, sample))
        assertNull(repository.cachedPostSuggestions())

        // Different save slot invalidates the cache.
        prefs.setPostSuggestions(StoredPostSuggestions("slot_b", day, today, sample))
        assertNull(repository.cachedPostSuggestions())

        // Yesterday's calendar-day cache also invalidates.
        prefs.setPostSuggestions(StoredPostSuggestions("slot_a", day, today - 1, sample))
        assertNull(repository.cachedPostSuggestions())

        // Fewer than three usable options is never treated as a valid cache.
        prefs.setPostSuggestions(StoredPostSuggestions("slot_a", day, today, listOf("Only one.")))
        assertNull(repository.cachedPostSuggestions())
    }

    @Test
    fun failedForcedRegenerationKeepsThePreviousCachedSet() = runBlocking {
        prefs.setActiveSlotId("slot_a")
        val day = dao.getCurrentDayOnce()
        prefs.setPostSuggestions(StoredPostSuggestions("slot_a", day, today, sample))

        val failed = try {
            repository.getOrGeneratePostSuggestions(forceRegenerate = true)
            false
        } catch (e: Exception) {
            true
        }

        assertEquals(true, failed)
        val stored = prefs.postSuggestions.first()
        assertEquals(sample, stored?.suggestions)
        assertEquals(sample, repository.cachedPostSuggestions())
    }

    @Test
    fun clearingSuggestionsRemovesTheStoredRecord() = runBlocking {
        prefs.setActiveSlotId("slot_a")
        val day = dao.getCurrentDayOnce()
        prefs.setPostSuggestions(StoredPostSuggestions("slot_a", day, today, sample))
        assertEquals(sample, prefs.postSuggestions.first()?.suggestions)

        prefs.clearPostSuggestions()

        assertNull(prefs.postSuggestions.first())
        assertNull(repository.cachedPostSuggestions())
    }
}
