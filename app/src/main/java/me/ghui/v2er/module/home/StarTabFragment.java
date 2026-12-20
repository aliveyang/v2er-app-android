package me.ghui.v2er.module.home;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.io.Serializable;

import me.ghui.v2er.R;
import me.ghui.v2er.general.Pref;
import me.ghui.v2er.module.base.BaseFragment;
import me.ghui.v2er.module.drawer.star.NodeStarFragment;
import me.ghui.v2er.module.drawer.star.TopicStarFragment;
import me.ghui.v2er.util.Utils;

public class StarTabFragment extends Fragment {

    public static final String SUB_TAB_TOPICS = "topics";
    public static final String SUB_TAB_NODES = "nodes";

    private static final String KEY_DATA = Utils.KEY("star_tab_data");
    private static final String KEY_SELECTED = Utils.KEY("star_sub_tab");

    private String mSelected = SUB_TAB_TOPICS;
    private boolean mIsVisibleToUser;

    public static StarTabFragment newInstance(Serializable restoreData) {
        Bundle args = new Bundle();
        if (restoreData != null) {
            args.putSerializable(KEY_DATA, restoreData);
        }
        StarTabFragment fragment = new StarTabFragment();
        fragment.setArguments(args);
        return fragment;
    }

    private static String getSavedValue() {
        return SUB_TAB_NODES.equals(Pref.read(KEY_SELECTED)) ? SUB_TAB_NODES : SUB_TAB_TOPICS;
    }

    public Serializable getRestoreData() {
        Fragment fragment = getChildFragmentManager()
                .findFragmentById(R.id.star_tab_container);
        if (fragment instanceof TopicStarFragment) {
            return ((TopicStarFragment) fragment).getRestoreData();
        }
        if (fragment instanceof NodeStarFragment) {
            return ((NodeStarFragment) fragment).getRestoreData();
        }
        return null;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.star_tab_layout, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Serializable restoreData = getArguments() == null ? null
                : getArguments().getSerializable(KEY_DATA);
        mSelected = getSavedValue();
        Fragment restoredFragment = getChildFragmentManager()
                .findFragmentById(R.id.star_tab_container);
        if (isFragmentForSelection(restoredFragment, mSelected)) {
            if (mIsVisibleToUser) {
                loadCurrentSubTab();
            }
            return;
        }
        showFragment(mSelected, restoreData, mIsVisibleToUser);
    }

    @Override
    public void setUserVisibleHint(boolean isVisibleToUser) {
        super.setUserVisibleHint(isVisibleToUser);
        mIsVisibleToUser = isVisibleToUser;
        if (isVisibleToUser) {
            loadCurrentSubTab();
        }
    }

    public void selectSubTab(String value) {
        String selected = SUB_TAB_NODES.equals(value) ? SUB_TAB_NODES : SUB_TAB_TOPICS;
        if (selected.equals(mSelected)
                && getChildFragmentManager().findFragmentById(R.id.star_tab_container) != null) {
            return;
        }
        mSelected = selected;
        Pref.save(KEY_SELECTED, selected);
        showFragment(selected, null, true);
    }

    private void showFragment(String value, Serializable restoreData, boolean load) {
        Fragment fragment;
        if (SUB_TAB_NODES.equals(value)) {
            NodeStarFragment.RestoreData data =
                    restoreData instanceof NodeStarFragment.RestoreData
                            ? (NodeStarFragment.RestoreData) restoreData : null;
            fragment = NodeStarFragment.newInstance(data);
        } else {
            TopicStarFragment.RestoreData data =
                    restoreData instanceof TopicStarFragment.RestoreData
                            ? (TopicStarFragment.RestoreData) restoreData : null;
            fragment = TopicStarFragment.newInstance(data, false);
        }
        if (load && fragment instanceof BaseFragment) {
            ((BaseFragment<?>) fragment).loadWhenReady();
        }
        getChildFragmentManager().beginTransaction()
                .replace(R.id.star_tab_container, fragment)
                .commitAllowingStateLoss();
    }

    private boolean isFragmentForSelection(Fragment fragment, String value) {
        if (SUB_TAB_NODES.equals(value)) {
            return fragment instanceof NodeStarFragment;
        }
        return fragment instanceof TopicStarFragment;
    }

    private void loadCurrentSubTab() {
        Fragment fragment = getChildFragmentManager()
                .findFragmentById(R.id.star_tab_container);
        if (fragment instanceof BaseFragment) {
            ((BaseFragment<?>) fragment).loadWhenReady();
        }
    }
}
