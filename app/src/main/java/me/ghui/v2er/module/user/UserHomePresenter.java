package me.ghui.v2er.module.user;

import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.bean.SimpleInfo;
import me.ghui.v2er.network.bean.UserPageInfo;
import me.ghui.v2er.util.RefererUtils;
import me.ghui.v2er.util.UserUtils;

/**
 * Created by ghui on 01/06/2017.
 */

public class UserHomePresenter implements UserHomeContract.IPresenter {

    private UserHomeContract.IView mView;
    private final APIs mApis;

    public UserHomePresenter(UserHomeContract.IView view, APIs apis) {
        mView = view;
        mApis = apis;
    }

    @Override
    public void start() {
        mApis.userPageInfo(mView.getUsername())
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<UserPageInfo>(mView) {
                    @Override
                    public void onConsume(UserPageInfo userPageInfo) {
                        mView.fillView(userPageInfo);
                    }
                });
    }

    @Override
    public void blockUser(String url) {
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.blockUser(url)
                .compose(mView.rx(null))
                .subscribe(new GeneralConsumer<SimpleInfo>(mView) {
                    @Override
                    public void onConsume(SimpleInfo simpleInfo) {
                        mView.afterBlockUser(!url.contains("unblock"));
                    }
                });
    }

    @Override
    public void followUser(String userName, String url) {
        if (UserUtils.notLoginAndProcessToLogin(false, mView.getContext())) return;
        mApis.followUser(RefererUtils.userReferer(userName), url)
                .compose(mView.rx(null))
                .subscribe(new GeneralConsumer<UserPageInfo>(mView) {
                    @Override
                    public void onConsume(UserPageInfo userPageInfo) {
                        mView.afterfollowUser(userPageInfo);
                    }
                });
    }
}
