package me.ghui.v2er.module.topic;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import me.ghui.v2er.util.Check;
import me.ghui.v2er.R;
import me.ghui.v2er.adapter.base.ItemViewDelegate;
import me.ghui.v2er.adapter.base.ViewHolder;
import me.ghui.v2er.network.bean.TopicInfo;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.ScaleUtils;

/**
 * Created by ghui on 09/05/2017.
 * 主题内容的Item
 */

public class TopicContentItemDelegate extends ItemViewDelegate<TopicInfo.Item> {

    private FrameLayout mWebviewContainer;
    private HtmlView mHtmlView;
    private String mLastContent;

    public TopicContentItemDelegate(Context context) {
        super(context);
        L.e("TopicContentItemDelegate init------");
    }

    public void destroy() {
        if (mHtmlView != null) {
            mHtmlView.destroyView();
            mHtmlView = null;
        }
        mWebviewContainer = null;
        mLastContent = null;
    }

    @Override
    public int getItemViewLayoutId() {
        // 加载中的占位图
        return R.layout.topic_content_webview_item;
    }

    @Override
    public boolean isForViewType(TopicInfo.Item item, int position) {
        return item != null && item.isContentItem();
    }

    @Override
    public void convert(ViewHolder holder, TopicInfo.Item item, int position) {
        L.e("------------convert------");
        HtmlView.OnHtmlRenderListener renderListener = (HtmlView.OnHtmlRenderListener) mContext;
        TopicInfo.ContentInfo contentInfo = (TopicInfo.ContentInfo) item;
        FrameLayout container = holder.getView(R.id.htmlview_container);
        if (mWebviewContainer != container) {
            mWebviewContainer = container;
            mWebviewContainer.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            mWebviewContainer.setMinimumHeight(ScaleUtils.getScreenContentH());
            mHtmlView = null;
            mLastContent = null;
        }
        ensureHtmlView(renderListener);
        String content = contentInfo.getFormattedHtml();
        if (Check.notEmpty(content)) {
            mWebviewContainer.setVisibility(View.VISIBLE);
            boolean isContentChanged = !content.equals(mLastContent);
            L.e("----load content----");
            if (isContentChanged) {
                L.e("----content changed----");
                mWebviewContainer.setMinimumHeight(ScaleUtils.getScreenContentH());
                mHtmlView.loadContentView(content);
                mLastContent = content;
            } else {
                mWebviewContainer.setMinimumHeight(0);
                renderListener.onRenderCompleted();
            }
        } else {
            mWebviewContainer.setMinimumHeight(0);
            renderListener.onRenderCompleted();
            mWebviewContainer.setVisibility(View.GONE);
        }
    }

    private void ensureHtmlView(HtmlView.OnHtmlRenderListener renderListener) {
        HtmlView current = mWebviewContainer.findViewById(R.id.topic_htmlview);
        if (current != null && current.isDestroyed()) {
            mWebviewContainer.removeView(current);
            current = null;
        }
        if (current == null) {
            current = new HtmlView(mContext);
            current.setId(R.id.topic_htmlview);
            mWebviewContainer.addView(current, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            mHtmlView = current;
            mHtmlView.setOnHtmlRenderListener(renderListener);
            mLastContent = null;
        } else if (current != mHtmlView || mHtmlView == null) {
            mHtmlView = current;
            mHtmlView.setOnHtmlRenderListener(renderListener);
        }
    }

}
