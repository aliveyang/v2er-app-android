package me.ghui.v2er.network;

import java.io.IOException;

import okhttp3.Interceptor;
import okhttp3.Response;

final class NetworkContextInterceptor implements Interceptor {

    @Override
    public Response intercept(Chain chain) throws IOException {
        NetworkConfig config = NetworkConfigStore.get();
        NetworkCallContext.Scope previous = NetworkCallContext.enter(config,
                WebkitCookieManagerProxy.cookieGeneration());
        try {
            return chain.proceed(chain.request());
        } finally {
            NetworkCallContext.restore(previous);
        }
    }
}
