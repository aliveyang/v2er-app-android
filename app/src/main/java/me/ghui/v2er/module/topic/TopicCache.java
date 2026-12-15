package me.ghui.v2er.module.topic;

import android.content.Context;
import android.util.AtomicFile;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import io.reactivex.schedulers.Schedulers;
import me.ghui.v2er.network.APIService;
import me.ghui.v2er.network.bean.TopicInfo;
import me.ghui.v2er.util.CacheEpochStore;

public final class TopicCache {
    public static final long MAX_AGE_MS = 24L * 60 * 60 * 1000;
    private static final int MAX_MEMORY_ENTRIES = 20;
    private static final int MAX_DISK_FILES = 40;
    private static final long MAX_DISK_BYTES = 15L * 1024 * 1024;
    private static final String DIR_NAME = "topic_cache";
    private static final AtomicInteger PENDING_CLEARS = new AtomicInteger();
    private static final Object DISK_LOCK = new Object();
    private static final Object MEMORY_LOCK = new Object();
    private static final ConcurrentHashMap<String, Long> TOPIC_INVALIDATED_AT =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> KEY_INVALIDATED_AT =
            new ConcurrentHashMap<>();
    private static final LruCache<String, MemoryEntry> MEMORY =
            new LruCache<String, MemoryEntry>(MAX_MEMORY_ENTRIES) {
                @Override
                protected int sizeOf(String key, MemoryEntry value) {
                    return 1;
                }
            };

    private TopicCache() {
    }

    public static long generation() {
        return CacheEpochStore.topicEpoch();
    }

    public static Cached getMemory(String topicId, int page, long generation) {
        if (topicId == null || topicId.isEmpty() || PENDING_CLEARS.get() > 0
                || generation != generation()) {
            return null;
        }
        String key = key(topicId, page);
        MemoryEntry entry;
        synchronized (MEMORY_LOCK) {
            entry = MEMORY.get(key);
            if (entry == null || entry.generation != generation
                    || expired(entry.savedAtMillis)
                    || isInvalidated(topicId, page, entry.savedAtMillis)) {
                if (entry != null) {
                    MEMORY.remove(key);
                }
                return null;
            }
        }
        TopicInfo snapshot = entry.info.copyForCache();
        if (snapshot == null) {
            synchronized (MEMORY_LOCK) {
                if (MEMORY.get(key) == entry) {
                    MEMORY.remove(key);
                }
            }
            return null;
        }
        if (PENDING_CLEARS.get() > 0 || generation != generation()
                || isInvalidated(topicId, page, entry.savedAtMillis)) {
            return null;
        }
        return new Cached(snapshot, entry.savedAtMillis);
    }

    public static Cached getDisk(Context context, String topicId, int page, long generation) {
        if (context == null || topicId == null || topicId.isEmpty()) {
            return null;
        }
        String key = key(topicId, page);
        File file;
        long savedAt;
        long observedLength;
        long observedModified;
        String html;
        synchronized (DISK_LOCK) {
            if (PENDING_CLEARS.get() > 0 || generation != generation()) {
                return null;
            }
            file = fileFor(context, key, generation);
            byte[] data = readFile(file);
            if (data == null) {
                evictCorrupt(file);
                return null;
            }
            TopicCachePolicy.DiskEntry entry = TopicCachePolicy.decodeDisk(data);
            if (entry == null || expired(entry.savedAtMillis)
                    || isInvalidated(topicId, page, entry.savedAtMillis)) {
                if (entry == null || expired(entry.savedAtMillis)) {
                    evictCorrupt(file);
                }
                return null;
            }
            touch(file);
            observedLength = file.length();
            observedModified = file.lastModified();
            savedAt = entry.savedAtMillis;
            html = entry.html;
        }
        TopicInfo info = APIService.fruit().fromHtml(html, TopicInfo.class);
        if (info == null || !info.isValid()) {
            evictCorruptIfUnchanged(file, observedLength, observedModified, generation);
            return null;
        }
        if (PENDING_CLEARS.get() > 0 || generation != generation()
                || isInvalidated(topicId, page, savedAt)) {
            return null;
        }
        info.setResponse(html);
        return new Cached(info, savedAt);
    }

    public static void putMemory(String topicId, int page, TopicInfo info,
                                 long savedAtMillis, long generation) {
        if (topicId == null || topicId.isEmpty() || info == null || savedAtMillis <= 0
                || PENDING_CLEARS.get() > 0 || generation != generation()
                || isInvalidated(topicId, page, savedAtMillis)) {
            return;
        }
        TopicInfo snapshot = info.copyForCache();
        if (snapshot == null) {
            return;
        }
        putMemorySnapshot(topicId, page, snapshot, savedAtMillis, generation,
                savedAtMillis);
    }

    private static void putMemorySnapshot(String topicId, int page, TopicInfo snapshot,
                                          long savedAtMillis, long generation,
                                          long invalidationReferenceMillis) {
        synchronized (MEMORY_LOCK) {
            if (PENDING_CLEARS.get() > 0 || generation != generation()
                    || isInvalidatedAtOrAfter(topicId, page,
                    invalidationReferenceMillis)) {
                return;
            }
            String key = key(topicId, page);
            MemoryEntry existing = MEMORY.get(key);
            if (existing != null && existing.generation == generation
                    && existing.savedAtMillis > savedAtMillis) {
                return;
            }
            MEMORY.put(key, new MemoryEntry(snapshot, savedAtMillis, generation));
        }
    }

    public static void put(Context context, String topicId, int page, TopicInfo info,
                           String html, long savedAtMillis, long generation) {
        put(context, topicId, page, info, html, savedAtMillis, generation,
                savedAtMillis);
    }

    public static void put(Context context, String topicId, int page, TopicInfo info,
                           String html, long savedAtMillis, long generation,
                           long requestStartedAtMillis) {
        if (context == null || topicId == null || topicId.isEmpty()
                || info == null || html == null || savedAtMillis <= 0
                || PENDING_CLEARS.get() > 0 || generation != generation()
                || isInvalidatedAtOrAfter(topicId, page, requestStartedAtMillis)) {
            return;
        }
        TopicInfo snapshot = info.copyForCache();
        if (snapshot == null) {
            return;
        }
        snapshot.setResponse(html);
        putMemorySnapshot(topicId, page, snapshot, savedAtMillis, generation,
                requestStartedAtMillis);
        Context appContext = context.getApplicationContext();
        Schedulers.io().scheduleDirect(() -> {
            if (PENDING_CLEARS.get() > 0 || generation != generation()) {
                return;
            }
            synchronized (DISK_LOCK) {
                if (PENDING_CLEARS.get() > 0 || generation != generation()) {
                    return;
                }
                if (isInvalidatedAtOrAfter(topicId, page,
                        requestStartedAtMillis)) {
                    return;
                }
                File file = fileFor(appContext, key(topicId, page), generation);
                File parent = file.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    return;
                }
                long existingSavedAt = file.exists() ? readSavedAt(file) : -1;
                if (existingSavedAt > savedAtMillis) {
                    return;
                }
                byte[] encoded = TopicCachePolicy.encodeDisk(html, savedAtMillis);
                if (encoded.length > MAX_DISK_BYTES) {
                    return;
                }
                AtomicFile atomicFile = new AtomicFile(file);
                FileOutputStream output = null;
                try {
                    output = atomicFile.startWrite();
                    output.write(encoded);
                    atomicFile.finishWrite(output);
                    output = null;
                    evict(appContext, file);
                } catch (Exception ignored) {
                    if (output != null) {
                        atomicFile.failWrite(output);
                    }
                }
            }
        });
    }

    public static void invalidate(Context context, String topicId, int page) {
        if (topicId == null) {
            return;
        }
        long generation = generation();
        long invalidatedAt = System.currentTimeMillis();
        String safeKey = key(topicId, page);
        recordInvalidation(KEY_INVALIDATED_AT, safeKey, invalidatedAt);
        synchronized (MEMORY_LOCK) {
            MEMORY.remove(safeKey);
        }
        if (context == null) {
            return;
        }
        Context appContext = context.getApplicationContext();
        Schedulers.io().scheduleDirect(() -> {
            synchronized (DISK_LOCK) {
                if (generation != generation() || PENDING_CLEARS.get() > 0) {
                    return;
                }
                File file = fileFor(appContext, safeKey, generation);
                long savedAt = file.exists() ? readSavedAt(file) : -1;
                if (savedAt < 0 || savedAt <= invalidatedAt) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
            }
        });
    }

    public static void invalidateTopic(Context context, String topicId) {
        if (topicId == null) {
            return;
        }
        long generation = generation();
        long invalidatedAt = System.currentTimeMillis();
        recordInvalidation(TOPIC_INVALIDATED_AT, topicId, invalidatedAt);
        String memoryPrefix = TopicCachePolicy.keyPrefix(topicId);
        synchronized (MEMORY_LOCK) {
            Map<String, MemoryEntry> snapshot = MEMORY.snapshot();
            for (String key : snapshot.keySet()) {
                if (key.startsWith(memoryPrefix)) {
                    MEMORY.remove(key);
                }
            }
        }
        if (context == null) {
            return;
        }
        Context appContext = context.getApplicationContext();
        String filePrefix = TopicCachePolicy.fileNamePrefix(topicId);
        Schedulers.io().scheduleDirect(() -> {
            synchronized (DISK_LOCK) {
                if (generation != generation() || PENDING_CLEARS.get() > 0) {
                    return;
                }
                File dir = new File(appContext.getCacheDir(), DIR_NAME);
                File[] files = dir.listFiles();
                if (files == null) {
                    return;
                }
                for (File file : files) {
                    if (!file.isFile() || !file.getName().startsWith(filePrefix)) {
                        continue;
                    }
                    long savedAt = readSavedAt(file);
                    if (savedAt < 0 || savedAt <= invalidatedAt) {
                        //noinspection ResultOfMethodCallIgnored
                        file.delete();
                    }
                }
            }
        });
    }

    public static void clearAll(Context context) {
        if (context == null) {
            return;
        }
        CacheEpochStore.advanceTopic(context.getApplicationContext());
        clearAllWithoutAdvance(context);
    }

    public static void clearAllWithoutAdvance(Context context) {
        if (context == null) {
            return;
        }
        Context appContext = context.getApplicationContext();
        PENDING_CLEARS.incrementAndGet();
        TOPIC_INVALIDATED_AT.clear();
        KEY_INVALIDATED_AT.clear();
        synchronized (MEMORY_LOCK) {
            MEMORY.evictAll();
        }
        TopicPrefetcher.clearAll();
        Schedulers.io().scheduleDirect(() -> {
            try {
                synchronized (DISK_LOCK) {
                    File dir = new File(appContext.getCacheDir(), DIR_NAME);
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
            } finally {
                PENDING_CLEARS.decrementAndGet();
            }
        });
    }

    private static void evict(Context context, File keep) {
        File dir = new File(context.getApplicationContext().getCacheDir(), DIR_NAME);
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        long total = 0;
        for (File file : files) {
            if (file.isFile()) {
                total += file.length();
            }
        }
        int count = files.length;
        for (File file : files) {
            if (file.equals(keep)) {
                continue;
            }
            if (!TopicCachePolicy.exceedsLimits(count, total,
                    MAX_DISK_FILES, MAX_DISK_BYTES)) {
                break;
            }
            if (file.isFile()) {
                long length = file.length();
                if (file.delete()) {
                    count--;
                    total -= length;
                }
            }
        }
    }

    private static byte[] readFile(File file) {
        try (InputStream input = new AtomicFile(file).openRead()) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read == 0) {
                    continue;
                }
                total += read;
                if (total > MAX_DISK_BYTES) {
                    return null;
                }
                data.write(buffer, 0, read);
            }
            return data.size() == 0 ? null : data.toByteArray();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static long readSavedAt(File file) {
        byte[] prefix = new byte[128];
        try (InputStream input = new AtomicFile(file).openRead()) {
            int offset = 0;
            while (offset < prefix.length) {
                int read = input.read(prefix, offset, prefix.length - offset);
                if (read < 0) {
                    break;
                }
                offset += read;
            }
            return TopicCachePolicy.decodeSavedAt(prefix, offset);
        } catch (Exception ignored) {
            return -1;
        }
    }

    private static void touch(File file) {
        //noinspection ResultOfMethodCallIgnored
        file.setLastModified(System.currentTimeMillis());
    }

    private static void evictCorrupt(File file) {
        new AtomicFile(file).delete();
    }

    private static void evictCorruptIfUnchanged(File file, long length,
                                                long modified, long generation) {
        synchronized (DISK_LOCK) {
            if (generation == generation()
                    && file.length() == length
                    && file.lastModified() == modified) {
                evictCorrupt(file);
            }
        }
    }

    private static boolean expired(long savedAtMillis) {
        return TopicCachePolicy.isExpired(
                savedAtMillis, System.currentTimeMillis(), MAX_AGE_MS);
    }

    private static File fileFor(Context context, String key, long generation) {
        return new File(new File(context.getApplicationContext().getCacheDir(), DIR_NAME),
                TopicCachePolicy.fileName(key, generation));
    }

    private static String key(String topicId, int page) {
        return TopicCachePolicy.key(topicId, page);
    }

    private static boolean isInvalidated(String topicId, int page, long savedAtMillis) {
        return isInvalidatedAtOrAfter(topicId, page, savedAtMillis);
    }

    static boolean isInvalidatedAtOrAfter(String topicId, int page,
                                          long timestampMillis) {
        return TopicCachePolicy.isInvalidatedAtOrAfter(topicId, page,
                timestampMillis, TOPIC_INVALIDATED_AT, KEY_INVALIDATED_AT);
    }

    private static void recordInvalidation(ConcurrentHashMap<String, Long> floors,
                                           String key, long invalidatedAt) {
        floors.compute(key, (ignored, existing) ->
                existing == null ? invalidatedAt
                        : TopicCachePolicy.latestInvalidation(existing, invalidatedAt));
    }

    private static final class MemoryEntry {
        final TopicInfo info;
        final long savedAtMillis;
        final long generation;

        MemoryEntry(TopicInfo info, long savedAtMillis, long generation) {
            this.info = info;
            this.savedAtMillis = savedAtMillis;
            this.generation = generation;
        }
    }

    public static final class Cached {
        public final TopicInfo info;
        public final long savedAtMillis;

        Cached(TopicInfo info, long savedAtMillis) {
            this.info = info;
            this.savedAtMillis = savedAtMillis;
        }
    }
}
