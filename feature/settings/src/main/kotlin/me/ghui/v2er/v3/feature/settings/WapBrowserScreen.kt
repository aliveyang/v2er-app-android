package me.ghui.v2er.v3.feature.settings

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.ui.component.V2erTopBar

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WapBrowserScreen(
    url: String,
    title: String? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember(url) { mutableStateOf(url) }
    var pageTitle by remember(title, url) { mutableStateOf(title?.takeIf { it.isNotBlank() } ?: url) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                runCatching { (parent as? android.view.ViewGroup)?.removeView(this) }
                webViewClient = WebViewClient()
                webChromeClient = null
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            V2erTopBar(
                title = pageTitle,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = "更多操作",
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("刷新") },
                                onClick = {
                                    menuExpanded = false
                                    webViewRef?.reload()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("复制链接") },
                                onClick = {
                                    menuExpanded = false
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                        as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("url", currentUrl))
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("已复制链接")
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("分享") },
                                onClick = {
                                    menuExpanded = false
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, pageTitle)
                                        putExtra(Intent.EXTRA_TEXT, "$pageTitle\n$currentUrl")
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(shareIntent, "分享链接"))
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("在外部浏览器中打开") },
                                onClick = {
                                    menuExpanded = false
                                    val parsed = runCatching { Uri.parse(currentUrl) }.getOrNull()
                                    val scheme = parsed?.scheme?.lowercase().orEmpty()
                                    if (parsed == null || (scheme != "http" && scheme != "https")) {
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("不支持打开该类型链接")
                                        }
                                        return@DropdownMenuItem
                                    }
                                    val externalIntent = Intent(Intent.ACTION_VIEW, parsed)
                                    runCatching { context.startActivity(externalIntent) }
                                        .onFailure {
                                            coroutineScope.launch {
                                                snackbarHostState.showSnackbar("未找到可用的外部浏览器")
                                            }
                                        }
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        val isDarkTheme = me.ghui.v2er.v3.core.ui.theme.LocalV2erDarkTheme.current
        var pageError by remember { mutableStateOf<String?>(null) }
        var webViewInstanceKey by remember { mutableIntStateOf(0) }
        var renderProcessCrashed by remember { mutableStateOf(false) }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .clipToBounds(),
        ) {
            key(webViewInstanceKey) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            webViewRef = this
                            val cookieManager = CookieManager.getInstance()
                            cookieManager.setAcceptCookie(true)
                            cookieManager.setAcceptThirdPartyCookies(this, false)

                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.isAlgorithmicDarkeningAllowed = isDarkTheme
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            @Suppress("DEPRECATION")
                            settings.allowFileAccessFromFileURLs = false
                            @Suppress("DEPRECATION")
                            settings.allowUniversalAccessFromFileURLs = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }

                                override fun onReceivedTitle(view: WebView?, receivedTitle: String?) {
                                    if (!receivedTitle.isNullOrBlank()) {
                                        pageTitle = receivedTitle
                                    }
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val target = request?.url ?: return true
                                    val scheme = target.scheme?.lowercase().orEmpty()
                                    if (scheme == "http" || scheme == "https") {
                                        if (request.isForMainFrame) {
                                            currentUrl = target.toString()
                                        }
                                        return false
                                    }
                                    // 禁止从网页自动拉起 v2er://、intent://、file://、javascript: 等非安全 scheme。
                                    return true
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: android.webkit.SslErrorHandler?,
                                    error: android.net.http.SslError?,
                                ) {
                                    handler?.cancel()
                                    if (isMainFrameSslError(error?.url, view?.url, currentUrl, url)) {
                                        pageError = "SSL 证书校验失败，已阻止不安全连接"
                                    }
                                }

                                override fun onPageStarted(
                                    view: WebView?,
                                    startedUrl: String?,
                                    favicon: Bitmap?,
                                ) {
                                    pageError = null
                                    if (!startedUrl.isNullOrBlank()) {
                                        currentUrl = startedUrl
                                    }
                                    canGoBack = view?.canGoBack() == true
                                }

                                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                                    if (!finishedUrl.isNullOrBlank()) {
                                        currentUrl = finishedUrl
                                    }
                                    canGoBack = view?.canGoBack() == true
                                    CookieManager.getInstance().flush()
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: android.webkit.WebResourceError?,
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        pageError = error?.description?.toString()
                                            ?.takeIf { it.isNotBlank() }
                                            ?: "网页加载失败，请检查网络连接"
                                    }
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: android.webkit.RenderProcessGoneDetail?,
                                ): Boolean {
                                    view?.let { crashed ->
                                        runCatching {
                                            (crashed.parent as? android.view.ViewGroup)?.removeView(crashed)
                                            crashed.destroy()
                                        }
                                    }
                                    if (webViewRef === view) {
                                        webViewRef = null
                                    }
                                    renderProcessCrashed = true
                                    pageError = "浏览器渲染进程已重启，请点击重试"
                                    return true
                                }
                            }

                            val targetUrl = currentUrl.ifBlank { url }
                            val initialScheme = runCatching { Uri.parse(targetUrl).scheme?.lowercase() }.getOrNull()
                            // tag 始终记录外部传入的初始 url，避免崩溃重建加载 currentUrl 后在 update 中被强行重置回初始 url。
                            tag = url
                            if (initialScheme == "http" || initialScheme == "https") {
                                loadUrl(targetUrl)
                            } else {
                                pageError = "不支持在内置浏览器中打开该链接协议"
                            }
                        }
                    },
                    update = { webView ->
                        webView.settings.isAlgorithmicDarkeningAllowed = isDarkTheme
                        if (webView.tag != url) {
                            val nextScheme = runCatching { Uri.parse(url).scheme?.lowercase() }.getOrNull()
                            webView.tag = url
                            if (nextScheme == "http" || nextScheme == "https") {
                                webView.loadUrl(url)
                            } else {
                                pageError = "不支持在内置浏览器中打开该链接协议"
                            }
                        }
                    },
                )
                }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
                )
            }

            if (pageError != null) {
                androidx.compose.material3.Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = androidx.compose.material3.MaterialTheme.colorScheme.background,
                ) {
                    me.ghui.v2er.v3.core.ui.component.ErrorState(
                        message = pageError.orEmpty(),
                        onRetry = {
                            pageError = null
                            if (renderProcessCrashed || webViewRef == null) {
                                renderProcessCrashed = false
                                webViewInstanceKey++
                            } else {
                                webViewRef?.reload()
                            }
                        },
                    )
                }
            }
        }
    }
}

internal fun isMainFrameSslError(
    errorUrl: String?,
    webViewUrl: String?,
    currentUrl: String,
    initialUrl: String,
): Boolean {
    fun hostOf(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }?.let { candidate ->
        runCatching { java.net.URI(candidate).host?.lowercase(java.util.Locale.ROOT) }.getOrNull()
    }

    val failedHost = hostOf(errorUrl) ?: return true
    val activeHosts = listOfNotNull(hostOf(webViewUrl), hostOf(currentUrl))
    val candidateHosts = if (activeHosts.isNotEmpty()) {
        activeHosts
    } else {
        listOfNotNull(hostOf(initialUrl))
    }
    if (candidateHosts.isEmpty()) return true
    return candidateHosts.any { it == failedHost }
}
