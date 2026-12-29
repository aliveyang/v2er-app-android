package me.ghui.v2er.v3.feature.member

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
import me.ghui.v2er.v3.core.data.repository.MemberRepository
import me.ghui.v2er.v3.core.model.AuthResult
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.LoginParam
import me.ghui.v2er.v3.core.model.UserProfile
import me.ghui.v2er.v3.core.model.UserReplyItem
import me.ghui.v2er.v3.core.model.UserSession
import me.ghui.v2er.v3.core.model.UserTopicItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MemberProfileViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var memberRepository: FakeMemberRepository
    private lateinit var authRepository: FakeAuthRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        memberRepository = FakeMemberRepository()
        authRepository = FakeAuthRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadPopulatesProfileTopicsAndReplies() = runTest(testDispatcher) {
        val vm = MemberProfileViewModel(memberRepository, authRepository)
        vm.load("livid")
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals("livid", state.username)
        assertEquals(1, state.profile?.topics?.size)
        assertEquals(1, state.profile?.replies?.size)
        assertFalse(state.isLoading)
        assertNull(state.errorMessage)
    }

    @Test
    fun selectTabSwitchesBetweenTopicsAndReplies() = runTest(testDispatcher) {
        val vm = MemberProfileViewModel(memberRepository, authRepository)
        vm.load("livid")
        advanceUntilIdle()

        assertEquals(MemberTab.TOPICS, vm.uiState.value.selectedTab)
        vm.selectTab(MemberTab.REPLIES)
        assertEquals(MemberTab.REPLIES, vm.uiState.value.selectedTab)
    }

    @Test
    fun toggleFollowRequiresLoginWhenLoggedOut() = runTest(testDispatcher) {
        authRepository.sessionFlow.value = null
        val vm = MemberProfileViewModel(memberRepository, authRepository)
        vm.load("livid")
        advanceUntilIdle()

        vm.events.test {
            vm.toggleFollow()
            assertEquals(MemberProfileEvent.RequireLogin, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(0, memberRepository.followCalls)
    }

    @Test
    fun toggleFollowAndBlockPreserveMetadataAndUpdateState() = runTest(testDispatcher) {
        authRepository.sessionFlow.value = UserSession(username = "viewer", isLoggedIn = true)
        val vm = MemberProfileViewModel(memberRepository, authRepository)
        vm.load("livid")
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isSelf)

        vm.toggleFollow()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.profile?.isFollowed == true)
        assertEquals("https://v2ex.com", vm.uiState.value.profile?.website)
        assertEquals(1, memberRepository.followCalls)

        vm.toggleBlock()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.profile?.isBlocked == true)
        assertEquals(1, memberRepository.blockCalls)
    }

    @Test
    fun isSelfIsTrueWhenViewingOwnProfile() = runTest(testDispatcher) {
        authRepository.sessionFlow.value = UserSession(username = "Livid", isLoggedIn = true)
        val vm = MemberProfileViewModel(memberRepository, authRepository)
        vm.load("livid")
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isSelf)
    }

    private class FakeMemberRepository : MemberRepository {
        var followCalls = 0
        var blockCalls = 0
        private var followed = false
        private var blocked = false

        override suspend fun getUserProfile(username: String, forceRefresh: Boolean): UserProfile = UserProfile(
            username = username,
            avatar = "https://cdn.v2ex.com/avatar.png",
            description = "V2EX 第 1 号会员",
            isOnline = true,
            isFollowed = followed,
            isBlocked = blocked,
            followUrl = if (followed) "/unfollow/1?once=111" else "/follow/1?once=111",
            blockUrl = if (blocked) "/unblock/1?t=222" else "/block/1?t=222",
            website = "https://v2ex.com",
            tagline = "Way to Explore",
            topics = listOf(
                UserTopicItem(id = "100", title = "Hello V2EX", nodeName = "v2ex", nodeTitle = "V2EX"),
            ),
            replies = listOf(
                UserReplyItem(topicId = "100", topicTitle = "Hello V2EX", contentHtml = "Welcome!"),
            ),
        )

        override suspend fun followUser(url: String, referer: String): UserProfile {
            followCalls++
            followed = !followed
            // Return minimal HTML-parsed profile to verify metadata preservation
            return UserProfile(
                username = "livid",
                isFollowed = followed,
                isBlocked = blocked,
                followUrl = if (followed) "/unfollow/1?once=112" else "/follow/1?once=112",
                blockUrl = if (blocked) "/unblock/1?t=222" else "/block/1?t=222",
            )
        }

        override suspend fun blockUser(url: String, referer: String): Boolean {
            blockCalls++
            blocked = !blocked
            return true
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
