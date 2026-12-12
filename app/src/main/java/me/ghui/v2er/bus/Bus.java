package me.ghui.v2er.bus;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Created by ghui on 24/11/2017.
 */

public class Bus {

    private static final Map<Class<?>, Boolean> SUBSCRIBER_CACHE = new ConcurrentHashMap<>();

    public static void register(Object target) {
        EventBus.getDefault().register(target);
    }

    public static void unRegister(Object target) {
        EventBus.getDefault().unregister(target);
    }

    public static boolean isRegistered(Object target) {
        return EventBus.getDefault().isRegistered(target);
    }

    public static void registerIfNeeded(Object target) {
        if (target == null || isRegistered(target) || !hasSubscriber(target.getClass())) {
            return;
        }
        EventBus.getDefault().register(target);
    }

    public static void unregisterIfNeeded(Object target) {
        if (target != null && isRegistered(target)) {
            EventBus.getDefault().unregister(target);
        }
    }

    private static boolean hasSubscriber(Class<?> targetClass) {
        Boolean cached = SUBSCRIBER_CACHE.get(targetClass);
        if (cached != null) {
            return cached;
        }
        boolean hasSubscriber = false;
        for (Method method : targetClass.getMethods()) {
            if (method.isAnnotationPresent(Subscribe.class)) {
                hasSubscriber = true;
                break;
            }
        }
        SUBSCRIBER_CACHE.put(targetClass, hasSubscriber);
        return hasSubscriber;
    }

    public static void post(Object message) {
        EventBus.getDefault().post(message);
    }
}
