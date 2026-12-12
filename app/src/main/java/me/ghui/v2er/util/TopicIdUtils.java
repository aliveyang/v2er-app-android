package me.ghui.v2er.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts V2EX topic ids from links such as /t/123456 or https://v2ex.com/t/123456.
 */
public final class TopicIdUtils {

    private static final Pattern TOPIC_ID = Pattern.compile("/t/(\\d+)");

    private TopicIdUtils() {
    }

    public static String fromLink(String link) {
        if (Check.isEmpty(link)) {
            return null;
        }
        Matcher matcher = TOPIC_ID.matcher(link);
        return matcher.find() ? matcher.group(1) : null;
    }

    public static boolean matches(String topicId, String link) {
        if (Check.isEmpty(topicId)) {
            return false;
        }
        return topicId.equals(fromLink(link));
    }
}
