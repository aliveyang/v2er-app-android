package me.ghui.v2er.module.home;

import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;

/**
 * Keeps the home tab and AppBar state across configuration changes and process death.
 */
public class MainViewModel extends ViewModel {

    private static final String KEY_TAB = "main_tab";
    private static final String KEY_APPBAR_EXPANDED = "main_appbar_expanded";

    private final SavedStateHandle mState;

    public MainViewModel(SavedStateHandle state) {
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

    public boolean isAppBarExpanded() {
        Boolean value = mState.get(KEY_APPBAR_EXPANDED);
        return value == null || value;
    }

    public void setAppBarExpanded(boolean expanded) {
        mState.set(KEY_APPBAR_EXPANDED, expanded);
    }
}
