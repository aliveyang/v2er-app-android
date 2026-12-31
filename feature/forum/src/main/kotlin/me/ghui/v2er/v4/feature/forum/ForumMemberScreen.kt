package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.ui.component.V2erDivider
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.forum.MemberProfile
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import javax.inject.Inject

@HiltViewModel
class ForumMemberViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val siteRegistry: SiteRegistry,
    private val preferencesStore: MultiSitePreferencesStore,
    private val challengeBridge: ChallengeBridge,
    private val sessionGeneration: SiteSessionGeneration? = null,
) : ViewModel() {

    val siteId: SiteId = savedStateHandle.resolveSiteId(ARG_SITE_ID, siteRegistry)

    val username: String = savedStateHandle.get<String>(ARG_USERNAME).orEmpty()

    data class UiState(
        val siteId: SiteId,
        val username: String = "",
        val siteName: String = "",
        val supportsTags: Boolean = false,
        val readTopicIds: Set<String> = emptySet(),
        val profile: MemberProfile? = null,
        val isLoading: Boolean = true,
        val errorMessage: String? = null,
    )

    private val _state = MutableStateFlow(
        UiState(
            siteId = siteId,
            username = username,
            siteName = siteRegistry.find(siteId)?.descriptor?.displayName.orEmpty(),
            supportsTags = siteRegistry.find(siteId)?.descriptor?.capabilities?.supportsTags == true,
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var loadSeq: Long = 0L

    init {
        viewModelScope.launch {
            preferencesStore.observeReadTopicIds(siteId).collect { ids ->
                _state.update { it.copy(readTopicIds = ids) }
            }
        }
        load()
    }

    fun load() {
        val site = siteRegistry.find(siteId)
        if (site == null) {
            _state.update { it.copy(isLoading = false, errorMessage = "站点未注册") }
            return
        }
        val memberSource = site.members
        if (memberSource == null) {
            _state.update { it.copy(isLoading = false, errorMessage = "当前站点暂不支持用户主页") }
            return
        }
        loadJob?.cancel()
        val mySeq = ++loadSeq
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        loadJob = viewModelScope.launch {
            try {
                val profile = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    memberSource.getMemberProfile(username)
                }
                if (loadSeq != mySeq) return@launch
                _state.update {
                    it.copy(
                        profile = profile,
                        isLoading = false,
                        errorMessage = null,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                if (loadSeq != mySeq) return@launch
                _state.update {
                    it.copy(isLoading = false, errorMessage = error.toUserMessage())
                }
            }
        }
    }

    companion object {
        const val ARG_SITE_ID = "siteId"
        const val ARG_USERNAME = "username"
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ForumMemberScreen(
    onBack: () -> Unit,
    onTopicClick: (SiteId, String) -> Unit,
    onOpenBrowser: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ForumMemberViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            V2erTopBar(
                title = state.profile?.author?.displayName?.ifBlank { state.username }
                    ?: state.username,
                scrollBehavior = scrollBehavior,
                onDoubleTap = { scope.launch { listState.animateScrollToItem(0) } },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    val webUrl = state.profile?.webUrl.orEmpty()
                    if (webUrl.isNotBlank()) {
                        IconButton(onClick = { onOpenBrowser(webUrl) }) {
                            Icon(Icons.Outlined.OpenInBrowser, contentDescription = "浏览器打开")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        when {
            state.isLoading -> {
                ForumLoading(modifier = Modifier.padding(innerPadding))
            }

            state.errorMessage != null && state.profile == null -> {
                ForumErrorState(
                    message = state.errorMessage.orEmpty(),
                    modifier = Modifier.padding(innerPadding),
                    onRetry = viewModel::load,
                )
            }

            state.profile == null -> {
                ForumEmptyState(
                    message = "用户不存在",
                    modifier = Modifier.padding(innerPadding),
                )
            }

            else -> {
                val profile = state.profile!!
                val author = profile.author
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(bottom = navBarBottom + 8.dp),
                ) {
                    item(key = "member_header") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ForumAvatar(author = author, size = 52.dp)
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = author.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    val subLine = buildList {
                                        if (author.username.isNotBlank()) add("@${author.username}")
                                        if (profile.joinedLabel.isNotBlank()) add(profile.joinedLabel)
                                    }.joinToString(" · ")
                                    if (subLine.isNotEmpty()) {
                                        Text(
                                            text = subLine,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            if (profile.bio.isNotBlank()) {
                                Text(
                                    text = profile.bio,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }

                            if (profile.stats.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    profile.stats.forEach { stat ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(
                                                text = stat.value,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Text(
                                                text = stat.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        V2erDivider()
                        if (profile.recentTopics.isNotEmpty()) {
                            Text(
                                text = "近期话题",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                    }

                    itemsIndexed(
                        items = profile.recentTopics,
                        key = { index, card -> "${card.id}-$index" },
                    ) { _, card ->
                        TopicCardItem(
                            card = card,
                            isRead = card.id in state.readTopicIds,
                            supportsTags = state.supportsTags,
                            onClick = { onTopicClick(state.siteId, card.id) },
                        )
                        V2erDivider()
                    }
                }
            }
        }
    }
}
