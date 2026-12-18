package com.newtube.mobile.subgen;

import android.content.Context;
import android.content.SharedPreferences;

/** Generated-subtitle settings (Settings › Player › Captions › Generated subtitles). */
public final class SubgenPrefs {
    private static final String FILE = "retube_subgen";
    private static final String KEY_WIFI_ONLY = "wifi_only";

    private SubgenPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Download the engine and models only on an unmetered network. On by default. */
    public static boolean isWifiOnly(Context context) {
        return prefs(context).getBoolean(KEY_WIFI_ONLY, true);
    }

    public static void setWifiOnly(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_WIFI_ONLY, on).apply();
    }
}
