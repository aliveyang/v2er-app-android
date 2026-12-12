package me.ghui.v2er.module.home;

import android.content.Context;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import io.reactivex.schedulers.Schedulers;

/**
 * Small raw-HTML cache for the home feed. Storing the response avoids
 * serializing Fruit beans and lets the cached page render before refresh.
 */
public final class NewsCache {
    private static final String DIR_NAME = "news_cache";
    private static final long TTL_MS = 15L * 60 * 1000;
    private static final int MAX_CHARS = 512 * 1024;
    private static final AtomicInteger PENDING_CLEARS = new AtomicInteger();
    private static final AtomicLong GENERATION = new AtomicLong();
    private static final Object CACHE_LOCK = new Object();

    private NewsCache() {
    }

    public static Cached get(Context context, String tab) {
        synchronized (CACHE_LOCK) {
            if (PENDING_CLEARS.get() > 0) {
                return null;
            }
            File file = fileFor(context, tab);
            if (file == null || !file.exists()) {
                return null;
            }
            if (System.currentTimeMillis() - file.lastModified() > TTL_MS) {
                return null;
            }
            if (file.length() <= 0 || file.length() > MAX_CHARS * 4L) {
                return null;
            }
            try (FileInputStream input = new FileInputStream(file)) {
                byte[] data = new byte[(int) file.length()];
                int read = 0;
                while (read < data.length) {
                    int count = input.read(data, read, data.length - read);
                    if (count < 0) {
                        break;
                    }
                    read += count;
                }
                String html = new String(data, 0, read, StandardCharsets.UTF_8);
                return html.length() > MAX_CHARS ? null : new Cached(html);
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    public static void put(Context context, String tab, String html, long expectedGeneration) {
        if (html == null || html.length() > MAX_CHARS) return;
        File file = fileFor(context, tab);
        if (file == null) return;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return;
        }
        synchronized (CACHE_LOCK) {
            if (PENDING_CLEARS.get() > 0 || expectedGeneration != GENERATION.get()) {
                return;
            }
            AtomicFile atomicFile = new AtomicFile(file);
            FileOutputStream output = null;
            try {
                output = atomicFile.startWrite();
                output.write(html.getBytes(StandardCharsets.UTF_8));
                atomicFile.finishWrite(output);
            } catch (Exception ignored) {
                if (output != null) {
                    atomicFile.failWrite(output);
                }
            }
        }
    }

    public static void clearAll(Context context) {
        if (context == null) {
            return;
        }
        Context appContext = context.getApplicationContext();
        GENERATION.incrementAndGet();
        PENDING_CLEARS.incrementAndGet();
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
        return GENERATION.get();
    }

    private static File fileFor(Context context, String tab) {
        if (context == null) {
            return null;
        }
        String safeTab = tab == null ? "tab" : tab.replaceAll("[^a-zA-Z0-9_-]", "_");
        if (safeTab.isEmpty()) {
            safeTab = "tab";
        }
        String fileName = safeTab + "_" + Integer.toHexString(String.valueOf(tab).hashCode())
                + ".html";
        return new File(new File(context.getApplicationContext().getCacheDir(), DIR_NAME),
                fileName);
    }

    public static final class Cached {
        public final String html;

        Cached(String html) {
            this.html = html;
        }
    }
}
