package me.ghui.v2er.network;

import me.ghui.v2er.util.L;
import okhttp3.Interceptor;
import okhttp3.logging.HttpLoggingInterceptor;

/**
 * Debug-only verbose HTTP logging.
 */
public final class NetworkLogging {

    private NetworkLogging() {
    }

    public static Interceptor bodyInterceptor() {
        HttpLoggingInterceptor logging = new HttpLoggingInterceptor(
                message -> L.v(APIService.redactSensitiveLog(message)));
        logging.setLevel(HttpLoggingInterceptor.Level.BODY);
        logging.redactHeader("Cookie");
        logging.redactHeader("Set-Cookie");
        logging.redactHeader("Authorization");
        logging.redactHeader("Proxy-Authorization");
        logging.redactHeader("X-CSRF-Token");
        logging.redactHeader("X-Auth-Token");
        return logging;
    }

    public static Interceptor basicInterceptor() {
        return new HttpLoggingInterceptor(L::v)
                .setLevel(HttpLoggingInterceptor.Level.BASIC);
    }
}
