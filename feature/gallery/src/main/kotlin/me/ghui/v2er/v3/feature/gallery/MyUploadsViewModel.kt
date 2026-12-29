package me.ghui.v2er.v3.feature.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.ImgurRepository
import me.ghui.v2er.v3.core.model.ImgurUploadItem
import javax.inject.Inject

data class MyUploadsUiState(
    val items: List<ImgurUploadItem> = emptyList(),
    val isLoaded: Boolean = false,
)

@HiltViewModel
class MyUploadsViewModel @Inject constructor(
    private val imgurRepository: ImgurRepository,
) : ViewModel() {

    val uiState: StateFlow<MyUploadsUiState> = imgurRepository.uploadHistory
        .map { list -> MyUploadsUiState(items = list, isLoaded = true) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = MyUploadsUiState(),
        )

    fun deleteItem(id: String) {
        viewModelScope.launch {
            imgurRepository.deleteUploadItem(id)
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            imgurRepository.clearHistory()
        }
    }
}
