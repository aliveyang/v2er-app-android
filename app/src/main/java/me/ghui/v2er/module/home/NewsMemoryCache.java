package me.ghui.v2er.module.home;

import java.util.LinkedHashMap;
import java.util.Map;

import me.ghui.v2er.network.bean.NewsInfo;

public final class NewsMemoryCache {
    static final int MAX_ENTRIES = 12;
    private static final Object LOCK = new Object();
    private static final LinkedHashMap<String, Entry> CACHE =
            new LinkedHashMap<>(16, 0.75f, true);

    private NewsMemoryCache() {
    }

    public static Cached get(String tab, long generation) {
        if (tab == null) {
            return null;
        }
        synchronized (LOCK) {
            Entry entry = CACHE.get(tab);
            if (entry == null || entry.generation != generation) {
                return null;
            }
            long now = System.currentTimeMillis();
            if (now - entry.savedAtMillis > NewsCache.MAX_STALE_TTL_MS
                    || now < entry.savedAtMillis) {
                CACHE.remove(tab);
                return null;
            }
            return new Cached(entry.info.copyForCache(), entry.savedAtMillis,
                    entry.generation);
        }
    }

    public static void put(String tab, NewsInfo info, long savedAtMillis, long generation) {
        if (tab == null || info == null || savedAtMillis <= 0) {
            return;
        }
        synchronized (LOCK) {
            if (generation != NewsCache.generation()) {
                return;
            }
            Entry existing = CACHE.get(tab);
            if (existing != null && existing.generation == generation
                    && existing.savedAtMillis >= savedAtMillis) {
                return;
            }
            CACHE.put(tab, new Entry(info.copyForCache(), savedAtMillis, generation));
            while (CACHE.size() > MAX_ENTRIES) {
                String eldest = CACHE.entrySet().iterator().next().getKey();
                CACHE.remove(eldest);
            }
        }
    }

    public static void clearAll() {
        synchronized (LOCK) {
            CACHE.clear();
        }
    }

    private static final class Entry {
        final NewsInfo info;
        final long savedAtMillis;
        final long generation;

        Entry(NewsInfo info, long savedAtMillis, long generation) {
            this.info = info;
            this.savedAtMillis = savedAtMillis;
            this.generation = generation;
        }
    }

    public static final class Cached {
        public final NewsInfo info;
        public final long savedAtMillis;
        public final long generation;

        Cached(NewsInfo info, long savedAtMillis, long generation) {
            this.info = info;
            this.savedAtMillis = savedAtMillis;
            this.generation = generation;
        }
    }
}
