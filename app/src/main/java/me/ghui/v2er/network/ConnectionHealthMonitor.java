package me.ghui.v2er.network;

import android.app.Activity;
import android.app.Application;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.reactivex.schedulers.Schedulers;

public final class ConnectionHealthMonitor {
    static final long BACKGROUND_RESET_MS = 60_000;
    private static volatile boolean sInstalled;
    private static int sStartedActivities;
    private static long sBackgroundAt;

    private ConnectionHealthMonitor() {
    }

    public static void install(Application application) {
        if (sInstalled) {
            return;
        }
        synchronized (ConnectionHealthMonitor.class) {
            if (sInstalled) {
                return;
            }
            sInstalled = true;
            application.registerActivityLifecycleCallbacks(
                    new Application.ActivityLifecycleCallbacks() {
                        @Override
                        public void onActivityCreated(@NonNull Activity activity,
                                                      @Nullable Bundle state) {
                        }

                        @Override
                        public void onActivityStarted(@NonNull Activity activity) {
                            synchronized (ConnectionHealthMonitor.class) {
                                sStartedActivities++;
                                if (sStartedActivities == 1 && sBackgroundAt > 0) {
                                    long elapsed =
                                            SystemClock.elapsedRealtime() - sBackgroundAt;
                                    sBackgroundAt = 0;
                                    if (elapsed >= BACKGROUND_RESET_MS) {
                                        evictAsync();
                                    }
                                }
                            }
                        }

                        @Override
                        public void onActivityResumed(@NonNull Activity activity) {
                        }

                        @Override
                        public void onActivityPaused(@NonNull Activity activity) {
                        }

                        @Override
                        public void onActivityStopped(@NonNull Activity activity) {
                            synchronized (ConnectionHealthMonitor.class) {
                                sStartedActivities = Math.max(0, sStartedActivities - 1);
                                if (sStartedActivities == 0) {
                                    sBackgroundAt = SystemClock.elapsedRealtime();
                                }
                            }
                        }

                        @Override
                        public void onActivitySaveInstanceState(@NonNull Activity activity,
                                                                @NonNull Bundle state) {
                        }

                        @Override
                        public void onActivityDestroyed(@NonNull Activity activity) {
                        }
                    });
            ConnectivityManager manager =
                    application.getSystemService(ConnectivityManager.class);
            if (manager != null) {
                try {
                    manager.registerDefaultNetworkCallback(
                            new ConnectivityManager.NetworkCallback() {
                                private boolean mInitialized;
                                private Network mLastNetwork;

                                @Override
                                public void onAvailable(@NonNull Network network) {
                                    synchronized (ConnectionHealthMonitor.class) {
                                        if (!mInitialized) {
                                            mInitialized = true;
                                            mLastNetwork = network;
                                            return;
                                        }
                                        if (!network.equals(mLastNetwork)) {
                                            mLastNetwork = network;
                                            evictAsync();
                                        }
                                    }
                                }

                                @Override
                                public void onLost(@NonNull Network network) {
                                    synchronized (ConnectionHealthMonitor.class) {
                                        if (network.equals(mLastNetwork)) {
                                            mLastNetwork = null;
                                        }
                                        evictAsync();
                                    }
                                }
                            });
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private static void evictAsync() {
        Schedulers.io().scheduleDirect(HttpClientFactory::evictIdleConnections);
    }
}
