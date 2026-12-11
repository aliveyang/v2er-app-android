package me.ghui.v2er.util;

import android.content.Intent;

import java.io.Serializable;

public final class IntentUtils {

    private IntentUtils() {
    }

    public static <T extends Serializable> T getSerializableExtra(Intent intent,
                                                                  String key,
                                                                  Class<T> type) {
        if (intent == null || key == null || type == null) return null;
        try {
            Serializable value = intent.getSerializableExtra(key);
            return type.isInstance(value) ? type.cast(value) : null;
        } catch (RuntimeException e) {
            L.w("Ignored invalid serializable extra: " + key);
            return null;
        }
    }
}
