package me.ghui.v2er.network;

import org.junit.Test;

import java.io.EOFException;
import java.io.InterruptedIOException;
import java.net.ProtocolException;
import java.net.SocketTimeoutException;
import java.net.SocketException;
import okhttp3.HttpUrl;
import okhttp3.Request;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class IdempotentRetryInterceptorTest {

    @Test
    public void retriesOnlyUnsafeTransportFailuresOnReadOnlyGet() {
        assertTrue(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/t/1", false, new SocketTimeoutException()));
        assertTrue(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/recent", false, new EOFException()));
        assertTrue(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/recent", false, new SocketException("Connection reset")));
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "POST", "/t/1", false, new IOExceptionStub()));
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/t/1", true, new SocketTimeoutException()));
    }

    @Test
    public void neverRetriesStateChangingGets() {
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/favorite/topic/1", false, new SocketTimeoutException()));
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/settings/ignore/node/2", false, new EOFException()));
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/mission/daily/redeem", false, new SocketTimeoutException()));
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/unfollow/128373", false, new SocketTimeoutException()));
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/block/128373", false, new EOFException()));
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/proxy/favorite/topic/1", false, new SocketTimeoutException()));
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "get", "/SIGNOUT", false, new SocketTimeoutException()));
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/t/1", false, new InterruptedIOException("timeout")));
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                "GET", "/t/1", false, new ProtocolException("bad")));
    }

    @Test
    public void neverRetriesGetWithOnceParameter() {
        HttpUrl onceUrl = HttpUrl.parse("https://www.v2ex.com/t/1?once=abc");
        HttpUrl normalUrl = HttpUrl.parse("https://www.v2ex.com/t/1?p=2");
        assertTrue(IdempotentRetryInterceptor.hasOnceParameter(onceUrl));
        assertFalse(IdempotentRetryInterceptor.hasOnceParameter(normalUrl));
        Request onceRequest = new Request.Builder().url(onceUrl).get().build();
        assertFalse(IdempotentRetryInterceptor.shouldRetry(
                onceRequest, false, new SocketTimeoutException()));
    }

    private static final class IOExceptionStub extends java.io.IOException {
        IOExceptionStub() {
            super("test");
        }
    }
}
