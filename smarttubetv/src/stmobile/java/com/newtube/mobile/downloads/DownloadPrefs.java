package com.newtube.mobile.downloads;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/** Download behaviour switches (Settings > Downloads). */
public final class DownloadPrefs {
    private static final String PREFS_NAME = "retube_download_prefs";
    private static final String KEY_CUT_SPONSORS = "cut_sponsor_segments";
    private static final String KEY_QUALITY_ORDER = "quality_order";
    private static final String KEY_QUALITY_ON = "quality_on";
    private static final String KEY_SUBTITLES = "subtitles";
    private static final String KEY_SUBTITLE_LANGUAGE = "subtitle_language";
    private static final String KEY_SUBTITLE_AUTO = "subtitle_auto";
    private static final String KEY_SUBTITLE_TRANSLATE = "subtitle_translate";
    private static final String KEY_PLAYLIST_ASK_ABOVE_GB = "playlist_ask_above_gb";

    /** Settings > Downloads > "Ask before playlists over": the sizes offered, in GB; 0 = never ask. */
    public static final int[] PLAYLIST_ASK_ABOVE_GB = {1, 2, 5, 10, 20, 50, 0};
    public static final int PLAYLIST_ASK_ABOVE_DEFAULT_GB = 5;

    /** {@link #getSubtitleLanguage}: the language last picked in the player's captions. */
    public static final String SUBTITLES_LIKE_PLAYER = "player";
    /** {@link #getSubtitleLanguage}: every language the creator uploaded. */
    public static final String SUBTITLES_ALL = "all";

    /** The rows of the default-quality list: video heights, tallest first, then audio only. */
    public static final int[] QUALITIES = {2160, 1440, 1080, 720, 480, 360, 240, 144, DownloadOptions.QUALITY_AUDIO};

    private DownloadPrefs() {
    }

    /** Leave out the segments SponsorBlock skips in the player. Off by default. */
    public static boolean isCutSponsorsEnabled(Context context) {
        return prefs(context).getBoolean(KEY_CUT_SPONSORS, false);
    }

    public static void setCutSponsorsEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_CUT_SPONSORS, enabled).apply();
    }

    /** A playlist download estimated above this many GB asks first; 0 = never. 5 GB by default. */
    public static int getPlaylistAskAboveGb(Context context) {
        return prefs(context).getInt(KEY_PLAYLIST_ASK_ABOVE_GB, PLAYLIST_ASK_ABOVE_DEFAULT_GB);
    }

    public static void setPlaylistAskAboveGb(Context context, int gb) {
        prefs(context).edit().putInt(KEY_PLAYLIST_ASK_ABOVE_GB, Math.max(0, gb)).apply();
    }

    /** {@link #getPlaylistAskAboveGb} in bytes, or {@code Long.MAX_VALUE} for "never ask". */
    public static long getPlaylistAskAboveBytes(Context context) {
        int gb = getPlaylistAskAboveGb(context);
        return gb <= 0 ? Long.MAX_VALUE : gb * 1024L * 1024L * 1024L;
    }

    /** Save subtitles next to downloaded videos. Off by default. */
    public static boolean isSubtitlesEnabled(Context context) {
        return prefs(context).getBoolean(KEY_SUBTITLES, false);
    }

    public static void setSubtitlesEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SUBTITLES, enabled).apply();
    }

    /** {@link #SUBTITLES_LIKE_PLAYER}, {@link #SUBTITLES_ALL} or a language code. */
    public static String getSubtitleLanguage(Context context) {
        return prefs(context).getString(KEY_SUBTITLE_LANGUAGE, SUBTITLES_LIKE_PLAYER);
    }

    public static void setSubtitleLanguage(Context context, String language) {
        prefs(context).edit().putString(KEY_SUBTITLE_LANGUAGE, language).apply();
    }

    /** Fall back to YouTube's auto-generated track. On by default. */
    public static boolean isSubtitleAutoEnabled(Context context) {
        return prefs(context).getBoolean(KEY_SUBTITLE_AUTO, true);
    }

    public static void setSubtitleAutoEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SUBTITLE_AUTO, enabled).apply();
    }

    /** Fall back to a machine translation. Off by default. */
    public static boolean isSubtitleTranslateEnabled(Context context) {
        return prefs(context).getBoolean(KEY_SUBTITLE_TRANSLATE, false);
    }

    public static void setSubtitleTranslateEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SUBTITLE_TRANSLATE, enabled).apply();
    }

    /** Every quality, in the order the user arranged them (on or off). */
    public static List<Integer> getQualityOrder(Context context) {
        List<Integer> order = new ArrayList<>();
        for (int quality : parse(prefs(context).getString(KEY_QUALITY_ORDER, null))) {
            if (isKnown(quality) && !order.contains(quality)) {
                order.add(quality);
            }
        }
        for (int quality : QUALITIES) {
            if (!order.contains(quality)) {
                order.add(quality);
            }
        }
        return order;
    }

    public static void setQualityOrder(Context context, List<Integer> order) {
        prefs(context).edit().putString(KEY_QUALITY_ORDER, join(order)).apply();
    }

    public static boolean isQualityOn(Context context, int quality) {
        return parse(prefs(context).getString(KEY_QUALITY_ON, null)).contains(quality);
    }

    public static void setQualityOn(Context context, int quality, boolean on) {
        List<Integer> enabled = parse(prefs(context).getString(KEY_QUALITY_ON, null));
        enabled.remove(Integer.valueOf(quality));
        if (on) {
            enabled.add(quality);
        }
        prefs(context).edit().putString(KEY_QUALITY_ON, join(enabled)).apply();
    }

    /**
     * The qualities Download starts on its own, in order of preference. Empty (the default) means
     * Download asks every time.
     */
    public static List<Integer> getPreferredQualities(Context context) {
        List<Integer> enabled = parse(prefs(context).getString(KEY_QUALITY_ON, null));
        List<Integer> result = new ArrayList<>();
        for (int quality : getQualityOrder(context)) {
            if (enabled.contains(quality)) {
                result.add(quality);
            }
        }
        return result;
    }

    private static boolean isKnown(int quality) {
        for (int known : QUALITIES) {
            if (known == quality) {
                return true;
            }
        }
        return false;
    }

    private static List<Integer> parse(String value) {
        List<Integer> result = new ArrayList<>();
        if (value == null || value.isEmpty()) {
            return result;
        }
        for (String part : value.split(",")) {
            try {
                result.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException e) {
                // a hand-edited or future value: skip it
            }
        }
        return result;
    }

    private static String join(List<Integer> values) {
        StringBuilder result = new StringBuilder();
        for (Integer value : values) {
            if (result.length() > 0) {
                result.append(',');
            }
            result.append(value);
        }
        return result.toString();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
