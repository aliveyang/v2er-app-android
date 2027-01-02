package me.ghui.v2er.v4.core.network

import android.webkit.CookieManager
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebViewFeature
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Abstraction over Android's [CookieManager] so [SiteCookieStore] can be unit-tested on the JVM.
 * Implementations must never clear cookies globally: clearing is always scoped by URL/name.
 */
interface SiteWebViewBridge {
    fun getCookie(url: String): String?

    fun setCookie(url: String, cookieHeader: String)

    fun flush()

    /**
     * Waits for queued [setCookie] calls to finish executing before callers load a WebView URL.
     */
    fun awaitPendingWrites(timeoutMs: Long = 1_500L) {}

    /**
     * Optional structured cookie view exposing real Domain/Path/Secure/HttpOnly/Expires attributes.
     * Implementations that cannot provide attributes return an empty list so callers fall back to
     * [getCookie].
     */
    fun getCookieInfo(url: String): List<String> = emptyList()
}

/**
 * Default Android implementation. All calls are defensive because [CookieManager.getInstance]
 * throws when WebView is unavailable (including in local JVM unit tests).
 *
 * Cookie writes and flushes are dispatched to a single-threaded daemon executor with a 500ms
 * debounced `flush()`, and reads use a 1500ms timeout, so caller threads never block on WebView IPC.
 */
class AndroidSiteWebViewBridge internal constructor(
    private val ioExecutor: ScheduledExecutorService,
) : SiteWebViewBridge {

    constructor() : this(
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "v4-webview-cookie-bridge").apply { isDaemon = true }
        },
    )

    private val manager: CookieManager? by lazy {
        runCatching { CookieManager.getInstance() }.getOrNull()
    }

    private val flushFuture = AtomicReference<ScheduledFuture<*>?>(null)

    override fun getCookie(url: String): String? =
        runWithTimeout(GET_COOKIE_TIMEOUT_MS) {
            runCatching { manager?.getCookie(url) }.getOrNull()
        }

    override fun getCookieInfo(url: String): List<String> {
        val cookieManager = manager ?: return emptyList()
        val supported = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)
        }.getOrDefault(false)
        if (!supported) return emptyList()
        return runWithTimeout(GET_COOKIE_TIMEOUT_MS) {
            runCatching { CookieManagerCompat.getCookieInfo(cookieManager, url) }
                .getOrNull()
                .orEmpty()
        } ?: emptyList()
    }

    override fun setCookie(url: String, cookieHeader: String) {
        runCatching {
            ioExecutor.execute {
                runCatching { manager?.setCookie(url, cookieHeader) }
            }
        }
        scheduleDebouncedFlush()
    }

    override fun flush() {
        scheduleDebouncedFlush()
    }

    override fun awaitPendingWrites(timeoutMs: Long) {
        runWithTimeout(timeoutMs) { Unit }
    }

    private fun scheduleDebouncedFlush() {
        val existing = flushFuture.get()
        if (existing != null && !existing.isDone) return
        val holder = AtomicReference<ScheduledFuture<*>?>(null)
        val scheduled = runCatching {
            ioExecutor.schedule(
                {
                    // 在执行 flush 前先释放占位，避免 flush 期间新写入的 Cookie 被错误去重丢弃。
                    flushFuture.compareAndSet(holder.get(), null)
                    runCatching { manager?.flush() }
                },
                FLUSH_DEBOUNCE_MS,
                TimeUnit.MILLISECONDS,
            )
        }.getOrNull() ?: return
        holder.set(scheduled)
        if (!flushFuture.compareAndSet(existing, scheduled)) {
            scheduled.cancel(false)
        }
    }

    private fun <T> runWithTimeout(timeoutMs: Long, block: () -> T?): T? {
        val future = runCatching {
            ioExecutor.submit(java.util.concurrent.Callable { block() })
        }.getOrNull() ?: return null
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            future.cancel(true)
            null
        }
    }

    private companion object {
        const val FLUSH_DEBOUNCE_MS = 500L
        const val GET_COOKIE_TIMEOUT_MS = 1_500L
    }
}

