package me.ghui.v2er.v4.feature.forum

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.ui.component.V2erDivider
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v3.core.ui.theme.LocalV2erLinkColor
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
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    var showReplySheet by rememberSaveable { mutableStateOf(false) }
    var submitPending by rememberSaveable { mutableStateOf(false) }
    var sheetErrorMessage by remember { mutableStateOf<String?>(null) }
    var fabVisible by remember { mutableStateOf(true) }
    var fabScrollAccumulator by remember { mutableFloatStateOf(0f) }

    val density = LocalDensity.current
    val hideFabThresholdPx = with(density) { 28.dp.toPx() }
    val showFabThresholdPx = with(density) { 12.dp.toPx() }

    val fabScrollConnection = remember(hideFabThresholdPx, showFabThresholdPx) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val dy = consumed.y
                if (dy == 0f) return Offset.Zero
                if ((dy < 0f && fabScrollAccumulator > 0f) || (dy > 0f && fabScrollAccumulator < 0f)) {
                    fabScrollAccumulator = 0f
                }
                fabScrollAccumulator += dy
                if (fabScrollAccumulator < -hideFabThresholdPx && fabVisible) {
                    fabVisible = false
                    fabScrollAccumulator = 0f
                } else if (fabScrollAccumulator > showFabThresholdPx && !fabVisible) {
                    fabVisible = true
                    fabScrollAccumulator = 0f
                }
                return Offset.Zero
            }
        }
    }

    val showScrolledTitle by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 140
        }
    }

    // 登录失效时立即复位回复弹层状态，避免重新登录后意外弹出
    LaunchedEffect(state.isLoggedIn) {
        if (!state.isLoggedIn) {
            showReplySheet = false
            submitPending = false
            sheetErrorMessage = null
        }
    }

    // 回复提交成功并清空草稿后自动关闭回复弹层
    LaunchedEffect(state.isSubmittingReply, state.replyText, submitPending) {
        if (submitPending && !state.isSubmittingReply) {
            if (state.replyText.isBlank()) {
                showReplySheet = false
                sheetErrorMessage = null
            }
            submitPending = false
        }
    }

    val latestShowReplySheet by rememberUpdatedState(showReplySheet)
    val latestReplyText by rememberUpdatedState(state.replyText)
    LaunchedEffect(state.noticeMessage) {
        val message = state.noticeMessage ?: return@LaunchedEffect
        if (latestShowReplySheet && latestReplyText.isNotBlank()) {
            // 回复失败时在弹层内直接展示错误，避免被 ModalBottomSheet 和键盘遮挡
            sheetErrorMessage = message
            viewModel.consumeNotice()
            return@LaunchedEffect
        }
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
            postsCount > 0 && lastVisible >= postsCount - 2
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
    val jumpToFloor: (Int) -> Unit = { floor ->
        val index = state.posts.indexOfFirst { it.floor == floor }
        when {
            index >= 0 -> scope.launch { listState.animateScrollToItem(index + 1) }
            floor == 1 -> scope.launch { listState.animateScrollToItem(0) }
            else -> scope.launch {
                snackbarHostState.showSnackbar("楼层 #$floor 尚未加载")
            }
        }
    }

    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .nestedScroll(fabScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding(),
            )
        },
        topBar = {
            V2erTopBar(
                scrollBehavior = scrollBehavior,
                onDoubleTap = {
                    scope.launch { listState.animateScrollToItem(0) }
                },
                title = {
                    AnimatedVisibility(
                        visible = showScrolledTitle && state.detail != null,
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(120)),
                    ) {
                        Text(
                            text = state.detail?.title.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                state.isLoading && state.detail == null -> {
                    ForumTopicSkeleton()
                }

                state.errorMessage != null && state.detail == null -> {
                    ForumErrorState(
                        message = state.errorMessage.orEmpty(),
                        onRetry = viewModel::load,
                    )
                }

                state.detail == null -> {
                    ForumEmptyState(message = "话题不存在或已被删除")
                }

                else -> {
                    val detail = state.detail!!
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = navBarBottomPadding + 76.dp),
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
                            V2erDivider()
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
                                onJumpToFloor = jumpToFloor,
                                onLike = { viewModel.likePost(post.id) },
                                onReply = if (state.capabilities.supportsQuoteReply) {
                                    {
                                        if (state.isLoggedIn) {
                                            sheetErrorMessage = null
                                            viewModel.startReply(post)
                                            showReplySheet = true
                                        } else {
                                            onLoginClick(state.siteId)
                                        }
                                    }
                                } else {
                                    null
                                },
                            )
                            V2erDivider()
                        }

                        if (state.posts.isNotEmpty() || state.nextCursor != null || state.isLoadingMore) {
                            item(key = "topic_footer") {
                                ForumLoadMoreFooter(
                                    isLoading = state.isLoadingMore,
                                    hasMore = state.nextCursor != null,
                                    loadMoreLabel = "加载更多楼层",
                                    onLoadMore = viewModel::loadMorePosts,
                                )
                            }
                        }
                    }

                    // 右下角轻量悬浮回复按钮：释放阅读底栏，滚读时自动隐退
                    AnimatedVisibility(
                        visible = fabVisible || state.replyText.isNotBlank(),
                        enter = fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.85f),
                        exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.85f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(end = 16.dp, bottom = 16.dp),
                    ) {
                        SmallFloatingActionButton(
                            onClick = {
                                if (state.isLoggedIn) {
                                    sheetErrorMessage = null
                                    showReplySheet = true
                                } else {
                                    onLoginClick(state.siteId)
                                }
                            },
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = "写回复",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showReplySheet && state.isLoggedIn) {
        ReplyComposerSheet(
            replyText = state.replyText,
            replyTarget = state.replyTarget,
            isSubmitting = state.isSubmittingReply,
            errorMessage = sheetErrorMessage,
            onReplyTextChange = { text ->
                sheetErrorMessage = null
                viewModel.onReplyTextChange(text)
            },
            onClearReplyTarget = viewModel::clearReplyTarget,
            onSubmitReply = {
                sheetErrorMessage = null
                submitPending = true
                viewModel.submitReply()
            },
            onDismiss = {
                showReplySheet = false
                sheetErrorMessage = null
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
    val linkColor = LocalV2erLinkColor.current
    val authorName = detail.author.username.ifBlank { detail.author.id }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = detail.title,
            style = typography.headlineSmall,
            color = colors.onSurface,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ForumAvatar(
                author = detail.author,
                size = 22.dp,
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
                    text = "· ${detail.createdLabel}",
                    style = typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
            detail.board?.let { board ->
                Text(
                    text = "·",
                    style = typography.labelSmall,
                    color = colors.onSurfaceVariant.copy(alpha = 0.55f),
                )
                BoardPill(
                    board = board,
                    onClick = { onBoardClick(board) },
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

        if (capabilities.supportsTags && detail.tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                detail.tags.forEach { tag -> TagPill(text = tag) }
            }
        }

        if (!detail.noticeMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = colors.tertiaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = detail.noticeMessage.orEmpty(),
                    style = typography.bodySmall,
                    color = colors.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
        }

        if (detail.blocks.isNotEmpty()) {
            ContentBlockList(
                blocks = detail.blocks,
                bodyTextStyle = typography.bodyLarge,
                blockSpacing = 11.dp,
                linkColor = linkColor,
                onLinkClick = onOpenUrl,
                onMentionClick = onOpenMember,
                onImageClick = onOpenImageClick,
            )
        }

        if (capabilities.supportsAppendix && detail.appendices.isNotEmpty()) {
            detail.appendices.forEach { appendix ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = colors.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = appendix.metaLabel.ifBlank { "附言 ${appendix.index}" },
                            style = typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                        )
                        ContentBlockList(
                            blocks = appendix.blocks,
                            bodyTextStyle = typography.bodyMedium,
                            blockSpacing = 8.dp,
                            linkColor = linkColor,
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
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isTopicLiked) colors.primaryContainer else colors.surfaceContainerHigh,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(enabled = !isActionInProgress, onClick = onToggleLike),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = if (isTopicLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = null,
                            tint = if (isTopicLiked) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = when {
                                isTopicLiked && detail.likeCount > 0 -> "已赞 ${detail.likeCount}"
                                isTopicLiked -> "已赞"
                                detail.likeCount > 0 -> "赞 ${detail.likeCount}"
                                else -> "赞"
                            },
                            style = typography.labelMedium,
                            color = if (isTopicLiked) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        )
                    }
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
    onJumpToFloor: (Int) -> Unit,
    onLike: () -> Unit,
    onReply: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val linkColor = LocalV2erLinkColor.current
    val authorName = post.author.username.ifBlank { post.author.id }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 顶部单行元信息：左侧合并容器占满剩余宽度，右侧固定 #楼层，避免作者名被压缩至半宽
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ForumAvatar(
                    author = post.author,
                    size = 24.dp,
                    onClick = { onOpenMember(authorName) },
                )
                Text(
                    text = post.author.displayName,
                    style = typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clickable { onOpenMember(authorName) },
                )
                if (post.isOp) {
                    Surface(
                        color = colors.primaryContainer,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = "OP",
                            style = typography.labelSmall,
                            color = colors.onPrimaryContainer,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.5.dp),
                        )
                    }
                }
                if (post.createdLabel.isNotBlank()) {
                    Text(
                        text = "· ${post.createdLabel}",
                        style = typography.labelSmall,
                        color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Text(
                text = "#${post.floor}",
                style = typography.labelSmall,
                color = colors.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = 1,
                softWrap = false,
            )
        }

        post.replyToFloor?.let { targetFloor ->
            val replyTo = post.replyToAuthor?.takeIf { it.isNotBlank() }
            val label = if (replyTo != null) "回复 #$targetFloor @$replyTo" else "回复 #$targetFloor"
            Text(
                text = label,
                style = typography.labelSmall,
                color = linkColor,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { onJumpToFloor(targetFloor) }
                    .padding(vertical = 1.dp),
            )
        }

        if (post.blocks.isNotEmpty()) {
            ContentBlockList(
                blocks = post.blocks,
                bodyTextStyle = typography.bodyMedium,
                blockSpacing = 8.dp,
                linkColor = linkColor,
                onLinkClick = onOpenUrl,
                onMentionClick = onOpenMember,
                onImageClick = onOpenImageClick,
            )
        }

        val showActions = capabilities.supportsLike ||
            (capabilities.supportsReactions && post.reactions.isNotEmpty()) ||
            (capabilities.supportsQuoteReply && onReply != null)

        if (showActions) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (capabilities.supportsLike) {
                    val likeTint = if (post.isLiked) colors.primary else colors.onSurfaceVariant
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = !isActionInProgress, onClick = onLike)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = if (post.isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = if (post.isLiked) "取消赞" else "赞",
                            tint = likeTint,
                            modifier = Modifier.size(14.dp),
                        )
                        val likeLabel = when {
                            post.likeCount > 0 -> post.likeCount.toString()
                            post.isLiked -> "已赞"
                            else -> "赞"
                        }
                        Text(
                            text = likeLabel,
                            style = typography.labelSmall,
                            color = likeTint,
                        )
                    }
                }
                if (capabilities.supportsReactions && post.reactions.isNotEmpty()) {
                    post.reactions.forEach { reaction ->
                        val container = if (reaction.reactedByMe) {
                            colors.primaryContainer
                        } else {
                            colors.surfaceContainerHigh.copy(alpha = 0.72f)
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
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                if (capabilities.supportsQuoteReply && onReply != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onReply)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Reply,
                            contentDescription = "回复",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "回复",
                            style = typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReplyComposerSheet(
    replyText: String,
    replyTarget: PostItem?,
    isSubmitting: Boolean,
    errorMessage: String?,
    onReplyTextChange: (String) -> Unit,
    onClearReplyTarget: () -> Unit,
    onSubmitReply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            replyTarget?.let { target ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "回复 #${target.floor} ${target.author.displayName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onClearReplyTarget,
                        enabled = !isSubmitting,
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
            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = replyText,
                    onValueChange = onReplyTextChange,
                    enabled = !isSubmitting,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    placeholder = { Text("说点什么…") },
                    minLines = 1,
                    maxLines = 5,
                    shape = RoundedCornerShape(14.dp),
                )
                FilledIconButton(
                    onClick = onSubmitReply,
                    enabled = replyText.isNotBlank() && !isSubmitting,
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "发送")
                    }
                }
            }
        }
    }
}
