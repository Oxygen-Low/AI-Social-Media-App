package com.example

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.local.AiCharacterEntity
import com.example.ui.AiSocialMediaViewModel
import com.example.ui.AppUpdateState
import com.example.ui.components.AppUpdateDialog
import com.example.ui.components.BeaverKeyIssueDialog
import com.example.ui.components.D20RevealDialog
import com.example.ui.components.EventGeneratorSheet
import com.example.ui.components.TopImpactBanner
import com.example.ui.screens.CastDirectoryScreen
import com.example.ui.screens.CharacterDetailScreen
import com.example.ui.screens.CharacterEditorSheet
import com.example.ui.screens.ChatDetailScreen
import com.example.ui.screens.FeedScreen
import com.example.ui.screens.GlobalSettingsScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.InboxScreen
import com.example.ui.screens.MenuScreen
import com.example.ui.screens.OnboardingProfileDialog
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.ThreadScreen
import com.example.ui.theme.AiSocialMediaTheme
import com.example.ui.theme.paletteFor

private const val ROUTE_FEED = "feed"
private const val ROUTE_CAST = "cast"
private const val ROUTE_INBOX = "inbox"
private const val ROUTE_PROFILE = "profile"
private const val ROUTE_MENU = "menu"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_HISTORY = "history?entryId={entryId}"
private const val ROUTE_THREAD = "thread/{postId}"
private const val ROUTE_CHAT = "chat/{characterId}"
private const val ROUTE_CHARACTER = "character/{characterId}"

private fun historyRoute(entryId: String? = null): String =
    if (entryId.isNullOrBlank()) "history" else "history?entryId=$entryId"

private data class TopTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val TOP_TABS = listOf(
    TopTab(ROUTE_FEED, "Feed", Icons.Rounded.DynamicFeed, Icons.Outlined.DynamicFeed, "nav_feed"),
    TopTab(ROUTE_CAST, "Cast", Icons.Rounded.Groups, Icons.Outlined.Groups, "nav_cast"),
    TopTab(ROUTE_INBOX, "DMs", Icons.Rounded.ChatBubble, Icons.Outlined.ChatBubbleOutline, "nav_dms"),
    TopTab(ROUTE_PROFILE, "Profile", Icons.Rounded.Person, Icons.Outlined.PersonOutline, "nav_profile")
)

class MainActivity : ComponentActivity() {
    private var oxygenReturn by mutableStateOf<android.net.Uri?>(null)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.data?.scheme == "aisocialmedia") oxygenReturn = intent.data
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.data?.scheme == "aisocialmedia") {
            oxygenReturn = intent.data
            intent.data = null
        }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        setContent {
            val viewModel: AiSocialMediaViewModel = viewModel()
            val activeTheme by viewModel.activeTheme.collectAsStateWithLifecycle()
            val isGenerating by viewModel.isGenerating.collectAsStateWithLifecycle()

            // Generation (feed pulses, image queues, portraits, ...) can run
            // for minutes; keep the screen from timing out and locking while
            // it runs. The ViewModel's partial wake lock covers the CPU side
            // if the screen is turned off or the app is backgrounded anyway.
            DisposableEffect(isGenerating) {
                if (isGenerating) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            LaunchedEffect(activeTheme) {
                val palette = paletteFor(activeTheme)
                window.decorView.setBackgroundColor(palette.colorScheme.background.toArgb())
                val barStyle = if (activeTheme.isDark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
            }

            AiSocialMediaTheme(themeOption = activeTheme) {
                AiSocialMediaApp(viewModel, oxygenReturn) { oxygenReturn = null }
            }
        }
    }
}

@Composable
private fun AiSocialMediaApp(viewModel: AiSocialMediaViewModel, callback: android.net.Uri?, consumed: () -> Unit) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val globalSettings by viewModel.globalSettings.collectAsStateWithLifecycle()
    val saveSlots by viewModel.saveSlots.collectAsStateWithLifecycle()
    val activeSlotId by viewModel.activeSlotId.collectAsStateWithLifecycle()
    val totalMessageCount by viewModel.totalMessageCount.collectAsStateWithLifecycle()
    val menuStatusMessage by viewModel.menuStatusMessage.collectAsStateWithLifecycle()
    val hasCompletedOnboarding by viewModel.hasCompletedOnboarding.collectAsStateWithLifecycle()
    val userProfile by viewModel.userProfile.collectAsStateWithLifecycle()
    val characters by viewModel.characters.collectAsStateWithLifecycle()
    val postsWithDetails by viewModel.postsWithDetails.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val selectedTag by viewModel.selectedTag.collectAsStateWithLifecycle()
    val feedTaskState by viewModel.feedTaskState.collectAsStateWithLifecycle()
    val composeTaskState by viewModel.composeTaskState.collectAsStateWithLifecycle()
    val postSuggestionsState by viewModel.postSuggestionsState.collectAsStateWithLifecycle()
    val regeneratingPosts by viewModel.regeneratingPosts.collectAsStateWithLifecycle()
    val threadTaskState by viewModel.threadTaskState.collectAsStateWithLifecycle()
    val chatTaskState by viewModel.chatTaskState.collectAsStateWithLifecycle()
    val streamingDmText by viewModel.streamingDmText.collectAsStateWithLifecycle()
    val portraitGenState by viewModel.portraitGenState.collectAsStateWithLifecycle()
    val generatedPortraitPath by viewModel.generatedPortraitPath.collectAsStateWithLifecycle()
    val historyEntries by viewModel.historyEntries.collectAsStateWithLifecycle()
    val eventModalState by viewModel.eventModalState.collectAsStateWithLifecycle()
    val d20Reveal by viewModel.d20Reveal.collectAsStateWithLifecycle()
    val topImpactBanner by viewModel.topImpactBanner.collectAsStateWithLifecycle()
    val regeneratingHistoryId by viewModel.regeneratingHistoryId.collectAsStateWithLifecycle()
    val generatingTitleFor by viewModel.generatingTitleFor.collectAsStateWithLifecycle()
    val unreadDmCharacterIds by viewModel.unreadDmCharacterIds.collectAsStateWithLifecycle()
    val proactiveDmLoading by viewModel.proactiveDmLoading.collectAsStateWithLifecycle()
    val proactiveDmError by viewModel.proactiveDmError.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val backupStatusMessage by viewModel.backupStatusMessage.collectAsStateWithLifecycle()
    val isBackupBusy by viewModel.isBackupBusy.collectAsStateWithLifecycle()
    val pendingBackupRestore by viewModel.pendingBackupRestore.collectAsStateWithLifecycle()
    val internalBackups by viewModel.internalBackups.collectAsStateWithLifecycle()
    val isResettingTimeline by viewModel.isResettingTimeline.collectAsStateWithLifecycle()
    val rewinding by viewModel.rewinding.collectAsStateWithLifecycle()
    val historyError by viewModel.historyError.collectAsStateWithLifecycle()
    val characterDetailError by viewModel.characterDetailError.collectAsStateWithLifecycle()
    val savingCharacter by viewModel.savingCharacter.collectAsStateWithLifecycle()
    val generationProgress by viewModel.generationProgress.collectAsStateWithLifecycle()
    val imageQueuePositions by viewModel.imageQueuePositions.collectAsStateWithLifecycle()
    val currentDay by viewModel.currentDay.collectAsStateWithLifecycle()
    val oldestLoadedDay by viewModel.oldestLoadedDay.collectAsStateWithLifecycle()
    val hasOlderDays by viewModel.hasOlderDays.collectAsStateWithLifecycle()
    val allPostIds by viewModel.allPostIds.collectAsStateWithLifecycle()
    val beaverKeyIssueMessage by viewModel.beaverKeyIssueMessage.collectAsStateWithLifecycle()

    // Silent startup check (respects the auto-check setting and dismissed versions).
    LaunchedEffect(Unit) {
        viewModel.checkForUpdates(manual = false)
    }

    val updateStatusLabel: String? = when (val updateState = appUpdateState) {
        is AppUpdateState.Checking -> "Checking GitHub Releases…"
        is AppUpdateState.UpToDate -> "You're up to date."
        is AppUpdateState.Available -> "Version ${updateState.update.versionName} is ready to download."
        is AppUpdateState.Downloading -> "Downloading update…"
        is AppUpdateState.ReadyToInstall -> "Update downloaded — use the prompt to install it."
        is AppUpdateState.Error -> updateState.message
        is AppUpdateState.Idle -> null
    }

    LaunchedEffect(currentRoute, backStackEntry) {
        val activeChatId = if (currentRoute == ROUTE_CHAT) {
            backStackEntry?.arguments?.getString("characterId")
        } else {
            null
        }
        viewModel.setActiveChatCharacter(activeChatId)
    }

    val activeSlotTitle = remember(saveSlots, activeSlotId) {
        saveSlots.find { it.id == activeSlotId }?.title
    }

    var editingCharacter by remember { mutableStateOf<AiCharacterEntity?>(null) }
    var showCharacterEditor by rememberSaveable { mutableStateOf(false) }

    val inWorldNavRoutes = remember {
        setOf(ROUTE_FEED, ROUTE_CAST, ROUTE_INBOX, ROUTE_PROFILE)
    }
    val showTopNav = currentRoute in inWorldNavRoutes

    val openSimulatorFeed: () -> Unit = {
        navController.navigate(ROUTE_FEED) {
            popUpTo(ROUTE_MENU) { inclusive = false }
            launchSingleTop = true
        }
    }

    var oxygenKind by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(callback) {
        if (callback != null && oxygenKind == null) oxygenKind = "character"
    }
    oxygenKind?.let { kind ->
        com.example.ui.screens.OxygenImportDialog(
            kind, characters, callback, consumed, viewModel::importOxygen,
            onClose = { oxygenKind = null },
            onNewSave = openSimulatorFeed
        )
    }

    val navigateToTab: (String) -> Unit = { route ->
        if (route == ROUTE_MENU) {
            if (!navController.popBackStack(ROUTE_MENU, inclusive = false)) {
                navController.navigate(ROUTE_MENU) { launchSingleTop = true }
            }
        } else {
            navController.navigate(route) {
                popUpTo(ROUTE_FEED) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val openMentionTarget: (String) -> Unit = { handle ->
        val clean = handle.trim().removePrefix("@")
        if (clean.isNotEmpty()) {
            if (userProfile?.username.equals(clean, ignoreCase = true)) {
                navigateToTab(ROUTE_PROFILE)
            } else {
                val match = characters.find { it.username.equals(clean, ignoreCase = true) }
                if (match != null) {
                    navController.navigate("character/${match.id}")
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (showTopNav && !useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        TOP_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (tab.route == ROUTE_INBOX && unreadDmCharacterIds.isNotEmpty()) {
                                                Badge {
                                                    Text("${unreadDmCharacterIds.size}")
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    }
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { outerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = outerPadding.calculateBottomPadding())
            ) {
                if (showTopNav && useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        TOP_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (tab.route == ROUTE_INBOX && unreadDmCharacterIds.isNotEmpty()) {
                                                Badge {
                                                    Text("${unreadDmCharacterIds.size}")
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    }
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("${tab.testTag}_rail")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_MENU,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_FEED) {
                        FeedScreen(
                            userProfile = userProfile,
                            characters = characters,
                            posts = postsWithDetails,
                            selectedTag = selectedTag,
                            showTrendingTags = globalSettings.showTrendingTags,
                            activeSlotTitle = activeSlotTitle,
                            feedTaskState = feedTaskState,
                            composeTaskState = composeTaskState,
                            postSuggestionsState = postSuggestionsState,
                            generationProgress = generationProgress,
                            imageQueuePositions = imageQueuePositions,
                            onSimulatePulse = { viewModel.simulateFeedPulse() },
                            onOpenEventGenerator = { viewModel.openEventTypeChooser() },
                            onDismissFeedError = { viewModel.clearFeedError() },
                            onSelectTag = { tag -> viewModel.selectTagFilter(tag) },
                            onUpdateUniverseDescription = { viewModel.updateUniverseDescription(it) },
                            onOpenMenu = { navigateToTab(ROUTE_MENU) },
                            onOpenGlobalSettings = { navController.navigate(ROUTE_SETTINGS) },
                            onOpenPost = { postId -> navController.navigate("thread/$postId") },
                            onOpenCharacter = { charId -> navController.navigate("character/$charId") },
                            onMentionClick = openMentionTarget,
                            onOpenNewCharacter = {
                                viewModel.clearPortraitGenState()
                                editingCharacter = null
                                showCharacterEditor = true
                            },
                            onOpenProfile = { navigateToTab(ROUTE_PROFILE) },
                            onLikePost = { postId -> viewModel.toggleLike(postId) },
                            onRepost = { postId -> viewModel.toggleRepost(postId) },
                            regeneratingPosts = regeneratingPosts,
                            onRegeneratePost = viewModel::regeneratePost,
                            onRetryPostImage = { postId -> viewModel.retryPostImage(postId) },
                            onDeletePost = { postId -> viewModel.deletePost(postId) },
                            onPublishPost = { text, uri, tag, onDone ->
                                viewModel.publishUserPost(text, uri, tag, onDone)
                            },
                            onEnsurePostSuggestions = { viewModel.ensurePostSuggestions() },
                            onRegeneratePostSuggestions = { viewModel.regeneratePostSuggestions() },
                            currentDay = currentDay,
                            hasOlderDays = hasOlderDays,
                            oldestLoadedDay = oldestLoadedDay,
                            onLoadOlderDay = { viewModel.loadPreviousDay() }
                        )
                    }

                    composable(ROUTE_CAST) {
                        CastDirectoryScreen(
                            onImport = { oxygenKind = "character" },
                            characters = characters,
                            onOpenCharacter = { charId -> navController.navigate("character/$charId") },
                            onOpenChat = { charId -> navController.navigate("chat/$charId") },
                            onCreateCharacterClick = {
                                viewModel.clearPortraitGenState()
                                editingCharacter = null
                                showCharacterEditor = true
                            }
                        )
                    }

                    composable(ROUTE_INBOX) {
                        InboxScreen(
                            conversations = conversations,
                            unreadCharacterIds = unreadDmCharacterIds,
                            isGeneratingProactiveDm = proactiveDmLoading,
                            proactiveDmError = proactiveDmError,
                            onTriggerProactiveDm = {},
                            onDismissProactiveError = { viewModel.clearProactiveDmError() },
                            onOpenChat = { charId -> navController.navigate("chat/$charId") }
                        )
                    }

                    composable(ROUTE_PROFILE) {
                        // remember() the Flow: these builders return a new
                        // instance per call, and collectAsStateWithLifecycle
                        // uses the Flow as a produceState key - a new one on
                        // every recomposition would cancel the collection and
                        // reset the value to empty.
                        val myPostsFlow = remember { viewModel.observeUserPosts() }
                        val myPosts by myPostsFlow
                            .collectAsStateWithLifecycle(initialValue = emptyList())
                        val latestSummary = remember(historyEntries) {
                            historyEntries.firstOrNull()?.entity?.impactSummary
                        }
                        ProfileScreen(
                            userProfile = userProfile,
                            userPosts = myPosts,
                            historyCount = historyEntries.size,
                            latestHistorySummary = latestSummary,
                            activeTheme = globalSettings.activeTheme,
                            onOpenHistory = { navController.navigate(historyRoute()) },
                            onOpenGlobalSettings = { navController.navigate(ROUTE_SETTINGS) },
                            onSaveProfile = { name, username, bio, loreDescription, pickedUri, existingPath ->
                                viewModel.saveUserProfile(
                                    name = name,
                                    username = username,
                                    bio = bio,
                                    loreDescription = loreDescription,
                                    pickedImageUri = pickedUri,
                                    existingAvatarPath = existingPath
                                )
                            },
                            onOpenPost = { postId -> navController.navigate("thread/$postId") },
                            onLikePost = { viewModel.toggleLike(it) },
                            onRepost = { viewModel.toggleRepost(it) },
                            onDeletePost = { viewModel.deletePost(it) }
                        )
                    }

                    composable(
                        route = ROUTE_HISTORY,
                        arguments = listOf(
                            navArgument("entryId") {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            }
                        )
                    ) { entry ->
                        val highlightId = entry.arguments?.getString("entryId")
                        val existingPostIds = allPostIds
                        HistoryScreen(
                            entries = historyEntries,
                            existingPostIds = existingPostIds,
                            highlightedEntryId = highlightId,
                            regeneratingHistoryId = regeneratingHistoryId,
                            rewinding = rewinding,
                            onRewind = viewModel::rewindToHistoryEntry,
                            currentDay = currentDay,
                            errorMessage = historyError,
                            onDismissError = { viewModel.clearHistoryError() },
                            onBack = { navController.popBackStack() },
                            onOpenPost = { postId -> navController.navigate("thread/$postId") },
                            onRegenerateEventResponses = { entryId ->
                                viewModel.regenerateHistoryEventResponses(entryId)
                            }
                        )
                    }

                    composable(ROUTE_MENU) {
                        MenuScreen(
                            userProfile = userProfile,
                            characterCount = characters.count { !it.isAutoGenerated && !it.isNewsAccount },
                            customCharacterCount = characters.count { it.isUserCreated },
                            postCount = allPostIds.size,
                            messageCount = totalMessageCount,
                            isResettingTimeline = isResettingTimeline,
                            activeTheme = globalSettings.activeTheme,
                            confirmBeforeSwitchingSaves = globalSettings.confirmBeforeSwitchingSaves,
                            saveSlots = saveSlots,
                            activeSlotId = activeSlotId,
                            statusMessage = menuStatusMessage,
                            onClearStatusMessage = { viewModel.clearMenuStatusMessage() },
                            onResumeFeed = openSimulatorFeed,
                            onImport = { oxygenKind = "universe" },
                            onOpenGlobalSettings = { navController.navigate(ROUTE_SETTINGS) },
                            onUpdateUniverseDescription = { viewModel.updateUniverseDescription(it) },
                            onSaveToSlot = { slotId -> viewModel.saveToSlot(slotId) },
                            onLoadSlot = { slotId, saveFirst ->
                                viewModel.loadSlot(slotId, saveFirst) {
                                    openSimulatorFeed()
                                }
                            },
                            onStartFreshInSlot = { slotId, title, notes, universe, mode ->
                                viewModel.startFreshInSlot(slotId, title, notes, universe, mode) {
                                    openSimulatorFeed()
                                }
                            },
                            onCreateNewSlot = { title, notes, universe, mode ->
                                viewModel.createNewSlot(title, notes, universe, mode) {
                                    openSimulatorFeed()
                                }
                            },
                            onRenameSlot = { slotId, title, notes ->
                                viewModel.renameSlot(slotId, title, notes)
                            },
                            onDuplicateSlot = { slotId -> viewModel.duplicateSlot(slotId) },
                            onDeleteOrClearSlot = { slotId -> viewModel.deleteOrClearSlot(slotId) },
                            onResetTimeline = { viewModel.resetCurrentTimeline() }
                        )
                    }

                    composable(ROUTE_SETTINGS) {
                        GlobalSettingsScreen(
                            settings = globalSettings,
                            onBack = { navController.popBackStack() },
                            onSelectTheme = { viewModel.setTheme(it) },
                            onSelectPhotoGenMode = { viewModel.setPhotoGenMode(it) },
                            onToggleAutoReactions = { viewModel.setAutoReactionsEnabled(it) },
                            onToggleProactiveDms = { viewModel.setProactiveDmsEnabled(it) },
                            onToggleConfirmSwitchSaves = { viewModel.setConfirmBeforeSwitchingSaves(it) },
                            onToggleShowTrendingTags = { viewModel.setShowTrendingTags(it) },
                            onBeaverNetApiKeyChange = { viewModel.setBeaverNetApiKey(it) },
                            onHordeApiKeyChange = { viewModel.setHordeApiKey(it) },
                            onToggleAutoCheckForUpdates = { viewModel.setAutoCheckForUpdates(it) },
                            onCheckForUpdates = { viewModel.checkForUpdates(manual = true) },
                            updateStatusLabel = updateStatusLabel,
                            isCheckingForUpdate = appUpdateState is AppUpdateState.Checking,
                            onExportBackupToUri = { viewModel.exportBackupToUri(it) },
                            onImportBackupFileChosen = { viewModel.importBackupFromUri(it) },
                            onCreateBackupNow = { viewModel.createBackupNow() },
                            onRestoreInternalBackup = { viewModel.offerInternalBackupForRestore(it) },
                            onDeleteInternalBackup = { viewModel.deleteInternalBackup(it) },
                            onConfirmRestoreBackup = { viewModel.confirmPendingBackupRestore() },
                            onCancelRestoreBackup = { viewModel.cancelPendingBackupRestore() },
                            pendingBackupRestore = pendingBackupRestore,
                            backupStatusLabel = backupStatusMessage,
                            isBackupBusy = isBackupBusy,
                            internalBackups = internalBackups
                        )
                    }

                    composable(
                        route = ROUTE_THREAD,
                        arguments = listOf(navArgument("postId") { type = NavType.StringType })
                    ) { entry ->
                        val postId = entry.arguments?.getString("postId").orEmpty()
                        val detailsFlow = remember(postId) { viewModel.observePostWithDetails(postId) }
                        val details by detailsFlow
                            .collectAsStateWithLifecycle(initialValue = null)
                        ThreadScreen(
                            postDetails = details,
                            characters = characters,
                            userUsername = userProfile?.username,
                            threadTaskState = threadTaskState,
                            onBack = { navController.popBackStack() },
                            onOpenAuthor = { isUser, authorId ->
                                if (isUser) navigateToTab(ROUTE_PROFILE)
                                else navController.navigate("character/$authorId")
                            },
                            onMentionClick = openMentionTarget,
                            onLikePost = { viewModel.toggleLike(it) },
                            onRepost = { viewModel.toggleRepost(it) },
                            regeneratingPosts = regeneratingPosts,
                            onRegeneratePost = viewModel::regeneratePost,
                            onRegenerateComment = viewModel::regenerateComment,
                            onRetryImage = { viewModel.retryPostImage(it) },
                            onSendReply = { reply -> viewModel.sendCommentReply(postId, reply) },
                            onDismissError = { viewModel.clearThreadError() },
                            imageQueuePositions = imageQueuePositions
                        )
                    }

                    composable(
                        route = ROUTE_CHAT,
                        arguments = listOf(navArgument("characterId") { type = NavType.StringType })
                    ) { entry ->
                        val charId = entry.arguments?.getString("characterId").orEmpty()
                        val characterFlow = remember(charId) { viewModel.observeCharacter(charId) }
                        val character by characterFlow
                            .collectAsStateWithLifecycle(initialValue = null)
                        val messagesFlow = remember(charId) { viewModel.observeMessages(charId) }
                        val messages by messagesFlow
                            .collectAsStateWithLifecycle(initialValue = emptyList())

                        LaunchedEffect(charId, messages.size) {
                            viewModel.markChatRead(charId)
                        }

                        ChatDetailScreen(
                            character = character,
                            characters = characters,
                            userUsername = userProfile?.username,
                            messages = messages,
                            streamingReplyText = streamingDmText,
                            chatTaskState = chatTaskState,
                            onBack = { navController.popBackStack() },
                            onOpenCharacterProfile = { id -> navController.navigate("character/$id") },
                            onMentionClick = openMentionTarget,
                            onSendMessage = { msg -> viewModel.sendDirectMessage(charId, msg) },
                            onDismissError = { viewModel.clearChatError() }
                        )
                    }

                    composable(
                        route = ROUTE_CHARACTER,
                        arguments = listOf(navArgument("characterId") { type = NavType.StringType })
                    ) { entry ->
                        val charId = entry.arguments?.getString("characterId").orEmpty()
                        val characterFlow = remember(charId) { viewModel.observeCharacter(charId) }
                        val character by characterFlow
                            .collectAsStateWithLifecycle(initialValue = null)
                        val charPostsFlow = remember(charId) { viewModel.observePostsByAuthor(charId) }
                        val charPosts by charPostsFlow
                            .collectAsStateWithLifecycle(initialValue = emptyList())

                        CharacterDetailScreen(
                            character = character,
                            posts = charPosts,
                            generatingTitleType = if (generatingTitleFor?.first == charId) generatingTitleFor?.second else null,
                            onBack = { navController.popBackStack() },
                            onOpenChat = { id -> navController.navigate("chat/$id") },
                            onEditCharacter = {
                                character?.let { c ->
                                    viewModel.clearPortraitGenState()
                                    editingCharacter = c
                                    showCharacterEditor = true
                                }
                            },
                            onDeleteCharacter = { id ->
                                viewModel.deleteCharacter(id) {
                                    navController.popBackStack()
                                }
                            },
                            onGenerateTitleType = { type ->
                                viewModel.generateRelationshipTitleForType(charId, type)
                            },
                            onOpenPost = { postId -> navController.navigate("thread/$postId") },
                            onLikePost = { viewModel.toggleLike(it) },
                            onRepost = { viewModel.toggleRepost(it) },
                            regeneratingPosts = regeneratingPosts,
                            onRegeneratePost = viewModel::regeneratePost,
                            onRetryImage = { viewModel.retryPostImage(it) },
                            errorMessage = characterDetailError,
                            onDismissError = { viewModel.clearCharacterDetailError() }
                        )
                    }
                }
            }
        }

        TopImpactBanner(
            banner = topImpactBanner,
            onViewInHistory = { entryId ->
                viewModel.dismissTopImpactBanner()
                navController.navigate(historyRoute(entryId))
            },
            onOpenDm = { charId ->
                viewModel.dismissTopImpactBanner()
                navController.navigate("chat/$charId")
            },
            onDismiss = { viewModel.dismissTopImpactBanner() },
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }

    AppUpdateDialog(
        state = appUpdateState,
        onDownload = { viewModel.downloadAppUpdate() },
        onInstall = { viewModel.installDownloadedAppUpdate() },
        onDismiss = { viewModel.dismissAppUpdate() }
    )

    beaverKeyIssueMessage?.let { issueMessage ->
        BeaverKeyIssueDialog(
            message = issueMessage,
            initialApiKey = globalSettings.beaverNetApiKey,
            onSaveAndContinue = { viewModel.saveBeaverKeyAndResumeGeneration(it) },
            onCancel = { viewModel.cancelBeaverKeyIssue() }
        )
    }

    D20RevealDialog(
        reveal = d20Reveal,
        onDismiss = { viewModel.dismissD20Reveal() }
    )

    EventGeneratorSheet(
        state = eventModalState,
        onDismiss = { viewModel.dismissEventModal() },
        onRegenerateEvent = { viewModel.openAndGenerateEvent() },
        onSelectEventType = { viewModel.selectEventType(it) },
        onGenerateEvent = { viewModel.generateEvent() },
        onSelectOption = { viewModel.selectEventOption(it) },
        onToggleDiceRoll = { viewModel.setEventDiceRollEnabled(it) },
        onSetManualD20 = { viewModel.setManualEventD20(it) },
        onResolveEvent = { viewModel.resolveCurrentEvent() },
        onRegenerateResponses = { viewModel.regenerateCurrentEventResponses() },
        onViewInHistory = { entryId ->
            viewModel.dismissTopImpactBanner()
            navController.navigate(historyRoute(entryId))
        },
        generationProgress = generationProgress
    )

    if (showCharacterEditor) {
        CharacterEditorSheet(
            existing = editingCharacter,
            portraitGenState = portraitGenState,
            generatedPortraitPath = generatedPortraitPath,
            isSaving = savingCharacter,
            onGeneratePortrait = { name, bio, loreDescription, hint ->
                viewModel.generateAiPortraitForCharacter(name, bio, loreDescription, hint)
            },
            onSave = { existingId, name, username, bio, loreDescription, pickedUri, currentPath, accentIdx ->
                viewModel.saveCharacter(
                    existingId = existingId,
                    name = name,
                    username = username,
                    bio = bio,
                    loreDescription = loreDescription,
                    pickedImageUri = pickedUri,
                    currentAvatarPath = currentPath,
                    accentIndex = accentIdx
                ) {
                    showCharacterEditor = false
                    viewModel.clearPortraitGenState()
                }
            },
            onDismiss = {
                showCharacterEditor = false
                viewModel.clearPortraitGenState()
            }
        )
    }

    if (currentRoute == ROUTE_FEED && !hasCompletedOnboarding && userProfile != null) {
        OnboardingProfileDialog(
            initialProfile = userProfile,
            onComplete = { name, username, bio, loreDescription ->
                viewModel.saveUserProfile(
                    name = name,
                    username = username,
                    bio = bio,
                    loreDescription = loreDescription,
                    pickedImageUri = null,
                    existingAvatarPath = userProfile?.avatarPath
                )
            },
            onSkip = { viewModel.dismissOnboarding() }
        )
    }
}
