package me.ghui.v2er.module.node;

import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.LoadMoreConsumer;
import me.ghui.v2er.network.bean.NodeInfo;
import me.ghui.v2er.network.bean.NodeTopicInfo;
import me.ghui.v2er.network.bean.SimpleInfo;
import me.ghui.v2er.util.UserUtils;

/**
 * Created by ghui on 27/05/2017.
 */

public class NodeTopicPresenter implements NodeTopicContract.IPresenter {

    private NodeTopicContract.IView mView;
    private final APIs mApis;
    private NodeTopicInfo mTopicInfo;
    private int mPage = 1;

    @Override
    public int getPage() {
        return mPage;
    }

    public NodeTopicPresenter(NodeTopicContract.IView view, APIs apis) {
        mView = view;
        mApis = apis;
    }

    @Override
    public void start() {
        mView.showLoading();
        loadNodeInfo(() -> loadData(mView.initPage()));
    }

    @Override
    public void loadHeader() {
        mView.showLoading();
        loadNodeInfo(null);
    }

    private void loadNodeInfo(Runnable onSuccess) {
        mApis.nodeInfo(mView.nodeName())
                .compose(mView.rx(null))
                .subscribe(new GeneralConsumer<NodeInfo>() {
                    @Override
                    public void onConsume(NodeInfo nodeInfo) {
                        if (nodeInfo.isValid()) {
                            mView.fillHeaderView(nodeInfo);
                        } else {
                            mView.toast("加载节点信息失败");
                        }
                        mView.hideLoading();
                        if (onSuccess != null) {
                            onSuccess.run();
                        }
                    }
                });
    }

    @Override
    public void loadData(int page) {
        mApis.nodesInfo(mView.nodeName(), page)
                .compose(mView.rx(page))
                .subscribe(new LoadMoreConsumer<NodeTopicInfo>(mView,
                        mView::onLoadMoreFailed) {
                    @Override
                    public void onConsume(NodeTopicInfo nodesInfo) {
                        mPage = page;
                        mView.fillListView(nodesInfo, page > 1 && mView.initPage() == 1);
                    }
                });
    }

    @Override
    public void starNode(String url) {
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.starNode(url)
                .compose(mView.rx(null))
                .subscribe(new GeneralConsumer<SimpleInfo>(mView) {
                    @Override
                    public void onConsume(SimpleInfo simpleInfo) {
                        boolean forStar = url.contains("/favorite/");
                        if (forStar) {
                            mView.afterStarNode();
                        } else {
                            mView.afterUnStarNode();
                        }
                    }
                });
    }

    @Override
    public void ignoreNode() {
        mApis.ignoreNode(mView.nodeId(), mTopicInfo.getOnce())
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<NodeTopicInfo>(mView) {
                    @Override
                    public void onConsume(NodeTopicInfo nodeTopicInfo) {
                    }
                });
    }

    @Override
    public void unIgnoreNode() {

    }

}
