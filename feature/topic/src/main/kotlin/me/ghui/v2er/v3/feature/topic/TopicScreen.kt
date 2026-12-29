package me.ghui.v2er.v3.feature.topic

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ghui.v2er.v3.core.model.ReplySortOrder
import me.ghui.v2er.v3.core.model.TopicAppendix
import me.ghui.v2er.v3.core.model.TopicDetail
import me.ghui.v2er.v3.core.model.TopicReply
import me.ghui.v2er.v3.core.ui.component.EmptyState
import me.ghui.v2er.v3.core.ui.component.ErrorState
import me.ghui.v2er.v3.core.ui.component.LoadMoreFooter
import me.ghui.v2er.v3.core.ui.component.LoadingState
import me.ghui.v2er.v3.core.ui.component.UserAvatar
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v3.core.ui.html.ReplyRichText
import me.ghui.v2er.v3.core.ui.html.TopicHtmlWebView

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicScreen(
    topicId: String,
    onBack: () -> Unit,
    onNodeClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
    onAppendClick: (String) -> Unit,
    onOpenGallery: (List<String>, Int) -> Unit,
    onOpenUrl: (String) -> Unit,
    onLoginClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TopicViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showOverflowMenu by remember { mutableStateOf(false) }
    var showIgnoreConfirmDialog by remember { mutableStateOf(false) }
    var showReportConfirmDialog by remember { mutableStateOf(false) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val picked = readPickedImage(context, uri)
                if (picked != null) {
                    viewModel.uploadReplyImage(
                        bytes = picked.bytes,
                        fileName = picked.fileName,
                        mimeType = picked.mimeType,
                    )
                } else {
                    snackbarHostState.showSnackbar("无法读取所选图片")
                }
            }
        }
    }

    LaunchedEffect(topicId) {
        viewModel.loadTopic(topicId)
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is TopicUiEvent.ShowSnackbar -> {
                    val result = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = event.actionLabel,
                        duration = SnackbarDuration.Short,
                    )
                    if (event.requireLogin && result == SnackbarResult.ActionPerformed) {
                        onLoginClick()
                    }
                }
                TopicUiEvent.TopicIgnored -> onBack()
                TopicUiEvent.ReplySent -> {
                    viewModel.setReplyBarExpanded(false)
                }
            }
        }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisible >= totalItems - 3
        }
    }

    LaunchedEffect(shouldLoadMore, uiState.hasMorePages, uiState.isLoadingMore) {
        if (shouldLoadMore && uiState.hasMorePages && !uiState.isLoadingMore) {
            viewModel.loadNextPage()
        }
    }

    DisposableEffect(viewModel) {
        onDispose { viewModel.flushDraftNow() }
    }

    val scrollBehavior = if (uiState.settings.scrollToCollapseTopBar) {
        TopAppBarDefaults.enterAlwaysScrollBehavior()
    } else {
        TopAppBarDefaults.pinnedScrollBehavior()
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            V2erTopBar(
                title = uiState.detail?.title?.takeIf { it.isNotBlank() } ?: "主题详情",
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                onDoubleTap = {
                    scope.launch { listState.animateScrollToItem(0) }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.toggleStar() },
                        enabled = !uiState.isPerformingAction,
                    ) {
                        Icon(
                            imageVector = if (uiState.actionState.isStarred) {
                                Icons.Rounded.Star
                            } else {
                                Icons.Outlined.StarBorder
                            },
                            contentDescription = if (uiState.actionState.isStarred) "取消收藏" else "收藏主题",
                            tint = if (uiState.actionState.isStarred) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "更多操作",
                            )
                        }
                        TopicOverflowMenu(
                            expanded = showOverflowMenu,
                            uiState = uiState,
                            onDismiss = { showOverflowMenu = false },
                            onReplyTopic = {
                                showOverflowMenu = false
                                viewModel.setReplyBarExpanded(true)
                            },
                            onToggleStar = {
                                showOverflowMenu = false
                                viewModel.toggleStar()
                            },
                            onThankOp = {
                                showOverflowMenu = false
                                viewModel.thankTopic()
                            },
                            onAppend = {
                                showOverflowMenu = false
                                onAppendClick(topicId)
                            },
                            onToggleScanOrder = {
                                showOverflowMenu = false
                                viewModel.toggleScanInReverse()
                            },
                            onIgnore = {
                                showOverflowMenu = false
                                showIgnoreConfirmDialog = true
                            },
                            onReport = {
                                showOverflowMenu = false
                                showReportConfirmDialog = true
                            },
                            onSticky = {
                                showOverflowMenu = false
                                viewModel.stickyTopic()
                            },
                            onFade = {
                                showOverflowMenu = false
                                viewModel.fadeTopic()
                            },
                            onShare = {
                                showOverflowMenu = false
                                shareTopic(context, topicId, uiState.detail)
                            },
                            onOpenInBrowser = {
                                showOverflowMenu = false
                                val url = uiState.detail?.topicUrl?.takeIf { it.isNotBlank() }
                                    ?: "https://www.v2ex.com/t/$topicId"
                                onOpenUrl(url)
                            },
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            if (!uiState.settings.hideReplyButton && !uiState.isReplyBarExpanded && uiState.detail != null) {
                FloatingActionButton(
                    onClick = { viewModel.setReplyBarExpanded(true) },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "回复主题",
                    )
                }
            }
        },
        bottomBar = {
            AnimatedVisibility(visible = uiState.isReplyBarExpanded && uiState.detail != null) {
                InlineReplyBar(
                    replyInput = uiState.replyInput,
                    mentionSuggestions = uiState.mentionSuggestions,
                    isSending = uiState.isSendingReply,
                    isUploadingImage = uiState.isUploadingImage,
                    onInputChange = viewModel::updateReplyInput,
                    onSelectMention = viewModel::selectMentionSuggestion,
                    onPickImage = {
                        imagePickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onSend = viewModel::sendReply,
                    onCollapse = { viewModel.setReplyBarExpanded(false) },
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                uiState.isLoading && uiState.detail == null -> {
                    LoadingState(message = "正在加载主题...")
                }
                uiState.errorMessage != null && uiState.detail == null -> {
                    ErrorState(
                        message = uiState.errorMessage.orEmpty(),
                        onRetry = viewModel::refresh,
                    )
                }
                uiState.detail != null -> {
                    val detail = uiState.detail!!
                    PullToRefreshBox(
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = viewModel::refresh,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 88.dp),
                        ) {
                            if (uiState.isSyncingFresh && uiState.isShowingCachedTopic) {
                                item(key = "sync_indicator", contentType = "sync_indicator") {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }

                            item(key = "topic_header", contentType = "topic_header") {
                                TopicHeaderSection(
                                    detail = detail,
                                    onAuthorClick = {
                                        if (detail.authorName.isNotBlank()) {
                                            onMemberClick(detail.authorName)
                                        }
                                    },
                                    onNodeClick = {
                                        if (detail.nodeName.isNotBlank()) {
                                            onNodeClick(detail.nodeName)
                                        }
                                    },
                                )
                            }

                            if (detail.hasProblem) {
                                item(key = "topic_problem", contentType = "topic_problem") {
                                    TopicProblemCard(
                                        title = detail.problemTitle,
                                        tips = detail.problemTips,
                                    )
                                }
                            }

                            if (detail.contentHtml.isNotBlank()) {
                                item(key = "topic_body", contentType = "topic_body") {
                                    TopicHtmlWebView(
                                        html = detail.contentHtml,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                        onImageClick = onOpenGallery,
                                        onLinkClick = onOpenUrl,
                                    )
                                }
                            }

                            if (detail.appendices.isNotEmpty()) {
                                items(
                                    items = detail.appendices,
                                    key = { appendix -> "appendix_${appendix.index}" },
                                    contentType = { "appendix" },
                                ) { appendix ->
                                    TopicAppendixItem(
                                        appendix = appendix,
                                        onMemberClick = viewModel::openMentionedReplies,
                                        onLinkClick = onOpenUrl,
                                        onImageClick = onOpenGallery,
                                    )
                                }
                            }

                            item(key = "reply_sort_header", contentType = "reply_sort_header") {
                                HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
                                ReplySortHeader(
                                    replyCount = maxOf(detail.replyCount, uiState.replies.size),
                                    sortOrder = uiState.replySortOrder,
                                    isScanInReverse = uiState.isScanInReverse,
                                    onlyOp = uiState.onlyOp,
                                    onSortOrderChange = viewModel::setReplySortOrder,
                                    onToggleOnlyOp = viewModel::toggleOnlyOp,
                                    onToggleReverse = viewModel::toggleScanInReverse,
                                )
                                HorizontalDivider()
                            }

                            val sortedReplies = uiState.sortedReplies
                            if (sortedReplies.isEmpty()) {
                                item(key = "empty_replies", contentType = "empty_replies") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(180.dp),
                                    ) {
                                        EmptyState(message = if (uiState.onlyOp) "暂无楼主回复" else "暂无回复")
                                    }
                                }
                            } else {
                                items(
                                    items = sortedReplies,
                                    key = { reply -> reply.id.ifBlank { "reply_${reply.floor}" } },
                                    contentType = { "reply" },
                                ) { reply ->
                                    val isOp = reply.isOp ||
                                        (detail.authorName.isNotBlank() &&
                                            reply.authorName.equals(detail.authorName, ignoreCase = true))
                                    ReplyItemRow(
                                        reply = reply,
                                        isOp = isOp,
                                        highlightOp = uiState.settings.highlightOpReply,
                                        longPressToThank = uiState.settings.longPressToThank,
                                        isThankPending = reply.id in uiState.pendingThankReplyIds,
                                        onAuthorClick = { onMemberClick(reply.authorName) },
                                        onMentionMemberClick = viewModel::openMentionedReplies,
                                        onLinkClick = onOpenUrl,
                                        onImageClick = onOpenGallery,
                                        onThank = { viewModel.thankReply(reply) },
                                        onLongPressThankHint = viewModel::notifyLongPressThankHint,
                                        onReplyToAuthor = { viewModel.mentionUserInReply(reply.authorName) },
                                        onIgnoreReply = { viewModel.ignoreReply(reply) },
                                    )
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                    )
                                }

                                item(key = "load_more_footer", contentType = "load_more_footer") {
                                    LoadMoreFooter(
                                        isLoading = uiState.isLoadingMore,
                                        hasMore = uiState.hasMorePages,
                                        errorMessage = uiState.loadMoreError,
                                        noMoreText = "已加载全部回复",
                                        onRetry = viewModel::loadNextPage,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val sheetMember = uiState.mentionedSheetMember
    if (!sheetMember.isNullOrBlank()) {
        val isTopicAuthor = uiState.detail?.authorName.equals(sheetMember, ignoreCase = true)
        MentionedReplyBottomSheet(
            username = sheetMember,
            replies = uiState.mentionedSheetReplies,
            isTopicAuthor = isTopicAuthor,
            hasMorePages = uiState.hasMorePages,
            onDismiss = viewModel::dismissMentionedReplies,
            onMemberProfileClick = onMemberClick,
            onNestedMemberClick = viewModel::openMentionedReplies,
            onLocateReply = { targetFloor ->
                val detail = uiState.detail ?: return@MentionedReplyBottomSheet
                val replyIndex = uiState.sortedReplies.indexOfFirst { it.floor == targetFloor }
                if (replyIndex >= 0) {
                    var headerItemsCount = 1 // topic_header
                    if (uiState.isSyncingFresh && uiState.isShowingCachedTopic) headerItemsCount++
                    if (detail.hasProblem) headerItemsCount++
                    if (detail.contentHtml.isNotBlank()) headerItemsCount++
                    headerItemsCount += detail.appendices.size
                    headerItemsCount++ // reply_sort_header
                    scope.launch {
                        listState.animateScrollToItem(headerItemsCount + replyIndex)
                    }
                }
            },
            onLinkClick = onOpenUrl,
            onImageClick = onOpenGallery,
        )
    }

    if (showIgnoreConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showIgnoreConfirmDialog = false },
            title = { Text(text = "忽略主题") },
            text = { Text(text = "确定要忽略此主题吗？忽略后该主题将不再出现在列表中。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showIgnoreConfirmDialog = false
                        viewModel.ignoreTopic()
                    },
                ) {
                    Text(text = "忽略")
                }
            },
            dismissButton = {
                TextButton(onClick = { showIgnoreConfirmDialog = false }) {
                    Text(text = "取消")
                }
            },
        )
    }

    if (showReportConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showReportConfirmDialog = false },
            title = { Text(text = "举报主题") },
            text = { Text(text = "确定要向管理员举报此主题吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showReportConfirmDialog = false
                        viewModel.reportTopic()
                    },
                ) {
                    Text(text = "举报")
                }
            },
            dismissButton = {
                TextButton(onClick = { showReportConfirmDialog = false }) {
                    Text(text = "取消")
                }
            },
        )
    }
}

@Composable
private fun TopicOverflowMenu(
    expanded: Boolean,
    uiState: TopicUiState,
    onDismiss: () -> Unit,
    onReplyTopic: () -> Unit,
    onToggleStar: () -> Unit,
    onThankOp: () -> Unit,
    onAppend: () -> Unit,
    onToggleScanOrder: () -> Unit,
    onIgnore: () -> Unit,
    onReport: () -> Unit,
    onSticky: () -> Unit,
    onFade: () -> Unit,
    onShare: () -> Unit,
    onOpenInBrowser: () -> Unit,
) {
    val actionState = uiState.actionState
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        DropdownMenuItem(
            text = { Text("回复主题") },
            onClick = onReplyTopic,
        )
        DropdownMenuItem(
            text = { Text(if (actionState.isStarred) "取消收藏" else "收藏主题") },
            onClick = onToggleStar,
        )
        DropdownMenuItem(
            text = { Text(if (actionState.isThanked) "已感谢作者" else "感谢作者") },
            enabled = !actionState.isThanked,
            onClick = onThankOp,
        )
        if (actionState.canAppend) {
            DropdownMenuItem(
                text = { Text("添加附言") },
                onClick = onAppend,
            )
        }
        DropdownMenuItem(
            text = { Text(if (uiState.isScanInReverse) "切换正序浏览" else "切换倒序浏览") },
            onClick = onToggleScanOrder,
        )
        DropdownMenuItem(
            text = { Text("忽略主题") },
            onClick = onIgnore,
        )
        if (actionState.canReport || !actionState.reportUrl.isNullOrBlank()) {
            DropdownMenuItem(
                text = { Text(if (actionState.isReported) "已举报" else "举报主题") },
                enabled = !actionState.isReported,
                onClick = onReport,
            )
        }
        if (actionState.canSticky) {
            DropdownMenuItem(
                text = { Text("置顶主题") },
                onClick = onSticky,
            )
        }
        if (actionState.canFade) {
            DropdownMenuItem(
                text = { Text("下沉主题") },
                onClick = onFade,
            )
        }
        DropdownMenuItem(
            text = { Text("分享主题") },
            onClick = onShare,
        )
        DropdownMenuItem(
            text = { Text("在浏览器打开") },
            onClick = onOpenInBrowser,
        )
    }
}

@Composable
private fun TopicHeaderSection(
    detail: TopicDetail,
    onAuthorClick: () -> Unit,
    onNodeClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UserAvatar(
                avatarUrl = detail.authorAvatar,
                contentDescription = detail.authorName,
                size = 38.dp,
                onClick = onAuthorClick,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = detail.authorName.ifBlank { "匿名用户" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(onClick = onAuthorClick),
                )
                val metaParts = buildList {
                    if (detail.createdTime.isNotBlank()) add(detail.createdTime)
                    if (detail.viewCount > 0) add("${detail.viewCount} 次点击")
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val nodeLabel = detail.nodeTitle.ifBlank { detail.nodeName }
            if (nodeLabel.isNotBlank()) {
                AssistChip(
                    onClick = onNodeClick,
                    label = {
                        Text(
                            text = nodeLabel,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    },
                )
            }
        }

        Text(
            text = detail.title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun TopicProblemCard(
    title: String,
    tips: List<String>,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (title.isNotBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            tips.forEach { tip ->
                Text(
                    text = "• $tip",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

@Composable
private fun TopicAppendixItem(
    appendix: TopicAppendix,
    onMemberClick: (String) -> Unit,
    onLinkClick: (String) -> Unit,
    onImageClick: (List<String>, Int) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "附言 ${appendix.index}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                if (appendix.meta.isNotBlank()) {
                    Text(
                        text = appendix.meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ReplyRichText(
                html = appendix.contentHtml,
                onMemberClick = onMemberClick,
                onLinkClick = onLinkClick,
                onImageClick = onImageClick,
            )
        }
    }
}

@Composable
private fun ReplySortHeader(
    replyCount: Int,
    sortOrder: ReplySortOrder,
    isScanInReverse: Boolean,
    onlyOp: Boolean,
    onSortOrderChange: (ReplySortOrder) -> Unit,
    onToggleOnlyOp: () -> Unit,
    onToggleReverse: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "回复 ($replyCount)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        FilterChip(
            selected = onlyOp,
            onClick = onToggleOnlyOp,
            label = { Text(text = "只看楼主", style = MaterialTheme.typography.labelMedium) },
        )
        FilterChip(
            selected = sortOrder == ReplySortOrder.BY_TIME,
            onClick = { onSortOrderChange(ReplySortOrder.BY_TIME) },
            label = { Text(text = "时间", style = MaterialTheme.typography.labelMedium) },
        )
        FilterChip(
            selected = sortOrder == ReplySortOrder.BY_POPULAR,
            onClick = { onSortOrderChange(ReplySortOrder.BY_POPULAR) },
            label = { Text(text = "热门", style = MaterialTheme.typography.labelMedium) },
        )
        TextButton(
            onClick = onToggleReverse,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.SwapVert,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(2.dp))
            Text(
                text = if (isScanInReverse) "倒序" else "正序",
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReplyItemRow(
    reply: TopicReply,
    isOp: Boolean,
    highlightOp: Boolean,
    longPressToThank: Boolean,
    isThankPending: Boolean,
    onAuthorClick: () -> Unit,
    onMentionMemberClick: (String) -> Unit,
    onLinkClick: (String) -> Unit,
    onImageClick: (List<String>, Int) -> Unit,
    onThank: () -> Unit,
    onLongPressThankHint: () -> Unit,
    onReplyToAuthor: () -> Unit,
    onIgnoreReply: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    val containerColor = if (highlightOp && isOp) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surface
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(containerColor)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UserAvatar(
                avatarUrl = reply.authorAvatar,
                contentDescription = reply.authorName,
                size = 30.dp,
                onClick = onAuthorClick,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = reply.authorName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(onClick = onAuthorClick),
                    )
                    if (isOp) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "OP",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Text(
                        text = "#${reply.floor}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (reply.time.isNotBlank()) {
                    Text(
                        text = reply.time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            enabled = !isThankPending,
                            onClick = {
                                if (longPressToThank) {
                                    onLongPressThankHint()
                                } else {
                                    onThank()
                                }
                            },
                            onLongClick = {
                                onThank()
                            },
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = if (reply.isThanked) {
                            Icons.Rounded.Favorite
                        } else {
                            Icons.Outlined.FavoriteBorder
                        },
                        contentDescription = "感谢回复",
                        tint = if (reply.isThanked) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp),
                    )
                    if (reply.thanksCount > 0) {
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = reply.thanksCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (reply.isThanked) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }

                IconButton(
                    onClick = onReplyToAuthor,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Reply,
                        contentDescription = "回复该楼层",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Box {
                    IconButton(
                        onClick = { showMenu = true },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "回复操作",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("回复 @${reply.authorName}") },
                            onClick = {
                                showMenu = false
                                onReplyToAuthor()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("忽略此回复") },
                            onClick = {
                                showMenu = false
                                onIgnoreReply()
                            },
                        )
                    }
                }
            }
        }

        ReplyRichText(
            html = reply.contentHtml,
            modifier = Modifier.padding(start = 40.dp),
            onMemberClick = onMentionMemberClick,
            onLinkClick = onLinkClick,
            onImageClick = onImageClick,
        )
    }
}

@Composable
private fun InlineReplyBar(
    replyInput: String,
    mentionSuggestions: List<String>,
    isSending: Boolean,
    isUploadingImage: Boolean,
    onInputChange: (String) -> Unit,
    onSelectMention: (String) -> Unit,
    onPickImage: () -> Unit,
    onSend: () -> Unit,
    onCollapse: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    Surface(
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (mentionSuggestions.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(
                        items = mentionSuggestions,
                        key = { it },
                    ) { username ->
                        SuggestionChip(
                            onClick = { onSelectMention(username) },
                            label = { Text(text = "@$username") },
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                IconButton(
                    onClick = onCollapse,
                    enabled = !isSending,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "收起回复栏",
                    )
                }

                IconButton(
                    onClick = onPickImage,
                    enabled = !isUploadingImage && !isSending,
                ) {
                    if (isUploadingImage) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AddPhotoAlternate,
                            contentDescription = "上传图片",
                        )
                    }
                }

                OutlinedTextField(
                    value = replyInput,
                    onValueChange = onInputChange,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    placeholder = { Text(text = "输入回复，支持 @用户名...") },
                    maxLines = 4,
                    enabled = !isSending,
                )

                IconButton(
                    onClick = onSend,
                    enabled = !isSending && replyInput.isNotBlank(),
                ) {
                    if (isSending) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "发送回复",
                            tint = if (replyInput.isNotBlank()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
    }
}

private data class PickedImageData(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String,
)

private suspend fun readPickedImage(context: Context, uri: Uri): PickedImageData? =
    withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val mimeType = resolver.getType(uri) ?: "image/jpeg"
            val fileName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
                ?: "upload.jpg"
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
            PickedImageData(bytes = bytes, fileName = fileName, mimeType = mimeType)
        }.getOrNull()
    }

private fun shareTopic(context: Context, topicId: String, detail: TopicDetail?) {
    val url = detail?.topicUrl?.takeIf { it.isNotBlank() } ?: "https://www.v2ex.com/t/$topicId"
    val title = detail?.title.orEmpty()
    val text = if (title.isNotBlank()) "$title\n$url" else url
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "分享主题"))
}
