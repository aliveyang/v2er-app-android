package me.ghui.v2er.network;

import java.io.IOException;
import java.net.ProtocolException;

import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

final class SiteRequestInterceptor implements okhttp3.Interceptor {
    private static final int MAX_FOLLOW_UPS = 20;
    private final NetworkConfig mFixedConfig;

    SiteRequestInterceptor() {
        this(null);
    }

    SiteRequestInterceptor(NetworkConfig fixedConfig) {
        mFixedConfig = fixedConfig;
    }

    @Override
    public Response intercept(Chain chain) throws IOException {
        NetworkConfig config = mFixedConfig == null
                ? NetworkConfigStore.get() : mFixedConfig;
        NetworkCallContext.Scope previous = NetworkCallContext.enter(config,
                WebkitCookieManagerProxy.cookieGeneration());
        try {
            Request original = chain.request();
            HttpUrl logicalUrl = SiteEndpoint.logicalUrl(original.url(), config);
            Request routed = SiteEndpoint.route(original, config);
            for (int followUps = 0; followUps <= MAX_FOLLOW_UPS; followUps++) {
                Response response = chain.proceed(routed);
                if (!needsFollowUp(response)) {
                    return response;
                }
                String location = response.header("Location");
                if (location == null) {
                    return response;
                }
                HttpUrl nextLogicalUrl = SiteEndpoint.resolveRedirect(
                        logicalUrl, routed.url(), location, config);
                if (nextLogicalUrl == null) {
                    return response;
                }
                if (logicalUrl.isHttps() && !nextLogicalUrl.isHttps()) {
                    response.close();
                    throw new ProtocolException("Refusing insecure redirect");
                }
                Request next = followUpRequest(response, logicalUrl, nextLogicalUrl);
                if (next == null) {
                    return response;
                }
                response.close();
                if (followUps == MAX_FOLLOW_UPS) {
                    throw new ProtocolException("Too many follow-up requests: " + MAX_FOLLOW_UPS);
                }
                logicalUrl = nextLogicalUrl;
                routed = SiteEndpoint.route(next, config);
            }
            throw new ProtocolException("Too many follow-up requests");
        } finally {
            NetworkCallContext.restore(previous);
        }
    }

    private static boolean needsFollowUp(Response response) {
        int code = response.code();
        return response.header("Location") != null
                && (code == 301 || code == 302 || code == 303 || code == 307 || code == 308);
    }

    private static Request followUpRequest(Response response, HttpUrl logicalFrom,
                                           HttpUrl logicalTo) {
        int code = response.code();
        Request request = response.request();
        if ((code == 307 || code == 308) && request.body() != null
                && request.body().isOneShot()) {
            return null;
        }
        Request.Builder builder = request.newBuilder().url(logicalTo);
        builder.removeHeader("Host");
        builder.removeHeader("Cookie");
        builder.removeHeader("Proxy-Authorization");
        if (!sameOrigin(logicalFrom, logicalTo)) {
            builder.removeHeader("Authorization");
            builder.removeHeader("Origin");
            builder.removeHeader("Referer");
        }
        if ((code == 303 && !"HEAD".equalsIgnoreCase(request.method()))
                || ((code == 301 || code == 302)
                && !"GET".equalsIgnoreCase(request.method())
                && !"HEAD".equalsIgnoreCase(request.method()))) {
            builder.method("GET", null);
            builder.removeHeader("Transfer-Encoding");
            builder.removeHeader("Content-Length");
            builder.removeHeader("Content-Type");
        }
        return builder.build();
    }

    private static boolean sameOrigin(HttpUrl first, HttpUrl second) {
        return first.scheme().equals(second.scheme())
                && first.host().equalsIgnoreCase(second.host())
                && first.port() == second.port();
    }
}
