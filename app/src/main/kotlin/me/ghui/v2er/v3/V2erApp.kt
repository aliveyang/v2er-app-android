package me.ghui.v2er.v3

import android.app.Application
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import androidx.core.net.toUri
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.network.client.ImageClient
import me.ghui.v2er.v3.navigation.DeepLinkParser
import okhttp3.OkHttpClient
import javax.inject.Inject

@HiltAndroidApp
class V2erApp : Application(), SingletonImageLoader.Factory {

    @Inject
    @ImageClient
    lateinit var imageOkHttpClient: OkHttpClient

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        registerDynamicShortcutsIfNeeded()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { imageOkHttpClient }))
                add(AnimatedImageDecoder.Factory())
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve(COIL_DISK_CACHE_DIR))
                    .maxSizeBytes(COIL_DISK_CACHE_MAX_BYTES)
                    .build()
            }
            .crossfade(true)
            .build()
    }

    private fun registerDynamicShortcutsIfNeeded() {
        applicationScope.launch {
            runCatching {
                val shortcutManager = getSystemService(ShortcutManager::class.java) ?: return@runCatching
                val currentVersion = settingsRepository.dynamicShortcutVersion.first()
                if (currentVersion >= DYNAMIC_SHORTCUT_VERSION && shortcutManager.dynamicShortcuts.size == 3) {
                    return@runCatching
                }

                val shortcuts = listOf(
                    buildShortcut(
                        id = DeepLinkParser.SHORTCUT_ID_DAILY_HOT,
                        shortLabelRes = R.string.shortcut_daily_hot_short,
                        longLabelRes = R.string.shortcut_daily_hot_long,
                        iconRes = R.drawable.ic_shortcut_daily_hot,
                        uri = DeepLinkParser.SHORTCUT_URI_DAILY_HOT,
                    ),
                    buildShortcut(
                        id = DeepLinkParser.SHORTCUT_ID_MY_STAR,
                        shortLabelRes = R.string.shortcut_my_star_short,
                        longLabelRes = R.string.shortcut_my_star_long,
                        iconRes = R.drawable.ic_shortcut_my_star,
                        uri = DeepLinkParser.SHORTCUT_URI_MY_STAR,
                    ),
                    buildShortcut(
                        id = DeepLinkParser.SHORTCUT_ID_NEW_POST,
                        shortLabelRes = R.string.shortcut_new_post_short,
                        longLabelRes = R.string.shortcut_new_post_long,
                        iconRes = R.drawable.ic_shortcut_new_post,
                        uri = DeepLinkParser.SHORTCUT_URI_CREATE_TOPIC,
                    ),
                )

                shortcutManager.dynamicShortcuts = shortcuts
                settingsRepository.setDynamicShortcutVersion(DYNAMIC_SHORTCUT_VERSION)
            }
        }
    }

    private fun buildShortcut(
        id: String,
        shortLabelRes: Int,
        longLabelRes: Int,
        iconRes: Int,
        uri: String,
    ): ShortcutInfo {
        val intent = Intent(Intent.ACTION_VIEW, uri.toUri(), this, MainActivity::class.java)
        return ShortcutInfo.Builder(this, id)
            .setShortLabel(getString(shortLabelRes))
            .setLongLabel(getString(longLabelRes))
            .setIcon(Icon.createWithResource(this, iconRes))
            .setIntent(intent)
            .build()
    }

    private companion object {
        const val DYNAMIC_SHORTCUT_VERSION = 1
        const val COIL_DISK_CACHE_DIR = "coil_image_cache"
        const val COIL_DISK_CACHE_MAX_BYTES = 128L * 1024 * 1024
    }
}
