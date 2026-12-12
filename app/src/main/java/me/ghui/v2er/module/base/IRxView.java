package me.ghui.v2er.module.base;

import io.reactivex.ObservableTransformer;

public interface IRxView {
    <K> ObservableTransformer<K, K> rx();

    <K> ObservableTransformer<K, K> rx(int page);

    <K> ObservableTransformer<K, K> rx(IViewLoading viewLoading);
}
