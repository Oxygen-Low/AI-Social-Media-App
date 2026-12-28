package com.example.data

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.room.withTransaction
import com.example.data.local.AiSocialMediaDatabase
import kotlinx.coroutines.NonCancellable
import com.example.ai.AiMemory
import com.example.ai.AiMemoryBudget
import com.example.ai.AiMemorySnapshot
import com.example.ai.AutoAccountSpec
import com.example.ai.POST_SUGGESTION_COUNT
import com.example.ai.RelationshipImpact
import com.example.ai.SocialAiService
import com.example.ai.softenDashes
import com.example.ai.stripNonCustomMentions
import com.example.data.local.AccountThought
import com.example.ai.GeneratedPostDraft
import com.example.data.local.AiCharacterEntity
import com.example.data.local.DEFAULT_UNIVERSE_DESCRIPTION
import com.example.data.local.DirectMessageEntity
import com.example.data.local.EventCategory
import com.example.data.local.EventOptionSpec
import com.example.data.local.GenerationProgress
import com.example.data.local.GlobalSettings
import com.example.data.local.HistoryEntryEntity
import com.example.data.local.HistoryEntryType
import com.example.data.local.HistoryJsonCodec
import com.example.data.local.ImageStatus
import com.example.data.local.LocalMediaStore
import com.example.data.local.AiSocialMediaDao
import com.example.data.local.PhotoGenMode
import com.example.data.local.PostCommentEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.RandomEventDraft
import com.example.data.local.RelationshipTitleType
import com.example.data.local.SaveSlotEntity
import com.example.data.local.SeedInitializer
import com.example.data.local.SlotSnapshotCodec
import com.example.data.local.SocialPostEntity
import com.example.data.local.StoredPostSuggestions
import com.example.data.local.UserProfileEntity
import com.example.data.local.WorkspaceSnapshot
import com.example.data.local.regeneratedRelationships
import com.example.ui.theme.AppThemeOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

private const val TAG = "AiSocialMediaRepository"
private const val MAX_RETAINED_AUTO_ACCOUNTS = 12

enum class NewSlotMode {
    CLONE_CURRENT,
    FRESH_STARTER,
    BLANK_SLATE
}

data class PublishPostOutcome(
    val postId: String,
    val historyEntry: HistoryEntryEntity,
    val bannerPreview: String,
    /** Non-null when the post saved but its AI reactions/day fill failed. */
    val generationError: String? = null
)

data class ResolvedEventOutcome(
    val entry: HistoryEntryEntity,
    val shortPopupSummary: String
)

/** Counts reported after [AiSocialMediaRepository.resetCurrentTimeline]. */
data class ResetTimelineOutcome(
    val keptCharacterCount: Int,
    val removedCharacterCount: Int
)

private data class CommentTopUpPlan(
    val post: SocialPostEntity,
    val author: AiCharacterEntity,
    val minNeeded: Int,
    val maxNeeded: Int,
    val existingTexts: List<String>
)

data class ProactiveDmOutcome(
    val character: AiCharacterEntity,
    val message: DirectMessageEntity
)

class AiSocialMediaRepository(
    private val dao: AiSocialMediaDao,
    private val mediaStore: LocalMediaStore,
    private val preferences: PreferencesRepository,
    private val aiService: SocialAiService,
    private val backupManager: com.example.data.local.BackupManager,
    private val proactiveDmDayEndProbability: Float = 0.5f
) {
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Serializes every capture/write of a save-slot snapshot and every slot
     * switch (load, fresh start, delete, restore). An autosave must never
     * capture the incoming workspace between a load's `replaceWorkspace()`
     * and its `setActiveSlotId()` and write it into the previous slot, nor
     * race a rename/delete with a stale slot row.
     */
    private val slotSaveMutex = Mutex()
    private val postSuggestionsMutex = Mutex()

    /**
     * Bumped whenever the live workspace is replaced (slot load/fresh/
     * restore/reset). Long-running AI operations capture it at start and skip
     * their writes if it changed meanwhile, so a slot switch mid-generation
     * can never write the previous slot's results into the new one.
     */
    private val workspaceEpoch = AtomicLong(0)

    /** Current workspace epoch (see [workspaceEpoch]); the ViewModel uses it
     *  to discard completions of generations started before a slot switch. */
    fun currentWorkspaceEpoch(): Long = workspaceEpoch.get()

    private fun bumpWorkspaceEpoch() {
        workspaceEpoch.incrementAndGet()
    }

    private fun epochUnchanged(startedEpoch: Long): Boolean =
        workspaceEpoch.get() == startedEpoch

    // --- Simulation days -----------------------------------------------------
    // A "day" is one top-level generation action: a feed Pulse batch, a user
    // post (+ its reactions), or a resolved event. Comments, likes and DM
    // replies do not advance the day; they stamp the currently open one.
    // currentDay is derived from the rows (MAX(dayIndex)); lastAssignedDay
    // only guards two actions racing to open the same next day before either
    // has inserted its rows. It is invalidated whenever the live workspace
    // is replaced (slot load/fresh/restore/reset/backfill).
    private val dayLock = Any()
    private var lastAssignedDay: Int? = null

    private val _proactiveDmEvents =
        MutableSharedFlow<ProactiveDmOutcome>(extraBufferCapacity = 1)

    /** Proactive DMs generated at day-end in the background (see endOfDay). */
    val proactiveDmEvents: SharedFlow<ProactiveDmOutcome> = _proactiveDmEvents

    private fun invalidateDayCache() {
        synchronized(dayLock) { lastAssignedDay = null }
    }

    /** The day new top-level content belongs to: opens the next day and
     *  schedules the previous day's proactive-DM roll in the background. */
    private suspend fun beginNewDay(): Int {
        val daoCurrentDay = dao.getCurrentDayOnce()
        val assigned = synchronized(dayLock) { lastAssignedDay }
        if (daoCurrentDay <= 1 && assigned == null) {
            // Nothing has happened yet (blank timeline): the first action
            // is Day 1 itself, and there is no previous day to end.
            val hasDayOneActivity = dao.countPostsForDay(1) +
                dao.countHistoryForDay(1) > 0
            if (!hasDayOneActivity) {
                synchronized(dayLock) { lastAssignedDay = 1 }
                return 1
            }
        }
        val endedSlotId = preferences.activeSlotId.first()
        val (newDay, endedDay) = synchronized(dayLock) {
            val next = maxOf(daoCurrentDay, lastAssignedDay ?: 0) + 1
            lastAssignedDay = next
            next to (next - 1)
        }
        val epoch = currentWorkspaceEpoch()
        backgroundScope.launch {
            try {
                endOfDay(endedDay, endedSlotId, epoch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Day-end proactive DM skipped for day=$endedDay", e)
            }
        }
        return newDay
    }

    /** Day that non-top-level activity (comments, DM replies) stamps now. */
    private suspend fun currentDayForStamping(): Int {
        val daoCurrentDay = dao.getCurrentDayOnce()
        return synchronized(dayLock) {
            maxOf(daoCurrentDay, lastAssignedDay ?: 0, 1)
        }
    }

    /**
     * The one moment proactive DMs may fire: a day has just ended because a
     * new top-level action opened the next one. At most one roll per ended
     * day, only when that day actually had activity, and only into the save
     * slot that was active when the day ended.
     */
    private suspend fun endOfDay(
        endedDay: Int,
        expectedActiveSlotId: String?,
        epoch: Long
    ): ProactiveDmOutcome? {
        if (endedDay < 1) return null
        if (!preferences.globalSettings.first().proactiveDmsEnabled) return null
        if (Random.nextFloat() >= proactiveDmDayEndProbability) return null
        val activity = dao.countPostsForDay(endedDay) +
            dao.countHistoryForDay(endedDay) +
            dao.countCommentsForDay(endedDay) +
            dao.countMessagesForDay(endedDay)
        if (activity == 0) return null
        val outcome = triggerProactiveDm(
            triggerContext = buildDayEndContext(endedDay),
            force = true,
            dayIndex = endedDay,
            expectedActiveSlotId = expectedActiveSlotId,
            startedEpoch = epoch
        )
        if (outcome != null) _proactiveDmEvents.tryEmit(outcome)
        return outcome
    }

    private suspend fun buildDayEndContext(endedDay: Int): String {
        val dayPosts = dao.getAllPostsOnce()
            .filter { it.dayIndex == endedDay }
            .sortedBy { it.createdAt }
            .take(6)
        val dayHistory = dao.getAllHistoryEntriesOnce()
            .filter { it.dayIndex == endedDay }
            .sortedBy { it.createdAt }
            .take(4)
        return buildString {
            append("Day $endedDay just ended in this universe.")
            if (dayPosts.isNotEmpty()) {
                append(" Posts made today: ")
                append(dayPosts.joinToString(" | ") {
                    "\"${it.textContent.replace(Regex("\\s+"), " ").take(140)}\""
                })
                append(".")
            }
            if (dayHistory.isNotEmpty()) {
                append(" Events/outcomes today: ")
                append(dayHistory.joinToString(" | ") {
                    "\"${it.title}\" (${it.impactSummary.take(120)})"
                })
                append(".")
            }
            append(
                " Someone with a real reason to follow up on today messages " +
                    "the player first as the new day begins."
            )
        }
    }

    /**
     * One-time (idempotent) backfill for pre-v10 rows, which were all
     * stamped day 1 by the migration or decoded from old snapshot/backup
     * JSON: when the top-level timeline spans more than one real calendar
     * date, assign Day 1, 2, … by ascending date. Comments inherit their
     * post's day; DMs take the latest top-level day on or before their date.
     * No-op once any day > 1 exists.
     */
    private suspend fun backfillLegacyDayIndices() {
        val posts = dao.getAllPostsOnce()
        val history = dao.getAllHistoryEntriesOnce()
        val topLevelTimes = posts.map { it.createdAt } +
            history.filter { it.entryType != HistoryEntryType.USER_POST.name }
                .map { it.createdAt }
        if (topLevelTimes.isEmpty()) return
        val maxDay = (posts.map { it.dayIndex } + history.map { it.dayIndex })
            .maxOrNull() ?: 1
        if (maxDay > 1) return

        // Local-midnight epoch millis as the date key. Calendar (not
        // java.time) because minSdk is 24 and java.time needs API 26 or
        // core-library desugaring.
        fun dateOf(ms: Long): Long {
            val calendar = java.util.Calendar.getInstance()
            calendar.timeInMillis = ms
            calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
            calendar.set(java.util.Calendar.MINUTE, 0)
            calendar.set(java.util.Calendar.SECOND, 0)
            calendar.set(java.util.Calendar.MILLISECOND, 0)
            return calendar.timeInMillis
        }

        val distinctDates = topLevelTimes.map(::dateOf).distinct().sorted()
        if (distinctDates.size <= 1) return
        val dayByDate = distinctDates.mapIndexed { index, date -> date to (index + 1) }.toMap()
        fun floorDayFor(date: Long): Int =
            dayByDate.entries.lastOrNull { it.key <= date }?.value ?: 1

        val postDayById = posts.associate { it.id to (dayByDate[dateOf(it.createdAt)] ?: 1) }
        val updatedPosts = posts.mapNotNull { post ->
            val day = postDayById.getValue(post.id)
            if (day == post.dayIndex) null else post.copy(dayIndex = day)
        }
        val updatedHistory = history.mapNotNull { entry ->
            val day = if (entry.entryType == HistoryEntryType.USER_POST.name) {
                entry.linkedPostId?.let { postDayById[it] }
                    ?: floorDayFor(dateOf(entry.createdAt))
            } else {
                dayByDate[dateOf(entry.createdAt)] ?: floorDayFor(dateOf(entry.createdAt))
            }
            if (day == entry.dayIndex) null else entry.copy(dayIndex = day)
        }
        val updatedComments = dao.getAllCommentsOnce().mapNotNull { comment ->
            val day = postDayById[comment.postId] ?: floorDayFor(dateOf(comment.createdAt))
            if (day == comment.dayIndex) null else comment.copy(dayIndex = day)
        }
        val updatedMessages = dao.getAllMessagesOnce().mapNotNull { message ->
            val day = floorDayFor(dateOf(message.createdAt))
            if (day == message.dayIndex) null else message.copy(dayIndex = day)
        }
        // One transaction: a kill mid-backfill would otherwise leave posts
        // re-dated while history/comments/messages stay on Day 1, and the
        // maxDay guard above would make that corruption permanent.
        dao.applyLegacyDayBackfill(updatedPosts, updatedHistory, updatedComments, updatedMessages)
        if (updatedPosts.isNotEmpty() || updatedHistory.isNotEmpty() ||
            updatedComments.isNotEmpty() || updatedMessages.isNotEmpty()
        ) {
            invalidateDayCache()
        }
    }

    // --- Generation progress + background image queue -------------------------
    // Text generation drives the loading card; once it finishes the card goes
    // away (isTextPhase=false) while queued post images keep generating in
    // backgroundScope and their posts show their position in imageQueue.

    private val generationProgressLock = Any()
    private val _generationProgress = MutableStateFlow<GenerationProgress?>(null)
    val generationProgress: StateFlow<GenerationProgress?> = _generationProgress.asStateFlow()

    private val imageQueueLock = Any()
    private val imageQueue = mutableListOf<String>()
    private val _imageQueuePositions = MutableStateFlow<Map<String, Int>>(emptyMap())
    val imageQueuePositions: StateFlow<Map<String, Int>> = _imageQueuePositions.asStateFlow()

    private fun setGenerationProgress(progress: GenerationProgress?) {
        synchronized(generationProgressLock) {
            _generationProgress.value = progress
        }
    }

    /** Text items already completed in the current progress run, if any. */
    private fun currentTextDone(): Int = synchronized(generationProgressLock) {
        _generationProgress.value?.textDone ?: 0
    }

    private fun updateGenerationProgress(transform: (GenerationProgress) -> GenerationProgress) {
        synchronized(generationProgressLock) {
            val current = _generationProgress.value ?: return
            _generationProgress.value = transform(current)
        }
    }

    /** Text-only runs (events) end here; feed pulses clear via their image phase. */
    private fun finishTextGenerationProgress() {
        synchronized(generationProgressLock) {
            val current = _generationProgress.value ?: return
            if (current.imagesTotal == 0 || current.imagesDone >= current.imagesTotal) {
                _generationProgress.value = null
            }
        }
    }

    private fun onPostImageFinished() {
        synchronized(generationProgressLock) {
            val current = _generationProgress.value ?: return
            val updated = current.copy(
                imagesDone = (current.imagesDone + 1).coerceAtMost(
                    maxOf(current.imagesTotal, current.imagesDone + 1)
                )
            )
            _generationProgress.value =
                if (!updated.isTextPhase && updated.imagesTotal > 0 &&
                    updated.imagesDone >= updated.imagesTotal
                ) {
                    null
                } else {
                    updated
                }
        }
    }

    private fun enqueuePostImage(postId: String) {
        synchronized(imageQueueLock) {
            if (postId !in imageQueue) {
                imageQueue += postId
                _imageQueuePositions.value =
                    imageQueue.mapIndexed { index, id -> id to (index + 1) }.toMap()
            }
        }
    }

    private fun dequeuePostImage(postId: String) {
        synchronized(imageQueueLock) {
            if (imageQueue.remove(postId)) {
                _imageQueuePositions.value =
                    imageQueue.mapIndexed { index, id -> id to (index + 1) }.toMap()
            }
        }
    }

    val userProfile: Flow<UserProfileEntity?> = dao.observeUserProfile()
    val characters: Flow<List<AiCharacterEntity>> = dao.observeAllCharacters()
    val posts: Flow<List<SocialPostEntity>> = dao.observeAllPosts()
    val allComments: Flow<List<PostCommentEntity>> = dao.observeAllComments()
    val allMessages: Flow<List<DirectMessageEntity>> = dao.observeAllMessages()
    val currentDay: Flow<Int> = dao.observeCurrentDay()
    val firstDay: Flow<Int> = dao.observeFirstDay()
    val allPostIds: Flow<Set<String>> = dao.observeAllPostIds().map { it.toSet() }
    val historyEntries: Flow<List<HistoryEntryEntity>> = dao.observeAllHistoryEntries()
    val saveSlots: Flow<List<SaveSlotEntity>> = dao.observeAllSaveSlots()
    val globalSettings: Flow<GlobalSettings> = preferences.globalSettings
    val activeTheme: Flow<AppThemeOption> = preferences.activeTheme
    val activeSlotId: Flow<String?> = preferences.activeSlotId
    val hasCompletedOnboarding: Flow<Boolean> = preferences.hasCompletedOnboarding

    fun observeCharacter(characterId: String): Flow<AiCharacterEntity?> =
        dao.observeCharacter(characterId)

    fun observePost(postId: String): Flow<SocialPostEntity?> =
        dao.observePost(postId)

    fun observeCommentsForPost(postId: String): Flow<List<PostCommentEntity>> =
        dao.observeCommentsForPost(postId)

    fun observeMessagesForCharacter(characterId: String): Flow<List<DirectMessageEntity>> =
        dao.observeMessagesForCharacter(characterId)

    /** Feed window: posts from [fromDay] onward (older days load on scroll). */
    fun observePostsFromDay(fromDay: Int): Flow<List<SocialPostEntity>> =
        dao.observePostsFromDay(fromDay)

    fun observeCommentsForPosts(postIds: List<String>): Flow<List<PostCommentEntity>> =
        if (postIds.isEmpty()) flowOf(emptyList())
        else dao.observeCommentsForPosts(postIds)

    fun observePostsByAuthor(authorId: String): Flow<List<SocialPostEntity>> =
        dao.observePostsByAuthor(authorId)

    fun observeUserPosts(): Flow<List<SocialPostEntity>> = dao.observeUserPosts()

    suspend fun ensureSeeded() {
        slotSaveMutex.withLock {
            SeedInitializer.ensureSeeded(dao, mediaStore, preferences)
            // A previous process may have died mid image generation; the
            // rows would otherwise shimmer forever with no retry affordance.
            dao.failStuckGeneratingPosts()
            // First launch after the v10 migration (or a fresh install):
            // spread pre-day rows stamped 1 across their real calendar days.
            backfillLegacyDayIndices()
        }
    }

    // --- Backup & Restore (see BackupManager / BackupArchive) ---------------

    /** Writes a full backup zip (workspace, save slots, settings, photos). */
    suspend fun exportBackupTo(output: OutputStream): Long =
        backupManager.exportToStream(output)

    /** Safety backup in files/backups/ (before updates and restores). */
    suspend fun createInternalBackup(reason: String): File =
        backupManager.createInternalBackup(reason)

    fun latestInternalBackup(): com.example.data.local.InternalBackupInfo? =
        backupManager.latestInternalBackup()

    /** Every on-device backup, newest first (backup manager list). */
    fun listInternalBackups(): List<com.example.data.local.InternalBackupInfo> =
        backupManager.listInternalBackups()

    /** Bumped whenever the on-device backup list changes. */
    val internalBackupsRevision: Flow<Long> = backupManager.internalBackupsRevision

    /** Deletes an on-device backup file created by [createInternalBackup]. */
    fun deleteInternalBackup(file: File): Boolean = backupManager.deleteInternalBackup(file)

    /**
     * After every save-slot save, snapshot a full backup in the background.
     * Fire-and-forget: the save itself has already committed, so a slow or
     * failed backup must never block or fail the user's save — it is logged
     * and the next save (or weekly/pre-update backup) covers it.
     */
    private fun backupAfterSlotSave() {
        backgroundScope.launch {
            runCatching { backupManager.createInternalBackup("slot-save") }
                .onFailure { Log.w(TAG, "Automatic backup after slot save failed", it) }
        }
    }

    /** Manifest of a candidate backup file, for the confirm-before-restore UI. */
    fun inspectBackup(file: File): com.example.data.local.BackupManifest =
        backupManager.inspect(file)

    /** Restores a backup, taking a safety backup of current data first. */
    suspend fun restoreBackupFrom(file: File) {
        // Hold the slot lock across the whole restore so a concurrent
        // autosave cannot snapshot the restored workspace into the
        // pre-restore active slot (see slotSaveMutex).
        slotSaveMutex.withLock {
            backupManager.restoreFromFile(file)
            bumpWorkspaceEpoch()
            invalidateDayCache()
            // Backups predating simulation days decode every row as Day 1.
            backfillLegacyDayIndices()
            // The backup may hold posts stuck in GENERATING from a killed run.
            dao.failStuckGeneratingPosts()
            preferences.clearPostSuggestions()
        }
    }

    /** Weekly background safety backup when none is recent. */
    suspend fun maybeCreateScheduledBackup() = backupManager.maybeCreateScheduledBackup()

    suspend fun setTheme(theme: AppThemeOption) {
        preferences.setTheme(theme)
        // The slot snapshot records the theme name, so keep the active
        // slot's copy in step (autosave skips the write if unchanged).
        autosaveCurrentToActiveSlot()
    }

    suspend fun setPhotoGenMode(mode: PhotoGenMode) {
        preferences.setPhotoGenMode(mode)
    }

    suspend fun setAutoReactionsEnabled(enabled: Boolean) {
        preferences.setAutoReactionsEnabled(enabled)
    }

    suspend fun setProactiveDmsEnabled(enabled: Boolean) {
        preferences.setProactiveDmsEnabled(enabled)
    }

    suspend fun setConfirmBeforeSwitchingSaves(enabled: Boolean) {
        preferences.setConfirmBeforeSwitchingSaves(enabled)
    }

    suspend fun setShowTrendingTags(enabled: Boolean) {
        preferences.setShowTrendingTags(enabled)
    }

    suspend fun setAutoCheckForUpdates(enabled: Boolean) {
        preferences.setAutoCheckForUpdates(enabled)
    }

    suspend fun setDismissedUpdateVersionCode(versionCode: Int) {
        preferences.setDismissedUpdateVersionCode(versionCode)
    }

    suspend fun setBeaverNetApiKey(apiKey: String) {
        preferences.setBeaverNetApiKey(apiKey)
    }

    suspend fun setHordeApiKey(apiKey: String) {
        preferences.setHordeApiKey(apiKey)
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        preferences.setOnboardingCompleted(completed)
    }

    suspend fun savePickedImage(uri: Uri, prefix: String): String? {
        return mediaStore.saveUri(uri, prefix)
    }

    suspend fun saveBitmap(bitmap: Bitmap, prefix: String): String {
        return mediaStore.saveBitmap(bitmap, prefix)
    }

    suspend fun updateUserProfile(
        name: String,
        username: String,
        bio: String,
        loreDescription: String,
        avatarPath: String?
    ) {
        val existing = dao.getUserProfileOnce()
        val cleanName = name.trim().ifBlank { "User" }
        val cleanHandle = sanitizeUsername(username)
        val cleanBio = bio.trim()
        val cleanLore = loreDescription.trim()
        dao.upsertUserProfile(
            UserProfileEntity(
                id = 1,
                name = cleanName,
                username = cleanHandle,
                bio = cleanBio,
                avatarPath = avatarPath,
                universeDescription = existing?.universeDescription ?: DEFAULT_UNIVERSE_DESCRIPTION,
                loreDescription = cleanLore,
                updatedAt = System.currentTimeMillis()
            )
        )
        if (existing == null || existing.name != cleanName ||
            existing.username != cleanHandle || existing.bio != cleanBio ||
            existing.loreDescription != cleanLore
        ) {
            preferences.clearPostSuggestions()
        }
        autosaveCurrentToActiveSlot()
    }

    suspend fun updateUniverseDescription(universeDescription: String) {
        val existing = dao.getUserProfileOnce()
        val cleanUniverse = universeDescription.trim().ifBlank { DEFAULT_UNIVERSE_DESCRIPTION }
        if (existing?.universeDescription != cleanUniverse) {
            preferences.clearPostSuggestions()
        }
        val updatedUser = (existing ?: UserProfileEntity(
            id = 1,
            name = "Alex Rivera",
            username = "alex.rivera",
            bio = "Collecting quiet mornings, good playlists, and candid moments."
        )).copy(
            universeDescription = cleanUniverse,
            updatedAt = System.currentTimeMillis()
        )
        dao.upsertUserProfile(updatedUser)

        val currentSlotId = preferences.activeSlotId.first()
        if (!currentSlotId.isNullOrBlank()) {
            val slot = dao.getSaveSlotOnce(currentSlotId)
            if (slot != null && !slot.isEmpty) {
                dao.upsertSaveSlot(slot.copy(universeDescription = cleanUniverse))
            }
        }
        // Also sync the universe inside the slot's snapshot (and previews).
        autosaveCurrentToActiveSlot()
    }

    suspend fun upsertCharacter(
        existingId: String?,
        name: String,
        username: String,
        bio: String,
        loreDescription: String,
        avatarPath: String?,
        accentIndex: Int
    ): AiCharacterEntity {
        val id = existingId ?: "char_${UUID.randomUUID().toString()}"
        val existing = if (existingId != null) dao.getCharacterOnce(existingId) else null
        val cleanName = name.trim().ifBlank { "New AI Social Media" }
        val cleanHandle = sanitizeUsername(username.ifBlank { cleanName })
        val entity = AiCharacterEntity(
            id = id,
            name = cleanName,
            username = cleanHandle,
            bio = bio.trim(),
            loreDescription = loreDescription.trim(),
            avatarPath = avatarPath,
            accentIndex = accentIndex,
            followerCount = existing?.followerCount ?: (850..5200).random(),
            isFollowing = existing?.isFollowing ?: true,
            isAutoGenerated = existing?.isAutoGenerated ?: false,
            isRetained = existing?.isRetained ?: true,
            isNewsAccount = existing?.isNewsAccount ?: false,
            isUserCreated = existing?.isUserCreated ?: true,
            relationshipScore = existing?.relationshipScore ?: 0,
            relationshipTitle = existing?.relationshipTitle ?: "New Acquaintance",
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        dao.upsertCharacter(entity)
        preferences.clearPostSuggestions()
        autosaveCurrentToActiveSlot()
        return entity
    }

    suspend fun deleteCharacter(characterId: String) {
        val character = dao.getCharacterOnce(characterId)
        // Media that may become orphaned with this character.
        val mediaCandidates = buildList {
            character?.avatarPath?.let { add(it) }
            dao.getAllPostsOnce().filter { it.authorId == characterId }
                .mapNotNullTo(this) { it.imagePath }
            dao.getAllCommentsOnce().filter { it.authorId == characterId }
                .mapNotNullTo(this) { it.authorAvatarPath }
        }.distinct()
        // Atomic: its posts, those posts' comments, its DM thread, itself.
        dao.deleteCharacterCascade(characterId)
        preferences.clearPostSuggestions()
        autosaveCurrentToActiveSlot()
        // Only after the DB no longer references them (and no other slot does).
        mediaCandidates.forEach { path ->
            if (!isMediaStillReferenced(path)) mediaStore.deleteFile(path)
        }
    }

    suspend fun generateCharacterPortrait(
        name: String,
        bio: String,
        loreDescription: String,
        visualHint: String
    ): String {
        val universe = dao.getUserProfileOnce()?.universeDescription ?: DEFAULT_UNIVERSE_DESCRIPTION
        val bitmap = aiService.generateCharacterPortrait(
            name = name,
            bio = bio,
            loreDescription = loreDescription,
            visualStyleHint = visualHint,
            universeDescription = universe
        )
        return mediaStore.saveBitmap(bitmap, "portrait")
    }

    suspend fun toggleLikePost(postId: String) {
        // Atomic single-statement toggle: a double-tap can't lose a tap.
        dao.toggleLikePost(postId)
        autosaveCurrentToActiveSlot()
    }

    suspend fun toggleRepost(postId: String) {
        dao.toggleRepostPost(postId)
        autosaveCurrentToActiveSlot()
    }

    suspend fun rewindToHistoryEntry(entryId: String, expectedEpoch: Long = currentWorkspaceEpoch()) {
        slotSaveMutex.withLock {
            check(epochUnchanged(expectedEpoch) &&
                dao.getHistoryEntryOnce(entryId)?.entryType == HistoryEntryType.EVENT.name
            ) { "This event is no longer available." }
            val slot = preferences.activeSlotId.first()?.takeIf { it.isNotBlank() }
            val theme = preferences.activeTheme.first().name
            backupManager.createInternalBackup("pre-rewind")
            val images = dao.rewind(entryId, slot, theme)
            bumpWorkspaceEpoch()
            invalidateDayCache()
            // Cleanup is best effort. A file error must not report the committed rewind as failed.
            runCatching { preferences.clearPostSuggestions() }
                .onFailure { Log.w(TAG, "Could not clear suggestions after rewind", it) }
            if (images.isNotEmpty()) runCatching {
                withContext(Dispatchers.IO) {
                    val slots = dao.getAllSaveSlotsOnce().map { it.snapshotJson }
                    val retained = buildSet {
                        addAll(mediaPathsInSnapshots(slots))
                        dao.getUserProfileOnce()?.avatarPath?.let { add(it) }
                        dao.getAllCharactersOnce().mapNotNullTo(this) { it.avatarPath }
                        dao.getAllPostsOnce().mapNotNullTo(this) { it.imagePath }
                        dao.getAllCommentsOnce().mapNotNullTo(this) { it.authorAvatarPath }
                    }
                    images.filter { it !in retained && slots.none { json -> snapshotJsonReferencesPath(json, it) } }
                        .forEach { mediaStore.deleteFile(it) }
                }
            }.onFailure { Log.w(TAG, "Could not clean up rewind media", it) }
        }
    }

    suspend fun deletePost(postId: String) {
        val post = dao.getPostOnce(postId)
        val path = post?.imagePath
        // Rows first, atomically (comments + history entry + post), then save
        // the slot, and only then touch the media file: a crash in between
        // must never leave a READY post pointing at a deleted image.
        dao.deletePostCascade(postId)
        autosaveCurrentToActiveSlot()
        if (!path.isNullOrBlank() && !isMediaStillReferenced(path)) {
            mediaStore.deleteFile(path)
        }
    }

    /** Whether [path] is still used by the live workspace or by any save
     *  slot's snapshot (decoded or raw-JSON form). */
    private suspend fun isMediaStillReferenced(path: String): Boolean {
        if (path.isBlank()) return false
        if (dao.getUserProfileOnce()?.avatarPath == path) return true
        if (dao.getAllCharactersOnce().any { it.avatarPath == path }) return true
        if (dao.getAllPostsOnce().any { it.imagePath == path }) return true
        if (dao.getAllCommentsOnce().any { it.authorAvatarPath == path }) return true
        val slotSnapshots = dao.getAllSaveSlotsOnce()
            .filter { !it.isEmpty }
            .map { it.snapshotJson }
        return path in mediaPathsInSnapshots(slotSnapshots) ||
            slotSnapshots.any { snapshotJsonReferencesPath(it, path) }
    }

    // --- Save Slot Operations ---

    private suspend fun captureCurrentSnapshot(): WorkspaceSnapshot {
        val user = dao.getUserProfileOnce()
        val chars = dao.getAllCharactersOnce()
        val posts = dao.getAllPostsOnce()
        val comments = dao.getAllCommentsOnce()
        val messages = dao.getAllMessagesOnce()
        val history = dao.getAllHistoryEntriesOnce()
        val theme = preferences.activeTheme.first()
        return WorkspaceSnapshot(
            userProfile = user,
            characters = chars,
            posts = posts,
            comments = comments,
            messages = messages,
            historyEntries = history,
            themeName = theme.name
        )
    }

    /**
     * Captures the live workspace and writes it into [slotId]'s snapshot.
     * Must be called with [slotSaveMutex] held. Skips the write (and keeps
     * the slot's `updatedAt`) when the encoded snapshot and all derived
     * preview fields are already identical, so no-change actions stay cheap.
     * Never creates an internal backup: that is reserved for explicit saves
     * (see [saveCurrentToSlot]) so autosaving after every tap cannot thrash
     * the capped on-device backup list.
     */
    private suspend fun writeCurrentSnapshotToSlotLocked(
        slotId: String,
        titleOverride: String? = null,
        notesOverride: String? = null,
        activateSlot: Boolean = true
    ): SaveSlotEntity? {
        val existing = dao.getSaveSlotOnce(slotId) ?: return null
        val snapshot = captureCurrentSnapshot()
        // Whole-workspace JSON encoding is CPU work; keep it off the main thread.
        val encoded = withContext(Dispatchers.Default) { SlotSnapshotCodec.encode(snapshot) }
        val resolvedTitle = titleOverride?.trim()?.takeIf { it.isNotBlank() }
            ?: if (existing.isEmpty && existing.title.startsWith("Save Slot")) {
                "Timeline ${existing.slotNumber}"
            } else {
                existing.title
            }
        val resolvedNotes = notesOverride?.trim() ?: existing.notes
        if (!existing.isEmpty && existing.snapshotJson == encoded &&
            existing.title == resolvedTitle && existing.notes == resolvedNotes
        ) {
            if (activateSlot) preferences.setActiveSlotId(slotId)
            return existing
        }
        val updated = existing.copy(
            title = resolvedTitle,
            notes = resolvedNotes,
            universeDescription = snapshot.userProfile?.universeDescription ?: DEFAULT_UNIVERSE_DESCRIPTION,
            isEmpty = false,
            previewUserName = snapshot.userProfile?.name ?: "User",
            previewUserUsername = snapshot.userProfile?.username ?: "user",
            previewUserAvatarPath = snapshot.userProfile?.avatarPath,
            characterCount = snapshot.characters.count { !it.isAutoGenerated && !it.isNewsAccount },
            postCount = snapshot.posts.size,
            messageCount = snapshot.messages.size,
            themeName = snapshot.themeName,
            snapshotJson = encoded,
            updatedAt = System.currentTimeMillis()
        )
        dao.upsertSaveSlot(updated)
        if (activateSlot) preferences.setActiveSlotId(slotId)
        return updated
    }

    /**
     * Autosaves the live workspace to the currently active slot. Called at
     * the end of every mutating action (post, event, comment/reply, DM,
     * feed pulse, likes, edits, ...) — and right after the first insert of
     * multi-step actions, so partially completed work (e.g. a post whose
     * AI reactions failed) still reaches the slot. No-op when no slot is
     * active or it no longer exists. A failed autosave is logged, never
     * thrown: the live workspace is already committed, and the next action
     * (or a manual Save) re-captures it.
     */
    private suspend fun autosaveCurrentToActiveSlot() {
        try {
            slotSaveMutex.withLock {
                val slotId = preferences.activeSlotId.first()?.takeIf { it.isNotBlank() }
                    ?: return@withLock
                writeCurrentSnapshotToSlotLocked(slotId, activateSlot = false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Autosave to active slot failed", e)
        }
    }

    suspend fun saveCurrentToSlot(
        slotId: String,
        titleOverride: String? = null,
        notesOverride: String? = null
    ): SaveSlotEntity? {
        val saved = slotSaveMutex.withLock {
            writeCurrentSnapshotToSlotLocked(slotId, titleOverride, notesOverride)
        } ?: return null
        backupAfterSlotSave()
        return saved
    }

    suspend fun loadSlot(slotId: String): SaveSlotEntity {
        // Held across replaceWorkspace + setActiveSlotId: see slotSaveMutex.
        return slotSaveMutex.withLock {
            val slot = dao.getSaveSlotOnce(slotId)
                ?: throw IllegalStateException("Save slot not found.")
            if (slot.isEmpty || slot.snapshotJson.isBlank()) {
                throw IllegalStateException("This save slot is empty.")
            }
            // Capture unsaved live divergence into the outgoing slot first:
            // some actions can leave live-only changes (a swallowed autosave
            // failure, a cancelled generation's partial writes), and loading
            // would otherwise silently discard them.
            val previousActive = preferences.activeSlotId.first()?.takeIf {
                it.isNotBlank() && it != slotId
            }
            if (previousActive != null && dao.getSaveSlotOnce(previousActive) != null) {
                runCatching {
                    writeCurrentSnapshotToSlotLocked(previousActive, activateSlot = false)
                }.onFailure { Log.w(TAG, "Could not save current workspace before slot load", it) }
            }
            val snapshot = withContext(Dispatchers.Default) {
                SlotSnapshotCodec.decode(slot.snapshotJson)
            }
            dao.replaceWorkspace(snapshot)
            bumpWorkspaceEpoch()
            invalidateDayCache()
            // Old-format slot snapshots carry no dayIndex (all Day 1).
            backfillLegacyDayIndices()
            // A snapshot taken while a post image was generating can contain
            // GENERATING forever; reconcile so the UI offers retry, then
            // persist the reconciled snapshot back into the loaded slot.
            dao.failStuckGeneratingPosts()
            preferences.clearPostSuggestions()
            // Themes and preferences are global settings—never overwrite activeTheme on load.
            preferences.setActiveSlotId(slotId)
            writeCurrentSnapshotToSlotLocked(slotId, activateSlot = false)
            slot
        }
    }

    suspend fun startFreshInSlot(
        slotId: String,
        title: String,
        notes: String,
        universeDescription: String,
        mode: NewSlotMode
    ): SaveSlotEntity {
        // Held across replaceWorkspace + slot write + setActiveSlotId,
        // for the same reason as loadSlot (see slotSaveMutex). The new
        // slot is written directly here, never via autosave.
        return slotSaveMutex.withLock {
            val existing = dao.getSaveSlotOnce(slotId)
                ?: throw IllegalStateException("Save slot not found.")
            val currentUser = dao.getUserProfileOnce()
            val currentTheme = preferences.activeTheme.first()
            val cleanUniverse = universeDescription.trim().ifBlank {
                currentUser?.universeDescription ?: DEFAULT_UNIVERSE_DESCRIPTION
            }

            val snapshot = when (mode) {
                NewSlotMode.CLONE_CURRENT -> {
                    val base = captureCurrentSnapshot()
                    if (universeDescription.isNotBlank() && base.userProfile != null) {
                        base.copy(userProfile = base.userProfile.copy(universeDescription = cleanUniverse))
                    } else {
                        base
                    }
                }
                NewSlotMode.FRESH_STARTER -> SeedInitializer.createStarterSnapshot(
                    mediaStore = mediaStore,
                    existingUser = currentUser,
                    universeDescription = cleanUniverse,
                    themeName = currentTheme.name
                )
                NewSlotMode.BLANK_SLATE -> WorkspaceSnapshot(
                    userProfile = (currentUser ?: UserProfileEntity(
                        id = 1,
                        name = "Alex Rivera",
                        username = "alex.rivera",
                        bio = "Fresh timeline."
                    )).copy(universeDescription = cleanUniverse),
                    characters = emptyList(),
                    posts = emptyList(),
                    comments = emptyList(),
                    messages = emptyList(),
                    themeName = currentTheme.name
                )
            }

            dao.replaceWorkspace(snapshot)
            bumpWorkspaceEpoch()
            invalidateDayCache()
            preferences.clearPostSuggestions()
            val now = System.currentTimeMillis()
            val updated = existing.copy(
                title = title.trim().ifBlank { "Timeline ${existing.slotNumber}" },
                notes = notes.trim(),
                universeDescription = snapshot.userProfile?.universeDescription ?: cleanUniverse,
                isEmpty = false,
                previewUserName = snapshot.userProfile?.name ?: "User",
                previewUserUsername = snapshot.userProfile?.username ?: "user",
                previewUserAvatarPath = snapshot.userProfile?.avatarPath,
                characterCount = snapshot.characters.count { !it.isAutoGenerated && !it.isNewsAccount },
                postCount = snapshot.posts.size,
                messageCount = snapshot.messages.size,
                themeName = snapshot.themeName,
                snapshotJson = withContext(Dispatchers.Default) { SlotSnapshotCodec.encode(snapshot) },
                updatedAt = now
            )
            dao.upsertSaveSlot(updated)
            preferences.setActiveSlotId(slotId)
            backupAfterSlotSave()
            updated
        }
    }

    suspend fun importOxygen(
        database: AiSocialMediaDatabase,
        items: List<OxygenItem>
    ): Int {
        require(items.isNotEmpty() && items.all { it.name.isNotBlank() })
        require(items.count { it.universe } <= 1)
        val universe = items.firstOrNull { it.universe }
        val cast = items.filterNot { it.universe }
        val epoch = currentWorkspaceEpoch()
        val portraits = mutableMapOf<String, String>()
        var committed = false
        try {
            for (item in cast.filter { it.image.isNotBlank() }) {
                try {
                    val bitmap = OxygenLibrary.portrait(item.image) ?: continue
                    try {
                        portraits[item.id] = mediaStore.saveBitmap(bitmap, "portrait")
                    } finally {
                        bitmap.recycle()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A missing or expired image should never block the text import.
                }
            }
            slotSaveMutex.withLock {
                check(currentWorkspaceEpoch() == epoch)
                val previous = preferences.activeSlotId.first()
                withContext(NonCancellable) {
                    try {
                        database.withTransaction {
                            val user = checkNotNull(dao.getUserProfileOnce())
                            var next = (dao.getAllSaveSlotsOnce().maxOfOrNull { it.slotNumber } ?: 0) + 1
                            suspend fun allocate(title: String): String {
                                val id = "slot_${UUID.randomUUID()}"
                                dao.upsertSaveSlot(SaveSlotEntity(id, next++, title))
                                return id
                            }
                            val current = previous ?: allocate("Timeline $next")
                            val used = mutableSetOf(user.username.lowercase().removePrefix("@"))
                            if (universe == null) {
                                dao.getAllCharactersOnce().forEach { used.add(it.username.lowercase().removePrefix("@")) }
                            }
                            val characters = cast.mapIndexed { index, item ->
                                val base = sanitizeUsername(item.handle.ifBlank { item.name })
                                var handle = base
                                var suffix = 2
                                while (!used.add(handle)) handle = "${base}_${suffix++}"
                                AiCharacterEntity(
                                    id = "char_${UUID.randomUUID()}", name = item.name.trim(),
                                    username = handle, bio = item.bio.trim(), loreDescription = item.lore.trim(),
                                    avatarPath = portraits[item.id], accentIndex = index % 6, isUserCreated = true
                                )
                            }
                            fun description(world: OxygenItem) = listOf(world.name, world.bio, world.lore)
                                .map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n\n")
                            val destination = if (universe == null) {
                                dao.upsertCharacters(characters)
                                current
                            } else {
                                checkNotNull(writeCurrentSnapshotToSlotLocked(current, activateSlot = false))
                                dao.replaceWorkspace(WorkspaceSnapshot(
                                    userProfile = user.copy(universeDescription = description(universe)),
                                    characters = characters, posts = emptyList(), comments = emptyList(),
                                    messages = emptyList(), themeName = preferences.activeTheme.first().name
                                ))
                                allocate(universe.name.trim())
                            }
                            checkNotNull(writeCurrentSnapshotToSlotLocked(destination, activateSlot = false))
                            preferences.clearPostSuggestions()
                            if (previous != destination) preferences.setActiveSlotId(destination)
                        }
                        committed = true
                    } catch (e: Exception) {
                        preferences.setActiveSlotId(previous)
                        throw e
                    }
                    if (universe != null) {
                        bumpWorkspaceEpoch()
                        invalidateDayCache()
                    }
                    backupAfterSlotSave()
                }
            }
            return cast.count { it.image.isNotBlank() && it.id !in portraits }
        } finally {
            if (!committed) portraits.values.forEach { mediaStore.deleteFile(it) }
        }
    }

    suspend fun createNewSlot(
        title: String,
        notes: String,
        universeDescription: String,
        mode: NewSlotMode
    ): SaveSlotEntity {
        // Allocate the slot number and insert the row under the slot mutex,
        // so two concurrent creates can never mint the same number (there is
        // no unique constraint on slotNumber).
        val blankSlot = slotSaveMutex.withLock {
            val allSlots = dao.getAllSaveSlotsOnce()
            val nextNumber = (allSlots.maxOfOrNull { it.slotNumber } ?: 0) + 1
            val blank = SaveSlotEntity(
                id = "slot_${UUID.randomUUID()}",
                slotNumber = nextNumber,
                title = title.trim().ifBlank { "Timeline $nextNumber" },
                notes = notes.trim(),
                universeDescription = universeDescription.trim()
                    .ifBlank { DEFAULT_UNIVERSE_DESCRIPTION },
                isEmpty = true
            )
            dao.upsertSaveSlot(blank)
            blank
        }
        return try {
            startFreshInSlot(blankSlot.id, blankSlot.title, blankSlot.notes, universeDescription, mode)
        } catch (e: Exception) {
            // Don't strand a blank slot when the fresh start fails.
            slotSaveMutex.withLock {
                val row = dao.getSaveSlotOnce(blankSlot.id)
                if (row != null && row.isEmpty) dao.deleteSaveSlotById(blankSlot.id)
            }
            throw e
        }
    }

    // The slot-row operations below share slotSaveMutex with snapshot
    // writes so a concurrent autosave cannot resurrect a deleted slot or
    // overwrite a rename with its stale row copy. None of them autosaves:
    // they edit the slot table, not the live workspace.

    suspend fun renameSlot(slotId: String, newTitle: String, newNotes: String) {
        slotSaveMutex.withLock {
            val slot = dao.getSaveSlotOnce(slotId) ?: return@withLock
            dao.upsertSaveSlot(
                slot.copy(
                    title = newTitle.trim().ifBlank { slot.title },
                    notes = newNotes.trim(),
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun duplicateSlot(sourceSlotId: String): SaveSlotEntity? {
        return slotSaveMutex.withLock {
            val source = dao.getSaveSlotOnce(sourceSlotId) ?: return@withLock null
            if (source.isEmpty) return@withLock null
            val allSlots = dao.getAllSaveSlotsOnce()
            val nextNumber = (allSlots.maxOfOrNull { it.slotNumber } ?: 0) + 1
            val copy = source.copy(
                id = "slot_${UUID.randomUUID().toString()}",
                slotNumber = nextNumber,
                title = "${source.title} (Copy)",
                updatedAt = System.currentTimeMillis()
            )
            dao.upsertSaveSlot(copy)
            copy
        }
    }

    suspend fun deleteOrClearSlot(slotId: String) {
        slotSaveMutex.withLock {
            val allSlots = dao.getAllSaveSlotsOnce()
            val target = allSlots.find { it.id == slotId } ?: return@withLock
            val currentActive = preferences.activeSlotId.first()
            if (allSlots.size <= 3 && target.slotNumber <= 3) {
                dao.upsertSaveSlot(
                    SaveSlotEntity(
                        id = target.id,
                        slotNumber = target.slotNumber,
                        title = "Save Slot ${target.slotNumber}",
                        notes = "",
                        isEmpty = true,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } else {
                dao.deleteSaveSlotById(slotId)
            }
            if (currentActive == slotId) {
                // Do NOT repoint at a fallback slot without loading it: the
                // live tables still hold the deleted timeline, and the next
                // autosave would write it over the fallback's snapshot. With
                // no active slot autosave is a no-op, and the open timeline
                // stays intact (as the delete dialog promises) until the
                // user loads another slot.
                preferences.setActiveSlotId(null)
                preferences.clearPostSuggestions()
            }
        }
    }

    /**
     * Resets the current (active-slot) timeline in place: every post, comment,
     * DM and history entry (events & post impacts) is deleted — which also
     * empties the AI memory, since `loadAiMemory` is derived from exactly
     * those tables — and every character the user did not create themselves
     * (starter cast, AI-generated and news accounts) is removed.
     *
     * Preserved exactly: the user profile (including its universe and lore
     * descriptions and avatar) and the user's own custom characters
     * (`isUserCreated`), except that each kept character's relationship is
     * reset to score 0 / "New Acquaintance". Other save slots are untouched:
     * only the live workspace and the active slot's snapshot are rewritten.
     *
     * A full internal backup ("pre-reset") is written first, under
     * [slotSaveMutex], so the reset can be undone from Settings → Backup &
     * Data; if that backup fails the reset aborts before anything is
     * overwritten (same policy as a backup restore). Post images and removed
     * characters' avatars are deleted from the media store unless the user
     * profile, a kept character, or another save slot still references them.
     */
    suspend fun resetCurrentTimeline(): ResetTimelineOutcome {
        return slotSaveMutex.withLock {
            backupManager.createInternalBackup("pre-reset")

            val user = dao.getUserProfileOnce()
            val allCharacters = dao.getAllCharactersOnce()
            val keptCharacters = allCharacters
                .filter { it.isUserCreated }
                .map {
                    it.copy(
                        relationshipScore = 0,
                        relationshipTitle = "New Acquaintance"
                    )
                }
            val removedCharacters = allCharacters.filter { !it.isUserCreated }

            // Media owned by things being cleared; anything still referenced
            // by the preserved profile/characters or another slot survives
            // (see the cleanup below, after the active slot is rewritten).
            val mediaCandidates = (
                dao.getAllPostsOnce().mapNotNull { it.imagePath } +
                    removedCharacters.mapNotNull { it.avatarPath }
                ).distinct()

            val snapshot = WorkspaceSnapshot(
                userProfile = user,
                characters = keptCharacters,
                posts = emptyList(),
                comments = emptyList(),
                messages = emptyList(),
                historyEntries = emptyList(),
                themeName = preferences.activeTheme.first().name
            )
            dao.replaceWorkspace(snapshot)
            bumpWorkspaceEpoch()
            invalidateDayCache()
            preferences.clearPostSuggestions()

            // Write the reset workspace into the active slot directly: the
            // autosave helper would try to take slotSaveMutex again. No
            // slot-save backup afterwards — the pre-reset backup above is
            // the undo path, and a second backup would just waste a slot
            // in the capped on-device list on an empty timeline.
            val activeSlotId = preferences.activeSlotId.first()?.takeIf { it.isNotBlank() }
            if (activeSlotId != null) {
                writeCurrentSnapshotToSlotLocked(activeSlotId, activateSlot = false)
            }

            val keptMediaPaths = buildSet {
                user?.avatarPath?.let { add(it) }
                keptCharacters.forEach { it.avatarPath?.let { path -> add(path) } }
            }
            val slotSnapshots = dao.getAllSaveSlotsOnce().map { it.snapshotJson }
            val slotReferencedPaths = mediaPathsInSnapshots(slotSnapshots)
            mediaCandidates.forEach { path ->
                if (path in keptMediaPaths) return@forEach
                // Another timeline still uses it if a slot snapshot decodes
                // to a workspace referencing the path, or the raw snapshot
                // JSON mentions it in any JSON-escaped form (see
                // snapshotJsonReferencesPath).
                if (path in slotReferencedPaths ||
                    slotSnapshots.any { snapshotJsonReferencesPath(it, path) }
                ) {
                    return@forEach
                }
                mediaStore.deleteFile(path)
            }

            ResetTimelineOutcome(
                keptCharacterCount = keptCharacters.size,
                removedCharacterCount = removedCharacters.size
            )
        }
    }

    /**
     * Every media path referenced by the given save-slot snapshot JSONs,
     * decoded structurally (snapshots that fail to decode contribute
     * nothing; callers keep the raw-text check below as a fallback).
     */
    private fun mediaPathsInSnapshots(snapshotJsons: List<String>): Set<String> {
        val paths = mutableSetOf<String>()
        snapshotJsons.forEach { json ->
            runCatching { SlotSnapshotCodec.decode(json) }.getOrNull()?.let { snap ->
                snap.userProfile?.avatarPath?.let { paths += it }
                snap.characters.forEach { it.avatarPath?.let { path -> paths += path } }
                snap.posts.forEach { it.imagePath?.let { path -> paths += path } }
                snap.comments.forEach { it.authorAvatarPath?.let { path -> paths += path } }
            }
        }
        return paths
    }

    /**
     * Whether raw snapshot JSON mentions [path] in any form it can be
     * stored in. Android's org.json escapes `/`, `\` and `"` in strings
     * (so an Android path appears as `\/…`), while other encoders only
     * escape `\`/`"` — checking only the raw and backslash-escaped forms
     * misses the slash-escaped form and would delete media another save
     * slot still references (caught by ResetCurrentTimelineTest on Linux).
     */
    private fun snapshotJsonReferencesPath(snapshotJson: String, path: String): Boolean {
        if (path.isEmpty()) return false
        val backslashEscaped = path.replace("\\", "\\\\").replace("\"", "\\\"")
        val variants = listOf(
            path,
            backslashEscaped,
            path.replace("/", "\\/"),
            backslashEscaped.replace("/", "\\/")
        )
        return variants.any { snapshotJson.contains(it) }
    }

    // --- AI Feed, Auto-Generated Accounts & Interaction Operations ---

    private suspend fun resolveOrCreateAccount(
        characterId: String?,
        autoSpec: AutoAccountSpec?,
        eligiblePool: MutableList<AiCharacterEntity>
    ): AiCharacterEntity? {
        if (!characterId.isNullOrBlank()) {
            eligiblePool.find { it.id == characterId }?.let { return it }
        }
        if (autoSpec == null) return eligiblePool.randomOrNull()

        val cleanHandle = sanitizeUsername(autoSpec.username.ifBlank { autoSpec.name })
        eligiblePool.find { it.username.equals(cleanHandle, ignoreCase = true) }?.let { return it }

        val isNews = autoSpec.isNewsOutlet
        // News accounts persist in the universe; regular auto-generated accounts sometimes stay
        // (isRetained = true) and sometimes never post/comment again (isRetained = false).
        val staysInWorld = if (isNews) true else Random.nextFloat() < 0.45f
        val newAccount = AiCharacterEntity(
            id = if (isNews) {
                "news_${UUID.randomUUID().toString()}"
            } else {
                "auto_${UUID.randomUUID().toString()}"
            },
            // Backstop: specs are softened at parse time in SocialAiService,
            // but never persist an em dash even if a spec arrives another way.
            name = softenDashes(autoSpec.name).ifBlank { cleanHandle },
            username = cleanHandle,
            bio = softenDashes(autoSpec.bio),
            loreDescription = softenDashes(autoSpec.loreDescription),
            avatarPath = null,
            accentIndex = (0..4).random(),
            followerCount = if (isNews) (8500..45000).random() else (45..2400).random(),
            isFollowing = isNews,
            isAutoGenerated = !isNews,
            isRetained = staysInWorld,
            isNewsAccount = isNews,
            createdAt = System.currentTimeMillis()
        )
        dao.upsertCharacter(newAccount)
        if (staysInWorld) {
            eligiblePool.add(newAccount)
            trimRetainedAccountsIfNeeded(eligiblePool)
        }
        return newAccount
    }

    private suspend fun trimRetainedAccountsIfNeeded(eligiblePool: MutableList<AiCharacterEntity>) {
        val retainedAutos = eligiblePool
            .filter { it.isAutoGenerated && !it.isNewsAccount && it.isRetained }
            .sortedBy { it.createdAt }
        val excessAutos = retainedAutos.size - MAX_RETAINED_AUTO_ACCOUNTS
        if (excessAutos > 0) {
            val retired = retainedAutos.take(excessAutos).map { it.copy(isRetained = false) }
            dao.upsertCharacters(retired)
            val retiredIds = retired.map { it.id }.toSet()
            eligiblePool.removeAll { it.id in retiredIds }
        }

        val newsAccounts = eligiblePool
            .filter { it.isNewsAccount && it.isRetained }
            .sortedBy { it.createdAt }
        val excessNews = newsAccounts.size - 4
        if (excessNews > 0) {
            val retiredNews = newsAccounts.take(excessNews).map { it.copy(isRetained = false) }
            dao.upsertCharacters(retiredNews)
            val retiredIds = retiredNews.map { it.id }.toSet()
            eligiblePool.removeAll { it.id in retiredIds }
        }
    }

    // --- Daily post suggestions ----------------------------------------------
    // Three AI-written post options for the composer, cached once per save
    // slot + simulation day + calendar day so they auto-refresh every day and
    // survive reopening the composer or restarting the app.

    /** Local calendar day as a stable epoch-day number (Calendar: see backfill). */
    private fun currentCalendarDay(): Long {
        val calendar = java.util.Calendar.getInstance()
        calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
        calendar.set(java.util.Calendar.MINUTE, 0)
        calendar.set(java.util.Calendar.SECOND, 0)
        calendar.set(java.util.Calendar.MILLISECOND, 0)
        // Add the offset so the key is a local-midnight epoch day, not UTC's.
        val offsetMs = calendar.timeZone.getOffset(calendar.timeInMillis)
        return (calendar.timeInMillis + offsetMs) / 86_400_000L
    }

    private suspend fun cachedPostSuggestionsFor(
        slotId: String,
        dayIndex: Int,
        calendarDay: Long
    ): List<String>? {
        val stored = preferences.postSuggestions.first() ?: return null
        if (stored.slotId != slotId || stored.dayIndex != dayIndex ||
            stored.calendarDay != calendarDay
        ) {
            return null
        }
        val clean = stored.suggestions.map { it.trim() }.filter { it.isNotBlank() }
        if (clean.size < POST_SUGGESTION_COUNT) return null
        return clean.take(POST_SUGGESTION_COUNT)
    }

    /** Today's cached suggestions, or null when they need (re)generation. */
    suspend fun cachedPostSuggestions(): List<String>? {
        val slotId = preferences.activeSlotId.first().orEmpty()
        val dayIndex = dao.getCurrentDayOnce()
        return cachedPostSuggestionsFor(slotId, dayIndex, currentCalendarDay())
    }

    /**
     * Returns today's three post suggestions, generating them on first use
     * each day. [forceRegenerate] bypasses the cache and replaces all three.
     */
    suspend fun getOrGeneratePostSuggestions(forceRegenerate: Boolean = false): List<String> {
        return postSuggestionsMutex.withLock {
            val slotId = preferences.activeSlotId.first().orEmpty()
            val dayIndex = dao.getCurrentDayOnce()
            val calendarDay = currentCalendarDay()
            val cached = cachedPostSuggestionsFor(slotId, dayIndex, calendarDay)
            if (!forceRegenerate && cached != null) return@withLock cached

            val user = dao.getUserProfileOnce() ?: UserProfileEntity(1, "Alex", "alex", "")
            val characters = dao.getAllCharactersOnce()
            val stored = preferences.postSuggestions.first()
            // Only regeneration needs to steer away from the options already
            // on screen; a new day should freely reference new canon.
            val previous = if (forceRegenerate) {
                stored?.takeIf { it.slotId == slotId }?.suggestions.orEmpty()
            } else {
                emptyList()
            }
            val suggestions = aiService.generatePostSuggestions(
                userProfile = user,
                characters = characters,
                memory = loadAiMemory(),
                dayIndex = dayIndex,
                previousSuggestions = previous
            ).map { it.trim() }.filter { it.isNotBlank() }.distinct()
            if (suggestions.size < POST_SUGGESTION_COUNT) {
                throw IllegalStateException(
                    "Couldn't generate $POST_SUGGESTION_COUNT post suggestions. Try again."
                )
            }
            val chosen = suggestions.take(POST_SUGGESTION_COUNT)
            preferences.setPostSuggestions(
                StoredPostSuggestions(
                    slotId = slotId,
                    dayIndex = dayIndex,
                    calendarDay = calendarDay,
                    suggestions = chosen
                )
            )
            chosen
        }
    }

    suspend fun simulateFeedPulse(): Int = runFeedPulse(targetDay = null)

    /**
     * Fills an already-open simulation day with a Pulse batch. Used when a
     * resolved event's outcome menu closes: resolving the event opened its
     * day, and this gives that day the feed posts (and reactions) a Pulse
     * would have made. Unlike [simulateFeedPulse] it does not open another
     * day, so the event and its aftermath share one day.
     */
    suspend fun simulateFeedPulseForDay(dayIndex: Int): Int = runFeedPulse(targetDay = dayIndex)

    private suspend fun runFeedPulse(targetDay: Int?): Int {
        val user = dao.getUserProfileOnce() ?: UserProfileEntity(1, "Alex", "alex", "")
        val allCharacters = dao.getAllCharactersOnce()
        val eligiblePool = allCharacters
            .filter { (!it.isAutoGenerated && !it.isNewsAccount) || it.isRetained }
            .toMutableList()
        val memory = loadAiMemory()
        val settings = preferences.globalSettings.first()

        // Text phase starts with an unknown total (the draft call decides how
        // many posts/comments exist); it becomes exact once drafts are inserted.
        setGenerationProgress(
            GenerationProgress(textDone = 0, textTotal = null, isTextPhase = true)
        )
        return try {
            generateDayFeed(
                targetDay = targetDay,
                user = user,
                eligiblePool = eligiblePool,
                memory = memory,
                photoGenMode = settings.photoGenMode
            )
        } catch (e: CancellationException) {
            setGenerationProgress(null)
            throw e
        } catch (e: Exception) {
            setGenerationProgress(null)
            // Accounts may already have been created while resolving drafts.
            autosaveCurrentToActiveSlot()
            throw e
        }
    }

    /**
     * Generates one day's AI feed: a Pulse batch plus its comment top-ups and
     * background images. [targetDay] fills an already-open day (publishing a
     * post); null opens the next day (the Pulse button). The caller owns the
     * progress lifecycle; text already counted (the user's post and its
     * reactions) is preserved and built upon.
     */
    private suspend fun generateDayFeed(
        targetDay: Int?,
        user: UserProfileEntity,
        eligiblePool: MutableList<AiCharacterEntity>,
        memory: AiMemory,
        photoGenMode: PhotoGenMode
    ): Int {
        val startedEpoch = currentWorkspaceEpoch()
        val drafts = aiService.generateFeedPulse(
            userProfile = user,
            eligibleCharacters = eligiblePool,
            memory = memory,
            photoGenMode = photoGenMode
        )
        val baseTime = System.currentTimeMillis()
        val createdPosts = mutableListOf<SocialPostEntity>()
        val postAuthors = mutableMapOf<String, AiCharacterEntity>()
        val createdComments = mutableListOf<PostCommentEntity>()
        val commentsPerPost = mutableMapOf<String, List<PostCommentEntity>>()

        drafts.forEachIndexed { idx, draft ->
            val author = resolveOrCreateAccount(draft.characterId, draft.autoAccount, eligiblePool)
                ?: return@forEachIndexed
            val postId = "post_${UUID.randomUUID().toString()}"
            val (post, postComments) = materializePost(
                draft, author, eligiblePool, postId, baseTime + idx * 1500L
            )
            createdPosts.add(post)
            postAuthors[postId] = author
            createdComments.addAll(postComments)
            commentsPerPost[postId] = postComments
        }

        // Second pass: accounts invented while resolving this batch (including
        // non-retained ones only persisted to the DB) were unknown when the
        // service scrubbed post text, so scrub again against the full cast.
        // Comments are exempt and keep their text.
        val allCharactersAfterPulse = dao.getAllCharactersOnce()
        val blankPostIds = mutableSetOf<String>()
        for (index in createdPosts.indices) {
            val post = createdPosts[index]
            val cleanedText = stripNonCustomMentions(
                post.textContent,
                allCharactersAfterPulse,
                allowedHandles = setOf(user.username)
            )
            if (cleanedText.isBlank()) {
                blankPostIds += post.id
            } else if (cleanedText != post.textContent) {
                createdPosts[index] = post.copy(textContent = cleanedText)
            }
        }
        if (blankPostIds.isNotEmpty()) {
            createdPosts.removeAll { it.id in blankPostIds }
            createdComments.removeAll { it.postId in blankPostIds }
            blankPostIds.forEach { postId ->
                commentsPerPost.remove(postId)
                postAuthors.remove(postId)
            }
        }

        // The slot/timeline may have been switched while the model ran: the
        // batch belongs to the old workspace, so write nothing into the new one.
        if (!epochUnchanged(startedEpoch)) return 0

        if (createdPosts.isNotEmpty()) {
            // The whole batch is one new simulation day; opening it ends
            // the previous day (which may roll a proactive DM in the
            // background, reacting to the ended day's content). A publish
            // already opened its day, so fill that one instead.
            val newDay = targetDay ?: beginNewDay()
            for (index in createdPosts.indices) {
                createdPosts[index] = createdPosts[index].copy(dayIndex = newDay)
            }
            for (index in createdComments.indices) {
                createdComments[index] = createdComments[index].copy(dayIndex = newDay)
            }
            dao.upsertPosts(createdPosts)
        }
        if (createdComments.isNotEmpty()) {
            dao.upsertComments(createdComments)
        }

        // Plan comment top-ups (posts still under their minimum comment count:
        // 6-12 for user-made AI & news accounts, 2-5 for auto-generated ones) so
        // the text progress bar has an exact posts+comments total.
        val topUpPlans = mutableListOf<CommentTopUpPlan>()
        createdPosts.forEach { post ->
            val author = postAuthors[post.id] ?: return@forEach
            val existing = commentsPerPost[post.id].orEmpty()
            val isCastOrNews = !author.isAutoGenerated || author.isNewsAccount
            val targetMin = if (isCastOrNews) 6 else 2
            val targetMax = if (isCastOrNews) 12 else 5
            if (existing.size < targetMin) {
                val neededMin = targetMin - existing.size
                topUpPlans += CommentTopUpPlan(
                    post = post,
                    author = author,
                    minNeeded = neededMin,
                    maxNeeded = (targetMax - existing.size).coerceAtLeast(neededMin),
                    existingTexts = existing.map { it.textContent }
                )
            }
        }

        val generatingImagePosts =
            createdPosts.filter { it.imageStatus == ImageStatus.GENERATING.name }
        val textDoneSoFar = currentTextDone() + createdPosts.size + createdComments.size
        setGenerationProgress(
            GenerationProgress(
                textDone = textDoneSoFar,
                textTotal = textDoneSoFar + topUpPlans.sumOf { it.minNeeded },
                imagesDone = 0,
                imagesTotal = generatingImagePosts.size,
                isTextPhase = true
            )
        )

        // Images generate in the background from here on. The loading card hides
        // as soon as the text phase below completes, queued images or not.
        generatingImagePosts.forEach { post ->
            val author = postAuthors[post.id]
            val scene = post.imagePrompt
            if (author != null && !scene.isNullOrBlank()) {
                enqueuePostImage(post.id)
                backgroundScope.launch {
                    try {
                        synthesizePostImage(post.id, author, scene, user.universeDescription)
                    } finally {
                        dequeuePostImage(post.id)
                        onPostImageFinished()
                    }
                }
            } else {
                onPostImageFinished()
            }
        }

        // Top up comments sequentially in the foreground so progress is real.
        // Rebuild memory once so the comments can reference the fresh posts.
        val topUpMemory = loadAiMemory()
        for (plan in topUpPlans) {
            val inserted = topUpPostComments(
                userProfile = user,
                post = plan.post,
                author = plan.author,
                minNeeded = plan.minNeeded,
                maxNeeded = plan.maxNeeded,
                existingTexts = plan.existingTexts,
                eligiblePool = eligiblePool,
                memory = topUpMemory
            )
            if (inserted > 0) {
                updateGenerationProgress { progress ->
                    progress.copy(
                        textDone = (progress.textDone + inserted)
                            .coerceAtMost(progress.textTotal ?: (progress.textDone + inserted))
                    )
                }
            }
        }

        // Text phase complete: drop the loading card even if images remain queued.
        synchronized(generationProgressLock) {
            val current = _generationProgress.value
            _generationProgress.value =
                if (current == null || current.imagesTotal == 0 ||
                    current.imagesDone >= current.imagesTotal
                ) {
                    null
                } else {
                    current.copy(isTextPhase = false)
                }
        }
        // Background post images autosave themselves when they finish;
        // this captures the posts, comments and accounts from the pulse.
        autosaveCurrentToActiveSlot()
        return createdPosts.size
    }

    private suspend fun materializePost(
        draft: GeneratedPostDraft,
        author: AiCharacterEntity,
        eligiblePool: MutableList<AiCharacterEntity>,
        postId: String,
        createdAt: Long,
        dayIndex: Int = 1
    ): Pair<SocialPostEntity, List<PostCommentEntity>> {
        val status = if (draft.shouldGeneratePhoto && !draft.photoScenePrompt.isNullOrBlank()) {
            ImageStatus.GENERATING.name
        } else {
            ImageStatus.NONE.name
        }
        val isCastOrNews = !author.isAutoGenerated || author.isNewsAccount
        val maxAllowedComments = if (isCastOrNews) 12 else 5
        val post = SocialPostEntity(
            id = postId,
            authorId = author.id,
            isUserAuthor = false,
            textContent = draft.textContent,
            imagePath = null,
            imagePrompt = draft.photoScenePrompt,
            imageStatus = status,
            imageError = null,
            likeCount = if (author.isNewsAccount) (35..140).random() else (6..42).random(),
            repostCount = if (author.isNewsAccount) (5..28).random() else (0..8).random(),
            trendingTag = draft.trendingTag,
            dayIndex = dayIndex,
            createdAt = createdAt
        )
        val postComments = mutableListOf<PostCommentEntity>()
        draft.initialComments.take(maxAllowedComments).forEachIndexed { cIdx, cDraft ->
            val commenter = resolveOrCreateAccount(cDraft.characterId, cDraft.autoAccount, eligiblePool)
            if (commenter != null) {
                val entity = PostCommentEntity(
                    id = "cmt_${UUID.randomUUID().toString()}",
                    postId = postId,
                    authorId = commenter.id,
                    isUserAuthor = false,
                    authorName = commenter.name,
                    authorUsername = commenter.username,
                    authorAvatarPath = commenter.avatarPath,
                    textContent = cDraft.textContent,
                    dayIndex = dayIndex,
                    createdAt = createdAt + (cIdx + 1) * 400L
                )
                postComments.add(entity)
            }
        }
        return post to postComments
    }

    suspend fun regeneratePost(
        postId: String,
        confirmedReplies: Boolean,
        selectedTag: String? = null
    ) {
        val epoch = currentWorkspaceEpoch()
        val original = dao.getPostOnce(postId) ?: return
        require(!original.isUserAuthor)
        check(original.imageStatus != ImageStatus.GENERATING.name) { "Wait for the photo to finish." }
        val author = dao.getCharacterOnce(original.authorId) ?: error("Author unavailable.")
        val user = dao.getUserProfileOnce() ?: error("Profile unavailable.")
        val pool = dao.getAllCharactersOnce().filter {
            it.id == author.id || (!it.isAutoGenerated && !it.isNewsAccount) || it.isRetained
        }.toMutableList()
        val memory = loadAiMemory()
        val pinnedTag = original.trendingTag?.takeIf { it.equals(selectedTag, ignoreCase = true) }
        val draft = aiService.regeneratePost(
            user, pool, memory, preferences.globalSettings.first().photoGenMode, original, pinnedTag
        )
        if (!epochUnchanged(epoch)) return
        val isCastOrNews = !author.isAutoGenerated || author.isNewsAccount
        val min = if (isCastOrNews) 6 else 2
        val max = if (isCastOrNews) 12 else 5
        val comments = draft.initialComments.toMutableList()
        if (comments.size < min) {
            val extra = aiService.generatePostReactions(
                userProfile = user, eligibleCharacters = pool, memory = memory,
                postAuthorName = author.name, postAuthorHandle = author.username,
                post = original.copy(textContent = draft.textContent, trendingTag = draft.trendingTag,
                    imagePath = null, imagePrompt = draft.photoScenePrompt),
                postBitmap = null, minComments = min - comments.size, maxComments = max - comments.size,
                existingCommentTexts = comments.map { it.textContent }
            )
            comments.addAll(extra.comments)
        }
        slotSaveMutex.withLock {
            if (!epochUnchanged(epoch)) return
            dao.replaceAiPost(original, confirmedReplies) {
                val (post, replies) = materializePost(
                    draft.copy(initialComments = comments), author, pool, postId,
                    original.createdAt, original.dayIndex
                )
                val text = stripNonCustomMentions(post.textContent, dao.getAllCharactersOnce(),
                    allowedHandles = setOf(user.username))
                check(text.isNotBlank() && !text.equals(original.textContent, ignoreCase = true) &&
                    replies.isNotEmpty()) { "No fresh post returned. Try again." }
                post.copy(textContent = text) to replies
            }
            val scene = draft.photoScenePrompt
            if (draft.shouldGeneratePhoto && !scene.isNullOrBlank()) {
                enqueuePostImage(postId)
                backgroundScope.launch {
                    try {
                        synthesizePostImage(postId, author, scene, user.universeDescription, epoch)
                    } finally {
                        dequeuePostImage(postId)
                    }
                }
            }
        }
        autosaveCurrentToActiveSlot()
        val path = original.imagePath
        if (!path.isNullOrBlank() && !isMediaStillReferenced(path)) mediaStore.deleteFile(path)
    }

    private suspend fun topUpPostComments(
        userProfile: UserProfileEntity,
        post: SocialPostEntity,
        author: AiCharacterEntity,
        minNeeded: Int,
        maxNeeded: Int,
        existingTexts: List<String>,
        eligiblePool: MutableList<AiCharacterEntity>,
        memory: AiMemory
    ): Int {
        return try {
            val freshPost = dao.getPostOnce(post.id) ?: post
            // Image context is included only when this exact post has a ready image.
            val postBitmap = if (freshPost.imageStatus == ImageStatus.READY.name) {
                mediaStore.loadBitmap(freshPost.imagePath, maxDimension = 1024)
            } else {
                null
            }
            val batch = aiService.generatePostReactions(
                userProfile = userProfile,
                eligibleCharacters = eligiblePool,
                memory = memory,
                postAuthorName = author.name,
                postAuthorHandle = author.username,
                post = freshPost,
                postBitmap = postBitmap,
                minComments = minNeeded,
                maxComments = maxNeeded,
                existingCommentTexts = existingTexts
            )
            val now = System.currentTimeMillis()
            val newComments = batch.comments.take(maxNeeded).mapIndexedNotNull { idx, cDraft ->
                val commenter = resolveOrCreateAccount(cDraft.characterId, cDraft.autoAccount, eligiblePool)
                    ?: return@mapIndexedNotNull null
                PostCommentEntity(
                    id = "cmt_${UUID.randomUUID().toString()}",
                    postId = post.id,
                    authorId = commenter.id,
                    isUserAuthor = false,
                    authorName = commenter.name,
                    authorUsername = commenter.username,
                    authorAvatarPath = commenter.avatarPath,
                    textContent = cDraft.textContent,
                    createdAt = now + (idx + 1) * 500L,
                    // Top-up reactions belong to the post's own day.
                    dayIndex = freshPost.dayIndex
                )
            }
            if (newComments.isNotEmpty()) {
                dao.upsertComments(newComments)
            }
            newComments.size
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Comment top-up skipped for post=${post.id}", e)
            0
        }
    }

    suspend fun retryPostImageGeneration(postId: String) {
        val post = dao.getPostOnce(postId) ?: return
        val author = dao.getCharacterOnce(post.authorId) ?: return
        val universe = dao.getUserProfileOnce()?.universeDescription ?: DEFAULT_UNIVERSE_DESCRIPTION
        val scene = post.imagePrompt ?: post.textContent
        dao.updatePost(post.copy(imageStatus = ImageStatus.GENERATING.name, imageError = null))
        enqueuePostImage(postId)
        try {
            synthesizePostImage(postId, author, scene, universe)
        } finally {
            dequeuePostImage(postId)
            onPostImageFinished()
        }
    }

    private suspend fun synthesizePostImage(
        postId: String,
        author: AiCharacterEntity,
        scenePrompt: String,
        universeDescription: String,
        startedEpoch: Long = currentWorkspaceEpoch()
    ) {
        if (!epochUnchanged(startedEpoch)) return
        try {
            val avatarBitmap = mediaStore.loadBitmap(author.avatarPath, maxDimension = 1024)
            val generated = aiService.generateCharacterImageForPost(
                character = author,
                characterAvatarBitmap = avatarBitmap,
                scenePrompt = scenePrompt,
                universeDescription = universeDescription
            )
            val savedPath = mediaStore.saveBitmap(generated, "post_${author.id}")
            // If the workspace was switched while generating, the result
            // belongs to the old timeline: never write it into the new slot
            // (cloned slots share post IDs, so a row-existence check is not
            // enough). Drop the orphaned file instead.
            if (!epochUnchanged(startedEpoch)) {
                mediaStore.deleteFile(savedPath)
                return
            }
            val current = dao.getPostOnce(postId) ?: return
            dao.updatePost(
                current.copy(
                    imagePath = savedPath,
                    imageStatus = ImageStatus.READY.name,
                    imageError = null
                )
            )
            autosaveCurrentToActiveSlot()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Post image generation failed for post=$postId", e)
            if (!epochUnchanged(startedEpoch)) return
            val current = dao.getPostOnce(postId) ?: return
            dao.updatePost(
                current.copy(
                    imageStatus = ImageStatus.FAILED.name,
                    imageError = e.localizedMessage ?: "Failed to generate photo."
                )
            )
            autosaveCurrentToActiveSlot()
        }
    }

    suspend fun publishUserPost(
        textContent: String,
        attachedImageUri: Uri?,
        trendingTag: String?,
        onPostSaved: suspend (generating: Boolean) -> Unit = {}
    ): PublishPostOutcome {
        val startedEpoch = currentWorkspaceEpoch()
        val user = dao.getUserProfileOnce() ?: UserProfileEntity(1, "Alex", "alex", "")
        val savedImagePath = attachedImageUri?.let { mediaStore.saveUri(it, "user_post") }
        val postId = "post_${UUID.randomUUID().toString()}"
        val cleanText = textContent.trim()
        val cleanTag = trendingTag?.trim()?.removePrefix("#")?.takeIf { it.isNotBlank() }
        // Publishing opens a new simulation day (ending the previous one).
        val newDay = beginNewDay()
        val post = SocialPostEntity(
            id = postId,
            authorId = "user",
            isUserAuthor = true,
            textContent = cleanText,
            imagePath = savedImagePath,
            imageStatus = if (savedImagePath != null) ImageStatus.READY.name else ImageStatus.NONE.name,
            trendingTag = cleanTag,
            createdAt = System.currentTimeMillis(),
            dayIndex = newDay
        )
        dao.upsertPost(post)
        // Persist the post itself before gathering AI reactions, so it
        // reaches the slot even if generation then fails. The callback lets
        // the UI close the composer and show the same progress card a Pulse
        // uses while the rest of the day is generated.
        autosaveCurrentToActiveSlot()

        val settings = preferences.globalSettings.first()
        val eligiblePool = dao.getAllCharactersOnce()
            .filter { (!it.isAutoGenerated && !it.isNewsAccount) || it.isRetained }
            .toMutableList()
        val memory = loadAiMemory()
        var resultSummary = ""
        var impactSummary = ""
        var rawImpacts: List<RelationshipImpact> = emptyList()
        var collectedComments: List<PostCommentEntity> = emptyList()
        var generationError: String? = null

        if (settings.autoReactionsEnabled) {
            // Publishing fills the whole day like a Pulse: reactions to this
            // post are the first request, then the day's other posts and
            // comments. The user's post counts as the first completed item.
            setGenerationProgress(
                GenerationProgress(textDone = 1, textTotal = null, isTextPhase = true)
            )
        }
        onPostSaved(settings.autoReactionsEnabled)

        if (settings.autoReactionsEnabled) {
            try {
                val reactions = generatePublishReactions(
                    user = user,
                    eligiblePool = eligiblePool,
                    memory = memory,
                    post = post,
                    postBitmap = mediaStore.loadBitmap(savedImagePath, maxDimension = 1024),
                    dayIndex = newDay,
                    startedEpoch = startedEpoch
                )
                resultSummary = reactions.resultSummary
                impactSummary = reactions.impactSummary
                rawImpacts = reactions.impacts
                collectedComments = reactions.comments
            } catch (e: CancellationException) {
                setGenerationProgress(null)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "AI reactions failed for post=$postId", e)
                generationError = e.localizedMessage ?: "AI reactions failed."
            }

            // Fill the rest of the same day even if the reactions request
            // failed, so publishing never leaves a one-post day behind.
            try {
                val addedPosts = generateDayFeed(
                    targetDay = newDay,
                    user = user,
                    eligiblePool = eligiblePool,
                    memory = loadAiMemory(),
                    photoGenMode = settings.photoGenMode
                )
                if (addedPosts == 0 && generationError == null) {
                    generationError = "The day's feed came back empty. Try Pulse again."
                }
            } catch (e: CancellationException) {
                setGenerationProgress(null)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Day feed generation failed for day=$newDay", e)
                if (generationError == null) {
                    generationError = e.localizedMessage
                        ?: "Couldn't generate the rest of the day."
                }
                setGenerationProgress(null)
            }
        }

        val finalPost = dao.getPostOnce(postId) ?: post
        // Only user-created accounts impacted by the post appear in "What Accounts Thought".
        // Fresh rows: scores may have changed while the AI ran (do not
        // overwrite concurrent edits with a pre-generation snapshot).
        val (resolvedThoughts, impactedCharacters) = applyRelationshipImpacts(
            impacts = rawImpacts,
            charactersById = dao.getAllCharactersOnce().associateBy { it.id }
        )
        if (impactedCharacters.isNotEmpty()) {
            dao.upsertCharacters(impactedCharacters)
        }
        val resolvedResult = resultSummary.ifBlank {
            if (collectedComments.isNotEmpty()) {
                "Your post drew ${finalPost.likeCount} likes and ${collectedComments.size} replies from across the timeline."
            } else {
                "Published to the timeline: \"${cleanText.take(180)}\""
            }
        }
        val resolvedImpact = impactSummary.ifBlank {
            if (collectedComments.isNotEmpty()) {
                val topVoices = collectedComments.take(2).joinToString(" & ") { it.authorName }
                "$topVoices and ${collectedComments.size} accounts weighed in on your update."
            } else {
                "Added to your public timeline."
            }
        }
        val historyEntry = HistoryEntryEntity(
            id = "hist_post_${UUID.randomUUID().toString()}",
            entryType = HistoryEntryType.USER_POST.name,
            title = cleanTag?.let { "Post · #$it" } ?: "Timeline Post",
            description = cleanText,
            resultDescription = resolvedResult,
            impactSummary = resolvedImpact,
            accountThoughtsJson = HistoryJsonCodec.encodeThoughts(resolvedThoughts),
            linkedPostId = postId,
            trendingTag = cleanTag,
            createdAt = post.createdAt,
            dayIndex = newDay
        )
        // The slot may have been switched while the day generated: don't write
        // this day's history (or autosave) into the new timeline.
        if (!epochUnchanged(startedEpoch)) {
            return PublishPostOutcome(
                postId = postId,
                historyEntry = historyEntry,
                bannerPreview = "Timeline changed during generation; the rest of the day was not saved.",
                generationError = "Timeline changed during generation."
            )
        }
        dao.upsertHistoryEntry(historyEntry)

        val bannerText = buildString {
            append(resolvedImpact)
            if (length < 180 && resolvedResult != resolvedImpact) {
                append(" ")
                append(resolvedResult)
            }
        }.trim().take(300)

        // Final state: top-up comments, relationship impacts, history entry.
        autosaveCurrentToActiveSlot()
        return PublishPostOutcome(
            postId = postId,
            historyEntry = historyEntry,
            bannerPreview = bannerText,
            generationError = generationError
        )
    }

    private data class PublishReactions(
        val comments: List<PostCommentEntity>,
        val resultSummary: String,
        val impactSummary: String,
        val impacts: List<RelationshipImpact>
    )

    /**
     * The first AI request of a publish: likes and comments reacting to the
     * user's own post. Returns the persisted comments plus the summaries and
     * relationship impacts used by the post's history entry.
     */
    private suspend fun generatePublishReactions(
        user: UserProfileEntity,
        eligiblePool: MutableList<AiCharacterEntity>,
        memory: AiMemory,
        post: SocialPostEntity,
        postBitmap: Bitmap?,
        dayIndex: Int,
        startedEpoch: Long
    ): PublishReactions {
        suspend fun request(bitmap: Bitmap?) = aiService.generatePostReactions(
            userProfile = user,
            eligibleCharacters = eligiblePool,
            memory = memory,
            postAuthorName = user.name,
            postAuthorHandle = user.username,
            post = post,
            postBitmap = bitmap,
            minComments = 6,
            maxComments = 12
        )
        val batch = try {
            request(postBitmap)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (postBitmap == null) throw e
            // Some upstreams reject JSON mode together with image input.
            // The post's text alone still supports reactions.
            Log.w(TAG, "Image reaction request failed; retrying without the image", e)
            request(null)
        }
        // Timeline switched while the model ran: these reactions belong to
        // the old slot. Write nothing into the new one.
        if (!epochUnchanged(startedEpoch)) {
            return PublishReactions(emptyList(), "", "", emptyList())
        }
        if (batch.extraLikes > 0) {
            // Atomic increment: a concurrent like toggle can't be clobbered.
            dao.addLikeCount(post.id, batch.extraLikes)
        }
        val now = System.currentTimeMillis()
        val commentEntities = batch.comments.mapIndexedNotNull { idx, draft ->
            val author = resolveOrCreateAccount(draft.characterId, draft.autoAccount, eligiblePool)
                ?: return@mapIndexedNotNull null
            PostCommentEntity(
                id = "cmt_${UUID.randomUUID().toString()}",
                postId = post.id,
                authorId = author.id,
                isUserAuthor = false,
                authorName = author.name,
                authorUsername = author.username,
                authorAvatarPath = author.avatarPath,
                textContent = draft.textContent,
                createdAt = now + idx * 900L,
                dayIndex = dayIndex
            )
        }
        if (commentEntities.isNotEmpty()) {
            dao.upsertComments(commentEntities)
        }
        updateGenerationProgress { progress ->
            progress.copy(textDone = progress.textDone + commentEntities.size)
        }
        // Likes + first reactions are committed; save them before the
        // possible top-up batch below can fail.
        autosaveCurrentToActiveSlot()

        val allComments = commentEntities.toMutableList()
        if (commentEntities.size < 6) {
            val neededMin = 6 - commentEntities.size
            val neededMax = (10 - commentEntities.size).coerceAtLeast(neededMin)
            val extraBatch = aiService.generatePostReactions(
                userProfile = user,
                eligibleCharacters = eligiblePool,
                memory = memory,
                postAuthorName = user.name,
                postAuthorHandle = user.username,
                post = post,
                postBitmap = null,
                minComments = neededMin,
                maxComments = neededMax,
                existingCommentTexts = commentEntities.map { it.textContent }
            )
            val extraEntities = extraBatch.comments.take(neededMax).mapIndexedNotNull { idx, draft ->
                val author = resolveOrCreateAccount(draft.characterId, draft.autoAccount, eligiblePool)
                    ?: return@mapIndexedNotNull null
                PostCommentEntity(
                    id = "cmt_${UUID.randomUUID().toString()}",
                    postId = post.id,
                    authorId = author.id,
                    isUserAuthor = false,
                    authorName = author.name,
                    authorUsername = author.username,
                    authorAvatarPath = author.avatarPath,
                    textContent = draft.textContent,
                    createdAt = System.currentTimeMillis() + (idx + 1) * 500L,
                    dayIndex = dayIndex
                )
            }
            if (extraEntities.isNotEmpty()) {
                dao.upsertComments(extraEntities)
                allComments += extraEntities
                updateGenerationProgress { progress ->
                    progress.copy(textDone = progress.textDone + extraEntities.size)
                }
            }
        }
        return PublishReactions(
            comments = allComments,
            resultSummary = batch.resultSummary,
            impactSummary = batch.impactSummary,
            impacts = batch.relationshipImpacts
        )
    }

    // --- Random Events & History Operations ---

    suspend fun generateRandomEvent(eventCategory: EventCategory = EventCategory.RANDOM): RandomEventDraft {
        val user = dao.getUserProfileOnce() ?: UserProfileEntity(1, "Alex", "alex", "")
        val eligiblePool = dao.getAllCharactersOnce()
            .filter { (!it.isAutoGenerated && !it.isNewsAccount) || it.isRetained }
        val memory = loadAiMemory()
        setGenerationProgress(GenerationProgress(textTotal = null, isTextPhase = true))
        return try {
            aiService.generateRandomEvent(
                userProfile = user,
                eligibleCharacters = eligiblePool,
                memory = memory,
                eventCategory = eventCategory
            )
        } finally {
            finishTextGenerationProgress()
        }
    }

    suspend fun resolveEventAndSave(
        eventDraft: RandomEventDraft,
        selectedOptionIndex: Int,
        d20Value: Int?,
        existingHistoryId: String? = null,
        previousResultDescription: String? = null
    ): ResolvedEventOutcome {
        val user = dao.getUserProfileOnce() ?: UserProfileEntity(1, "Alex", "alex", "")
        val eligiblePool = dao.getAllCharactersOnce()
            .filter { (!it.isAutoGenerated && !it.isNewsAccount) || it.isRetained }
        val safeIdx = selectedOptionIndex.coerceIn(0, (eventDraft.options.size - 1).coerceAtLeast(0))
        val chosenOption = eventDraft.options.getOrElse(safeIdx) {
            EventOptionSpec("Respond", "Handle the situation in your own style.")
        }
        val ephemeralD20 = d20Value?.coerceIn(1, 20)
        val memory = loadAiMemory()

        setGenerationProgress(GenerationProgress(textTotal = null, isTextPhase = true))
        val resolution = try {
            aiService.resolveEventOutcome(
                userProfile = user,
                eligibleCharacters = eligiblePool,
                memory = memory,
                eventTitle = eventDraft.title,
                eventDescription = eventDraft.description,
                chosenOption = chosenOption,
                d20Value = ephemeralD20,
                previousResultDescription = previousResultDescription
            )
        } finally {
            finishTextGenerationProgress()
        }

        val existing = existingHistoryId?.let { dao.getHistoryEntryOnce(it) }
        val poolMap = eligiblePool.associateBy { it.id }.toMutableMap()
        val reverted = if (existing != null) {
            // Undo prior deltas from this event when regenerating responses so scores stay accurate.
            // Not persisted yet: revert + apply + history entry commit atomically below.
            val priorThoughts = HistoryJsonCodec.decodeThoughts(existing.accountThoughtsJson)
            priorThoughts.mapNotNull { old ->
                val charId = old.characterId ?: return@mapNotNull null
                val cur = poolMap[charId] ?: return@mapNotNull null
                if (!cur.isUserCreated || old.scoreDelta == 0) return@mapNotNull null
                val updated = cur.copy(
                    relationshipScore = (cur.relationshipScore - old.scoreDelta).coerceIn(-100, 100)
                )
                poolMap[charId] = updated
                updated
            }
        } else {
            emptyList()
        }

        val (resolvedThoughts, impactedCharacters) = applyRelationshipImpacts(
            impacts = resolution.relationshipImpacts,
            charactersById = poolMap,
            persist = false
        )

        val entry = HistoryEntryEntity(
            relationshipsJson = existing?.regeneratedRelationships(
                resolution.relationshipImpacts.filter { poolMap[it.characterId]?.isUserCreated == true }
            ),
            id = existing?.id ?: "hist_evt_${UUID.randomUUID().toString()}",
            entryType = HistoryEntryType.EVENT.name,
            title = eventDraft.title,
            description = eventDraft.description,
            resultDescription = resolution.resultDescription,
            impactSummary = resolution.impactSummary,
            optionsJson = HistoryJsonCodec.encodeOptions(eventDraft.options),
            selectedOptionIndex = safeIdx,
            selectedOptionLabel = chosenOption.title,
            accountThoughtsJson = HistoryJsonCodec.encodeThoughts(resolvedThoughts),
            linkedPostId = null,
            trendingTag = null,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            // A fresh resolution opens a new day; regenerating an old
            // entry's responses keeps the day it originally happened on.
            dayIndex = existing?.dayIndex ?: beginNewDay()
        )
        // One transaction: a crash can never leave reverted scores in the DB
        // without the history entry that records them (which would make the
        // next regeneration revert the same deltas twice).
        val savedEntry = dao.applyEventResolution(reverted, impactedCharacters, entry)

        val popupText = resolution.shortPopupSummary.ifBlank { resolution.resultDescription }.take(300)
        // Covers fresh resolutions and response regenerations alike
        // (relationship-score reverts/re-applies included).
        autosaveCurrentToActiveSlot()
        return ResolvedEventOutcome(entry = savedEntry, shortPopupSummary = popupText)
    }

    suspend fun regenerateEventResponsesForHistoryEntry(entryId: String): ResolvedEventOutcome? {
        val existing = dao.getHistoryEntryOnce(entryId) ?: return null
        if (existing.entryType != HistoryEntryType.EVENT.name) return null
        val options = HistoryJsonCodec.decodeOptions(existing.optionsJson)
            .ifEmpty {
                listOf(
                    EventOptionSpec(
                        title = existing.selectedOptionLabel.ifBlank { "Respond" },
                        description = "Follow through on your chosen response."
                    )
                )
            }
        val draft = RandomEventDraft(
            title = existing.title,
            description = existing.description,
            options = options
        )
        // The original d20 was intentionally never persisted, so a regeneration
        // works from the saved outcome instead of re-rolling or revealing it again.
        return resolveEventAndSave(
            eventDraft = draft,
            selectedOptionIndex = existing.selectedOptionIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0)),
            d20Value = null,
            existingHistoryId = existing.id,
            previousResultDescription = existing.resultDescription
        )
    }

    suspend fun generateRelationshipTitleForType(
        characterId: String,
        titleType: RelationshipTitleType
    ): AiCharacterEntity? {
        val user = dao.getUserProfileOnce() ?: UserProfileEntity(1, "Alex", "alex", "")
        val character = dao.getCharacterOnce(characterId) ?: return null
        if (!character.isUserCreated) return character
        val newTitle = aiService.generateRelationshipTitleForType(
            userProfile = user,
            character = character,
            titleType = titleType
        )
        // Only update the relationship title; keep the current -100..100 score
        // unchanged. Re-read the row: the AI call may have taken seconds and
        // another action may have changed the score meanwhile.
        val fresh = dao.getCharacterOnce(characterId) ?: return null
        val updated = fresh.copy(relationshipTitle = newTitle)
        dao.upsertCharacter(updated)
        autosaveCurrentToActiveSlot()
        return updated
    }

    /**
     * Applies AI relationship impacts to the given characters. Returns the
     * history thoughts plus the updated rows; persists them unless
     * [persist] is false (event resolution batches them with its history
     * entry in one transaction). Records the *applied* delta (after the
     * ±100 clamp), so regenerating an event can revert exactly what it did.
     */
    private suspend fun applyRelationshipImpacts(
        impacts: List<RelationshipImpact>,
        charactersById: Map<String, AiCharacterEntity>,
        persist: Boolean = true
    ): Pair<List<AccountThought>, List<AiCharacterEntity>> {
        if (impacts.isEmpty()) return emptyList<AccountThought>() to emptyList()
        val updatedCharacters = mutableListOf<AiCharacterEntity>()
        val thoughts = mutableListOf<AccountThought>()
        impacts.forEach { impact ->
            val current = charactersById[impact.characterId] ?: return@forEach
            if (!current.isUserCreated) return@forEach
            val newScore = (current.relationshipScore + impact.scoreDelta).coerceIn(-100, 100)
            val appliedDelta = newScore - current.relationshipScore
            val newTitle = impact.newTitle.ifBlank { current.relationshipTitle }
            updatedCharacters.add(
                current.copy(
                    relationshipScore = newScore,
                    relationshipTitle = newTitle
                )
            )
            thoughts.add(
                AccountThought(
                    characterId = current.id,
                    accountName = current.name,
                    accountHandle = current.username,
                    sentiment = impact.sentiment,
                    thought = impact.thought,
                    // The applied (clamped) delta: reverting must restore the
                    // exact previous score even at the ±100 bounds.
                    scoreDelta = appliedDelta,
                    newRelationshipTitle = newTitle
                )
            )
        }
        if (persist && updatedCharacters.isNotEmpty()) {
            dao.upsertCharacters(updatedCharacters)
        }
        return thoughts to updatedCharacters
    }

    suspend fun regenerateComment(postId: String, commentId: String) {
        val epoch = currentWorkspaceEpoch()
        val post = checkNotNull(dao.getPostOnce(postId))
        val comments = dao.getCommentsForPostOnce(postId)
        val original = comments.first { it.id == commentId }
        require(!original.isUserAuthor)
        val author = checkNotNull(dao.getCharacterOnce(original.authorId))
        val user = checkNotNull(dao.getUserProfileOnce())
        val postAuthor = if (post.isUserAuthor) user.username
            else dao.getCharacterOnce(post.authorId)?.username
        val replacement = aiService.regenerateComment(
            user, author, loadAiMemory(), post, postAuthor, comments, original,
            if (post.imageStatus == ImageStatus.READY.name) {
                mediaStore.loadBitmap(post.imagePath, maxDimension = 1024)
            } else null
        )
        slotSaveMutex.withLock {
            if (!epochUnchanged(epoch)) return
            check(dao.replaceAiComment(
                post.id, post.authorId, post.textContent,
                original.id, author.id, original.textContent, replacement
            ) == 1) { "The original thread changed." }
        }
        autosaveCurrentToActiveSlot()
    }

    suspend fun sendCommentAndGenerateReply(postId: String, replyText: String) {
        val user = dao.getUserProfileOnce() ?: UserProfileEntity(1, "Alex", "alex", "")
        val post = dao.getPostOnce(postId) ?: return
        val now = System.currentTimeMillis()
        // Commenting does not advance the day; it stamps the open one.
        val stampDay = currentDayForStamping()
        val userComment = PostCommentEntity(
            id = "cmt_${UUID.randomUUID().toString()}",
            postId = postId,
            authorId = "user",
            isUserAuthor = true,
            authorName = user.name,
            authorUsername = user.username,
            authorAvatarPath = user.avatarPath,
            textContent = replyText.trim(),
            createdAt = now,
            dayIndex = stampDay
        )
        dao.upsertComment(userComment)
        // Save the user's comment before the AI reply is generated, so it
        // reaches the slot even if that generation fails.
        autosaveCurrentToActiveSlot()

        val allCharacters = dao.getAllCharactersOnce()
        val history = dao.getCommentsForPostOnce(postId)
        val threadAuthorIds = history.map { it.authorId }.toSet() + post.authorId
        val eligiblePool = allCharacters
            .filter { (!it.isAutoGenerated && !it.isNewsAccount) || it.isRetained || it.id in threadAuthorIds }
            .toMutableList()
        // The thread's post image is included only because this reply is a comment
        // under that exact post, and only once the image is ready.
        val threadPostBitmap = if (post.imageStatus == ImageStatus.READY.name) {
            mediaStore.loadBitmap(post.imagePath, maxDimension = 1024)
        } else {
            null
        }
        val startedEpoch = currentWorkspaceEpoch()
        val result = aiService.generateThreadReply(
            userProfile = user,
            eligibleCharacters = eligiblePool,
            allCharacters = allCharacters,
            memory = loadAiMemory(),
            post = post,
            existingComments = history,
            userReplyText = replyText.trim(),
            postBitmap = threadPostBitmap
        )
        // Slot switched while the model ran: the reply belongs to the old one.
        if (!epochUnchanged(startedEpoch)) return
        val aiEntities = result.replies.mapIndexedNotNull { idx, draft ->
            val author = resolveOrCreateAccount(draft.characterId, draft.autoAccount, eligiblePool)
                ?: return@mapIndexedNotNull null
            PostCommentEntity(
                id = "cmt_${UUID.randomUUID().toString()}",
                postId = postId,
                authorId = author.id,
                isUserAuthor = false,
                authorName = author.name,
                authorUsername = author.username,
                authorAvatarPath = author.avatarPath,
                textContent = draft.textContent,
                createdAt = System.currentTimeMillis() + (idx + 1) * 700L,
                dayIndex = stampDay
            )
        }
        if (aiEntities.isNotEmpty()) {
            dao.upsertComments(aiEntities)
        }
        val (_, impactedCharacters) = applyRelationshipImpacts(
            impacts = result.relationshipImpacts,
            charactersById = dao.getAllCharactersOnce().associateBy { it.id }
        )
        if (impactedCharacters.isNotEmpty()) {
            dao.upsertCharacters(impactedCharacters)
        }
        autosaveCurrentToActiveSlot()
    }

    suspend fun sendDirectMessage(
        characterId: String,
        userText: String,
        onStreamingPartial: (String) -> Unit
    ) {
        val user = dao.getUserProfileOnce() ?: UserProfileEntity(1, "Alex", "alex", "")
        val character = dao.getCharacterOnce(characterId)
            ?: throw IllegalStateException("Character not found.")
        val cleanText = userText.trim()
        if (cleanText.isBlank()) return

        val recentBefore = dao.getMessagesForCharacterOnce(characterId)
        // Chatting does not advance the day; it stamps the open one.
        val stampDay = currentDayForStamping()
        val userMsg = DirectMessageEntity(
            id = "dm_${UUID.randomUUID().toString()}",
            characterId = characterId,
            isFromUser = true,
            textContent = cleanText,
            createdAt = System.currentTimeMillis(),
            dayIndex = stampDay
        )
        dao.upsertMessage(userMsg)
        // Save the outgoing DM before streaming the reply, so it reaches
        // the slot even if the reply generation fails.
        autosaveCurrentToActiveSlot()

        val otherAccounts = dao.getAllCharactersOnce()
            .filter { it.id != characterId && ((!it.isAutoGenerated && !it.isNewsAccount) || it.isRetained) }
        val startedEpoch = currentWorkspaceEpoch()
        val reply = aiService.streamDirectMessageReply(
            userProfile = user,
            character = character,
            otherAccounts = otherAccounts,
            memory = loadAiMemory(),
            recentMessages = recentBefore,
            userMessage = cleanText,
            onPartialText = onStreamingPartial
        )
        // A slot switch while the reply streamed means this conversation no
        // longer belongs to the open timeline; don't write into the new slot.
        if (!epochUnchanged(startedEpoch)) return
        dao.upsertMessage(
            DirectMessageEntity(
                id = "dm_${UUID.randomUUID().toString()}",
                characterId = characterId,
                isFromUser = false,
                textContent = reply,
                createdAt = System.currentTimeMillis(),
                dayIndex = stampDay
            )
        )
        autosaveCurrentToActiveSlot()
    }

    suspend fun triggerProactiveDm(
        triggerContext: String,
        force: Boolean = false,
        dayIndex: Int? = null,
        expectedActiveSlotId: String? = null,
        startedEpoch: Long = currentWorkspaceEpoch()
    ): ProactiveDmOutcome? {
        val settings = preferences.globalSettings.first()
        if (!force && !settings.proactiveDmsEnabled) return null
        if (!epochUnchanged(startedEpoch)) return null
        if (expectedActiveSlotId != null &&
            preferences.activeSlotId.first() != expectedActiveSlotId
        ) {
            return null
        }

        val user = dao.getUserProfileOnce() ?: UserProfileEntity(1, "Alex", "alex", "")
        val allCharacters = dao.getAllCharactersOnce()
        // Only custom accounts may start a DM: starter cast, auto-generated
        // regulars, and news outlets never message the player first.
        val candidates = allCharacters.filter {
            it.isUserCreated && !it.isNewsAccount
        }
        if (candidates.isEmpty()) return null

        val draft = aiService.generateProactiveDm(
            userProfile = user,
            candidates = candidates,
            memory = loadAiMemory(),
            triggerContext = triggerContext
        )

        // The slot may have switched while the model was generating; a
        // day-end DM belongs to the slot whose day ended, nowhere else.
        if (!epochUnchanged(startedEpoch)) return null
        if (expectedActiveSlotId != null &&
            preferences.activeSlotId.first() != expectedActiveSlotId
        ) {
            return null
        }
        // Never re-attribute the message to a different account than the one
        // it was written for; the caller logs and skips this roll instead.
        val sender = candidates.find { it.id == draft.characterId }
            ?: throw IllegalStateException("Proactive DM chose an unknown account.")
        val msg = DirectMessageEntity(
            id = "dm_${UUID.randomUUID().toString()}",
            characterId = sender.id,
            isFromUser = false,
            textContent = draft.messageText,
            createdAt = System.currentTimeMillis(),
            dayIndex = dayIndex ?: currentDayForStamping()
        )
        slotSaveMutex.withLock {
            if (!epochUnchanged(startedEpoch)) return null
            dao.upsertMessage(msg)
        }
        // Proactive DMs arrive in the background (often while the user is
        // elsewhere); save them now so switching slots can't lose them.
        autosaveCurrentToActiveSlot()
        if (!epochUnchanged(startedEpoch)) return null
        return ProactiveDmOutcome(character = sender, message = msg)
    }

    /**
     * One consistent snapshot per AI operation. Loading all rows is deliberate:
     * the simulation's canon is small compared with the model context, and this
     * avoids model-written summaries drifting from the database.
     */
    private suspend fun loadAiMemory(): AiMemory = AiMemorySnapshot(
        userProfile = dao.getUserProfileOnce(),
        characters = dao.getAllCharactersOnce(),
        historyEntries = dao.getAllHistoryEntriesOnce(),
        posts = dao.getAllPostsOnce(),
        comments = dao.getAllCommentsOnce(),
        messages = dao.getAllMessagesOnce(),
        currentDay = dao.getCurrentDayOnce()
    ).toMemory()

    private fun sanitizeUsername(input: String): String {
        val cleaned = input.trim()
            .removePrefix("@")
            .lowercase()
            .replace(Regex("[^a-z0-9._]"), "")
        return cleaned.ifBlank { "ai_social_media_user" }
    }
}
