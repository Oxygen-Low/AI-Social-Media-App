package com.example.ui.screens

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.Check
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.local.GlobalSettings
import com.example.data.local.InternalBackupInfo
import com.example.data.local.PendingBackupRestore
import com.example.data.local.PhotoGenMode
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.ui.theme.AppThemeOption
import com.example.ui.theme.LocalAiSocialMediaColors
import com.example.ui.theme.paletteFor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlobalSettingsScreen(
    settings: GlobalSettings,
    onBack: () -> Unit,
    onSelectTheme: (AppThemeOption) -> Unit,
    onSelectPhotoGenMode: (PhotoGenMode) -> Unit,
    onToggleAutoReactions: (Boolean) -> Unit,
    onToggleProactiveDms: (Boolean) -> Unit,
    onToggleConfirmSwitchSaves: (Boolean) -> Unit,
    onToggleShowTrendingTags: (Boolean) -> Unit,
    onToggleAutoCheckForUpdates: (Boolean) -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    updateStatusLabel: String? = null,
    isCheckingForUpdate: Boolean = false,
    onBeaverNetApiKeyChange: (String) -> Unit = {},
    onHordeApiKeyChange: (String) -> Unit = {},
    onExportBackupToUri: (Uri) -> Unit = {},
    onImportBackupFileChosen: (Uri) -> Unit = {},
    onCreateBackupNow: () -> Unit = {},
    onRestoreInternalBackup: (InternalBackupInfo) -> Unit = {},
    onDeleteInternalBackup: (InternalBackupInfo) -> Unit = {},
    onConfirmRestoreBackup: () -> Unit = {},
    onCancelRestoreBackup: () -> Unit = {},
    pendingBackupRestore: PendingBackupRestore? = null,
    backupStatusLabel: String? = null,
    isBackupBusy: Boolean = false,
    internalBackups: List<InternalBackupInfo> = emptyList(),
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current

    val suggestedBackupName = remember {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        "ai-social-media-backup-$stamp.zip"
    }
    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri -> uri?.let(onExportBackupToUri) }
    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onImportBackupFileChosen) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Global Settings", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "Shared across all save slots",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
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
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Global Theme Picker
                item(key = "global_appearance") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = "Appearance",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Choose a dark or tinted theme applied across every save slot.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(14.dp))

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val darkThemes = AppThemeOption.entries.filter { it.isDark }
                                val lightThemes = AppThemeOption.entries.filter { !it.isDark }

                                darkThemes.forEach { option ->
                                    ThemeOptionTile(
                                        option = option,
                                        selected = option == settings.activeTheme,
                                        badgeText = "DARK · DEFAULT",
                                        onClick = { onSelectTheme(option) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                lightThemes.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        pair.forEach { option ->
                                            ThemeOptionTile(
                                                option = option,
                                                selected = option == settings.activeTheme,
                                                badgeText = null,
                                                onClick = { onSelectTheme(option) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        if (pair.size == 1) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // AI Simulation Settings
                item(key = "ai_simulation_settings") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = "AI Simulation",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Control how AI characters post photos and react across all worlds.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))

                            Text(
                                text = "Feed Pulse Photo Generation",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(6.dp))

                            PhotoGenMode.entries.forEach { mode ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onSelectPhotoGenMode(mode) }
                                        .padding(vertical = 6.dp)
                                        .testTag("photo_mode_${mode.name.lowercase()}"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = settings.photoGenMode == mode,
                                        onClick = { onSelectPhotoGenMode(mode) }
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = mode.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = mode.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 10.dp),
                                color = ext.cardBorder
                            )

                            SettingsSwitchRow(
                                title = "AI Reactions on Your Posts",
                                subtitle = "AI characters automatically like and reply when you post",
                                checked = settings.autoReactionsEnabled,
                                testTag = "toggle_auto_reactions",
                                onCheckedChange = onToggleAutoReactions
                            )

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 10.dp),
                                color = ext.cardBorder
                            )

                            SettingsSwitchRow(
                                title = "Proactive Account DMs",
                                subtitle = "Custom accounts randomly message you first based on relationships, bios, descriptions, and recent actions",
                                checked = settings.proactiveDmsEnabled,
                                testTag = "toggle_proactive_dms",
                                onCheckedChange = onToggleProactiveDms
                            )
                        }
                    }
                }

                // Feed & Save Slot Preferences
                item(key = "feed_and_save_prefs") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = "Feed & Save Behavior",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            SettingsSwitchRow(
                                title = "Show Trending Tags",
                                subtitle = "Display #topic chips and tag filters on the Feed",
                                checked = settings.showTrendingTags,
                                testTag = "toggle_trending_tags",
                                onCheckedChange = onToggleShowTrendingTags
                            )

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 10.dp),
                                color = ext.cardBorder
                            )

                            SettingsSwitchRow(
                                title = "Prompt Before Switching Saves",
                                subtitle = "Confirm before loading another slot (progress auto-saves after every action)",
                                checked = settings.confirmBeforeSwitchingSaves,
                                testTag = "toggle_confirm_switch_saves",
                                onCheckedChange = onToggleConfirmSwitchSaves
                            )
                        }
                    }
                }

                // App updates (GitHub Releases auto-updater)
                item(key = "app_updates") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = "App Updates",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "AI Social Media ${com.example.BuildConfig.VERSION_NAME} · " +
                                    "checks GitHub Releases for a newer signed build",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))

                            SettingsSwitchRow(
                                title = "Check for Updates on Launch",
                                subtitle = "Quietly check GitHub Releases when the app starts",
                                checked = settings.autoCheckForUpdates,
                                testTag = "toggle_auto_check_updates",
                                onCheckedChange = onToggleAutoCheckForUpdates
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = onCheckForUpdates,
                                enabled = !isCheckingForUpdate,
                                modifier = Modifier.testTag("check_updates_button")
                            ) {
                                Text(if (isCheckingForUpdate) "Checking…" else "Check for Updates")
                            }

                            if (!updateStatusLabel.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = updateStatusLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("update_status_label")
                                )
                            }
                        }
                    }
                }

                // Backup & restore: portable zip exports + on-device safety backups
                item(key = "backup_and_data") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = "Backup & Data",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "App updates migrate your saves in place, and a full " +
                                    "backup is kept on this device every time a save slot " +
                                    "saves, and before updates and restores. Export a file to " +
                                    "keep a copy anywhere — it includes all save slots, " +
                                    "settings, API keys and photos, so keep it private.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))

                            val latestBackup = internalBackups.firstOrNull()
                            if (latestBackup != null) {
                                val whenText = remember(latestBackup.createdAtEpochMs) {
                                    DateFormat.getDateTimeInstance(
                                        DateFormat.MEDIUM, DateFormat.SHORT
                                    ).format(Date(latestBackup.createdAtEpochMs))
                                }
                                val sizeText = remember(latestBackup.sizeBytes) {
                                    formatBackupSizeLabel(latestBackup.sizeBytes)
                                }
                                Text(
                                    text = "Latest backup: $whenText · $sizeText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("backup_internal_info")
                                )
                            } else {
                                Text(
                                    text = "No backups on this device yet — one is made " +
                                        "automatically every time a save slot saves, before " +
                                        "updates and restores, and weekly while you play.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("backup_internal_info")
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { exportBackupLauncher.launch(suggestedBackupName) },
                                    enabled = !isBackupBusy,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("export_backup_button")
                                ) {
                                    Text("Export backup file…")
                                }
                                OutlinedButton(
                                    onClick = {
                                        importBackupLauncher.launch(
                                            arrayOf("application/zip", "application/octet-stream", "*/*")
                                        )
                                    },
                                    enabled = !isBackupBusy,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("restore_backup_button")
                                ) {
                                    Text("Restore from file…")
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            TextButton(
                                onClick = onCreateBackupNow,
                                enabled = !isBackupBusy,
                                modifier = Modifier.testTag("create_backup_now_button")
                            ) {
                                Text("Back up now")
                            }

                            if (internalBackups.isNotEmpty()) {
                                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = ext.cardBorder)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "Backup manager",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    val totalBytes = remember(internalBackups) {
                                        internalBackups.sumOf { it.sizeBytes }
                                    }
                                    Text(
                                        text = "${internalBackups.size} of " +
                                            "${com.example.data.local.MAX_INTERNAL_BACKUPS} on this device · " +
                                            formatBackupSizeLabel(totalBytes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("backup_manager_summary")
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Column(
                                    modifier = Modifier
                                        .heightIn(max = 360.dp)
                                        .verticalScroll(rememberScrollState())
                                        .testTag("backup_list")
                                ) {
                                    internalBackups.forEachIndexed { index, info ->
                                        BackupManagerRow(
                                            info = info,
                                            enabled = !isBackupBusy,
                                            onRestore = { onRestoreInternalBackup(info) },
                                            onDelete = { onDeleteInternalBackup(info) }
                                        )
                                        if (index < internalBackups.lastIndex) {
                                            HorizontalDivider(color = ext.cardBorder)
                                        }
                                    }
                                }
                            }

                            if (isBackupBusy) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Working — packing your saves and photos…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("backup_busy_label")
                                )
                            }

                            if (!backupStatusLabel.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = backupStatusLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("backup_status_label")
                                )
                            }
                        }
                    }
                }

                // Provider API keys (BeaverNet text = required, AI Horde images = optional)
                item(key = "api_keys") {
                    // Seeded once, NOT keyed on the persisted value: writes are
                    // async, so a lagging DataStore echo would recreate the
                    // field mid-typing and discard newer characters (or store
                    // a hybrid key from queued writes).
                    var beaverKey by rememberSaveable { mutableStateOf(settings.beaverNetApiKey) }
                    var hordeKey by rememberSaveable { mutableStateOf(settings.hordeApiKey) }
                    var beaverFocused by remember { mutableStateOf(false) }
                    var hordeFocused by remember { mutableStateOf(false) }
                    // External changes (e.g. a backup restore) apply only while
                    // the field isn't being edited.
                    LaunchedEffect(settings.beaverNetApiKey) {
                        if (!beaverFocused) beaverKey = settings.beaverNetApiKey
                    }
                    LaunchedEffect(settings.hordeApiKey) {
                        if (!hordeFocused) hordeKey = settings.hordeApiKey
                    }
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = "API Keys",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Stored only on this device. Text generation runs on BeaverNet; images run on AI Horde.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(14.dp))

                            OutlinedTextField(
                                value = beaverKey,
                                onValueChange = { value ->
                                    beaverKey = value
                                    onBeaverNetApiKeyChange(value)
                                },
                                label = { Text("BeaverNet API key (required)") },
                                supportingText = {
                                    Text(
                                        "Get or reset a key at net.beaverai.org. If its usage runs out, " +
                                            "generation pauses and asks you to re-check it here."
                                    )
                                },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { beaverFocused = it.isFocused }
                                    .testTag("beaver_api_key_field")
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            OutlinedTextField(
                                value = hordeKey,
                                onValueChange = { value ->
                                    hordeKey = value
                                    onHordeApiKeyChange(value)
                                },
                                label = { Text("AI Horde API key (optional)") },
                                supportingText = {
                                    Text(
                                        "For image generation. Leave blank to use the anonymous " +
                                            "queue, which is much slower."
                                    )
                                },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { hordeFocused = it.isFocused }
                                    .testTag("horde_api_key_field")
                            )
                        }
                    }
                }
            }
        }
    }

    pendingBackupRestore?.let { pending ->
        val manifest = pending.manifest
        val whenText = remember(manifest.createdAtEpochMs) {
            if (manifest.createdAtEpochMs > 0L) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(manifest.createdAtEpochMs))
            } else {
                "an earlier backup"
            }
        }
        val versionText = manifest.appVersionName.takeIf { it.isNotBlank() }
            ?.let { " (app version $it)" }.orEmpty()
        AlertDialog(
            // Back/outside-tap must not cancel while the restore is running:
            // the cancel path deletes the pending zip the restore is reading.
            onDismissRequest = { if (!isBackupBusy) onCancelRestoreBackup() },
            title = { Text("Restore this backup?") },
            text = {
                Text(
                    "Made $whenText$versionText.\n\n" +
                        "${manifest.saveSlotCount} save slots · ${manifest.characterCount} accounts · " +
                        "${manifest.postCount} posts · ${manifest.messageCount} messages · " +
                        "${manifest.mediaFileCount} photos.\n\n" +
                        "This replaces your current saves, settings and photos. A safety backup " +
                        "of your current data is taken first, so this can be undone."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirmRestoreBackup,
                    enabled = !isBackupBusy,
                    modifier = Modifier.testTag("confirm_restore_backup_button")
                ) {
                    Text("Restore backup")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onCancelRestoreBackup,
                    enabled = !isBackupBusy,
                    modifier = Modifier.testTag("cancel_restore_backup_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun BackupManagerRow(
    info: InternalBackupInfo,
    enabled: Boolean,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    val whenText = remember(info.createdAtEpochMs) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(info.createdAtEpochMs))
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(vertical = 8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = backupReasonLabel(info.reason),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "$whenText · ${formatBackupSizeLabel(info.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(
            onClick = onRestore,
            enabled = enabled,
            modifier = Modifier.testTag("restore_backup_${info.reason}_${info.createdAtEpochMs}")
        ) {
            Text("Restore")
        }
        IconButton(
            onClick = onDelete,
            enabled = enabled,
            modifier = Modifier.testTag("delete_backup_${info.reason}_${info.createdAtEpochMs}")
        ) {
            Icon(
                imageVector = Icons.Outlined.Delete,
                contentDescription = "Delete backup"
            )
        }
    }
}

private fun backupReasonLabel(reason: String): String = when (reason) {
    "slot-save" -> "Save slot saved"
    "pre-update" -> "Before app update"
    "pre-restore" -> "Before restore"
    "pre-reset" -> "Before timeline reset"
    "auto" -> "Automatic weekly"
    "manual" -> "Manual backup"
    "" -> "Backup"
    else -> reason.replace('-', ' ').replaceFirstChar { it.uppercase() }
}

private fun formatBackupSizeLabel(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun ThemeOptionTile(
    option: AppThemeOption,
    selected: Boolean,
    badgeText: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current
    val palette = paletteFor(option)

    Surface(
        modifier = modifier
            .testTag("global_theme_${option.name.lowercase()}")
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else ext.subtleSurface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else ext.cardBorder
        )
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(palette.extended.swatchCanvas)
                    .border(1.5.dp, palette.extended.cardBorder, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(palette.extended.swatchPrimary)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = option.displayName,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!badgeText.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = ext.aiBadgeBg
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = ext.aiBadgeText,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = option.tagline,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selected theme",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
