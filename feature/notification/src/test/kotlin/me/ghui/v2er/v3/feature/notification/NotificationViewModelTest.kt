package me.ghui.v2er.v3.feature.notification

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.NotificationRepository
import me.ghui.v2er.v3.core.model.AuthResult
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.LoginParam
import me.ghui.v2er.v3.core.model.NotificationItem
import me.ghui.v2er.v3.core.model.NotificationPage
import me.ghui.v2er.v3.core.model.UserSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var notificationRepository: FakeNotificationRepository
    private lateinit var authRepository: FakeAuthRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        notificationRepository = FakeNotificationRepository()
        authRepository = FakeAuthRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun unauthenticatedSessionDoesNotFetchAndClearsUnreadCount() = runTest(testDispatcher) {
        notificationRepository.updateUnreadCount(5)
        authRepository.sessionFlow.value = null

        val vm = NotificationViewModel(notificationRepository, authRepository)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.isAuthChecked)
        assertFalse(state.isLoggedIn)
        assertTrue(state.items.isEmpty())
        assertEquals(0, notificationRepository.fetchCalls)
        assertEquals(0, notificationRepository.unreadCount.value)
    }

    @Test
    fun authenticatedSessionLoadsFirstPageAndResetsUnreadCount() = runTest(testDispatcher) {
        notificationRepository.updateUnreadCount(7)
        authRepository.sessionFlow.value = UserSession(username = "livid", isLoggedIn = true)

        val vm = NotificationViewModel(notificationRepository, authRepository)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.isAuthChecked)
        assertTrue(state.isLoggedIn)
        assertEquals(2, state.items.size)
        assertEquals(1, state.currentPage)
        assertTrue(state.hasMore)
        assertEquals(0, notificationRepository.unreadCount.value)
        assertNull(state.errorMessage)
    }

    @Test
    fun loadMoreAppendsPageTwoAndDeduplicates() = runTest(testDispatcher) {
        authRepository.sessionFlow.value = UserSession(username = "livid", isLoggedIn = true)

        val vm = NotificationViewModel(notificationRepository, authRepository)
        advanceUntilIdle()

        vm.loadMore()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(2, state.currentPage)
        assertEquals(listOf("n1", "n2", "n3"), state.items.map { it.id })
        assertFalse(state.hasMore)
        assertFalse(state.isLoadingMore)
    }

    @Test
    fun loggingOutClearsLoadedNotifications() = runTest(testDispatcher) {
        authRepository.sessionFlow.value = UserSession(username = "livid", isLoggedIn = true)
        val vm = NotificationViewModel(notificationRepository, authRepository)
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.items.size)

        authRepository.logout()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isLoggedIn)
        assertTrue(state.items.isEmpty())
    }

    @Test
    fun refreshFailureWithExistingItemsKeepsList() = runTest(testDispatcher) {
        authRepository.sessionFlow.value = UserSession(username = "livid", isLoggedIn = true)
        val vm = NotificationViewModel(notificationRepository, authRepository)
        advanceUntilIdle()

        notificationRepository.failNext = true
        vm.refresh()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(2, state.items.size)
        assertNull(state.errorMessage)
        assertFalse(state.isRefreshing)
    }

    private class FakeNotificationRepository : NotificationRepository {
        private val _unreadCount = MutableStateFlow(0)
        override val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()
        var fetchCalls = 0
        var failNext = false

        override fun updateUnreadCount(count: Int) {
            _unreadCount.value = count.coerceAtLeast(0)
        }

        override suspend fun getNotifications(page: Int): NotificationPage {
            fetchCalls++
            if (failNext) {
                failNext = false
                throw RuntimeException("timeout")
            }
            return when (page) {
                1 -> NotificationPage(
                    items = listOf(
                        NotificationItem(id = "n1", senderName = "alice", title = "回复了你", topicId = "101"),
                        NotificationItem(id = "n2", senderName = "bob", title = "提到了你", topicId = "102"),
                    ),
                    totalCount = 3,
                    page = 1,
                    hasMore = true,
                )
                else -> NotificationPage(
                    items = listOf(
                        NotificationItem(id = "n2", senderName = "bob", title = "提到了你", topicId = "102"),
                        NotificationItem(id = "n3", senderName = "carol", title = "感谢了你", topicId = "103"),
                    ),
                    totalCount = 3,
                    page = page,
                    hasMore = false,
                )
            }
        }
    }

    private class FakeAuthRepository : AuthRepository {
        val sessionFlow = MutableStateFlow<UserSession?>(null)
        override val session: Flow<UserSession?> = sessionFlow
        override fun captchaImageUrl(once: String): String = ""
        override suspend fun getLoginParam(): LoginParam = LoginParam("", "", "")
        override suspend fun signIn(loginParam: LoginParam, username: String, password: String, captcha: String): AuthResult =
            AuthResult.Error("unused")
        override suspend fun submitTwoFactor(once: String, code: String): AuthResult = AuthResult.Error("unused")
        override suspend fun completeGoogleSignIn(): UserSession = UserSession("u")
        override suspend fun refreshDailyCheckIn(): DailyCheckInInfo = DailyCheckInInfo()
        override suspend fun redeemDailyCheckIn(once: String): DailyCheckInInfo = DailyCheckInInfo()
        override suspend fun logout() {
            sessionFlow.value = null
        }
    }
}
