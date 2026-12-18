package com.newtube.mobile.downloads;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.misc.NetPath;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.tv.R;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Subtitles of a downloaded video: which tracks a download takes (Settings > Downloads >
 * Subtitles, or the download sheet), and the SubRip files saved for it - one next to the video,
 * for other players, and a private copy the app's own player loads, which works whatever folder
 * the video went to.
 */
public final class DownloadSubtitles {
    private static final String TAG = DownloadSubtitles.class.getSimpleName();
    static final String MIME = "application/x-subrip";

    /** One saved track. */
    public static final class Saved {
        public final String language;
        public final String label;
        public final String path;
        @Nullable public final String uri;

        Saved(String language, String label, String path, @Nullable String uri) {
            this.language = language;
            this.label = label;
            this.path = path;
            this.uri = uri;
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("language", language).put("label", label).put("path", path).putOpt("uri", uri);
        }

        @Nullable
        static Saved fromJson(@Nullable JSONObject json) {
            if (json == null || json.isNull("path")) {
                return null;
            }
            return new Saved(json.optString("language", ""), json.optString("label", ""),
                    json.optString("path"), json.isNull("uri") ? null : json.optString("uri", null));
        }
    }

    private DownloadSubtitles() {
    }

    /** The tracks the settings ask for, as a {@link SubtitlePicker} spec; null when subtitles are off. */
    @Nullable
    static String defaultSpec(Context context) {
        if (!DownloadPrefs.isSubtitlesEnabled(context)) {
            return null;
        }
        boolean auto = DownloadPrefs.isSubtitleAutoEnabled(context);
        String language = DownloadPrefs.getSubtitleLanguage(context);
        if (DownloadPrefs.SUBTITLES_ALL.equals(language)) {
            return SubtitlePicker.all(auto);
        }
        if (DownloadPrefs.SUBTITLES_LIKE_PLAYER.equals(language)) {
            language = playerLanguage(context);
        }
        return SubtitlePicker.language(language, auto, DownloadPrefs.isSubtitleTranslateEnabled(context));
    }

    /** The language of the captions last turned on in the player, else the phone's language. */
    public static String playerLanguage(Context context) {
        try {
            for (FormatItem format : PlayerData.instance(context).getLastSubtitleFormats()) {
                String language = format != null ? format.getLanguage() : null;
                if (language != null && language.matches("[A-Za-z]{2,3}([-_][A-Za-z0-9]+)*")) {
                    return language;
                }
            }
        } catch (RuntimeException e) {
            // no player prefs yet: the phone's language
        }
        return Locale.getDefault().getLanguage();
    }

    /** "English", "English (auto-generated)", "English (translated)". */
    static String label(Context context, SubtitleTrack track) {
        String name = languageName(track.language);
        if (track.kind == SubtitleTrack.KIND_AUTO) {
            return context.getString(R.string.mobile_download_subtitles_auto, name);
        }
        if (track.kind == SubtitleTrack.KIND_TRANSLATED) {
            return context.getString(R.string.mobile_download_subtitles_translated, name);
        }
        return name;
    }

    public static String languageName(String language) {
        Locale locale = Locale.forLanguageTag(language.replace('_', '-'));
        String name = locale.getDisplayName();
        if (name == null || name.isEmpty() || name.equalsIgnoreCase(language)) {
            return language;
        }
        return name.substring(0, 1).toUpperCase(Locale.getDefault()) + name.substring(1);
    }

    static List<SubtitleTrack> tracksOf(@Nullable MediaItemFormatInfo info) {
        return info != null ? SubtitleTrack.from(info.getSubtitles()) : new ArrayList<>();
    }

    /**
     * Fetches and saves the item's tracks. Nothing here fails the download: a track that can't be
     * fetched is left out and logged.
     *
     * @param videoName the finished video's file name, whose base the sidecar files share
     */
    static List<Saved> save(Context context, DownloadItem item, List<SubtitleTrack> tracks, SrtWriter.TimeMap timeMap,
                            StreamFetcher fetcher, DownloadStorage storage, DownloadStorage.Target video,
                            String videoName) {
        List<Saved> saved = new ArrayList<>();
        List<SubtitleTrack> picked = SubtitlePicker.pick(tracks, item.subtitleSpec);
        String base = videoName.contains(".") ? videoName.substring(0, videoName.lastIndexOf('.')) : videoName;
        for (SubtitleTrack track : picked) {
            File raw = new File(DownloadRegistry.partsDir(context), item.id + "." + track.fileTag() + ".vtt");
            try {
                if (fetcher.fetchSmall(track.url, raw) == null) {
                    NetPath.log("download subtitles video=" + item.videoId + " lang=" + track.fileTag() + " fetch-failed");
                    continue;
                }
                String srt = SrtWriter.convert(read(raw),
                        track.kind != SubtitleTrack.KIND_MANUAL, timeMap);
                if (srt == null) {
                    NetPath.log("download subtitles video=" + item.videoId + " lang=" + track.fileTag() + " empty");
                    continue;
                }
                byte[] bytes = srt.getBytes(StandardCharsets.UTF_8);
                File copy = new File(DownloadRegistry.dir(context), item.id + "." + track.fileTag() + ".srt");
                try (OutputStream out = new FileOutputStream(copy)) {
                    out.write(bytes);
                }
                Uri sidecar = storage.writeSidecar(video, base + "." + track.fileTag() + ".srt", MIME, bytes);
                saved.add(new Saved(track.language, label(context, track), copy.getAbsolutePath(),
                        sidecar != null ? sidecar.toString() : null));
                NetPath.log("download subtitles video=" + item.videoId + " lang=" + track.fileTag()
                        + " bytes=" + bytes.length + " sidecar=" + (sidecar != null));
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "subtitle " + track.fileTag() + " not saved: " + e);
            } finally {
                //noinspection ResultOfMethodCallIgnored
                raw.delete();
            }
        }
        return saved;
    }

    private static String read(File file) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                bytes.write(buf, 0, n);
            }
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Deletes both copies of every saved track. */
    static void delete(Context context, DownloadItem item) {
        DownloadStorage storage = new DownloadStorage(context);
        for (Saved saved : item.subtitles) {
            //noinspection ResultOfMethodCallIgnored
            new File(saved.path).delete();
            if (saved.uri != null) {
                storage.delete(saved.uri);
            }
        }
    }

    /** The private copies for the finished download behind {@code outputUri}, for the app's player. */
    public static List<Saved> forOutput(Context context, @Nullable String outputUri) {
        if (outputUri == null) {
            return Collections.emptyList();
        }
        for (DownloadItem item : DownloadRegistry.instance(context).items()) {
            if (item.isDone() && outputUri.equals(item.outputUri)) {
                List<Saved> result = new ArrayList<>();
                for (Saved saved : item.subtitles) {
                    if (new File(saved.path).exists()) {
                        result.add(saved);
                    }
                }
                return result;
            }
        }
        return Collections.emptyList();
    }

    static String toJson(List<Saved> saved) {
        JSONArray array = new JSONArray();
        for (Saved one : saved) {
            try {
                array.put(one.toJson());
            } catch (JSONException ignored) {
                // a string that JSON can't hold: not persisted
            }
        }
        return array.toString();
    }

    static List<Saved> fromJson(@Nullable JSONArray array) {
        List<Saved> result = new ArrayList<>();
        if (array == null) {
            return result;
        }
        for (int i = 0; i < array.length(); i++) {
            Saved saved = Saved.fromJson(array.optJSONObject(i));
            if (saved != null) {
                result.add(saved);
            }
        }
        return result;
    }
}
