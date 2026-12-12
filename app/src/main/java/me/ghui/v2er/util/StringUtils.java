package me.ghui.v2er.util;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import me.ghui.v2er.R;
import me.ghui.v2er.general.App;

public final class StringUtils {

    private StringUtils() {
    }

    public static CharSequence highlight(String text, boolean bold, int[]... highlightIndexes) {
        SpannableStringBuilder builder = new SpannableStringBuilder(text);
        int color = App.get().getResources().getColor(R.color.colorAccent);
        for (int[] indexes : highlightIndexes) {
            builder.setSpan(new ForegroundColorSpan(color), indexes[0], indexes[1],
                    Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
            if (bold) {
                builder.setSpan(new StyleSpan(Typeface.BOLD), indexes[0], indexes[1],
                        Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
            }
        }
        return builder;
    }

    public static String[] cutString(String text, int cutPos) {
        if (Check.isEmpty(text)) {
            return null;
        }
        String[] result = new String[2];
        result[0] = text.substring(0, cutPos);
        result[1] = text.substring(cutPos);
        return result;
    }

    public static int getIntFromString(String textContainInt) {
        try {
            return Integer.parseInt(textContainInt.replaceAll("[\\D]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    public static String extractDigits(String src) {
        if (TextUtils.isEmpty(src)) {
            return "";
        }
        return src.replaceAll("\\D+", "");
    }

    public static String cfDecodeEmail(final String encodedString) {
        final StringBuilder email = new StringBuilder(50);
        final int r = Integer.parseInt(encodedString.substring(0, 2), 16);
        for (int n = 2; n < encodedString.length(); n += 2) {
            final int i = Integer.parseInt(encodedString.substring(n, n + 2), 16) ^ r;
            email.append((char) i);
        }
        return email.toString();
    }

    public static String getTypeFromImgUrl(String url) {
        String type = "*";
        if (Check.isEmpty(url)) {
            return type;
        }
        if (url.endsWith(".gif")) {
            type = "gif";
        } else if (url.endsWith(".png")) {
            type = "png";
        } else if (url.endsWith(".jpg")) {
            type = "jpg";
        } else if (url.endsWith(".jpeg")) {
            type = "jpeg";
        } else if (url.endsWith(".svg")) {
            type = "svg";
        }
        return type;
    }

    public static boolean isSVG(String url) {
        return "svg".equals(getTypeFromImgUrl(url));
    }
}
