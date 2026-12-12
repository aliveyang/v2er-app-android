package me.ghui.v2er.util;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Lightweight local drafts. Only text is persisted; callers own the keys.
 */
public final class DraftStore {
    private static final String PREF_NAME = "v2er_drafts";
    private static final String TITLE_SUFFIX = ".title";
    private static final String CONTENT_SUFFIX = ".content";

    private DraftStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static void save(Context context, String key, String title, String content) {
        if (Check.isEmpty(title) && Check.isEmpty(content)) {
            clear(context, key);
            return;
        }
        prefs(context).edit()
                .putString(key + TITLE_SUFFIX, title == null ? "" : title)
                .putString(key + CONTENT_SUFFIX, content == null ? "" : content)
                .apply();
    }

    public static Draft get(Context context, String key) {
        SharedPreferences preferences = prefs(context);
        String title = preferences.getString(key + TITLE_SUFFIX, "");
        String content = preferences.getString(key + CONTENT_SUFFIX, "");
        if (Check.isEmpty(title) && Check.isEmpty(content)) {
            return null;
        }
        return new Draft(title, content);
    }

    public static void clear(Context context, String key) {
        prefs(context).edit()
                .remove(key + TITLE_SUFFIX)
                .remove(key + CONTENT_SUFFIX)
                .apply();
    }

    public static final class Draft {
        public final String title;
        public final String content;

        Draft(String title, String content) {
            this.title = title;
            this.content = content;
        }
    }
}
