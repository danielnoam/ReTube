package com.newtube.mobile.downloads;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import com.liskovsoft.smartyoutubetv2.common.misc.WatchedWatchLater;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Download behaviour switches (Settings > Downloads). */
public final class DownloadPrefs {
    private static final String PREFS_NAME = "retube_download_prefs";
    private static final String KEY_CUT_SPONSORS = "cut_sponsor_segments";
    /** The old ordered Default quality list; only read to carry its first pick over. */
    private static final String KEY_LEGACY_QUALITY_ORDER = "quality_order";
    private static final String KEY_LEGACY_QUALITY_ON = "quality_on";
    private static final String KEY_DEFAULT_QUALITY = "default_quality";
    private static final String KEY_INSTANT = "instant_download";
    private static final String KEY_SUBTITLE_GENERATE = "subtitle_generate";
    private static final String KEY_SUBTITLE_GENERATE_LANGUAGE = "subtitle_generate_language";
    private static final String KEY_SUBTITLES = "subtitles";
    private static final String KEY_SUBTITLE_LANGUAGE = "subtitle_language";
    private static final String KEY_SUBTITLE_AUTO = "subtitle_auto";
    private static final String KEY_SUBTITLE_TRANSLATE = "subtitle_translate";
    private static final String KEY_PLAYLIST_ASK_ABOVE_GB = "playlist_ask_above_gb";

    private static final String KEY_DELETE_WATCHED = "delete_watched";
    private static final String KEY_DELETE_WATCHED_PERCENT = "delete_watched_percent";
    private static final String KEY_WATCHED_PENDING = "delete_watched_pending";

    /** Settings > Downloads > "Delete watched videos": how far watched, in percent. */
    public static final int[] DELETE_WATCHED_PERCENTS = {90, 95, WatchedWatchLater.TO_THE_END};
    public static final int DELETE_WATCHED_DEFAULT_PERCENT = 95;

    /** Settings > Downloads > "Ask before playlists over": the sizes offered, in GB; 0 = never ask. */
    public static final int[] PLAYLIST_ASK_ABOVE_GB = {1, 2, 5, 10, 20, 50, 0};
    public static final int PLAYLIST_ASK_ABOVE_DEFAULT_GB = 5;

    /** {@link #getSubtitleLanguage}: the language last picked in the player's captions. */
    public static final String SUBTITLES_LIKE_PLAYER = "player";
    /** {@link #getSubtitleLanguage}: every language the creator uploaded. */
    public static final String SUBTITLES_ALL = "all";

    /** {@link #getSubtitleGenerateLanguage}: the language the video seems to be spoken in. */
    public static final String GENERATE_AUTO = "auto";

    /** {@link #getDefaultQuality} before anything is chosen. */
    public static final int DEFAULT_QUALITY = 1080;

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

    /** Delete a downloaded video once it is watched ({@link WatchedDownloads}). Off by default. */
    public static boolean isDeleteWatchedEnabled(Context context) {
        return prefs(context).getBoolean(KEY_DELETE_WATCHED, false);
    }

    /** Either change forgets the downloads already marked: they were marked under the old choice. */
    public static void setDeleteWatchedEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_DELETE_WATCHED, enabled).remove(KEY_WATCHED_PENDING).apply();
    }

    /** One of {@link #DELETE_WATCHED_PERCENTS}; 95 by default. */
    public static int getDeleteWatchedPercent(Context context) {
        int stored = prefs(context).getInt(KEY_DELETE_WATCHED_PERCENT, DELETE_WATCHED_DEFAULT_PERCENT);
        for (int percent : DELETE_WATCHED_PERCENTS) {
            if (percent == stored) {
                return stored;
            }
        }
        return DELETE_WATCHED_DEFAULT_PERCENT;
    }

    public static void setDeleteWatchedPercent(Context context, int percent) {
        prefs(context).edit().putInt(KEY_DELETE_WATCHED_PERCENT, percent).remove(KEY_WATCHED_PENDING).apply();
    }

    /** The ids of watched downloads waiting to be deleted (a copy). */
    static Set<String> getWatchedPending(Context context) {
        return new HashSet<>(prefs(context).getStringSet(KEY_WATCHED_PENDING, Collections.emptySet()));
    }

    static void setWatchedPending(Context context, Set<String> ids) {
        prefs(context).edit().putStringSet(KEY_WATCHED_PENDING, new HashSet<>(ids)).apply();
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

    /** Save subtitles next to downloaded videos. On for fresh installs ({@link #initDefaults}). */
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

    /**
     * The quality Download starts on (Settings > Downloads > Default quality), and the one the
     * playlist sheet starts on. A video without it gets the next one down ({@link
     * DownloadOptions#pickAtOrBelow}). Until it is set, the first quality switched on in the old
     * ordered list, else 1080p.
     */
    public static int getDefaultQuality(Context context) {
        SharedPreferences prefs = prefs(context);
        int quality = prefs.getInt(KEY_DEFAULT_QUALITY, -1);
        if (isKnown(quality)) {
            return quality;
        }
        List<Integer> legacy = legacyPreferred(prefs);
        return legacy.isEmpty() ? DEFAULT_QUALITY : legacy.get(0);
    }

    public static void setDefaultQuality(Context context, int quality) {
        prefs(context).edit().putInt(KEY_DEFAULT_QUALITY, quality).apply();
    }

    /**
     * Tapping Download starts {@link #getDefaultQuality} without the sheet; holding it still asks.
     * Until it is set: on when the old ordered list had any quality switched on.
     */
    public static boolean isInstantDownload(Context context) {
        SharedPreferences prefs = prefs(context);
        if (prefs.contains(KEY_INSTANT)) {
            return prefs.getBoolean(KEY_INSTANT, false);
        }
        return !legacyPreferred(prefs).isEmpty();
    }

    public static void setInstantDownload(Context context, boolean instant) {
        prefs(context).edit().putBoolean(KEY_INSTANT, instant).apply();
    }

    /**
     * Make subtitles on the phone when a downloaded video has none on YouTube (single downloads,
     * builds with generated subtitles). Off by default.
     */
    public static boolean isSubtitleGenerateEnabled(Context context) {
        return prefs(context).getBoolean(KEY_SUBTITLE_GENERATE, false);
    }

    public static void setSubtitleGenerateEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SUBTITLE_GENERATE, enabled).apply();
    }

    /** {@link #GENERATE_AUTO} or a generated-subtitles language ("en", "he"). */
    public static String getSubtitleGenerateLanguage(Context context) {
        return prefs(context).getString(KEY_SUBTITLE_GENERATE_LANGUAGE, GENERATE_AUTO);
    }

    public static void setSubtitleGenerateLanguage(Context context, String language) {
        prefs(context).edit().putString(KEY_SUBTITLE_GENERATE_LANGUAGE, language).apply();
    }

    /**
     * Called once at startup: a fresh install saves subtitles with downloads by default; an
     * update keeps what the user had (off unless they turned it on). Stored, so later updates
     * don't change it.
     */
    public static void initDefaults(Context context) {
        SharedPreferences prefs = prefs(context);
        if (prefs.contains(KEY_SUBTITLES)) {
            return;
        }
        prefs.edit().putBoolean(KEY_SUBTITLES, isFreshInstall(context)).apply();
    }

    private static boolean isFreshInstall(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.firstInstallTime == info.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return false;
        }
    }

    /** The old Default quality screen's switched-on qualities, in its order (read for migration only). */
    static List<Integer> legacyPreferred(SharedPreferences prefs) {
        List<Integer> enabled = parse(prefs.getString(KEY_LEGACY_QUALITY_ON, null));
        List<Integer> order = new ArrayList<>();
        for (int quality : parse(prefs.getString(KEY_LEGACY_QUALITY_ORDER, null))) {
            if (isKnown(quality) && !order.contains(quality)) {
                order.add(quality);
            }
        }
        for (int quality : QUALITIES) {
            if (!order.contains(quality)) {
                order.add(quality);
            }
        }
        List<Integer> result = new ArrayList<>();
        for (int quality : order) {
            if (enabled.contains(quality)) {
                result.add(quality);
            }
        }
        return result;
    }

    static boolean isKnown(int quality) {
        for (int known : QUALITIES) {
            if (known == quality) {
                return true;
            }
        }
        return false;
    }

    static List<Integer> parse(String value) {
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

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
