package me.ghui.v2er.v3.feature.feed.home

import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NodeNavGroup
import me.ghui.v2er.v3.core.model.StarredNodeItem
import me.ghui.v2er.v3.core.model.TopicSummary
import me.ghui.v2er.v3.core.model.UserSession
import me.ghui.v2er.v3.core.model.XnaItem

enum class HomeBottomTab(val label: String) {
    NEWS("最新"),
    MESSAGES("消息"),
    DISCOVER("发现"),
    STAR("收藏"),
}

data class NewsTabState(
    val selectedTab: HomeTab = HomeTab.ALL,
    val items: List<TopicSummary> = emptyList(),
    val currentPage: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val loadMoreError: String? = null,
)

data class DiscoverTabState(
    val subTab: Int = 0,
    val xnaItems: List<XnaItem> = emptyList(),
    val xnaPage: Int = 0,
    val xnaHasMore: Boolean = false,
    val xnaLoading: Boolean = false,
    val xnaRefreshing: Boolean = false,
    val xnaLoadingMore: Boolean = false,
    val xnaError: String? = null,
    val xnaLoadMoreError: String? = null,
    val nodeNavGroups: List<NodeNavGroup> = emptyList(),
    val nodeNavLoading: Boolean = false,
    val nodeNavRefreshing: Boolean = false,
    val nodeNavError: String? = null,
)

data class StarTabState(
    val subTab: Int = 0,
    val topics: List<TopicSummary> = emptyList(),
    val topicsPage: Int = 0,
    val topicsHasMore: Boolean = false,
    val topicsLoading: Boolean = false,
    val topicsRefreshing: Boolean = false,
    val topicsLoadingMore: Boolean = false,
    val topicsError: String? = null,
    val topicsLoadMoreError: String? = null,
    val nodes: List<StarredNodeItem> = emptyList(),
    val nodesLoading: Boolean = false,
    val nodesRefreshing: Boolean = false,
    val nodesError: String? = null,
)

data class CheckInUiState(
    val info: DailyCheckInInfo? = null,
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
)

data class HomeUiState(
    val selectedBottomTab: HomeBottomTab = HomeBottomTab.NEWS,
    val session: UserSession? = null,
    val settings: AppSettings = AppSettings(),
    val unreadCount: Int = 0,
    val vshareVersion: Int = 0,
    val readTopicIds: Set<String> = emptySet(),
    val newsState: NewsTabState = NewsTabState(),
    val newsStatesByTab: Map<HomeTab, NewsTabState> = emptyMap(),
    val discoverState: DiscoverTabState = DiscoverTabState(),
    val starState: StarTabState = StarTabState(),
    val checkInState: CheckInUiState = CheckInUiState(),
    val snackbarMessage: String? = null,
) {
    val isLoggedIn: Boolean
        get() = session?.isLoggedIn == true
}
