package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import me.ghui.v2er.v3.core.ui.component.EmptyState
import me.ghui.v2er.v3.core.ui.component.ErrorState
import me.ghui.v2er.v3.core.ui.component.LoadingState
import me.ghui.v2er.v3.core.ui.component.TopicListSkeleton
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.TopicCard

@Composable
internal fun ForumAvatar(
    author: AuthorSummary,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
    onClick: (() -> Unit)? = null,
) {
    val avatarModifier = modifier
        .size(size)
        .clip(CircleShape)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    if (author.avatarUrl.isNotBlank()) {
        var failed by remember(author.avatarUrl) { mutableStateOf(false) }
        if (!failed) {
            AsyncImage(
                model = author.avatarUrl,
                contentDescription = author.displayName,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = avatarModifier,
            )
            return
        }
    }
    Box(
        modifier = avatarModifier.background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = author.displayName.trim().take(1).uppercase().ifEmpty { "?" },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * 克制的版块/节点胶囊：延续 v3 的中性底色质感，若站点提供分类色（如 Linux.do），仅以 6dp 细色点点缀。
 */
@Composable
internal fun BoardPill(
    board: BoardRef,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(6.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            board.colorHex?.let { hex ->
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Color(hex).copy(alpha = 0.85f)),
                )
            }
            Text(
                text = board.name,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun ReplyCountPill(
    count: Int,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = formatCount(count),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
internal fun TagPill(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
        shape = RoundedCornerShape(4.dp),
    ) {
        Text(
            text = "#$text",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/**
 * 回归 v3 经典帖子列表卡片：
 * - 上行：34dp 头像 + 作者/活跃时间 + 右侧版块与回复数胶囊
 * - 下行：正文标题（已读仅降低标题对比度）
 * - 可选：Linux.do 等支持 tags 的站点在标题下方展示最多 3 个克制标签，默认不展示正文摘要
 */
@Composable
internal fun TopicCardItem(
    card: TopicCard,
    isRead: Boolean,
    supportsTags: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onAuthorClick: (() -> Unit)? = null,
    onBoardClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ForumAvatar(
                author = card.author,
                size = 34.dp,
                onClick = onAuthorClick,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = card.author.displayName,
                    style = typography.labelLarge,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val metaText = buildTopicMetaLine(
                    lastActivityLabel = card.lastActivityLabel,
                    lastReplyAuthor = card.lastReplyAuthor,
                )
                if (metaText.isNotEmpty()) {
                    Text(
                        text = metaText,
                        style = typography.bodySmall,
                        color = colors.onSurfaceVariant,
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
                card.board?.let { board ->
                    BoardPill(board = board, onClick = onBoardClick)
                }
                if (card.replyCount > 0) {
                    ReplyCountPill(count = card.replyCount)
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (card.isPinned) {
                Surface(
                    color = colors.primaryContainer,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Text(
                        text = "置顶",
                        style = typography.labelSmall,
                        color = colors.onPrimaryContainer,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                text = card.title,
                style = typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = if (isRead) {
                    colors.onSurfaceVariant.copy(alpha = 0.72f)
                } else {
                    colors.onSurface
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        if (supportsTags && card.tags.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                card.tags.take(3).forEach { tag -> TagPill(text = tag) }
            }
        }
    }
}

private fun buildTopicMetaLine(
    lastActivityLabel: String,
    lastReplyAuthor: String?,
): String {
    val parts = buildList {
        if (lastActivityLabel.isNotBlank()) add(lastActivityLabel.trim())
        if (!lastReplyAuthor.isNullOrBlank()) add("最后回复 ${lastReplyAuthor.trim()}")
    }
    return parts.joinToString(" · ")
}

@Composable
internal fun ForumLoading(
    modifier: Modifier = Modifier,
) {
    LoadingState(modifier = modifier)
}

@Composable
internal fun ForumListSkeleton(
    modifier: Modifier = Modifier,
) {
    TopicListSkeleton(modifier = modifier)
}

@Composable
internal fun ForumErrorState(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    if (onRetry != null) {
        ErrorState(
            message = message,
            onRetry = onRetry,
            modifier = modifier,
        )
    } else {
        EmptyState(
            message = message,
            actionLabel = actionLabel,
            onAction = onAction,
            modifier = modifier,
        )
    }
}

@Composable
internal fun ForumEmptyState(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    EmptyState(
        message = message,
        actionLabel = actionLabel,
        onAction = onAction,
        modifier = modifier,
    )
}

@Composable
internal fun ForumNoticeButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(onClick = onClick, modifier = modifier) {
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

internal fun formatCount(count: Int): String = when {
    count >= 10_000 -> String.format(java.util.Locale.US, "%.1fw", count / 10_000f)
    count >= 1_000 -> String.format(java.util.Locale.US, "%.1fk", count / 1_000f)
    else -> count.toString()
}
