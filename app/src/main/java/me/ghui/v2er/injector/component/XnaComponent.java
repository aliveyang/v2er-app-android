package me.ghui.v2er.injector.component;

import dagger.Component;
import me.ghui.v2er.injector.module.XnaModule;
import me.ghui.v2er.injector.scope.PerFragment;
import me.ghui.v2er.module.home.XnaFragment;

@PerFragment
@Component(dependencies = AppComponent.class, modules = XnaModule.class)
public interface XnaComponent {
    void inject(XnaFragment fragment);
}
