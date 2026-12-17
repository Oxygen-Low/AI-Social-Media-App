package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.UserProfileEntity
import com.example.ui.PostWithDetails
import com.example.ui.components.CollapsibleLoreCard
import com.example.ui.components.UriSaver
import com.example.ui.components.AiSocialMediaAvatar
import com.example.ui.components.SocialPostCard
import com.example.ui.theme.AppThemeOption
import com.example.ui.theme.LocalAiSocialMediaColors
import com.example.ui.theme.paletteFor

@Composable
fun ProfileScreen(
    userProfile: UserProfileEntity?,
    userPosts: List<PostWithDetails>,
    historyCount: Int,
    latestHistorySummary: String?,
    activeTheme: AppThemeOption,
    onOpenHistory: () -> Unit,
    onOpenGlobalSettings: () -> Unit,
    onSaveProfile: (name: String, username: String, bio: String, loreDescription: String, pickedUri: Uri?, existingPath: String?) -> Unit,
    onOpenPost: (String) -> Unit,
    onLikePost: (String) -> Unit,
    onRepost: (String) -> Unit,
    onDeletePost: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current
    var showEditSheet by rememberSaveable { mutableStateOf(false) }

    val totalLikes = remember(userPosts) { userPosts.sumOf { it.post.likeCount } }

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
                    .widthIn(max = 640.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "profile_header") {
                    Text(
                        text = "Profile",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                item(key = "user_card") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AiSocialMediaAvatar(
                                    name = userProfile?.name ?: "You",
                                    avatarPath = userProfile?.avatarPath,
                                    size = 72.dp
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = userProfile?.name ?: "Alex Rivera",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "@${userProfile?.username ?: "alex.rivera"}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "${userPosts.size} posts · $totalLikes likes received",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = userProfile?.bio?.ifBlank { "Tap Edit Profile to add a bio." }
                                    ?: "",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            Spacer(modifier = Modifier.height(14.dp))
                            OutlinedButton(
                                onClick = { showEditSheet = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("edit_user_profile_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Edit Profile (Name, Bio, Description)")
                            }
                        }
                    }
                }

                item(key = "user_lore_card") {
                    CollapsibleLoreCard(
                        loreDescription = userProfile?.loreDescription.orEmpty(),
                        subjectName = userProfile?.name ?: "You",
                        onEditClick = { showEditSheet = true },
                        testTagPrefix = "user_lore"
                    )
                }

                item(key = "history_shortcut") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_open_history")
                            .clickable(onClick = onOpenHistory)
                    ) {
                        Row(
                            modifier = Modifier.padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.History,
                                    contentDescription = "History and Impacts",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "History & Impacts",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (historyCount == 0) {
                                        "View post impacts, event results & what accounts thought"
                                    } else {
                                        "$historyCount recorded · ${latestHistorySummary?.take(72) ?: "Tap to view timeline"}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2
                                )
                            }
                        }
                    }
                }

                item(key = "global_settings_shortcut") {
                    val palette = paletteFor(activeTheme)
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ext.cardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_open_global_settings")
                            .clickable(onClick = onOpenGlobalSettings)
                    ) {
                        Row(
                            modifier = Modifier.padding(18.dp),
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
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(palette.extended.swatchPrimary)
                                )
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Global Settings & Appearance",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Active theme: ${activeTheme.displayName} (applies to all save slots)",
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

                item(key = "my_posts_header") {
                    Text(
                        text = "Your Posts",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                if (userPosts.isEmpty()) {
                    item(key = "no_user_posts") {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, ext.cardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "You haven't posted yet. Tap the compose button on Feed and watch the AI cast react!",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(18.dp)
                            )
                        }
                    }
                } else {
                    items(userPosts, key = { it.post.id }) { item ->
                        SocialPostCard(
                            item = item,
                            onCardClick = { onOpenPost(item.post.id) },
                            onAuthorClick = {},
                            onLikeClick = { onLikePost(item.post.id) },
                            onRepostClick = { onRepost(item.post.id) },
                            onRetryImageClick = {},
                            onDeleteClick = { onDeletePost(item.post.id) }
                        )
                    }
                }
            }
        }
    }

    if (showEditSheet) {
        UserProfileEditorSheet(
            userProfile = userProfile,
            onDismiss = { showEditSheet = false },
            onSave = { name, username, bio, loreDescription, pickedUri, existingPath ->
                onSaveProfile(name, username, bio, loreDescription, pickedUri, existingPath)
                showEditSheet = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UserProfileEditorSheet(
    userProfile: UserProfileEntity?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, Uri?, String?) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(userProfile?.name ?: "") }
    var username by rememberSaveable { mutableStateOf(userProfile?.username ?: "") }
    var bio by rememberSaveable { mutableStateOf(userProfile?.bio ?: "") }
    var loreDescription by rememberSaveable { mutableStateOf(userProfile?.loreDescription ?: "") }
    // Saveable: a rotation must not drop the picked avatar while text survives.
    var pickedUri by rememberSaveable(stateSaver = UriSaver) { mutableStateOf<Uri?>(null) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) pickedUri = uri
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "Edit Your Profile",
                style = MaterialTheme.typography.headlineSmall
            )
            Spacer(modifier = Modifier.height(14.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                AiSocialMediaAvatar(
                    name = name.ifBlank { "You" },
                    avatarPath = pickedUri?.toString() ?: userProfile?.avatarPath,
                    size = 64.dp
                )
                Spacer(modifier = Modifier.width(14.dp))
                OutlinedButton(
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier.testTag("user_pick_avatar_button")
                ) {
                    Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Change Avatar")
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Display Name") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("user_name_input")
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Username") },
                prefix = { Text("@") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("user_username_input")
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = bio,
                onValueChange = { bio = it },
                label = { Text("Bio (Public profile line)") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("user_bio_input")
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = loreDescription,
                onValueChange = { loreDescription = it },
                label = { Text("Description (Backstory, Abilities, Appearance)") },
                placeholder = {
                    Text("e.g. ${name.ifBlank { "Alex" }} started in [place]. Abilities: ... Appearance: ...")
                },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("user_lore_input")
            )
            Spacer(modifier = Modifier.height(18.dp))
            Button(
                onClick = { onSave(name, username, bio, loreDescription, pickedUri, userProfile?.avatarPath) },
                enabled = name.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("save_user_profile_button")
            ) {
                Text("Save Profile")
            }
        }
    }
}

@Composable
fun OnboardingProfileDialog(
    initialProfile: UserProfileEntity?,
    onComplete: (name: String, username: String, bio: String, loreDescription: String) -> Unit,
    onSkip: () -> Unit
) {
    var name by rememberSaveable { mutableStateOf(initialProfile?.name ?: "Alex Rivera") }
    var username by rememberSaveable { mutableStateOf(initialProfile?.username ?: "alex.rivera") }
    var bio by rememberSaveable {
        mutableStateOf(initialProfile?.bio ?: "Collecting quiet mornings, good playlists, and candid moments.")
    }
    var loreDescription by rememberSaveable { mutableStateOf(initialProfile?.loreDescription ?: "") }

    AlertDialog(
        onDismissRequest = onSkip,
        title = { Text("Welcome to AI Social Media") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Set up your offline profile so the AI cast knows who they're talking to.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_name_input")
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    prefix = { Text("@") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_username_input")
                )
                OutlinedTextField(
                    value = bio,
                    onValueChange = { bio = it },
                    label = { Text("Bio (Public profile line)") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_bio_input")
                )
                OutlinedTextField(
                    value = loreDescription,
                    onValueChange = { loreDescription = it },
                    label = { Text("Description (Optional lore)") },
                    placeholder = {
                        Text("Backstory, abilities, appearance (e.g. ${name.ifBlank { "Alex" }} started in...)")
                    },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_lore_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onComplete(name, username, bio, loreDescription) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("onboarding_continue_button")
            ) {
                Text("Start Exploring")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onSkip,
                modifier = Modifier.testTag("onboarding_skip_button")
            ) {
                Text("Skip")
            }
        }
    )
}
