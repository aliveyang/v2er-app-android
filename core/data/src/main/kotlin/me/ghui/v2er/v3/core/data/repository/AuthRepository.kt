package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import me.ghui.v2er.v3.core.data.cache.CacheEpochManager
import me.ghui.v2er.v3.core.data.cache.DiskSnapshotCache
import me.ghui.v2er.v3.core.data.cache.FeedMemoryCache
import me.ghui.v2er.v3.core.data.cache.TopicMemoryCache
import me.ghui.v2er.v3.core.data.preferences.NetworkConfigSnapshotProvider
import me.ghui.v2er.v3.core.data.preferences.SessionDataStore
import me.ghui.v2er.v3.core.model.AuthResult
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.LoginParam
import me.ghui.v2er.v3.core.model.UserSession
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v3.core.network.client.V2erCookieJar
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v3.core.network.v2ex.V2exJsonService
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

interface AuthRepository {
    val session: Flow<UserSession?>

    fun captchaImageUrl(once: String): String
    suspend fun getLoginParam(): LoginParam
    suspend fun signIn(
        loginParam: LoginParam,
        username: String,
        password: String,
        captcha: String = "",
    ): AuthResult

    suspend fun submitTwoFactor(once: String, code: String): AuthResult
    suspend fun completeGoogleSignIn(): UserSession
    suspend fun refreshDailyCheckIn(): DailyCheckInInfo
    suspend fun redeemDailyCheckIn(once: String): DailyCheckInInfo
    suspend fun logout()
}

@Singleton
class DefaultAuthRepository @Inject constructor(
    private val htmlService: V2exHtmlService,
    private val jsonService: V2exJsonService,
    private val sessionDataStore: SessionDataStore,
    private val cookieJar: V2erCookieJar,
    private val networkConfigSnapshotProvider: NetworkConfigSnapshotProvider,
    private val cacheEpochManager: CacheEpochManager,
    private val feedMemoryCache: FeedMemoryCache,
    private val topicMemoryCache: TopicMemoryCache,
    private val diskSnapshotCache: DiskSnapshotCache,
) : AuthRepository {

    override val session: Flow<UserSession?> = sessionDataStore.session

    override fun captchaImageUrl(once: String): String = htmlService.captchaImageUrl(once)

    override suspend fun getLoginParam(): LoginParam = htmlService.fetchLoginParam()

    override suspend fun signIn(
        loginParam: LoginParam,
        username: String,
        password: String,
        captcha: String,
    ): AuthResult {
        val result = htmlService.signIn(
            loginParam = loginParam,
            username = username,
            password = password,
            captcha = captcha,
        )
        return if (result is AuthResult.Success) {
            val enriched = finalizeLoginSession(result.session, fallbackUsername = username)
            AuthResult.Success(session = enriched, message = result.message)
        } else {
            result
        }
    }

    override suspend fun submitTwoFactor(once: String, code: String): AuthResult {
        val result = htmlService.submitTwoFactor(code = code, once = once)
        return if (result is AuthResult.Success) {
            val enriched = finalizeLoginSession(result.session)
            AuthResult.Success(session = enriched, message = result.message)
        } else {
            result
        }
    }

    override suspend fun completeGoogleSignIn(): UserSession {
        withContext(Dispatchers.IO) { cookieJar.syncFromWebView() }
        val daily = htmlService.fetchDailyCheckInInfo()
        val username = daily.username.trim()
        if (username.isEmpty()) {
            throw IOException("Unable to resolve V2EX username after Google sign-in")
        }
        val initial = UserSession(
            username = username,
            avatar = upgradeAvatarUrl(daily.avatar),
            isLoggedIn = true,
        )
        return finalizeLoginSession(initial)
    }

    override suspend fun refreshDailyCheckIn(): DailyCheckInInfo =
        htmlService.fetchDailyCheckInInfo()

    override suspend fun redeemDailyCheckIn(once: String): DailyCheckInInfo =
        htmlService.redeemDailyCheckIn(once)

    override suspend fun logout() {
        withContext(Dispatchers.IO) { cookieJar.clearAll() }
        sessionDataStore.clearSession()
        cacheEpochManager.advance()
        feedMemoryCache.clear()
        topicMemoryCache.clear()
        diskSnapshotCache.clearSessionSnapshots()
    }

    private suspend fun finalizeLoginSession(
        initial: UserSession?,
        fallbackUsername: String = "",
    ): UserSession {
        var username = initial?.username?.trim().orEmpty()
        var avatar = upgradeAvatarUrl(initial?.avatar.orEmpty())
        var userId = initial?.userId.orEmpty()

        if (username.isEmpty()) {
            val daily = suspendRunCatching { htmlService.fetchDailyCheckInInfo() }.getOrNull()
            if (daily != null && daily.username.isNotBlank()) {
                username = daily.username.trim()
                if (avatar.isBlank()) {
                    avatar = upgradeAvatarUrl(daily.avatar)
                }
            }
        }
        if (username.isEmpty()) {
            username = fallbackUsername.trim()
        }

        if (username.isNotEmpty()) {
            val member = suspendRunCatching { jsonService.fetchMemberJson(username) }.getOrNull()
            if (member != null) {
                if (member.username.isNotBlank()) {
                    username = member.username
                }
                if (member.avatar.isNotBlank()) {
                    avatar = upgradeAvatarUrl(member.avatar)
                }
                if (member.userId.isNotBlank()) {
                    userId = member.userId
                }
            }
        }

        val session = UserSession(
            username = username,
            avatar = upgradeAvatarUrl(avatar),
            userId = userId,
            isLoggedIn = true,
        )

        val mirrorOrigin = networkConfigSnapshotProvider.currentConfig().mirrorOrigin.trim()
        if (mirrorOrigin.isNotEmpty()) {
            withContext(Dispatchers.IO) { cookieJar.mirrorLoginCookiesTo(mirrorOrigin) }
        }

        sessionDataStore.saveSession(session)
        cacheEpochManager.advance()
        feedMemoryCache.clear()
        topicMemoryCache.clear()
        diskSnapshotCache.clearSessionSnapshots()
        return session
    }

    companion object {
        internal fun upgradeAvatarUrl(avatar: String): String =
            avatar.trim().replace("mini.png", "large.png")
    }
}
