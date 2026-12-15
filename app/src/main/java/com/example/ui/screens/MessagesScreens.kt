package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AiCharacterEntity
import com.example.data.local.DirectMessageEntity
import com.example.ui.AiTaskState
import com.example.ui.ConversationPreview
import com.example.ui.components.MentionHighlightText
import com.example.ui.components.MentionSuggestionsCard
import com.example.ui.components.AiSocialMediaAvatar
import com.example.ui.components.RelationshipBipolarBar
import com.example.ui.components.RelationshipScoreColor
import com.example.ui.components.extractActiveMentionQuery
import com.example.ui.components.formatSignedScore
import com.example.ui.components.insertMentionIntoValue
import com.example.ui.components.relativeTimeLabel
import com.example.ui.theme.LocalAiSocialMediaColors

@Composable
fun InboxScreen(
    conversations: List<ConversationPreview>,
    unreadCharacterIds: Set<String> = emptySet(),
    isGeneratingProactiveDm: Boolean = false,
    proactiveDmError: String? = null,
    onTriggerProactiveDm: () -> Unit = {},
    onDismissProactiveError: () -> Unit = {},
    onOpenChat: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Messages",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Direct chats saved offline · new DMs arrive when a day ends",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    // Proactive DMs only arrive at day-end (when a Pulse,
                    // post, or event opens the next day) — never on tap.
                    FilledTonalButton(
                        onClick = onTriggerProactiveDm,
                        enabled = false,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("inbox_proactive_dm_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Day-end DMs")
                    }
                }

                AnimatedVisibility(visible = !proactiveDmError.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer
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
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = proactiveDmError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = onDismissProactiveError) {
                                Icon(Icons.Outlined.Close, contentDescription = "Dismiss")
                            }
                        }
                    }
                }

                if (conversations.isEmpty()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder)
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Create an AI character in Cast to start chatting.")
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(conversations, key = { it.character.id }) { preview ->
                            val c = preview.character
                            val last = preview.lastMessage
                            val isUnread = c.id in unreadCharacterIds
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("inbox_row_${c.id}")
                                    .clickable { onOpenChat(c.id) },
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    width = if (isUnread) 1.5.dp else 1.dp,
                                    color = if (isUnread) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                    else ext.cardBorder
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AiSocialMediaAvatar(
                                        name = c.name,
                                        avatarPath = c.avatarPath,
                                        size = 52.dp,
                                        accentIndex = c.accentIndex
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (isUnread) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(8.dp)
                                                        .clip(CircleShape)
                                                        .background(MaterialTheme.colorScheme.primary)
                                                        .testTag("inbox_unread_dot_${c.id}")
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                            }
                                            Text(
                                                text = c.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (last != null) {
                                                Text(
                                                    text = relativeTimeLabel(last.createdAt),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (isUnread) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Text(
                                            text = if (c.isUserCreated) {
                                                "@${c.username} · ${c.relationshipTitle.ifBlank { "New Acquaintance" }}"
                                            } else {
                                                "@${c.username}"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = last?.let {
                                                if (it.isFromUser) "You: ${it.textContent}" else it.textContent
                                            } ?: c.bio.ifBlank { "Tap to say hello" },
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (isUnread) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (isUnread) MaterialTheme.colorScheme.onSurface
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatDetailScreen(
    character: AiCharacterEntity?,
    characters: List<AiCharacterEntity> = emptyList(),
    userUsername: String? = null,
    messages: List<DirectMessageEntity>,
    streamingReplyText: String?,
    chatTaskState: AiTaskState,
    onBack: () -> Unit,
    onOpenCharacterProfile: (String) -> Unit,
    onMentionClick: ((String) -> Unit)? = null,
    onSendMessage: (String) -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current
    var draftValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(""))
    }
    val listState = rememberLazyListState()
    val isSending = chatTaskState is AiTaskState.Loading

    val activeMentionToken = remember(draftValue) {
        extractActiveMentionQuery(draftValue)
    }
    val knownHandles = remember(characters, userUsername, character) {
        buildSet {
            characters.forEach { add(it.username) }
            character?.username?.let { add(it) }
            if (!userUsername.isNullOrBlank()) add(userUsername)
        }
    }

    LaunchedEffect(messages.size, streamingReplyText) {
        val total = messages.size + if (streamingReplyText != null) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    if (character != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { onOpenCharacterProfile(character.id) }
                        ) {
                            AiSocialMediaAvatar(
                                name = character.name,
                                avatarPath = character.avatarPath,
                                size = 36.dp,
                                accentIndex = character.accentIndex
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Text(
                                    text = character.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = if (isSending) "typing..." else "@${character.username}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isSending) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (character.isUserCreated) {
                                        Text(
                                            text = "· ${character.relationshipTitle.ifBlank { "New Acquaintance" }} (${formatSignedScore(character.relationshipScore)})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = RelationshipScoreColor(character.relationshipScore),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (character.isUserCreated) {
                                    Spacer(modifier = Modifier.height(3.dp))
                                    RelationshipBipolarBar(
                                        score = character.relationshipScore,
                                        height = 4.dp,
                                        modifier = Modifier.fillMaxWidth(0.8f)
                                    )
                                }
                            }
                        }
                    } else {
                        Text("Chat")
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("chat_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AnimatedVisibility(visible = activeMentionToken != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp)
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        MentionSuggestionsCard(
                            characters = characters,
                            query = activeMentionToken?.query.orEmpty(),
                            onSelectCharacter = { selected ->
                                val token = activeMentionToken
                                if (token != null) {
                                    draftValue = insertMentionIntoValue(
                                        value = draftValue,
                                        token = token,
                                        username = selected.username
                                    )
                                }
                            }
                        )
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, ext.cardBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = draftValue,
                            onValueChange = { draftValue = it },
                            placeholder = { Text("Message ${character?.name ?: ""}...") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_message_input")
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        IconButton(
                            onClick = {
                                val clean = draftValue.text.trim()
                                if (clean.isNotEmpty()) {
                                    draftValue = TextFieldValue("")
                                    onSendMessage(clean)
                                }
                            },
                            enabled = draftValue.text.isNotBlank() && !isSending,
                            modifier = Modifier.testTag("chat_send_button")
                        ) {
                            if (isSending) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "Send message",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
            ) {
                AnimatedVisibility(visible = chatTaskState is AiTaskState.Error) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer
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
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = (chatTaskState as? AiTaskState.Error)?.message.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = onDismissError) {
                                Icon(Icons.Outlined.Close, contentDescription = "Dismiss")
                            }
                        }
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (messages.isEmpty() && streamingReplyText == null) {
                        item(key = "chat_intro") {
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, ext.cardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    if (character != null) {
                                        AiSocialMediaAvatar(
                                            name = character.name,
                                            avatarPath = character.avatarPath,
                                            size = 64.dp,
                                            accentIndex = character.accentIndex
                                        )
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Text(
                                            text = character.name,
                                            style = MaterialTheme.typography.titleLarge
                                        )
                                        Text(
                                            text = "@${character.username}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        if (character.bio.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = character.bio,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    itemsIndexed(messages, key = { _, msg -> msg.id }) { index, msg ->
                        val previousDay = messages.getOrNull(index - 1)?.dayIndex
                        if (previousDay != null && previousDay != msg.dayIndex) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, ext.cardBorder)
                                ) {
                                    Text(
                                        text = "Day ${msg.dayIndex}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                        ChatBubble(
                            text = msg.textContent,
                            isFromUser = msg.isFromUser,
                            timeLabel = relativeTimeLabel(msg.createdAt),
                            knownHandles = knownHandles,
                            onMentionClick = onMentionClick
                        )
                    }

                    if (streamingReplyText != null) {
                        item(key = "streaming_bubble") {
                            ChatBubble(
                                text = streamingReplyText.ifBlank { "..." },
                                isFromUser = false,
                                timeLabel = "now",
                                knownHandles = knownHandles,
                                onMentionClick = null
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    text: String,
    isFromUser: Boolean,
    timeLabel: String,
    knownHandles: Set<String> = emptySet(),
    onMentionClick: ((String) -> Unit)? = null
) {
    val ext = LocalAiSocialMediaColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isFromUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isFromUser) 18.dp else 4.dp,
                bottomEnd = if (isFromUser) 4.dp else 18.dp
            ),
            color = if (isFromUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
            border = if (isFromUser) null else BorderStroke(1.dp, ext.cardBorder),
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                MentionHighlightText(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isFromUser) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurface,
                    mentionColor = if (isFromUser) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.primary,
                    knownHandles = knownHandles,
                    onMentionClick = onMentionClick
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isFromUser) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f)
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
