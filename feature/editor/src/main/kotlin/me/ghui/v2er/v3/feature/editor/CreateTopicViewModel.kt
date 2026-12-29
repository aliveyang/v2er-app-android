package me.ghui.v2er.v3.feature.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.EditorRepository
import me.ghui.v2er.v3.core.data.repository.ImgurRepository
import me.ghui.v2er.v3.core.data.repository.NodeRepository
import me.ghui.v2er.v3.core.model.NodeOption
import javax.inject.Inject

data class CreateTopicUiState(
    val title: String = "",
    val content: String = "",
    val selectedNodeName: String = "",
    val selectedNodeTitle: String = "",
    val once: String = "",
    val isBanned: Boolean = false,
    val bannedMessage: String = "",
    val problemTitle: String = "",
    val problemTips: List<String> = emptyList(),
    val allNodes: List<NodeOption> = emptyList(),
    val hotNodeIds: Set<String> = emptySet(),
    val nodeSearchQuery: String = "",
    val isNodePickerVisible: Boolean = false,
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val isUploadingImage: Boolean = false,
    val isLoggedIn: Boolean = false,
    val errorMessage: String? = null,
) {
    val canSubmit: Boolean
        get() = !isLoading &&
            !isSubmitting &&
            !isBanned &&
            once.isNotBlank() &&
            title.isNotBlank() &&
            selectedNodeName.isNotBlank()

    val filteredNodes: List<NodeOption>
        get() {
            val query = nodeSearchQuery.trim()
            if (query.isEmpty()) return allNodes
            return allNodes.filter { option ->
                option.id.contains(query, ignoreCase = true) ||
                    option.text.contains(query, ignoreCase = true)
            }
        }

    val hotNodes: List<NodeOption>
        get() {
            if (hotNodeIds.isEmpty()) return allNodes.filter { it.isHot }.take(12)
            val byId = allNodes.associateBy { it.id }
            return hotNodeIds.mapNotNull { byId[it] }
        }
}

sealed interface CreateTopicUiEvent {
    data class ShowSnackbar(val message: String) : CreateTopicUiEvent
    data class TopicCreated(val topicId: String) : CreateTopicUiEvent
}

@HiltViewModel
class CreateTopicViewModel @Inject constructor(
    private val editorRepository: EditorRepository,
    private val nodeRepository: NodeRepository,
    private val imgurRepository: ImgurRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CreateTopicUiState())
    val uiState: StateFlow<CreateTopicUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<CreateTopicUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<CreateTopicUiEvent> = _events.asSharedFlow()

    private var initialized = false
    private var draftSaveJob: Job? = null

    init {
        viewModelScope.launch {
            authRepository.session.collect { session ->
                _uiState.update { it.copy(isLoggedIn = session?.isLoggedIn == true) }
            }
        }
    }

    fun initialize(initialNodeName: String? = null, forceReload: Boolean = false) {
        if (initialized && !forceReload) return
        initialized = true

        _uiState.update { it.copy(isLoading = true, errorMessage = null) }

        viewModelScope.launch {
            val draftDeferred = async {
                runCatching { editorRepository.topicDraft.first() }.getOrNull()
            }
            val pageDeferred = async {
                runCatching { editorRepository.getCreateTopicPage() }
            }
            val nodesDeferred = async {
                runCatching { nodeRepository.getAllNodes() }.getOrDefault(emptyList())
            }

            val draft = draftDeferred.await()
            val pageResult = pageDeferred.await()
            val nodes = nodesDeferred.await()

            pageResult.onSuccess { page ->
                val hotIds = page.hotNodeIds.toSet()
                val enrichedNodes = nodes.map { node ->
                    if (node.id in hotIds) node.copy(isHot = true) else node
                }

                _uiState.update { state ->
                    val resolvedTitle = state.title.ifEmpty { draft?.title.orEmpty() }
                    val resolvedContent = state.content.ifEmpty { draft?.content.orEmpty() }
                    val preferredNodeName = initialNodeName?.trim().orEmpty()
                        .ifEmpty { state.selectedNodeName }
                        .ifEmpty { draft?.nodeName.orEmpty() }
                    val matchedNode = enrichedNodes.firstOrNull {
                        it.id.equals(preferredNodeName, ignoreCase = true)
                    }

                    state.copy(
                        title = resolvedTitle,
                        content = resolvedContent,
                        selectedNodeName = matchedNode?.id ?: preferredNodeName,
                        selectedNodeTitle = matchedNode?.text ?: preferredNodeName,
                        once = page.once,
                        isBanned = page.isBanned,
                        bannedMessage = page.bannedMessage,
                        problemTitle = page.problemTitle,
                        problemTips = page.problemTips,
                        allNodes = enrichedNodes,
                        hotNodeIds = hotIds,
                        isLoading = false,
                        errorMessage = null,
                    )
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                _uiState.update { state ->
                    val resolvedTitle = state.title.ifEmpty { draft?.title.orEmpty() }
                    val resolvedContent = state.content.ifEmpty { draft?.content.orEmpty() }
                    val preferredNodeName = initialNodeName?.trim().orEmpty()
                        .ifEmpty { state.selectedNodeName }
                        .ifEmpty { draft?.nodeName.orEmpty() }
                    val matchedNode = nodes.firstOrNull {
                        it.id.equals(preferredNodeName, ignoreCase = true)
                    }
                    state.copy(
                        title = resolvedTitle,
                        content = resolvedContent,
                        selectedNodeName = matchedNode?.id ?: preferredNodeName,
                        selectedNodeTitle = matchedNode?.text ?: preferredNodeName,
                        allNodes = nodes,
                        isLoading = false,
                        errorMessage = error.message?.takeIf { it.isNotBlank() } ?: "加载发帖页面失败",
                    )
                }
            }
        }
    }

    fun updateTitle(title: String) {
        _uiState.update { it.copy(title = title) }
        scheduleDraftSave()
    }

    fun updateContent(content: String) {
        _uiState.update { it.copy(content = content) }
        scheduleDraftSave()
    }

    fun selectNode(node: NodeOption) {
        _uiState.update {
            it.copy(
                selectedNodeName = node.id,
                selectedNodeTitle = node.text,
                isNodePickerVisible = false,
                nodeSearchQuery = "",
            )
        }
        scheduleDraftSave()
    }

    fun openNodePicker() {
        _uiState.update { it.copy(isNodePickerVisible = true) }
    }

    fun dismissNodePicker() {
        _uiState.update { it.copy(isNodePickerVisible = false, nodeSearchQuery = "") }
    }

    fun updateNodeSearchQuery(query: String) {
        _uiState.update { it.copy(nodeSearchQuery = query) }
    }

    fun clearDraft() {
        draftSaveJob?.cancel()
        _uiState.update {
            it.copy(
                title = "",
                content = "",
                selectedNodeName = "",
                selectedNodeTitle = "",
            )
        }
        viewModelScope.launch {
            runCatching { editorRepository.clearTopicDraft() }
        }
        _events.tryEmit(CreateTopicUiEvent.ShowSnackbar("草稿已清空"))
    }

    fun uploadImage(bytes: ByteArray, fileName: String, mimeType: String) {
        if (bytes.isEmpty()) {
            _events.tryEmit(CreateTopicUiEvent.ShowSnackbar("无法读取所选图片"))
            return
        }
        if (bytes.size > MAX_IMAGE_BYTES) {
            _events.tryEmit(CreateTopicUiEvent.ShowSnackbar("图片不能超过 10MB"))
            return
        }
        if (_uiState.value.isUploadingImage) return

        _uiState.update { it.copy(isUploadingImage = true) }
        viewModelScope.launch {
            try {
                val item = imgurRepository.uploadImage(
                    bytes = bytes,
                    fileName = fileName,
                    mimeType = mimeType,
                )
                val current = _uiState.value.content
                val separator = if (current.isBlank() || current.endsWith("\n")) "" else "\n"
                val appended = "$current$separator${item.link}\n"
                _uiState.update {
                    it.copy(
                        isUploadingImage = false,
                        content = appended,
                    )
                }
                scheduleDraftSave()
                _events.tryEmit(CreateTopicUiEvent.ShowSnackbar("图片上传成功"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isUploadingImage = false) }
                _events.tryEmit(
                    CreateTopicUiEvent.ShowSnackbar(
                        e.message?.takeIf { it.isNotBlank() } ?: "图片上传失败",
                    ),
                )
            }
        }
    }

    fun submitTopic() {
        val state = _uiState.value
        if (state.isBanned) {
            _events.tryEmit(
                CreateTopicUiEvent.ShowSnackbar(
                    state.bannedMessage.ifBlank { "当前账号已被限制发帖" },
                ),
            )
            return
        }
        if (state.once.isBlank()) {
            _events.tryEmit(CreateTopicUiEvent.ShowSnackbar("请先登录后再发帖"))
            return
        }
        val title = state.title.trim()
        if (title.isEmpty()) {
            _events.tryEmit(CreateTopicUiEvent.ShowSnackbar("请输入主题标题"))
            return
        }
        val nodeName = state.selectedNodeName.trim()
        if (nodeName.isEmpty()) {
            _events.tryEmit(CreateTopicUiEvent.ShowSnackbar("请选择节点"))
            return
        }
        if (state.isSubmitting) return

        _uiState.update { it.copy(isSubmitting = true) }
        viewModelScope.launch {
            try {
                val created = editorRepository.createTopic(
                    title = title,
                    content = state.content,
                    nodeName = nodeName,
                    once = state.once,
                )
                if (created.detail.hasProblem) {
                    val problem = created.detail.problemTips.firstOrNull()
                        ?: created.detail.problemTitle.ifBlank { "发帖失败" }
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            problemTitle = created.detail.problemTitle,
                            problemTips = created.detail.problemTips,
                            once = created.actionState.once.ifBlank { it.once },
                        )
                    }
                    _events.tryEmit(CreateTopicUiEvent.ShowSnackbar(problem))
                    return@launch
                }

                draftSaveJob?.cancel()
                runCatching { editorRepository.clearTopicDraft() }
                _uiState.update { it.copy(isSubmitting = false) }
                _events.tryEmit(CreateTopicUiEvent.TopicCreated(created.detail.id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isSubmitting = false) }
                _events.tryEmit(
                    CreateTopicUiEvent.ShowSnackbar(
                        e.message?.takeIf { it.isNotBlank() } ?: "发帖失败",
                    ),
                )
            }
        }
    }

    private fun scheduleDraftSave() {
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(DRAFT_DEBOUNCE_MS)
            val current = _uiState.value
            runCatching {
                editorRepository.saveTopicDraft(
                    title = current.title,
                    content = current.content,
                    nodeName = current.selectedNodeName,
                )
            }
        }
    }

    companion object {
        private const val DRAFT_DEBOUNCE_MS = 350L
        private const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
    }
}
