package me.ghui.v2er.network;

import okhttp3.Interceptor;

/**
 * Release builds ship no logging interceptor.
 */
public final class NetworkLogging {

    private NetworkLogging() {
    }

    public static Interceptor bodyInterceptor() {
        return null;
    }

    public static Interceptor basicInterceptor() {
        return null;
    }
}
