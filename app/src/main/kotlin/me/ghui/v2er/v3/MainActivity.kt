package me.ghui.v2er.v3

import android.content.Intent
import android.content.pm.ShortcutManager
import android.graphics.Color
import android.os.Bundle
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
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.ui.theme.LocalV2erDarkTheme
import me.ghui.v2er.v3.core.ui.theme.V2erTheme
import me.ghui.v2er.v3.navigation.DeepLinkParser
import me.ghui.v2er.v3.navigation.V2erNavHost
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val pendingIntent = MutableStateFlow<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            pendingIntent.value = intent
        }

        setContent {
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

                LaunchedEffect(incomingIntent, navController) {
                    val intentToHandle = incomingIntent ?: return@LaunchedEffect
                    pendingIntent.value = null
                    val resolvedMirrorOrigin = runCatching {
                        settingsRepository.settings.first().networkExitConfig.mirrorOrigin
                    }.getOrDefault(settings.networkExitConfig.mirrorOrigin)
                    val parsed = DeepLinkParser.parse(
                        rawUrl = intentToHandle.dataString,
                        mirrorOrigin = resolvedMirrorOrigin,
                    ) ?: return@LaunchedEffect

                    parsed.shortcutId?.let { shortcutId ->
                        runCatching {
                            getSystemService(ShortcutManager::class.java)
                                ?.reportShortcutUsed(shortcutId)
                        }
                    }

                    navController.navigate(parsed.route) {
                        launchSingleTop = true
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    V2erNavHost(
                        navController = navController,
                        settings = settings,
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
