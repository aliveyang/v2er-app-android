package me.ghui.v2er.network;

import org.junit.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

public class DynamicNetworkTest {

    @Test
    public void fallsBackToSystemProxyWhenBuiltInProxyDisabled() {
        URI uri = URI.create("https://www.v2ex.com/api/topics/latest.json");
        Proxy systemProxy = new Proxy(Proxy.Type.HTTP,
                InetSocketAddress.createUnresolved("system.proxy", 8888));
        ProxySelector fallback = new ProxySelector() {
            @Override
            public List<Proxy> select(URI selectedUri) {
                return Collections.singletonList(systemProxy);
            }

            @Override
            public void connectFailed(URI selectedUri, SocketAddress address, IOException error) {
            }
        };

        List<Proxy> proxies = DynamicNetwork.selectProxy(
                uri, NetworkConfig.defaults(), fallback);

        assertEquals(1, proxies.size());
        assertSame(systemProxy, proxies.get(0));
    }

    @Test
    public void builtInProxyTakesPrecedenceOverSystemSelector() {
        NetworkConfig config = new NetworkConfig(true, NetworkConfig.ProxyType.SOCKS5,
                "127.0.0.1", 1080, "", "");
        ProxySelector fallback = new ProxySelector() {
            @Override
            public List<Proxy> select(URI selectedUri) {
                return Collections.singletonList(Proxy.NO_PROXY);
            }

            @Override
            public void connectFailed(URI selectedUri, SocketAddress address, IOException error) {
            }
        };

        List<Proxy> proxies = DynamicNetwork.selectProxy(
                URI.create("https://www.v2ex.com/"), config, fallback);

        assertEquals(1, proxies.size());
        Proxy proxy = proxies.get(0);
        assertEquals(Proxy.Type.SOCKS, proxy.type());
        InetSocketAddress address = (InetSocketAddress) proxy.address();
        assertEquals("127.0.0.1", address.getHostString());
        assertEquals(1080, address.getPort());
    }

    @Test
    public void usesNoProxyWhenSystemSelectorIsUnavailable() {
        List<Proxy> proxies = DynamicNetwork.selectProxy(
                URI.create("https://www.v2ex.com/"), NetworkConfig.defaults(), null);

        assertEquals(1, proxies.size());
        assertEquals(Proxy.NO_PROXY, proxies.get(0));
    }

    @Test
    public void imageDnsDoesNotBlockResolvingSystemProxyHost() throws Exception {
        ProxySelector original = ProxySelector.getDefault();
        ProxySelector systemProxy = new ProxySelector() {
            @Override
            public List<Proxy> select(URI selectedUri) {
                return Collections.singletonList(new Proxy(Proxy.Type.HTTP,
                        InetSocketAddress.createUnresolved("127.0.0.1", 7890)));
            }

            @Override
            public void connectFailed(URI selectedUri, SocketAddress address, IOException error) {
            }
        };
        ProxySelector.setDefault(systemProxy);
        try {
            assertFalse(DynamicNetwork.IMAGE_DNS.lookup("127.0.0.1").isEmpty());
        } finally {
            ProxySelector.setDefault(original);
        }
    }

    @Test
    public void imageDnsStillBlocksPrivateTargetWhenProxyIsEnabled() throws Exception {
        NetworkConfig config = new NetworkConfig(true, NetworkConfig.ProxyType.HTTP,
                "127.0.0.1", 7890, "", "");
        NetworkCallContext.Scope scope = NetworkCallContext.enter(config, 0);
        try {
            DynamicNetwork.IMAGE_DNS.lookup("localhost");
            fail("Private target must be blocked instead of bypassing validation");
        } catch (UnknownHostException expected) {
            assertEquals("Blocked image address", expected.getMessage());
        } finally {
            NetworkCallContext.restore(scope);
        }
    }

    @Test
    public void nestedNetworkContextRestoresOuterSnapshot() {
        NetworkConfig outer = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "", "");
        NetworkConfig inner = new NetworkConfig(true, NetworkConfig.ProxyType.HTTP,
                "127.0.0.1", 7890, "", "");
        NetworkCallContext.Scope first = NetworkCallContext.enter(outer, 7);
        NetworkCallContext.Scope second = NetworkCallContext.enter(inner, 8);
        try {
            NetworkCallContext.restore(second);
            assertSame(outer, NetworkCallContext.currentConfig());
            assertEquals(7, NetworkCallContext.currentCookieGeneration());
        } finally {
            NetworkCallContext.restore(first);
        }
    }
}
