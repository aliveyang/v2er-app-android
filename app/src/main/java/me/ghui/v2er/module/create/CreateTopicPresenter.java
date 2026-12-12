package me.ghui.v2er.module.create;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

import me.ghui.v2er.util.Check;
import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.bean.CreateTopicPageInfo;
import me.ghui.v2er.network.bean.NodesInfo;
import me.ghui.v2er.network.bean.TopicInfo;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.util.Voast;

/**
 * Created by ghui on 05/06/2017.
 */

public class CreateTopicPresenter implements CreateTopicContract.IPresenter {

    private CreateTopicContract.IView mView;
    private final APIs mApis;
    private CreateTopicPageInfo mTopicPageInfo;
    private List<NodesInfo.Node> mNodesInfo;

    @Override
    public void restoreData(CreateTopicPageInfo createTopicPageInfo, NodesInfo nodesInfo) {
        mTopicPageInfo = createTopicPageInfo;
        mNodesInfo = nodesInfo;
    }

    @Override
    public List<NodesInfo.Node> getNodes() {
        return mNodesInfo;
    }

    public CreateTopicPresenter(CreateTopicContract.IView iView, APIs apis) {
        this.mView = iView;
        this.mApis = apis;
    }

    @Override
    public void start() {
        if (UserUtils.notLoginAndProcessToLogin(true, mView.getContext())) {
            return;
        }
        // TODO: 2019-12-29 考虑加个缓存

        mApis
                .nodes()
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<NodesInfo>() {
                    @Override
                    public void onConsume(NodesInfo nodesInfo) {
                        // TODO: 2019-12-28 ugly here
                        mNodesInfo = nodesInfo;
                        mApis.topicCreatePageInfo()
                                .compose(mView.rx(null))
                                .subscribe(new GeneralConsumer<CreateTopicPageInfo>(mView) {
                                    @Override
                                    public void onConsume(CreateTopicPageInfo createTopicPageInfo) {
                                        mTopicPageInfo = createTopicPageInfo;
                                        cleanNodes();
                                        mView.fillView(createTopicPageInfo);
                                    }
                                });
                    }
                });
    }

    private void cleanNodes() {
        if (mTopicPageInfo == null || mNodesInfo == null) {
            return;
        }
        LinkedHashSet<String> hots = mTopicPageInfo.getHotNodeIds();
        if (hots == null) {
            return;
        }
        for (NodesInfo.Node node : mNodesInfo) {
            if (hots.contains(node.id)) {
                node.isHot = true;
            }
        }
        Collections.sort(mNodesInfo);

        // rerange hot nodes
        int i = 0;
        for (String hotId : hots) {
            if (i >= mNodesInfo.size()) {
                break;
            }
            int index1 = findIndex(hotId);
            if (index1 >= 0) {
                if (index1 != i) {
                    Collections.swap(mNodesInfo, index1, i);
                }
                i++;
            }
        }
    }

    private int findIndex(String id) {
        if (id == null) {
            return -1;
        }
        for (int i = 0; i < mNodesInfo.size(); i++) {
            if (id.equals(mNodesInfo.get(i).id)) return i;
        }
        return -1;
    }


    @Override
    public void sendPost(String title, String content, String nodeId) {
        if (mTopicPageInfo == null) {
            Voast.show("页面参数加载中，请稍后...");
            return;
        }
        // replace \n to \n\n
        if (Check.notEmpty(content)) {
            content = content.replaceAll("\n", "\n\n");
        }
        mApis.postTopic(mTopicPageInfo.toPostMap(title, content, nodeId))
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<TopicInfo>(mView) {
                    @Override
                    public void onConsume(TopicInfo topicInfo) {
                        mView.onPostSuccess(topicInfo);
                    }
                });
    }

}
