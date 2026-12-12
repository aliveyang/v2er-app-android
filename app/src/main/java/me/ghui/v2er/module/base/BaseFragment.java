package me.ghui.v2er.module.base;


import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.CallSuper;
import androidx.annotation.LayoutRes;
import androidx.annotation.Nullable;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.trello.rxlifecycle3.LifecycleTransformer;

import javax.inject.Inject;

import io.reactivex.ObservableTransformer;
import me.ghui.v2er.R;
import me.ghui.v2er.general.App;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.bus.Bus;
import me.ghui.v2er.injector.component.AppComponent;
import me.ghui.v2er.module.login.LoginActivity;
import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.RxUtils;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.util.Voast;
import me.ghui.v2er.widget.LoadMoreRecyclerView;

/**
 * Created by ghui on 05/03/2017.
 */

public abstract class BaseFragment<T extends BaseContract.IPresenter> extends RxFragment implements BaseContract.IView, IBindToLife {

    protected FrameLayout mRootView;
    protected View mContentRoot;
    @Inject
    protected T mPresenter;
    protected Activity mActivity;
    private boolean mHasAutoLoaded = false;
    private boolean isPageShow;
    private boolean mForceLoad;
    private LoadingController mLoadingController;
    private StateViewDelegate mStateViewDelegate;
    private ErrorUiDelegate mErrorUiDelegate;
    private final Handler mUiHandler = new Handler(Looper.getMainLooper());

    /**
     * if you want to support ptr, then attach a PtrHandler to it
     *
     * @return PtrHandler
     */
    protected SwipeRefreshLayout.OnRefreshListener attachOnRefreshListener() {
        return null;
    }

    /**
     * bind a layout resID to the content of this page
     *
     * @return
     */
    @LayoutRes
    protected abstract int attachLayoutRes();

    /**
     * init Dagger2 injector
     */
    protected abstract void startInject();

    /**
     * init views in this page
     */
    protected abstract void init();

    /**
     * Bind child views through generated ViewBinding classes.
     */
    protected void bindViews() {
    }


    @Nullable
    @Override
    @CallSuper
    public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        onCreateRootView(inflater, container);
        mStateViewDelegate = new StateViewDelegate(attachStateViewHost());
        mLoadingController = new LoadingController(new LoadingController.Host() {
            @Override
            public ViewGroup root() {
                return mRootView;
            }

            @Override
            public SwipeRefreshLayout ptrLayout() {
                return getPtrLayout();
            }

            @Override
            public View createLoadingView() {
                return onCreateLoadingView();
            }

            @Override
            public void onLoadingViewCreated(View view) {
                BaseFragment.this.onLoadingViewCreated(view);
            }
        });
        mErrorUiDelegate = new ErrorUiDelegate(new ErrorUiDelegate.Host() {
            @Override
            public android.content.Context getContext() {
                return BaseFragment.this.getContext();
            }

            @Override
            public Activity getActivity() {
                return mActivity;
            }

            @Override
            public void toast(String message) {
                BaseFragment.this.toast(message);
            }

            @Override
            public void hideLoading() {
                BaseFragment.this.hideLoading();
            }

            @Override
            public void showErrorState(String message, Runnable retryAction) {
                BaseFragment.this.showErrorState(message, retryAction);
            }

            @Override
            public void retry() {
                if (mPresenter != null) {
                    mPresenter.start();
                }
            }

            @Override
            public boolean hasContent() {
                return BaseFragment.this.hasContent();
            }

            @Override
            public boolean supportShareElement() {
                return BaseFragment.this.supportShareElement();
            }

            @Override
            public void startPostponedTransition() {
                BaseFragment.this.startPostponedEnterTransition();
            }

            @Override
            public void onLoginExpired(String message) {
                handleNotLoginError(0, message);
            }
        });
        bindViews();
        startInject();
        if (supportShareElement()) {
            postponeEnterTransition();
        }
        if (showLoadingOnCreateView()) {
            showLoading();
        }
        init();
        ViewGroup parent = (ViewGroup) mRootView.getParent();
        if (parent != null) {
            parent.removeView(mRootView);
        }
        return mRootView;
    }

    protected boolean showLoadingOnCreateView() {
        return true;
    }


    protected boolean supportShareElement() {
        return false;
    }

    @CallSuper
    @Override
    public void onViewCreated(View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (isPageShow || mForceLoad) {
            L.d("lazyLoad in onViewCreated");
            mForceLoad = false;
            lazyLoad();
        }
    }

    @Override
    public void onAttach(Activity activity) {
        super.onAttach(activity);
        mActivity = activity;
    }

    @Override
    public void onDetach() {
        super.onDetach();
        mActivity = null;
    }

    @Override
    public void onDestroyView() {
        if (mLoadingController != null) {
            mLoadingController.clear();
        }
        mUiHandler.removeCallbacksAndMessages(null);
        mHasAutoLoaded = false;
        super.onDestroyView();
        mRootView = null;
        mContentRoot = null;
        mLoadingController = null;
        mStateViewDelegate = null;
        mErrorUiDelegate = null;
    }

    @Override
    public void onStart() {
        super.onStart();
        Bus.registerIfNeeded(this);
        if (this instanceof IBackable && getActivity() instanceof IBackHandler) {
            IBackHandler handler = (IBackHandler) getActivity();
            handler.handleBackable((IBackable) this);
        }
    }

    @Override
    public void onStop() {
        super.onStop();
        Bus.unregisterIfNeeded(this);
        if (this instanceof IBackable && getActivity() instanceof IBackHandler) {
            IBackHandler handler = (IBackHandler) getActivity();
            handler.popBackable((IBackable) this);
        }
    }

    protected View onCreateRootView(LayoutInflater inflater, ViewGroup container) {
        L.d("onCreateRootView");
        if (mRootView == null) {
            View contentView;
            if (attachOnRefreshListener() != null) {
                SwipeRefreshLayout refreshLayout = (SwipeRefreshLayout) LayoutInflater.from(getContext())
                        .inflate(R.layout.swipe_refresh, container, false);
                View content = inflater.inflate(attachLayoutRes(), refreshLayout, false);
                refreshLayout.addView(content);
                refreshLayout.setOnRefreshListener(attachOnRefreshListener());
                mContentRoot = content;
                contentView = refreshLayout;
            } else {
                contentView = inflater.inflate(attachLayoutRes(), container, false);
                mContentRoot = contentView;
            }
            mRootView = new FrameLayout(getActivity());
            mRootView.setId(R.id.frag_root_view_framelayout);
            mRootView.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mRootView.addView(contentView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        return mRootView;
    }

    @Nullable
    protected SwipeRefreshLayout getPtrLayout() {
        if (mRootView == null) {
            return null;
        }
        if (attachOnRefreshListener() != null) {
            return (SwipeRefreshLayout) mRootView.findViewById(R.id.frag_ptr_layout);
        } else return null;
    }

    @Override
    public void onActivityCreated(@Nullable Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        L.i("onActivityCreated." + this.getClass().getSimpleName());
    }


    /**
     * fetch data from server to views in this page
     * , default auto load
     */
    protected void lazyLoad() {
        if (getPtrLayout() != null && !mHasAutoLoaded) {
//            getPtrLayout().autoRefresh();
            mPresenter.start();
            mHasAutoLoaded = true;
        }
    }

    protected void showEmptyState(String message) {
        if (mStateViewDelegate != null) {
            mStateViewDelegate.showEmpty("暂无内容", message);
        }
    }

    protected void showErrorState(String message, Runnable retryAction) {
        if (mStateViewDelegate != null) {
            mStateViewDelegate.showError(message, retryAction);
        }
    }

    protected void hideStateView() {
        if (mStateViewDelegate != null) {
            mStateViewDelegate.hide();
        }
    }

    protected ViewGroup attachStateViewHost() {
        return mRootView;
    }

    protected boolean hasContent() {
        if (mContentRoot == null) {
            return false;
        }
        androidx.recyclerview.widget.RecyclerView recyclerView =
                mContentRoot.findViewById(R.id.base_recyclerview);
        if (recyclerView == null) {
            return false;
        }
        androidx.recyclerview.widget.RecyclerView.Adapter<?> adapter =
                recyclerView.getAdapter();
        if (adapter instanceof LoadMoreRecyclerView.Adapter) {
            return ((LoadMoreRecyclerView.Adapter<?>) adapter).getContentItemCount() > 0;
        }
        return adapter != null && adapter.getItemCount() > 0;
    }

    public void loadWhenReady() {
        if (mRootView != null) {
            lazyLoad();
        } else {
            mForceLoad = true;
        }
    }

    @CallSuper
    @Override
    public void setUserVisibleHint(boolean isVisibleToUser) {
        super.setUserVisibleHint(isVisibleToUser);
        if (isVisibleToUser) {
            isPageShow = true;
            onFragmentShow();
        } else {
            isPageShow = false;
            onFragmentHide();
        }
    }

    protected void onFragmentShow() {
        if (mRootView != null) {
            L.d("lazyLoad in onFragmentShow");
            lazyLoad();
        }
    }

    protected void onFragmentHide() {

    }

    protected AppComponent getAppComponent() {
        return App.get().getAppComponent();
    }

    @Override
    public void delay(long millisecond, Runnable runnable) {
        mUiHandler.postDelayed(runnable, millisecond);
    }

    protected void post(Runnable runnable) {
        delay(0, runnable);
    }


    protected View onCreateLoadingView() {
        View loadingView = LayoutInflater.from(getActivity())
                .inflate(R.layout.base_loading_view, mRootView, false);
        mRootView.addView(loadingView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        loadingView.bringToFront();
        return loadingView;
    }

    protected void onLoadingViewCreated(View loadingView) {

    }

    @Override
    public void showLoading() {
        if (mLoadingController != null) {
            mLoadingController.show();
        }
    }

    @Override
    public void hideLoading() {
        if (mLoadingController != null) {
            mLoadingController.hide();
        }
    }

    @Override
    public <K> LifecycleTransformer<K> bindToLife() {
        return bindToLifecycle();
    }

    @Override
    public <K> ObservableTransformer<K, K> rx() {
        return RxUtils.rxFragment(this, this);
    }

    @Override
    public <K> ObservableTransformer<K, K> rx(int page) {
        return this.rx(page == 1 ? this : null);
    }

    @Override
    public <K> ObservableTransformer<K, K> rx(IViewLoading viewLoading) {
        return RxUtils.rxFragment(this, viewLoading);
    }

    @Override
    public void handleError(GeneralError generalError) {
        if (mErrorUiDelegate != null) {
            mErrorUiDelegate.handle(generalError);
        }
    }

    protected void handleNotLoginError(int errCode, String errorMsg) {
        toast(errorMsg);
        UserUtils.clearLogin();
        Navigator.from(getContext())
                .to(LoginActivity.class).start();
    }

    @Override
    public void toast(String msg) {
        Voast.show(msg);
    }

    public void toast(String msg, boolean isToastLong) {
        Voast.show(msg, isToastLong);
    }

}
