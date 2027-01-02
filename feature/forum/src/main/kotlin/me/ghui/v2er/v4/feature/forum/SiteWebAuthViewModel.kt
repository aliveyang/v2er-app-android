package me.ghui.v2er.v4.feature.forum

import android.net.Uri
import android.webkit.CookieManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.ghui.v2er.v4.core.data.AccountRefreshResult
import me.ghui.v2er.v4.core.data.SiteSessionCoordinator
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/** WebView 登录/过盾显式会话状态机：[Settled] 为吸收态，阻止二次结算或基线污染。 */
sealed interface WebAuthSessionState {
    data object Idle : WebAuthSessionState
    data object Active : WebAuthSessionState
    data object Completing : WebAuthSessionState
    data class Settled(val succeeded: Boolean) : WebAuthSessionState
}

/**
 * 统一 WebView 登录与 Cloudflare 过盾桥 ViewModel。
 *
 * - 登录模式（challengeRequestId == null）：加载站点登录页，完成后刷新当前站点账号。
 * - 过盾模式：加载挑战地址，完成后通知 [ChallengeBridge] 放行挂起请求。
 */
@HiltViewModel
class SiteWebAuthViewModel internal constructor(
    private val cookieStore: SiteCookieStore,
    private val userAgentProvider: SiteUserAgentProvider,
    private val sessionCoordinator: SiteSessionCoordinator,
    private val challengeBridge: ChallengeBridge,
    private val ioDispatcher: CoroutineDispatcher,
    private val sessionGeneration: SiteSessionGeneration? = null,
    private val siteRegistry: SiteRegistry? = null,
    private val flushWebViewCookies: () -> Unit = {
        runCatching { CookieManager.getInstance().flush() }
    },
) : ViewModel() {

    @Inject
    constructor(
        cookieStore: SiteCookieStore,
        userAgentProvider: SiteUserAgentProvider,
        sessionCoordinator: SiteSessionCoordinator,
        challengeBridge: ChallengeBridge,
        sessionGeneration: SiteSessionGeneration,
        siteRegistry: SiteRegistry,
    ) : this(
        cookieStore = cookieStore,
        userAgentProvider = userAgentProvider,
        sessionCoordinator = sessionCoordinator,
        challengeBridge = challengeBridge,
        ioDispatcher = Dispatchers.IO,
        sessionGeneration = sessionGeneration,
        siteRegistry = siteRegistry,
    )

    private val activeChallengeRequestIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val settledChallengeRequestIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val challengeBaselines = ConcurrentHashMap<String, ChallengeBaseline>()
    private val loginTracking = ConcurrentHashMap<String, LoginTrackingState>()
    private var mainPageFinishedJob: Job? = null
    private var popupPageFinishedJob: Job? = null
    private val completing = AtomicBoolean(false)
    private val _sessionState = MutableStateFlow<WebAuthSessionState>(WebAuthSessionState.Idle)
    val sessionState: StateFlow<WebAuthSessionState> = _sessionState.asStateFlow()
    private val _isCompleting = MutableStateFlow(false)
    val isCompleting: StateFlow<Boolean> = _isCompleting.asStateFlow()

    private data class ChallengeBaseline(
        val siteId: SiteId,
        val initialCfClearance: String?,
    )

    private class LoginTrackingState(
        val baselineHeader: String?,
    ) {
        var hasRefreshed: Boolean = false
        var lastRefreshedSucceeded: Boolean = false
        var lastRefreshedHeader: String? = null
    }

    fun userAgentFor(siteId: SiteId): String = userAgentProvider.userAgentFor(siteId)

    /** 判断 [url] 的域名是否属于 [siteId] 注册的站点主域名（含子域）。 */
    fun isSitePage(siteId: SiteId, url: String): Boolean {
        val siteBase = siteRegistry?.find(siteId)?.descriptor?.baseUrl?.trim().orEmpty()
        if (siteBase.isEmpty()) return false
        val baseCandidate = if ("://" in siteBase) siteBase else "https://$siteBase"
        val baseHost = runCatching { java.net.URI(baseCandidate).host }
            .getOrNull()
            ?.lowercase(Locale.ROOT)
            ?: return false
        val pageHost = runCatching { java.net.URI(url.trim()).host }
            .getOrNull()
            ?.lowercase(Locale.ROOT)
            ?: return false
        val root = baseHost.removePrefix("www.")
        return pageHost == baseHost || pageHost == root || pageHost.endsWith(".$root")
    }

    fun syncToWebView(
        siteId: SiteId,
        url: String,
        onSynced: (() -> Unit)? = null,
    ) {
        viewModelScope.launch {
            withContext(ioDispatcher) {
                try {
                    cookieStore.syncToWebView(siteId, url)
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Throwable) {
                    // 同步失败不阻塞 WebView 继续加载。
                }
            }
            onSynced?.invoke()
        }
    }

    fun trackChallenge(
        challengeRequestId: String?,
        siteId: SiteId? = null,
        initialUrl: String? = null,
    ) {
        preserveChallengesOnClear = false
        if (challengeRequestId == null) return
        if (challengeRequestId in settledChallengeRequestIds) return
        activeChallengeRequestIds.add(challengeRequestId)
        if (_sessionState.value is WebAuthSessionState.Idle || _sessionState.value is WebAuthSessionState.Settled) {
            completing.set(false)
            _sessionState.value = WebAuthSessionState.Active
        }
        if (siteId != null) {
            viewModelScope.launch {
                if (challengeRequestId in activeChallengeRequestIds &&
                    challengeRequestId !in settledChallengeRequestIds
                ) {
                    ensureBaseline(challengeRequestId, siteId, initialUrl.orEmpty())
                }
            }
        }
    }

    /** 登录模式进入时记录初始 Cookie Header 基线，用于判断登录后 Cookie 是否发生变化。 */
    fun trackLogin(siteId: SiteId, initialUrl: String) {
        preserveChallengesOnClear = false
        if (_sessionState.value is WebAuthSessionState.Idle || _sessionState.value is WebAuthSessionState.Settled) {
            completing.set(false)
            _sessionState.value = WebAuthSessionState.Active
        }
        viewModelScope.launch {
            ensureLoginTracking(siteId, initialUrl)
        }
    }

    fun onPageFinished(
        siteId: SiteId,
        currentUrl: String,
        initialUrl: String,
        loginMode: Boolean,
        challengeRequestId: String?,
        isPopup: Boolean = false,
    ) {
        if (_sessionState.value is WebAuthSessionState.Completing ||
            _sessionState.value is WebAuthSessionState.Settled
        ) {
            return
        }
        if (!loginMode && challengeRequestId != null) {
            if (challengeRequestId in settledChallengeRequestIds) return
            trackChallenge(challengeRequestId)
        }
        // 主页与弹窗各自维护独立的可取消 Job；先取消旧 Job 再启动新 Job。
        if (isPopup) {
            popupPageFinishedJob?.cancel()
        } else {
            mainPageFinishedJob?.cancel()
        }
        val job = viewModelScope.launch {
            if (!loginMode && challengeRequestId != null) {
                if (challengeRequestId in settledChallengeRequestIds) return@launch
                ensureBaseline(challengeRequestId, siteId, initialUrl)
            }
            val tracking = if (loginMode) ensureLoginTracking(siteId, currentUrl) else null
            withContext(ioDispatcher) {
                if (loginMode) {
                    val urls = syncUrlsFor(siteId, currentUrl)
                    urls.forEach { targetUrl ->
                        cookieStore.syncFromWebView(siteId, targetUrl)
                    }
                    if (hasCoreLoginCookie(siteId, urls)) {
                        flushWebViewCookies()
                        cookieStore.flushPersistence(siteId)
                    }
                } else {
                    cookieStore.syncFromWebView(siteId, currentUrl)
                }
            }
            if (_sessionState.value is WebAuthSessionState.Completing) return@launch
            if (loginMode) {
                if (tracking != null) {
                    maybeRefreshAccountAfterLogin(siteId, currentUrl, tracking)
                }
            } else if (challengeRequestId != null) {
                if (challengeRequestId in settledChallengeRequestIds) return@launch
                // 过盾模式必须真正观察到 cf_clearance 的新值才自动放行，避免库中残留旧值时死循环。
                val baseline = challengeBaselines[challengeRequestId] ?: return@launch
                val initialClearance = baseline.initialCfClearance
                val newClearance = withContext(ioDispatcher) {
                    resolveLatestClearance(siteId, listOf(currentUrl, resolveMainUrl(siteId, currentUrl)))
                }
                if (!looksLikeChallengeOrLogin(currentUrl) &&
                    !newClearance.isNullOrBlank() &&
                    newClearance != initialClearance &&
                    sessionGeneration?.isClearanceChallenged(newClearance) != true
                ) {
                    sessionGeneration?.advanceClearanceGen(siteId, newClearance)
                    settleChallenge(challengeRequestId, succeeded = true)
                }
            }
        }
        if (isPopup) {
            popupPageFinishedJob = job
        } else {
            mainPageFinishedJob = job
        }
    }

    fun complete(
        siteId: SiteId,
        currentUrl: String,
        loginMode: Boolean,
        challengeRequestId: String?,
        onFinished: () -> Unit,
        extraSyncUrl: String? = null,
        onIncomplete: ((String) -> Unit)? = null,
    ) {
        if (!completing.compareAndSet(false, true)) return
        mainPageFinishedJob?.cancel()
        popupPageFinishedJob?.cancel()
        _sessionState.value = WebAuthSessionState.Completing
        _isCompleting.value = true
        viewModelScope.launch {
            var settledOutcome = false
            try {
                // 若过盾已被自动放行（处于终态），直接收尾导航，严禁重算基线污染新 cf_clearance。
                if (!loginMode && challengeRequestId != null && challengeRequestId in settledChallengeRequestIds) {
                    settledOutcome = true
                    _sessionState.value = WebAuthSessionState.Settled(succeeded = true)
                    onFinished()
                    return@launch
                }
                // 先同步当前页与弹窗页，最后同步站点注册主 URL，确保主域名会话 Cookie 为最新状态。
                val nonBlankUrls = syncUrlsFor(siteId, currentUrl, extraSyncUrl)
                withContext(ioDispatcher) {
                    nonBlankUrls.forEach { targetUrl ->
                        cookieStore.syncFromWebView(siteId, targetUrl)
                    }
                    cookieStore.flushPersistence(siteId)
                }
                if (loginMode) {
                    val refreshResult = refreshAccountWithResultSafely(siteId)
                    if (refreshResult is AccountRefreshResult.LoggedIn) {
                        settledOutcome = true
                    } else if (onIncomplete != null) {
                        val message = when (refreshResult) {
                            is AccountRefreshResult.Failed -> when (refreshResult.error) {
                                is ForumError.ChallengeRequired -> "当前仍需安全验证，请在页面完成验证后再点「完成」"
                                is ForumError.RateLimited -> "请求过于频繁，请稍后再试"
                                else -> "同步账号状态失败，请检查网络后重试"
                            }
                            AccountRefreshResult.LoggedOut -> "尚未检测到登录状态，请确认已完成登录后再点「完成」"
                            is AccountRefreshResult.LoggedIn -> ""
                        }
                        onIncomplete(message)
                        return@launch
                    }
                } else if (challengeRequestId != null) {
                    if (challengeRequestId in settledChallengeRequestIds) {
                        settledOutcome = true
                    } else {
                        val baseline = challengeBaselines[challengeRequestId]
                            ?: ensureBaseline(challengeRequestId, siteId, currentUrl)
                        val initialClearance = baseline.initialCfClearance
                        val newClearance = withContext(ioDispatcher) {
                            resolveLatestClearance(siteId, nonBlankUrls)
                        }
                        val verified = !looksLikeChallengeOrLogin(currentUrl) &&
                            !newClearance.isNullOrBlank() &&
                            newClearance != initialClearance &&
                            sessionGeneration?.isClearanceChallenged(newClearance) != true
                        if (verified) {
                            sessionGeneration?.advanceClearanceGen(siteId, newClearance)
                            settleChallenge(challengeRequestId, succeeded = true)
                            settledOutcome = true
                        } else {
                            settleChallenge(challengeRequestId, succeeded = false)
                        }
                    }
                }
                _sessionState.value = WebAuthSessionState.Settled(succeeded = settledOutcome)
                onFinished()
            } catch (cancel: CancellationException) {
                completing.set(false)
                _isCompleting.value = false
                if (_sessionState.value is WebAuthSessionState.Completing) {
                    _sessionState.value = WebAuthSessionState.Active
                }
                throw cancel
            } finally {
                _isCompleting.value = false
                if (_sessionState.value is WebAuthSessionState.Completing) {
                    _sessionState.value = WebAuthSessionState.Active
                }
                if (_sessionState.value !is WebAuthSessionState.Settled) {
                    completing.set(false)
                }
            }
        }
    }

    /**
     * 用户在登录页按返回键离开时：若检测到已写入登录 Cookie 或 Cookie 发生变化且尚未成功刷新账号，
     * 则先落盘 Cookie 并刷新一次账号，再始终放行退出（不阻塞返回）。
     */
    fun finishOnBack(
        siteId: SiteId,
        currentUrl: String,
        loginMode: Boolean,
        challengeRequestId: String?,
        onFinished: () -> Unit,
        extraSyncUrl: String? = null,
    ) {
        if (!loginMode) {
            cancel(challengeRequestId)
            onFinished()
            return
        }
        if (!completing.compareAndSet(false, true)) return
        mainPageFinishedJob?.cancel()
        popupPageFinishedJob?.cancel()
        _sessionState.value = WebAuthSessionState.Completing
        _isCompleting.value = true
        viewModelScope.launch {
            var loggedIn = false
            try {
                val tracking = ensureLoginTracking(siteId, currentUrl)
                val nonBlankUrls = syncUrlsFor(siteId, currentUrl, extraSyncUrl)
                val (currentHeader, hasCoreCookie) = withContext(ioDispatcher) {
                    nonBlankUrls.forEach { targetUrl ->
                        cookieStore.syncFromWebView(siteId, targetUrl)
                    }
                    cookieStore.flushPersistence(siteId)
                    combinedCookieHeader(siteId, nonBlankUrls) to hasCoreLoginCookie(siteId, nonBlankUrls)
                }
                val alreadyLoggedInWithSameHeader = synchronized(tracking) {
                    tracking.lastRefreshedSucceeded && tracking.lastRefreshedHeader == currentHeader
                }
                val hasKnownCoreCookies = coreLoginCookieNames(siteId).isNotEmpty()
                val shouldRefresh = if (hasKnownCoreCookies) {
                    // 已知站点仅在检测到真正登录令牌（如 V2EX 的 A2、Discourse 的 _t）时刷新，
                    // 避免未登录返回被匿名 Cookie 变化拖入网络等待。
                    hasCoreCookie
                } else {
                    tracking.baselineHeader != currentHeader
                }
                if (alreadyLoggedInWithSameHeader) {
                    loggedIn = true
                } else if (shouldRefresh) {
                    val result = withTimeoutOrNull(BACK_REFRESH_TIMEOUT_MS) {
                        refreshAccountWithResultSafely(siteId)
                    }
                    loggedIn = result is AccountRefreshResult.LoggedIn
                    if (result != null) {
                        synchronized(tracking) {
                            tracking.hasRefreshed = true
                            tracking.lastRefreshedSucceeded = loggedIn
                            tracking.lastRefreshedHeader = currentHeader
                        }
                    }
                }
                _sessionState.value = WebAuthSessionState.Settled(succeeded = loggedIn)
                onFinished()
            } catch (cancel: CancellationException) {
                completing.set(false)
                _isCompleting.value = false
                if (_sessionState.value is WebAuthSessionState.Completing) {
                    _sessionState.value = WebAuthSessionState.Active
                }
                throw cancel
            } finally {
                _isCompleting.value = false
                if (_sessionState.value is WebAuthSessionState.Completing) {
                    _sessionState.value = WebAuthSessionState.Active
                }
                // finishOnBack 结束后始终释放 completing，避免外部退出回调未弹出时把用户永久锁死在登录页。
                completing.set(false)
            }
        }
    }

    @Volatile
    private var preserveChallengesOnClear: Boolean = false

    fun markConfigurationChanging() {
        preserveChallengesOnClear = true
    }

    fun cancel(challengeRequestId: String?) {
        if (_sessionState.value is WebAuthSessionState.Completing) return
        if (challengeRequestId != null) {
            settleChallenge(challengeRequestId, succeeded = false)
        }
    }

    override fun onCleared() {
        mainPageFinishedJob?.cancel()
        popupPageFinishedJob?.cancel()
        if (!preserveChallengesOnClear) {
            activeChallengeRequestIds.toList().forEach { requestId ->
                settleChallenge(requestId, succeeded = false)
            }
        }
        activeChallengeRequestIds.clear()
        challengeBaselines.clear()
        loginTracking.clear()
        super.onCleared()
    }

    private suspend fun ensureBaseline(
        challengeRequestId: String,
        siteId: SiteId,
        initialUrl: String,
    ): ChallengeBaseline {
        val baseline = challengeBaselines[challengeRequestId] ?: run {
            val initialCfClearance = withContext(ioDispatcher) {
                cookieStore.cfClearanceValue(siteId, initialUrl)
            }
            val created = ChallengeBaseline(
                siteId = siteId,
                initialCfClearance = initialCfClearance,
            )
            challengeBaselines.putIfAbsent(challengeRequestId, created) ?: created
        }
        val initialClearance = baseline.initialCfClearance
        if (!initialClearance.isNullOrBlank()) {
            sessionGeneration?.markClearanceChallenged(initialClearance)
        }
        return baseline
    }

    private suspend fun ensureLoginTracking(siteId: SiteId, url: String): LoginTrackingState {
        loginTracking[siteId.value]?.let { return it }
        val urls = syncUrlsFor(siteId, url)
        val baselineHeader = withContext(ioDispatcher) {
            combinedCookieHeader(siteId, urls)
        }
        return loginTracking.putIfAbsent(
            siteId.value,
            LoginTrackingState(baselineHeader = baselineHeader),
        ) ?: loginTracking.getValue(siteId.value)
    }

    private suspend fun maybeRefreshAccountAfterLogin(
        siteId: SiteId,
        currentUrl: String,
        tracking: LoginTrackingState,
    ) {
        // 登录页、signin 与 CF 中间跳转页不刷新账号，避免反复请求 /session/current.json。
        if (looksLikeChallengeOrLogin(currentUrl)) return
        val urls = syncUrlsFor(siteId, currentUrl)
        val (currentHeader, hasCoreCookie) = withContext(ioDispatcher) {
            combinedCookieHeader(siteId, urls) to hasCoreLoginCookie(siteId, urls)
        }
        val headerChanged = tracking.baselineHeader != currentHeader
        if (!hasCoreCookie && !headerChanged) return
        val alreadyRefreshed = synchronized(tracking) {
            tracking.hasRefreshed && tracking.lastRefreshedHeader == currentHeader
        }
        if (alreadyRefreshed) return
        val result = refreshAccountWithResultSafely(siteId)
        synchronized(tracking) {
            tracking.hasRefreshed = true
            tracking.lastRefreshedSucceeded = result is AccountRefreshResult.LoggedIn
            tracking.lastRefreshedHeader = currentHeader
        }
    }

    private fun coreLoginCookieNames(siteId: SiteId): List<String> = when (siteId) {
        SiteId.V2EX -> listOf("A2")
        // Discourse 的 `_forum_session` 会下发给匿名访客，仅 `_t` 表示已登录会话令牌。
        SiteId.LINUX_DO -> listOf("_t")
        else -> emptyList()
    }

    private fun hasCoreLoginCookie(siteId: SiteId, urls: List<String>): Boolean {
        val names = coreLoginCookieNames(siteId)
        if (names.isEmpty()) return false
        return urls.any { url ->
            names.any { name -> !cookieStore.cookieValue(siteId, url, name).isNullOrBlank() }
        }
    }

    private fun combinedCookieHeader(siteId: SiteId, urls: List<String>): String? {
        val parts = urls.mapNotNull { url ->
            cookieStore.getCookieHeader(siteId, url)?.takeIf { it.isNotBlank() }
        }.distinct()
        return if (parts.isEmpty()) null else parts.joinToString(" | ")
    }

    private fun syncUrlsFor(
        siteId: SiteId,
        currentUrl: String,
        extraSyncUrl: String? = null,
    ): List<String> {
        val urls = linkedSetOf<String>()
        if (currentUrl.isNotBlank()) urls.add(currentUrl)
        if (!extraSyncUrl.isNullOrBlank()) urls.add(extraSyncUrl)
        val mainUrl = resolveMainUrl(siteId, currentUrl)
        if (mainUrl.isNotBlank()) {
            // 将主站 URL 放到最后，确保主域名会话 Cookie 始终是最新同步结果。
            urls.remove(mainUrl)
            urls.add(mainUrl)
        }
        return urls.toList()
    }

    private fun resolveLatestClearance(siteId: SiteId, candidateUrls: List<String>): String? {
        for (candidate in candidateUrls) {
            if (candidate.isBlank()) continue
            val value = cookieStore.cfClearanceValue(siteId, candidate)
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private fun resolveMainUrl(siteId: SiteId, fallbackUrl: String): String {
        val baseUrl = siteRegistry?.find(siteId)?.descriptor?.baseUrl?.trim().orEmpty()
        return baseUrl.ifBlank { fallbackUrl }
    }

    private fun settleChallenge(challengeRequestId: String, succeeded: Boolean) {
        if (!settledChallengeRequestIds.add(challengeRequestId)) return
        challengeBridge.completeChallenge(challengeRequestId, succeeded)
        activeChallengeRequestIds.remove(challengeRequestId)
        challengeBaselines.remove(challengeRequestId)
        if (_sessionState.value !is WebAuthSessionState.Completing) {
            _sessionState.value = WebAuthSessionState.Settled(succeeded = succeeded)
        }
    }

    private suspend fun refreshAccountWithResultSafely(siteId: SiteId): AccountRefreshResult =
        try {
            sessionCoordinator.refreshAccountWithResult(siteId, allowChallengeRetry = false)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            AccountRefreshResult.Failed(error)
        }

    private fun looksLikeChallengeOrLogin(url: String): Boolean {
        val normalized = normalizeTransientUrl(url)
        val path = runCatching { java.net.URI(normalized).rawPath }
            .getOrNull()
            ?.lowercase(Locale.ROOT)
            ?.trimEnd('/')
            ?: normalized.lowercase(Locale.ROOT)
        return path.contains("/cdn-cgi/challenge") ||
            path == "/challenge" ||
            path.startsWith("/challenge/") ||
            path == "/login" ||
            path.startsWith("/login/") ||
            path == "/signin" ||
            path.startsWith("/signin/")
    }

    /**
     * 去除 Cloudflare `__cf_chl*` 中间态查询参数，既避免把中间态误判为已跳离挑战页，
     * 也避免中间态参数干扰 URL 比较。
     */
    private fun normalizeTransientUrl(url: String): String {
        val trimmed = url.trim()
        val hashIndex = trimmed.indexOf('#')
        val main = if (hashIndex >= 0) trimmed.substring(0, hashIndex) else trimmed
        val fragment = if (hashIndex >= 0) trimmed.substring(hashIndex) else ""
        val queryIndex = main.indexOf('?')
        if (queryIndex < 0) return main + fragment
        val base = main.substring(0, queryIndex)
        val query = main.substring(queryIndex + 1)
        val params = if (query.isEmpty()) emptyList() else query.split('&')
        val keptParams = params.filterNot { param ->
            param.substringBefore('=').startsWith("__cf_chl", ignoreCase = true)
        }
        val rebuiltQuery = if (keptParams.isEmpty()) "" else "?" + keptParams.joinToString("&")
        return base + rebuiltQuery + fragment
    }

    private companion object {
        const val BACK_REFRESH_TIMEOUT_MS = 2_500L
    }
}
