package com.newtube.mobile.ui.playback;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;

/**
 * NEWTUBE(ear detection): Settings › Player › Quality and sound › "Pause when you take an earbud
 * out" and "Play again when it's back in". Off by default: it needs a Bluetooth permission, which
 * is only asked for when the switch is turned on.
 *
 * <p>Only AirPods and Beats need the app's help: most other earbuds with an ear sensor (Galaxy
 * Buds, Pixel Buds, Sony, Jabra, Nothing…) send their own pause, which the media session already
 * obeys (MobilePlaybackService), switch or no switch.</p>
 *
 * <p>A private preferences file, like PlayerGesturePrefs: about this phone and its earbuds.</p>
 */
public final class EarDetectionPrefs {
    private static final String PREFS_NAME = "newtube_ear_detection";
    private static final String KEY_PAUSE = "pause_on_removal";
    private static final String KEY_RESUME = "resume_when_back";

    private EarDetectionPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isPauseOn(Context context) {
        return prefs(context).getBoolean(KEY_PAUSE, false);
    }

    public static void setPauseOn(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_PAUSE, on).apply();
    }

    public static boolean isResumeOn(Context context) {
        return prefs(context).getBoolean(KEY_RESUME, true);
    }

    public static void setResumeOn(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_RESUME, on).apply();
    }

    /**
     * Android 12+: "Nearby devices" (BLUETOOTH_SCAN, declared neverForLocation). Android 11 and
     * older have no such permission: a Bluetooth scan needs the location permission there (and
     * Location turned on), though nothing here reads a location.
     */
    @NonNull
    public static String[] permissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return new String[] {Manifest.permission.BLUETOOTH_SCAN};
        }
        return new String[] {Manifest.permission.ACCESS_FINE_LOCATION};
    }

    public static boolean hasPermission(Context context) {
        for (String permission : permissions()) {
            if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }
}
