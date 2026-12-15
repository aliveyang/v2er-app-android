package me.ghui.v2er.module.topic;

import java.nio.charset.StandardCharsets;
import java.util.Map;

final class TopicCachePolicy {
    private static final byte[] HEADER_MAGIC =
            "V2ER_TOPIC_CACHE_V1\n".getBytes(StandardCharsets.US_ASCII);

    private TopicCachePolicy() {
    }

    static boolean isExpired(long savedAtMillis, long nowMillis, long maxAgeMillis) {
        return nowMillis < savedAtMillis
                || nowMillis - savedAtMillis > maxAgeMillis;
    }

    static boolean exceedsLimits(int fileCount, long totalBytes,
                                 int maxFiles, long maxBytes) {
        return fileCount > maxFiles || totalBytes > maxBytes;
    }

    static boolean isInvalidatedAt(long timestampMillis, Long invalidatedAtMillis) {
        return invalidatedAtMillis != null
                && timestampMillis <= invalidatedAtMillis;
    }

    static long latestInvalidation(long existing, long candidate) {
        return Math.max(existing, candidate);
    }

    static boolean isInvalidatedAtOrAfter(String topicId, int page,
                                          long timestampMillis,
                                          Map<String, Long> topicInvalidations,
                                          Map<String, Long> pageInvalidations) {
        if (topicId == null) {
            return true;
        }
        if (isInvalidatedAt(timestampMillis,
                topicInvalidations.get(topicId))) {
            return true;
        }
        return isInvalidatedAt(timestampMillis,
                pageInvalidations.get(key(topicId, page)));
    }

    static String key(String topicId, int page) {
        return topicId + "_" + page;
    }

    static String keyPrefix(String topicId) {
        return topicId + "_";
    }

    static String fileNamePrefix(String topicId) {
        return sanitize(keyPrefix(topicId));
    }

    static String fileName(String key, long generation) {
        String safeKey = sanitize(key);
        return safeKey + "_" + Long.toHexString(generation) + ".html";
    }

    private static String sanitize(String value) {
        return value.replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    static byte[] encodeDisk(String html, long savedAtMillis) {
        byte[] content = (html == null ? "" : html).getBytes(StandardCharsets.UTF_8);
        byte[] timestamp = (savedAtMillis + "\n").getBytes(StandardCharsets.US_ASCII);
        byte[] data = new byte[HEADER_MAGIC.length + timestamp.length + content.length];
        System.arraycopy(HEADER_MAGIC, 0, data, 0, HEADER_MAGIC.length);
        System.arraycopy(timestamp, 0, data, HEADER_MAGIC.length, timestamp.length);
        System.arraycopy(content, 0, data,
                HEADER_MAGIC.length + timestamp.length, content.length);
        return data;
    }

    static long decodeSavedAt(byte[] data, int length) {
        if (data == null || length < HEADER_MAGIC.length) {
            return -1;
        }
        for (int i = 0; i < HEADER_MAGIC.length; i++) {
            if (data[i] != HEADER_MAGIC[i]) {
                return -1;
            }
        }
        int start = HEADER_MAGIC.length;
        int end = -1;
        for (int i = start; i < length; i++) {
            if (data[i] == '\n') {
                end = i;
                break;
            }
        }
        if (end <= start) {
            return -1;
        }
        try {
            long savedAt = Long.parseLong(
                    new String(data, start, end - start, StandardCharsets.US_ASCII));
            return savedAt > 0 ? savedAt : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    static DiskEntry decodeDisk(byte[] data) {
        if (data == null) {
            return null;
        }
        long savedAt = decodeSavedAt(data, data.length);
        if (savedAt <= 0) {
            return null;
        }
        int start = -1;
        for (int i = HEADER_MAGIC.length; i < data.length; i++) {
            if (data[i] == '\n') {
                start = i + 1;
                break;
            }
        }
        if (start < 0) {
            return null;
        }
        String html = start >= data.length
                ? ""
                : new String(data, start, data.length - start, StandardCharsets.UTF_8);
        return new DiskEntry(savedAt, html);
    }

    static final class DiskEntry {
        final long savedAtMillis;
        final String html;

        DiskEntry(long savedAtMillis, String html) {
            this.savedAtMillis = savedAtMillis;
            this.html = html;
        }
    }
}
