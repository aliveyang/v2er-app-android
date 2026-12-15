package me.ghui.v2er.network;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.net.Uri;
import androidx.browser.customtabs.CustomTabsIntent;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

import me.ghui.v2er.util.Check;
import me.ghui.v2er.R;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.general.Pref;
import me.ghui.v2er.module.general.WapActivity;
import me.ghui.v2er.module.node.NodeTopicActivity;
import me.ghui.v2er.module.topic.TopicActivity;
import me.ghui.v2er.module.user.UserHomeActivity;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.UriUtils;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.util.IntentUtils;
import me.ghui.v2er.util.Voast;

/**
 * Created by ghui on 02/06/2017.
 * 1. 站内的url用webview打开，共享cookie
 * 2. 站外的url用chrome custom tab
 */

public class UrlInterceptor {

    /**
     * @param url
     * @param context
     * @param onlyCheck            仅仅是检查拦截情况
     * @param forchOpenedInWebview 强制用webview打开
     * @return
     */
    public static boolean intercept(String url, Context context, boolean onlyCheck, boolean forchOpenedInWebview) {
        boolean result = false;
        if (Check.isEmpty(url)) return result;

        if (url.startsWith("mailto:")) {
            //send email
            String title = UserUtils.isPro() ? "【From V2er Pro】" : "【From V2er】";
            IntentUtils.sendEmail(context, url, title);
            return true;
        }

        if (!hasWebScheme(url)) {
            //url is path
            if (url.startsWith("/")) {
                url = SiteEndpoint.baseUrl() + url;
            } else {
                url = SiteEndpoint.baseUrl() + "/" + url;
            }
        }

        //now has a complete url

        URI uri = null;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            e.printStackTrace();
        }
        if (uri == null) {
            Voast.show("Invalid Url");
            return false;
        }
        String host = uri.getHost();
        if (Check.isEmpty(host)) return false;
        boolean trustedInternal = isTrustedInternalUrl(url, uri.getScheme());
        if (!trustedInternal) {
            if (forchOpenedInWebview) {
                return false;
            }
            // 1. 外站
            boolean useBuiltinBrowser = Pref.readBool(R.string.pref_key_use_builtin_browser);
            if (useBuiltinBrowser) {
                // 使用内置浏览器打开外站链接
                WapActivity.open(url, context, true);
            } else {
                // 使用 Chrome Custom Tab 打开外站链接
                CustomTabsIntent customTabsIntent =
                        IntentUtils.buildCustomTabsIntent(context);
                try {
                    customTabsIntent.launchUrl(context, Uri.parse(url));
                } catch (ActivityNotFoundException e) {
                    WapActivity.open(url, context, true);
                }
            }
            return true;
        }

        // 2. 内站（严格 host 白名单 + path 前缀判断，子串匹配会放过 v2ex.com.evil.com 之类域名）
        okhttp3.HttpUrl parsedUrl = okhttp3.HttpUrl.parse(url);
        String path = parsedUrl == null
                ? (uri.getPath() == null ? "" : uri.getPath())
                : SiteEndpoint.logicalPath(parsedUrl);
        if (path.startsWith("/t/")) {
            //topic link
            TopicActivity.open(url, context);
            result = true;
        } else if (path.startsWith("/go/")) {
            //node link
            int page;
            try {
                page = Integer.parseInt(UriUtils.getParamValue(url, "p"));
            } catch (Exception e) {
                e.printStackTrace();
                page = 1;
            }
            NodeTopicActivity.open(url, page, context);
            result = true;
        } else if (path.startsWith("/member/")) {
            //user page
            String userName = UriUtils.getLastSegment(url);
            L.d("userName: " + userName);
            Navigator.from(context)
                    .to(UserHomeActivity.class)
                    .putExtra(UserHomeActivity.USER_NAME_KEY, userName)
                    .start();
            result = true;
        } else {
            //open url in a default webview
            if (!onlyCheck) {
                okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(url);
                String routed = parsed == null ? url
                        : SiteEndpoint.route(parsed).toString();
                WapActivity.open(routed, context, forchOpenedInWebview);
            }
            result = false;
        }
        return result;
    }


    public static boolean isV2exHost(String host) {
        return !Check.isEmpty(host) && SiteEndpoint.isTrustedHost(host);
    }

    static boolean isTrustedInternalUrl(String url, String scheme) {
        okhttp3.HttpUrl httpUrl = okhttp3.HttpUrl.parse(url);
        return "https".equalsIgnoreCase(scheme)
                && httpUrl != null && SiteEndpoint.isAllowedInternalUrl(httpUrl);
    }

    public static boolean isAllowedDeepLink(String host, String path) {
        return isAllowedDeepLink(host, path, NetworkConfigStore.get());
    }

    static boolean isAllowedDeepLink(String host, String path, NetworkConfig config) {
        if (Check.isEmpty(host) || Check.isEmpty(path)) return false;
        String normalized = host.toLowerCase(Locale.ROOT);
        boolean official = normalized.equals(Constants.HOST_NAME)
                || normalized.equals(Constants.MAIN_HOST_NAME);
        okhttp3.HttpUrl mirror = config.mirrorUrl();
        boolean isMirror = mirror != null
                && mirror.host().equalsIgnoreCase(normalized);
        if (!official && !isMirror) {
            return false;
        }
        String logicalPath = path;
        if (isMirror) {
            String prefix = mirror.encodedPath();
            if (!SiteEndpoint.isPathWithin(path, prefix)) {
                return false;
            }
            if (!"/".equals(prefix) && !prefix.isEmpty()) {
                logicalPath = path.substring(prefix.length());
                if (logicalPath.isEmpty()) {
                    logicalPath = "/";
                }
            }
        }
        return logicalPath.startsWith("/t/") || logicalPath.startsWith("/go/")
                || logicalPath.startsWith("/member/");
    }

    public static boolean hasWebScheme(String url) {
        return url != null
                && (url.regionMatches(true, 0, Constants.HTTPS_SCHEME, 0,
                Constants.HTTPS_SCHEME.length())
                || url.regionMatches(true, 0, Constants.HTTP_SCHEME, 0,
                Constants.HTTP_SCHEME.length()));
    }

    /**
     * @param url
     * @param context
     */
    public static void openWapPage(String url, Context context) {
        intercept(url, context, false, false);
    }


    public static void openWapPage(String url, Context context, boolean forchOpenedInWebview) {
        intercept(url, context, false, forchOpenedInWebview);
    }
}
