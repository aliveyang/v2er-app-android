package me.ghui.v2er.module.topic;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.reactivex.Observable;
import io.reactivex.Maybe;
import io.reactivex.disposables.CompositeDisposable;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.network.NetworkErrorMapper;
import me.ghui.v2er.network.ResultCode;
import me.ghui.v2er.network.bean.DailyInfo;
import me.ghui.v2er.network.bean.IgnoreResultInfo;
import me.ghui.v2er.network.bean.NewsInfo;
import me.ghui.v2er.network.bean.ThxResponseInfo;
import me.ghui.v2er.network.bean.TopicInfo;
import me.ghui.v2er.util.RefererUtils;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.util.Voast;
import me.ghui.v2er.widget.richtext.RichTextParseCache;

/**
 * Created by ghui on 04/05/2017.
 */

public class TopicPresenter implements TopicContract.IPresenter {

    private TopicContract.IView mView;
    private final APIs mApis;
    private TopicInfo mTopicInfo;
    private boolean mShowingCachedTopic;
    private final CompositeDisposable mLoadDisposables = new CompositeDisposable();
    private final CompositeDisposable mLoadMoreDisposables = new CompositeDisposable();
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
        loadData(mView.getTopicId(), TopicPageResolver.firstPage(isScanInOrder));
    }

    @Override
    public void loadData(String topicId, int page) {
        load(topicId, page, false);
    }

    @Override
    public void loadMore(String topicId, int page) {
        load(topicId, page, true);
    }

    private void load(String topicId, int page, boolean loadMore) {
        if (loadMore) {
            mLoadMoreDisposables.clear();
        } else {
            mLoadDisposables.clear();
            mLoadMoreDisposables.clear();
        }
        CompositeDisposable activeLoads = loadMore
                ? mLoadMoreDisposables : mLoadDisposables;
        final long generation = TopicCache.generation();
        boolean hasRestoredContent = !loadMore && mTopicInfo != null;
        final boolean[] networkLoaded = {false};
        final boolean[] errorHandled = {false};
        final boolean[] cacheVisible = {false};
        final boolean[] diskFinished = {loadMore || hasRestoredContent};
        final GeneralError[] pendingError = {null};
        final Runnable flushPendingError = () -> {
            if (pendingError[0] == null || errorHandled[0]
                    || generation != TopicCache.generation()) {
                return;
            }
            GeneralError error = pendingError[0];
            pendingError[0] = null;
            if (cacheVisible[0] || mShowingCachedTopic) {
                mView.hideLoading();
                if (loadMore) {
                    mView.onLoadMoreFailed();
                } else {
                    Voast.show("刷新失败，当前显示缓存内容");
                }
            } else {
                if (loadMore) {
                    mView.onLoadMoreFailed();
                } else {
                    mView.handleError(error);
                }
            }
        };
        if (!loadMore && !hasRestoredContent) {
            activeLoads.add(Maybe.fromCallable(() -> {
                        TopicCache.Cached memory = TopicCache.getMemory(topicId, page, generation);
                        if (memory != null) {
                            return memory;
                        }
                        return TopicCache.getDisk(mView.getContext().getApplicationContext(),
                                topicId, page, generation);
                    })
                        .toObservable()
                        .compose(mView.rx(null))
                        .subscribe(cached -> {
                            diskFinished[0] = true;
                            if (cached != null && !networkLoaded[0] && !errorHandled[0]
                                    && generation == TopicCache.generation()) {
                                cacheVisible[0] = true;
                                if (!loadMore) {
                                    mShowingCachedTopic = true;
                                }
                                mPage = page;
                                mTopicInfo = cached.info;
                                TopicCache.putMemory(topicId, page, cached.info,
                                        cached.savedAtMillis, generation);
                                mView.fillCachedView(cached.info, page, cached.savedAtMillis);
                                mView.hideLoading();
                                prewarmCachedRichText(cached.info, activeLoads);
                            }
                            flushPendingError.run();
                        }, ignored -> {
                            diskFinished[0] = true;
                            flushPendingError.run();
                        }, () -> {
                            diskFinished[0] = true;
                            flushPendingError.run();
                        }));
        }

        TopicPrefetcher.Prefetched prefetched =
                TopicPrefetcher.consumePrefetched(topicId, page);
        final long requestStartedAt;
        Observable<TopicInfo> source;
        if (prefetched != null) {
            source = prefetched.source;
            requestStartedAt = prefetched.startedAtMillis;
        } else {
            source = mApis.topicDetails(topicId, page);
            requestStartedAt = System.currentTimeMillis();
        }
        source
                .compose(mView.rx(null))
                .subscribe(new GeneralConsumer<TopicInfo>(null) {
                    @Override
                    public void onSubscribe(io.reactivex.disposables.Disposable d) {
                        activeLoads.add(d);
                    }

                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        if (generation != TopicCache.generation()
                                || TopicCache.isInvalidatedAtOrAfter(
                                topicId, page, requestStartedAt)) {
                            if (loadMore) {
                                mView.onLoadMoreFailed();
                            } else {
                                mView.hideLoading();
                            }
                            return;
                        }
                        networkLoaded[0] = true;
                        if (!loadMore) {
                            mShowingCachedTopic = false;
                        }
                        mPage = page;
                        mTopicInfo = topicInfo;
                        String html = topicInfo.getResponse();
                        if (html != null) {
                            TopicCache.put(mView.getContext().getApplicationContext(),
                                    topicId, page, topicInfo, html,
                                    System.currentTimeMillis(), generation,
                                    requestStartedAt);
                        }
                        if (loadMore) {
                            mView.fillMoreView(topicInfo, page,
                                    !mShowingCachedTopic);
                            prewarmCachedRichText(topicInfo, activeLoads);
                        } else {
                            prewarmRichText(topicInfo, page, activeLoads, true);
                        }
                    }

                    @Override
                    public void onError(Throwable e) {
                        if (generation != TopicCache.generation()
                                || TopicCache.isInvalidatedAtOrAfter(
                                topicId, page, requestStartedAt)) {
                            if (loadMore) {
                                mView.onLoadMoreFailed();
                            } else {
                                mView.hideLoading();
                            }
                            return;
                        }
                        GeneralError error = NetworkErrorMapper.map(e);
                        if (loadMore) {
                            mView.onLoadMoreFailed();
                            Voast.show(error.toast());
                            return;
                        }
                        if ((cacheVisible[0] || mShowingCachedTopic)
                                && error.getErrorCode() == ResultCode.NETWORK_ERROR) {
                            mView.hideLoading();
                            Voast.show("刷新失败，当前显示缓存内容");
                        } else if (!cacheVisible[0] && !mShowingCachedTopic
                                && !diskFinished[0]
                                && error.getErrorCode() == ResultCode.NETWORK_ERROR) {
                            pendingError[0] = error;
                        } else {
                            errorHandled[0] = true;
                            mView.handleError(error);
                        }
                    }
                });
    }

    @Override
    public boolean isShowingCachedTopic() {
        return mShowingCachedTopic;
    }

    @Override
    public void restoreState(TopicInfo topicInfo, boolean fresh) {
        mTopicInfo = topicInfo;
        mShowingCachedTopic = topicInfo != null && !fresh;
    }

    private void prewarmRichText(TopicInfo topicInfo, int page,
                                 CompositeDisposable disposables, boolean fresh) {
        mView.fillView(topicInfo, page, fresh);
        prewarmCachedRichText(topicInfo, disposables);
    }

    private void prewarmCachedRichText(TopicInfo topicInfo,
                                       CompositeDisposable disposables) {
        List<String> contents = new ArrayList<>();
        if (topicInfo.getReplies() != null) {
            for (TopicInfo.Reply reply : topicInfo.getReplies()) {
                contents.add(reply.getReplyContent());
            }
        }
        Disposable prewarm = Observable.fromCallable(() -> {
            for (String content : contents) {
                RichTextParseCache.prewarm(content);
            }
            return true;
        })
                .subscribeOn(Schedulers.computation())
                .compose(mView.bindToLife())
                .subscribe(ignored -> {
                }, ignored -> {
                }, () -> {
                });
        disposables.add(prewarm);
    }

    private boolean requireFreshState() {
        if (!mShowingCachedTopic) {
            return true;
        }
        Voast.show("正在同步最新状态，请稍候再试");
        return false;
    }

    @Override
    public Observable<ThxResponseInfo> thxReplier(String replyId, String once) {
        if (!requireFreshState()) {
            return Observable.empty();
        }
        return mApis.thxReplier(replyId, once)
                .flatMap(simpleInfo -> mApis.thxMoney())
                .compose(mView.rx())
                .doOnNext(ignored -> invalidateCurrentTopicCache());
    }

    @Override
    public void thxCreator(String id, String once) {
        if (!requireFreshState()) return;
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;

        mApis.thxCreator(id, once)
                .flatMap(simpleInfo -> mApis.thxMoney())
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<ThxResponseInfo>(mView) {
                    @Override
                    public void onConsume(ThxResponseInfo responseInfo) {
                        invalidateCurrentTopicCache();
                        mView.afterThxCreator(responseInfo.isValid());
                    }
                });
    }


    @Override
    public void starTopic(String topicId, String once) {
        if (!requireFreshState()) return;
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.starTopic(RefererUtils.topicReferer(topicId), topicId, once)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>(mView) {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        invalidateCurrentTopicCache();
                        mView.afterStarTopic(topicInfo);
                    }
                });
    }

    @Override
    public void unStarTopic(String topicId, String once) {
        if (!requireFreshState()) return;
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.unStarTopic(RefererUtils.topicReferer(topicId), topicId, once)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>(mView) {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        invalidateCurrentTopicCache();
                        mView.afterUnStarTopic(topicInfo);
                    }
                });
    }

    @Override
    public void ignoreTopic(String topicId, String once) {
        if (!requireFreshState()) return;
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.ignoreTopic(topicId, once)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<NewsInfo>(mView) {
                    @Override
                    public void onConsume(NewsInfo newsInfo) {
                        // todo 可能没成功
                        invalidateCurrentTopicCache();
                        mView.afterIgnoreTopic(newsInfo.isValid());
                    }
                });
    }

    @Override
    public void ignoreReply(int position, String replyId, String once) {
        if (!requireFreshState()) return;
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.ignoreReply(replyId, once)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<IgnoreResultInfo>(mView) {
                    @Override
                    public void onConsume(IgnoreResultInfo result) {
                        invalidateCurrentTopicCache();
                        mView.afterIgnoreReply(position);
                    }
                });
    }

    @Override
    public boolean replyTopic(String topicId, Map<String, String> replyMap) {
        if (!requireFreshState()) return false;
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return false;
        mApis.replyTopic(topicId, replyMap)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>(mView) {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        invalidateCurrentTopicCache();
                        mView.afterReplyTopic(topicInfo);
                    }
                });
        return true;
    }

    @Override
    public void reportTopic() {
        if (!requireFreshState()) return;
        if (mTopicInfo == null) {
            Voast.show("页面内容尚未加载完成");
            return;
        }
        String reportUrl = mTopicInfo.reportUrl();
        mApis.requestByUrl(reportUrl)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<DailyInfo>() {
                    @Override
                    public void onConsume(DailyInfo dailyInfo) {
                        invalidateCurrentTopicCache();
                        mView.afterReportTopic(dailyInfo.isValid());
                    }
                });
    }

    @Override
    public void fadeTopic() {
        if (!requireFreshState()) return;
        if (mTopicInfo == null) {
            Voast.show("页面内容尚未加载完成");
            return;
        }
        String fadeUrl = mTopicInfo.fadeUrl();
        mApis.fadeTopic(fadeUrl)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>() {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        invalidateCurrentTopicCache();
                        mView.afterFadeTopic(topicInfo.isValid());
                    }
                });
    }

    @Override
    public void stickyTopic() {
        if (!requireFreshState()) return;
        if (mTopicInfo == null) {
            Voast.show("页面内容尚未加载完成");
            return;
        }
        String stickyStr = mTopicInfo.stickyStr();
        mApis.stickyTopic(stickyStr)
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>() {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        invalidateCurrentTopicCache();
                        mView.afterStickyTopic(topicInfo.isValid());
                    }
                });
    }

    private void invalidateCurrentTopicCache() {
        String topicId = mView.getTopicId();
        if (topicId != null) {
            TopicCache.invalidateTopic(mView.getContext(), topicId);
        }
    }

}
