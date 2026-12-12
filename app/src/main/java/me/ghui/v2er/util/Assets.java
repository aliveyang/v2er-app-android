package me.ghui.v2er.util;

import android.content.Context;
import android.util.LruCache;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;

public class Assets {
    private static final LruCache<String, String> CACHE = new LruCache<>(4);

    public static String getString(String path, Context context) {
        String cached = CACHE.get(path);
        if (cached != null) return cached;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(context.getResources().getAssets().open(path)))) {
            char[] buffer = new char[4096];
            StringBuilder builder = new StringBuilder();
            int read;
            while ((read = reader.read(buffer)) != -1) {
                builder.append(buffer, 0, read);
            }
            String result = builder.toString();
            CACHE.put(path, result);
            return result;
        } catch (IOException e) {
            e.printStackTrace();
        }
        return "";
    }
}
