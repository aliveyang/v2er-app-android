package me.ghui.v2er.module.home;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import androidx.cardview.widget.CardView;
import androidx.recyclerview.widget.LinearLayoutManager;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewAnimationUtils;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;

import javax.inject.Inject;

import me.ghui.v2er.module.topic.TopicActivity;
import me.ghui.v2er.network.bean.SoV2EXSearchResultInfo;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.util.Theme;
import me.ghui.v2er.R;
import me.ghui.v2er.databinding.FragSearchLayoutBinding;
import me.ghui.v2er.adapter.base.MultiItemTypeAdapter;
import me.ghui.v2er.adapter.base.CommonAdapter;
import me.ghui.v2er.adapter.base.ViewHolder;
import me.ghui.v2er.injector.component.DaggerSearchComponent;
import me.ghui.v2er.injector.module.SearchModule;
import me.ghui.v2er.module.base.BaseFragment;
import me.ghui.v2er.module.base.IBackable;
import me.ghui.v2er.util.DarkModelUtils;
import me.ghui.v2er.util.AppUtils;
import me.ghui.v2er.util.IntentUtils;
import me.ghui.v2er.widget.BaseRecyclerView;
import me.ghui.v2er.widget.LoadMoreRecyclerView;

/**
 * Created by ghui on 02/06/2017.
 */

public class SearchFragment extends BaseFragment<SearchContract.IPresenter> implements SearchContract.IView,
        LoadMoreRecyclerView.OnLoadMoreListener, MultiItemTypeAdapter.OnItemClickListener, IBackable {

    LoadMoreRecyclerView mResultRecyV;
    ImageView mSearchIcon;
    ImageView mClearBtn;
    EditText mSearchEt;
    BaseRecyclerView mSearchHistoryRecyV;
    TextView mClearHistoryTv;
    CardView mCardView;
    View mSearchRootView;
    private FragSearchLayoutBinding mBinding;

    @Inject
    LoadMoreRecyclerView.Adapter<SoV2EXSearchResultInfo.Hit> mResultAdapter;
    private CommonAdapter<String> mHistoryAdapter;

    private static final int SEARCH_ENGINE_SOV2EX = 0;
    private static final int SEARCH_ENGINE_GOOGLE = 1;
    private int mCurrentSearchEngine = SEARCH_ENGINE_GOOGLE;

    public static SearchFragment newInstance() {
        Bundle args = new Bundle();
        SearchFragment fragment = new SearchFragment();
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.frag_search_layout;
    }

    @Override
    protected void bindViews() {
        mBinding = FragSearchLayoutBinding.bind(mContentRoot);
        mResultRecyV = mContentRoot.findViewById(R.id.base_recyclerview);
        mSearchIcon = mBinding.imageSearchIcon;
        mClearBtn = mBinding.clearSearchImg;
        mSearchEt = mBinding.searchEditText;
        mSearchHistoryRecyV = mBinding.searchHistoryRecyclerview;
        mClearHistoryTv = mBinding.searchHistoryClear;
        mCardView = mBinding.searchCardview;
        mSearchRootView = mBinding.searchRootview;
        mSearchIcon.setOnClickListener(v -> onSearchEngineClicked());
        mClearBtn.setOnClickListener(v -> onClearClicked());
        mSearchRootView.setOnClickListener(v -> onBackgroundClicked());
        mClearHistoryTv.setOnClickListener(v -> {
            SearchHistoryStore.clear(getContext());
            updateSearchHistory();
        });
    }

    @Override
    protected ViewGroup attachStateViewHost() {
        return mContentRoot.findViewById(R.id.search_state_host);
    }

    @Override
    protected void startInject() {
        DaggerSearchComponent.builder()
                .appComponent(getAppComponent())
                .searchModule(new SearchModule(this))
                .build().inject(this);
    }

    @Override
    protected boolean showLoadingOnCreateView() {
        return false;
    }

    @Override
    protected void init() {
        mCardView.setCardBackgroundColor(Theme.getColor(R.attr.dialog_bg_color, getContext()));
        mResultRecyV.addDivider(DarkModelUtils.isDarkMode() ? 0XFF000000 : 0XFFF5F5F5, 6);
        mResultRecyV.setLayoutManager(new LinearLayoutManager(getContext()));
        mResultRecyV.setAdapter(mResultAdapter);
        mResultRecyV.setOnLoadMoreListener(this);
        mResultAdapter.setOnItemClickListener(this);
        setupSearchHistory();
        
        updateSearchEngineUi();

        mSearchEt.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch();
                return true;
            }
            return false;
        });
        mSearchEt.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateSearchHistory();
            }
        });
    }

    private void performSearch() {
        String query = getQueryStr();
        if (Check.isEmpty(query)) {
            return;
        }
        SearchHistoryStore.add(getContext(), query);
        if (mCurrentSearchEngine == SEARCH_ENGINE_GOOGLE) {
            IntentUtils.openInChrome(buildGoogleSearchUrl(query), getContext());
        } else {
            mResultRecyV.getLayoutManager().scrollToPosition(0);
            mPresenter.start();
        }
        AppUtils.toggleKeyboard(false, mSearchEt);
        mSearchEt.clearFocus();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (mCardView.getVisibility() != View.VISIBLE) {
            post(() -> animateSearchbar(true));
        }
    }

    @Override
    public void onDestroyView() {
        mCardView.setVisibility(View.GONE);
        mResultRecyV.setVisibility(View.GONE);
        super.onDestroyView();
    }

    void onSearchEngineClicked() {
        toggleSearchEngine();
    }

    private void toggleSearchEngine() {
        if (mCurrentSearchEngine == SEARCH_ENGINE_SOV2EX) {
            mCurrentSearchEngine = SEARCH_ENGINE_GOOGLE;
        } else {
            mCurrentSearchEngine = SEARCH_ENGINE_SOV2EX;
        }
        updateSearchEngineUi();
    }

    private void updateSearchEngineUi() {
        if (mCurrentSearchEngine == SEARCH_ENGINE_GOOGLE) {
            mSearchIcon.setImageResource(R.drawable.ic_google_search);
            mSearchIcon.setColorFilter(null);
            mSearchEt.setHint("Powered by Google");
            mResultRecyV.setVisibility(View.GONE);
            hideStateView();
        } else {
            mSearchIcon.setImageResource(R.drawable.ic_sov2ex);
            mSearchIcon.setColorFilter(Theme.getColor(R.attr.icon_tint_color, getContext()));
            mSearchEt.setHint("Powered by sov2ex");
        }
    }

    private String buildGoogleSearchUrl(String query) {
        return new Uri.Builder()
                .scheme("https")
                .authority("www.google.com")
                .path("search")
                .appendQueryParameter("q", "site:v2ex.com/t " + query)
                .build()
                .toString();
    }

    void onClearClicked() {
        if (Check.isEmpty(getQueryStr())) {
            animateSearchbar(false);
        } else {
            mSearchEt.setText(null);
        }
    }

    void onBackgroundClicked() {
        animateSearchbar(false);
    }

    @Override
    public void onBackPressed() {
        if (mCardView.getVisibility() == View.VISIBLE) {
            animateSearchbar(false);
        }
    }

    private void animateSearchbar(boolean enter) {
        Animator animator;
        if (enter) {
            animator = ViewAnimationUtils.createCircularReveal(mCardView,
                    mCardView.getWidth() - mClearBtn.getWidth() / 2,
                    mClearBtn.getWidth() / 2,
                    0, mCardView.getWidth());
            mCardView.setVisibility(View.VISIBLE);
            animator.setDuration(350);
            animator.addListener(new AnimatorListenerAdapter() {

                @Override
                public void onAnimationStart(Animator animation) {
                    AppUtils.toggleKeyboard(true, mSearchEt);
                }
            });
            if (mSearchRootView.isAttachedToWindow()) {
                mSearchRootView.animate().alpha(1f).start();
            }
            updateSearchHistory();
        } else {
            animator = ViewAnimationUtils.createCircularReveal(mCardView,
                    mCardView.getWidth() - mClearBtn.getWidth() / 2,
                    mClearBtn.getWidth() / 2,
                    mCardView.getWidth(), 0);
            animator.setDuration(250);
            animator.addListener(new AnimatorListenerAdapter() {

                @Override
                public void onAnimationStart(Animator animation) {
                    AppUtils.toggleKeyboard(false, mSearchEt);
                }

                @Override
                public void onAnimationEnd(Animator animation) {
                    try {
                        mCardView.setVisibility(View.GONE);
                        getActivity().getSupportFragmentManager().popBackStack();
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            });
            mSearchRootView.animate().setDuration(300).alpha(0f).start();
            hideSearchHistory();
        }
        animator.start();
    }

    private void setupSearchHistory() {
        mSearchHistoryRecyV.setLayoutManager(new LinearLayoutManager(getContext()));
        mHistoryAdapter = new CommonAdapter<String>(getContext(), R.layout.item_search_history) {
            @Override
            protected void convert(ViewHolder holder, String query, int position) {
                holder.setText(R.id.search_history_text, query);
                holder.getConvertView().setOnClickListener(v -> {
                    mSearchEt.setText(query);
                    mSearchEt.setSelection(query.length());
                    performSearch();
                });
                holder.getConvertView().setOnLongClickListener(v -> {
                    SearchHistoryStore.remove(getContext(), query);
                    updateSearchHistory();
                    return true;
                });
            }
        };
        mSearchHistoryRecyV.setAdapter(mHistoryAdapter);
    }

    private void updateSearchHistory() {
        if (mSearchHistoryRecyV == null || mHistoryAdapter == null || mSearchEt == null) {
            return;
        }
        if (mSearchEt.getText().length() > 0 || mCardView.getVisibility() != View.VISIBLE) {
            hideSearchHistory();
            return;
        }
        List<String> history = SearchHistoryStore.get(getContext());
        mHistoryAdapter.setData(history);
        mSearchHistoryRecyV.setVisibility(history.isEmpty() ? View.GONE : View.VISIBLE);
        mClearHistoryTv.setVisibility(history.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void hideSearchHistory() {
        if (mSearchHistoryRecyV != null) {
            mSearchHistoryRecyV.setVisibility(View.GONE);
        }
        if (mClearHistoryTv != null) {
            mClearHistoryTv.setVisibility(View.GONE);
        }
    }

    @Override
    public void onLoadMore(int willLoadPage) {
        mPresenter.search(getQueryStr(), willLoadPage);
    }

    @Override
    public String getQueryStr() {
        return mSearchEt.getText().toString().trim();
    }

    @Override
    public void fillView(SoV2EXSearchResultInfo resultInfo, boolean isLoadMore) {
        if (resultInfo == null) {
            mResultAdapter.setData(null);
            mResultRecyV.setVisibility(View.GONE);
            showEmptyState("没有找到相关结果");
            return;
        }
        mResultRecyV.setVisibility(View.VISIBLE);
        mResultAdapter.setData(resultInfo.getHits(), isLoadMore);
        if (resultInfo.getHits() == null || resultInfo.getHits().isEmpty()) {
            showEmptyState("没有找到相关结果");
        } else {
            hideStateView();
        }
        mResultRecyV.setHasMore(resultInfo.getTotal());
    }

    @Override
    public void onItemClick(View view, ViewHolder holder, int position) {
        TopicActivity.openById(mResultAdapter.getItem(position).getSource().getId(),
                getContext(), null, null);
    }


}
