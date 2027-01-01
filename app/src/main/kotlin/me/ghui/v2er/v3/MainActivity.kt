package me.ghui.v2er.v3

import android.content.Intent
import android.content.pm.ShortcutManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebSettings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.DarkModeMode
import me.ghui.v2er.v3.core.ui.theme.LocalV2erDarkTheme
import me.ghui.v2er.v3.core.ui.theme.V2erTheme
import me.ghui.v2er.v3.navigation.DeepLinkParser
import me.ghui.v2er.v4.core.data.AccountRefreshResult
import me.ghui.v2er.v4.core.data.SiteSessionCoordinator
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteNetworkConfigProvider
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import me.ghui.v2er.v4.navigation.DiscourseUserApiKeyAuthBridge
import me.ghui.v2er.v4.navigation.V4NavHost
import me.ghui.v2er.v4.navigation.V4Route
import me.ghui.v2er.v4.navigation.resolveV4IntentRoute
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var siteRegistry: SiteRegistry

    @Inject
    lateinit var challengeBridge: ChallengeBridge

    @Inject
    lateinit var siteCookieStore: SiteCookieStore

    @Inject
    lateinit var siteUserAgentProvider: SiteUserAgentProvider

    @Inject
    lateinit var siteNetworkConfigProvider: SiteNetworkConfigProvider

    @Inject
    lateinit var siteSessionCoordinator: SiteSessionCoordinator

    @Inject
    lateinit var siteSessionGeneration: SiteSessionGeneration

    private val pendingIntent = MutableStateFlow<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // 保持 OkHttp 与系统 WebView 使用一致的 User-Agent，避免过盾时被识别为不同客户端。
        runCatching {
            siteUserAgentProvider.setDefaultUserAgent(WebSettings.getDefaultUserAgent(this))
        }
        siteRegistry.sites.forEach { site ->
            runCatching {
                siteCookieStore.registerSiteHost(site.descriptor.id, site.descriptor.baseUrl)
            }
        }

        if (savedInstanceState == null) {
            pendingIntent.value = intent
        }

        setContent {
            DisposableEffect(siteCookieStore) {
                siteCookieStore.onRequiresReauthChanged = { requiresReauth ->
                    if (requiresReauth) {
                        Handler(Looper.getMainLooper()).post {
                            if (siteCookieStore.requiresReauth) {
                                siteCookieStore.clearRequiresReauth()
                                Toast.makeText(
                                    applicationContext,
                                    "本地登录凭据已失效，请重新登录",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                    }
                }
                onDispose {
                    siteCookieStore.onRequiresReauthChanged = null
                }
            }
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(
                initialValue = AppSettings(),
            )
            val incomingIntent by pendingIntent.collectAsStateWithLifecycle()

            V2erTheme(
                themeStyle = settings.themeStyle,
                darkModeConfig = settings.darkModeConfig,
                fontScale = settings.fontScale,
            ) {
                val isDarkTheme = LocalV2erDarkTheme.current
                DisposableEffect(isDarkTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(
                            lightScrim = Color.TRANSPARENT,
                            darkScrim = Color.TRANSPARENT,
                            detectDarkMode = { isDarkTheme },
                        ),
                        navigationBarStyle = SystemBarStyle.auto(
                            lightScrim = Color.TRANSPARENT,
                            darkScrim = Color.TRANSPARENT,
                            detectDarkMode = { isDarkTheme },
                        ),
                    )
                    onDispose {}
                }

                val navController = rememberNavController()
                val uiScope = rememberCoroutineScope()

                LaunchedEffect(incomingIntent, navController, siteRegistry) {
                    if (siteCookieStore.requiresReauth) {
                        siteCookieStore.clearRequiresReauth()
                        Toast.makeText(
                            applicationContext,
                            "本地登录凭据已失效，请重新登录",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    val intentToHandle = incomingIntent ?: return@LaunchedEffect
                    try {
                        val rawUrl = intentToHandle.dataString
                        if (handleDiscourseAuthCallback(rawUrl, navController)) {
                            return@LaunchedEffect
                        }
                        val resolvedMirrorOrigin = runCatching {
                            withContext(Dispatchers.IO) {
                                siteNetworkConfigProvider.effectiveConfigFor(SiteId.V2EX)
                            }.mirrorOrigin
                        }.getOrDefault(settings.networkExitConfig.mirrorOrigin)

                        runCatching {
                            DeepLinkParser.parse(rawUrl, resolvedMirrorOrigin)?.shortcutId?.let { shortcutId ->
                                getSystemService(ShortcutManager::class.java)?.reportShortcutUsed(shortcutId)
                            }
                        }

                        val route = resolveV4IntentRoute(
                            siteRegistry = siteRegistry,
                            rawUrl = rawUrl,
                            mirrorOrigin = resolvedMirrorOrigin,
                        ) ?: return@LaunchedEffect
                        navController.navigate(route) {
                            launchSingleTop = true
                        }
                    } finally {
                        pendingIntent.value = null
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    V4NavHost(
                        navController = navController,
                        siteRegistry = siteRegistry,
                        challengeBridge = challengeBridge,
                        settings = settings,
                        isDarkTheme = isDarkTheme,
                        onToggleDarkMode = {
                            val nextMode = if (isDarkTheme) {
                                DarkModeMode.ALWAYS_LIGHT
                            } else {
                                DarkModeMode.ALWAYS_DARK
                            }
                            uiScope.launch {
                                settingsRepository.updateDarkModeConfig(
                                    settings.darkModeConfig.copy(mode = nextMode),
                                )
                            }
                        },
                        siteSessionGeneration = siteSessionGeneration,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingIntent.value = intent
    }

    private suspend fun handleDiscourseAuthCallback(
        rawUrl: String?,
        navController: NavHostController,
    ): Boolean {
        val callback = parseDiscourseAuthCallback(rawUrl) ?: return false
        val siteId = callback.siteId
        val site = siteId?.let { siteRegistry.find(it) }
        if (siteId == null || site == null) {
            Toast.makeText(
                this,
                "浏览器授权失败：未找到对应站点。仍可使用应用内网页登录。",
                Toast.LENGTH_LONG,
            ).show()
            return true
        }
        val appContext = applicationContext
        // 仅用 NonCancellable 包裹无 UI 挂起的核心授权换取与首次账号刷新；
        // 若遇 Cloudflare 盾需弹窗过盾，在可取消作用域中发起，防止 Activity 销毁后 ChallengeBridge 永久滞留。
        val (result, initialAccountResult) = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            val sessionGen = siteSessionGeneration.currentSessionGen(siteId)
            val authResult = DiscourseUserApiKeyAuthBridge.handleAuthRedirect(site, rawUrl.orEmpty(), sessionGen)
            val refreshed = if (authResult.success) {
                siteSessionCoordinator.refreshAccountWithResult(siteId, allowChallengeRetry = false)
            } else {
                null
            }
            authResult to refreshed
        }
        val accountResult = if (
            result.success &&
            initialAccountResult is AccountRefreshResult.Failed &&
            initialAccountResult.error is ForumError.ChallengeRequired
        ) {
            withContext(Dispatchers.IO) {
                siteSessionCoordinator.refreshAccountWithResult(siteId, allowChallengeRetry = true)
            }
        } else {
            initialAccountResult
        }
        if (result.success) {
            when (accountResult) {
                is AccountRefreshResult.LoggedIn -> {
                    Toast.makeText(appContext, "登录成功", Toast.LENGTH_SHORT).show()
                    val onWebAuthScreen = runCatching {
                        navController.currentBackStackEntry?.toRoute<V4Route.WebAuth>()
                    }.getOrNull() != null
                    if (onWebAuthScreen) {
                        navController.popBackStack()
                    }
                }
                AccountRefreshResult.LoggedOut, null -> {
                    Toast.makeText(
                        appContext,
                        "授权回调已完成，但未获取到登录状态，请重试或使用应用内网页登录。",
                        Toast.LENGTH_LONG,
                    ).show()
                }
                is AccountRefreshResult.Failed -> {
                    Toast.makeText(
                        appContext,
                        "授权已完成，但同步账号状态失败，请稍后重试。",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        } else {
            val reason = result.message.ifBlank { "授权失败" }
            Toast.makeText(
                appContext,
                "浏览器授权失败：$reason。仍可使用应用内网页登录。",
                Toast.LENGTH_LONG,
            ).show()
        }
        return true
    }

    private fun parseDiscourseAuthCallback(rawUrl: String?): DiscourseAuthCallback? {
        val raw = rawUrl?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        if (!uri.scheme.equals(AUTH_CALLBACK_SCHEME, ignoreCase = true)) return null
        if (!uri.host.equals(packageName, ignoreCase = true)) return null
        if (uri.path != AUTH_CALLBACK_PATH) return null
        val siteIdValue = parseQueryParams(raw)["siteId"]?.trim().orEmpty()
        return DiscourseAuthCallback(
            siteId = siteIdValue.takeIf { it.isNotEmpty() }?.let { SiteId(it) },
        )
    }

    private fun parseQueryParams(rawUrl: String): Map<String, String> {
        val queryStart = rawUrl.indexOf('?')
        if (queryStart < 0) return emptyMap()
        val rawQuery = rawUrl.substring(queryStart + 1).substringBefore('#')
        val params = LinkedHashMap<String, String>()
        // 兼容 Discourse 在已有查询串的 auth_redirect 末尾直接拼接 `?payload=...` 的情况。
        rawQuery.split('&', '?').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val separator = pair.indexOf('=')
            if (separator <= 0) return@forEach
            val name = urlDecode(pair.substring(0, separator))
            val value = urlDecode(pair.substring(separator + 1))
            if (!params.containsKey(name)) {
                params[name] = value
            }
        }
        return params
    }

    private fun urlDecode(value: String): String =
        runCatching { java.net.URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value)

    private data class DiscourseAuthCallback(
        val siteId: SiteId?,
    )

    private companion object {
        const val AUTH_CALLBACK_SCHEME = "v2er"
        const val AUTH_CALLBACK_PATH = "/auth/discourse"
    }
}
