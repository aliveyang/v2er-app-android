package me.ghui.v2er.module.topic;

public final class TopicPageResolver {
    private TopicPageResolver() {
    }

    public static int firstPage(boolean scanInOrder) {
        return scanInOrder ? 1 : 999;
    }
}
