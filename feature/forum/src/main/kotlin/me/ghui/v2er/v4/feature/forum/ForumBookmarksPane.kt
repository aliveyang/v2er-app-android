package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.ghui.v2er.v3.core.ui.component.V2erDivider
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge

@Composable
internal fun ForumBookmarksPane(
    site: ForumSite?,
    account: UserAccount?,
    readTopicIds: Set<String>,
    @Suppress("UNUSED_PARAMETER") challengeBridge: ChallengeBridge,
    onTopicClick: (SiteId, String) -> Unit,
    onAuthorClick: ((SiteId, String) -> Unit)?,
    onBoardClick: (SiteId, String, String) -> Unit,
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
    if (site.bookmarks == null) {
        LaunchedEffect(Unit) { onNearTopChanged(true) }
        ForumEmptyState(
            message = "${site.descriptor.displayName} 暂不支持收藏列表",
            modifier = modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
        )
        return
    }

    val controller = feedViewModel.bookmarksControllerFor(site, account)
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
        emptyMessage = "还没有收藏任何帖子",
        loginPromptMessage = "登录 ${site.descriptor.displayName} 后查看收藏的帖子",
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
                key = { index -> "${siteId.value}-bm-${ready.items[index].id}-$index" },
            ) { index ->
                val card = ready.items[index]
                TopicCardItem(
                    card = card,
                    isRead = card.id in readTopicIds,
                    supportsTags = site.descriptor.capabilities.supportsTags,
                    onClick = { onTopicClick(siteId, card.id) },
                    onAuthorClick = onAuthorClick?.let { cb ->
                        { cb(siteId, card.author.username.ifBlank { card.author.id }) }
                    },
                    onBoardClick = card.board?.let { board ->
                        { onBoardClick(siteId, board.id, board.name) }
                    },
                )
                V2erDivider()
            }
        },
    )
}
