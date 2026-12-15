package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.update.AvailableUpdate
import com.example.update.UpdateVersionCommits
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Update lifecycle dialog for GitHub-release updates:
 * Available -> Downloading -> ReadyToInstall. Renders nothing for other states
 * (Checking/Idle are silent; UpToDate/Error are reported in Global Settings).
 */
@Composable
fun AppUpdateDialog(
    state: com.example.ui.AppUpdateState,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (state) {
        is com.example.ui.AppUpdateState.Available -> {
            UpdatePromptDialog(
                update = state.update,
                confirmLabel = "Download",
                onConfirm = onDownload,
                onDismiss = onDismiss,
                modifier = modifier
            )
        }
        is com.example.ui.AppUpdateState.Downloading -> {
            AlertDialog(
                onDismissRequest = { /* wait for the download to finish or fail */ },
                title = { Text("Downloading update…") },
                text = {
                    Column {
                        Text("AI Social Media ${state.update.versionName}")
                        Spacer(modifier = Modifier.height(12.dp))
                        val progress = state.progress
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("update_download_progress")
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.testTag("update_download_progress")
                            )
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {},
                modifier = modifier.testTag("update_downloading_dialog")
            )
        }
        is com.example.ui.AppUpdateState.ReadyToInstall -> {
            UpdatePromptDialog(
                update = state.update,
                confirmLabel = "Install",
                onConfirm = onInstall,
                onDismiss = onDismiss,
                bodyText = "The update has been downloaded and verified. Tap Install to open the system installer.",
                modifier = modifier
            )
        }
        else -> Unit
    }
}

@Composable
private fun UpdatePromptDialog(
    update: AvailableUpdate,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    bodyText: String? = null,
    modifier: Modifier = Modifier
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update available") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("AI Social Media ${update.versionName} is available.")
                if (!bodyText.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(bodyText)
                }
                if (update.commitsByVersion.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    UpdateCommitsList(update.commitsByVersion)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("update_confirm_button")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("update_dismiss_button")
            ) {
                Text("Later")
            }
        },
        modifier = modifier.testTag("update_prompt_dialog")
    )
}

/**
 * The commits shipped since the user's version, separated by version. Only
 * each commit's name and date are shown. Groups arrive newest-first from
 * [com.example.update.AppUpdateRepository] and are rendered in that order.
 */
@Composable
private fun UpdateCommitsList(groups: List<UpdateVersionCommits>) {
    Column(modifier = Modifier.testTag("update_commits")) {
        groups.forEachIndexed { index, group ->
            if (index > 0) {
                Spacer(modifier = Modifier.height(12.dp))
            }
            Text(
                text = "Version ${group.versionName}",
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(modifier = Modifier.height(4.dp))
            group.commits.forEach { commit ->
                val date = formatCommitDate(commit.dateEpochMs)
                Text(
                    text = if (date != null) {
                        "• ${commit.subject} — $date"
                    } else {
                        "• ${commit.subject}"
                    }
                )
            }
        }
    }
}

private fun formatCommitDate(epochMs: Long?): String? =
    epochMs?.let {
        SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(it))
    }
