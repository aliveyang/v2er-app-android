package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.ghui.v2er.v4.core.content.ContentBlockList
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicDetail
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumTopicScreen(
    onBack: () -> Unit,
    onOpenGallery: (List<String>, Int) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenBrowser: (String) -> Unit,
    onOpenMember: (SiteId, String) -> Unit,
    onLoginClick: (SiteId) -> Unit,
    onBoardClick: (SiteId, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    viewModel: ForumTopicViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    LaunchedEffect(state.noticeMessage) {
        val message = state.noticeMessage ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = "去登录".takeIf { !state.isLoggedIn && message.contains("登录") },
        )
        viewModel.consumeNotice()
        if (result == SnackbarResult.ActionPerformed) {
            onLoginClick(state.siteId)
        }
    }

    val targetFloor = viewModel.initialFloor
    var didScrollToFloor by remember { mutableStateOf(false) }
    LaunchedEffect(
        state.posts,
        targetFloor,
        state.nextCursor,
        state.isLoadingMore,
        state.loadMoreFailed,
    ) {
        if (didScrollToFloor || targetFloor == null || state.posts.isEmpty()) return@LaunchedEffect
        val exactIndex = state.posts.indexOfFirst { it.floor == targetFloor }
        when {
            exactIndex >= 0 -> {
                listState.animateScrollToItem(exactIndex + 1)
                didScrollToFloor = true
            }
            state.loadMoreFailed -> {
                didScrollToFloor = true
            }
            state.posts.last().floor > targetFloor -> {
                state.posts.indices.minByOrNull { abs(state.posts[it].floor - targetFloor) }?.let { index ->
                    listState.animateScrollToItem(index + 1)
                }
                didScrollToFloor = true
            }
            state.nextCursor != null -> {
                if (!state.isLoadingMore) {
                    viewModel.loadMorePosts()
                }
            }
            else -> {
                state.posts.indices.minByOrNull { abs(state.posts[it].floor - targetFloor) }?.let { index ->
                    listState.animateScrollToItem(index + 1)
                }
                didScrollToFloor = true
            }
        }
    }

    val postsCount = state.posts.size
    val shouldLoadMore by remember(postsCount, listState) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            postsCount > 0 && lastVisible >= postsCount
        }
    }
    LaunchedEffect(shouldLoadMore, state.nextCursor, postsCount) {
        if (shouldLoadMore && state.nextCursor != null) {
            viewModel.loadMorePosts()
        }
    }

    val openGalleryFromBlocks: (String, List<String>) -> Unit = { clickedUrl, allImages ->
        if (allImages.isNotEmpty()) {
            val index = allImages.indexOf(clickedUrl).coerceAtLeast(0)
            onOpenGallery(allImages, index)
        }
    }
    val openMention: (String) -> Unit = { username ->
        if (state.supportsMembers) {
            val normalized = username.trim().removePrefix("@")
            if (normalized.isNotEmpty()) {
                onOpenMember(state.siteId, normalized)
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            V2erTopBar(
                title = {
                    val board = state.detail?.board
                    if (board != null) {
                        BoardPill(board = board)
                    } else {
                        Text(
                            text = state.siteName.ifBlank { "话题" },
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (state.capabilities.supportsBookmark) {
                        IconButton(
                            onClick = viewModel::toggleBookmark,
                            enabled = !state.isActionInProgress,
                        ) {
                            Icon(
                                imageVector = if (state.isBookmarked) {
                                    Icons.Filled.Bookmark
                                } else {
                                    Icons.Outlined.BookmarkBorder
                                },
                                contentDescription = if (state.isBookmarked) "取消收藏" else "收藏",
                                tint = if (state.isBookmarked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    LocalContentColor.current
                                },
                            )
                        }
                    }
                    val webUrl = state.detail?.webUrl.orEmpty()
                    if (webUrl.isNotBlank()) {
                        IconButton(onClick = { onOpenBrowser(webUrl) }) {
                            Icon(Icons.Outlined.OpenInBrowser, contentDescription = "浏览器打开")
                        }
                    }
                },
            )
        },
        bottomBar = {
            ReplyBar(
                isLoggedIn = state.isLoggedIn,
                replyText = state.replyText,
                replyTarget = state.replyTarget,
                isSubmitting = state.isSubmittingReply,
                siteId = state.siteId,
                onReplyTextChange = viewModel::onReplyTextChange,
                onClearReplyTarget = viewModel::clearReplyTarget,
                onSubmitReply = viewModel::submitReply,
                onLoginClick = onLoginClick,
            )
        },
    ) { innerPadding ->
        when {
            state.isLoading && state.detail == null -> {
                ForumLoading(modifier = Modifier.padding(innerPadding))
            }

            state.errorMessage != null && state.detail == null -> {
                ForumErrorState(
                    message = state.errorMessage.orEmpty(),
                    modifier = Modifier.padding(innerPadding),
                    onRetry = viewModel::load,
                )
            }

            state.detail == null -> {
                ForumEmptyState(
                    message = "话题不存在或已被删除",
                    modifier = Modifier.padding(innerPadding),
                )
            }

            else -> {
                val detail = state.detail!!
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    item(key = "topic_header") {
                        TopicHeader(
                            detail = detail,
                            capabilities = state.capabilities,
                            isTopicLiked = state.isTopicLiked,
                            isActionInProgress = state.isActionInProgress,
                            onOpenMember = openMention,
                            onOpenUrl = onOpenUrl,
                            onOpenImageClick = openGalleryFromBlocks,
                            onToggleLike = viewModel::toggleTopicLike,
                            onBoardClick = { board ->
                                onBoardClick(state.siteId, board.id)
                            },
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                    }

                    itemsIndexed(
                        items = state.posts,
                        key = { index, post -> "${post.id}-$index" },
                    ) { _, post ->
                        PostItemRow(
                            post = post,
                            capabilities = state.capabilities,
                            isActionInProgress = state.isActionInProgress,
                            onOpenMember = openMention,
                            onOpenUrl = onOpenUrl,
                            onOpenImageClick = openGalleryFromBlocks,
                            onLike = { viewModel.likePost(post.id) },
                            onReply = if (state.capabilities.supportsQuoteReply) {
                                {
                                    if (state.isLoggedIn) {
                                        viewModel.startReply(post)
                                    } else {
                                        onLoginClick(state.siteId)
                                    }
                                }
                            } else {
                                null
                            },
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                    }

                    item(key = "topic_footer") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            when {
                                state.isLoadingMore -> {
                                    androidx.compose.material3.CircularProgressIndicator(strokeWidth = 2.dp)
                                }

                                state.nextCursor != null -> {
                                    TextButton(onClick = viewModel::loadMorePosts) {
                                        Text("加载更多楼层")
                                    }
                                }

                                state.posts.isNotEmpty() -> {
                                    Text(
                                        text = "已经到底了",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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

@Composable
private fun TopicHeader(
    detail: TopicDetail,
    capabilities: SiteCapabilities,
    isTopicLiked: Boolean,
    isActionInProgress: Boolean,
    onOpenMember: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenImageClick: (String, List<String>) -> Unit,
    onToggleLike: () -> Unit,
    onBoardClick: (BoardRef) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val authorName = detail.author.username.ifBlank { detail.author.id }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = detail.title,
            style = typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = colors.onSurface,
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ForumAvatar(
                author = detail.author,
                size = 28.dp,
                onClick = { onOpenMember(authorName) },
            )
            Text(
                text = detail.author.displayName,
                style = typography.labelLarge,
                color = colors.onSurface,
                modifier = Modifier.clickable { onOpenMember(authorName) },
            )
            if (detail.createdLabel.isNotBlank()) {
                Text(
                    text = detail.createdLabel,
                    style = typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
            detail.viewCount?.let { views ->
                Text(
                    text = "· ${formatCount(views)} 浏览",
                    style = typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Text(
                text = "· ${detail.replyCount} 回复",
                style = typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }

        if (detail.board != null || (capabilities.supportsTags && detail.tags.isNotEmpty())) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                detail.board?.let { board ->
                    BoardPill(
                        board = board,
                        onClick = { onBoardClick(board) },
                    )
                }
                if (capabilities.supportsTags) {
                    detail.tags.forEach { tag -> TagPill(text = tag) }
                }
            }
        }

        if (!detail.noticeMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = colors.tertiaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = detail.noticeMessage.orEmpty(),
                    style = typography.bodySmall,
                    color = colors.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        if (detail.blocks.isNotEmpty()) {
            ContentBlockList(
                blocks = detail.blocks,
                onLinkClick = onOpenUrl,
                onMentionClick = onOpenMember,
                onImageClick = onOpenImageClick,
            )
        }

        if (capabilities.supportsAppendix && detail.appendices.isNotEmpty()) {
            detail.appendices.forEach { appendix ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = appendix.metaLabel.ifBlank { "附言 ${appendix.index}" },
                            style = typography.labelLarge,
                            color = colors.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        ContentBlockList(
                            blocks = appendix.blocks,
                            onLinkClick = onOpenUrl,
                            onMentionClick = onOpenMember,
                            onImageClick = onOpenImageClick,
                        )
                    }
                }
            }
        }

        if (capabilities.supportsLike) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onToggleLike,
                    enabled = !isActionInProgress,
                ) {
                    Icon(
                        imageVector = if (isTopicLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when {
                            isTopicLiked -> "已赞 ${detail.likeCount}"
                            detail.likeCount > 0 -> "赞 ${detail.likeCount}"
                            else -> "赞"
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PostItemRow(
    post: PostItem,
    capabilities: SiteCapabilities,
    isActionInProgress: Boolean,
    onOpenMember: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenImageClick: (String, List<String>) -> Unit,
    onLike: () -> Unit,
    onReply: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val authorName = post.author.username.ifBlank { post.author.id }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ForumAvatar(
                author = post.author,
                size = 28.dp,
                onClick = { onOpenMember(authorName) },
            )
            Text(
                text = post.author.displayName,
                style = typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                modifier = Modifier.clickable { onOpenMember(authorName) },
            )
            if (post.isOp) {
                Text(
                    text = "OP",
                    style = typography.labelSmall,
                    color = colors.primary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "#${post.floor}",
                style = typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }

        val meta = buildList {
            if (post.createdLabel.isNotBlank()) add(post.createdLabel)
            post.replyToFloor?.let { floor ->
                val replyTo = post.replyToAuthor?.takeIf { it.isNotBlank() }
                add(if (replyTo != null) "回复 #$floor @$replyTo" else "回复 #$floor")
            }
        }.joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(
                text = meta,
                style = typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }

        if (post.blocks.isNotEmpty()) {
            ContentBlockList(
                blocks = post.blocks,
                onLinkClick = onOpenUrl,
                onMentionClick = onOpenMember,
                onImageClick = onOpenImageClick,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (capabilities.supportsLike) {
                TextButton(
                    onClick = onLike,
                    enabled = !isActionInProgress,
                ) {
                    Icon(
                        imageVector = if (post.isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = when {
                            post.isLiked && post.likeCount > 0 -> "已赞 ${post.likeCount}"
                            post.isLiked -> "已赞"
                            post.likeCount > 0 -> "赞 ${post.likeCount}"
                            else -> "赞"
                        },
                    )
                }
            }
            if (capabilities.supportsReactions && post.reactions.isNotEmpty()) {
                post.reactions.forEach { reaction ->
                    val container = if (reaction.reactedByMe) {
                        colors.primaryContainer
                    } else {
                        colors.surfaceVariant.copy(alpha = 0.5f)
                    }
                    val content = if (reaction.reactedByMe) {
                        colors.onPrimaryContainer
                    } else {
                        colors.onSurfaceVariant
                    }
                    Text(
                        text = "${reaction.label} ${reaction.count}",
                        style = typography.labelSmall,
                        color = content,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(container)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            if (capabilities.supportsQuoteReply && onReply != null) {
                TextButton(onClick = onReply) {
                    Text("回复")
                }
            }
        }
    }
}

@Composable
private fun ReplyBar(
    isLoggedIn: Boolean,
    replyText: String,
    replyTarget: PostItem?,
    isSubmitting: Boolean,
    siteId: SiteId,
    onReplyTextChange: (String) -> Unit,
    onClearReplyTarget: () -> Unit,
    onSubmitReply: () -> Unit,
    onLoginClick: (SiteId) -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        if (isLoggedIn) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                replyTarget?.let { target ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "回复 #${target.floor} ${target.author.displayName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onClearReplyTarget,
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "取消引用",
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = replyText,
                        onValueChange = onReplyTextChange,
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("说点什么…") },
                        maxLines = 4,
                        shape = RoundedCornerShape(20.dp),
                    )
                    FilledIconButton(
                        onClick = onSubmitReply,
                        enabled = replyText.isNotBlank() && !isSubmitting,
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "发送")
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "登录后参与回复",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { onLoginClick(siteId) }) {
                    Text("去登录")
                }
            }
        }
    }
}
