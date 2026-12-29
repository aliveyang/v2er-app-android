package me.ghui.v2er.v3.core.ui.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent

object ExternalLinkOpener {

    fun open(
        context: Context,
        url: String,
        useBuiltInBrowser: Boolean = false,
        toolbarColor: Int? = null,
        onOpenBuiltInBrowser: ((String) -> Unit)? = null,
    ): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false

        if (trimmed.startsWith("mailto:", ignoreCase = true)) {
            val emailIntent = Intent(Intent.ACTION_SENDTO, Uri.parse(trimmed)).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            return runCatching {
                context.startActivity(emailIntent)
                true
            }.getOrDefault(false)
        }

        val normalizedUrl = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed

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
