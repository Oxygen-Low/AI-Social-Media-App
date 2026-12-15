package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AiCharacterEntity
import com.example.ui.theme.LocalAiSocialMediaColors

data class MentionToken(
    val startIndex: Int,
    val endIndex: Int,
    val query: String
)

private val MENTION_HIGHLIGHT_REGEX = Regex("(?<=^|\\s|[(\\[\"'])@([a-zA-Z0-9._]+)")

fun extractActiveMentionQuery(value: TextFieldValue): MentionToken? {
    val sel = value.selection
    if (!sel.collapsed) return null
    val cursor = sel.start.coerceIn(0, value.text.length)
    val text = value.text

    var idx = cursor - 1
    while (idx >= 0 && !text[idx].isWhitespace()) {
        if (text[idx] == '@') {
            val precededCleanly = idx == 0 || text[idx - 1].isWhitespace() || text[idx - 1] in listOf('(', '[', '"', '\'')
            if (!precededCleanly) return null
            val query = text.substring(idx + 1, cursor)
            if (query.contains('@')) return null
            return MentionToken(
                startIndex = idx,
                endIndex = cursor,
                query = query
            )
        }
        idx--
    }
    return null
}

fun insertMentionIntoValue(
    value: TextFieldValue,
    token: MentionToken,
    username: String
): TextFieldValue {
    val cleanHandle = username.trim().removePrefix("@")
    val before = value.text.substring(0, token.startIndex)
    val after = value.text.substring(token.endIndex)
    val needsTrailingSpace = after.isEmpty() || !after.first().isWhitespace()
    val insertion = if (needsTrailingSpace) "@$cleanHandle " else "@$cleanHandle"
    val newText = before + insertion + after
    val cursorPos = before.length + insertion.length + if (!needsTrailingSpace && after.isNotEmpty()) 1 else 0
    return TextFieldValue(
        text = newText,
        selection = TextRange(cursorPos.coerceIn(0, newText.length))
    )
}

fun buildReplyMentionValue(
    current: TextFieldValue,
    targetUsername: String
): TextFieldValue {
    val cleanHandle = targetUsername.trim().removePrefix("@")
    if (cleanHandle.isBlank()) return current
    val mention = "@$cleanHandle"
    val trimmed = current.text.trim()

    if (trimmed.isEmpty()) {
        val text = "$mention "
        return TextFieldValue(text = text, selection = TextRange(text.length))
    }

    // If user only had another single @handle queued up with no body yet, swap it cleanly.
    if (Regex("^@[a-zA-Z0-9._]+$").matches(trimmed)) {
        val text = "$mention "
        return TextFieldValue(text = text, selection = TextRange(text.length))
    }

    // Already mentions this handle — keep text and place cursor at end.
    if (Regex("(?<=^|\\s)${Regex.escape(mention)}(?=\\s|$|[.,!?])", RegexOption.IGNORE_CASE).containsMatchIn(current.text)) {
        return current.copy(selection = TextRange(current.text.length))
    }

    val updated = if (current.text.startsWith("@")) {
        val separator = if (current.text.endsWith(" ")) "" else " "
        "${current.text}$separator$mention "
    } else {
        "$mention ${current.text.trimStart()}"
    }
    return TextFieldValue(text = updated, selection = TextRange(updated.length))
}

@Composable
fun MentionSuggestionsCard(
    characters: List<AiCharacterEntity>,
    query: String,
    onSelectCharacter: (AiCharacterEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalAiSocialMediaColors.current
    val customCharacters = remember(characters) {
        characters.filter { it.isUserCreated }
    }
    val matches = remember(customCharacters, query) {
        val q = query.trim()
        if (q.isEmpty()) {
            customCharacters
        } else {
            customCharacters.filter { c ->
                c.name.contains(q, ignoreCase = true) || c.username.contains(q, ignoreCase = true)
            }
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("mention_suggestions_card"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AlternateEmail,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Custom Characters",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${matches.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            HorizontalDivider(color = ext.cardBorder.copy(alpha = 0.7f))

            when {
                customCharacters.isEmpty() -> {
                    Text(
                        text = "No custom characters yet — create one in Cast to quick-mention with @.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
                matches.isEmpty() -> {
                    Text(
                        text = "No custom characters match \"@$query\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 210.dp),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        items(matches, key = { it.id }) { character ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .clickable { onSelectCharacter(character) }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                                    .testTag("mention_suggestion_${character.id}"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AiSocialMediaAvatar(
                                    name = character.name,
                                    avatarPath = character.avatarPath,
                                    size = 34.dp,
                                    accentIndex = character.accentIndex
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = character.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "@${character.username}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (character.relationshipTitle.isNotBlank()) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = ext.subtleSurface
                                    ) {
                                        Text(
                                            text = character.relationshipTitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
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

@Composable
fun MentionHighlightText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    mentionColor: Color = MaterialTheme.colorScheme.primary,
    knownHandles: Set<String> = emptySet(),
    onMentionClick: ((String) -> Unit)? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip
) {
    val annotated = remember(text, mentionColor, knownHandles, onMentionClick) {
        buildAnnotatedString {
            append(text)
            MENTION_HIGHLIGHT_REGEX.findAll(text).forEach { match ->
                val handle = match.groupValues.getOrNull(1).orEmpty()
                val start = match.range.first
                val end = match.range.last + 1
                val isKnown = knownHandles.isEmpty() || knownHandles.any { it.equals(handle, ignoreCase = true) }
                if (onMentionClick != null && isKnown && handle.isNotBlank()) {
                    addLink(
                        clickable = LinkAnnotation.Clickable(
                            tag = "mention_$handle",
                            styles = TextLinkStyles(
                                style = SpanStyle(
                                    color = mentionColor,
                                    fontWeight = FontWeight.SemiBold
                                )
                            ),
                            linkInteractionListener = {
                                onMentionClick(handle)
                            }
                        ),
                        start = start,
                        end = end
                    )
                } else {
                    addStyle(
                        style = SpanStyle(
                            color = mentionColor,
                            fontWeight = FontWeight.SemiBold
                        ),
                        start = start,
                        end = end
                    )
                }
            }
        }
    }

    Text(
        text = annotated,
        style = style.copy(color = color),
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier
    )
}
