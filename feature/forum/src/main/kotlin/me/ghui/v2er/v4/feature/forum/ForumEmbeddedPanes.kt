package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.ghui.v2er.v3.core.ui.component.V2erDivider
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge

@Composable
internal fun ForumBoardsPane(
    site: ForumSite?,
    @Suppress("UNUSED_PARAMETER") challengeBridge: ChallengeBridge,
    onBoardClick: (SiteId, BoardRef) -> Unit,
    modifier: Modifier = Modifier,
    scrollToTopSignal: Int = 0,
    topContentPadding: Dp = 0.dp,
    indicatorTopPadding: Dp = topContentPadding,
    bottomContentPadding: Dp = 12.dp,
    listScrollConnection: NestedScrollConnection? = null,
    headerHeightPx: Float = 0f,
    onNearTopChanged: (Boolean) -> Unit = {},
    feedViewModel: ForumFeedViewModel = hiltViewModel(),
) {
    val siteId = site?.descriptor?.id
    if (site == null || siteId == null) {
        LaunchedEffect(Unit) { onNearTopChanged(true) }
        ForumLoading(modifier = modifier.padding(top = topContentPadding, bottom = bottomContentPadding))
        return
    }

    val controller = feedViewModel.boardsControllerFor(site)
    val phase by controller.phase.collectAsStateWithLifecycle()
    LaunchedEffect(siteId, controller) {
        controller.ensureLoaded()
    }

    ForumEmbeddedPagedPane(
        paneKey = siteId,
        phase = phase,
        emptyMessage = "暂无版块",
        onRefresh = { controller.load(forceRefresh = true) },
        useListSkeleton = false,
        scrollToTopSignal = scrollToTopSignal,
        topContentPadding = topContentPadding,
        indicatorTopPadding = indicatorTopPadding,
        bottomContentPadding = bottomContentPadding,
        listScrollConnection = listScrollConnection,
        headerHeightPx = headerHeightPx,
        onNearTopChanged = onNearTopChanged,
        modifier = modifier,
        readyContent = { ready, listState ->
            ForumBoardGroupsContent(
                siteId = siteId,
                groups = ready.items,
                onBoardClick = onBoardClick,
                listState = listState,
                modifier = if (listScrollConnection != null) {
                    Modifier.nestedScroll(listScrollConnection)
                } else {
                    Modifier
                },
                contentPadding = PaddingValues(
                    start = 14.dp,
                    end = 14.dp,
                    top = topContentPadding + 10.dp,
                    bottom = bottomContentPadding,
                ),
            )
        },
    )
}

@Composable
internal fun ForumNotificationsPane(
    site: ForumSite?,
    account: UserAccount?,
    @Suppress("UNUSED_PARAMETER") challengeBridge: ChallengeBridge,
    @Suppress("UNUSED_PARAMETER") onUnreadCountChanged: (SiteId, Int) -> Unit,
    onOpenTopic: (SiteId, String, Int?) -> Unit,
    onOpenUrl: (String) -> Unit,
    onLoginClick: (SiteId) -> Unit,
    modifier: Modifier = Modifier,
    scrollToTopSignal: Int = 0,
    topContentPadding: Dp = 0.dp,
    indicatorTopPadding: Dp = topContentPadding,
    bottomContentPadding: Dp = 12.dp,
    listScrollConnection: NestedScrollConnection? = null,
    headerHeightPx: Float = 0f,
    onNearTopChanged: (Boolean) -> Unit = {},
    feedViewModel: ForumFeedViewModel = hiltViewModel(),
) {
    val siteId = site?.descriptor?.id
    if (site == null || siteId == null) {
        LaunchedEffect(Unit) { onNearTopChanged(true) }
        ForumLoading(modifier = modifier.padding(top = topContentPadding, bottom = bottomContentPadding))
        return
    }
    if (site.notifications == null) {
        LaunchedEffect(Unit) { onNearTopChanged(true) }
        ForumEmptyState(
            message = "${site.descriptor.displayName} 暂不支持通知",
            modifier = modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
        )
        return
    }

    val controller = feedViewModel.notificationsControllerFor(site, account)
    val phase by controller.phase.collectAsStateWithLifecycle()
    val scopeKey = PaneScopeKey.forAccount(siteId, account)
    LaunchedEffect(scopeKey, controller) {
        if (account != null) {
            controller.ensureLoaded()
        }
    }

    ForumEmbeddedPagedPane(
        paneKey = scopeKey,
        phase = if (account == null) PagedContentPhase.AuthRequired else phase,
        emptyMessage = "暂无新通知",
        loginPromptMessage = "登录 ${site.descriptor.displayName} 后查看消息通知",
        onLoginClick = { onLoginClick(siteId) },
        onRefresh = { controller.load(forceRefresh = true) },
        onLoadMore = controller::loadMore,
        scrollToTopSignal = scrollToTopSignal,
        topContentPadding = topContentPadding,
        indicatorTopPadding = indicatorTopPadding,
        bottomContentPadding = bottomContentPadding,
        listScrollConnection = listScrollConnection,
        headerHeightPx = headerHeightPx,
        onNearTopChanged = onNearTopChanged,
        modifier = modifier,
        listContent = { ready ->
            items(
                count = ready.items.size,
                key = { index -> "${siteId.value}-notif-${ready.items[index].id}-$index" },
            ) { index ->
                val item = ready.items[index]
                ForumNotificationRow(
                    item = item,
                    onClick = {
                        when {
                            !item.targetTopicId.isNullOrBlank() -> onOpenTopic(siteId, item.targetTopicId!!, item.targetFloor)
                            item.webUrl.isNotBlank() -> onOpenUrl(item.webUrl)
                        }
                    },
                )
                V2erDivider()
            }
        },
    )
}
