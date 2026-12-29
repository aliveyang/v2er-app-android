package me.ghui.v2er.v3.feature.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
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
    data class ShowSnackbar(val message: String) : AppendTopicUiEvent
    data class Appended(val topicId: String) : AppendTopicUiEvent
}

@HiltViewModel
class AppendTopicViewModel @Inject constructor(
    private val editorRepository: EditorRepository,
    private val imgurRepository: ImgurRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AppendTopicUiState())
    val uiState: StateFlow<AppendTopicUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AppendTopicUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<AppendTopicUiEvent> = _events.asSharedFlow()

    private var loadedTopicId: String? = null

    fun load(topicId: String, forceReload: Boolean = false) {
        val cleanId = topicId.trim()
        if (cleanId.isEmpty()) return
        if (!forceReload && loadedTopicId == cleanId && _uiState.value.once.isNotBlank()) return

        loadedTopicId = cleanId
        _uiState.update {
            it.copy(
                topicId = cleanId,
                isLoading = true,
                errorMessage = null,
            )
        }

        viewModelScope.launch {
            try {
                val page = editorRepository.getAppendTopicPage(cleanId)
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

    fun uploadImage(bytes: ByteArray, fileName: String, mimeType: String) {
        if (bytes.isEmpty()) {
            _events.tryEmit(AppendTopicUiEvent.ShowSnackbar("无法读取所选图片"))
            return
        }
        if (bytes.size > MAX_IMAGE_BYTES) {
            _events.tryEmit(AppendTopicUiEvent.ShowSnackbar("图片不能超过 10MB"))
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
                _events.tryEmit(AppendTopicUiEvent.ShowSnackbar("图片上传成功"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isUploadingImage = false) }
                _events.tryEmit(
                    AppendTopicUiEvent.ShowSnackbar(
                        e.message?.takeIf { it.isNotBlank() } ?: "图片上传失败",
                    ),
                )
            }
        }
    }

    fun submitAppend() {
        val state = _uiState.value
        if (state.once.isBlank()) {
            _events.tryEmit(AppendTopicUiEvent.ShowSnackbar("缺少操作凭证，请刷新重试"))
            return
        }
        val content = state.content.trim()
        if (content.isEmpty()) {
            _events.tryEmit(AppendTopicUiEvent.ShowSnackbar("附言内容不能为空"))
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
                    _events.tryEmit(AppendTopicUiEvent.ShowSnackbar(problem))
                    return@launch
                }

                _uiState.update { it.copy(isSubmitting = false) }
                _events.tryEmit(AppendTopicUiEvent.Appended(state.topicId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isSubmitting = false) }
                _events.tryEmit(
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
