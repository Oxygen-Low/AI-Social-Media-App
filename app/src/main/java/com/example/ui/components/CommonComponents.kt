package com.example.ui.components

import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.local.GenerationProgress
import com.example.data.local.ImageStatus
import com.example.ui.PostWithDetails
import com.example.ui.theme.AppThemeOption
import com.example.ui.theme.LocalAiSocialMediaColors
import com.example.ui.theme.paletteFor
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves a picked image [Uri] through rememberSaveable (rotation-safe). */
val UriSaver: Saver<Uri?, String> = Saver(
    save = { it?.toString() },
    restore = { Uri.parse(it) }
)

private val AvatarFallbackPalettes = listOf(
    Color(0xFF2563EB) to Color(0xFF60A5FA),
    Color(0xFFD45B38) to Color(0xFFF59E0B),
    Color(0xFF2B7A5B) to Color(0xFF34D399),
    Color(0xFF5B54E8) to Color(0xFFA78BFA),
    Color(0xFFDB2777) to Color(0xFFF472B6)
)

@Composable
fun AiSocialMediaAvatar(
    name: String,
    avatarPath: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    accentIndex: Int = 0
) {
    val ext = LocalAiSocialMediaColors.current
    val initials = name.trim()
        .split(Regex("\\s+"))
        .take(2)
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }
        .joinToString("")
        .ifEmpty { "P" }

    val (startColor, endColor) = AvatarFallbackPalettes[
        (accentIndex.coerceAtLeast(0)) % AvatarFallbackPalettes.size
    ]

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .border(1.dp, ext.cardBorder, CircleShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(startColor, endColor),
                    start = Offset.Zero,
                    end = Offset(120f, 120f)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (!avatarPath.isNullOrBlank() && File(avatarPath).exists()) {
            AsyncImage(
                model = File(avatarPath),
                contentDescription = "$name avatar",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                text = initials,
                style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun SocialPostCard(
    item: PostWithDetails,
    onCardClick: () -> Unit,
    onAuthorClick: () -> Unit,
    onLikeClick: () -> Unit,
    onRepostClick: () -> Unit,
    onRetryImageClick: () -> Unit,
    onDeleteClick: (() -> Unit)?,
    regenerating: Boolean = false,
    onRegeneratePost: (String, Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    showTrendingTags: Boolean = true,
    imageQueuePosition: Int? = null,
    knownHandles: Set<String> = emptySet(),
    onMentionClick: ((String) -> Unit)? = null
) {
    val ext = LocalAiSocialMediaColors.current
    val post = item.post
    if (regenerating) {
        PostSkeleton(modifier)
        return
    }
    val imageStatus = runCatching { ImageStatus.valueOf(post.imageStatus) }
        .getOrDefault(ImageStatus.NONE)

    val likeScale by animateFloatAsState(
        targetValue = if (post.isLikedByUser) 1.15f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "likeScale"
    )
    val likeColor by animateColorAsState(
        targetValue = if (post.isLikedByUser) ext.likeActive else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "likeColor"
    )
    val repostColor by animateColorAsState(
        targetValue = if (post.isRepostedByUser) ext.repostActive else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "repostColor"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("post_card_${post.id}")
            .clickable(onClick = onCardClick),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, ext.cardBorder),
        tonalElevation = 0.dp
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                AiSocialMediaAvatar(
                    name = item.authorName,
                    avatarPath = item.authorAvatarPath,
                    size = 44.dp,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(onClick = onAuthorClick)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onAuthorClick)
                ) {
                    Text(
                        text = item.authorName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "@${item.authorUsername} · ${relativeTimeLabel(post.createdAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!post.isUserAuthor) {
                    PostOptionsMenu(item, imageStatus != ImageStatus.GENERATING, onRegeneratePost)
                }

                if (onDeleteClick != null) {
                    IconButton(
                        onClick = onDeleteClick,
                        modifier = Modifier.testTag("delete_post_${post.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete post",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            MentionHighlightText(
                text = post.textContent,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                knownHandles = knownHandles,
                onMentionClick = onMentionClick
            )

            if (showTrendingTags && !post.trendingTag.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = ext.subtleSurface
                ) {
                    Text(
                        text = "#${post.trendingTag}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            when (imageStatus) {
                ImageStatus.READY -> {
                    val path = post.imagePath
                    if (!path.isNullOrBlank() && File(path).exists()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        AsyncImage(
                            model = File(path),
                            contentDescription = "Photo posted by ${item.authorName}",
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1.15f)
                                .clip(RoundedCornerShape(16.dp))
                                .border(1.dp, ext.cardBorder, RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Crop
                        )
                    }
                }
                ImageStatus.GENERATING -> {
                    Spacer(modifier = Modifier.height(12.dp))
                    ShimmerPhotoPlaceholder(queuePosition = imageQueuePosition)
                }
                ImageStatus.FAILED -> {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.3f)),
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
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Photo generation failed",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = post.imageError ?: "Try again in a moment.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = onRetryImageClick,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                ),
                                modifier = Modifier.testTag("retry_image_${post.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = "Retry photo",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Retry")
                            }
                        }
                    }
                }
                ImageStatus.NONE -> Unit
            }

            if (item.comments.isNotEmpty()) {
                val latestComment = item.comments.last()
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ext.subtleSurface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AiSocialMediaAvatar(
                            name = latestComment.authorName,
                            avatarPath = latestComment.authorAvatarPath,
                            size = 24.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        MentionHighlightText(
                            text = "${latestComment.authorName}: ${latestComment.textContent}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            knownHandles = knownHandles,
                            onMentionClick = null,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = ext.cardBorder.copy(alpha = 0.7f))
            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onLikeClick)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("like_button_${post.id}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (post.isLikedByUser) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = "Like post",
                        tint = likeColor,
                        modifier = Modifier
                            .size(19.dp)
                            .scale(likeScale)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = post.likeCount.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = likeColor
                    )
                }

                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onCardClick)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("comment_button_${post.id}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ChatBubbleOutline,
                        contentDescription = "Comments",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = item.comments.size.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onRepostClick)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("repost_button_${post.id}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (post.isRepostedByUser) Icons.Rounded.Repeat else Icons.Outlined.Repeat,
                        contentDescription = "Repost",
                        tint = repostColor,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = post.repostCount.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = repostColor
                    )
                }
            }
        }
    }
}

/** "Today" / "Yesterday" / calendar date for a simulation day header. */
fun daySubtitle(dayIndex: Int, earliestMs: Long, currentDay: Int): String = when {
    dayIndex >= currentDay -> "Today"
    dayIndex == currentDay - 1 -> "Yesterday"
    else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(earliestMs))
}

/**
 * Sticky separator between simulation days in the feed/history lists, e.g.
 * "Day 12 · Yesterday · 6 posts".
 */
@Composable
fun DayHeader(
    dayIndex: Int,
    subtitle: String,
    itemCount: Int = 0,
    countLabel: String = "posts",
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, ext.cardBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("day_header_$dayIndex")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.CalendarMonth,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Day $dayIndex",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = buildString {
                    append("· $subtitle")
                    if (itemCount > 0) append(" · $itemCount $countLabel")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Loading card for a generation run: one bar for posts+comments still to
 * generate, one for images still to generate. Shown only during the text
 * phase — callers hide it the moment posts/comments are done, even if image
 * generation is still queued in the background.
 */
@Composable
fun GenerationProgressCard(
    progress: GenerationProgress,
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, ext.cardBorder),
        modifier = modifier.testTag("generation_progress_card")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Posts & comments",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = progress.textLeft?.let { "$it left to generate" } ?: "Generating…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("generation_text_left")
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            val textFraction = progress.textFraction
            if (textFraction != null) {
                LinearProgressIndicator(
                    progress = { textFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("generation_text_progress")
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("generation_text_progress")
                )
            }

            if (progress.imagesTotal > 0) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Images",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${progress.imagesLeft} left to generate",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("generation_images_left")
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { progress.imagesFraction ?: 0f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("generation_images_progress")
                )
            }
        }
    }
}

@Composable
private fun PostOptionsMenu(
    item: PostWithDetails,
    canRegenerate: Boolean,
    onRegeneratePost: (String, Boolean) -> Unit
) {
    val id = item.post.id
    var expanded by rememberSaveable(id) { mutableStateOf(false) }
    var confirming by rememberSaveable(id) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.testTag("post_options_$id")) {
            Icon(Icons.Filled.MoreVert, contentDescription = "Post options",
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("Regenerate post") },
                leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                enabled = canRegenerate,
                onClick = {
                    expanded = false
                    if (item.comments.any { it.isUserAuthor }) confirming = true
                    else onRegeneratePost(id, false)
                }
            )
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Regenerate post?") },
            text = { Text("This will replace the post and delete all comments, including your replies.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onRegeneratePost(id, true)
                }, enabled = canRegenerate) { Text("Regenerate") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } }
        )
    }
}

@Composable
internal fun PostSkeleton(modifier: Modifier, isComment: Boolean = false) {
    val brush = shimmerBrush()
    val bar = Modifier.height(14.dp).clip(RoundedCornerShape(7.dp)).background(brush)
    Surface(
        modifier = modifier.fillMaxWidth().semantics {
            contentDescription = if (isComment) "Regenerating comment" else "Regenerating post"
        },
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, LocalAiSocialMediaColors.current.cardBorder)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(brush))
                Spacer(Modifier.width(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(bar.fillMaxWidth(.5f))
                    Box(bar.fillMaxWidth(.35f))
                }
            }
            Box(bar.fillMaxWidth())
            if (isComment) return@Column
            Box(bar.fillMaxWidth(.9f))
            Box(bar.fillMaxWidth(.65f))
            Spacer(Modifier.height(8.dp))
            Box(bar.fillMaxWidth(.45f))
        }
    }
}

@Composable
private fun shimmerBrush(): Brush {
    val ext = LocalAiSocialMediaColors.current
    val transition = rememberInfiniteTransition(label = "photoShimmer")
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerOffset"
    )
    return Brush.linearGradient(
        colors = listOf(ext.shimmerBase, ext.shimmerHighlight, ext.shimmerBase),
        start = Offset(shift - 300f, 0f),
        end = Offset(shift, 300f)
    )
}

@Composable
private fun ShimmerPhotoPlaceholder(queuePosition: Int? = null) {
    val ext = LocalAiSocialMediaColors.current
    val brush = shimmerBrush()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.25f)
            .clip(RoundedCornerShape(16.dp))
            .background(brush)
            .border(1.dp, ext.cardBorder, RoundedCornerShape(16.dp))
            .testTag("post_image_generating"),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 2.5.dp,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (queuePosition != null) {
                    "Generating… (queue #$queuePosition)"
                } else {
                    "Generating…"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("post_image_generating_label")
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemePickerSheet(
    currentTheme: AppThemeOption,
    onSelectTheme: (AppThemeOption) -> Unit,
    onDismiss: () -> Unit
) {
    val ext = LocalAiSocialMediaColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "Appearance",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Choose a dark or tinted palette stored offline.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(16.dp))

            AppThemeOption.entries.forEach { option ->
                val palette = paletteFor(option)
                val selected = option == currentTheme
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp)
                        .testTag("theme_option_${option.name.lowercase()}")
                        .clickable {
                            onSelectTheme(option)
                            onDismiss()
                        },
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    else ext.subtleSurface,
                    border = BorderStroke(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else ext.cardBorder
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(palette.extended.swatchCanvas)
                                .border(1.dp, palette.extended.cardBorder, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(palette.extended.swatchPrimary)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = option.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = option.tagline,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

fun relativeTimeLabel(timestamp: Long): String {
    val diff = (System.currentTimeMillis() - timestamp).coerceAtLeast(0L)
    val mins = diff / 60_000L
    val hours = diff / 3_600_000L
    val days = diff / 86_400_000L
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "${mins}m"
        hours < 24 -> "${hours}h"
        else -> "${days}d"
    }
}

@Composable
fun UniverseDescriptionDialog(
    initialDescription: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var description by rememberSaveable(initialDescription) {
        mutableStateOf(initialDescription)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Universe Description") },
        text = {
            Column {
                Text(
                    text = "Describe the setting, rules, culture, or vibe of this universe. All AI posts, comments, DMs, and auto-generated accounts follow this world.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Universe Description") },
                    placeholder = { Text("e.g. A cozy rain-soaked coastal town in 1998 where indie musicians and cafe regulars share local gossip...") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("universe_description_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(description) },
                enabled = description.isNotBlank(),
                modifier = Modifier.testTag("save_universe_description_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
