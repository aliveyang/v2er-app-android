package me.ghui.v2er.network;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.concurrent.CopyOnWriteArrayList;

public final class NetworkConfigStore {
    public interface Listener {
        default void beforeNetworkConfigChanged(NetworkConfig oldConfig,
                                                NetworkConfig newConfig) {
        }

        void onNetworkConfigChanged(NetworkConfig oldConfig, NetworkConfig newConfig);
    }

    private static final String NAME = "network_exit_settings";
    private static final String KEY_PROXY_ENABLED = "proxy_enabled";
    private static final String KEY_PROXY_TYPE = "proxy_type";
    private static final String KEY_PROXY_HOST = "proxy_host";
    private static final String KEY_PROXY_PORT = "proxy_port";
    private static final String KEY_MIRROR = "mirror_origin";
    private static final String KEY_DOH = "doh_url";

    private static volatile NetworkConfig sCurrent = NetworkConfig.defaults();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private NetworkConfigStore() {
    }

    public static void init(Context context) {
        Context appContext = context.getApplicationContext();
        SharedPreferences preferences = appContext.getSharedPreferences(NAME, Context.MODE_PRIVATE);
        String type = preferences.getString(KEY_PROXY_TYPE, NetworkConfig.ProxyType.HTTP.name());
        NetworkConfig.ProxyType proxyType;
        try {
            proxyType = NetworkConfig.ProxyType.valueOf(type);
        } catch (RuntimeException ignored) {
            proxyType = NetworkConfig.ProxyType.HTTP;
        }
        NetworkConfig loaded = new NetworkConfig(
                preferences.getBoolean(KEY_PROXY_ENABLED, false),
                proxyType,
                preferences.getString(KEY_PROXY_HOST, ""),
                preferences.getInt(KEY_PROXY_PORT, 0),
                preferences.getString(KEY_MIRROR, ""),
                preferences.getString(KEY_DOH, ""));
        String error = NetworkConfig.validate(loaded.proxyEnabled, loaded.proxyType,
                loaded.proxyHost, loaded.proxyPort, loaded.mirrorOrigin, loaded.dohUrl);
        sCurrent = error == null ? loaded : NetworkConfig.defaults();
    }

    public static NetworkConfig get() {
        return sCurrent;
    }

    public static synchronized void save(Context context, NetworkConfig config) {
        String error = NetworkConfig.validate(config.proxyEnabled, config.proxyType,
                config.proxyHost, config.proxyPort, config.mirrorOrigin, config.dohUrl);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        NetworkConfig normalized = new NetworkConfig(config.proxyEnabled, config.proxyType,
                config.proxyHost, config.proxyPort,
                NetworkConfig.cleanOrigin(config.mirrorOrigin), config.dohUrl);
        if (normalized.equals(sCurrent)) {
            return;
        }
        Context appContext = context.getApplicationContext();
        appContext.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_PROXY_ENABLED, normalized.proxyEnabled)
                .putString(KEY_PROXY_TYPE, normalized.proxyType.name())
                .putString(KEY_PROXY_HOST, normalized.proxyHost)
                .putInt(KEY_PROXY_PORT, normalized.proxyPort)
                .putString(KEY_MIRROR, normalized.mirrorOrigin)
                .putString(KEY_DOH, normalized.dohUrl)
                .apply();
        NetworkConfig previous = sCurrent;
        for (Listener listener : LISTENERS) {
            try {
                listener.beforeNetworkConfigChanged(previous, normalized);
            } catch (RuntimeException ignored) {
            }
        }
        sCurrent = normalized;
        for (Listener listener : LISTENERS) {
            try {
                listener.onNetworkConfigChanged(previous, normalized);
            } catch (RuntimeException ignored) {
            }
        }
        HttpClientFactory.onNetworkConfigChanged();
    }

    public static void addListener(Listener listener) {
        if (listener != null) {
            LISTENERS.addIfAbsent(listener);
        }
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }
}
