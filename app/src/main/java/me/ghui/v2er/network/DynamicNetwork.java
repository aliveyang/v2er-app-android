package me.ghui.v2er.network;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.dnsoverhttps.DnsOverHttps;

final class DynamicNetwork {
    private static volatile DohHolder sDoh;

    private static final class DohHolder {
        final String url;
        final boolean proxyEnabled;
        final NetworkConfig.ProxyType proxyType;
        final String proxyHost;
        final int proxyPort;
        final OkHttpClient bootstrapClient;
        final DnsOverHttps resolver;

        DohHolder(String url, NetworkConfig config, OkHttpClient bootstrapClient,
                  DnsOverHttps resolver) {
            this.url = url;
            this.proxyEnabled = config.proxyEnabled;
            this.proxyType = config.proxyType;
            this.proxyHost = config.proxyHost;
            this.proxyPort = config.proxyPort;
            this.bootstrapClient = bootstrapClient;
            this.resolver = resolver;
        }

        boolean matches(String url, NetworkConfig config) {
            return this.url.equals(url)
                    && proxyEnabled == config.proxyEnabled
                    && proxyType == config.proxyType
                    && proxyHost.equals(config.proxyHost)
                    && proxyPort == config.proxyPort;
        }
    }

    static final ProxySelector PROXY_SELECTOR = new ProxySelector() {
        @Override
        public List<Proxy> select(URI uri) {
            return selectProxy(uri, NetworkCallContext.currentConfig(),
                    ProxySelector.getDefault());
        }

        @Override
        public void connectFailed(URI uri, SocketAddress socketAddress, IOException error) {
            if (!hasBuiltInProxy(NetworkCallContext.currentConfig())) {
                notifyConnectFailed(uri, socketAddress, error, ProxySelector.getDefault());
            }
        }
    };

    static List<Proxy> selectProxy(URI uri, NetworkConfig config,
                                   ProxySelector fallbackSelector) {
        if (!hasBuiltInProxy(config)) {
            return fallbackSelect(uri, fallbackSelector);
        }
        Proxy.Type type = config.proxyType == NetworkConfig.ProxyType.SOCKS5
                ? Proxy.Type.SOCKS : Proxy.Type.HTTP;
        InetSocketAddress address = InetSocketAddress.createUnresolved(
                config.proxyHost, config.proxyPort);
        return Collections.singletonList(new Proxy(type, address));
    }

    static boolean hasBuiltInProxy(NetworkConfig config) {
        return config != null && config.proxyEnabled && !config.proxyHost.isEmpty()
                && config.proxyPort >= 1 && config.proxyPort <= 65535;
    }

    static void notifyConnectFailed(URI uri, SocketAddress socketAddress, IOException error,
                                    ProxySelector fallbackSelector) {
        if (fallbackSelector == null || fallbackSelector == PROXY_SELECTOR) {
            return;
        }
        try {
            fallbackSelector.connectFailed(uri, socketAddress, error);
        } catch (RuntimeException ignored) {
        }
    }

    private static List<Proxy> fallbackSelect(URI uri, ProxySelector fallbackSelector) {
        if (fallbackSelector != null && fallbackSelector != PROXY_SELECTOR) {
            try {
                List<Proxy> proxies = fallbackSelector.select(uri);
                if (proxies != null && !proxies.isEmpty()) {
                    return proxies;
                }
            } catch (RuntimeException ignored) {
            }
        }
        return Collections.singletonList(Proxy.NO_PROXY);
    }

    static final Dns DNS = hostname -> {
        if (isProxyHost(hostname)) {
            return Dns.SYSTEM.lookup(hostname);
        }
        return resolveTargetHost(hostname);
    };

    static final Dns IMAGE_DNS = hostname -> {
        if (isProxyHost(hostname)) {
            return Dns.SYSTEM.lookup(hostname);
        }
        return validateImageAddresses(resolveTargetHost(hostname));
    };

    private static List<InetAddress> resolveTargetHost(String hostname)
            throws UnknownHostException {
        NetworkConfig config = NetworkCallContext.currentConfig();
        String dohUrl = config.dohUrl;
        if (dohUrl.isEmpty()) {
            return Dns.SYSTEM.lookup(hostname);
        }
        DnsOverHttps resolver = dohResolver(dohUrl, config);
        if (resolver == null) {
            return Dns.SYSTEM.lookup(hostname);
        }
        return resolver.lookup(hostname);
    }

    private static List<InetAddress> validateImageAddresses(List<InetAddress> addresses)
            throws UnknownHostException {
        for (InetAddress address : addresses) {
            if (ImageNetworkGuard.isBlockedAddress(address)) {
                throw new UnknownHostException("Blocked image address");
            }
        }
        return addresses;
    }

    private static boolean isProxyHost(String hostname) {
        NetworkConfig config = NetworkCallContext.currentConfig();
        if (hasBuiltInProxy(config)) {
            return config.proxyHost.equalsIgnoreCase(hostname);
        }
        return isSystemProxyHost(hostname);
    }

    private static boolean isSystemProxyHost(String hostname) {
        ProxySelector selector = ProxySelector.getDefault();
        if (selector == null || selector == PROXY_SELECTOR) {
            return false;
        }
        URI[] probes = {
                URI.create("https://www.v2ex.com/"),
                URI.create("https://i.imgur.com/")
        };
        for (URI probe : probes) {
            try {
                List<Proxy> proxies = selector.select(probe);
                if (proxies == null) {
                    continue;
                }
                for (Proxy proxy : proxies) {
                    if ((proxy.type() != Proxy.Type.HTTP && proxy.type() != Proxy.Type.SOCKS)
                            || !(proxy.address() instanceof InetSocketAddress)) {
                        continue;
                    }
                    InetSocketAddress address = (InetSocketAddress) proxy.address();
                    if (hostname.equalsIgnoreCase(address.getHostString())) {
                        return true;
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }
        return false;
    }

    private DynamicNetwork() {
    }

    static void evictIdleConnections() {
        DohHolder holder;
        synchronized (DynamicNetwork.class) {
            holder = sDoh;
            sDoh = null;
        }
        if (holder != null) {
            holder.bootstrapClient.connectionPool().evictAll();
        }
    }

    private static DnsOverHttps dohResolver(String url, NetworkConfig config) {
        DohHolder holder = sDoh;
        if (holder != null && holder.matches(url, config)) {
            return holder.resolver;
        }
        HttpUrl endpoint = HttpUrl.parse(url);
        if (endpoint == null || !endpoint.isHttps()) {
            return null;
        }
        List<InetAddress> bootstrapAddresses;
        try {
            bootstrapAddresses = Dns.SYSTEM.lookup(endpoint.host());
        } catch (UnknownHostException error) {
            return null;
        }
        synchronized (DynamicNetwork.class) {
            holder = sDoh;
            if (holder != null && holder.matches(url, config)) {
                return holder.resolver;
            }
            OkHttpClient bootstrap = new OkHttpClient.Builder()
                    .dns(Dns.SYSTEM)
                    .proxySelector(fixedProxySelector(config))
                    .connectTimeout(5, TimeUnit.SECONDS)
                    .readTimeout(5, TimeUnit.SECONDS)
                    .callTimeout(8, TimeUnit.SECONDS)
                    .build();
            DnsOverHttps resolver = new DnsOverHttps.Builder()
                    .client(bootstrap)
                    .url(endpoint)
                    .bootstrapDnsHosts(bootstrapAddresses)
                    .includeIPv6(true)
                    .build();
            DohHolder next = new DohHolder(url, config, bootstrap, resolver);
            DohHolder previous = sDoh;
            sDoh = next;
            if (previous != null) {
                previous.bootstrapClient.connectionPool().evictAll();
            }
            return resolver;
        }
    }

    private static ProxySelector fixedProxySelector(NetworkConfig config) {
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                return selectProxy(uri, config, ProxySelector.getDefault());
            }

            @Override
            public void connectFailed(URI uri, SocketAddress socketAddress,
                                      IOException error) {
                if (!hasBuiltInProxy(config)) {
                    notifyConnectFailed(uri, socketAddress, error,
                            ProxySelector.getDefault());
                }
            }
        };
    }
}
