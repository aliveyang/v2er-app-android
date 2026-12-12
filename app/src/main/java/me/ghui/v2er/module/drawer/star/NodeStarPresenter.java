package me.ghui.v2er.module.drawer.star;

import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.bean.NodeStarInfo;
import me.ghui.v2er.util.UserUtils;

/**
 * Created by ghui on 18/05/2017.
 */

public class NodeStarPresenter implements NodeStarContract.IPresenter {

    private NodeStarContract.IView mView;
    private final APIs mApis;

    public NodeStarPresenter(NodeStarContract.IView view, APIs apis) {
        mView = view;
        mApis = apis;
    }

    @Override
    public void start() {
        if (!UserUtils.isLogin()) {
            mView.hideLoading();
            mView.toast("登录后才能查看收藏");
            return;
        }
        mApis
                .nodeStarInfo()
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<NodeStarInfo>(mView) {
                    @Override
                    public void onConsume(NodeStarInfo nodeStarInfo) {
                        mView.fillView(nodeStarInfo);
                    }
                });
    }

}
