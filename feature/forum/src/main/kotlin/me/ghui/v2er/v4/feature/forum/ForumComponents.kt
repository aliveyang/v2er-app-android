package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.ghui.v2er.v3.core.ui.component.EmptyState
import me.ghui.v2er.v3.core.ui.component.ErrorState
import me.ghui.v2er.v3.core.ui.component.LoadMoreFooter
import me.ghui.v2er.v3.core.ui.component.LoadingState
import me.ghui.v2er.v3.core.ui.component.TopicDetailSkeleton
import me.ghui.v2er.v3.core.ui.component.TopicListSkeleton
import me.ghui.v2er.v3.core.ui.component.UserAvatar
import me.ghui.v2er.v3.core.ui.component.V2erDivider
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.NotificationItem
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard

@Composable
internal fun ForumAvatar(
    author: AuthorSummary,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    onClick: (() -> Unit)? = null,
) {
    UserAvatar(
        avatarUrl = author.avatarUrl,
        contentDescription = author.displayName,
        size = size,
        modifier = modifier,
        fallbackText = author.displayName.ifBlank { author.username },
        onClick = onClick,
    )
}

/**
 * 克制的版块/节点标签：用于详情页主贴等需要独立辨识的位置，极淡底色 + 可选 5dp 分类微色点。
 */
@Composable
internal fun BoardPill(
    board: BoardRef,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
        shape = RoundedCornerShape(5.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            board.colorHex?.let { hex ->
                Box(
                    modifier = Modifier
                        .size(5.dp)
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

/**
 * 列表行内使用的轻量化版块标识：无厚底胶囊，仅靠极小分类色点与文字表达。
 */
@Composable
internal fun InlineBoardLabel(
    board: BoardRef,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 2.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        board.colorHex?.let { hex ->
            Box(
                modifier = Modifier
                    .size(5.dp)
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

@Composable
internal fun ReplyCountPill(
    count: Int,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
        shape = RoundedCornerShape(4.dp),
    ) {
        Text(
            text = formatCount(count),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp),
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
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * 方案 A「标题优先」高密度列表行：
 * - 第 1 行：置顶微标（如有）+ 帖子标题（唯一视觉锚点，已读仅降低对比度）
 * - 第 2 行：18dp 小头像 + 作者 · 活跃时间 · 轻量化版块 + 右对齐回复数
 * - 可选第 3 行：Linux.do 等站点展示最多 3 个轻量化行内 #tag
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
    val titleStyle = typography.bodyLarge.copy(
        fontWeight = FontWeight.Medium,
        lineHeight = (typography.bodyLarge.fontSize.value * 1.45f).sp,
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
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
                style = titleStyle,
                color = if (isRead) {
                    colors.onSurfaceVariant.copy(alpha = 0.82f)
                } else {
                    colors.onSurface
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ForumAvatar(
                author = card.author,
                size = 18.dp,
                onClick = onAuthorClick,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = card.author.displayName,
                    style = typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .then(if (onAuthorClick != null) Modifier.clickable(onClick = onAuthorClick) else Modifier),
                )
                val activity = card.lastActivityLabel.trim()
                if (activity.isNotEmpty()) {
                    Text(
                        text = "· $activity",
                        style = typography.labelSmall,
                        color = colors.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                card.board?.let { board ->
                    Text(
                        text = "·",
                        style = typography.labelSmall,
                        color = colors.onSurfaceVariant.copy(alpha = 0.55f),
                    )
                    InlineBoardLabel(
                        board = board,
                        onClick = onBoardClick,
                    )
                }
            }
            if (card.replyCount > 0) {
                Spacer(modifier = Modifier.width(8.dp))
                ReplyCountPill(count = card.replyCount)
            }
        }

        if (supportsTags && card.tags.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                card.tags.take(3).forEach { tag -> TagPill(text = tag) }
            }
        }
    }
}

/**
 * 统一的版块分组内容视图：同时服务首页底栏版块页与独立版块页，消除厚重 OutlinedCard 套壳。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ForumBoardGroupsContent(
    siteId: SiteId,
    groups: List<BoardGroup>,
    onBoardClick: (SiteId, BoardRef) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
) {
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        itemsIndexed(groups, key = { index, group -> "${group.title}-$index" }) { _, group ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    group.boards.forEach { board ->
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .clickable { onBoardClick(siteId, board) },
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                V2erDivider(modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/**
 * 统一的通知列表行：同时服务首页通知 Tab 与独立通知页，统一头像组件与紧凑排版。
 */
@Composable
internal fun ForumNotificationRow(
    item: NotificationItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        UserAvatar(
            avatarUrl = item.actorAvatarUrl,
            contentDescription = item.actorName,
            size = 30.dp,
            fallbackText = item.actorName.ifBlank { "•" },
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!item.isRead) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.primary),
                    )
                }
                Text(
                    text = item.title,
                    style = typography.bodyMedium,
                    fontWeight = if (item.isRead) FontWeight.Normal else FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (item.excerpt.isNotBlank()) {
                Text(
                    text = item.excerpt,
                    style = typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val meta = buildList {
                if (item.actorName.isNotBlank()) add(item.actorName)
                if (item.createdLabel.isNotBlank()) add(item.createdLabel)
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = typography.labelSmall,
                    color = colors.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }
        }
    }
}

@Composable
internal fun ForumLoadMoreFooter(
    isLoading: Boolean,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
    loadMoreLabel: String = "加载更多",
    noMoreText: String = "已经到底了",
) {
    LoadMoreFooter(
        isLoading = isLoading,
        hasMore = hasMore,
        modifier = modifier,
        errorMessage = errorMessage,
        noMoreText = noMoreText,
        loadMoreLabel = loadMoreLabel,
        onLoadMore = onLoadMore,
        onRetry = onRetry ?: onLoadMore,
    )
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
internal fun ForumTopicSkeleton(
    modifier: Modifier = Modifier,
) {
    TopicDetailSkeleton(modifier = modifier)
}

@Composable
internal fun ForumErrorState(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    when {
        !actionLabel.isNullOrBlank() && onAction != null -> {
            EmptyState(
                message = message,
                actionLabel = actionLabel,
                onAction = onAction,
                modifier = modifier,
            )
        }
        onRetry != null -> {
            ErrorState(
                message = message,
                onRetry = onRetry,
                modifier = modifier,
            )
        }
        else -> {
            EmptyState(
                message = message,
                modifier = modifier,
            )
        }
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

internal fun formatCount(count: Int): String = when {
    count >= 10_000 -> String.format(java.util.Locale.US, "%.1fw", count / 10_000f)
    count >= 1_000 -> String.format(java.util.Locale.US, "%.1fk", count / 1_000f)
    else -> count.toString()
}
