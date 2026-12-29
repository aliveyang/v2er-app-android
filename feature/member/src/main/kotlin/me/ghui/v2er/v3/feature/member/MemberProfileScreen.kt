package me.ghui.v2er.v3.feature.member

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.model.UserProfile
import me.ghui.v2er.v3.core.model.UserReplyItem
import me.ghui.v2er.v3.core.model.UserTopicItem
import me.ghui.v2er.v3.core.ui.component.EmptyState
import me.ghui.v2er.v3.core.ui.component.ErrorState
import me.ghui.v2er.v3.core.ui.component.LoadingState
import me.ghui.v2er.v3.core.ui.component.UserAvatar
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v3.core.ui.html.ReplyRichText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberProfileScreen(
    username: String,
    onBack: () -> Unit,
    onTopicClick: (String) -> Unit,
    onNodeClick: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onLoginClick: () -> Unit,
    viewModel: MemberProfileViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(username) {
        viewModel.load(username = username)
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is MemberProfileEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                MemberProfileEvent.RequireLogin -> onLoginClick()
            }
        }
    }

    val displayName = uiState.profile?.username?.ifBlank { username } ?: username

    Scaffold(
        topBar = {
            V2erTopBar(
                title = displayName,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "刷新",
                        )
                    }
                },
                onDoubleTap = {
                    scope.launch {
                        listState.animateScrollToItem(0)
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                uiState.isLoading && uiState.profile == null -> {
                    LoadingState(message = "正在加载用户资料...")
                }

                uiState.errorMessage != null && uiState.profile == null -> {
                    ErrorState(
                        message = uiState.errorMessage.orEmpty(),
                        onRetry = { viewModel.load(username = username, force = true) },
                    )
                }

                uiState.profile != null -> {
                    val profile = uiState.profile!!
                    PullToRefreshBox(
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = { viewModel.refresh() },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 24.dp),
                        ) {
                            item(key = "member_header") {
                                MemberHeaderSection(
                                    profile = profile,
                                    isSelf = uiState.isSelf,
                                    isMutatingFollow = uiState.isMutatingFollow,
                                    isMutatingBlock = uiState.isMutatingBlock,
                                    onToggleFollow = { viewModel.toggleFollow() },
                                    onToggleBlock = { viewModel.toggleBlock() },
                                    onOpenUrl = onOpenUrl,
                                )
                            }

                            item(key = "member_tabs") {
                                val selectedIndex = when (uiState.selectedTab) {
                                    MemberTab.TOPICS -> 0
                                    MemberTab.REPLIES -> 1
                                }
                                PrimaryTabRow(selectedTabIndex = selectedIndex) {
                                    Tab(
                                        selected = uiState.selectedTab == MemberTab.TOPICS,
                                        onClick = { viewModel.selectTab(MemberTab.TOPICS) },
                                        text = { Text("主题 (${profile.topics.size})") },
                                    )
                                    Tab(
                                        selected = uiState.selectedTab == MemberTab.REPLIES,
                                        onClick = { viewModel.selectTab(MemberTab.REPLIES) },
                                        text = { Text("回复 (${profile.replies.size})") },
                                    )
                                }
                            }

                            when (uiState.selectedTab) {
                                MemberTab.TOPICS -> {
                                    if (profile.topics.isEmpty()) {
                                        item(key = "member_topics_empty") {
                                            EmptyState(
                                                message = "暂无公开主题",
                                                modifier = Modifier.height(240.dp),
                                            )
                                        }
                                    } else {
                                        items(
                                            items = profile.topics,
                                            key = { "topic_${it.id}" },
                                        ) { item ->
                                            MemberTopicRow(
                                                item = item,
                                                onClick = { onTopicClick(item.id) },
                                                onNodeClick = {
                                                    if (item.nodeName.isNotBlank()) {
                                                        onNodeClick(item.nodeName)
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }

                                MemberTab.REPLIES -> {
                                    if (profile.replies.isEmpty()) {
                                        item(key = "member_replies_empty") {
                                            EmptyState(
                                                message = "暂无公开回复",
                                                modifier = Modifier.height(240.dp),
                                            )
                                        }
                                    } else {
                                        items(
                                            count = profile.replies.size,
                                            key = { index -> "reply_${index}_${profile.replies[index].topicId}" },
                                            contentType = { "member_reply" },
                                        ) { index ->
                                            val reply = profile.replies[index]
                                            MemberReplyRow(
                                                item = reply,
                                                onTopicClick = {
                                                    if (reply.topicId.isNotBlank()) {
                                                        onTopicClick(reply.topicId)
                                                    } else if (reply.topicLink.isNotBlank()) {
                                                        onOpenUrl(normalizeExternalUrl(reply.topicLink))
                                                    }
                                                },
                                                onOpenUrl = onOpenUrl,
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemberHeaderSection(
    profile: UserProfile,
    isSelf: Boolean,
    isMutatingFollow: Boolean,
    isMutatingBlock: Boolean,
    onToggleFollow: () -> Unit,
    onToggleBlock: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                UserAvatar(
                    avatarUrl = profile.avatar,
                    contentDescription = profile.username,
                    size = 64.dp,
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = profile.username,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (profile.isOnline) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary),
                                    )
                                    Text(
                                        text = "在线",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                        }
                    }

                    val joinInfo = remember(profile.description, profile.userId, profile.createdEpochSeconds) {
                        buildJoinInfo(profile)
                    }
                    if (joinInfo.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = joinInfo,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (profile.tagline.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = profile.tagline.trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            if (profile.bio.isNotBlank() && profile.bio.trim() != profile.tagline.trim()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = profile.bio.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val hasMetaLinks = profile.location.isNotBlank() ||
                profile.website.isNotBlank() ||
                profile.github.isNotBlank() ||
                profile.twitter.isNotBlank()

            if (hasMetaLinks) {
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (profile.location.isNotBlank()) {
                        AssistChip(
                            onClick = {},
                            enabled = false,
                            label = { Text(profile.location.trim()) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.LocationOn,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
                    if (profile.website.isNotBlank()) {
                        val websiteUrl = normalizeExternalUrl(profile.website)
                        AssistChip(
                            onClick = { onOpenUrl(websiteUrl) },
                            label = {
                                Text(
                                    text = profile.website.trim()
                                        .removePrefix("https://")
                                        .removePrefix("http://"),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Language,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
                    if (profile.github.isNotBlank()) {
                        val handle = profile.github.trim().removePrefix("@")
                        AssistChip(
                            onClick = { onOpenUrl("https://github.com/$handle") },
                            label = { Text("GitHub: $handle") },
                        )
                    }
                    if (profile.twitter.isNotBlank()) {
                        val handle = profile.twitter.trim().removePrefix("@")
                        AssistChip(
                            onClick = { onOpenUrl("https://x.com/$handle") },
                            label = { Text("X: @$handle") },
                        )
                    }
                }
            }

            if (!isSelf) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (profile.isFollowed) {
                        FilledTonalButton(
                            onClick = onToggleFollow,
                            enabled = !isMutatingFollow,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "已关注")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onToggleFollow,
                            enabled = !isMutatingFollow,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PersonAdd,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "特别关注")
                        }
                    }

                    OutlinedButton(
                        onClick = onToggleBlock,
                        enabled = !isMutatingBlock,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Block,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = if (profile.isBlocked) "取消屏蔽" else "屏蔽")
                    }
                }
            }
        }
    }
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun MemberTopicRow(
    item: UserTopicItem,
    onClick: () -> Unit,
    onNodeClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                val nodeLabel = item.nodeTitle.ifBlank { item.nodeName }
                if (nodeLabel.isNotBlank()) {
                    val shape = RoundedCornerShape(6.dp)
                    Surface(
                        shape = shape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(shape)
                            .clickable(onClick = onNodeClick),
                    ) {
                        Text(
                            text = nodeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                if (item.time.isNotBlank()) {
                    Text(
                        text = item.time,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (item.replyCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            text = item.replyCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

@Composable
private fun MemberReplyRow(
    item: UserReplyItem,
    onTopicClick: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onTopicClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = item.topicTitle.ifBlank { "查看原帖" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (item.time.isNotBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = item.time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (item.contentHtml.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ReplyRichText(
                        html = item.contentHtml,
                        onMemberClick = { member ->
                            onOpenUrl("https://www.v2ex.com/member/$member")
                        },
                        onLinkClick = onOpenUrl,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

private val joinDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

private fun buildJoinInfo(profile: UserProfile): String {
    if (profile.description.isNotBlank()) {
        return profile.description.trim()
    }
    return buildString {
        if (profile.userId.isNotBlank()) {
            append("V2EX 第 ${profile.userId} 号会员")
        }
        if (profile.createdEpochSeconds > 0L) {
            val formattedDate = runCatching {
                Instant.ofEpochSecond(profile.createdEpochSeconds)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()
                    .format(joinDateFormatter)
            }.getOrNull()
            if (!formattedDate.isNullOrBlank()) {
                if (isNotEmpty()) append("，")
                append("加入于 $formattedDate")
            }
        }
    }
}

private fun normalizeExternalUrl(raw: String): String {
    val trimmed = raw.trim()
    return when {
        trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("//") -> "https:$trimmed"
        trimmed.startsWith("/") -> "https://www.v2ex.com$trimmed"
        else -> "https://$trimmed"
    }
}
