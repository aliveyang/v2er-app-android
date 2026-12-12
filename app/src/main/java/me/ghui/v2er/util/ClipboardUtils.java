package me.ghui.v2er.util;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;

import me.ghui.v2er.general.App;

public final class ClipboardUtils {

    private ClipboardUtils() {
    }

    public static void copy(Context context, String text) {
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) {
            return;
        }
        ClipData clip = ClipData.newPlainText("Reply Text", text);
        clipboard.setPrimaryClip(clip);
    }

    public static void copy(String text) {
        copy(App.get(), text);
    }
}
