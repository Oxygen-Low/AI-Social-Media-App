package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.HistoryEntryDisplay
import com.example.data.local.HistoryEntryType
import com.example.ui.components.DayHeader
import com.example.ui.components.daySubtitle
import com.example.ui.components.RelationshipScoreColor
import com.example.ui.components.formatSignedScore
import com.example.ui.theme.LocalAiSocialMediaColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class HistoryFilter(val label: String) {
    ALL("All"),
    EVENTS("Events"),
    POSTS("Posts")
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalFoundationApi::class
)
@Composable
fun HistoryScreen(
    entries: List<HistoryEntryDisplay>,
    existingPostIds: Set<String>,
    highlightedEntryId: String?,
    regeneratingHistoryId: String?,
    currentDay: Int,
    onBack: () -> Unit,
    onOpenPost: (String) -> Unit,
    onRegenerateEventResponses: (String) -> Unit,
    rewinding: Boolean,
    onRewind: (String) -> Unit,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
    onDismissError: () -> Unit = {}
) {
    val ext = LocalAiSocialMediaColors.current
    var filter by rememberSaveable { mutableStateOf(HistoryFilter.ALL) }
    val listState = rememberLazyListState()
    var targetId by rememberSaveable { mutableStateOf<String?>(null) }
    val target = entries.firstOrNull { it.entity.id == targetId }?.entity
    if (rewinding) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Rewinding timeline…") },
            text = { CircularProgressIndicator() },
            confirmButton = {}
        )
    } else if (target != null) {
        AlertDialog(
            onDismissRequest = { targetId = null },
            title = { Text("Rewind to day ${target.dayIndex}?") },
            text = {
                Text(buildString {
                    append("Keep “${target.title}” and its outcome. Remove all later events, posts, comments, replies and messages, and undo later relationship changes.")
                    if (target.relationshipsJson == null) {
                        append("\n\nThis older event uses timestamps and recorded impacts. Some activity and relationships may not be restored exactly.")
                    }
                    append("\n\nA backup will be saved first. You can restore it from Settings.")
                })
            },
            dismissButton = { TextButton(onClick = { targetId = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    onClick = { targetId = null; onRewind(target.id) },
                    enabled = regeneratingHistoryId == null,
                    modifier = Modifier.testTag("history_confirm_rewind")
                ) { Text("Rewind", color = MaterialTheme.colorScheme.error) }
            }
        )
    }

    val eventCount = remember(entries) {
        entries.count { it.entity.entryType == HistoryEntryType.EVENT.name }
    }
    val postCount = remember(entries) {
        entries.count { it.entity.entryType == HistoryEntryType.USER_POST.name }
    }

    val filtered = remember(entries, filter) {
        when (filter) {
            HistoryFilter.ALL -> entries
            HistoryFilter.EVENTS -> entries.filter { it.entity.entryType == HistoryEntryType.EVENT.name }
            HistoryFilter.POSTS -> entries.filter { it.entity.entryType == HistoryEntryType.USER_POST.name }
        }
    }

    // Entries grouped under their simulation day, newest day first.
    val grouped = remember(filtered) {
        filtered.groupBy { it.entity.dayIndex }
            .toSortedMap(compareByDescending { it })
    }
    // The real current day, not the newest *filtered* entry: with a filter
    // (or a day without entries) the newest shown entry is not "Today".
    val currentDayLabel = currentDay

    LaunchedEffect(highlightedEntryId, grouped) {
        if (!highlightedEntryId.isNullOrBlank()) {
            // Flat LazyColumn index: one sticky header per day shifts entries.
            var flatIndex = 0
            var targetIndex = -1
            for (dayEntries in grouped.values) {
                flatIndex += 1 // day header
                val position = dayEntries.indexOfFirst {
                    it.entity.id == highlightedEntryId
                }
                if (position >= 0) {
                    targetIndex = flatIndex + position
                    break
                }
                flatIndex += dayEntries.size
            }
            if (targetIndex >= 0) {
                listState.animateScrollToItem(targetIndex)
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("History & Impacts") },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("history_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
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
                if (errorMessage != null) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onDismissError) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = filter == HistoryFilter.ALL,
                        onClick = { filter = HistoryFilter.ALL },
                        label = { Text("All (${entries.size})") },
                        modifier = Modifier.testTag("history_filter_all")
                    )
                    FilterChip(
                        selected = filter == HistoryFilter.EVENTS,
                        onClick = { filter = HistoryFilter.EVENTS },
                        label = { Text("Events ($eventCount)") },
                        modifier = Modifier.testTag("history_filter_events")
                    )
                    FilterChip(
                        selected = filter == HistoryFilter.POSTS,
                        onClick = { filter = HistoryFilter.POSTS },
                        label = { Text("Posts ($postCount)") },
                        modifier = Modifier.testTag("history_filter_posts")
                    )
                }

                if (filtered.isEmpty()) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "No history recorded yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Publish a post or generate an Event from the feed to track its results, impacts, and what accounts thought.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 48.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        grouped.forEach { (day, dayEntries) ->
                            stickyHeader(key = "history_day_header_$day") {
                                DayHeader(
                                    dayIndex = day,
                                    subtitle = daySubtitle(
                                        dayIndex = day,
                                        earliestMs = dayEntries.minOf { it.entity.createdAt },
                                        currentDay = currentDayLabel
                                    ),
                                    itemCount = dayEntries.size,
                                    countLabel = "entries"
                                )
                            }
                        items(dayEntries, key = { it.entity.id }) { item ->
                            val entity = item.entity
                            val isEvent = entity.entryType == HistoryEntryType.EVENT.name
                            val isHighlighted = entity.id == highlightedEntryId
                            val formattedTime = remember(entity.createdAt) {
                                SimpleDateFormat("MMM d · h:mm a", Locale.getDefault())
                                    .format(Date(entity.createdAt))
                            }

                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    width = if (isHighlighted) 1.5.dp else 1.dp,
                                    color = if (isHighlighted) MaterialTheme.colorScheme.primary else ext.cardBorder
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("history_card_${entity.id}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    // Top badge + timestamp
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = if (isEvent) Icons.Outlined.Casino else Icons.Outlined.Forum,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = if (isEvent) {
                                                        "Universe Event"
                                                    } else {
                                                        entity.trendingTag?.let { "Post · #$it" } ?: "Your Post"
                                                    },
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.weight(1f))
                                        Text(
                                            text = formattedTime,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    Text(
                                        text = entity.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )

                                    if (entity.description.isNotBlank()) {
                                        Text(
                                            text = entity.description,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    if (isEvent && item.options.isNotEmpty()) {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                text = "Options & Your Choice",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            item.options.forEachIndexed { idx, opt ->
                                                val chosen = idx == entity.selectedOptionIndex
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (chosen) {
                                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                                    } else {
                                                        ext.subtleSurface
                                                    },
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (chosen) MaterialTheme.colorScheme.primary else ext.cardBorder
                                                    ),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        if (chosen) {
                                                            Icon(
                                                                imageVector = Icons.Outlined.CheckCircle,
                                                                contentDescription = "Chosen option",
                                                                tint = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                            Spacer(modifier = Modifier.width(6.dp))
                                                        }
                                                        Text(
                                                            text = "${idx + 1}. ${opt.title}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Result & Impact block
                                    Surface(
                                        shape = MaterialTheme.shapes.medium,
                                        color = ext.subtleSurface,
                                        border = BorderStroke(1.dp, ext.cardBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = if (isEvent) "Event Result" else "Timeline Result",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = entity.resultDescription,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            HorizontalDivider(color = ext.cardBorder)
                                            Text(
                                                text = "Impact",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = entity.impactSummary,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    // What Accounts Thought (strictly user-created characters impacted)
                                    Text(
                                        text = "What Accounts Thought",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (item.accountThoughts.isEmpty()) {
                                        Text(
                                            text = "No user-created accounts were impacted.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            item.accountThoughts.forEach { thought ->
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = ext.subtleSurface,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(10.dp),
                                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            Text(
                                                                text = thought.accountName,
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.onSurface
                                                            )
                                                            Spacer(modifier = Modifier.width(6.dp))
                                                            Text(
                                                                text = "@${thought.accountHandle}",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                modifier = Modifier.weight(1f)
                                                            )
                                                            Text(
                                                                text = thought.sentiment,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.primary
                                                            )
                                                        }
                                                        if (thought.scoreDelta != 0 || thought.newRelationshipTitle.isNotBlank()) {
                                                            FlowRow(
                                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                                            ) {
                                                                if (thought.scoreDelta != 0) {
                                                                    Surface(
                                                                        shape = RoundedCornerShape(999.dp),
                                                                        color = MaterialTheme.colorScheme.surface,
                                                                        border = BorderStroke(1.dp, ext.cardBorder)
                                                                    ) {
                                                                        Text(
                                                                            text = formatSignedScore(thought.scoreDelta),
                                                                            style = MaterialTheme.typography.labelSmall,
                                                                            fontWeight = FontWeight.SemiBold,
                                                                            color = RelationshipScoreColor(thought.scoreDelta),
                                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                                        )
                                                                    }
                                                                }
                                                                if (thought.newRelationshipTitle.isNotBlank()) {
                                                                    Surface(
                                                                        shape = RoundedCornerShape(999.dp),
                                                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                                                    ) {
                                                                        Text(
                                                                            text = thought.newRelationshipTitle,
                                                                            style = MaterialTheme.typography.labelSmall,
                                                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        Text(
                                                            text = thought.thought,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Footer Actions
                                    if (isEvent) {
                                        OutlinedButton(
                                            onClick = { targetId = entity.id },
                                            enabled = !rewinding && regeneratingHistoryId == null,
                                            modifier = Modifier.fillMaxWidth().testTag("history_rewind_${entity.id}")
                                        ) { Text("Rewind to Here") }
                                        val isRegen = regeneratingHistoryId == entity.id
                                        OutlinedButton(
                                            onClick = { onRegenerateEventResponses(entity.id) },
                                            enabled = regeneratingHistoryId == null,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("history_regen_event_${entity.id}")
                                        ) {
                                            if (isRegen) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(16.dp),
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
                                            Text(if (isRegen) "Regenerating Responses..." else "Regenerate Responses")
                                        }
                                    } else if (!entity.linkedPostId.isNullOrBlank() && entity.linkedPostId in existingPostIds) {
                                        TextButton(
                                            onClick = { onOpenPost(entity.linkedPostId) },
                                            modifier = Modifier
                                                .align(Alignment.End)
                                                .testTag("history_open_post_${entity.linkedPostId}")
                                        ) {
                                            Text("Open Post Thread")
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
