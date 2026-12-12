package me.ghui.v2er.module.base;

import me.ghui.v2er.network.IGeneralErrorHandler;

/**
 * Capabilities shared by every presenter-backed page.
 */
public interface IBaseView extends IRxView, IContextView, IViewLoading, IGeneralErrorHandler,
        IBindToLife {
}
