package me.ghui.v2er.module.settings;

import android.content.Context;
import android.content.res.TypedArray;
import android.app.TimePickerDialog;
import android.util.AttributeSet;

import androidx.preference.Preference;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;


public class TimePreference extends Preference {
    private int lastHour = 0;
    private int lastMinute = 0;

    public static int getHour(String time) {
        String[] pieces = time.split(":");
        return (Integer.parseInt(pieces[0]));
    }

    public static int getMinute(String time) {
        String[] pieces = time.split(":");
        return (Integer.parseInt(pieces[1]));
    }

    public TimePreference(Context ctxt, AttributeSet attrs) {
        super(ctxt, attrs);
    }

    @Override
    protected void onClick() {
        new TimePickerDialog(getContext(), (view, hourOfDay, minute) -> {
            lastHour = hourOfDay;
            lastMinute = minute;
            setSummary(getSummary());
            String lastMinuteString = String.valueOf(lastMinute);
            String time = lastHour + ":" + (lastMinuteString.length() == 1 ? "0" + lastMinuteString : lastMinuteString);
            if (callChangeListener(time)) {
                persistString(time);
            }
        }, lastHour, lastMinute, true).show();
    }

    @Override
    protected Object onGetDefaultValue(TypedArray a, int index) {
        return (a.getString(index));
    }

    @Override
    protected void onSetInitialValue(Object defaultValue) {
        String defaultValueStr = (defaultValue != null) ? defaultValue.toString() : "00:00";
        String time = getPersistedString(defaultValueStr);
        lastHour = getHour(time);
        lastMinute = getMinute(time);
        setSummary(getSummary());
    }

    @Override
    public CharSequence getSummary() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, lastHour);
        cal.set(Calendar.MINUTE, lastMinute);
        DateFormat sdf = new SimpleDateFormat("HH:mm", Locale.getDefault());
        return sdf.format(cal.getTime());
    }

}
