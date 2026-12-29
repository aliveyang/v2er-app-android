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
import me.ghui.v2er.v3.core.model.LoginParam
import javax.inject.Inject

data class LoginUiState(
    val isLoadingParam: Boolean = true,
    val isRefreshingCaptcha: Boolean = false,
    val isSubmitting: Boolean = false,
    val loginParam: LoginParam? = null,
    val captchaUrl: String = "",
    val captchaRefreshKey: Int = 0,
    val username: String = "",
    val password: String = "",
    val captcha: String = "",
    val problemHtml: String? = null,
    val errorMessage: String? = null,
) {
    val canSubmit: Boolean
        get() {
            val param = loginParam ?: return false
            if (!param.isValid || isSubmitting || isLoadingParam) return false
            if (username.isBlank() || password.isBlank()) return false
            if (param.needsCaptcha && captcha.isBlank()) return false
            return true
        }
}

sealed interface LoginEvent {
    data object LoginSuccess : LoginEvent
    data class TwoFactorRequired(val once: String) : LoginEvent
}

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    private val _events = Channel<LoginEvent>(Channel.BUFFERED)
    val events: Flow<LoginEvent> = _events.receiveAsFlow()

    init {
        loadLoginParam()
    }

    fun loadLoginParam() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingParam = true,
                    errorMessage = null,
                )
            }
            runCatching { authRepository.getLoginParam() }
                .onSuccess { param ->
                    val captchaUrl = if (param.needsCaptcha && param.once.isNotBlank()) {
                        authRepository.captchaImageUrl(param.once)
                    } else {
                        ""
                    }
                    _uiState.update { state ->
                        state.copy(
                            isLoadingParam = false,
                            isRefreshingCaptcha = false,
                            loginParam = param,
                            captchaUrl = captchaUrl,
                            captchaRefreshKey = state.captchaRefreshKey + 1,
                            problemHtml = param.problemHtml?.takeIf { it.isNotBlank() },
                            errorMessage = if (!param.isValid) "未能获取有效登录参数，请重试" else null,
                        )
                    }
                }
                .onFailure { throwable ->
                    _uiState.update {
                        it.copy(
                            isLoadingParam = false,
                            isRefreshingCaptcha = false,
                            errorMessage = throwable.message ?: "加载登录页面失败，请重试",
                        )
                    }
                }
        }
    }

    fun refreshCaptcha() {
        if (_uiState.value.isSubmitting || _uiState.value.isRefreshingCaptcha) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRefreshingCaptcha = true,
                    captcha = "",
                    errorMessage = null,
                )
            }
            runCatching { authRepository.getLoginParam() }
                .onSuccess { param ->
                    val captchaUrl = if (param.needsCaptcha && param.once.isNotBlank()) {
                        authRepository.captchaImageUrl(param.once)
                    } else {
                        ""
                    }
                    _uiState.update { state ->
                        state.copy(
                            isRefreshingCaptcha = false,
                            loginParam = param,
                            captchaUrl = captchaUrl,
                            captchaRefreshKey = state.captchaRefreshKey + 1,
                            problemHtml = param.problemHtml?.takeIf { it.isNotBlank() },
                        )
                    }
                }
                .onFailure { throwable ->
                    _uiState.update { state ->
                        state.copy(
                            isRefreshingCaptcha = false,
                            captchaRefreshKey = state.captchaRefreshKey + 1,
                            errorMessage = throwable.message ?: "刷新验证码失败",
                        )
                    }
                }
        }
    }

    fun onUsernameChange(value: String) {
        _uiState.update { it.copy(username = value, errorMessage = null, problemHtml = null) }
    }

    fun onPasswordChange(value: String) {
        _uiState.update { it.copy(password = value, errorMessage = null, problemHtml = null) }
    }

    fun onCaptchaChange(value: String) {
        _uiState.update { it.copy(captcha = value, errorMessage = null, problemHtml = null) }
    }

    fun submit() {
        val current = _uiState.value
        val param = current.loginParam
        if (param == null || !param.isValid) {
            _uiState.update { it.copy(errorMessage = "登录参数无效，请先刷新") }
            return
        }
        val username = current.username.trim()
        val password = current.password
        val captcha = current.captcha.trim()

        if (username.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "请输入用户名或邮箱") }
            return
        }
        if (password.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "请输入密码") }
            return
        }
        if (param.needsCaptcha && captcha.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "请输入验证码") }
            return
        }
        if (current.isSubmitting) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSubmitting = true,
                    errorMessage = null,
                    problemHtml = null,
                )
            }
            runCatching {
                authRepository.signIn(
                    loginParam = param,
                    username = username,
                    password = password,
                    captcha = captcha,
                )
            }.onSuccess { result ->
                when (result) {
                    is AuthResult.Success -> {
                        _uiState.update { it.copy(isSubmitting = false) }
                        _events.send(LoginEvent.LoginSuccess)
                    }
                    is AuthResult.TwoFactorRequired -> {
                        _uiState.update { it.copy(isSubmitting = false) }
                        _events.send(LoginEvent.TwoFactorRequired(result.once))
                    }
                    is AuthResult.Error -> {
                        val updatedParam = result.loginParam ?: param
                        val updatedCaptchaUrl = if (updatedParam.needsCaptcha && updatedParam.once.isNotBlank()) {
                            authRepository.captchaImageUrl(updatedParam.once)
                        } else {
                            ""
                        }
                        _uiState.update { state ->
                            state.copy(
                                isSubmitting = false,
                                loginParam = updatedParam,
                                captchaUrl = updatedCaptchaUrl,
                                captchaRefreshKey = state.captchaRefreshKey + 1,
                                captcha = "",
                                problemHtml = updatedParam.problemHtml?.takeIf { it.isNotBlank() },
                                errorMessage = result.message.ifBlank { "登录失败，请检查账号或验证码" },
                            )
                        }
                    }
                }
            }.onFailure { throwable ->
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        errorMessage = throwable.message ?: "登录请求失败，请检查网络连接",
                    )
                }
            }
        }
    }
}
