package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

    val siteId: SiteId = savedStateHandle.get<String>(ARG_SITE_ID)
        ?.takeIf { it.isNotBlank() }
        ?.let { raw -> runCatching { SiteId(raw) }.getOrNull() }
        ?: siteRegistry.sites.firstOrNull()?.descriptor?.id
        ?: SiteId.V2EX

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
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                val profile = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    memberSource.getMemberProfile(username)
                }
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

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            V2erTopBar(
                title = {
                    Text(
                        text = state.profile?.author?.displayName?.ifBlank { state.username }
                            ?: state.username,
                        style = MaterialTheme.typography.titleMedium,
                    )
                },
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
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    item(key = "member_header") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                ForumAvatar(author = author, size = 64.dp)
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = author.displayName,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "@${author.username}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (profile.joinedLabel.isNotBlank()) {
                                        Text(
                                            text = profile.joinedLabel,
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
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    profile.stats.forEach { stat ->
                                        Column(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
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
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                        if (profile.recentTopics.isNotEmpty()) {
                            Text(
                                text = "近期话题",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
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
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                    }
                }
            }
        }
    }
}
