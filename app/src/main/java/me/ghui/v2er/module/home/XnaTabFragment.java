package me.ghui.v2er.module.home;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import me.ghui.v2er.R;
import me.ghui.v2er.general.Pref;
import me.ghui.v2er.module.base.BaseFragment;
import me.ghui.v2er.network.bean.NodesNavInfoWrapper;
import me.ghui.v2er.network.bean.XnaInfo;
import me.ghui.v2er.util.Utils;

public class XnaTabFragment extends Fragment {

    public static final String SUB_TAB_XNA = "xna";
    public static final String SUB_TAB_NODES = "nodes";

    private static final String KEY_DATA = Utils.KEY("xna_tab_data");
    private static final String KEY_SELECTED = Utils.KEY("xna_sub_tab");

    private String mSelected = SUB_TAB_XNA;

    public static XnaTabFragment newInstance(BaseHomeFragment.RestoreData restoreData) {
        Bundle args = new Bundle();
        if (restoreData != null) {
            args.putSerializable(KEY_DATA, restoreData);
        }
        XnaTabFragment fragment = new XnaTabFragment();
        fragment.setArguments(args);
        return fragment;
    }

    private static String getSavedValue() {
        return SUB_TAB_NODES.equals(Pref.read(KEY_SELECTED)) ? SUB_TAB_NODES : SUB_TAB_XNA;
    }

    public static String getSavedTitle() {
        return SUB_TAB_NODES.equals(getSavedValue()) ? "节点" : "VXNA";
    }

    public BaseHomeFragment.RestoreData getRestoreData() {
        Fragment fragment = getChildFragmentManager()
                .findFragmentById(R.id.xna_tab_container);
        if (fragment instanceof XnaFragment) {
            return ((XnaFragment) fragment).getRestoreData();
        }
        if (fragment instanceof NodesNavFragment) {
            return ((NodesNavFragment) fragment).getRestoreData();
        }
        return null;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.xna_tab_layout, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        BaseHomeFragment.RestoreData restoreData = getArguments() == null ? null
                : (BaseHomeFragment.RestoreData) getArguments().getSerializable(KEY_DATA);
        mSelected = getSavedValue();
        showFragment(mSelected, restoreData);
        notifyHost(mSelected);
    }

    public void selectSubTab(String value) {
        String selected = SUB_TAB_NODES.equals(value) ? SUB_TAB_NODES : SUB_TAB_XNA;
        if (selected.equals(mSelected)
                && getChildFragmentManager().findFragmentById(R.id.xna_tab_container) != null) {
            return;
        }
        mSelected = selected;
        Pref.save(KEY_SELECTED, selected);
        showFragment(selected, null);
        notifyHost(selected);
    }

    private void showFragment(String value, BaseHomeFragment.RestoreData restoreData) {
        Fragment fragment;
        if (SUB_TAB_NODES.equals(value)) {
            BaseHomeFragment.RestoreData data =
                    restoreData != null && restoreData.info instanceof NodesNavInfoWrapper
                            ? restoreData : null;
            fragment = NodesNavFragment.newInstance(data);
        } else {
            BaseHomeFragment.RestoreData data =
                    restoreData != null && restoreData.info instanceof XnaInfo
                            ? restoreData : null;
            fragment = XnaFragment.newInstance(data);
        }
        if (fragment instanceof BaseFragment) {
            ((BaseFragment<?>) fragment).loadWhenReady();
        }
        getChildFragmentManager().beginTransaction()
                .replace(R.id.xna_tab_container, fragment)
                .commitAllowingStateLoss();
    }

    private void notifyHost(String value) {
        Context context = getContext();
        if (context instanceof Host) {
            ((Host) context).onXnaSubTabChanged(value);
        }
    }

    public interface Host {
        void onXnaSubTabChanged(String value);
    }
}
