package me.ghui.v2er.module.topic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import me.ghui.v2er.network.bean.TopicInfo;

final class TopicRefreshMerger {

    private TopicRefreshMerger() {
    }

    static List<TopicInfo.Item> merge(List<TopicInfo.Item> current,
                                      List<TopicInfo.Item> incoming,
                                      boolean scanInOrder,
                                      TopicInfo.ReplySortType sortType) {
        List<TopicInfo.Item> incomingItems =
                incoming == null ? new ArrayList<>() : incoming;
        if (current == null || current.isEmpty()) {
            return new ArrayList<>(incomingItems);
        }

        List<TopicInfo.Item> prefix = new ArrayList<>();
        for (TopicInfo.Item item : incomingItems) {
            if (item == null || item instanceof TopicInfo.Reply
                    || item instanceof TopicInfo.ReplySortHeader) {
                continue;
            }
            prefix.add(item);
        }

        Map<String, TopicInfo.Reply> replies = new LinkedHashMap<>();
        for (TopicInfo.Item item : current) {
            if (item instanceof TopicInfo.Reply) {
                TopicInfo.Reply reply = (TopicInfo.Reply) item;
                replies.put(itemKey(reply), reply);
            }
        }
        for (TopicInfo.Item item : incomingItems) {
            if (item instanceof TopicInfo.Reply) {
                TopicInfo.Reply reply = (TopicInfo.Reply) item;
                replies.put(itemKey(reply), reply);
            }
        }

        List<TopicInfo.Reply> ordered = new ArrayList<>(replies.values());
        sortReplies(ordered, scanInOrder, sortType);

        List<TopicInfo.Item> result =
                new ArrayList<>(prefix.size() + ordered.size() + 1);
        result.addAll(prefix);
        if (!ordered.isEmpty()) {
            result.add(new TopicInfo.ReplySortHeader(ordered.size(),
                    sortType == null ? TopicInfo.ReplySortType.BY_TIME : sortType));
            result.addAll(ordered);
        }
        return result;
    }

    static boolean hasDisplayedContent(List<TopicInfo.Item> items) {
        if (items == null) {
            return false;
        }
        for (TopicInfo.Item item : items) {
            if (item instanceof TopicInfo.ContentInfo
                    || item instanceof TopicInfo.Reply) {
                return true;
            }
        }
        return false;
    }

    static String itemKey(TopicInfo.Item item) {
        if (item == null) {
            return "null";
        }
        if (item instanceof TopicInfo.Reply) {
            TopicInfo.Reply reply = (TopicInfo.Reply) item;
            String replyId = reply.getReplyId();
            if (replyId != null && !replyId.isEmpty()) {
                return "reply:" + replyId;
            }
            return "floor:" + reply.getFloorNumber() + ":"
                    + String.valueOf(reply.getUserName()) + ":"
                    + String.valueOf(reply.getTime());
        }
        if (item instanceof TopicInfo.HeaderInfo) {
            return "header";
        }
        if (item instanceof TopicInfo.ContentInfo) {
            return "content";
        }
        if (item instanceof TopicInfo.ReplySortHeader) {
            return "sort";
        }
        if (item instanceof TopicSkeletonItem) {
            return "skeleton";
        }
        return item.getClass().getName();
    }

    static int indexOfKey(List<TopicInfo.Item> items, String key) {
        if (items == null || key == null) {
            return -1;
        }
        for (int i = 0; i < items.size(); i++) {
            if (key.equals(itemKey(items.get(i)))) {
                return i;
            }
        }
        return -1;
    }

    static int indexOfNewestReply(List<TopicInfo.Item> items) {
        if (items == null) {
            return -1;
        }
        int newestIndex = -1;
        int newestFloor = Integer.MIN_VALUE;
        for (int i = 0; i < items.size(); i++) {
            TopicInfo.Item item = items.get(i);
            if (!(item instanceof TopicInfo.Reply)) {
                continue;
            }
            TopicInfo.Reply reply = (TopicInfo.Reply) item;
            if (reply.getFloorNumber() >= newestFloor) {
                newestFloor = reply.getFloorNumber();
                newestIndex = i;
            }
        }
        return newestIndex;
    }

    private static void sortReplies(List<TopicInfo.Reply> replies,
                                    boolean scanInOrder,
                                    TopicInfo.ReplySortType sortType) {
        if (sortType == TopicInfo.ReplySortType.BY_POPULARITY) {
            replies.sort((first, second) -> {
                int byLove = Integer.compare(second.getLove(), first.getLove());
                return byLove != 0 ? byLove : Integer.compare(
                        first.getFloorNumber(), second.getFloorNumber());
            });
            return;
        }
        replies.sort((first, second) -> scanInOrder
                ? Integer.compare(first.getFloorNumber(), second.getFloorNumber())
                : Integer.compare(second.getFloorNumber(), first.getFloorNumber()));
    }
}
