package me.ghui.v2er.v3.core.ui.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent

object ExternalLinkOpener {

    private val ALLOWED_SCHEMES = setOf("http", "https", "mailto", "v2er")
    private val SCHEME_REGEX = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    /**
     * 纯函数：校验 URL 是否属于允许的安全 scheme 白名单。
     * 无 scheme 的地址按 `https://` 规范化后再校验；`javascript:` 等危险 scheme 直接拒绝。
     */
    fun isAllowedUrl(url: String): Boolean = normalizeUrl(url) != null

    internal fun normalizeUrl(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isISOControl() }) return null
        val candidate = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            SCHEME_REGEX.containsMatchIn(trimmed) -> trimmed
            else -> "https://$trimmed"
        }
        val scheme = SCHEME_REGEX.find(candidate)?.value?.removeSuffix(":")?.lowercase()
            ?: return null
        return candidate.takeIf { scheme in ALLOWED_SCHEMES }
    }

    fun open(
        context: Context,
        url: String,
        useBuiltInBrowser: Boolean = false,
        toolbarColor: Int? = null,
        onOpenBuiltInBrowser: ((String) -> Unit)? = null,
    ): Boolean {
        val normalizedUrl = normalizeUrl(url) ?: return false

        if (normalizedUrl.startsWith("mailto:", ignoreCase = true)) {
            val emailIntent = Intent(Intent.ACTION_SENDTO, Uri.parse(normalizedUrl)).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            return runCatching {
                context.startActivity(emailIntent)
                true
            }.getOrDefault(false)
        }

        if (useBuiltInBrowser && onOpenBuiltInBrowser != null) {
            onOpenBuiltInBrowser(normalizedUrl)
            return true
        }

        val customTabsPackage = runCatching {
            CustomTabsClient.getPackageName(context, null)
        }.getOrNull()

        if (!customTabsPackage.isNullOrBlank()) {
            val builder = CustomTabsIntent.Builder()
                .setShowTitle(true)
            if (toolbarColor != null) {
                val colorParams = CustomTabColorSchemeParams.Builder()
                    .setToolbarColor(toolbarColor)
                    .build()
                builder.setDefaultColorSchemeParams(colorParams)
            }
            val customTabsIntent = builder.build().apply {
                intent.setPackage(customTabsPackage)
                if (context !is Activity) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            val launched = runCatching {
                customTabsIntent.launchUrl(context, Uri.parse(normalizedUrl))
                true
            }.getOrDefault(false)
            if (launched) return true
        }

        if (onOpenBuiltInBrowser != null) {
            onOpenBuiltInBrowser(normalizedUrl)
            return true
        }

        val fallbackIntent = Intent(Intent.ACTION_VIEW, Uri.parse(normalizedUrl)).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching {
            context.startActivity(fallbackIntent)
            true
        }.getOrDefault(false)
    }
}
