package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.example.data.local.AiCharacterEntity
import com.example.data.local.PostCommentEntity
import com.example.ui.AiTaskState
import com.example.ui.PostWithDetails
import com.example.ui.components.MentionHighlightText
import com.example.ui.components.MentionSuggestionsCard
import com.example.ui.components.AiSocialMediaAvatar
import com.example.ui.components.SocialPostCard
import com.example.ui.components.PostSkeleton
import com.example.ui.components.buildReplyMentionValue
import com.example.ui.components.extractActiveMentionQuery
import com.example.ui.components.insertMentionIntoValue
import com.example.ui.components.relativeTimeLabel
import com.example.ui.theme.LocalAiSocialMediaColors

@Composable
private fun CommentOptionsMenu(
    comment: PostCommentEntity,
    enabled: Boolean,
    onRegenerate: (String, String) -> Unit
) {
    var expanded by rememberSaveable(comment.id) { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.testTag("comment_options_${comment.id}")
        ) {
            Icon(Icons.Filled.MoreVert, contentDescription = "Comment options",
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("Regenerate comment") },
                leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                enabled = enabled,
                onClick = {
                    expanded = false
                    onRegenerate(comment.postId, comment.id)
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadScreen(
    postDetails: PostWithDetails?,
    characters: List<AiCharacterEntity> = emptyList(),
    userUsername: String? = null,
    threadTaskState: AiTaskState,
    onBack: () -> Unit,
    onOpenAuthor: (Boolean, String) -> Unit,
    onMentionClick: ((String) -> Unit)? = null,
    onLikePost: (String) -> Unit,
    onRepost: (String) -> Unit,
    onRetryImage: (String) -> Unit,
    regeneratingPosts: Set<String>,
    onRegeneratePost: (String, Boolean) -> Unit,
    onRegenerateComment: (String, String) -> Unit,
    onSendReply: (String) -> Unit,
    onDismissError: () -> Unit,
    imageQueuePositions: Map<String, Int> = emptyMap(),
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current
    var replyValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(""))
    }
    // Keep only the id in saveable state; the comment itself is re-derived
    // from the thread so rotation doesn't lose the reply target.
    var replyingToCommentId by rememberSaveable { mutableStateOf<String?>(null) }
    val replyingToComment = remember(replyingToCommentId, postDetails) {
        postDetails?.comments?.firstOrNull { it.id == replyingToCommentId }
    }
    val replyFocusRequester = remember { FocusRequester() }
    val regenerating = postDetails?.post?.id in regeneratingPosts
    val loading = threadTaskState as? AiTaskState.Loading
    val isSending = loading != null && loading.regeneratingCommentId == null

    val activeMentionToken = remember(replyValue) {
        extractActiveMentionQuery(replyValue)
    }

    val knownHandles = remember(characters, userUsername, postDetails) {
        buildSet {
            characters.forEach { add(it.username) }
            if (!userUsername.isNullOrBlank()) add(userUsername)
            postDetails?.comments?.forEach { add(it.authorUsername) }
            postDetails?.authorUsername?.let { add(it) }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Thread", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("thread_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            if (!regenerating) Column(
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
                                    replyValue = insertMentionIntoValue(
                                        value = replyValue,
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
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp)
                    ) {
                        AnimatedVisibility(visible = replyingToComment != null) {
                            val target = replyingToComment
                            if (target != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 8.dp, top = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.Reply,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Replying to @${target.authorUsername}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { replyingToCommentId = null },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "Clear reply target",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = replyValue,
                                onValueChange = { replyValue = it },
                                placeholder = { Text("Reply to thread... (type @ to mention)") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(replyFocusRequester)
                                    .testTag("thread_reply_input")
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            IconButton(
                                onClick = {
                                    val trimmed = replyValue.text.trim()
                                    if (trimmed.isNotEmpty()) {
                                        replyValue = TextFieldValue("")
                                        replyingToCommentId = null
                                        onSendReply(trimmed)
                                    }
                                },
                                enabled = replyValue.text.isNotBlank() && loading == null,
                                modifier = Modifier.testTag("thread_send_reply_button")
                            ) {
                                if (isSending) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = "Send reply",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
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
            if (postDetails == null) {
                Text(
                    text = "Post no longer exists.",
                    modifier = Modifier.padding(24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 640.dp),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "main_post") {
                        SocialPostCard(
                            item = postDetails,
                            onCardClick = {},
                            onAuthorClick = {
                                onOpenAuthor(postDetails.post.isUserAuthor, postDetails.post.authorId)
                            },
                            onLikeClick = { onLikePost(postDetails.post.id) },
                            onRepostClick = { onRepost(postDetails.post.id) },
                            regenerating = regenerating,
                            onRegeneratePost = onRegeneratePost,
                            onRetryImageClick = { onRetryImage(postDetails.post.id) },
                            onDeleteClick = null,
                            imageQueuePosition = imageQueuePositions[postDetails.post.id],
                            knownHandles = knownHandles,
                            onMentionClick = onMentionClick
                        )
                    }

                    if (regenerating) return@LazyColumn
                    item(key = "thread_status") {
                        AnimatedVisibility(visible = isSending) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        AnimatedVisibility(visible = threadTaskState is AiTaskState.Error) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth()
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
                                        text = (threadTaskState as? AiTaskState.Error)?.message.orEmpty(),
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
                    }

                    item(key = "replies_header") {
                        Text(
                            text = "Replies (${postDetails.comments.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }

                    if (postDetails.comments.isEmpty()) {
                        item(key = "no_replies") {
                            Text(
                                text = "Start the conversation—AI cast members reply when you comment.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(postDetails.comments, key = { it.id }) { comment ->
                            if (loading?.regeneratingCommentId == comment.id) {
                                PostSkeleton(Modifier.testTag("comment_card_${comment.id}"), isComment = true)
                                return@items
                            }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, ext.cardBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("comment_card_${comment.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    AiSocialMediaAvatar(
                                        name = comment.authorName,
                                        avatarPath = comment.authorAvatarPath,
                                        size = 36.dp,
                                        modifier = Modifier.clickable {
                                            onOpenAuthor(comment.isUserAuthor, comment.authorId)
                                        }
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.clickable {
                                                onOpenAuthor(comment.isUserAuthor, comment.authorId)
                                            }
                                        ) {
                                            Text(
                                                text = comment.authorName,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "@${comment.authorUsername} · ${relativeTimeLabel(comment.createdAt)}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        MentionHighlightText(
                                            text = comment.textContent,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            knownHandles = knownHandles,
                                            onMentionClick = onMentionClick
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.Start,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .clickable {
                                                        replyValue = buildReplyMentionValue(
                                                            current = replyValue,
                                                            targetUsername = comment.authorUsername
                                                        )
                                                        replyingToCommentId = comment.id
                                                        replyFocusRequester.requestFocus()
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                                                    .testTag("comment_reply_button_${comment.id}"),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Outlined.Reply,
                                                    contentDescription = "Reply to ${comment.authorName}",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = "Reply",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            if (!comment.isUserAuthor) {
                                                Spacer(Modifier.weight(1f))
                                                CommentOptionsMenu(comment, loading == null, onRegenerateComment)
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
    }
}
