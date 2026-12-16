package com.fightnight4.volvisionmods;

import android.content.Context;
import android.content.SharedPreferences;

/** The launcher's own settings (the ones that are not in the game's settings file), as text. */
final class LauncherSettings {
    private LauncherSettings() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("launcher", Context.MODE_PRIVATE);
    }

    static String text(Context context, String key, String fallback) {
        return prefs(context).getString(key, fallback);
    }

    static boolean bool(Context context, String key, boolean fallback) {
        String value = prefs(context).getString(key, null);
        return value == null ? fallback : Boolean.parseBoolean(value);
    }

    static void put(Context context, String key, String value) {
        prefs(context).edit().putString(key, value).apply();
    }
}
