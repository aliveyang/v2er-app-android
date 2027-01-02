package me.ghui.v2er.v4.feature.forum

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.ghui.v2er.v4.core.forum.SiteId
import java.util.Locale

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
    var popupUrl by remember(url) { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var popupWebView by remember { mutableStateOf<WebView?>(null) }
    val isCompleting by viewModel.isCompleting.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()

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
        if (isCompleting) return@BackHandler
        val popup = popupWebView
        val webView = webViewRef
        when {
            popup != null && popup.canGoBack() -> popup.goBack()
            popup != null -> closePopup()
            webView != null && webView.canGoBack() -> webView.goBack()
            else -> {
                viewModel.finishOnBack(
                    siteId = siteId,
                    currentUrl = currentUrl,
                    loginMode = loginMode,
                    challengeRequestId = challengeRequestId,
                    onFinished = onCancel,
                    extraSyncUrl = popupUrl,
                )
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

    DisposableEffect(siteId, url, challengeRequestId) {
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
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
                        enabled = !isCompleting,
                        onClick = {
                            viewModel.finishOnBack(
                                siteId = siteId,
                                currentUrl = currentUrl,
                                loginMode = loginMode,
                                challengeRequestId = challengeRequestId,
                                onFinished = onCancel,
                                extraSyncUrl = popupUrl,
                            )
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
                                extraSyncUrl = popupUrl,
                                onIncomplete = if (loginMode) {
                                    { message ->
                                        snackbarScope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            snackbarHostState.showSnackbar(message)
                                        }
                                    }
                                } else {
                                    null
                                },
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
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        configureAuthWebView(this)
                        webChromeClient = object : WebChromeClient() {
                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message?,
                            ): Boolean {
                                // 拒绝非用户手势触发的自动弹窗，防止恶意页面静默伪造登录窗口钓鱼。
                                if (!isUserGesture) return false
                                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                closePopup()
                                val child = WebView(context).apply {
                                    layoutParams = android.view.ViewGroup.LayoutParams(
                                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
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

                                        override fun onRenderProcessGone(
                                            childView: WebView?,
                                            detail: RenderProcessGoneDetail?,
                                        ): Boolean {
                                            closePopup()
                                            return true
                                        }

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
                                                        isPopup = true,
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

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?,
                            ): Boolean {
                                closePopup()
                                view?.let { destroyWebViewSafely(it) }
                                if (webViewRef === view) {
                                    webViewRef = null
                                }
                                viewModel.cancel(challengeRequestId)
                                onCancel()
                                return true
                            }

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
                                        val popupHost = remember(popupUrl) {
                                            popupUrl?.let { raw ->
                                                runCatching { Uri.parse(raw).host }.getOrNull()
                                            }?.takeIf { it.isNotBlank() }
                                        }
                                        Column {
                                            Text(
                                                text = "安全验证 / 授权窗口",
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                            if (popupHost != null) {
                                                Text(
                                                    text = popupHost,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                )
                                            }
                                        }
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
