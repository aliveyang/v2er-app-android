package me.ghui.v2er.v3.feature.auth

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.model.AuthResult
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.LoginParam
import me.ghui.v2er.v3.core.model.UserSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `init loads loginParam and captcha url`() = runTest {
        val repo = FakeAuthRepository(
            loginParamProvider = {
                LoginParam(
                    usernameField = "u_field",
                    passwordField = "p_field",
                    once = "once_123",
                    captchaField = "c_field",
                )
            },
        )
        val viewModel = LoginViewModel(repo)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoadingParam)
        assertEquals("once_123", state.loginParam?.once)
        assertEquals("https://www.v2ex.com/_captcha?once=once_123", state.captchaUrl)
        assertNull(state.errorMessage)
    }

    @Test
    fun `submit emits LoginSuccess on AuthResult Success`() = runTest {
        val repo = FakeAuthRepository(
            signInResult = AuthResult.Success(UserSession(username = "alice")),
        )
        val viewModel = LoginViewModel(repo)
        advanceUntilIdle()

        viewModel.onUsernameChange("alice")
        viewModel.onPasswordChange("secret")
        viewModel.onCaptchaChange("ABCD")

        viewModel.events.test {
            viewModel.submit()
            advanceUntilIdle()
            assertEquals(LoginEvent.LoginSuccess, awaitItem())
        }
        assertEquals("alice", repo.lastUsername)
        assertEquals("secret", repo.lastPassword)
        assertEquals("ABCD", repo.lastCaptcha)
    }

    @Test
    fun `submit emits TwoFactorRequired when 2FA is needed`() = runTest {
        val repo = FakeAuthRepository(
            signInResult = AuthResult.TwoFactorRequired(once = "2fa_once_999"),
        )
        val viewModel = LoginViewModel(repo)
        advanceUntilIdle()

        viewModel.onUsernameChange("alice")
        viewModel.onPasswordChange("secret")
        viewModel.onCaptchaChange("ABCD")

        viewModel.events.test {
            viewModel.submit()
            advanceUntilIdle()
            assertEquals(LoginEvent.TwoFactorRequired("2fa_once_999"), awaitItem())
        }
    }

    @Test
    fun `submit updates problemHtml and refreshes captcha on AuthResult Error`() = runTest {
        val refreshedParam = LoginParam(
            usernameField = "u2",
            passwordField = "p2",
            once = "once_new",
            captchaField = "c2",
            problemHtml = "<ul><li>验证码不正确</li></ul>",
        )
        val repo = FakeAuthRepository(
            signInResult = AuthResult.Error(
                message = "验证码不正确",
                loginParam = refreshedParam,
            ),
        )
        val viewModel = LoginViewModel(repo)
        advanceUntilIdle()

        val initialRefreshKey = viewModel.uiState.value.captchaRefreshKey
        viewModel.onUsernameChange("alice")
        viewModel.onPasswordChange("secret")
        viewModel.onCaptchaChange("WRONG")
        viewModel.submit()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("once_new", state.loginParam?.once)
        assertEquals("https://www.v2ex.com/_captcha?once=once_new", state.captchaUrl)
        assertEquals("<ul><li>验证码不正确</li></ul>", state.problemHtml)
        assertEquals("验证码不正确", state.errorMessage)
        assertEquals("", state.captcha)
        assertTrue(state.captchaRefreshKey > initialRefreshKey)
    }

    @Test
    fun `refreshCaptcha fetches fresh LoginParam and clears captcha`() = runTest {
        var counter = 0
        val repo = FakeAuthRepository(
            loginParamProvider = {
                counter++
                LoginParam(
                    usernameField = "u",
                    passwordField = "p",
                    once = "once_$counter",
                    captchaField = "c",
                )
            },
        )
        val viewModel = LoginViewModel(repo)
        advanceUntilIdle()

        viewModel.onCaptchaChange("OLD")
        viewModel.refreshCaptcha()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("once_2", state.loginParam?.once)
        assertEquals("https://www.v2ex.com/_captcha?once=once_2", state.captchaUrl)
        assertEquals("", state.captcha)
    }

    private class FakeAuthRepository(
        private val loginParamProvider: () -> LoginParam = {
            LoginParam(
                usernameField = "u",
                passwordField = "p",
                once = "once_1",
                captchaField = "c",
            )
        },
        private val signInResult: AuthResult = AuthResult.Success(UserSession("test")),
    ) : AuthRepository {
        override val session: Flow<UserSession?> = MutableStateFlow(null)

        var lastUsername: String? = null
        var lastPassword: String? = null
        var lastCaptcha: String? = null

        override fun captchaImageUrl(once: String): String =
            "https://www.v2ex.com/_captcha?once=$once"

        override suspend fun getLoginParam(): LoginParam = loginParamProvider()

        override suspend fun signIn(
            loginParam: LoginParam,
            username: String,
            password: String,
            captcha: String,
        ): AuthResult {
            lastUsername = username
            lastPassword = password
            lastCaptcha = captcha
            return signInResult
        }

        override suspend fun submitTwoFactor(once: String, code: String): AuthResult = signInResult
        override suspend fun completeGoogleSignIn(): UserSession = UserSession("google_user")
        override suspend fun refreshDailyCheckIn(): DailyCheckInInfo = DailyCheckInInfo()
        override suspend fun redeemDailyCheckIn(once: String): DailyCheckInInfo = DailyCheckInInfo()
        override suspend fun logout() = Unit
    }
}
