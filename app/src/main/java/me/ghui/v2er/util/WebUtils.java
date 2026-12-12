package me.ghui.v2er.util;

import android.content.Context;

import me.ghui.v2er.network.UrlInterceptor;

public final class WebUtils {

    private WebUtils() {
    }

    public static void openWap(String url, Context context) {
        UrlInterceptor.openWapPage(url, context);
    }

    public static void openWap(String url, Context context, boolean forceOpenInWebView) {
        UrlInterceptor.openWapPage(url, context, forceOpenInWebView);
    }

    public static String topicLinkById(String topicId) {
        return UriUtils.topicLink(topicId);
    }
}
