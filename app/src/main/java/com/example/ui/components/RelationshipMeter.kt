package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.local.RelationshipTitleType
import com.example.ui.theme.LocalAiSocialMediaColors

fun formatSignedScore(score: Int): String = when {
    score > 0 -> "+$score"
    else -> "$score"
}

@Composable
fun RelationshipBipolarBar(
    score: Int,
    modifier: Modifier = Modifier,
    height: Dp = 8.dp
) {
    val clamped = score.coerceIn(-100, 100)
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val positiveColor = MaterialTheme.colorScheme.primary
    val negativeColor = MaterialTheme.colorScheme.error
    val zeroTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val w = size.width
        val h = size.height
        val corner = CornerRadius(h / 2f, h / 2f)

        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = Size(w, h),
            cornerRadius = corner
        )

        val midX = w / 2f
        val fraction = kotlin.math.abs(clamped) / 100f
        val fillWidth = (w / 2f) * fraction

        if (clamped > 0 && fillWidth > 0f) {
            drawRoundRect(
                color = positiveColor,
                topLeft = Offset(midX, 0f),
                size = Size(fillWidth, h),
                cornerRadius = corner
            )
        } else if (clamped < 0 && fillWidth > 0f) {
            drawRoundRect(
                color = negativeColor,
                topLeft = Offset(midX - fillWidth, 0f),
                size = Size(fillWidth, h),
                cornerRadius = corner
            )
        }

        // Center 0 marker
        val tickWidth = 2.dp.toPx().coerceAtLeast(2f)
        drawRect(
            color = zeroTickColor,
            topLeft = Offset(midX - tickWidth / 2f, 0f),
            size = Size(tickWidth, h)
        )
    }
}

@Composable
fun RelationshipScoreColor(score: Int): Color = when {
    score > 0 -> MaterialTheme.colorScheme.primary
    score < 0 -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun RelationshipMeterCompact(
    score: Int,
    title: String,
    modifier: Modifier = Modifier
) {
    val clamped = score.coerceIn(-100, 100)
    val ext = LocalAiSocialMediaColors.current
    val scoreColor = RelationshipScoreColor(clamped)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = ext.subtleSurface,
                border = BorderStroke(1.dp, ext.cardBorder),
                modifier = Modifier.weight(1f, fill = false)
            ) {
                Text(
                    text = title.ifBlank { "New Acquaintance" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
            Text(
                text = formatSignedScore(clamped),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = scoreColor
            )
        }
        RelationshipBipolarBar(score = clamped, height = 6.dp)
    }
}

@Composable
fun RelationshipDmHeaderStrip(
    score: Int,
    title: String,
    modifier: Modifier = Modifier
) {
    val clamped = score.coerceIn(-100, 100)
    val scoreColor = RelationshipScoreColor(clamped)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title.ifBlank { "New Acquaintance" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Text(
                text = "(${formatSignedScore(clamped)})",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = scoreColor
            )
        }
        RelationshipBipolarBar(
            score = clamped,
            height = 4.dp,
            modifier = Modifier.fillMaxWidth(0.75f)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RelationshipProfileCard(
    score: Int,
    title: String,
    generatingType: RelationshipTitleType?,
    onGenerateTitleType: (RelationshipTitleType) -> Unit,
    modifier: Modifier = Modifier
) {
    val clamped = score.coerceIn(-100, 100)
    val ext = LocalAiSocialMediaColors.current
    val scoreColor = RelationshipScoreColor(clamped)

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, ext.cardBorder),
        modifier = modifier
            .fillMaxWidth()
            .testTag("relationship_profile_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Relationship",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = title.ifBlank { "New Acquaintance" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("relationship_title_text")
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = ext.subtleSurface,
                    border = BorderStroke(1.dp, ext.cardBorder)
                ) {
                    Text(
                        text = "${formatSignedScore(clamped)} / 100",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scoreColor,
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                            .testTag("relationship_score_text")
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                RelationshipBipolarBar(score = clamped, height = 10.dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "-100",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "0",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "+100",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Generate Title by Type (keeps current score)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RelationshipTitleType.entries.forEach { type ->
                        val isBusy = generatingType == type
                        OutlinedButton(
                            onClick = { onGenerateTitleType(type) },
                            enabled = generatingType == null,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("title_type_btn_${type.name.lowercase()}")
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = type.label,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }
}
