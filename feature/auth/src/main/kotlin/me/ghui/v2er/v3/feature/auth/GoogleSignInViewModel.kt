package me.ghui.v2er.v3.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import javax.inject.Inject

data class GoogleSignInUiState(
    val isCompleting: Boolean = false,
    val errorMessage: String? = null,
)

sealed interface GoogleSignInEvent {
    data object LoginSuccess : GoogleSignInEvent
}

@HiltViewModel
class GoogleSignInViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(GoogleSignInUiState())
    val uiState: StateFlow<GoogleSignInUiState> = _uiState.asStateFlow()

    private val _events = Channel<GoogleSignInEvent>(Channel.BUFFERED)
    val events: Flow<GoogleSignInEvent> = _events.receiveAsFlow()

    private var completed = false

    fun onDailyMissionRedirect() {
        if (completed || _uiState.value.isCompleting) return
        completed = true
        viewModelScope.launch {
            _uiState.update { it.copy(isCompleting = true, errorMessage = null) }
            runCatching { authRepository.completeGoogleSignIn() }
                .onSuccess {
                    _uiState.update { it.copy(isCompleting = false) }
                    _events.send(GoogleSignInEvent.LoginSuccess)
                }
                .onFailure { throwable ->
                    completed = false
                    _uiState.update {
                        it.copy(
                            isCompleting = false,
                            errorMessage = throwable.message ?: "Google 登录状态同步失败，请重试",
                        )
                    }
                }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }
}
