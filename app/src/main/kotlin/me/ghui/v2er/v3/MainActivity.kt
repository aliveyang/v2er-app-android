package me.ghui.v2er.v3

import android.content.Intent
import android.content.pm.ShortcutManager
import android.graphics.Color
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
import me.ghui.v2er.v4.core.data.SiteSessionCoordinator
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteNetworkConfigProvider
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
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
}
