package me.ghui.v2er.network;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;

import okhttp3.Interceptor;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

public final class IdempotentRetryInterceptor implements Interceptor {
    static final long RETRY_BACKOFF_MS = 300;
    private static final String[] STATE_CHANGING_PATHS = {
            "/favorite/", "/unfavorite/", "/ignore/", "/mission/daily/redeem",
            "/thank/", "/star/", "/unstar/", "/reply/", "/report/", "/fade/",
            "/sticky/", "/append/", "/settings/ignore/", "/settings/unignore/",
            "/follow/", "/unfollow/", "/block/", "/unblock/", "/signout"
    };

    public IdempotentRetryInterceptor() {
    }

    @Override
    public Response intercept(Chain chain) throws IOException {
        Request request = chain.request();
        Response response = proceed(chain, request);
        if (response != null) {
            return response;
        }
        return chain.proceed(request);
    }

    private Response proceed(Chain chain, Request request) throws IOException {
        try {
            return chain.proceed(request);
        } catch (IOException error) {
            if (!canRetry(chain, request, error)) {
                throw error;
            }
            sleepBeforeRetry();
            if (chain.call().isCanceled()) {
                throw new InterruptedIOException("Canceled");
            }
            return null;
        }
    }

    private static boolean canRetry(Chain chain, Request request, IOException error) {
        return shouldRetry(request, chain.call().isCanceled(), error);
    }

    static boolean shouldRetry(Request request, boolean canceled, IOException error) {
        HttpUrl url = request.url();
        return shouldRetry(request.method(), SiteEndpoint.logicalPath(url), canceled, error)
                && !hasOnceParameter(url);
    }

    static boolean shouldRetry(String method, String path, boolean canceled,
                               IOException error) {
        return !canceled
                && "GET".equalsIgnoreCase(method)
                && isTransportFailure(error)
                && !isStateChangingPath(path);
    }

    static boolean hasOnceParameter(HttpUrl url) {
        if (url == null) {
            return false;
        }
        for (String name : url.queryParameterNames()) {
            if ("once".equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    static boolean isTransportFailure(IOException error) {
        if (error instanceof SocketTimeoutException
                || error instanceof ConnectException
                || error instanceof SocketException
                || error instanceof EOFException) {
            return true;
        }
        if (error instanceof InterruptedIOException) {
            return false;
        }
        return error.getClass().getSimpleName().contains("StreamResetException");
    }

    static boolean isStateChangingPath(String path) {
        if (path == null) {
            return false;
        }
        String normalized = path.toLowerCase(java.util.Locale.ROOT);
        for (String blocked : STATE_CHANGING_PATHS) {
            if (normalized.startsWith(blocked) || normalized.contains(blocked)) {
                return true;
            }
        }
        return false;
    }

    private static void sleepBeforeRetry() throws IOException {
        try {
            Thread.sleep(RETRY_BACKOFF_MS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Retry interrupted", interrupted);
        }
    }
}
