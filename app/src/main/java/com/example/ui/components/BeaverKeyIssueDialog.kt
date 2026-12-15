package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Shown while a BeaverNet generation is paused on a key-usage issue.
 * "Save key & continue" persists the (possibly corrected) key and resumes the
 * exact request that was paused; cancelling stops that generation. Anything
 * already generated stays saved either way.
 */
@Composable
fun BeaverKeyIssueDialog(
    message: String,
    initialApiKey: String,
    onSaveAndContinue: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    var apiKey by remember(message, initialApiKey) { mutableStateOf(initialApiKey) }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("BeaverNet key check needed") },
        text = {
            Column {
                Text(message)
                Spacer(modifier = Modifier.height(14.dp))
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("BeaverNet API key") },
                    supportingText = {
                        Text(
                            "Re-check or reset your usage at net.beaverai.org, " +
                                "paste a key with usage left, then continue."
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.testTag("beaver_key_field")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSaveAndContinue(apiKey.trim()) },
                modifier = Modifier.testTag("beaver_key_continue_button")
            ) {
                Text("Save key & continue")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("beaver_key_cancel_button")
            ) {
                Text("Cancel generation")
            }
        },
        modifier = modifier.testTag("beaver_key_issue_dialog")
    )
}
