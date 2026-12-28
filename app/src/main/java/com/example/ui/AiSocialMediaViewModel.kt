package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.SocialAiService
import com.example.data.AiSocialMediaRepository
import com.example.data.ProactiveDmOutcome
import com.example.data.local.AiCharacterEntity
import com.example.data.local.BackupException
import com.example.data.local.BackupManager
import com.example.data.local.DirectMessageEntity
import com.example.data.local.EventCategory
import com.example.data.local.InternalBackupInfo
import com.example.data.local.PendingBackupRestore
import com.example.data.local.HistoryEntryDisplay
import com.example.data.local.HistoryEntryEntity
import com.example.data.local.HistoryJsonCodec
import com.example.data.local.LocalMediaStore
import com.example.data.local.AiSocialMediaDatabase
import com.example.data.local.PostCommentEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.RandomEventDraft
import com.example.data.local.RelationshipTitleType
import com.example.data.local.SocialPostEntity
import com.example.data.local.UserProfileEntity
import com.example.data.local.d20TierLabel
import com.example.ui.theme.AppThemeOption
import com.example.update.AppUpdateRepository
import com.example.update.AvailableUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "AiSocialMediaViewModel"

sealed interface AiTaskState {
    data object Idle : AiTaskState
    data class Loading(val label: String, val regeneratingCommentId: String? = null) : AiTaskState
    data class Error(val message: String) : AiTaskState
}

/** GitHub-release auto-update lifecycle, rendered by AppUpdateDialog. */
sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data object UpToDate : AppUpdateState
    data class Available(val update: AvailableUpdate) : AppUpdateState
    data class Downloading(val update: AvailableUpdate, val progress: Float?) : AppUpdateState
    data class ReadyToInstall(val update: AvailableUpdate) : AppUpdateState
    data class Error(val message: String) : AppUpdateState
}

data class PostWithDetails(
    val post: SocialPostEntity,
    val authorName: String,
    val authorUsername: String,
    val authorAvatarPath: String?,
    val authorBio: String,
    val comments: List<PostCommentEntity>
)

data class PostSuggestionsUiState(
    val suggestions: List<String> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

data class ConversationPreview(
    val character: AiCharacterEntity,
    val lastMessage: DirectMessageEntity?
)

data class D20RevealData(
    val roll: Int,
    val tierLabel: String,
    val wasRolled: Boolean
)

data class ImpactBannerData(
    val historyEntryId: String? = null,
    val dmCharacterId: String? = null,
    val badgeLabel: String,
    val previewText: String,
    val isEvent: Boolean = false,
    val isDm: Boolean = false
)

sealed interface EventModalState {
    data object Closed : EventModalState

    /** Pre-generation picker: the user chooses the event genre (or Random). */
    data class ChoosingType(val selected: EventCategory = EventCategory.RANDOM) : EventModalState
    data object GeneratingEvent : EventModalState
    data class GenerationFailed(val message: String) : EventModalState
    data class Ready(
        val draft: RandomEventDraft,
        val selectedOptionIndex: Int = 0,
        val diceRollEnabled: Boolean = true,
        val manualD20: Int = 12,
        val errorMessage: String? = null
    ) : EventModalState
    data class Resolving(
        val draft: RandomEventDraft,
        val selectedOptionIndex: Int,
        val diceRollEnabled: Boolean,
        val chosenD20: Int
    ) : EventModalState
    data class Resolved(
        val draft: RandomEventDraft,
        val entry: HistoryEntryDisplay,
        // Kept in memory only for this open modal session; never persisted.
        val chosenD20: Int,
        val wasRolled: Boolean = true,
        val isRegeneratingResponses: Boolean = false,
        val errorMessage: String? = null
    ) : EventModalState
}

/** True only while event work is actually running (not parked awaiting a tap). */
internal fun EventModalState.isActivelyGenerating(): Boolean = when (this) {
    EventModalState.GeneratingEvent -> true
    is EventModalState.Resolving -> true
    is EventModalState.Resolved -> isRegeneratingResponses
    EventModalState.Closed -> false
    is EventModalState.ChoosingType,
    is EventModalState.GenerationFailed,
    is EventModalState.Ready -> false
}

/**
 * Day whose feed still needs a Pulse once the event outcome menu closes, or
 * null when closing the modal should not pulse. A resolved event has already
 * opened its day, but retrying the outcome ("Regen Replies") keeps the menu
 * open, so the pulse runs only when the user actually exits.
 */
internal fun EventModalState.pendingEventPulseDay(): Int? = when (this) {
    is EventModalState.Resolved ->
        if (isRegeneratingResponses) null else entry.entity.dayIndex
    else -> null
}

@OptIn(ExperimentalCoroutinesApi::class)
class AiSocialMediaViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AiSocialMediaDatabase.getInstance(application)
    private val mediaStore = LocalMediaStore(application)
    private val prefs = PreferencesRepository(application)

    // BeaverNet key-usage pause: while a generation is paused on this, the UI shows
    // BeaverKeyIssueDialog; Save & Continue completes the waiters and the same
    // requests resume, Cancel completes them exceptionally and stops them.
    // A *queue* of deferreds: several generations can run concurrently (pulse +
    // DM), and a single shared slot would orphan the first waiter forever.
    private val _beaverKeyIssueMessage = MutableStateFlow<String?>(null)
    val beaverKeyIssueMessage = _beaverKeyIssueMessage.asStateFlow()
    private val beaverKeyWaiters = mutableListOf<CompletableDeferred<Unit>>()

    // --- Generation job tracking ---------------------------------------------
    // Long-running AI work started through launchGeneration() is cancelled on
    // timeline switches/resets, and completions check the workspace epoch so a
    // job that finished anyway can't resurrect state or write into a new slot.
    private val generationJobs = mutableSetOf<Job>()

    private fun launchGeneration(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit): Job {
        val job = viewModelScope.launch(block = block)
        synchronized(generationJobs) { generationJobs += job }
        job.invokeOnCompletion {
            synchronized(generationJobs) { generationJobs -= job }
        }
        return job
    }

    private fun cancelAllGenerations() {
        val jobs = synchronized(generationJobs) { generationJobs.toList() }
        jobs.forEach { it.cancel() }
        // Cancelled jobs never reach their completion code, so the states they
        // owned must be settled here or the UI would stay Loading forever.
        _feedTaskState.value = AiTaskState.Idle
        _composeTaskState.value = AiTaskState.Idle
        _threadTaskState.value = AiTaskState.Idle
        _chatTaskState.value = AiTaskState.Idle
        _portraitGenState.value = AiTaskState.Idle
        _streamingDmText.value = null
        _eventModalState.value = EventModalState.Closed
        _regeneratingHistoryId.value = null
        _regeneratingPosts.value = emptySet()
        _generatingTitleFor.value = null
        _proactiveDmLoading.value = false
        eventJob = null
    }

    /** Tracks the event-sheet generation so dismiss can cancel it. */
    private var eventJob: Job? = null

    private val aiService = SocialAiService(
        beaverApiKeyProvider = { prefs.beaverNetApiKey.first() },
        hordeApiKeyProvider = { prefs.hordeApiKey.first() },
        keyIssuePauseHandler = { message -> awaitBeaverKeyIssueResolution(message) }
    )
    private val backupManager = BackupManager(
        context = application,
        dao = database.aiSocialMediaDao(),
        mediaStore = mediaStore,
        preferences = prefs
    )
    private val repository = AiSocialMediaRepository(
        dao = database.aiSocialMediaDao(),
        mediaStore = mediaStore,
        preferences = prefs,
        aiService = aiService,
        backupManager = backupManager
    )

    // Feed window: null = follow the current day (only today loads);
    // scrolling down expands it one earlier day at a time. Declared before
    // postsWithDetails, which combines over it.
    private val _oldestLoadedDay = MutableStateFlow<Int?>(null)

    private val effectiveFromDay: Flow<Int> =
        combine(repository.currentDay, _oldestLoadedDay) { current, oldest ->
            oldest ?: current
        }

    val currentDay: StateFlow<Int> = repository.currentDay.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 1
    )

    val oldestLoadedDay: StateFlow<Int> = effectiveFromDay.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 1
    )

    val hasOlderDays: StateFlow<Boolean> =
        combine(effectiveFromDay, repository.firstDay) { fromDay, firstDay ->
            fromDay > firstDay
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    /** Every post id (lightweight) for existence checks in History/Profile. */
    val allPostIds: StateFlow<Set<String>> = repository.allPostIds.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptySet()
    )

    /** Expands the feed window by one earlier day (scroll-to-load trigger). */
    fun loadPreviousDay() {
        val base = _oldestLoadedDay.value ?: currentDay.value
        if (base > 1) _oldestLoadedDay.value = base - 1
    }

    private fun resetFeedWindow() {
        _oldestLoadedDay.value = null
        _selectedTag.value = null
    }

    val globalSettings: StateFlow<com.example.data.local.GlobalSettings> = repository.globalSettings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = com.example.data.local.GlobalSettings()
    )

    val activeTheme: StateFlow<AppThemeOption> = repository.activeTheme.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppThemeOption.MIDNIGHT
    )

    val saveSlots: StateFlow<List<com.example.data.local.SaveSlotEntity>> = repository.saveSlots.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val activeSlotId: StateFlow<String?> = repository.activeSlotId.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    val totalMessageCount: StateFlow<Int> = repository.allMessages
        .let { flow ->
            kotlinx.coroutines.flow.flow {
                flow.collect { emit(it.size) }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    val hasCompletedOnboarding: StateFlow<Boolean> = repository.hasCompletedOnboarding.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = true
    )

    val userProfile: StateFlow<UserProfileEntity?> = repository.userProfile.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    val characters: StateFlow<List<AiCharacterEntity>> = repository.characters.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private fun buildPostWithDetails(
        posts: List<SocialPostEntity>,
        chars: List<AiCharacterEntity>,
        user: UserProfileEntity?,
        comments: List<PostCommentEntity>
    ): List<PostWithDetails> {
        val charMap = chars.associateBy { it.id }
        val commentsByPost = comments.groupBy { it.postId }
        return posts.map { post ->
            if (post.isUserAuthor) {
                PostWithDetails(
                    post = post,
                    authorName = user?.name ?: "You",
                    authorUsername = user?.username ?: "you",
                    authorAvatarPath = user?.avatarPath,
                    authorBio = user?.bio ?: "",
                    comments = commentsByPost[post.id].orEmpty()
                )
            } else {
                val c = charMap[post.authorId]
                PostWithDetails(
                    post = post,
                    authorName = c?.name ?: "Member",
                    authorUsername = c?.username ?: "member",
                    authorAvatarPath = c?.avatarPath,
                    authorBio = c?.bio ?: "",
                    comments = commentsByPost[post.id].orEmpty()
                )
            }
        }
    }

    /**
     * Feed posts, windowed by day: only days from [effectiveFromDay] onward
     * are queried (and their comments), so posts older than the loaded
     * window never enter memory until the user scrolls them in.
     */
    val postsWithDetails: StateFlow<List<PostWithDetails>> =
        effectiveFromDay.flatMapLatest { fromDay ->
            combine(
                repository.observePostsFromDay(fromDay).flatMapLatest { posts ->
                    repository.observeCommentsForPosts(posts.map { it.id })
                        .map { comments -> posts to comments }
                },
                repository.characters,
                repository.userProfile
            ) { (posts, comments), chars, user ->
                buildPostWithDetails(posts, chars, user, comments)
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val conversations: StateFlow<List<ConversationPreview>> = combine(
        repository.characters,
        repository.allMessages
    ) { chars, messages ->
        val latestByChar = messages.groupBy { it.characterId }.mapValues { (_, list) ->
            list.maxByOrNull { it.createdAt }
        }
        chars.filter { (!it.isAutoGenerated && !it.isNewsAccount) || latestByChar[it.id] != null }
            .map { c -> ConversationPreview(c, latestByChar[c.id]) }
            .sortedByDescending { it.lastMessage?.createdAt ?: it.character.createdAt }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val historyEntries: StateFlow<List<HistoryEntryDisplay>> = repository.historyEntries
        .map { list -> list.map { it.toDisplay() } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _selectedTag = MutableStateFlow<String?>(null)
    val selectedTag: StateFlow<String?> = _selectedTag.asStateFlow()

    private val _feedTaskState = MutableStateFlow<AiTaskState>(AiTaskState.Idle)
    val feedTaskState: StateFlow<AiTaskState> = _feedTaskState.asStateFlow()

    /** Two-bar generation progress for the feed loading card (null when idle). */
    val generationProgress = repository.generationProgress.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = null
    )

    /** Post id -> 1-based place in the background image-generation queue. */
    val imageQueuePositions = repository.imageQueuePositions.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyMap()
    )

    private val _composeTaskState = MutableStateFlow<AiTaskState>(AiTaskState.Idle)
    val composeTaskState: StateFlow<AiTaskState> = _composeTaskState.asStateFlow()

    private val _postSuggestionsState = MutableStateFlow(PostSuggestionsUiState())
    val postSuggestionsState: StateFlow<PostSuggestionsUiState> = _postSuggestionsState.asStateFlow()
    private var postSuggestionsJob: Job? = null

    private val _threadTaskState = MutableStateFlow<AiTaskState>(AiTaskState.Idle)
    val threadTaskState: StateFlow<AiTaskState> = _threadTaskState.asStateFlow()

    private val _chatTaskState = MutableStateFlow<AiTaskState>(AiTaskState.Idle)
    val chatTaskState: StateFlow<AiTaskState> = _chatTaskState.asStateFlow()

    private val _streamingDmText = MutableStateFlow<String?>(null)
    val streamingDmText: StateFlow<String?> = _streamingDmText.asStateFlow()

    private val _portraitGenState = MutableStateFlow<AiTaskState>(AiTaskState.Idle)
    val portraitGenState: StateFlow<AiTaskState> = _portraitGenState.asStateFlow()

    private val _generatedPortraitPath = MutableStateFlow<String?>(null)
    val generatedPortraitPath: StateFlow<String?> = _generatedPortraitPath.asStateFlow()

    private val _menuStatusMessage = MutableStateFlow<String?>(null)
    val menuStatusMessage: StateFlow<String?> = _menuStatusMessage.asStateFlow()

    private val _eventModalState = MutableStateFlow<EventModalState>(EventModalState.Closed)
    val eventModalState: StateFlow<EventModalState> = _eventModalState.asStateFlow()

    /** Last genre picked in the event sheet; retries reuse it for this session. */
    private var lastEventCategory = EventCategory.RANDOM

    private val _topImpactBanner = MutableStateFlow<ImpactBannerData?>(null)
    val topImpactBanner: StateFlow<ImpactBannerData?> = _topImpactBanner.asStateFlow()

    private val _d20Reveal = MutableStateFlow<D20RevealData?>(null)
    val d20Reveal: StateFlow<D20RevealData?> = _d20Reveal.asStateFlow()

    fun dismissD20Reveal() {
        _d20Reveal.value = null
    }

    private val _regeneratingPosts = MutableStateFlow<Set<String>>(emptySet())
    val regeneratingPosts = _regeneratingPosts.asStateFlow()

    private val _regeneratingHistoryId = MutableStateFlow<String?>(null)
    val regeneratingHistoryId: StateFlow<String?> = _regeneratingHistoryId.asStateFlow()

    private val _generatingTitleFor = MutableStateFlow<Pair<String, RelationshipTitleType>?>(null)
    val generatingTitleFor: StateFlow<Pair<String, RelationshipTitleType>?> = _generatingTitleFor.asStateFlow()

    private val _proactiveDmLoading = MutableStateFlow(false)
    val proactiveDmLoading: StateFlow<Boolean> = _proactiveDmLoading.asStateFlow()

    private val _proactiveDmError = MutableStateFlow<String?>(null)
    val proactiveDmError: StateFlow<String?> = _proactiveDmError.asStateFlow()

    // Errors from the History and Character screens are shown there (not on
    // the Menu banner, which isn't composed while the user is on those screens).
    private val _historyError = MutableStateFlow<String?>(null)
    val historyError: StateFlow<String?> = _historyError.asStateFlow()

    fun clearHistoryError() {
        _historyError.value = null
    }

    private val _characterDetailError = MutableStateFlow<String?>(null)
    val characterDetailError: StateFlow<String?> = _characterDetailError.asStateFlow()

    fun clearCharacterDetailError() {
        _characterDetailError.value = null
    }

    /** True while an avatar/character save is running (prevents double-submit). */
    private val _savingCharacter = MutableStateFlow(false)
    val savingCharacter: StateFlow<Boolean> = _savingCharacter.asStateFlow()

    /**
     * True while any AI generation is actively running: feed pulse, compose
     * reactions, thread/DM replies, portrait, event generate/resolve/
     * regenerate, history regeneration, relationship-title generation,
     * proactive DMs, and the background post-image work (generation progress
     * stays non-null, and its queue stays non-empty, until the images finish
     * even after the text phase hides its loading card).
     *
     * The UI uses this to keep the screen on (FLAG_KEEP_SCREEN_ON in
     * MainActivity) and [setGenerationWakeLock] holds a partial wake lock for
     * the same span, so the phone can't sleep/lock mid-generation and stall
     * or time out the in-flight requests.
     *
     * A generation paused on the BeaverNet key dialog counts as *not*
     * generating: it is suspended awaiting user input, and holding the device
     * awake for that indefinitely would just drain the battery.
     */
    val isGenerating: StateFlow<Boolean> = combine(
        combine(
            _feedTaskState, _composeTaskState, _threadTaskState, _chatTaskState, _portraitGenState
        ) { feed, compose, thread, chat, portrait ->
            feed is AiTaskState.Loading || compose is AiTaskState.Loading ||
                thread is AiTaskState.Loading || chat is AiTaskState.Loading ||
                portrait is AiTaskState.Loading
        },
        combine(
            _eventModalState, _regeneratingHistoryId, _generatingTitleFor, _proactiveDmLoading,
            _postSuggestionsState
        ) { event, regenerating, generatingTitle, proactive, suggestions ->
            event.isActivelyGenerating() || regenerating != null ||
                generatingTitle != null || proactive || suggestions.isLoading
        },
        combine(generationProgress, imageQueuePositions, regeneratingPosts) { progress, queuedImages, posts ->
            progress != null || queuedImages.isNotEmpty() || posts.isNotEmpty()
        },
        _beaverKeyIssueMessage
    ) { taskLoading, eventLoading, mediaLoading, pausedForKey ->
        pausedForKey == null && (taskLoading || eventLoading || mediaLoading)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private var generationWakeLock: PowerManager.WakeLock? = null

    /**
     * Holds/releases the partial wake lock that keeps the CPU (and therefore
     * in-flight generation requests and background image work) running even
     * if the screen turns off or the app is backgrounded mid-generation.
     * Created lazily so construction never touches PowerManager, and
     * best-effort: a wake-lock failure must never break generation.
     */
    private fun setGenerationWakeLock(shouldHold: Boolean) {
        try {
            if (shouldHold) {
                val lock = generationWakeLock ?: (getApplication<Application>().getSystemService(Context.POWER_SERVICE) as? PowerManager)
                    ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:generation")
                    ?.apply { setReferenceCounted(false) }
                    ?: return
                generationWakeLock = lock
                if (!lock.isHeld) lock.acquire()
            } else {
                generationWakeLock?.takeIf { it.isHeld }?.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to ${if (shouldHold) "acquire" else "release"} generation wake lock", e)
        }
    }

    override fun onCleared() {
        setGenerationWakeLock(false)
        super.onCleared()
    }

    private val _unreadDmCharacterIds = MutableStateFlow<Set<String>>(emptySet())
    val unreadDmCharacterIds: StateFlow<Set<String>> = _unreadDmCharacterIds.asStateFlow()

    private val _activeChatCharacterId = MutableStateFlow<String?>(null)

    private var bannerAutoHideJob: Job? = null

    // --- Backup & restore state ------------------------------------------------
    // These MUST be declared before the init block below (like every other
    // state flow in this class). viewModelScope is Dispatchers.Main.immediate,
    // so the internalBackupsRevision collector launched in init runs inline
    // during construction on the main thread, and a StateFlow collector
    // receives the current value before any suspension. When these flows were
    // declared after init (added with the backup manager in "add backup
    // menu"), that first emission called refreshInternalBackupInfo() while
    // _internalBackups was still null — an NPE that crashed every cold start.
    private val _backupStatusMessage = MutableStateFlow<String?>(null)
    val backupStatusMessage = _backupStatusMessage.asStateFlow()

    private val _isBackupBusy = MutableStateFlow(false)
    val isBackupBusy = _isBackupBusy.asStateFlow()

    private val _pendingBackupRestore = MutableStateFlow<PendingBackupRestore?>(null)
    val pendingBackupRestore = _pendingBackupRestore.asStateFlow()

    private val _internalBackupInfo = MutableStateFlow<InternalBackupInfo?>(null)
    val internalBackupInfo = _internalBackupInfo.asStateFlow()

    /** Every on-device backup, newest first (Settings backup manager). */
    private val _internalBackups = MutableStateFlow<List<InternalBackupInfo>>(emptyList())
    val internalBackups = _internalBackups.asStateFlow()

    private fun HistoryEntryEntity.toDisplay(): HistoryEntryDisplay = HistoryEntryDisplay(
        entity = this,
        options = HistoryJsonCodec.decodeOptions(optionsJson),
        accountThoughts = HistoryJsonCodec.decodeThoughts(accountThoughtsJson)
    )

    private fun showImpactBanner(entryId: String, badgeLabel: String, previewText: String, isEvent: Boolean) {
        bannerAutoHideJob?.cancel()
        _topImpactBanner.value = ImpactBannerData(
            historyEntryId = entryId,
            badgeLabel = badgeLabel,
            previewText = previewText.trim().take(300),
            isEvent = isEvent
        )
        bannerAutoHideJob = viewModelScope.launch {
            delay(12_000L)
            _topImpactBanner.value = null
        }
    }

    private fun showDmBanner(characterId: String, characterName: String, messageText: String) {
        bannerAutoHideJob?.cancel()
        _topImpactBanner.value = ImpactBannerData(
            dmCharacterId = characterId,
            badgeLabel = "$characterName messaged you",
            previewText = messageText.trim().take(300),
            isDm = true
        )
        bannerAutoHideJob = viewModelScope.launch {
            delay(12_000L)
            _topImpactBanner.value = null
        }
    }

    fun dismissTopImpactBanner() {
        bannerAutoHideJob?.cancel()
        _topImpactBanner.value = null
    }

    init {
        viewModelScope.launch {
            repository.ensureSeeded()
            refreshInternalBackupInfo()
            // Weekly on-device safety backup (no-op when one is recent).
            repository.maybeCreateScheduledBackup()
            refreshInternalBackupInfo()
        }
        // Slot-save (and other automatic) backups land from the repository's
        // background scope; refresh the manager list whenever they change.
        viewModelScope.launch {
            repository.internalBackupsRevision.collect { refreshInternalBackupInfo() }
        }
        // Day-end proactive DMs arrive from the repository's background
        // day-end roll; surface them like the old mid-day ones did.
        viewModelScope.launch {
            repository.proactiveDmEvents.collect { outcome ->
                handleProactiveDmOutcome(outcome)
            }
        }
        // Keep the CPU awake while generating (see isGenerating) so device
        // sleep can't stall in-flight requests or background image work.
        viewModelScope.launch {
            isGenerating.collect { generating -> setGenerationWakeLock(generating) }
        }
        // Daily post suggestions belong to one slot/day; drop the in-memory
        // set (and any in-flight generation) when either changes so the next
        // composer open auto-generates a fresh set.
        viewModelScope.launch {
            combine(repository.currentDay, repository.activeSlotId) { day, slot -> day to slot }
                .distinctUntilChanged()
                .collect {
                    postSuggestionsJob?.cancel()
                    postSuggestionsJob = null
                    _postSuggestionsState.value = PostSuggestionsUiState()
                }
        }
    }

    private fun handleProactiveDmOutcome(outcome: ProactiveDmOutcome) {
        if (_activeChatCharacterId.value != outcome.character.id) {
            _unreadDmCharacterIds.value =
                _unreadDmCharacterIds.value + outcome.character.id
            showDmBanner(
                characterId = outcome.character.id,
                characterName = outcome.character.name,
                messageText = outcome.message.textContent
            )
        }
    }

    fun clearMenuStatusMessage() {
        _menuStatusMessage.value = null
    }

    fun saveToSlot(slotId: String, titleOverride: String? = null, notesOverride: String? = null) {
        viewModelScope.launch {
            val saved = repository.saveCurrentToSlot(slotId, titleOverride, notesOverride)
            if (saved != null) {
                _menuStatusMessage.value = "Saved to ${saved.title}"
            }
        }
    }

    fun loadSlot(slotId: String, saveCurrentFirst: Boolean = false, onLoaded: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                if (saveCurrentFirst) {
                    val currentId = activeSlotId.value
                    if (!currentId.isNullOrBlank() && currentId != slotId) {
                        repository.saveCurrentToSlot(currentId)
                    }
                }
                // In-flight generations belong to the outgoing timeline: stop
                // them before the workspace is replaced (their writes are also
                // epoch-guarded in the repository).
                cancelAllGenerations()
                val loaded = repository.loadSlot(slotId)
                resetFeedWindow()
                _menuStatusMessage.value = "Loaded ${loaded.title}"
                onLoaded()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load slot=$slotId", e)
                _menuStatusMessage.value = e.localizedMessage ?: "Couldn't load save slot."
            }
        }
    }

    fun startFreshInSlot(
        slotId: String,
        title: String,
        notes: String,
        universeDescription: String,
        mode: com.example.data.NewSlotMode,
        onReady: () -> Unit = {}
    ) {
        viewModelScope.launch {
            cancelAllGenerations()
            val slot = repository.startFreshInSlot(slotId, title, notes, universeDescription, mode)
            resetFeedWindow()
            _menuStatusMessage.value = "Started ${slot.title}"
            onReady()
        }
    }

    suspend fun importOxygen(items: List<com.example.data.OxygenItem>): Int {
        val newSave = items.any { it.universe }
        if (newSave) cancelAllGenerations()
        val missing = repository.importOxygen(database, items)
        if (newSave) resetFeedWindow()
        return missing
    }

    fun createNewSlot(
        title: String,
        notes: String,
        universeDescription: String,
        mode: com.example.data.NewSlotMode,
        onCreated: () -> Unit = {}
    ) {
        viewModelScope.launch {
            cancelAllGenerations()
            val slot = repository.createNewSlot(title, notes, universeDescription, mode)
            resetFeedWindow()
            _menuStatusMessage.value = "Created & loaded ${slot.title}"
            onCreated()
        }
    }

    fun updateUniverseDescription(universeDescription: String) {
        viewModelScope.launch {
            repository.updateUniverseDescription(universeDescription)
            _menuStatusMessage.value = "Updated universe description"
        }
    }

    fun renameSlot(slotId: String, newTitle: String, newNotes: String) {
        viewModelScope.launch {
            repository.renameSlot(slotId, newTitle, newNotes)
            _menuStatusMessage.value = "Renamed slot"
        }
    }

    fun duplicateSlot(slotId: String) {
        viewModelScope.launch {
            val copy = repository.duplicateSlot(slotId)
            if (copy != null) {
                _menuStatusMessage.value = "Duplicated as ${copy.title}"
            }
        }
    }

    fun deleteOrClearSlot(slotId: String) {
        viewModelScope.launch {
            repository.deleteOrClearSlot(slotId)
            _menuStatusMessage.value = "Slot cleared"
        }
    }

    private val _isResettingTimeline = MutableStateFlow(false)
    val isResettingTimeline: StateFlow<Boolean> = _isResettingTimeline.asStateFlow()

    /**
     * "Reset Timeline" (Menu): wipes the active timeline's posts, comments,
     * DMs, events/history and AI memory and removes every character the user
     * didn't create, keeping their profile, universe description and custom
     * characters (relationships reset). The repository takes a pre-reset
     * safety backup first, so a failed backup aborts the reset untouched.
     */
    fun resetCurrentTimeline() {
        if (_isResettingTimeline.value || _isBackupBusy.value) return
        viewModelScope.launch {
            _isResettingTimeline.value = true
            try {
                // Stop in-flight generations first: their completions would
                // otherwise resurrect cleared state and write into the wiped
                // timeline.
                cancelAllGenerations()
                val outcome = repository.resetCurrentTimeline()
                // Drop in-memory views of the wiped timeline (none of these
                // are persisted, so they would otherwise linger as ghosts).
                resetFeedWindow()
                _unreadDmCharacterIds.value = emptySet()
                _streamingDmText.value = null
                _eventModalState.value = EventModalState.Closed
                clearPortraitGenState()
                dismissTopImpactBanner()
                val keptLabel = if (outcome.keptCharacterCount == 1) {
                    "1 custom character"
                } else {
                    "${outcome.keptCharacterCount} custom characters"
                }
                _menuStatusMessage.value =
                    "Timeline reset — kept your profile, universe, and $keptLabel; " +
                        "cleared posts, comments, DMs, and events."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Timeline reset failed", e)
                _menuStatusMessage.value =
                    (e.localizedMessage ?: "Couldn't reset the timeline.") +
                        " Nothing was changed."
            } finally {
                _isResettingTimeline.value = false
            }
        }
    }

    fun observeCharacter(characterId: String) = repository.observeCharacter(characterId)

    fun observePost(postId: String) = repository.observePost(postId)

    fun observeComments(postId: String) = repository.observeCommentsForPost(postId)

    fun observeMessages(characterId: String) = repository.observeMessagesForCharacter(characterId)

    /** Single post for the thread screen, independent of the feed window. */
    fun observePostWithDetails(postId: String): Flow<PostWithDetails?> =
        combine(
            repository.observePost(postId),
            repository.characters,
            repository.userProfile,
            repository.observeCommentsForPost(postId)
        ) { post, chars, user, comments ->
            post?.let { buildPostWithDetails(listOf(it), chars, user, comments).firstOrNull() }
        }

    /** The player's own posts (Profile), independent of the feed window. */
    fun observeUserPosts(): Flow<List<PostWithDetails>> =
        combine(
            repository.observeUserPosts(),
            repository.characters,
            repository.userProfile,
            repository.allComments
        ) { posts, chars, user, comments ->
            buildPostWithDetails(posts, chars, user, comments)
        }

    /** One character's posts (Character detail), independent of the feed window. */
    fun observePostsByAuthor(authorId: String): Flow<List<PostWithDetails>> =
        combine(
            repository.observePostsByAuthor(authorId),
            repository.characters,
            repository.userProfile,
            repository.allComments
        ) { posts, chars, user, comments ->
            buildPostWithDetails(posts, chars, user, comments)
        }

    fun setTheme(option: AppThemeOption) {
        viewModelScope.launch {
            repository.setTheme(option)
        }
    }

    fun setPhotoGenMode(mode: com.example.data.local.PhotoGenMode) {
        viewModelScope.launch {
            repository.setPhotoGenMode(mode)
        }
    }

    fun setAutoReactionsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoReactionsEnabled(enabled)
        }
    }

    fun setProactiveDmsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setProactiveDmsEnabled(enabled)
        }
    }

    fun setConfirmBeforeSwitchingSaves(enabled: Boolean) {
        viewModelScope.launch {
            repository.setConfirmBeforeSwitchingSaves(enabled)
        }
    }

    fun setShowTrendingTags(enabled: Boolean) {
        viewModelScope.launch {
            repository.setShowTrendingTags(enabled)
        }
    }

    fun setAutoCheckForUpdates(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoCheckForUpdates(enabled)
        }
    }

    fun setBeaverNetApiKey(apiKey: String) {
        viewModelScope.launch {
            repository.setBeaverNetApiKey(apiKey)
        }
    }

    fun setHordeApiKey(apiKey: String) {
        viewModelScope.launch {
            repository.setHordeApiKey(apiKey)
        }
    }

    /**
     * Suspends the running generation until the user acts on the key dialog.
     * Throwing path: [cancelBeaverKeyIssue] completes the deferred exceptionally,
     * which propagates out of the AI call and stops the generation.
     */
    private suspend fun awaitBeaverKeyIssueResolution(message: String) {
        val deferred = CompletableDeferred<Unit>()
        synchronized(beaverKeyWaiters) { beaverKeyWaiters += deferred }
        _beaverKeyIssueMessage.value = message
        try {
            deferred.await()
        } finally {
            synchronized(beaverKeyWaiters) {
                beaverKeyWaiters -= deferred
                // Only clear the dialog once no other generation is waiting.
                if (beaverKeyWaiters.isEmpty()) _beaverKeyIssueMessage.value = null
            }
        }
    }

    /** Persists the (possibly corrected) key first, then resumes every paused request. */
    fun saveBeaverKeyAndResumeGeneration(apiKey: String) {
        viewModelScope.launch {
            repository.setBeaverNetApiKey(apiKey)
            val waiters = synchronized(beaverKeyWaiters) { beaverKeyWaiters.toList() }
            waiters.forEach { it.complete(Unit) }
        }
    }

    fun cancelBeaverKeyIssue() {
        val waiters = synchronized(beaverKeyWaiters) { beaverKeyWaiters.toList() }
        waiters.forEach {
            it.completeExceptionally(
                IllegalStateException("Generation stopped: BeaverNet key check was cancelled.")
            )
        }
    }

    // --- GitHub-release auto-update ------------------------------------------

    private val _appUpdateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val appUpdateState = _appUpdateState.asStateFlow()

    private var downloadedUpdateFile: File? = null

    /**
     * Checks GitHub Releases for a newer build.
     *
     * Silent (startup) checks respect the "check for updates" setting and any
     * version the user dismissed with "Later", and they never surface errors.
     * Manual checks always run and report UpToDate/Error for the Settings UI.
     */
    fun checkForUpdates(manual: Boolean = false) {
        if (_appUpdateState.value is AppUpdateState.Checking ||
            _appUpdateState.value is AppUpdateState.Downloading
        ) {
            return
        }
        viewModelScope.launch {
            _appUpdateState.value = AppUpdateState.Checking
            try {
                if (!manual && !repository.globalSettings.first().autoCheckForUpdates) {
                    _appUpdateState.value = AppUpdateState.Idle
                    return@launch
                }
                val update = AppUpdateRepository.checkForUpdate()
                when {
                    update == null -> {
                        _appUpdateState.value =
                            if (manual) AppUpdateState.UpToDate else AppUpdateState.Idle
                    }
                    !manual && update.versionCode > 0 &&
                        update.versionCode == prefs.lastDismissedUpdateVersionCode.first() -> {
                        _appUpdateState.value = AppUpdateState.Idle
                    }
                    else -> _appUpdateState.value = AppUpdateState.Available(update)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed", e)
                _appUpdateState.value =
                    if (manual) {
                        AppUpdateState.Error(
                            "Couldn't check for updates. Check your connection and try again."
                        )
                    } else {
                        AppUpdateState.Idle
                    }
            }
        }
    }

    /** "Later": remember this version so silent startup checks stop nagging about it. */
    fun dismissAppUpdate() {
        val update = ( _appUpdateState.value as? AppUpdateState.Available)?.update
            ?: (_appUpdateState.value as? AppUpdateState.ReadyToInstall)?.update
        _appUpdateState.value = AppUpdateState.Idle
        if (update != null && update.versionCode > 0) {
            viewModelScope.launch {
                repository.setDismissedUpdateVersionCode(update.versionCode)
            }
        }
    }

    fun clearAppUpdateStatus() {
        if (_appUpdateState.value is AppUpdateState.UpToDate ||
            _appUpdateState.value is AppUpdateState.Error
        ) {
            _appUpdateState.value = AppUpdateState.Idle
        }
    }

    fun downloadAppUpdate() {
        val update = (_appUpdateState.value as? AppUpdateState.Available)?.update ?: return
        viewModelScope.launch {
            _appUpdateState.value = AppUpdateState.Downloading(update, progress = null)
            try {
                downloadedUpdateFile = AppUpdateRepository.downloadUpdate(
                    context = getApplication(),
                    update = update,
                    onProgress = { progress ->
                        _appUpdateState.value = AppUpdateState.Downloading(update, progress)
                    }
                )
                _appUpdateState.value = AppUpdateState.ReadyToInstall(update)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update download failed", e)
                _appUpdateState.value = AppUpdateState.Error(
                    e.message ?: "Update download failed. Please try again."
                )
            }
        }
    }

    /**
     * Hands the downloaded APK to the system installer. If Android sends the
     * user to the "install unknown apps" setting instead, the state stays
     * ReadyToInstall so they can tap Install again on return.
     *
     * A full internal backup is written first, so the pre-update state can
     * be restored even if the new build's database migration were to fail.
     * A backup failure never blocks the update: migrations are the primary
     * protection, the backup is the safety net.
     */
    fun installDownloadedAppUpdate() {
        val file = downloadedUpdateFile ?: return
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            try {
                runCatching { repository.createInternalBackup("pre-update") }
                    .onFailure { Log.w(TAG, "Pre-update backup failed; installing anyway", it) }
                refreshInternalBackupInfo()
                val launched = AppUpdateRepository.openInstaller(getApplication(), file)
                if (launched) {
                    _appUpdateState.value = AppUpdateState.Idle
                }
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    // --- Backup & restore -----------------------------------------------------
    // (State flows are declared above init; see the note there.)

    private fun refreshInternalBackupInfo() {
        val backups = repository.listInternalBackups()
        _internalBackups.value = backups
        _internalBackupInfo.value = backups.firstOrNull()
    }

    fun clearBackupStatus() {
        _backupStatusMessage.value = null
    }

    /** Writes a full backup zip to the user-chosen [uri] (Settings → Export). */
    fun exportBackupToUri(uri: Uri) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _backupStatusMessage.value = null
            try {
                val app: Application = getApplication()
                val bytes = withContext(Dispatchers.IO) {
                    val stream = app.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Couldn't open the chosen file for writing.")
                    stream.use { repository.exportBackupTo(it) }
                }
                _backupStatusMessage.value =
                    "Backup saved (${formatBackupSize(bytes)}). It includes your saves, " +
                        "settings, API keys and photos — keep the file somewhere private."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Backup export failed", e)
                _backupStatusMessage.value =
                    e.localizedMessage ?: "Backup failed. Please try again."
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    /**
     * Copies a user-picked backup file into cache and inspects it; the
     * restore itself only happens after explicit confirmation
     * ([confirmPendingBackupRestore]).
     */
    fun importBackupFromUri(uri: Uri) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _backupStatusMessage.value = null
            try {
                val app: Application = getApplication()
                val staged = withContext(Dispatchers.IO) {
                    val file = File(app.cacheDir, "pending-restore-import.zip")
                    if (file.exists()) file.delete()
                    val input = app.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Couldn't open the chosen file.")
                    input.use { stream -> file.outputStream().use { stream.copyTo(it) } }
                    file
                }
                val manifest = withContext(Dispatchers.IO) { repository.inspectBackup(staged) }
                _pendingBackupRestore.value = PendingBackupRestore(
                    manifest = manifest,
                    sourceFile = staged,
                    fromInternalBackup = false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupException) {
                _backupStatusMessage.value = e.message
            } catch (e: Exception) {
                Log.e(TAG, "Backup import failed", e)
                _backupStatusMessage.value =
                    "That file couldn't be read as a backup. Pick an AI Social Media backup zip."
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    /** Offers the newest automatic on-device backup for restoration. */
    fun offerLatestInternalBackupForRestore() {
        val info = _internalBackupInfo.value ?: repository.latestInternalBackup() ?: return
        offerInternalBackupForRestore(info)
    }

    /** Offers one specific on-device backup (backup manager list) for restoration. */
    fun offerInternalBackupForRestore(info: InternalBackupInfo) {
        if (_isBackupBusy.value) return
        _backupStatusMessage.value = null
        viewModelScope.launch {
            _isBackupBusy.value = true
            try {
                val manifest = withContext(Dispatchers.IO) { repository.inspectBackup(info.file) }
                _pendingBackupRestore.value = PendingBackupRestore(
                    manifest = manifest,
                    sourceFile = info.file,
                    fromInternalBackup = true
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupException) {
                _backupStatusMessage.value = e.message
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't read automatic backup", e)
                _backupStatusMessage.value = "That backup couldn't be read."
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    /** "Back up now": writes a manual on-device backup immediately. */
    fun createBackupNow() {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _backupStatusMessage.value = null
            try {
                val file = repository.createInternalBackup("manual")
                refreshInternalBackupInfo()
                _backupStatusMessage.value =
                    "Backup created on this device (${formatBackupSize(file.length())})."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Manual backup failed", e)
                _backupStatusMessage.value =
                    e.localizedMessage ?: "Backup failed. Please try again."
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    /** Deletes one on-device backup from the backup manager list. */
    fun deleteInternalBackup(info: InternalBackupInfo) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _backupStatusMessage.value = null
            try {
                val deleted = withContext(Dispatchers.IO) {
                    repository.deleteInternalBackup(info.file)
                }
                if (deleted) {
                    if (_pendingBackupRestore.value?.sourceFile == info.file) {
                        _pendingBackupRestore.value = null
                    }
                    refreshInternalBackupInfo()
                    _backupStatusMessage.value = "Backup deleted."
                } else {
                    _backupStatusMessage.value = "That backup couldn't be deleted."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Backup delete failed", e)
                _backupStatusMessage.value = "That backup couldn't be deleted."
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    fun confirmPendingBackupRestore() {
        val pending = _pendingBackupRestore.value ?: return
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _backupStatusMessage.value = null
            try {
                // In-flight generations belong to the pre-restore workspace.
                cancelAllGenerations()
                repository.restoreBackupFrom(pending.sourceFile)
                if (!pending.fromInternalBackup) pending.sourceFile.delete()
                _pendingBackupRestore.value = null
                refreshInternalBackupInfo()
                _backupStatusMessage.value =
                    "Restored. A safety backup of your previous data is kept on this device."
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupException) {
                _backupStatusMessage.value = e.message
            } catch (e: Exception) {
                Log.e(TAG, "Backup restore failed", e)
                _backupStatusMessage.value =
                    e.localizedMessage ?: "Restore failed. Your current data was left untouched."
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    fun cancelPendingBackupRestore() {
        // While a restore runs, this zip is being read: deleting it would fail
        // (or half-apply) the restore, so cancelling is ignored until it ends.
        if (_isBackupBusy.value) return
        val pending = _pendingBackupRestore.value ?: return
        if (!pending.fromInternalBackup) pending.sourceFile.delete()
        _pendingBackupRestore.value = null
    }

    private fun formatBackupSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> formatOneDecimal(bytes / 1024.0) + " KB"
        else -> formatOneDecimal(bytes / (1024.0 * 1024.0)) + " MB"
    }

    private fun formatOneDecimal(value: Double): String =
        String.format(java.util.Locale.US, "%.1f", value)

    fun dismissOnboarding() {
        viewModelScope.launch {
            repository.setOnboardingCompleted(true)
        }
    }

    fun selectTagFilter(tag: String?) {
        _selectedTag.value = if (_selectedTag.value == tag) null else tag
    }

    fun clearFeedError() {
        if (_feedTaskState.value is AiTaskState.Error) {
            _feedTaskState.value = AiTaskState.Idle
        }
    }

    fun clearThreadError() {
        if (_threadTaskState.value is AiTaskState.Error) {
            _threadTaskState.value = AiTaskState.Idle
        }
    }

    fun clearChatError() {
        if (_chatTaskState.value is AiTaskState.Error) {
            _chatTaskState.value = AiTaskState.Idle
        }
    }

    fun clearPortraitGenState() {
        _portraitGenState.value = AiTaskState.Idle
        _generatedPortraitPath.value = null
    }

    /**
     * Called when the composer opens: shows today's cached suggestions when
     * present, otherwise generates the daily set of three automatically.
     */
    fun ensurePostSuggestions() {
        if (_postSuggestionsState.value.isLoading) return
        postSuggestionsJob?.cancel()
        postSuggestionsJob = viewModelScope.launch {
            try {
                val cached = repository.cachedPostSuggestions()
                if (cached != null) {
                    _postSuggestionsState.value = PostSuggestionsUiState(suggestions = cached)
                    return@launch
                }
                _postSuggestionsState.value = PostSuggestionsUiState(isLoading = true)
                val suggestions = repository.getOrGeneratePostSuggestions(forceRegenerate = false)
                _postSuggestionsState.value = PostSuggestionsUiState(suggestions = suggestions)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Post suggestions generation failed", e)
                _postSuggestionsState.value = PostSuggestionsUiState(
                    errorMessage = e.localizedMessage ?: "Couldn't generate post suggestions."
                )
            }
        }
    }

    /** Regenerate button: replaces all three options with a fresh set. */
    fun regeneratePostSuggestions() {
        if (_postSuggestionsState.value.isLoading) return
        postSuggestionsJob?.cancel()
        postSuggestionsJob = viewModelScope.launch {
            _postSuggestionsState.value = _postSuggestionsState.value.copy(
                isLoading = true,
                errorMessage = null
            )
            try {
                val suggestions = repository.getOrGeneratePostSuggestions(forceRegenerate = true)
                _postSuggestionsState.value = PostSuggestionsUiState(suggestions = suggestions)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Post suggestions regeneration failed", e)
                _postSuggestionsState.value = _postSuggestionsState.value.copy(
                    isLoading = false,
                    errorMessage = e.localizedMessage ?: "Couldn't regenerate post suggestions."
                )
            }
        }
    }

    fun simulateFeedPulse() {
        if (_feedTaskState.value is AiTaskState.Loading) return
        val startedEpoch = repository.currentWorkspaceEpoch()
        launchGeneration {
            _feedTaskState.value = AiTaskState.Loading("Simulating universe activity...")
            try {
                repository.simulateFeedPulse()
                if (repository.currentWorkspaceEpoch() != startedEpoch) return@launchGeneration
                _feedTaskState.value = AiTaskState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Feed pulse simulation failed", e)
                _feedTaskState.value = AiTaskState.Error(
                    e.localizedMessage ?: "Couldn't generate AI feed posts."
                )
            }
        }
    }

    fun regeneratePost(postId: String, confirmedReplies: Boolean) {
        if (postId in regeneratingPosts.value || _rewinding.value) return
        if (_threadTaskState.value is AiTaskState.Loading || generationProgress.value?.isTextPhase == true) {
            android.widget.Toast.makeText(getApplication<Application>(),
                "Wait for the current replies to finish.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        _regeneratingPosts.value += postId
        val epoch = repository.currentWorkspaceEpoch()
        launchGeneration {
            try {
                repository.regeneratePost(postId, confirmedReplies, selectedTag.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Regeneration failed for $postId", e)
                if (repository.currentWorkspaceEpoch() == epoch) {
                    android.widget.Toast.makeText(getApplication<Application>(),
                        "Couldn’t regenerate post. Try again.", android.widget.Toast.LENGTH_LONG).show()
                }
            } finally {
                _regeneratingPosts.value -= postId
            }
        }
    }

    fun retryPostImage(postId: String) {
        if (postId in regeneratingPosts.value) return
        launchGeneration {
            try {
                repository.retryPostImageGeneration(postId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Retry post image failed", e)
            }
        }
    }

    fun toggleLike(postId: String) {
        viewModelScope.launch {
            repository.toggleLikePost(postId)
        }
    }

    fun toggleRepost(postId: String) {
        viewModelScope.launch {
            repository.toggleRepost(postId)
        }
    }

    fun deletePost(postId: String) {
        viewModelScope.launch {
            repository.deletePost(postId)
        }
    }

    fun publishUserPost(
        text: String,
        attachedImageUri: Uri?,
        trendingTag: String?,
        onPublished: () -> Unit
    ) {
        if (text.isBlank()) return
        // If a Pulse already owns the feed progress card, publishing must not
        // clobber it (that made the pulse look finished and re-enabled its
        // button mid-run).
        val feedOwnedElsewhere = _feedTaskState.value is AiTaskState.Loading
        val startedEpoch = repository.currentWorkspaceEpoch()
        launchGeneration {
            _composeTaskState.value = AiTaskState.Loading("Publishing your post...")
            var postSaved = false
            try {
                val outcome = repository.publishUserPost(text, attachedImageUri, trendingTag) { generating ->
                    // The post is already saved: close the composer and show
                    // the same feed progress card a Pulse uses while the
                    // rest of the day is generated.
                    postSaved = true
                    _composeTaskState.value = AiTaskState.Idle
                    onPublished()
                    if (!feedOwnedElsewhere) {
                        _feedTaskState.value = if (generating) {
                            AiTaskState.Loading("Generating the rest of the day...")
                        } else {
                            AiTaskState.Idle
                        }
                    }
                }
                if (repository.currentWorkspaceEpoch() != startedEpoch) return@launchGeneration
                if (postSaved) {
                    if (!feedOwnedElsewhere) {
                        _feedTaskState.value = outcome.generationError
                            ?.let { AiTaskState.Error(it) }
                            ?: AiTaskState.Idle
                    }
                } else {
                    _composeTaskState.value = AiTaskState.Idle
                    onPublished()
                }
                showImpactBanner(
                    entryId = outcome.historyEntry.id,
                    badgeLabel = "Post Impact",
                    previewText = outcome.bannerPreview,
                    isEvent = false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Publishing post or AI reaction failed", e)
                if (postSaved) {
                    if (!feedOwnedElsewhere) {
                        _feedTaskState.value = AiTaskState.Error(
                            e.localizedMessage
                                ?: "Posted locally, but the rest of the day failed to generate."
                        )
                    }
                } else {
                    // Keep the composer open with the draft and show the
                    // error inside it; closing it silently lost both.
                    _composeTaskState.value = AiTaskState.Error(
                        e.localizedMessage ?: "Couldn't publish your post."
                    )
                }
            }
        }
    }

    /** Opens the sheet on the type picker instead of generating immediately. */
    fun openEventTypeChooser() {
        // Never clobber an in-progress generate/resolve/regenerate: its
        // completion would then overwrite the picker.
        if (_eventModalState.value.isActivelyGenerating()) return
        _eventModalState.value = EventModalState.ChoosingType(selected = lastEventCategory)
    }

    fun selectEventType(category: EventCategory) {
        val current = _eventModalState.value as? EventModalState.ChoosingType ?: return
        _eventModalState.value = current.copy(selected = category)
    }

    /** Generates an event using the genre picked in the [EventModalState.ChoosingType] step. */
    fun generateEvent() {
        val current = _eventModalState.value as? EventModalState.ChoosingType ?: return
        lastEventCategory = current.selected
        openAndGenerateEvent()
    }

    fun openAndGenerateEvent() {
        if (_eventModalState.value is EventModalState.GeneratingEvent ||
            _eventModalState.value is EventModalState.Resolving
        ) return
        if (_eventModalState.value is EventModalState.Resolved &&
            (_eventModalState.value as EventModalState.Resolved).isRegeneratingResponses
        ) return
        val preserveDice = when (val cur = _eventModalState.value) {
            is EventModalState.Ready -> cur.diceRollEnabled
            is EventModalState.Resolved -> !cur.wasRolled
            else -> true
        }
        val preserveManualD20 = when (val cur = _eventModalState.value) {
            is EventModalState.Ready -> cur.manualD20
            is EventModalState.Resolved -> cur.chosenD20.coerceIn(1, 20)
            else -> 12
        }
        _eventModalState.value = EventModalState.GeneratingEvent
        val startedEpoch = repository.currentWorkspaceEpoch()
        eventJob = launchGeneration {
            try {
                val draft = repository.generateRandomEvent(lastEventCategory)
                // The sheet was dismissed (or the timeline switched) while
                // the model ran: don't resurrect it.
                if (repository.currentWorkspaceEpoch() != startedEpoch) return@launchGeneration
                if (_eventModalState.value !is EventModalState.GeneratingEvent) return@launchGeneration
                _eventModalState.value = EventModalState.Ready(
                    draft = draft,
                    selectedOptionIndex = 0,
                    diceRollEnabled = preserveDice,
                    manualD20 = preserveManualD20
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Event generation failed", e)
                if (_eventModalState.value is EventModalState.GeneratingEvent) {
                    _eventModalState.value = EventModalState.GenerationFailed(
                        e.localizedMessage ?: "Couldn't generate a random event right now."
                    )
                }
            } finally {
                eventJob = null
            }
        }
    }

    fun selectEventOption(index: Int) {
        val current = _eventModalState.value as? EventModalState.Ready ?: return
        _eventModalState.value = current.copy(
            selectedOptionIndex = index.coerceIn(0, (current.draft.options.size - 1).coerceAtLeast(0)),
            errorMessage = null
        )
    }

    fun setEventDiceRollEnabled(enabled: Boolean) {
        val current = _eventModalState.value as? EventModalState.Ready ?: return
        _eventModalState.value = current.copy(diceRollEnabled = enabled, errorMessage = null)
    }

    fun setManualEventD20(value: Int) {
        val current = _eventModalState.value as? EventModalState.Ready ?: return
        _eventModalState.value = current.copy(manualD20 = value.coerceIn(1, 20), errorMessage = null)
    }

    fun resolveCurrentEvent() {
        val current = _eventModalState.value as? EventModalState.Ready ?: return
        val d20 = if (current.diceRollEnabled) (1..20).random() else current.manualD20.coerceIn(1, 20)
        _eventModalState.value = EventModalState.Resolving(
            draft = current.draft,
            selectedOptionIndex = current.selectedOptionIndex,
            diceRollEnabled = current.diceRollEnabled,
            chosenD20 = d20
        )
        val startedEpoch = repository.currentWorkspaceEpoch()
        eventJob = launchGeneration {
            try {
                val resolved = repository.resolveEventAndSave(
                    eventDraft = current.draft,
                    selectedOptionIndex = current.selectedOptionIndex,
                    d20Value = d20
                )
                if (repository.currentWorkspaceEpoch() != startedEpoch) return@launchGeneration
                if (_eventModalState.value !is EventModalState.Resolving) return@launchGeneration
                val display = resolved.entry.toDisplay()
                _eventModalState.value = EventModalState.Resolved(
                    draft = current.draft,
                    entry = display,
                    chosenD20 = d20,
                    wasRolled = current.diceRollEnabled
                )
                _d20Reveal.value = D20RevealData(
                    roll = d20,
                    tierLabel = d20TierLabel(d20),
                    wasRolled = current.diceRollEnabled
                )
                showImpactBanner(
                    entryId = resolved.entry.id,
                    badgeLabel = "Event Resolved",
                    previewText = resolved.shortPopupSummary,
                    isEvent = true
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Event resolution failed", e)
                if (_eventModalState.value is EventModalState.Resolving) {
                    _eventModalState.value = current.copy(
                        errorMessage = e.localizedMessage
                            ?: "Couldn't resolve event outcome. Try again."
                    )
                }
            } finally {
                eventJob = null
            }
        }
    }

    fun regenerateCurrentEventResponses() {
        val current = _eventModalState.value as? EventModalState.Resolved ?: return
        if (current.isRegeneratingResponses) return
        _eventModalState.value = current.copy(isRegeneratingResponses = true, errorMessage = null)
        val startedEpoch = repository.currentWorkspaceEpoch()
        eventJob = launchGeneration {
            try {
                val entity = current.entry.entity
                val resolved = repository.resolveEventAndSave(
                    eventDraft = current.draft,
                    selectedOptionIndex = entity.selectedOptionIndex,
                    d20Value = current.chosenD20,
                    existingHistoryId = entity.id,
                    previousResultDescription = entity.resultDescription
                )
                if (repository.currentWorkspaceEpoch() != startedEpoch) return@launchGeneration
                val modal = _eventModalState.value
                if (modal !is EventModalState.Resolved || !modal.isRegeneratingResponses) {
                    return@launchGeneration
                }
                _eventModalState.value = EventModalState.Resolved(
                    draft = current.draft,
                    entry = resolved.entry.toDisplay(),
                    chosenD20 = current.chosenD20,
                    wasRolled = current.wasRolled,
                    isRegeneratingResponses = false
                )
                showImpactBanner(
                    entryId = resolved.entry.id,
                    badgeLabel = "Event Updated",
                    previewText = resolved.shortPopupSummary,
                    isEvent = true
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Regenerating event responses failed", e)
                val modal = _eventModalState.value
                if (modal is EventModalState.Resolved && modal.isRegeneratingResponses) {
                    _eventModalState.value = modal.copy(
                        isRegeneratingResponses = false,
                        errorMessage = e.localizedMessage ?: "Couldn't regenerate event responses."
                    )
                }
            } finally {
                eventJob = null
            }
        }
    }

    private val _rewinding = MutableStateFlow(false)
    val rewinding = _rewinding.asStateFlow()

    fun rewindToHistoryEntry(entryId: String) {
        if (_rewinding.value || _regeneratingHistoryId.value != null) return
        val epoch = repository.currentWorkspaceEpoch()
        _rewinding.value = true
        _historyError.value = null
        viewModelScope.launch {
            try {
                val pending = synchronized(generationJobs) { generationJobs.toList() }
                cancelAllGenerations()
                postSuggestionsJob?.cancel()
                pending.forEach { it.join() }
                postSuggestionsJob?.join()
                _postSuggestionsState.value = PostSuggestionsUiState()
                repository.rewindToHistoryEntry(entryId, epoch)
                resetFeedWindow()
                _unreadDmCharacterIds.value = emptySet()
                _proactiveDmError.value = null
                clearPortraitGenState()
                dismissTopImpactBanner()
                showImpactBanner(
                    entryId = entryId, badgeLabel = "Timeline rewound",
                    previewText = "Restored the selected event. A backup is available in Settings.",
                    isEvent = true
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Rewind failed", e)
                _historyError.value = "Couldn't rewind. " + (e.localizedMessage ?: "Please try again.")
            } finally {
                _rewinding.value = false
            }
        }
    }

    fun regenerateHistoryEventResponses(entryId: String) {
        if (_rewinding.value || _regeneratingHistoryId.value != null) return
        _regeneratingHistoryId.value = entryId
        launchGeneration {
            try {
                val resolved = repository.regenerateEventResponsesForHistoryEntry(entryId)
                if (resolved != null) {
                    val modal = _eventModalState.value
                    if (modal is EventModalState.Resolved && modal.entry.entity.id == entryId) {
                        _eventModalState.value = modal.copy(entry = resolved.entry.toDisplay())
                    }
                    showImpactBanner(
                        entryId = resolved.entry.id,
                        badgeLabel = "Event Updated",
                        previewText = resolved.shortPopupSummary,
                        isEvent = true
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "History event regeneration failed", e)
                _historyError.value = e.localizedMessage ?: "Couldn't regenerate responses."
            } finally {
                _regeneratingHistoryId.value = null
            }
        }
    }

    fun dismissEventModal() {
        val closing = _eventModalState.value
        // Swiping the sheet away mid-generation must stop that generation;
        // otherwise it completes later and re-opens the sheet unprompted.
        if (closing.isActivelyGenerating()) {
            eventJob?.cancel()
            eventJob = null
        }
        _eventModalState.value = EventModalState.Closed
        closing.pendingEventPulseDay()?.let { dayIndex -> launchEventOutcomePulse(dayIndex) }
    }

    /**
     * Runs the day's Pulse after a resolved event's outcome menu closes. The
     * event already opened its day in the repository, so this fills that same
     * day with feed posts instead of opening another one. Retries inside the
     * menu never reach here, so a day is pulsed at most once.
     */
    private fun launchEventOutcomePulse(dayIndex: Int) {
        if (_feedTaskState.value is AiTaskState.Loading) return
        val startedEpoch = repository.currentWorkspaceEpoch()
        launchGeneration {
            _feedTaskState.value = AiTaskState.Loading("Simulating universe activity...")
            try {
                repository.simulateFeedPulseForDay(dayIndex)
                if (repository.currentWorkspaceEpoch() != startedEpoch) return@launchGeneration
                _feedTaskState.value = AiTaskState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Feed pulse after event failed", e)
                _feedTaskState.value = AiTaskState.Error(
                    e.localizedMessage ?: "Couldn't generate AI feed posts."
                )
            }
        }
    }

    fun generateRelationshipTitleForType(characterId: String, titleType: RelationshipTitleType) {
        if (_generatingTitleFor.value != null) return
        _generatingTitleFor.value = characterId to titleType
        launchGeneration {
            try {
                repository.generateRelationshipTitleForType(characterId, titleType)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Generating relationship title failed", e)
                // Shown on the character screen that started it: the Menu
                // banner is not composed there.
                _characterDetailError.value = e.localizedMessage ?: "Couldn't generate title."
            } finally {
                _generatingTitleFor.value = null
            }
        }
    }

    fun setActiveChatCharacter(characterId: String?) {
        _activeChatCharacterId.value = characterId
        if (characterId != null) {
            _unreadDmCharacterIds.value = _unreadDmCharacterIds.value - characterId
        }
    }

    fun markChatRead(characterId: String) {
        _unreadDmCharacterIds.value = _unreadDmCharacterIds.value - characterId
    }

    fun clearProactiveDmError() {
        _proactiveDmError.value = null
    }

    // Proactive DMs no longer fire mid-day: the repository rolls for one
    // only when a day ends (a Pulse, post, or event opens the next day),
    // and delivers it via proactiveDmEvents (handled in init).

    fun regenerateComment(postId: String, commentId: String) {
        if (postId in regeneratingPosts.value || _rewinding.value ||
            _threadTaskState.value is AiTaskState.Loading) return
        if (generationProgress.value?.isTextPhase == true) {
            android.widget.Toast.makeText(getApplication<Application>(),
                "Wait for the current replies to finish.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val epoch = repository.currentWorkspaceEpoch()
        val loading = AiTaskState.Loading("Regenerating comment", commentId)
        _threadTaskState.value = loading
        launchGeneration {
            try {
                repository.regenerateComment(postId, commentId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Comment regeneration failed for $commentId", e)
                if (repository.currentWorkspaceEpoch() == epoch) {
                    android.widget.Toast.makeText(getApplication<Application>(),
                        "Couldn’t regenerate comment. Try again.", android.widget.Toast.LENGTH_LONG).show()
                }
            } finally {
                if (_threadTaskState.value === loading) _threadTaskState.value = AiTaskState.Idle
            }
        }
    }

    fun sendCommentReply(postId: String, replyText: String) {
        if (postId in regeneratingPosts.value || replyText.isBlank() || _threadTaskState.value is AiTaskState.Loading) return
        launchGeneration {
            _threadTaskState.value = AiTaskState.Loading("Waiting for AI reply...")
            try {
                repository.sendCommentAndGenerateReply(postId, replyText)
                _threadTaskState.value = AiTaskState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Thread reply failed", e)
                _threadTaskState.value = AiTaskState.Error(
                    e.localizedMessage ?: "Couldn't generate AI reply."
                )
            }
        }
    }

    fun sendDirectMessage(characterId: String, messageText: String) {
        if (messageText.isBlank() || _chatTaskState.value is AiTaskState.Loading) return
        launchGeneration {
            _chatTaskState.value = AiTaskState.Loading("Typing...")
            _streamingDmText.value = ""
            try {
                repository.sendDirectMessage(characterId, messageText) { partial ->
                    _streamingDmText.value = partial
                }
                _streamingDmText.value = null
                _chatTaskState.value = AiTaskState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "DM generation failed", e)
                _streamingDmText.value = null
                _chatTaskState.value = AiTaskState.Error(
                    e.localizedMessage ?: "Failed to receive DM reply."
                )
            }
        }
    }

    fun saveUserProfile(
        name: String,
        username: String,
        bio: String,
        loreDescription: String,
        pickedImageUri: Uri?,
        existingAvatarPath: String?,
        onSaved: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val resolvedPath = if (pickedImageUri != null) {
                repository.savePickedImage(pickedImageUri, "user_avatar") ?: existingAvatarPath
            } else {
                existingAvatarPath
            }
            repository.updateUserProfile(name, username, bio, loreDescription, resolvedPath)
            repository.setOnboardingCompleted(true)
            onSaved()
        }
    }

    fun saveCharacter(
        existingId: String?,
        name: String,
        username: String,
        bio: String,
        loreDescription: String,
        pickedImageUri: Uri?,
        currentAvatarPath: String?,
        accentIndex: Int,
        onSaved: (AiCharacterEntity) -> Unit
    ) {
        // A double tap would otherwise mint two characters (each call gets a
        // fresh random id for a new character).
        if (!_savingCharacter.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                val resolvedPath = if (pickedImageUri != null) {
                    repository.savePickedImage(pickedImageUri, "char_avatar") ?: currentAvatarPath
                } else {
                    currentAvatarPath
                }
                val saved = repository.upsertCharacter(
                    existingId = existingId,
                    name = name,
                    username = username,
                    bio = bio,
                    loreDescription = loreDescription,
                    avatarPath = resolvedPath,
                    accentIndex = accentIndex
                )
                onSaved(saved)
            } finally {
                _savingCharacter.value = false
            }
        }
    }

    fun deleteCharacter(characterId: String, onDeleted: () -> Unit) {
        viewModelScope.launch {
            repository.deleteCharacter(characterId)
            onDeleted()
        }
    }

    fun generateAiPortraitForCharacter(
        name: String,
        bio: String,
        loreDescription: String,
        visualHint: String
    ) {
        if (_portraitGenState.value is AiTaskState.Loading) return
        launchGeneration {
            _portraitGenState.value = AiTaskState.Loading("Creating portrait (30-60s)...")
            try {
                val path = repository.generateCharacterPortrait(
                    name = name.ifBlank { "New Creator" },
                    bio = bio,
                    loreDescription = loreDescription,
                    visualHint = visualHint
                )
                _generatedPortraitPath.value = path
                _portraitGenState.value = AiTaskState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Portrait generation failed", e)
                _portraitGenState.value = AiTaskState.Error(
                    e.localizedMessage ?: "Portrait generation failed."
                )
            }
        }
    }
}
