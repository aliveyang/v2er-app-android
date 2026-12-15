package me.ghui.v2er.network;

import java.util.Locale;

import me.ghui.v2er.util.L;
import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.logging.HttpLoggingInterceptor;

/**
 * Debug-only verbose HTTP logging.
 */
public final class NetworkLogging {
    private static final ThreadLocal<Boolean> SIGN_IN_REQUEST = new ThreadLocal<>();

    private NetworkLogging() {
    }

    public static Interceptor bodyInterceptor() {
        HttpLoggingInterceptor logging = new HttpLoggingInterceptor(
                message -> L.v(APIService.redactLogLine(
                        message, Boolean.TRUE.equals(SIGN_IN_REQUEST.get()))));
        logging.setLevel(HttpLoggingInterceptor.Level.BODY);
        logging.redactHeader("Cookie");
        logging.redactHeader("Set-Cookie");
        logging.redactHeader("Authorization");
        logging.redactHeader("Proxy-Authorization");
        logging.redactHeader("X-CSRF-Token");
        logging.redactHeader("X-Auth-Token");
        return chain -> {
            Request request = chain.request();
            String path = SiteEndpoint.logicalPath(request.url());
            boolean signIn = path != null
                    && path.toLowerCase(Locale.ROOT).contains("/signin");
            Boolean previous = SIGN_IN_REQUEST.get();
            if (signIn) {
                SIGN_IN_REQUEST.set(Boolean.TRUE);
            }
            try {
                return logging.intercept(chain);
            } finally {
                if (previous == null) {
                    SIGN_IN_REQUEST.remove();
                } else {
                    SIGN_IN_REQUEST.set(previous);
                }
            }
        };
    }

    public static Interceptor basicInterceptor() {
        return new HttpLoggingInterceptor(L::v)
                .setLevel(HttpLoggingInterceptor.Level.BASIC);
    }
}
