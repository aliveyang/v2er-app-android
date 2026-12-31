package me.ghui.v2er.v3

import android.app.Application
import android.content.pm.ShortcutManager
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
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v3.core.network.client.ImageClient
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import okhttp3.OkHttpClient
import javax.inject.Inject

@HiltAndroidApp
class V2erApp : Application(), SingletonImageLoader.Factory {

    @Inject
    @ImageClient
    lateinit var imageOkHttpClient: OkHttpClient

    @Inject
    lateinit var siteHttpClientFactory: SiteHttpClientFactory

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            suspendRunCatching {
                getSystemService(ShortcutManager::class.java)?.removeAllDynamicShortcuts()
            }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val multiSiteImageClient = siteHttpClientFactory.createMultiSiteImageClient(imageOkHttpClient)
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { multiSiteImageClient }))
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

    private companion object {
        const val COIL_DISK_CACHE_DIR = "coil_image_cache"
        const val COIL_DISK_CACHE_MAX_BYTES = 128L * 1024 * 1024
    }
}
