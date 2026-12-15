package me.ghui.v2er.module.topic;

import me.ghui.v2er.network.bean.TopicInfo;

final class TopicSkeletonItem implements TopicInfo.Item {
    static final TopicSkeletonItem INSTANCE = new TopicSkeletonItem();

    private TopicSkeletonItem() {
    }

    @Override
    public boolean isHeaderItem() {
        return false;
    }

    @Override
    public boolean isContentItem() {
        return false;
    }

    @Override
    public boolean isSelf() {
        return false;
    }

    @Override
    public String getUserName() {
        return null;
    }

    @Override
    public String getAvatar() {
        return null;
    }
}
