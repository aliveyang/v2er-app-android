package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.TopicCard

@Composable
internal fun ForumAvatar(
    author: AuthorSummary,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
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
        modifier = avatarModifier.background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = author.displayName.trim().take(1).uppercase().ifEmpty { "?" },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun BoardPill(
    board: BoardRef,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val container = board.colorHex?.let { Color(it) }?.copy(alpha = 0.14f)
        ?: MaterialTheme.colorScheme.secondaryContainer
    val content = board.colorHex?.let { Color(it) }
        ?: MaterialTheme.colorScheme.onSecondaryContainer
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(container)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = board.name,
            style = MaterialTheme.typography.labelSmall,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun TagPill(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = "#$text",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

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
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .alpha(if (isRead) 0.58f else 1f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (card.isPinned) {
                Text(
                    text = "置顶",
                    style = typography.labelSmall,
                    color = colors.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = card.title,
                style = typography.titleMedium,
                fontWeight = if (isRead) FontWeight.Normal else FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        if (card.excerpt.isNullOrBlank().not()) {
            Text(
                text = card.excerpt.orEmpty(),
                style = typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            card.board?.let { board ->
                BoardPill(board = board, onClick = onBoardClick)
            }
            if (supportsTags && card.tags.isNotEmpty()) {
                card.tags.take(3).forEach { tag -> TagPill(text = tag) }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ForumAvatar(author = card.author, size = 20.dp, onClick = onAuthorClick)
            Text(
                text = card.author.displayName,
                style = typography.labelMedium,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.lastActivityLabel.isNotBlank()) {
                Text(
                    text = "· ${card.lastActivityLabel}",
                    style = typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (card.lastReplyAuthor != null) {
                Text(
                    text = "· ${card.lastReplyAuthor}",
                    style = typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${card.replyCount} 回复",
                style = typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun ForumLoading(
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(strokeWidth = 2.dp)
    }
}

@Composable
internal fun ForumErrorState(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (onRetry != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onRetry) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("重试")
            }
        }
        if (onAction != null && !actionLabel.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
internal fun ForumEmptyState(
    message: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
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
