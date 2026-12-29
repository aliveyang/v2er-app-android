package me.ghui.v2er.v3.feature.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.EditorRepository
import me.ghui.v2er.v3.core.data.repository.ImgurRepository
import javax.inject.Inject

data class AppendTopicUiState(
    val topicId: String = "",
    val content: String = "",
    val once: String = "",
    val tips: List<String> = emptyList(),
    val problemTitle: String = "",
    val problemTips: List<String> = emptyList(),
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val isUploadingImage: Boolean = false,
    val errorMessage: String? = null,
) {
    val canSubmit: Boolean
        get() = !isLoading && !isSubmitting && once.isNotBlank() && content.isNotBlank()
}

sealed interface AppendTopicUiEvent {
    data class ShowSnackbar(
        val message: String,
        val actionLabel: String? = null,
        val isRetryUpload: Boolean = false,
    ) : AppendTopicUiEvent
    data class Appended(val topicId: String) : AppendTopicUiEvent
}

@HiltViewModel
class AppendTopicViewModel @Inject constructor(
    private val editorRepository: EditorRepository,
    private val imgurRepository: ImgurRepository,
) : ViewModel() {

    private data class PendingUpload(
        val bytes: ByteArray,
        val fileName: String,
        val mimeType: String,
    )

    private val _uiState = MutableStateFlow(AppendTopicUiState())
    val uiState: StateFlow<AppendTopicUiState> = _uiState.asStateFlow()

    private val _events = Channel<AppendTopicUiEvent>(Channel.BUFFERED)
    val events: Flow<AppendTopicUiEvent> = _events.receiveAsFlow()

    private var loadedTopicId: String? = null
    private var loadJob: Job? = null
    private var lastFailedUpload: PendingUpload? = null

    fun load(topicId: String, forceReload: Boolean = false) {
        val cleanId = topicId.trim()
        if (cleanId.isEmpty()) return
        if (!forceReload && loadedTopicId == cleanId && _uiState.value.once.isNotBlank()) return

        loadedTopicId = cleanId
        loadJob?.cancel()
        _uiState.update {
            it.copy(
                topicId = cleanId,
                isLoading = true,
                errorMessage = null,
            )
        }

        loadJob = viewModelScope.launch {
            try {
                val page = editorRepository.getAppendTopicPage(cleanId)
                if (_uiState.value.topicId != cleanId) return@launch
                _uiState.update { state ->
                    state.copy(
                        once = page.once,
                        tips = page.tips,
                        problemTitle = page.problemTitle,
                        problemTips = page.problemTips,
                        isLoading = false,
                        errorMessage = if (page.once.isBlank() && page.problemTitle.isBlank()) {
                            "当前主题无法添加附言"
                        } else {
                            null
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_uiState.value.topicId != cleanId) return@launch
                loadedTopicId = null
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message?.takeIf { msg -> msg.isNotBlank() } ?: "加载附言页面失败",
                    )
                }
            }
        }
    }

    fun updateContent(content: String) {
        _uiState.update { it.copy(content = content) }
    }

    fun retryLastImageUpload() {
        val pending = lastFailedUpload ?: return
        uploadImage(pending.bytes, pending.fileName, pending.mimeType)
    }

    fun uploadImage(bytes: ByteArray, fileName: String, mimeType: String) {
        if (bytes.isEmpty()) {
            _events.trySend(AppendTopicUiEvent.ShowSnackbar("无法读取所选图片"))
            return
        }
        if (bytes.size > MAX_IMAGE_BYTES) {
            _events.trySend(AppendTopicUiEvent.ShowSnackbar("图片不能超过 10MB"))
            return
        }
        if (_uiState.value.isUploadingImage) return

        lastFailedUpload = null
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
                _events.trySend(AppendTopicUiEvent.ShowSnackbar("图片上传成功"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastFailedUpload = PendingUpload(bytes, fileName, mimeType)
                _uiState.update { it.copy(isUploadingImage = false) }
                _events.trySend(
                    AppendTopicUiEvent.ShowSnackbar(
                        message = e.message?.takeIf { it.isNotBlank() } ?: "图片上传失败",
                        actionLabel = "重试",
                        isRetryUpload = true,
                    ),
                )
            }
        }
    }

    fun submitAppend() {
        val state = _uiState.value
        if (state.once.isBlank()) {
            _events.trySend(AppendTopicUiEvent.ShowSnackbar("缺少操作凭证，请刷新重试"))
            return
        }
        val content = state.content.trim()
        if (content.isEmpty()) {
            _events.trySend(AppendTopicUiEvent.ShowSnackbar("附言内容不能为空"))
            return
        }
        if (state.isSubmitting) return

        _uiState.update { it.copy(isSubmitting = true) }
        viewModelScope.launch {
            try {
                val result = editorRepository.appendTopic(
                    topicId = state.topicId,
                    content = content,
                    once = state.once,
                )
                if (result.detail.hasProblem) {
                    val problem = result.detail.problemTips.firstOrNull()
                        ?: result.detail.problemTitle.ifBlank { "添加附言失败" }
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            problemTitle = result.detail.problemTitle,
                            problemTips = result.detail.problemTips,
                            once = result.actionState.once.ifBlank { it.once },
                        )
                    }
                    _events.trySend(AppendTopicUiEvent.ShowSnackbar(problem))
                    return@launch
                }

                _uiState.update { it.copy(isSubmitting = false) }
                _events.trySend(AppendTopicUiEvent.Appended(state.topicId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isSubmitting = false) }
                _events.trySend(
                    AppendTopicUiEvent.ShowSnackbar(
                        e.message?.takeIf { it.isNotBlank() } ?: "添加附言失败",
                    ),
                )
            }
        }
    }

    companion object {
        private const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
    }
}
