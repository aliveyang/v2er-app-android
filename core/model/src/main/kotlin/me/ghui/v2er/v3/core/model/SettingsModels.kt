package me.ghui.v2er.v3.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ThemeStyle {
    DYNAMIC,
    CLASSIC_MONOCHROME,
}

@Serializable
enum class DarkModeMode {
    FOLLOW_SYSTEM,
    SCHEDULED,
    ALWAYS_LIGHT,
    ALWAYS_DARK,
}

@Serializable
data class DarkModeConfig(
    val mode: DarkModeMode = DarkModeMode.FOLLOW_SYSTEM,
    val dayStartTime: String = "07:00",
    val nightStartTime: String = "19:00",
)

@Serializable
enum class FontScale(val multiplier: Float) {
    SMALL(0.88f),
    MEDIUM(1.0f),
    LARGE(1.12f),
    EXTRA_LARGE(1.25f),
}

@Serializable
enum class ProxyType {
    HTTP,
    SOCKS5,
}

@Serializable
data class NetworkExitConfig(
    val proxyEnabled: Boolean = false,
    val proxyType: ProxyType = ProxyType.HTTP,
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val mirrorOrigin: String = "",
    val dohUrl: String = "",
    val v2exApiV2Token: String = "",
) {
    val hasValidProxy: Boolean
        get() = proxyEnabled && proxyHost.isNotBlank() && proxyPort in 1..65535

    val hasMirror: Boolean
        get() = mirrorOrigin.isNotBlank()

    val hasDoh: Boolean
        get() = dohUrl.isNotBlank()

    val hasApiV2Token: Boolean
        get() = v2exApiV2Token.isNotBlank()
}

@Serializable
data class AppSettings(
    val themeStyle: ThemeStyle = ThemeStyle.DYNAMIC,
    val darkModeConfig: DarkModeConfig = DarkModeConfig(),
    val fontScale: FontScale = FontScale.MEDIUM,
    val longPressToThank: Boolean = false,
    val autoCheckIn: Boolean = false,
    val reverseReplyOrder: Boolean = false,
    val useBuiltInBrowser: Boolean = false,
    val scrollToCollapseTopBar: Boolean = true,
    val titleOverviewTwoLines: Boolean = true,
    val hideReplyButton: Boolean = false,
    val highlightCommentCount: Boolean = false,
    val highlightOpReply: Boolean = false,
    val disableListAnimation: Boolean = false,
    val imgurClientId: String = "",
    val networkExitConfig: NetworkExitConfig = NetworkExitConfig(),
    val defaultHomeTab: HomeTab = HomeTab.ALL,
)
