package me.ghui.v2er.module.home;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Small raw-HTML cache for the home feed. Storing the response avoids
 * serializing Fruit beans and lets the cached page render before refresh.
 */
final class NewsCache {
    private static final String PREF_NAME = "v2er_news_cache";
    private static final long TTL_MS = 15L * 60 * 1000;
    private static final int MAX_CHARS = 512 * 1024;

    private NewsCache() {
    }

    static Cached get(Context context, String tab) {
        SharedPreferences preferences = context.getApplicationContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String html = preferences.getString(tab + ".html", null);
        long savedAt = preferences.getLong(tab + ".time", 0);
        if (html == null || html.length() > MAX_CHARS
                || System.currentTimeMillis() - savedAt > TTL_MS) {
            return null;
        }
        return new Cached(html);
    }

    static void put(Context context, String tab, String html) {
        if (html == null || html.length() > MAX_CHARS) return;
        context.getApplicationContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(tab + ".html", html)
                .putLong(tab + ".time", System.currentTimeMillis())
                .apply();
    }

    static final class Cached {
        final String html;

        Cached(String html) {
            this.html = html;
        }
    }
}
