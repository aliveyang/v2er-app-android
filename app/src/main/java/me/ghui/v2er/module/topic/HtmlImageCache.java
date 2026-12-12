package me.ghui.v2er.module.topic;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;

import me.ghui.v2er.util.Check;
import me.ghui.v2er.util.StringUtils;
import okio.BufferedSink;
import okio.BufferedSource;
import okio.Okio;

/**
 * Stores WebView images in a bounded app-cache directory instead of leaving
 * orphaned copies inside Glide's cache.
 */
final class HtmlImageCache {
    private static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    private static final long MAX_BYTES = 50L * 1024 * 1024;

    private HtmlImageCache() {
    }

    static File copy(Context context, File source, String url) throws IOException {
        File directory = new File(context.getCacheDir(), "html_images");
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IOException("Cannot create image cache directory");
        }
        String type = StringUtils.getTypeFromImgUrl(url);
        if (Check.isEmpty(type)) type = "jpg";
        File destination = new File(directory, sha1(url) + "." + type);
        if (destination.exists() && destination.length() > 0) {
            destination.setLastModified(System.currentTimeMillis());
            return destination;
        }
        try (BufferedSource input = Okio.buffer(Okio.source(source));
             BufferedSink output = Okio.buffer(Okio.sink(destination))) {
            input.readAll(output);
        }
        trim(directory);
        return destination;
    }

    private static void trim(File directory) {
        File[] files = directory.listFiles();
        if (files == null || files.length == 0) return;
        long now = System.currentTimeMillis();
        long total = 0;
        for (File file : files) {
            if (now - file.lastModified() > MAX_AGE_MS) {
                file.delete();
            } else {
                total += file.length();
            }
        }
        if (total <= MAX_BYTES) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File file : files) {
            if (!file.exists()) continue;
            total -= file.length();
            file.delete();
            if (total <= MAX_BYTES) break;
        }
    }

    private static String sha1(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] bytes = digest.digest(value.getBytes("UTF-8"));
            StringBuilder builder = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                builder.append(String.format("%02x", b));
            }
            return builder.toString();
        } catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
