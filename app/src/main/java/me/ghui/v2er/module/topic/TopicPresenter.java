package me.ghui.v2er.module.topic;

import java.util.Map;

import io.reactivex.Observable;
import io.reactivex.schedulers.Schedulers;
import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.LoadMoreConsumer;
import me.ghui.v2er.network.bean.DailyInfo;
import me.ghui.v2er.network.bean.IgnoreResultInfo;
import me.ghui.v2er.network.bean.NewsInfo;
import me.ghui.v2er.network.bean.ThxResponseInfo;
import me.ghui.v2er.network.bean.TopicInfo;
import me.ghui.v2er.util.RefererUtils;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.widget.richtext.RichTextParseCache;

/**
 * Created by ghui on 04/05/2017.
 */

public class TopicPresenter implements TopicContract.IPresenter {

    private TopicContract.IView mView;
    private final APIs mApis;
    private TopicInfo mTopicInfo;
    // 当前加载的页面
    private int mPage;

    /**
     * 当前加载的页面
     *
     * @return
     */
    public int getPage() {
        return mPage;
    }

    public TopicPresenter(TopicContract.IView view, APIs apis) {
        mView = view;
        mApis = apis;
    }

    @Override
    public void start() {
        mView.showLoading();
        boolean isScanInOrder = mView.getScanOrder();
        loadData(mView.getTopicId(), isScanInOrder ? 1 : 999);
    }

    @Override
    public void loadData(String topicId, int page) {
        mApis.topicDetails(topicId, page)
                .compose(mView.rx(null))
                .subscribe(new LoadMoreConsumer<TopicInfo>(mView,
                        mView::onLoadMoreFailed) {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        mPage = page;
                        mTopicInfo = topicInfo;
                        prewarmRichText(topicInfo, page);
                    }
                });
    }

    private void prewarmRichText(TopicInfo topicInfo, int page) {
        mView.fillView(topicInfo, page);
        Observable.fromCallable(() -> {
            if (topicInfo.getReplies() != null) {
                for (TopicInfo.Reply reply : topicInfo.getReplies()) {
                    RichTextParseCache.prewarm(reply.getReplyContent());
                }
            }
            return true;
        })
                .subscribeOn(Schedulers.computation())
                .compose(mView.bindToLife())
                .subscribe(ignored -> {
                }, ignored -> {
                });
    }

    @Override
    public Observable<ThxResponseInfo> thxReplier(String replyId, String once) {
        return mApis.thxReplier(replyId, once)
                .flatMap(simpleInfo -> mApis.thxMoney())
                .compose(mView.rx());
    }

    @Override
    public void thxCreator(String id, String once) {
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;

        mApis.thxCreator(id, once)
                .flatMap(simpleInfo -> mApis.thxMoney())
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<ThxResponseInfo>(mView) {
                    @Override
                    public void onConsume(ThxResponseInfo responseInfo) {
                        mView.afterThxCreator(responseInfo.isValid());
                    }
                });
    }


    @Override
    public void starTopic(String topicId, String once) {
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.starTopic(RefererUtils.topicReferer(topicId), topicId, once)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>(mView) {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        mView.afterStarTopic(topicInfo);
                    }
                });
    }

    @Override
    public void unStarTopic(String topicId, String once) {
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.unStarTopic(RefererUtils.topicReferer(topicId), topicId, once)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>(mView) {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        mView.afterUnStarTopic(topicInfo);
                    }
                });
    }

    @Override
    public void ignoreTopic(String topicId, String once) {
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.ignoreTopic(topicId, once)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<NewsInfo>(mView) {
                    @Override
                    public void onConsume(NewsInfo newsInfo) {
                        // todo 可能没成功
                        mView.afterIgnoreTopic(newsInfo.isValid());
                    }
                });
    }

    @Override
    public void ignoreReply(int position, String replyId, String once) {
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.ignoreReply(replyId, once)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<IgnoreResultInfo>(mView) {
                    @Override
                    public void onConsume(IgnoreResultInfo result) {
                        mView.afterIgnoreReply(position);
                    }
                });
    }

    @Override
    public void replyTopic(String topicId, Map<String, String> replyMap) {
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.replyTopic(topicId, replyMap)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>(mView) {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        mView.afterReplyTopic(topicInfo);
                    }
                });
    }

    @Override
    public void reportTopic() {
        String reportUrl = mTopicInfo.reportUrl();
        mApis.requestByUrl(reportUrl)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<DailyInfo>() {
                    @Override
                    public void onConsume(DailyInfo dailyInfo) {
                        mView.afterReportTopic(dailyInfo.isValid());
                    }
                });
    }

    @Override
    public void fadeTopic() {
        String fadeUrl = mTopicInfo.fadeUrl();
        mApis.fadeTopic(fadeUrl)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>() {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        mView.afterFadeTopic(topicInfo.isValid());
                    }
                });
    }

    @Override
    public void stickyTopic() {
        String stickyStr = mTopicInfo.stickyStr();
        mApis.stickyTopic(stickyStr)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>() {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        mView.afterStickyTopic(topicInfo.isValid());
                    }
                });
    }

}
