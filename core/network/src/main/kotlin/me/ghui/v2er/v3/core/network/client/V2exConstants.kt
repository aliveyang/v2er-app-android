package me.ghui.v2er.v3.core.network.client

import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApiClient

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ImageClient

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class UploadClient

object V2exConstants {
    const val HTTPS_SCHEME = "https:"
    const val MAIN_HOST = "www.v2ex.com"
    const val LOGIN_HOST = "edge.v2ex.com"
    const val ROOT_HOST = "v2ex.com"
    const val BASE_URL = "https://www.v2ex.com"
    const val LOGIN_BASE_URL = "https://edge.v2ex.com"
    const val TINY_REFERER = "https://www.v2ex.com/"

    const val HEADER_USER_AGENT = "User-Agent"
    const val WAP_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; V2er) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    const val WEB_USER_AGENT =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7; V2er) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
}
