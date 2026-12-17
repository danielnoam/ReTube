package com.newtube.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

/**
 * Settings › Other › Developer: "Record logs" and what it records.
 *
 * <p>Recording is a window of {@link #WINDOW_MS} from the tap. It ends by itself: {@link #isOn}
 * compares the clock with the stored end, so no timer has to fire, and a process that starts after
 * the window (the app closed and reopened later) starts with recording off. The lines go to logcat,
 * where {@code DiagnosticLog} already keeps this app's recent lines for "Send log".</p>
 *
 * <p>Kept on this device only (its own prefs file, not the settings profiles or backups): it is
 * about this phone's log, not a preference to carry to another one.</p>
 */
public final class DevLogging {
    static final String TAG = "DevLog";
    public static final long WINDOW_MS = 5 * 60 * 1000;

    /** What each card was bound with: time badge, watch percent, saved position. */
    public static final int CARDS = 1;
    /** What YouTube sent for each video in browse, search and watch-next responses. */
    public static final int FEED = 1 << 1;
    /** One line per YouTube API request. */
    public static final int NETWORK = 1 << 2;
    /** media3's EventLogger and the per-chunk load lines. */
    public static final int PLAYER = 1 << 3;

    private static final String PREFS = "developer_logging";
    private static final String KEY_UNTIL = "record_until";
    private static final String KEY_WHAT = "record_what";

    private static volatile long sUntilMs;
    private static volatile int sWhat = CARDS;
    private static SharedPreferences sPrefs;

    private DevLogging() {
    }

    /** Reads the stored state. Until this runs, nothing records. */
    static synchronized void init(@NonNull Context context) {
        if (sPrefs != null) {
            return;
        }
        sPrefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sWhat = sPrefs.getInt(KEY_WHAT, CARDS);
        long until = sPrefs.getLong(KEY_UNTIL, 0);
        sUntilMs = until > System.currentTimeMillis() ? until : 0;
        if (sUntilMs > 0) {
            Log.i(TAG, "recording continues, " + remainingMs() / 1000 + " s left, what=" + describe(sWhat));
        }
    }

    /** Tests: forget the loaded state, as a new process would. */
    static synchronized void resetForTest() {
        sPrefs = null;
        sUntilMs = 0;
        sWhat = CARDS;
    }

    public static boolean isRecording() {
        return sUntilMs > System.currentTimeMillis();
    }

    /** Recording, and {@code what} is one of the chosen kinds. */
    public static boolean isOn(int what) {
        return (sWhat & what) != 0 && isRecording();
    }

    /** Identifies the current recording (its end time): taps that dedupe lines start over per recording. */
    public static long recordingId() {
        return sUntilMs;
    }

    public static long remainingMs() {
        return Math.max(0, sUntilMs - System.currentTimeMillis());
    }

    public static synchronized void setRecording(boolean on) {
        sUntilMs = on ? System.currentTimeMillis() + WINDOW_MS : 0;
        if (sPrefs != null) {
            sPrefs.edit().putLong(KEY_UNTIL, sUntilMs).apply();
        }
        Log.i(TAG, on ? "recording started for " + WINDOW_MS / 1000 + " s, what=" + describe(sWhat)
                : "recording stopped");
    }

    public static boolean isChosen(int what) {
        return (sWhat & what) != 0;
    }

    public static synchronized void setChosen(int what, boolean chosen) {
        sWhat = chosen ? sWhat | what : sWhat & ~what;
        if (sPrefs != null) {
            sPrefs.edit().putInt(KEY_WHAT, sWhat).apply();
        }
        if (isRecording()) {
            Log.i(TAG, "recording now what=" + describe(sWhat));
        }
    }

    /** "m:ss" of what is left. */
    public static String remainingText() {
        long seconds = (remainingMs() + 999) / 1000;
        return seconds / 60 + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
    }

    private static String describe(int what) {
        StringBuilder sb = new StringBuilder();
        if ((what & CARDS) != 0) sb.append("cards,");
        if ((what & FEED) != 0) sb.append("feed,");
        if ((what & NETWORK) != 0) sb.append("network,");
        if ((what & PLAYER) != 0) sb.append("player,");
        return sb.length() > 0 ? sb.substring(0, sb.length() - 1) : "nothing";
    }
}
