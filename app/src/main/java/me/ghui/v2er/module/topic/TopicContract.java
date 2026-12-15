package me.ghui.v2er.module.topic;

import java.util.List;
import java.util.Map;

import io.reactivex.Observable;
import me.ghui.v2er.module.base.BaseContract;
import me.ghui.v2er.module.base.IBaseView;
import me.ghui.v2er.network.bean.ThxResponseInfo;
import me.ghui.v2er.network.bean.TopicInfo;

/**
 * Created by ghui on 04/05/2017.
 */

public class TopicContract {
    public interface IView extends IBaseView {

        default void onLoadMoreFailed() {
        }

        boolean getScanOrder();

        String getTopicId();

        String getOnce();

        void fillView(TopicInfo topicInfo, int page);

        default void fillView(TopicInfo topicInfo, int page, boolean fresh) {
            fillView(topicInfo, page);
        }

        default void fillCachedView(TopicInfo topicInfo, int page, long savedAtMillis) {
            fillView(topicInfo, page);
        }

        default void fillMoreView(TopicInfo topicInfo, int page, boolean fresh) {
            fillView(topicInfo, page, fresh);
        }

        void afterStarTopic(TopicInfo topicInfo);

        void afterUnStarTopic(TopicInfo topicInfo);

        void afterThxCreator(boolean success);

        void afterIgnoreTopic(boolean success);

        void afterIgnoreReply(int position);

        void afterReportTopic(boolean success);

        void afterReplyTopic(TopicInfo topicInfo);

        List<TopicInfo.Item> topicReplyInfo();

        void afterFadeTopic(boolean isSuccess);

        void afterStickyTopic(boolean isSuccess);
    }

    public interface IPresenter extends BaseContract.IPresenter {
        void loadData(String topicId, int page);

        void loadMore(String topicId, int page);

        boolean isShowingCachedTopic();

        void restoreState(TopicInfo topicInfo, boolean fresh);

        Observable<ThxResponseInfo> thxReplier(String replyId, String t);

        void thxCreator(String id, String t);

        void starTopic(String topicId, String once);

        void unStarTopic(String topicId, String once);

        void ignoreTopic(String topicId, String once);

        void ignoreReply(int position, String replyId, String once);

        boolean replyTopic(String topicId, Map<String, String> replyMap);

        void reportTopic();

        void fadeTopic();

        void stickyTopic();

        int getPage();

    }
}
