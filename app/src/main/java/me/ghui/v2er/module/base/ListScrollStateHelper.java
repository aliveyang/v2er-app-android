package me.ghui.v2er.module.base;

import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Reusable binding between a RecyclerView and {@link ScrollStateViewModel}.
 */
public final class ListScrollStateHelper {

    private ListScrollStateHelper() {
    }

    public static RecyclerView.OnScrollListener saver(LinearLayoutManager layoutManager,
                                                      ScrollStateViewModel viewModel) {
        return new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(RecyclerView recyclerView, int newState) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) {
                    return;
                }
                saveNow(layoutManager, viewModel);
            }
        };
    }

    public static void saveNow(LinearLayoutManager layoutManager,
                               ScrollStateViewModel viewModel) {
        if (layoutManager == null || viewModel == null) {
            return;
        }
        int position = layoutManager.findFirstVisibleItemPosition();
        if (position < 0) {
            return;
        }
        View firstChild = layoutManager.findViewByPosition(position);
        viewModel.saveScroll(position, firstChild == null ? 0 : firstChild.getTop());
    }

    public static void restore(View host, LinearLayoutManager layoutManager,
                               ScrollStateViewModel viewModel) {
        if (viewModel == null) {
            return;
        }
        int[] restore = viewModel.takeScrollRestore();
        if (restore != null) {
            host.post(() -> layoutManager.scrollToPositionWithOffset(restore[0], restore[1]));
        }
    }
}
