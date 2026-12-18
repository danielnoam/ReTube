package com.newtube.mobile.downloads;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.misc.NetPath;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Playlists kept downloaded: a video added to one later is downloaded on its own, at the quality
 * the playlist was downloaded at (Download playlist › Keep in sync).
 *
 * <p>Each entry remembers every video it has already seen in the playlist, and only a video it
 * has never seen is queued. So a download the user deleted is not brought back, and a video
 * removed from the playlist keeps its file: syncing never deletes anything.
 *
 * <p>{@link PlaylistSyncWorker} runs {@link #syncAll} once a day on an unmetered network; opening
 * the playlist page runs {@link #sync} for that one playlist when it wasn't checked in the last hour.
 */
public final class PlaylistSync {
    private static final String TAG = PlaylistSync.class.getSimpleName();
    private static final String PREFS_NAME = "retube_playlist_sync";
    private static final String KEY_ENTRIES = "entries";
    /** A page open doesn't re-check a playlist checked this recently. */
    static final long RECHECK_ON_OPEN_MS = 60 * 60 * 1000L;

    /** One playlist kept in sync. */
    public static final class Entry {
        public final String playlistId;
        public String title;
        /** The rung asked for ({@link DownloadOptions#QUALITY_AUDIO} for audio only). */
        public final int quality;
        /** Every video id seen in the playlist so far, oldest first. */
        final Set<String> known = new LinkedHashSet<>();
        public long lastSyncMs;

        Entry(String playlistId, String title, int quality) {
            this.playlistId = playlistId;
            this.title = title;
            this.quality = quality;
        }

        JSONObject toJson() throws JSONException {
            JSONObject json = new JSONObject();
            json.put("playlistId", playlistId);
            json.put("title", title);
            json.put("quality", quality);
            json.put("lastSyncMs", lastSyncMs);
            json.put("known", new JSONArray(known));
            return json;
        }

        static Entry fromJson(JSONObject json) throws JSONException {
            Entry entry = new Entry(json.getString("playlistId"), json.optString("title", ""),
                    json.optInt("quality", 720));
            entry.lastSyncMs = json.optLong("lastSyncMs", 0);
            JSONArray known = json.optJSONArray("known");
            if (known != null) {
                for (int i = 0; i < known.length(); i++) {
                    entry.known.add(known.getString(i));
                }
            }
            return entry;
        }
    }

    private PlaylistSync() {
    }

    public static synchronized List<Entry> entries(Context context) {
        List<Entry> result = new ArrayList<>();
        String value = prefs(context).getString(KEY_ENTRIES, null);
        if (value == null) {
            return result;
        }
        try {
            JSONArray array = new JSONArray(value);
            for (int i = 0; i < array.length(); i++) {
                result.add(Entry.fromJson(array.getJSONObject(i)));
            }
        } catch (JSONException e) {
            Log.e(TAG, "sync list unreadable: " + e);
        }
        return result;
    }

    @Nullable
    public static synchronized Entry get(Context context, @Nullable String playlistId) {
        if (playlistId == null) {
            return null;
        }
        for (Entry entry : entries(context)) {
            if (entry.playlistId.equals(playlistId)) {
                return entry;
            }
        }
        return null;
    }

    public static boolean isSynced(Context context, @Nullable String playlistId) {
        return get(context, playlistId) != null;
    }

    /** Starts keeping a playlist in sync; {@code videoIds} are its videos now (already being downloaded). */
    public static synchronized void enable(Context context, String playlistId, String title, int quality,
                                           Collection<String> videoIds) {
        Entry entry = new Entry(playlistId, title, quality);
        entry.known.addAll(videoIds);
        entry.lastSyncMs = System.currentTimeMillis();
        List<Entry> entries = entries(context);
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (entries.get(i).playlistId.equals(playlistId)) {
                entries.remove(i);
            }
        }
        entries.add(entry);
        save(context, entries);
        PlaylistSyncWorker.schedule(context);
    }

    public static synchronized void disable(Context context, String playlistId) {
        List<Entry> entries = entries(context);
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (entries.get(i).playlistId.equals(playlistId)) {
                entries.remove(i);
            }
        }
        save(context, entries);
        if (entries.isEmpty()) {
            PlaylistSyncWorker.cancel(context);
        }
    }

    /** Re-adds an entry turned off moments ago (the switch on the settings page turned back on). */
    public static synchronized void restore(Context context, Entry entry) {
        List<Entry> entries = entries(context);
        for (Entry existing : entries) {
            if (existing.playlistId.equals(entry.playlistId)) {
                return;
            }
        }
        entries.add(entry);
        save(context, entries);
        PlaylistSyncWorker.schedule(context);
    }

    /** Every synced playlist; returns how many videos were queued. */
    @WorkerThread
    static int syncAll(Context context) {
        int queued = 0;
        for (Entry entry : entries(context)) {
            try {
                queued += sync(context, entry);
            } catch (IOException e) {
                NetPath.log("playlist-sync failed playlist=" + entry.playlistId + " " + e.getMessage());
            }
        }
        return queued;
    }

    /**
     * Fetches the playlist and queues the videos it has never seen. Returns how many were queued.
     * Blocking: call it off the main thread.
     */
    @WorkerThread
    public static int sync(Context context, Entry entry) throws IOException {
        List<Video> videos = PlaylistSource.stored(entry.playlistId, entry.title).fetchAll(context);
        List<Video> fresh = newVideos(videos, entry.known);
        List<Video> downloadable = PlaylistDownload.downloadable(context, fresh, entry.quality);
        if (!downloadable.isEmpty()) {
            PlaylistDownload.enqueue(context, entry.playlistId, entry.title, entry.quality, downloadable);
        }
        NetPath.log("playlist-sync playlist=" + entry.playlistId + " videos=" + videos.size()
                + " new=" + fresh.size() + " queued=" + downloadable.size());
        markSeen(context, entry.playlistId, videos);
        return downloadable.size();
    }

    /** The videos of {@code videos} not in {@code known}, in playlist order. */
    static List<Video> newVideos(List<Video> videos, Set<String> known) {
        List<Video> result = new ArrayList<>();
        for (Video video : videos) {
            if (video.videoId != null && !known.contains(video.videoId)) {
                result.add(video);
            }
        }
        return result;
    }

    private static synchronized void markSeen(Context context, String playlistId, List<Video> videos) {
        List<Entry> entries = entries(context);
        for (Entry entry : entries) {
            if (entry.playlistId.equals(playlistId)) {
                for (Video video : videos) {
                    if (video.videoId != null) {
                        entry.known.add(video.videoId);
                    }
                }
                trim(entry.known, PlaylistSource.MAX_VIDEOS * 2);
                entry.lastSyncMs = System.currentTimeMillis();
            }
        }
        save(context, entries);
    }

    /** Keeps the newest {@code max} ids: a long-lived playlist's history can't grow without end. */
    static void trim(Set<String> known, int max) {
        int excess = known.size() - max;
        if (excess <= 0) {
            return;
        }
        List<String> all = new ArrayList<>(known);
        known.clear();
        known.addAll(all.subList(excess, all.size()));
    }

    private static void save(Context context, List<Entry> entries) {
        JSONArray array = new JSONArray();
        try {
            for (Entry entry : entries) {
                array.put(entry.toJson());
            }
        } catch (JSONException e) {
            Log.e(TAG, "sync list not saved: " + e);
            return;
        }
        prefs(context).edit().putString(KEY_ENTRIES, array.toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
