package me.ghui.v2er.network;

final class NetworkCallContext {
    private static final ThreadLocal<NetworkConfig> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<Long> COOKIE_GENERATION = new ThreadLocal<>();

    static final class Scope {
        final NetworkConfig config;
        final Long cookieGeneration;

        Scope(NetworkConfig config, Long cookieGeneration) {
            this.config = config;
            this.cookieGeneration = cookieGeneration;
        }
    }

    private NetworkCallContext() {
    }

    static NetworkConfig currentConfig() {
        NetworkConfig config = CURRENT.get();
        return config == null ? NetworkConfigStore.get() : config;
    }

    static Scope enter(NetworkConfig config, long cookieGeneration) {
        Scope previous = new Scope(CURRENT.get(), COOKIE_GENERATION.get());
        CURRENT.set(config);
        COOKIE_GENERATION.set(cookieGeneration);
        return previous;
    }

    static void restore(Scope previous) {
        if (previous == null) {
            CURRENT.remove();
            COOKIE_GENERATION.remove();
        } else {
            if (previous.config == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous.config);
            }
            if (previous.cookieGeneration == null) {
                COOKIE_GENERATION.remove();
            } else {
                COOKIE_GENERATION.set(previous.cookieGeneration);
            }
        }
    }

    static long currentCookieGeneration() {
        Long generation = COOKIE_GENERATION.get();
        return generation == null
                ? WebkitCookieManagerProxy.cookieGeneration() : generation;
    }
}
