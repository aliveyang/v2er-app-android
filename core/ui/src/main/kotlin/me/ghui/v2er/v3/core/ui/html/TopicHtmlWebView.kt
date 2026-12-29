package me.ghui.v2er.v3.core.ui.html

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.ui.theme.LocalV2erFontScale

private const val RENDER_TIMEOUT_MS = 3_000L
private const val JS_BRIDGE_NAME = "V2erBridge"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TopicHtmlWebView(
    html: String,
    modifier: Modifier = Modifier,
    baseUrl: String = HtmlSanitizer.DEFAULT_BASE_URL,
    onImageClick: (imageUrls: List<String>, index: Int) -> Unit = { _, _ -> },
    onLinkClick: (url: String) -> Unit = {},
) {
    if (html.isBlank()) return

    val needsWebView = remember(html) { ReplyRichTextParser.requiresWebView(html) }
    if (!needsWebView) {
        val currentOnLinkClick by rememberUpdatedState(onLinkClick)
        val currentOnImageClick by rememberUpdatedState(onImageClick)
        ReplyRichText(
            html = html,
            modifier = modifier.fillMaxWidth(),
            baseUrl = baseUrl,
            onMemberClick = { username ->
                currentOnLinkClick("${baseUrl.trimEnd('/')}/member/$username")
            },
            onLinkClick = currentOnLinkClick,
            onImageClick = currentOnImageClick,
        )
        return
    }

    val colorScheme = MaterialTheme.colorScheme
    val fontScale = LocalV2erFontScale.current
    val density = LocalDensity.current

    val sanitized by produceState<SanitizedTopicHtml?>(initialValue = null, html, baseUrl) {
        value = withContext(Dispatchers.Default) {
            HtmlSanitizer.sanitizeTopicHtml(html, baseUrl)
        }
    }
    val readySanitized = sanitized ?: run {
        LinearProgressIndicator(modifier = modifier.fillMaxWidth())
        return
    }
    val document = remember(readySanitized.bodyHtml, colorScheme, fontScale) {
        HtmlSanitizer.buildThemedDocument(
            sanitizedBodyHtml = readySanitized.bodyHtml,
            theme = colorScheme.toTopicHtmlCssTheme(fontScale),
        )
    }

    val currentImageUrls by rememberUpdatedState(readySanitized.imageUrls)
    val currentOnImageClick by rememberUpdatedState(onImageClick)
    val currentOnLinkClick by rememberUpdatedState(onLinkClick)

    var isRendered by remember(document) { mutableStateOf(false) }
    var isTimedOut by remember(document) { mutableStateOf(false) }
    var contentHeightPx by remember(document) { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var lastLoadedDocument by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(document) {
        isRendered = false
        isTimedOut = false
        delay(RENDER_TIMEOUT_MS)
        if (!isRendered) {
            isTimedOut = true
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                wv.stopLoading()
                wv.removeJavascriptInterface(JS_BRIDGE_NAME)
                wv.webViewClient = WebViewClient()
                wv.destroy()
            }
            webViewRef = null
        }
    }

    if (isTimedOut && !isRendered) {
        // 3-second timeout guard: never hang blank if WebView fails to render
        ReplyRichText(
            html = html,
            modifier = modifier.fillMaxWidth(),
            baseUrl = baseUrl,
            onMemberClick = { username ->
                currentOnLinkClick("${baseUrl.trimEnd('/')}/member/$username")
            },
            onLinkClick = currentOnLinkClick,
            onImageClick = currentOnImageClick,
        )
        return
    }

    val webViewModifier = if (contentHeightPx > 0) {
        // JS scrollHeight with viewport initial-scale=1.0 is in CSS px (= Android dp).
        Modifier
            .fillMaxWidth()
            .height(contentHeightPx.dp.coerceAtLeast(24.dp))
    } else {
        Modifier
            .fillMaxWidth()
            .heightIn(min = 24.dp)
    }

    Box(modifier = modifier.fillMaxWidth()) {
        AndroidView(
            modifier = webViewModifier,
            factory = { context ->
                val mainHandler = Handler(Looper.getMainLooper())
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    setBackgroundColor(AndroidColor.TRANSPARENT)
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = WebView.OVER_SCROLL_NEVER

                    settings.apply {
                        javaScriptEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        domStorageEnabled = false
                        setSupportMultipleWindows(false)
                        loadWithOverviewMode = true
                        useWideViewPort = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        cacheMode = WebSettings.LOAD_DEFAULT
                    }

                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onImageClick(index: Int) {
                                mainHandler.post {
                                    val urls = currentImageUrls
                                    if (index in urls.indices) {
                                        currentOnImageClick(urls, index)
                                    }
                                }
                            }

                            @JavascriptInterface
                            fun onContentReady(heightPx: Int) {
                                mainHandler.post {
                                    isRendered = true
                                    if (heightPx > 0) {
                                        contentHeightPx = heightPx
                                    }
                                }
                            }
                        },
                        JS_BRIDGE_NAME,
                    )

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val url = request?.url?.toString().orEmpty()
                            if (url.isNotBlank()) {
                                currentOnLinkClick(url)
                            }
                            return true
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            isRendered = true
                        }
                    }

                    webViewRef = this
                }
            },
            update = { webView ->
                if (lastLoadedDocument != document) {
                    lastLoadedDocument = document
                    webView.loadDataWithBaseURL(
                        baseUrl,
                        document,
                        "text/html",
                        "UTF-8",
                        null,
                    )
                }
            },
        )

        if (!isRendered && !isTimedOut) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
            )
        }
    }
}

private fun ColorScheme.toTopicHtmlCssTheme(fontScale: FontScale): TopicHtmlCssTheme =
    TopicHtmlCssTheme(
        backgroundHex = "transparent",
        textHex = onSurface.toCssHex(),
        secondaryTextHex = onSurfaceVariant.toCssHex(),
        linkHex = primary.toCssHex(),
        codeBackgroundHex = surfaceContainerHighest.toCssHex(),
        quoteBackgroundHex = surfaceContainerLow.toCssHex(),
        quoteBorderHex = primary.toCssHex(),
        dividerHex = outlineVariant.toCssHex(),
        baseFontSizePx = 15f * fontScale.multiplier,
    )

private fun Color.toCssHex(): String {
    val argb = toArgb()
    val rgb = argb and 0x00FFFFFF
    return String.format("#%06X", rgb)
}
