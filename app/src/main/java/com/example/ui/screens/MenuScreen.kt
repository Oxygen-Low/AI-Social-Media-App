package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkAdded
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.NewSlotMode
import com.example.data.local.DEFAULT_UNIVERSE_DESCRIPTION
import com.example.data.local.SaveSlotEntity
import com.example.data.local.UserProfileEntity
import com.example.ui.components.AiSocialMediaAvatar
import com.example.ui.components.UniverseDescriptionDialog
import com.example.ui.components.relativeTimeLabel
import com.example.ui.theme.AppThemeOption
import com.example.ui.theme.LocalAiSocialMediaColors
import com.example.ui.theme.paletteFor
import kotlinx.coroutines.delay

@Composable
fun MenuScreen(
    userProfile: UserProfileEntity?,
    characterCount: Int,
    customCharacterCount: Int,
    postCount: Int,
    messageCount: Int,
    isResettingTimeline: Boolean,
    activeTheme: AppThemeOption,
    confirmBeforeSwitchingSaves: Boolean,
    saveSlots: List<SaveSlotEntity>,
    activeSlotId: String?,
    statusMessage: String?,
    onClearStatusMessage: () -> Unit,
    onResumeFeed: () -> Unit,
    onOpenGlobalSettings: () -> Unit,
    onUpdateUniverseDescription: (String) -> Unit,
    onSaveToSlot: (slotId: String) -> Unit,
    onLoadSlot: (slotId: String, saveCurrentFirst: Boolean) -> Unit,
    onStartFreshInSlot: (slotId: String, title: String, notes: String, universeDescription: String, mode: NewSlotMode) -> Unit,
    onCreateNewSlot: (title: String, notes: String, universeDescription: String, mode: NewSlotMode) -> Unit,
    onImport: () -> Unit = {},
    onRenameSlot: (slotId: String, newTitle: String, newNotes: String) -> Unit,
    onDuplicateSlot: (slotId: String) -> Unit,
    onDeleteOrClearSlot: (slotId: String) -> Unit,
    onResetTimeline: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current
    val activeSlot = remember(saveSlots, activeSlotId) {
        saveSlots.find { it.id == activeSlotId }
    }
    val globalPalette = paletteFor(activeTheme)

    var showNewSlotDialogForId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreateSlotDialog by rememberSaveable { mutableStateOf(false) }
    var showUniverseDialog by rememberSaveable { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<SaveSlotEntity?>(null) }
    var loadTarget by remember { mutableStateOf<SaveSlotEntity?>(null) }
    var overwriteTarget by remember { mutableStateOf<SaveSlotEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<SaveSlotEntity?>(null) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(statusMessage) {
        if (!statusMessage.isNullOrBlank()) {
            delay(2800L)
            onClearStatusMessage()
        }
    }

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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 14.dp,
                    bottom = 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "menu_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "AI Social Media",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Select a save slot or start a new timeline",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, ext.cardBorder),
                            modifier = Modifier
                                .testTag("menu_global_settings_button")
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
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Settings",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                item(key = "status_banner") {
                    AnimatedVisibility(visible = !statusMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = statusMessage.orEmpty(),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }

                // Active World Hero Card
                item(key = "active_session_card") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = ext.aiBadgeBg
                            ) {
                                Text(
                                    text = if (activeSlot != null) {
                                        "ACTIVE SAVE · SLOT ${activeSlot.slotNumber}"
                                    } else {
                                        "ACTIVE SESSION · UNSAVED"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ext.aiBadgeText,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AiSocialMediaAvatar(
                                    name = userProfile?.name ?: "User",
                                    avatarPath = userProfile?.avatarPath,
                                    size = 52.dp
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = activeSlot?.title ?: "Active Timeline",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${userProfile?.name ?: "Alex"} (@${userProfile?.username ?: "alex"})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "$characterCount AI cast · $postCount posts · $messageCount DMs",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = ext.subtleSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("menu_edit_universe_button")
                                    .clickable { showUniverseDialog = true }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Public,
                                        contentDescription = "Universe Description",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Universe Description",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = userProfile?.universeDescription?.takeIf { it.isNotBlank() }
                                                ?: DEFAULT_UNIVERSE_DESCRIPTION,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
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

                            Spacer(modifier = Modifier.height(14.dp))

                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = onResumeFeed,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("menu_continue_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Continue")
                                }

                                OutlinedButton(
                                    onClick = {
                                        if (activeSlot != null) {
                                            onSaveToSlot(activeSlot.id)
                                        } else {
                                            val firstEmpty = saveSlots.firstOrNull { it.isEmpty }
                                            if (firstEmpty != null) {
                                                onSaveToSlot(firstEmpty.id)
                                            } else {
                                                showCreateSlotDialog = true
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("menu_quick_save_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Save,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Save Now")
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            OutlinedButton(
                                onClick = { showResetDialog = true },
                                enabled = !isResettingTimeline,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("menu_reset_timeline_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isResettingTimeline) "Resetting…" else "Reset Timeline")
                            }
                        }
                    }
                }

                // Save Slots Header
                item(key = "slots_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Save Slots",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Each slot keeps its own characters, feed & DMs offline",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilledTonalButton(
                            onClick = { showCreateSlotDialog = true },
                            modifier = Modifier.testTag("new_save_slot_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = "New slot",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("New Slot")
                        }
                    }
                }

                item {
                    FilledTonalButton(onClick = onImport) { Text("Import from Oxygen Low’s Software") }
                }
                items(saveSlots, key = { it.id }) { slot ->
                    val isActive = slot.id == activeSlotId
                    SaveSlotCard(
                        slot = slot,
                        isActive = isActive,
                        onLoadOrContinueClick = {
                            if (isActive) {
                                onResumeFeed()
                            } else if (confirmBeforeSwitchingSaves && activeSlotId != null) {
                                loadTarget = slot
                            } else {
                                onLoadSlot(slot.id, false)
                            }
                        },
                        onSaveHereClick = {
                            if (!slot.isEmpty && !isActive) {
                                overwriteTarget = slot
                            } else {
                                onSaveToSlot(slot.id)
                            }
                        },
                        onStartFreshClick = { showNewSlotDialogForId = slot.id },
                        onRenameClick = { renameTarget = slot },
                        onDuplicateClick = { onDuplicateSlot(slot.id) },
                        onDeleteClick = { deleteTarget = slot }
                    )
                }

                // Global Settings Card
                item(key = "global_settings_card") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("menu_settings_card")
                            .clickable(onClick = onOpenGlobalSettings)
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(globalPalette.extended.swatchCanvas)
                                    .border(1.dp, globalPalette.extended.cardBorder, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(globalPalette.extended.swatchPrimary)
                                )
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Global Settings",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Theme: ${activeTheme.displayName} · Photo gen & feed options",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = "Open Global Settings",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateSlotDialog) {
        NewSlotDialog(
            dialogTitle = "Create New Save Slot",
            onImport = {
                showCreateSlotDialog = false
                onImport()
            },
            defaultTitle = "Timeline ${(saveSlots.maxOfOrNull { it.slotNumber } ?: 0) + 1}",
            defaultUniverse = userProfile?.universeDescription ?: DEFAULT_UNIVERSE_DESCRIPTION,
            onDismiss = { showCreateSlotDialog = false },
            onConfirm = { title, notes, universe, mode ->
                showCreateSlotDialog = false
                onCreateNewSlot(title, notes, universe, mode)
            }
        )
    }

    val targetEmptySlotId = showNewSlotDialogForId
    if (targetEmptySlotId != null) {
        val targetSlot = saveSlots.find { it.id == targetEmptySlotId }
        NewSlotDialog(
            dialogTitle = "New World in Slot ${targetSlot?.slotNumber ?: ""}",
            defaultTitle = "Timeline ${targetSlot?.slotNumber ?: 2}",
            defaultUniverse = userProfile?.universeDescription ?: DEFAULT_UNIVERSE_DESCRIPTION,
            onDismiss = { showNewSlotDialogForId = null },
            onConfirm = { title, notes, universe, mode ->
                showNewSlotDialogForId = null
                onStartFreshInSlot(targetEmptySlotId, title, notes, universe, mode)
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

    renameTarget?.let { target ->
        RenameSlotDialog(
            slot = target,
            onDismiss = { renameTarget = null },
            onConfirm = { newTitle, newNotes ->
                renameTarget = null
                onRenameSlot(target.id, newTitle, newNotes)
            }
        )
    }

    loadTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { loadTarget = null },
            title = { Text("Load ${target.title}?") },
            text = {
                Text(
                    "Your progress already auto-saves to your active slot after every action, " +
                        "so switching to ${target.title} won't lose anything. " +
                        "Save & Load also creates a backup; Load Only just switches.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        loadTarget = null
                        onLoadSlot(target.id, true)
                    },
                    modifier = Modifier.testTag("confirm_save_and_load")
                ) {
                    Text("Save & Load")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { loadTarget = null }) {
                        Text("Cancel")
                    }
                    OutlinedButton(
                        onClick = {
                            loadTarget = null
                            onLoadSlot(target.id, false)
                        },
                        modifier = Modifier.testTag("confirm_load_without_saving")
                    ) {
                        Text("Load Only")
                    }
                }
            }
        )
    }

    overwriteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { overwriteTarget = null },
            title = { Text("Overwrite ${target.title}?") },
            text = {
                Text(
                    "This will replace Slot ${target.slotNumber}'s saved characters, posts, and messages with your current timeline.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        overwriteTarget = null
                        onSaveToSlot(target.id)
                    },
                    modifier = Modifier.testTag("confirm_overwrite_slot")
                ) {
                    Text("Overwrite")
                }
            },
            dismissButton = {
                TextButton(onClick = { overwriteTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    deleteTarget?.let { target ->
        val isBaseReset = saveSlots.size <= 3 && target.slotNumber <= 3
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(if (isBaseReset) "Clear ${target.title}?" else "Delete ${target.title}?") },
            text = {
                Text(
                    if (isBaseReset) {
                        "Clears this slot back to an empty save slot. Your currently open timeline stays intact until you load another slot."
                    } else {
                        "Permanently removes this save slot from offline storage."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        deleteTarget = null
                        onDeleteOrClearSlot(target.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_slot")
                ) {
                    Text(if (isBaseReset) "Clear Slot" else "Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showResetDialog) {
        val timelineName = activeSlot?.title ?: "this timeline"
        val keptLabel = if (customCharacterCount == 1) {
            "your 1 custom character"
        } else {
            "your $customCharacterCount custom characters"
        }
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset $timelineName?") },
            text = {
                Text(
                    "This starts this timeline over: all posts, comments, DMs, " +
                        "events and history are cleared, starter and AI-generated " +
                        "accounts are removed, and every relationship resets to " +
                        "\"New Acquaintance\".\n\n" +
                        "Kept: your profile (@${userProfile?.username ?: "you"}), " +
                        "your universe description, and $keptLabel. Other save " +
                        "slots are untouched.\n\n" +
                        "A safety backup is taken first, so this can be undone " +
                        "from Settings → Backup & Data."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetDialog = false
                        onResetTimeline()
                    },
                    enabled = !isResettingTimeline,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_reset_timeline_button")
                ) {
                    Text("Reset Timeline")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SaveSlotCard(
    slot: SaveSlotEntity,
    isActive: Boolean,
    onLoadOrContinueClick: () -> Unit,
    onSaveHereClick: () -> Unit,
    onStartFreshClick: () -> Unit,
    onRenameClick: () -> Unit,
    onDuplicateClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val ext = LocalAiSocialMediaColors.current

    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (slot.isEmpty) ext.subtleSurface else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary else ext.cardBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("save_slot_card_${slot.id}")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isActive) MaterialTheme.colorScheme.primary else ext.subtleSurface
                ) {
                    Text(
                        text = if (isActive) "SLOT ${slot.slotNumber} · ACTIVE" else "SLOT ${slot.slotNumber}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isActive) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                if (!slot.isEmpty) {
                    Text(
                        text = "Saved ${relativeTimeLabel(slot.updatedAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = "Empty Slot",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (slot.isEmpty) {
                Text(
                    text = slot.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Save your current timeline here, or start a brand new universe.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onSaveHereClick,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("slot_save_here_${slot.id}")
                    ) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Here")
                    }
                    FilledTonalButton(
                        onClick = onStartFreshClick,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("slot_new_world_${slot.id}")
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("New World")
                    }
                }
            } else {
                Text(
                    text = slot.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (slot.notes.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = slot.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (slot.universeDescription.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = slot.universeDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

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
                            name = slot.previewUserName.ifBlank { "User" },
                            avatarPath = slot.previewUserAvatarPath,
                            size = 34.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${slot.previewUserName} (@${slot.previewUserUsername})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${slot.characterCount} cast · ${slot.postCount} posts · ${slot.messageCount} DMs",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilledTonalButton(
                        onClick = onLoadOrContinueClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("slot_load_${slot.id}")
                    ) {
                        Icon(
                            imageVector = if (isActive) Icons.Outlined.PlayArrow else Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(if (isActive) "Continue" else "Load")
                    }

                    OutlinedButton(
                        onClick = onSaveHereClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("slot_save_here_${slot.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BookmarkAdded,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Save")
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    IconButton(
                        onClick = onRenameClick,
                        modifier = Modifier.testTag("slot_rename_${slot.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Rename slot",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = onDuplicateClick,
                        modifier = Modifier.testTag("slot_duplicate_${slot.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "Duplicate slot",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = onDeleteClick,
                        modifier = Modifier.testTag("slot_delete_${slot.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Clear or delete slot",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NewSlotDialog(
    dialogTitle: String,
    onImport: (() -> Unit)? = null,
    defaultTitle: String,
    defaultUniverse: String,
    onDismiss: () -> Unit,
    onConfirm: (title: String, notes: String, universeDescription: String, mode: NewSlotMode) -> Unit
) {
    var title by rememberSaveable { mutableStateOf(defaultTitle) }
    var notes by rememberSaveable { mutableStateOf("") }
    var universeDescription by rememberSaveable { mutableStateOf(defaultUniverse) }
    var selectedMode by rememberSaveable { mutableStateOf(NewSlotMode.FRESH_STARTER) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dialogTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (onImport != null) {
                    FilledTonalButton(onClick = onImport) { Text("Import from Oxygen Low’s Software") }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Save Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_slot_title_input")
                )
                OutlinedTextField(
                    value = universeDescription,
                    onValueChange = { universeDescription = it },
                    label = { Text("Universe Description") },
                    placeholder = { Text("Describe the setting, vibe, or rules for the AI...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_slot_universe_input")
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Optional Note") },
                    placeholder = { Text("e.g. Main run, AU branch") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_slot_notes_input")
                )

                Text(
                    text = "Starting World",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )

                ModeRadioRow(
                    selected = selectedMode == NewSlotMode.FRESH_STARTER,
                    title = "Fresh Starter Cast",
                    subtitle = "Reset feed & DMs with the 4 starter AI characters",
                    testTag = "mode_fresh_starter",
                    onClick = { selectedMode = NewSlotMode.FRESH_STARTER }
                )
                ModeRadioRow(
                    selected = selectedMode == NewSlotMode.BLANK_SLATE,
                    title = "Blank Universe",
                    subtitle = "Start empty with 0 manual cast; AI builds from your universe",
                    testTag = "mode_blank_slate",
                    onClick = { selectedMode = NewSlotMode.BLANK_SLATE }
                )
                ModeRadioRow(
                    selected = selectedMode == NewSlotMode.CLONE_CURRENT,
                    title = "Snapshot Current Timeline",
                    subtitle = "Save a branch of your current characters & posts",
                    testTag = "mode_clone_current",
                    onClick = { selectedMode = NewSlotMode.CLONE_CURRENT }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title, notes, universeDescription, selectedMode) },
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("confirm_create_slot_button")
            ) {
                Text("Create & Open")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ModeRadioRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(modifier = Modifier.width(6.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.labelLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RenameSlotDialog(
    slot: SaveSlotEntity,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var title by rememberSaveable(slot.id) { mutableStateOf(slot.title) }
    var notes by rememberSaveable(slot.id) { mutableStateOf(slot.notes) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename Slot ${slot.slotNumber}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Save Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_slot_title_input")
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Description / Note") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_slot_notes_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title, notes) },
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("confirm_rename_slot_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
