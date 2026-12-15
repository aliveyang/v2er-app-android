package me.ghui.v2er.module.home;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;

import java.util.Arrays;
import java.util.List;

import me.ghui.v2er.R;
import me.ghui.v2er.adapter.base.CommonAdapter;
import me.ghui.v2er.adapter.base.MultiItemTypeAdapter;
import me.ghui.v2er.adapter.base.ViewHolder;
import me.ghui.v2er.util.FontSizeUtil;
import me.ghui.v2er.util.Theme;
import me.ghui.v2er.widget.BaseRecyclerView;

public class XnaSubTabMenu implements MultiItemTypeAdapter.OnItemClickListener {

    private static final List<TabInfo> TABS = Arrays.asList(
            new TabInfo("VXNA", XnaTabFragment.SUB_TAB_XNA),
            new TabInfo("节点", XnaTabFragment.SUB_TAB_NODES));

    private final Context mContext;
    private final ViewGroup mContainer;
    private final TextView mTabView;
    private final ImageView mTabArrowView;
    private ViewGroup mTabsWrapper;
    private BaseRecyclerView mTabsRecyclerView;
    private OnSubTabSelectedListener mListener;
    private Runnable mOnVisibilityChanged;

    public XnaSubTabMenu(ViewGroup container, TextView tabView, ImageView tabArrowView) {
        mContext = container.getContext();
        mContainer = container;
        mTabView = tabView;
        mTabArrowView = tabArrowView;
    }

    public void setOnSubTabSelectedListener(OnSubTabSelectedListener listener) {
        mListener = listener;
    }

    public void setOnVisibilityChangedListener(Runnable listener) {
        mOnVisibilityChanged = listener;
    }

    public boolean isShowing() {
        return mTabsWrapper != null && mTabsWrapper.getVisibility() == View.VISIBLE;
    }

    public void toggle() {
        if (isShowing()) {
            hide();
        } else {
            show();
        }
    }

    public void show() {
        if (mTabsWrapper == null) {
            initView();
        }
        updateArrow(true);
        mTabsWrapper.startAnimation(AnimationUtils.loadAnimation(mContext, R.anim.fadein));
        mTabsWrapper.setVisibility(View.VISIBLE);
        mTabsRecyclerView.startAnimation(AnimationUtils.loadAnimation(mContext,
                R.anim.news_tabs_menu_slide_down));
        mTabsRecyclerView.setVisibility(View.VISIBLE);
        notifyVisibilityChanged();
    }

    public void hide() {
        if (mTabsWrapper == null) return;
        updateArrow(false);
        mTabsRecyclerView.startAnimation(AnimationUtils.loadAnimation(mContext,
                R.anim.news_tabs_menu_slide_up));
        Animation fadeout = AnimationUtils.loadAnimation(mContext, R.anim.fadeout);
        fadeout.setStartOffset(50);
        mTabsWrapper.startAnimation(fadeout);
        mTabsRecyclerView.setVisibility(View.GONE);
        mTabsWrapper.setVisibility(View.GONE);
        notifyVisibilityChanged();
    }

    private void initView() {
        mTabsWrapper = (ViewGroup) LayoutInflater.from(mContext)
                .inflate(R.layout.home_filter_menu, mContainer, false);
        mContainer.addView(mTabsWrapper);
        mTabsWrapper.setOnClickListener(v -> hide());
        mTabsRecyclerView = mTabsWrapper.findViewById(R.id.tabs_recyclerview);
        mTabsRecyclerView.setLayoutManager(new GridLayoutManager(mContext, 2));
        CommonAdapter<TabInfo> adapter = new CommonAdapter<TabInfo>(
                mContext, R.layout.tab_info_item) {
            @Override
            protected void convert(ViewHolder holder, TabInfo tabInfo, int position) {
                TextView titleTv = holder.getTextView(R.id.tab_title_tv);
                titleTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, FontSizeUtil.getTitleSize());
                titleTv.setText(tabInfo.title);
            }
        };
        adapter.setData(TABS);
        mTabsRecyclerView.setAdapter(adapter);
        adapter.setOnItemClickListener(this);
    }

    @Override
    public void onItemClick(View view, ViewHolder holder, int position) {
        TabInfo tabInfo = TABS.get(position);
        mTabView.setText(tabInfo.title);
        hide();
        if (mListener != null) {
            mListener.onSubTabSelected(tabInfo.value);
        }
    }

    private void updateArrow(boolean expanded) {
        if (mTabArrowView == null) return;
        mTabArrowView.setImageResource(
                expanded ? R.drawable.vector_triangle_up : R.drawable.vector_triangle_down);
        mTabArrowView.setColorFilter(Theme.getColor(
                R.attr.tablayout_selected_color, mContext));
    }

    private void notifyVisibilityChanged() {
        if (mOnVisibilityChanged != null) {
            mOnVisibilityChanged.run();
        }
    }

    public interface OnSubTabSelectedListener {
        void onSubTabSelected(String value);
    }
}
