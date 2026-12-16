package com.fightnight4.volvisionmods;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

/** How hot the phone is: Android's thermal status and the battery temperature. */
final class Thermal {
    private Thermal() {}

    /** Battery temperature in degrees Celsius, or NaN when unknown. */
    static float batteryTemp(Context context) {
        Intent battery = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery == null) {
            return Float.NaN;
        }
        int tenths = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        return tenths == Integer.MIN_VALUE ? Float.NaN : tenths / 10f;
    }

    /**
     * Android's thermal status: 0 none, 1 light, 2 moderate, 3 severe, 4 critical,
     * 5 emergency, 6 shutdown; -1 when the phone does not report it.
     */
    static int status(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return -1;
        }
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return power != null ? power.getCurrentThermalStatus() : -1;
    }

    static String statusName(int status) {
        switch (status) {
            case 0: return "Cool";
            case 1: return "Warm";
            case 2: return "Hot";
            case 3: return "Throttling";
            case 4: return "Critical";
            case 5: return "Emergency";
            case 6: return "Shutdown";
            default: return "";
        }
    }

    /** For example "41.5 C, Hot". */
    static String summary(Context context) {
        float temp = batteryTemp(context);
        String name = statusName(status(context));
        String degrees = Float.isNaN(temp) ? "" : String.format(java.util.Locale.US, "%.1f C", temp);
        if (degrees.isEmpty()) {
            return name;
        }
        return name.isEmpty() ? degrees : degrees + ", " + name;
    }
}
