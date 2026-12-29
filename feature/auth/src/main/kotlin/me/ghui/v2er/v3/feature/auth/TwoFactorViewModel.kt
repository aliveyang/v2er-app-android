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
import me.ghui.v2er.v3.core.model.AuthResult
import javax.inject.Inject

data class TwoFactorUiState(
    val code: String = "",
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
    val autoFilledFromClipboard: Boolean = false,
)

sealed interface TwoFactorEvent {
    data object LoginSuccess : TwoFactorEvent
}

@HiltViewModel
class TwoFactorViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TwoFactorUiState())
    val uiState: StateFlow<TwoFactorUiState> = _uiState.asStateFlow()

    private val _events = Channel<TwoFactorEvent>(Channel.BUFFERED)
    val events: Flow<TwoFactorEvent> = _events.receiveAsFlow()

    fun onCodeChange(raw: String) {
        val digits = raw.filter(Char::isDigit).take(6)
        _uiState.update {
            it.copy(
                code = digits,
                errorMessage = null,
                autoFilledFromClipboard = false,
            )
        }
    }

    fun tryAutoFillFromClipboard(rawClipboardText: String?) {
        val trimmed = rawClipboardText?.trim().orEmpty()
        if (TOTP_REGEX.matches(trimmed) && _uiState.value.code.isEmpty()) {
            _uiState.update {
                it.copy(
                    code = trimmed,
                    errorMessage = null,
                    autoFilledFromClipboard = true,
                )
            }
        }
    }

    fun submit(once: String) {
        val current = _uiState.value
        if (current.isSubmitting) return
        if (!TOTP_REGEX.matches(current.code)) {
            _uiState.update { it.copy(errorMessage = "请输入 6 位数字验证码") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, errorMessage = null) }
            runCatching { authRepository.submitTwoFactor(once = once, code = current.code) }
                .onSuccess { result ->
                    when (result) {
                        is AuthResult.Success -> {
                            _uiState.update { it.copy(isSubmitting = false) }
                            _events.send(TwoFactorEvent.LoginSuccess)
                        }
                        is AuthResult.Error -> {
                            _uiState.update {
                                it.copy(
                                    isSubmitting = false,
                                    errorMessage = result.message.ifBlank { "两步验证码错误，请重试" },
                                )
                            }
                        }
                        is AuthResult.TwoFactorRequired -> {
                            _uiState.update {
                                it.copy(
                                    isSubmitting = false,
                                    errorMessage = "验证码无效，请重新输入",
                                )
                            }
                        }
                    }
                }
                .onFailure { throwable ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = throwable.message ?: "验证失败，请检查网络连接",
                        )
                    }
                }
        }
    }

    companion object {
        private val TOTP_REGEX = Regex("^[0-9]{6}$")
    }
}
