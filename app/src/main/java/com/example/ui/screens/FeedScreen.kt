package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.local.AiCharacterEntity
import com.example.data.local.GenerationProgress
import com.example.data.local.UserProfileEntity
import com.example.ui.AiTaskState
import com.example.ui.PostSuggestionsUiState
import com.example.ui.PostWithDetails
import com.example.ui.components.DayHeader
import com.example.ui.components.GenerationProgressCard
import com.example.ui.components.daySubtitle
import com.example.ui.components.MentionSuggestionsCard
import com.example.ui.components.AiSocialMediaAvatar
import com.example.ui.components.SocialPostCard
import com.example.ui.components.UniverseDescriptionDialog
import com.example.ui.components.UriSaver
import com.example.ui.components.extractActiveMentionQuery
import com.example.ui.components.insertMentionIntoValue
import com.example.ui.theme.LocalAiSocialMediaColors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FeedScreen(
    userProfile: UserProfileEntity?,
    characters: List<AiCharacterEntity>,
    posts: List<PostWithDetails>,
    selectedTag: String?,
    showTrendingTags: Boolean,
    activeSlotTitle: String?,
    feedTaskState: AiTaskState,
    composeTaskState: AiTaskState,
    postSuggestionsState: PostSuggestionsUiState = PostSuggestionsUiState(),
    generationProgress: GenerationProgress? = null,
    imageQueuePositions: Map<String, Int> = emptyMap(),
    onSimulatePulse: () -> Unit,
    onOpenEventGenerator: () -> Unit,
    onDismissFeedError: () -> Unit,
    onSelectTag: (String?) -> Unit,
    onUpdateUniverseDescription: (String) -> Unit,
    onOpenMenu: () -> Unit,
    onOpenGlobalSettings: () -> Unit,
    onOpenPost: (String) -> Unit,
    onOpenCharacter: (String) -> Unit,
    onMentionClick: ((String) -> Unit)? = null,
    onOpenNewCharacter: () -> Unit,
    onOpenProfile: () -> Unit,
    onLikePost: (String) -> Unit,
    onRepost: (String) -> Unit,
    onRetryPostImage: (String) -> Unit,
    regeneratingPosts: Set<String>,
    onRegeneratePost: (String, Boolean) -> Unit,
    onDeletePost: (String) -> Unit,
    onPublishPost: (String, Uri?, String?, () -> Unit) -> Unit,
    onEnsurePostSuggestions: () -> Unit = {},
    onRegeneratePostSuggestions: () -> Unit = {},
    currentDay: Int = 1,
    hasOlderDays: Boolean = false,
    oldestLoadedDay: Int = 1,
    onLoadOlderDay: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current
    var showComposeSheet by rememberSaveable { mutableStateOf(false) }
    var showUniverseDialog by rememberSaveable { mutableStateOf(false) }

    val knownHandles = remember(characters, userProfile?.username) {
        buildSet {
            characters.forEach { add(it.username) }
            userProfile?.username?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }

    val topBarCast = remember(characters) {
        characters.filter { !it.isAutoGenerated && !it.isNewsAccount }
    }

    val allTags = remember(posts) {
        posts.mapNotNull { it.post.trendingTag }.distinct().take(8)
    }

    val filteredPosts = remember(posts, selectedTag) {
        if (selectedTag == null) posts
        else posts.filter { it.post.trendingTag.equals(selectedTag, ignoreCase = true) }
    }

    // Posts arrive newest-first; group them under their simulation day.
    val groupedPosts = remember(filteredPosts) {
        filteredPosts.groupBy { it.post.dayIndex }
            .toSortedMap(compareByDescending { it })
    }

    val listState = rememberLazyListState()
    // Scrolling near the bottom of what is loaded pulls in the next older
    // day (one at a time). Requires actual scrolling so a short feed does
    // not eagerly load the whole history.
    val shouldLoadOlderDay by remember(listState, hasOlderDays, oldestLoadedDay) {
        derivedStateOf {
            if (!hasOlderDays || listState.firstVisibleItemIndex == 0) {
                false
            } else {
                val info = listState.layoutInfo
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                lastVisible >= info.totalItemsCount - 4
            }
        }
    }
    LaunchedEffect(shouldLoadOlderDay, oldestLoadedDay) {
        if (shouldLoadOlderDay) onLoadOlderDay()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FloatingActionButton(
                    onClick = onOpenEventGenerator,
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.testTag("feed_generate_event_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Casino,
                        contentDescription = "Generate Event"
                    )
                }
                FloatingActionButton(
                    onClick = { showComposeSheet = true },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.testTag("compose_post_fab")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Write a post"
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
            ) {
                // Editorial Top Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onOpenMenu,
                        modifier = Modifier.testTag("feed_menu_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Menu,
                            contentDescription = "Open menu and save slots",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AI Social Media",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = buildString {
                                if (!activeSlotTitle.isNullOrBlank()) {
                                    append(activeSlotTitle)
                                    append(" · ")
                                }
                                append("${topBarCast.size} AI voices · Day $currentDay")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("header_settings_button")
                            .clickable(onClick = onOpenGlobalSettings)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = "Global Settings",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Settings",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Button(
                        onClick = onSimulatePulse,
                        enabled = feedTaskState !is AiTaskState.Loading,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("simulate_pulse_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = "Simulate feed",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pulse")
                    }
                }

                AnimatedVisibility(visible = feedTaskState is AiTaskState.Loading) {
                    if (generationProgress != null) {
                        GenerationProgressCard(
                            progress = generationProgress,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    } else {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = (feedTaskState as? AiTaskState.Loading)?.label ?: "",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }

                AnimatedVisibility(visible = feedTaskState is AiTaskState.Error) {
                    val errorMsg = (feedTaskState as? AiTaskState.Error)?.message.orEmpty()
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = errorMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onSimulatePulse) {
                                Text("Retry")
                            }
                            IconButton(onClick = onDismissFeedError) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Dismiss error"
                                )
                            }
                        }
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    // Clear the stacked event + post circular buttons.
                    contentPadding = PaddingValues(bottom = 160.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Cast Stories Strip
                    item(key = "cast_strip") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item(key = "me_avatar") {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(66.dp)
                                        .clickable(onClick = onOpenProfile)
                                        .testTag("story_user_profile")
                                ) {
                                    AiSocialMediaAvatar(
                                        name = userProfile?.name ?: "You",
                                        avatarPath = userProfile?.avatarPath,
                                        size = 58.dp
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "You",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            items(topBarCast, key = { it.id }) { character ->
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(66.dp)
                                        .clickable { onOpenCharacter(character.id) }
                                        .testTag("story_char_${character.id}")
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(62.dp)
                                            .clip(CircleShape)
                                            .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                            .padding(3.dp)
                                    ) {
                                        AiSocialMediaAvatar(
                                            name = character.name,
                                            avatarPath = character.avatarPath,
                                            size = 56.dp,
                                            accentIndex = character.accentIndex
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = character.name.substringBefore(" "),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            item(key = "add_character") {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(66.dp)
                                        .clickable(onClick = onOpenNewCharacter)
                                        .testTag("story_add_character")
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(58.dp)
                                            .clip(CircleShape)
                                            .background(ext.subtleSurface)
                                            .border(1.dp, ext.cardBorder, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Add,
                                            contentDescription = "New character",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "New AI",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    // Universe Description Banner
                    item(key = "universe_bar") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, ext.cardBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .testTag("feed_universe_bar")
                                .clickable { showUniverseDialog = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Public,
                                    contentDescription = "Universe Description",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Universe Description",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = userProfile?.universeDescription?.takeIf { it.isNotBlank() }
                                            ?: "Describe this universe for the AI...",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Edit",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    // Trending Tags
                    if (showTrendingTags && allTags.isNotEmpty()) {
                        item(key = "tags_row") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                items(allTags, key = { it }) { tag ->
                                    FilterChip(
                                        selected = selectedTag.equals(tag, ignoreCase = true),
                                        onClick = { onSelectTag(tag) },
                                        label = { Text("#$tag") }
                                    )
                                }
                            }
                        }
                    }

                    if (filteredPosts.isEmpty()) {
                        item(key = "empty_feed") {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 24.dp),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, ext.cardBorder)
                            ) {
                                Column(
                                    modifier = Modifier.padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(36.dp)
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text(
                                        text = "No posts matching this filter yet",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Tap Pulse to simulate new posts, or write your own update.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        groupedPosts.forEach { (day, dayPosts) ->
                            stickyHeader(key = "day_header_$day") {
                                DayHeader(
                                    dayIndex = day,
                                    subtitle = daySubtitle(
                                        dayIndex = day,
                                        earliestMs = dayPosts.minOf { it.post.createdAt },
                                        currentDay = currentDay
                                    ),
                                    itemCount = dayPosts.size,
                                    countLabel = "posts",
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                )
                            }
                            items(dayPosts, key = { it.post.id }) { item ->
                                SocialPostCard(
                                    item = item,
                                    onCardClick = { onOpenPost(item.post.id) },
                                    onAuthorClick = {
                                        if (item.post.isUserAuthor) onOpenProfile()
                                        else onOpenCharacter(item.post.authorId)
                                    },
                                    onLikeClick = { onLikePost(item.post.id) },
                                    onRepostClick = { onRepost(item.post.id) },
                                    regenerating = item.post.id in regeneratingPosts,
                                    onRegeneratePost = onRegeneratePost,
                                    onRetryImageClick = { onRetryPostImage(item.post.id) },
                                    onDeleteClick = if (item.post.isUserAuthor) {
                                        { onDeletePost(item.post.id) }
                                    } else null,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    showTrendingTags = showTrendingTags,
                                    imageQueuePosition = imageQueuePositions[item.post.id],
                                    knownHandles = knownHandles,
                                    onMentionClick = onMentionClick
                                )
                            }
                        }
                    }

                    if (hasOlderDays) {
                        item(key = "load_older_day") {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, ext.cardBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp)
                                    .clickable { onLoadOlderDay() }
                                    .testTag("feed_load_older_day")
                            ) {
                                Text(
                                    text = "Load Day ${oldestLoadedDay - 1}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showComposeSheet) {
        ComposePostSheet(
            userProfile = userProfile,
            characters = characters,
            currentDay = currentDay,
            composeTaskState = composeTaskState,
            postSuggestionsState = postSuggestionsState,
            onEnsurePostSuggestions = onEnsurePostSuggestions,
            onRegeneratePostSuggestions = onRegeneratePostSuggestions,
            onDismiss = { showComposeSheet = false },
            onPublish = { text, uri, tag ->
                onPublishPost(text, uri, tag) {
                    showComposeSheet = false
                }
            }
        )
    }

    if (showUniverseDialog) {
        UniverseDescriptionDialog(
            initialDescription = userProfile?.universeDescription.orEmpty(),
            onDismiss = { showUniverseDialog = false },
            onSave = { updated ->
                showUniverseDialog = false
                onUpdateUniverseDescription(updated)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposePostSheet(
    userProfile: UserProfileEntity?,
    characters: List<AiCharacterEntity>,
    currentDay: Int,
    composeTaskState: AiTaskState,
    postSuggestionsState: PostSuggestionsUiState,
    onEnsurePostSuggestions: () -> Unit,
    onRegeneratePostSuggestions: () -> Unit,
    onDismiss: () -> Unit,
    onPublish: (String, Uri?, String?) -> Unit
) {
    var postValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(""))
    }
    var topicTag by rememberSaveable { mutableStateOf("") }
    // Saveable: a rotation must not silently drop the picked photo while the
    // draft text survives (the post would publish text-only).
    var pickedImageUri by rememberSaveable(stateSaver = UriSaver) {
        mutableStateOf<Uri?>(null)
    }

    // Opening the composer lazily generates (or loads) today's three ideas;
    // re-runs if the simulation day changes while the sheet stays open.
    LaunchedEffect(currentDay) {
        onEnsurePostSuggestions()
    }

    val activeMentionToken = remember(postValue) {
        extractActiveMentionQuery(postValue)
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) pickedImageUri = uri
    }

    val isSubmitting = composeTaskState is AiTaskState.Loading
    // While submitting, refuse the Hidden transition itself: refusing only in
    // onDismissRequest leaves the sheet already animated away and the parent
    // flag still true, so it can never be re-opened.
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !(isSubmitting && target == SheetValue.Hidden) }
    )

    ModalBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AiSocialMediaAvatar(
                    name = userProfile?.name ?: "You",
                    avatarPath = userProfile?.avatarPath,
                    size = 40.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = userProfile?.name ?: "You",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "@${userProfile?.username ?: "you"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = { onPublish(postValue.text, pickedImageUri, topicTag) },
                    enabled = postValue.text.isNotBlank() && !isSubmitting,
                    modifier = Modifier.testTag("publish_post_button")
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text("Post")
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = postValue,
                onValueChange = { postValue = it },
                placeholder = { Text("Share a status update, hot take, or @mention...") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("compose_post_input")
            )

            AnimatedVisibility(visible = activeMentionToken != null) {
                MentionSuggestionsCard(
                    characters = characters,
                    query = activeMentionToken?.query.orEmpty(),
                    onSelectCharacter = { selected ->
                        val token = activeMentionToken
                        if (token != null) {
                            postValue = insertMentionIntoValue(
                                value = postValue,
                                token = token,
                                username = selected.username
                            )
                        }
                    },
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = topicTag,
                onValueChange = { topicTag = it },
                label = { Text("Optional tag (e.g. WeekendVibes)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("compose_tag_input")
            )

            if (pickedImageUri != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Box {
                    AsyncImage(
                        model = pickedImageUri,
                        contentDescription = "Selected post photo",
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.4f)
                            .clip(RoundedCornerShape(16.dp)),
                        contentScale = ContentScale.Crop
                    )
                    IconButton(
                        onClick = { pickedImageUri = null },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Remove photo"
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = {
                    photoPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                enabled = !isSubmitting,
                modifier = Modifier.testTag("compose_attach_photo_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Image,
                    contentDescription = "Attach photo",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (pickedImageUri == null) "Add Photo" else "Change Photo")
            }

            Spacer(modifier = Modifier.height(16.dp))

            PostSuggestionsSection(
                state = postSuggestionsState,
                currentDay = currentDay,
                enabled = !isSubmitting,
                onSelectSuggestion = { suggestion ->
                    postValue = TextFieldValue(
                        text = suggestion,
                        selection = TextRange(suggestion.length)
                    )
                },
                onRegenerate = onRegeneratePostSuggestions
            )

            if (isSubmitting) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = composeTaskState.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            // Publish failures keep the sheet open (draft intact); the error
            // must be visible here, not only in a state nothing renders.
            (composeTaskState as? AiTaskState.Error)?.let { error ->
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = error.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun PostSuggestionsSection(
    state: PostSuggestionsUiState,
    currentDay: Int,
    enabled: Boolean,
    onSelectSuggestion: (String) -> Unit,
    onRegenerate: () -> Unit
) {
    val ext = LocalAiSocialMediaColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("compose_post_suggestions")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Post suggestions",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Day $currentDay ideas. Tap one to use it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(
                onClick = onRegenerate,
                enabled = enabled && !state.isLoading,
                modifier = Modifier.testTag("compose_suggestions_regenerate_button")
            ) {
                if (state.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text("Regenerate")
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        when {
            state.isLoading || (state.suggestions.isEmpty() && state.errorMessage == null) -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ext.subtleSurface)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("compose_suggestions_loading")
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Writing today's post ideas...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            state.errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ext.subtleSurface)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("compose_suggestions_error")
                ) {
                    Text(
                        text = state.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    TextButton(
                        onClick = onRegenerate,
                        enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("compose_suggestions_retry_button")
                    ) {
                        Text("Try again")
                    }
                }
            }
            else -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.suggestions.forEachIndexed { index, suggestion ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ext.subtleSurface,
                            border = BorderStroke(1.dp, ext.cardBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = enabled) { onSelectSuggestion(suggestion) }
                                .testTag("compose_suggestion_$index")
                        ) {
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
