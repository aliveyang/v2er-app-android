package me.ghui.v2er.module.base;

import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;

/**
 * Restores the selected tab of tabbed pages.
 */
public class TabStateViewModel extends ViewModel {

    private static final String KEY_TAB = "selected_tab";

    private final SavedStateHandle mState;

    public TabStateViewModel(SavedStateHandle state) {
        mState = state;
    }

    public boolean hasTab() {
        return mState.contains(KEY_TAB);
    }

    public int getTab() {
        Integer value = mState.get(KEY_TAB);
        return value == null ? 0 : value;
    }

    public void setTab(int tab) {
        mState.set(KEY_TAB, tab);
    }
}
