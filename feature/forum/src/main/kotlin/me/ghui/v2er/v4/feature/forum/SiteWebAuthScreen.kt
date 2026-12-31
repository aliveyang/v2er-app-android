package me.ghui.v2er.v4.feature.forum

import android.annotation.SuppressLint
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import me.ghui.v2er.v4.core.data.SiteSessionCoordinator
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import javax.inject.Inject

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
    private val challengeBaselines = ConcurrentHashMap<String, ChallengeBaseline>()
    private val loginTracking = ConcurrentHashMap<String, LoginTrackingState>()
    private var pageFinishedJob: Job? = null
    private val completing = AtomicBoolean(false)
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
        if (challengeRequestId == null) return
        activeChallengeRequestIds.add(challengeRequestId)
        if (siteId != null) {
            viewModelScope.launch {
                if (challengeRequestId in activeChallengeRequestIds) {
                    ensureBaseline(challengeRequestId, siteId, initialUrl.orEmpty())
                }
            }
        }
    }

    /** 登录模式进入时记录初始 Cookie Header 基线，用于判断登录后 Cookie 是否发生变化。 */
    fun trackLogin(siteId: SiteId, initialUrl: String) {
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
    ) {
        if (!loginMode && challengeRequestId != null) {
            trackChallenge(challengeRequestId)
        }
        // 单个可取消 Job：新的页面回调到来时取消旧 Job，避免多条 refreshAccount/过盾核验并发竞态。
        pageFinishedJob?.cancel()
        pageFinishedJob = viewModelScope.launch {
            if (!loginMode && challengeRequestId != null) {
                ensureBaseline(challengeRequestId, siteId, initialUrl)
            }
            val tracking = if (loginMode) ensureLoginTracking(siteId, currentUrl) else null
            withContext(ioDispatcher) {
                cookieStore.syncFromWebView(siteId, currentUrl)
            }
            if (loginMode) {
                if (tracking != null) {
                    maybeRefreshAccountAfterLogin(siteId, currentUrl, tracking)
                }
            } else if (challengeRequestId != null) {
                // 过盾模式必须真正观察到 cf_clearance 的新值才自动放行，避免库中残留旧值时死循环。
                val baseline = challengeBaselines[challengeRequestId] ?: return@launch
                val initialClearance = baseline.initialCfClearance
                val newClearance = withContext(ioDispatcher) {
                    cookieStore.cfClearanceValue(siteId, currentUrl)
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
    }

    fun complete(
        siteId: SiteId,
        currentUrl: String,
        loginMode: Boolean,
        challengeRequestId: String?,
        onFinished: () -> Unit,
        extraSyncUrl: String? = null,
    ) {
        if (!completing.compareAndSet(false, true)) return
        pageFinishedJob?.cancel()
        _isCompleting.value = true
        viewModelScope.launch {
            try {
                // 优先按站点注册主 URL（或父页 currentUrl）同步 Cookie；Popup 不会改写父页 URL。
                val syncUrls = linkedSetOf(
                    resolveMainUrl(siteId, currentUrl),
                    currentUrl,
                )
                if (!extraSyncUrl.isNullOrBlank()) {
                    syncUrls.add(extraSyncUrl)
                }
                withContext(ioDispatcher) {
                    syncUrls.filter { it.isNotBlank() }.forEach { targetUrl ->
                        cookieStore.syncFromWebView(siteId, targetUrl)
                    }
                }
                if (loginMode) {
                    refreshAccountSafely(siteId)
                } else if (challengeRequestId != null) {
                    val baseline = challengeBaselines[challengeRequestId]
                        ?: ensureBaseline(challengeRequestId, siteId, currentUrl)
                    val initialClearance = baseline.initialCfClearance
                    val newClearance = withContext(ioDispatcher) {
                        cookieStore.cfClearanceValue(siteId, currentUrl)
                    }
                    val verified = !looksLikeChallengeOrLogin(currentUrl) &&
                        !newClearance.isNullOrBlank() &&
                        newClearance != initialClearance &&
                        sessionGeneration?.isClearanceChallenged(newClearance) != true
                    if (verified) {
                        sessionGeneration?.advanceClearanceGen(siteId, newClearance)
                        settleChallenge(challengeRequestId, succeeded = true)
                    } else {
                        settleChallenge(challengeRequestId, succeeded = false)
                    }
                }
                onFinished()
            } finally {
                completing.set(false)
                _isCompleting.value = false
            }
        }
    }

    fun cancel(challengeRequestId: String?) {
        if (challengeRequestId != null) {
            settleChallenge(challengeRequestId, succeeded = false)
        }
    }

    override fun onCleared() {
        pageFinishedJob?.cancel()
        activeChallengeRequestIds.toList().forEach { requestId ->
            challengeBridge.completeChallenge(requestId, succeeded = false)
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
        val baselineHeader = withContext(ioDispatcher) {
            cookieStore.getCookieHeader(siteId, url)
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
        val (currentHeader, hasCoreCookie) = withContext(ioDispatcher) {
            cookieStore.getCookieHeader(siteId, currentUrl) to hasCoreLoginCookie(siteId, currentUrl)
        }
        val headerChanged = tracking.baselineHeader != currentHeader
        if (!hasCoreCookie && !headerChanged) return
        val alreadyRefreshed = synchronized(tracking) {
            tracking.hasRefreshed && tracking.lastRefreshedHeader == currentHeader
        }
        if (alreadyRefreshed) return
        refreshAccountSafely(siteId)
        synchronized(tracking) {
            tracking.hasRefreshed = true
            tracking.lastRefreshedHeader = currentHeader
        }
    }

    private fun hasCoreLoginCookie(siteId: SiteId, url: String): Boolean {
        val names = when (siteId) {
            SiteId.V2EX -> listOf("A2")
            SiteId.LINUX_DO -> listOf("_t", "_forum_session")
            else -> emptyList()
        }
        return names.any { name -> !cookieStore.cookieValue(siteId, url, name).isNullOrBlank() }
    }

    private fun resolveMainUrl(siteId: SiteId, fallbackUrl: String): String {
        val baseUrl = siteRegistry?.find(siteId)?.descriptor?.baseUrl?.trim().orEmpty()
        return baseUrl.ifBlank { fallbackUrl }
    }

    private fun settleChallenge(challengeRequestId: String, succeeded: Boolean) {
        challengeBridge.completeChallenge(challengeRequestId, succeeded)
        activeChallengeRequestIds.remove(challengeRequestId)
        challengeBaselines.remove(challengeRequestId)
    }

    private suspend fun refreshAccountSafely(siteId: SiteId) {
        try {
            sessionCoordinator.refreshAccount(siteId)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // 登录页可能尚未完成，忽略本次账号刷新失败。
        }
    }

    private fun looksLikeChallengeOrLogin(url: String): Boolean {
        val lower = normalizeTransientUrl(url).lowercase()
        return lower.contains("cdn-cgi/challenge") ||
            lower.contains("/challenge") ||
            lower.contains("/login") ||
            lower.contains("/signin")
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
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SiteWebAuthScreen(
    siteId: SiteId,
    url: String,
    title: String = "",
    challengeRequestId: String? = null,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    onBrowserAuthClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: SiteWebAuthViewModel = hiltViewModel(),
) {
    val loginMode = challengeRequestId == null
    var currentUrl by remember(url) { mutableStateOf(url) }
    var popupUrl by remember(url) { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var popupWebView by remember { mutableStateOf<WebView?>(null) }
    val isCompleting by viewModel.isCompleting.collectAsStateWithLifecycle()

    fun isAllowedNavigationUrl(targetUrl: String?): Boolean {
        val scheme = targetUrl?.trim()?.substringBefore(':', "")?.lowercase(Locale.ROOT)
        return scheme == "https"
    }

    fun shouldBlockNavigation(request: WebResourceRequest?): Boolean =
        !isAllowedNavigationUrl(request?.url?.toString())

    @Suppress("DEPRECATION")
    fun configureAuthWebView(target: WebView) {
        target.settings.apply {
            userAgentString = viewModel.userAgentFor(siteId)
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
        }
        runCatching { CookieManager.getInstance().setAcceptCookie(true) }
        runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(target, true) }
    }

    fun destroyWebViewSafely(target: WebView) {
        runCatching { target.clearCache(false) }
        runCatching { target.clearFormData() }
        (target.parent as? ViewGroup)?.removeView(target)
        runCatching { target.stopLoading() }
        runCatching { target.destroy() }
    }

    fun closePopup() {
        popupWebView?.let { popup ->
            destroyWebViewSafely(popup)
        }
        popupWebView = null
        popupUrl = null
    }

    BackHandler {
        val popup = popupWebView
        val webView = webViewRef
        when {
            popup != null && popup.canGoBack() -> popup.goBack()
            popup != null -> closePopup()
            webView != null && webView.canGoBack() -> webView.goBack()
            else -> {
                viewModel.cancel(challengeRequestId)
                onCancel()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            closePopup()
            webViewRef?.let { webView ->
                destroyWebViewSafely(webView)
            }
            webViewRef = null
        }
    }

    DisposableEffect(challengeRequestId) {
        viewModel.trackChallenge(challengeRequestId, siteId, url)
        if (loginMode) {
            viewModel.trackLogin(siteId, url)
        }
        onDispose {
            viewModel.cancel(challengeRequestId)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = title.ifBlank { if (loginMode) "登录" else "安全验证" },
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            viewModel.cancel(challengeRequestId)
                            onCancel()
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (loginMode && onBrowserAuthClick != null) {
                        TextButton(
                            onClick = onBrowserAuthClick,
                            enabled = !isCompleting,
                        ) {
                            Text("浏览器授权")
                        }
                    }
                    TextButton(
                        onClick = {
                            viewModel.complete(
                                siteId = siteId,
                                currentUrl = currentUrl,
                                loginMode = loginMode,
                                challengeRequestId = challengeRequestId,
                                onFinished = onDone,
                                extraSyncUrl = popupUrl,
                            )
                        },
                        enabled = !isCompleting,
                    ) {
                        Text("完成")
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        configureAuthWebView(this)
                        webChromeClient = object : WebChromeClient() {
                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message?,
                            ): Boolean {
                                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                closePopup()
                                val child = WebView(context).apply {
                                    configureAuthWebView(this)
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onCloseWindow(window: WebView?) {
                                            closePopup()
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): Boolean = shouldBlockNavigation(request)

                                        override fun onPageFinished(childView: WebView?, pageUrl: String?) {
                                            if (!pageUrl.isNullOrBlank()) {
                                                popupUrl = pageUrl
                                                if (viewModel.isSitePage(siteId, pageUrl)) {
                                                    viewModel.onPageFinished(
                                                        siteId = siteId,
                                                        currentUrl = pageUrl,
                                                        initialUrl = url,
                                                        loginMode = loginMode,
                                                        challengeRequestId = challengeRequestId,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                popupWebView = child
                                transport.webView = child
                                resultMsg.sendToTarget()
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean = shouldBlockNavigation(request)

                            override fun onPageFinished(view: WebView?, pageUrl: String?) {
                                val finishedUrl = pageUrl ?: currentUrl
                                currentUrl = finishedUrl
                                viewModel.onPageFinished(
                                    siteId = siteId,
                                    currentUrl = finishedUrl,
                                    initialUrl = url,
                                    loginMode = loginMode,
                                    challengeRequestId = challengeRequestId,
                                )
                            }
                        }
                        webViewRef = this
                        val target = this
                        viewModel.syncToWebView(siteId, url) {
                            if (webViewRef === target) {
                                target.loadUrl(url)
                            }
                        }
                    }
                },
            )

            val activePopup = popupWebView
            if (activePopup != null) {
                key(activePopup) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Scaffold(
                            topBar = {
                                TopAppBar(
                                    title = {
                                        Text(
                                            text = "安全验证 / 授权窗口",
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                    },
                                    navigationIcon = {
                                        IconButton(onClick = { closePopup() }) {
                                            Icon(Icons.Outlined.Close, contentDescription = "关闭弹窗")
                                        }
                                    },
                                )
                            },
                        ) { popupPadding ->
                            AndroidView(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(popupPadding),
                                factory = { activePopup },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 仅清理指定站点源的 WebStorage（localStorage / IndexedDB 等），失败时静默忽略以兼容 JVM 单测。
 */
object SiteWebStorageCleaner {
    fun clearOrigin(origin: String) {
        val normalized = origin.trim().trimEnd('/')
        if (normalized.isEmpty()) return
        runCatching { WebStorage.getInstance().deleteOrigin(normalized) }
    }

    fun clearForBaseUrl(baseUrl: String) {
        val normalized = baseUrl.trim().trimEnd('/')
        if (normalized.isEmpty()) return
        clearOrigin(normalized)
    }
}
