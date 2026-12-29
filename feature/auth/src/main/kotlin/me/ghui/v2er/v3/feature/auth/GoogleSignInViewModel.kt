package me.ghui.v2er.v3.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.suspendRunCatching
import javax.inject.Inject

data class GoogleSignInUiState(
    val baseOrigin: String = DEFAULT_V2EX_ORIGIN,
    val isOriginReady: Boolean = false,
    val isCompleting: Boolean = false,
    val errorMessage: String? = null,
) {
    companion object {
        const val DEFAULT_V2EX_ORIGIN = "https://www.v2ex.com"
    }
}

sealed interface GoogleSignInEvent {
    data object LoginSuccess : GoogleSignInEvent
}

@HiltViewModel
class GoogleSignInViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(GoogleSignInUiState())
    val uiState: StateFlow<GoogleSignInUiState> = _uiState.asStateFlow()

    private val _events = Channel<GoogleSignInEvent>(Channel.BUFFERED)
    val events: Flow<GoogleSignInEvent> = _events.receiveAsFlow()

    private var completed = false

    init {
        viewModelScope.launch {
            val mirror = suspendRunCatching {
                settingsRepository.settings.first().networkExitConfig.mirrorOrigin.trim().trimEnd('/')
            }.getOrDefault("")
            val origin = if (mirror.startsWith("https://")) {
                mirror
            } else {
                GoogleSignInUiState.DEFAULT_V2EX_ORIGIN
            }
            _uiState.update { it.copy(baseOrigin = origin, isOriginReady = true) }
        }
    }

    fun onDailyMissionRedirect() {
        if (completed || _uiState.value.isCompleting) return
        completed = true
        viewModelScope.launch {
            _uiState.update { it.copy(isCompleting = true, errorMessage = null) }
            suspendRunCatching { authRepository.completeGoogleSignIn() }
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
