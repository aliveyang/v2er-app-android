package me.ghui.v2er.network;

import org.junit.Test;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.io.EOFException;
import java.net.ConnectException;
import java.io.InterruptedIOException;

import javax.net.ssl.SSLException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NetworkErrorMapperTest {

    @Test
    public void mapsHttpStatusCodes() {
        assertTrue(NetworkErrorMapper.mapHttp(403).toast().contains("403"));
        assertTrue(NetworkErrorMapper.mapHttp(429).toast().contains("429"));
        assertTrue(NetworkErrorMapper.mapHttp(500).toast().contains("500"));
        assertTrue(NetworkErrorMapper.mapHttp(503).toast().contains("503"));
    }

    @Test
    public void mapsNoNetwork() throws Exception {
        GeneralError error = NetworkErrorMapper.map(new UnknownHostException(), false);
        assertEquals(ResultCode.NETWORK_ERROR, error.getErrorCode());
        assertTrue(error.toast().contains("网络"));
    }

    @Test
    public void mapsTimeoutAndSsl() {
        assertTrue(NetworkErrorMapper.map(new SocketTimeoutException(), true)
                .toast().contains("超时"));
        assertTrue(NetworkErrorMapper.map(new SSLException("bad"), true)
                .toast().contains("安全"));
    }

    @Test
    public void exposesProxyOrientedTransportMessages() {
        assertTrue(NetworkErrorMapper.map(new UnknownHostException(), true, true)
                .toast().contains("域名解析失败"));
        assertTrue(NetworkErrorMapper.map(new ConnectException(), true, true)
                .toast().contains("检查代理节点"));
        assertTrue(NetworkErrorMapper.map(new EOFException(), true, true)
                .toast().contains("安全连接中断"));
        assertTrue(NetworkErrorMapper.mapHttp(403).toast().contains("拦截"));
        assertTrue(NetworkErrorMapper.mapHttp(503).toast().contains("拦截"));
    }

    @Test
    public void avoidsProxyWordingWhenDisabled() {
        assertTrue(NetworkErrorMapper.map(new ConnectException(), true, false)
                .toast().contains("检查网络"));
        assertTrue(NetworkErrorMapper.map(new SocketTimeoutException(), true, false)
                .toast().contains("请稍后重试"));
    }

    @Test
    public void mapsCallTimeoutAsTimeout() {
        assertTrue(NetworkErrorMapper.map(
                new InterruptedIOException("timeout"), true, false)
                .toast().contains("超时"));
    }
}
