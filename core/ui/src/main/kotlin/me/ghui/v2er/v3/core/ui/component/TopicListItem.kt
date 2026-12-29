package me.ghui.v2er.v3.core.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.ghui.v2er.v3.core.model.TopicSummary

@Composable
fun TopicListItem(
    topic: TopicSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    titleOverview: Boolean = true,
    highlightCommentNum: Boolean = false,
    isRead: Boolean = false,
    showDivider: Boolean = true,
    onAvatarClick: (() -> Unit)? = null,
    onNodeClick: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                UserAvatar(
                    avatarUrl = topic.authorAvatar,
                    contentDescription = topic.authorName,
                    size = 34.dp,
                    onClick = onAvatarClick,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = topic.authorName,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metaText = buildMetaLine(
                        lastReplyTime = topic.lastReplyTime,
                        lastReplyAuthor = topic.lastReplyAuthor,
                    )
                    if (metaText.isNotEmpty()) {
                        Text(
                            text = metaText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val nodeLabel = topic.nodeTitle.ifBlank { topic.nodeName }
                    if (nodeLabel.isNotBlank()) {
                        NodeBadge(
                            label = nodeLabel,
                            onClick = onNodeClick,
                        )
                    }
                    if (topic.replyCount > 0) {
                        ReplyCountBadge(
                            count = topic.replyCount,
                            highlighted = highlightCommentNum,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = topic.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = if (isRead) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = if (titleOverview) 2 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (showDivider) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

@Composable
private fun NodeBadge(
    label: String,
    onClick: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(6.dp)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = if (onClick != null) {
            Modifier
                .clip(shape)
                .clickable(onClick = onClick)
        } else {
            Modifier
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun ReplyCountBadge(
    count: Int,
    highlighted: Boolean,
) {
    val containerColor = if (highlighted) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (highlighted) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            ),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private fun buildMetaLine(
    lastReplyTime: String,
    lastReplyAuthor: String,
): String = buildString {
    if (lastReplyTime.isNotBlank()) {
        append(lastReplyTime.trim())
    }
    if (lastReplyAuthor.isNotBlank()) {
        if (isNotEmpty()) append(" · ")
        append("最后回复 ")
        append(lastReplyAuthor.trim())
    }
}
