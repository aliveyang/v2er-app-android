package me.ghui.v2er.v3.feature.auth

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.ghui.v2er.v3.core.ui.component.ErrorState
import me.ghui.v2er.v3.core.ui.component.LoadingState
import me.ghui.v2er.v3.core.ui.component.V2erTopBar

private const val GOOGLE_OAUTH_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoogleSignInScreen(
    once: String,
    onBack: () -> Unit,
    onLoginSuccess: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GoogleSignInViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var progress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webError by remember { mutableStateOf<String?>(null) }
    var canGoBack by remember { mutableStateOf(false) }

    val startUrl = remember(once, uiState.baseOrigin) {
        "${uiState.baseOrigin}/auth/google?once=${Uri.encode(once)}"
    }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                GoogleSignInEvent.LoginSuccess -> onLoginSuccess()
            }
        }
    }

    LaunchedEffect(uiState.errorMessage) {
        val message = uiState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearError()
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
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
                title = "Google 登录",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Box(modifier = Modifier.fillMaxSize()) {
                if (!uiState.isOriginReady) {
                    LoadingState(message = "正在准备登录环境...")
                } else {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            WebView(context).apply {
                                webViewRef = this
                                val cookieManager = CookieManager.getInstance()
                                cookieManager.setAcceptCookie(true)
                                cookieManager.setAcceptThirdPartyCookies(this, true)

                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.userAgentString = GOOGLE_OAUTH_USER_AGENT

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        progress = newProgress
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val url = request?.url?.toString().orEmpty()
                                        if (isV2exLoginCompleted(url, uiState.baseOrigin)) {
                                            CookieManager.getInstance().flush()
                                            viewModel.onDailyMissionRedirect()
                                            return true
                                        }
                                        return false
                                    }

                                    override fun onPageStarted(
                                        view: WebView?,
                                        url: String?,
                                        favicon: Bitmap?,
                                    ) {
                                        webError = null
                                        canGoBack = view?.canGoBack() == true
                                        if (url != null && isV2exLoginCompleted(url, uiState.baseOrigin)) {
                                            CookieManager.getInstance().flush()
                                            viewModel.onDailyMissionRedirect()
                                        }
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        canGoBack = view?.canGoBack() == true
                                        if (url != null && isV2exLoginCompleted(url, uiState.baseOrigin)) {
                                            CookieManager.getInstance().flush()
                                            viewModel.onDailyMissionRedirect()
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?,
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            webError = error?.description?.toString()
                                                ?.takeIf { it.isNotBlank() }
                                                ?: "网页加载失败，请检查网络或代理设置"
                                        }
                                    }
                                }
                                loadUrl(startUrl)
                            }
                        },
                    )
                }

                if (webError != null && !uiState.isCompleting) {
                    ErrorState(
                        message = webError.orEmpty(),
                        onRetry = {
                            webError = null
                            webViewRef?.loadUrl(startUrl)
                        },
                    )
                }

                if (uiState.isCompleting) {
                    LoadingState(message = "正在完成 Google 登录...")
                }
            }
        }
    }
}

private fun isV2exLoginCompleted(url: String, configuredOrigin: String): Boolean {
    val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return false
    val path = parsed.path.orEmpty()
    if (path.contains("/mission/daily")) return true

    val host = parsed.host?.lowercase().orEmpty()
    val configuredHost = runCatching { Uri.parse(configuredOrigin).host?.lowercase().orEmpty() }
        .getOrDefault("")
    val isTargetV2exHost = host == "v2ex.com" ||
        host.endsWith(".v2ex.com") ||
        (configuredHost.isNotEmpty() && host == configuredHost)
    if (!isTargetV2exHost) return false

    if (path == "/" || path.isEmpty()) {
        val cookies = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull().orEmpty()
        if (cookies.contains("A2=")) return true
    }
    return false
}
