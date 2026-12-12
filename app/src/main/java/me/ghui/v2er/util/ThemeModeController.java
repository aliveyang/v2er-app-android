package me.ghui.v2er.util;

import android.os.Handler;
import android.os.Looper;

import androidx.appcompat.app.AppCompatDelegate;

import java.util.Calendar;

import me.ghui.v2er.R;
import me.ghui.v2er.general.Pref;

/**
 * Single entry point for day/night mode. Activities should let AppCompat recreate
 * themselves instead of manually swapping themes or restarting through Intents.
 */
public final class ThemeModeController {

    private static final int DEFAULT_DAY_START = 7 * 60;
    private static final int DEFAULT_NIGHT_START = 19 * 60;

    private static Handler sHandler;
    private static Runnable sBoundaryTask;
    private static int sLastAppliedMode = Integer.MIN_VALUE;

    private ThemeModeController() {
    }

    public static void apply() {
        apply(false);
    }

    public static void refresh() {
        apply(false);
    }

    public static void refreshNow() {
        apply(true);
    }

    public static void setManualMode(int mode) {
        DarkModelUtils.saveModeMannually(mode);
        apply(true);
    }

    private static void apply(boolean force) {
        int nightMode = desiredNightMode();
        if (force || nightMode != sLastAppliedMode) {
            sLastAppliedMode = nightMode;
            AppCompatDelegate.setDefaultNightMode(nightMode);
        }
        scheduleNextBoundary();
    }

    static int desiredNightMode() {
        boolean followSystem = DarkModelUtils.isAutoModeEnabled()
                && DarkModelUtils.isAutoChangeBySystemEnabled();
        return resolveNightMode(DarkModelUtils.getMode(), followSystem);
    }

    static int resolveNightMode(int currentMode, boolean followSystem) {
        if (followSystem) {
            return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
        return currentMode == DarkModelUtils.DARK_MODE
                ? AppCompatDelegate.MODE_NIGHT_YES
                : AppCompatDelegate.MODE_NIGHT_NO;
    }

    private static void scheduleNextBoundary() {
        Handler handler = handler();
        if (sBoundaryTask != null) {
            handler.removeCallbacks(sBoundaryTask);
            sBoundaryTask = null;
        }
        if (!DarkModelUtils.isAutoChangeByTimeEnabled()) {
            return;
        }
        int dayStart = parseMinutes(Pref.read(R.string.pref_key_day_mode_start_time),
                DEFAULT_DAY_START);
        int nightStart = parseMinutes(Pref.read(R.string.pref_key_night_mode_start_time),
                DEFAULT_NIGHT_START);
        long delay = millisUntilNextBoundary(System.currentTimeMillis(), dayStart, nightStart);
        sBoundaryTask = () -> {
            sBoundaryTask = null;
            apply(true);
        };
        handler.postDelayed(sBoundaryTask, Math.max(1000L, delay + 500L));
    }

    private static Handler handler() {
        if (sHandler == null) {
            sHandler = new Handler(Looper.getMainLooper());
        }
        return sHandler;
    }

    static int parseMinutes(String value, int fallback) {
        if (value == null) {
            return fallback;
        }
        String[] parts = value.trim().split(":");
        if (parts.length < 2) {
            return fallback;
        }
        try {
            int hour = Integer.parseInt(parts[0]);
            int minute = Integer.parseInt(parts[1]);
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
                return fallback;
            }
            return hour * 60 + minute;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static boolean isDayTime(int nowMinutes, int dayStartMinutes, int nightStartMinutes) {
        if (dayStartMinutes == nightStartMinutes) {
            return true;
        }
        if (dayStartMinutes < nightStartMinutes) {
            return nowMinutes >= dayStartMinutes && nowMinutes < nightStartMinutes;
        }
        return nowMinutes >= dayStartMinutes || nowMinutes < nightStartMinutes;
    }

    static long millisUntilNextBoundary(long nowMillis, int dayStartMinutes,
                                        int nightStartMinutes) {
        long next = Long.MAX_VALUE;
        next = Math.min(next, nextBoundary(nowMillis, dayStartMinutes));
        next = Math.min(next, nextBoundary(nowMillis, nightStartMinutes));
        return Math.max(0L, next - nowMillis);
    }

    private static long nextBoundary(long nowMillis, int minutesOfDay) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(nowMillis);
        calendar.set(Calendar.HOUR_OF_DAY, minutesOfDay / 60);
        calendar.set(Calendar.MINUTE, minutesOfDay % 60);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        long candidate = calendar.getTimeInMillis();
        if (candidate <= nowMillis) {
            calendar.add(Calendar.DAY_OF_YEAR, 1);
            candidate = calendar.getTimeInMillis();
        }
        return candidate;
    }
}
