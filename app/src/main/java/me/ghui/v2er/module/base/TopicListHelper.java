package me.ghui.v2er.module.base;

import androidx.recyclerview.widget.RecyclerView;

import java.util.List;
import java.util.function.Function;

/**
 * Shared removal logic for lists that contain topics.
 */
public final class TopicListHelper {

    private TopicListHelper() {
    }

    public static <T> void removeTopic(List<T> data, String topicId,
                                       Function<T, String> idProvider,
                                       RecyclerView.Adapter<?> adapter) {
        if (data == null || topicId == null) {
            return;
        }
        for (int i = data.size() - 1; i >= 0; i--) {
            if (topicId.equals(idProvider.apply(data.get(i)))) {
                data.remove(i);
                adapter.notifyItemRemoved(i);
            }
        }
    }
}
