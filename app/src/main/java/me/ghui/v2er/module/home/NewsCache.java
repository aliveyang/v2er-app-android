package me.ghui.v2er.module.home;

import android.content.Context;
import android.util.AtomicFile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import io.reactivex.schedulers.Schedulers;
import me.ghui.v2er.util.CacheEpochStore;

/**
 * Small raw-HTML cache for the home feed. Storing the response avoids
 * serializing Fruit beans and lets the cached page render before refresh.
 */
public final class NewsCache {
    private static final String DIR_NAME = "news_cache";
    public static final long MAX_STALE_TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final int MAX_CHARS = 512 * 1024;
    private static final AtomicInteger PENDING_CLEARS = new AtomicInteger();
    private static final Object CACHE_LOCK = new Object();

    private NewsCache() {
    }

    public static Cached get(Context context, String tab) {
        return get(context, tab, generation());
    }

    public static Cached get(Context context, String tab, long expectedGeneration) {
        synchronized (CACHE_LOCK) {
            if (PENDING_CLEARS.get() > 0 || expectedGeneration != generation()) {
                return null;
            }
            File file = fileFor(context, tab, expectedGeneration);
            if (file == null) {
                return null;
            }
            try (InputStream input = new AtomicFile(file).openRead()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) >= 0) {
                    if (count == 0) {
                        continue;
                    }
                    total += count;
                    if (total > MAX_CHARS * 4L) {
                        deleteFile(file);
                        return null;
                    }
                    data.write(buffer, 0, count);
                }
                long savedAt = file.lastModified();
                if (!isFresh(savedAt, System.currentTimeMillis())) {
                    deleteFile(file);
                    return null;
                }
                if (data.size() <= 0) {
                    deleteFile(file);
                    return null;
                }
                String html = new String(data.toByteArray(), StandardCharsets.UTF_8);
                if (html.length() > MAX_CHARS) {
                    deleteFile(file);
                    return null;
                }
                return new Cached(html, savedAt);
            } catch (Exception ignored) {
                deleteFile(file);
                return null;
            }
        }
    }

    private static void deleteFile(File file) {
        if (file != null) {
            new AtomicFile(file).delete();
        }
    }

    public static void put(Context context, String tab, String html, long expectedGeneration) {
        put(context, tab, html, System.currentTimeMillis(), expectedGeneration);
    }

    public static void put(Context context, String tab, String html,
                           long savedAtMillis, long expectedGeneration) {
        if (html == null || html.length() > MAX_CHARS || savedAtMillis <= 0) return;
        synchronized (CACHE_LOCK) {
            if (PENDING_CLEARS.get() > 0 || expectedGeneration != generation()) {
                return;
            }
            File file = fileFor(context, tab, expectedGeneration);
            if (file == null) return;
            if (file.exists()
                    && !shouldReplaceSavedAt(file.lastModified(), savedAtMillis)) {
                return;
            }
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return;
            }
            AtomicFile atomicFile = new AtomicFile(file);
            FileOutputStream output = null;
            try {
                output = atomicFile.startWrite();
                output.write(html.getBytes(StandardCharsets.UTF_8));
                atomicFile.finishWrite(output);
                output = null;
                //noinspection ResultOfMethodCallIgnored
                file.setLastModified(savedAtMillis);
            } catch (Exception ignored) {
                if (output != null) {
                    atomicFile.failWrite(output);
                }
            }
        }
    }

    public static void remove(Context context, String tab, long expectedGeneration) {
        synchronized (CACHE_LOCK) {
            if (expectedGeneration != generation()) {
                return;
            }
            File file = fileFor(context, tab, expectedGeneration);
            if (file != null && file.exists()) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    public static void clearAll(Context context) {
        if (context == null) {
            return;
        }
        CacheEpochStore.advanceNews(context.getApplicationContext());
        clearMemoryAndDisk(context);
    }

    public static void clearAllWithoutAdvance(Context context) {
        clearMemoryAndDisk(context);
    }

    private static void clearMemoryAndDisk(Context context) {
        if (context == null) {
            return;
        }
        Context appContext = context.getApplicationContext();
        PENDING_CLEARS.incrementAndGet();
        NewsMemoryCache.clearAll();
        Schedulers.io().scheduleDirect(() -> {
            try {
                clearAllNow(appContext);
            } finally {
                PENDING_CLEARS.decrementAndGet();
            }
        });
    }

    private static void clearAllNow(Context context) {
        synchronized (CACHE_LOCK) {
            File dir = new File(context.getCacheDir(), DIR_NAME);
            File[] files = dir.listFiles();
            if (files == null) {
                return;
            }
            for (File file : files) {
                if (file.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
            }
        }
    }

    public static long generation() {
        return CacheEpochStore.newsEpoch();
    }

    static boolean isFresh(long savedAtMillis, long nowMillis) {
        return nowMillis >= savedAtMillis
                && nowMillis - savedAtMillis <= MAX_STALE_TTL_MS;
    }

    static boolean shouldReplaceSavedAt(long existingSavedAtMillis,
                                        long incomingSavedAtMillis) {
        return incomingSavedAtMillis > 0
                && (existingSavedAtMillis <= 0
                || incomingSavedAtMillis > existingSavedAtMillis);
    }

    private static File fileFor(Context context, String tab, long generation) {
        if (context == null) {
            return null;
        }
        return new File(new File(context.getApplicationContext().getCacheDir(), DIR_NAME),
                fileName(tab, generation));
    }

    static String fileName(String tab, long generation) {
        String safeTab = tab == null ? "tab" : tab.replaceAll("[^a-zA-Z0-9_-]", "_");
        if (safeTab.isEmpty()) {
            safeTab = "tab";
        }
        return safeTab + "_" + Integer.toHexString(String.valueOf(tab).hashCode())
                + "_" + Long.toHexString(generation) + ".html";
    }

    public static final class Cached {
        public final String html;
        public final long savedAtMillis;

        Cached(String html, long savedAtMillis) {
            this.html = html;
            this.savedAtMillis = savedAtMillis;
        }
    }
}
