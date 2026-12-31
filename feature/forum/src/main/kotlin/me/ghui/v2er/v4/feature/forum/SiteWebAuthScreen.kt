package me.ghui.v2er.v4.feature.forum

import android.annotation.SuppressLint
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import me.ghui.v2er.v4.core.data.SiteSessionCoordinator
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteCookieStore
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
) : ViewModel() {

    @Inject
    constructor(
        cookieStore: SiteCookieStore,
        userAgentProvider: SiteUserAgentProvider,
        sessionCoordinator: SiteSessionCoordinator,
        challengeBridge: ChallengeBridge,
    ) : this(
        cookieStore = cookieStore,
        userAgentProvider = userAgentProvider,
        sessionCoordinator = sessionCoordinator,
        challengeBridge = challengeBridge,
        ioDispatcher = Dispatchers.IO,
    )

    private val activeChallengeRequestIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val challengeBaselines = ConcurrentHashMap<String, ChallengeBaseline>()
    private val completing = AtomicBoolean(false)
    private val _isCompleting = MutableStateFlow(false)
    val isCompleting: StateFlow<Boolean> = _isCompleting.asStateFlow()

    private data class ChallengeBaseline(
        val siteId: SiteId,
        val initialCfClearance: String?,
    )

    fun userAgentFor(siteId: SiteId): String = userAgentProvider.userAgentFor(siteId)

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
            ensureBaseline(challengeRequestId, siteId, initialUrl.orEmpty())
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
            ensureBaseline(challengeRequestId, siteId, initialUrl)
        }
        viewModelScope.launch {
            withContext(ioDispatcher) {
                cookieStore.syncFromWebView(siteId, currentUrl)
            }
            if (loginMode) {
                refreshAccountSafely(siteId)
            } else if (challengeRequestId != null) {
                // 过盾模式必须真正观察到 cf_clearance 的新值才自动放行，避免库中残留旧值时死循环。
                val initialClearance = challengeBaselines[challengeRequestId]?.initialCfClearance
                val newClearance = cookieStore.cfClearanceValue(siteId, currentUrl)
                if (!looksLikeChallengeOrLogin(currentUrl) &&
                    !newClearance.isNullOrBlank() &&
                    newClearance != initialClearance
                ) {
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
    ) {
        if (!completing.compareAndSet(false, true)) return
        _isCompleting.value = true
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    cookieStore.syncFromWebView(siteId, currentUrl)
                }
                if (loginMode) {
                    refreshAccountSafely(siteId)
                } else if (challengeRequestId != null) {
                    settleChallenge(challengeRequestId, succeeded = true)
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
        activeChallengeRequestIds.toList().forEach { requestId ->
            challengeBridge.completeChallenge(requestId, succeeded = false)
        }
        activeChallengeRequestIds.clear()
        challengeBaselines.clear()
        super.onCleared()
    }

    private fun ensureBaseline(challengeRequestId: String, siteId: SiteId, initialUrl: String) {
        challengeBaselines.putIfAbsent(
            challengeRequestId,
            ChallengeBaseline(
                siteId = siteId,
                initialCfClearance = cookieStore.cfClearanceValue(siteId, initialUrl),
            ),
        )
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
    modifier: Modifier = Modifier,
    viewModel: SiteWebAuthViewModel = hiltViewModel(),
) {
    val loginMode = challengeRequestId == null
    var currentUrl by remember(url) { mutableStateOf(url) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var popupWebView by remember { mutableStateOf<WebView?>(null) }
    val isCompleting by viewModel.isCompleting.collectAsStateWithLifecycle()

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
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
        }
        runCatching { CookieManager.getInstance().setAcceptCookie(true) }
        runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(target, true) }
    }

    fun destroyWebViewSafely(target: WebView) {
        (target.parent as? ViewGroup)?.removeView(target)
        target.stopLoading()
        target.destroy()
    }

    fun closePopup() {
        popupWebView?.let { popup ->
            destroyWebViewSafely(popup)
        }
        popupWebView = null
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
                    TextButton(
                        onClick = {
                            viewModel.complete(
                                siteId = siteId,
                                currentUrl = currentUrl,
                                loginMode = loginMode,
                                challengeRequestId = challengeRequestId,
                                onFinished = onDone,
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
                                        override fun onPageFinished(childView: WebView?, pageUrl: String?) {
                                            if (!pageUrl.isNullOrBlank()) {
                                                currentUrl = pageUrl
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
                                popupWebView = child
                                transport.webView = child
                                resultMsg.sendToTarget()
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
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
