package me.ghui.v2er.util;

import androidx.appcompat.app.AppCompatDelegate;

import org.junit.Test;

import java.util.Calendar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ThemeModeControllerTest {

    @Test
    public void dayWindowIncludesStartAndExcludesNightStart() {
        assertTrue(ThemeModeController.isDayTime(7 * 60, 7 * 60, 19 * 60));
        assertTrue(ThemeModeController.isDayTime(12 * 60, 7 * 60, 19 * 60));
        assertFalse(ThemeModeController.isDayTime(19 * 60, 7 * 60, 19 * 60));
        assertFalse(ThemeModeController.isDayTime(5 * 60, 7 * 60, 19 * 60));
    }

    @Test
    public void supportsWindowsCrossingMidnight() {
        assertTrue(ThemeModeController.isDayTime(23 * 60, 22 * 60, 6 * 60));
        assertTrue(ThemeModeController.isDayTime(2 * 60, 22 * 60, 6 * 60));
        assertFalse(ThemeModeController.isDayTime(12 * 60, 22 * 60, 6 * 60));
    }

    @Test
    public void parsesInvalidTimesWithFallback() {
        assertEquals(7 * 60, ThemeModeController.parseMinutes(null, 7 * 60));
        assertEquals(19 * 60, ThemeModeController.parseMinutes("bad", 19 * 60));
        assertEquals(19 * 60, ThemeModeController.parseMinutes("25:00", 19 * 60));
        assertEquals(8 * 60 + 30, ThemeModeController.parseMinutes("08:30", 0));
    }

    @Test
    public void computesNextBoundaryDelay() {
        Calendar now = Calendar.getInstance();
        now.set(2026, Calendar.DECEMBER, 12, 6, 0, 0);
        now.set(Calendar.MILLISECOND, 0);
        long delay = ThemeModeController.millisUntilNextBoundary(
                now.getTimeInMillis(), 7 * 60, 19 * 60);
        assertEquals(60 * 60 * 1000L, delay);
    }

    @Test
    public void followSystemWinsOverDarkCurrentMode() {
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                ThemeModeController.resolveNightMode(DarkModelUtils.DARK_MODE, true));
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES,
                ThemeModeController.resolveNightMode(DarkModelUtils.DARK_MODE, false));
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO,
                ThemeModeController.resolveNightMode(DarkModelUtils.DEFAULT_MODE, false));
    }
}
