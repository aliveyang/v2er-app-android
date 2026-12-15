package me.ghui.v2er.module.topic;

import android.content.Context;

import me.ghui.v2er.R;
import me.ghui.v2er.adapter.base.ItemViewDelegate;
import me.ghui.v2er.network.bean.TopicInfo;

public class TopicSkeletonItemDelegate extends ItemViewDelegate<TopicInfo.Item> {

    public TopicSkeletonItemDelegate(Context context) {
        super(context);
    }

    @Override
    public int getItemViewLayoutId() {
        return R.layout.item_topic_skeleton;
    }

    @Override
    public boolean isForViewType(TopicInfo.Item item, int position) {
        return item instanceof TopicSkeletonItem;
    }
}
