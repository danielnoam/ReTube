package com.newtube.mobile.downloads;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * One entry of the Downloads list, persisted by {@link DownloadRegistry}.
 *
 * <p>The stream URLs are deliberately NOT persisted: googlevideo links expire after a few hours
 * and are bound to the network they were minted on. A job that outlives the process (or a Retry)
 * resolves the itags again from a fresh format info.
 */
public final class DownloadItem {
    public static final int STATE_QUEUED = 0;
    public static final int STATE_DOWNLOADING = 1;
    public static final int STATE_PROCESSING = 2;
    public static final int STATE_DONE = 3;
    public static final int STATE_FAILED = 4;

    public final String id;
    public final String videoId;
    public final String title;
    @Nullable public final String author;
    @Nullable public final String thumbUrl;
    /** {@link DownloadOption#KIND_VIDEO} or {@link DownloadOption#KIND_AUDIO}. */
    public final int kind;
    // Not final: a playlist video is queued before its formats are known and fills these in
    // when its turn comes (DownloadJob.resolveChoice).
    @Nullable public volatile String qualityLabel;
    @Nullable public volatile String videoItag;
    @Nullable public volatile String audioItag;
    /**
     * A playlist download's wanted rung ({@link DownloadOptions#QUALITY_AUDIO} for audio), or -1.
     * While {@link #videoItag} and {@link #audioItag} are both null the item is unresolved: its
     * job picks this rung, or the highest one below it, from the video's formats.
     */
    public volatile int targetQuality = -1;
    /** The playlist this video was downloaded from (its subfolder), or null for a single download. */
    @Nullable public volatile String playlistId;
    @Nullable public volatile String playlistTitle;
    /** One "Download playlist" (or one sync run): its videos share it, for "3 of 37" and the summary. */
    @Nullable public volatile String batchId;
    /**
     * Which language variant of {@link #audioItag} was picked ({@link DownloadOptions#audioTrackKey}):
     * every dub shares the itag, so a re-resolve must match this too, and a kept audio part is
     * only resumed when it belongs to the same track. Null = not recorded (items saved before
     * 1.15.1): those re-resolve to the original track and restart their audio part.
     */
    @Nullable public volatile String audioTrack;
    public final long createdAt;
    /** The output is a WebM (VP9 + Opus, above the H.264 rungs) rather than an MP4/M4A. */
    public volatile boolean webm;

    public volatile int state = STATE_QUEUED;
    public volatile long bytesDone;
    public volatile long bytesTotal = -1;
    @Nullable public volatile String outputUri;
    @Nullable public volatile String fileName;
    @Nullable public volatile String thumbPath;
    public volatile long durationMs;
    /** Which caption tracks to save ({@link SubtitlePicker} spec); null = none. */
    @Nullable public volatile String subtitleSpec;
    /** The caption tracks saved with the finished file. */
    public volatile List<DownloadSubtitles.Saved> subtitles = Collections.emptyList();
    /** Make subtitles in this language on the phone when the download saved none; null = don't. */
    @Nullable public volatile String generateLanguage;
    /** Where the finished file went, for subtitles written next to it later (MediaStore folder). */
    @Nullable public volatile String relativePath;
    /** Same, for a chosen folder: its directory document. */
    @Nullable public volatile String dirDocument;
    /** Short, user-facing failure reason (already localized) or null. */
    @Nullable public volatile String error;

    // Transient: the URLs of the enqueue moment, reused while they are fresh.
    @Nullable public transient volatile String videoUrl;
    @Nullable public transient volatile String audioUrl;
    public transient volatile long videoLength = -1;
    public transient volatile long audioLength = -1;
    public transient volatile boolean cancelRequested;

    public DownloadItem(String id, String videoId, String title, @Nullable String author,
                        @Nullable String thumbUrl, int kind, @Nullable String qualityLabel,
                        @Nullable String videoItag, @Nullable String audioItag, long createdAt) {
        this.id = id;
        this.videoId = videoId;
        this.title = title;
        this.author = author;
        this.thumbUrl = thumbUrl;
        this.kind = kind;
        this.qualityLabel = qualityLabel;
        this.videoItag = videoItag;
        this.audioItag = audioItag;
        this.createdAt = createdAt;
    }

    public static DownloadItem create(String videoId, String title, @Nullable String author,
                                      @Nullable String thumbUrl, DownloadOption option) {
        DownloadItem item = new DownloadItem(UUID.randomUUID().toString(), videoId, title, author, thumbUrl,
                option.kind, option.qualityLabel,
                option.video != null ? option.video.getITag() : null,
                option.audio != null ? option.audio.getITag() : null,
                System.currentTimeMillis());
        item.videoUrl = option.video != null ? option.video.getUrl() : null;
        item.audioUrl = option.audio != null ? option.audio.getUrl() : null;
        item.audioTrack = DownloadOptions.audioTrackKey(option.audio);
        item.videoLength = DownloadOptions.lengthOf(option.video);
        item.audioLength = DownloadOptions.lengthOf(option.audio);
        item.bytesTotal = option.totalBytes;
        item.webm = option.isWebm();
        return item;
    }

    /**
     * A playlist video whose formats are fetched when its turn comes. {@code kind} is known
     * from the start (audio-only asks for {@link DownloadOptions#QUALITY_AUDIO}).
     */
    public static DownloadItem pending(String videoId, String title, @Nullable String author,
                                       @Nullable String thumbUrl, int quality, long durationMs) {
        DownloadItem item = new DownloadItem(UUID.randomUUID().toString(), videoId, title, author, thumbUrl,
                quality == DownloadOptions.QUALITY_AUDIO ? DownloadOption.KIND_AUDIO : DownloadOption.KIND_VIDEO,
                null, null, null, System.currentTimeMillis());
        item.targetQuality = quality;
        item.durationMs = Math.max(0, durationMs);
        return item;
    }

    /** Queued from a playlist and not yet matched to the video's formats. */
    public boolean needsResolve() {
        return targetQuality >= 0 && videoItag == null && audioItag == null;
    }

    public boolean isFromPlaylist() {
        return playlistId != null;
    }

    public boolean isAudioOnly() {
        return kind == DownloadOption.KIND_AUDIO;
    }

    public boolean isActive() {
        return state == STATE_QUEUED || state == STATE_DOWNLOADING || state == STATE_PROCESSING;
    }

    public boolean isDone() {
        return state == STATE_DONE;
    }

    public boolean isFailed() {
        return state == STATE_FAILED;
    }

    /** 0..100, or -1 while the total is unknown. */
    public int progressPercent() {
        long total = bytesTotal;
        if (total <= 0) {
            return -1;
        }
        return (int) Math.min(100, bytesDone * 100 / total);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("id", id);
        json.put("videoId", videoId);
        json.put("title", title);
        json.putOpt("author", author);
        json.putOpt("thumbUrl", thumbUrl);
        json.put("kind", kind);
        json.putOpt("qualityLabel", qualityLabel);
        json.putOpt("videoItag", videoItag);
        json.putOpt("audioItag", audioItag);
        json.putOpt("audioTrack", audioTrack);
        json.put("createdAt", createdAt);
        json.put("webm", webm);
        json.put("state", state);
        json.put("bytesDone", bytesDone);
        json.put("bytesTotal", bytesTotal);
        json.putOpt("outputUri", outputUri);
        json.putOpt("fileName", fileName);
        json.putOpt("thumbPath", thumbPath);
        json.put("durationMs", durationMs);
        json.putOpt("error", error);
        json.putOpt("subtitleSpec", subtitleSpec);
        if (targetQuality >= 0) {
            json.put("targetQuality", targetQuality);
        }
        json.putOpt("playlistId", playlistId);
        json.putOpt("playlistTitle", playlistTitle);
        json.putOpt("batchId", batchId);
        json.putOpt("generateLanguage", generateLanguage);
        json.putOpt("relativePath", relativePath);
        json.putOpt("dirDocument", dirDocument);
        if (!subtitles.isEmpty()) {
            json.put("subtitles", new JSONArray(DownloadSubtitles.toJson(subtitles)));
        }
        return json;
    }

    public static DownloadItem fromJson(JSONObject json) throws JSONException {
        DownloadItem item = new DownloadItem(
                json.getString("id"), json.getString("videoId"), json.optString("title", ""),
                optString(json, "author"), optString(json, "thumbUrl"), json.optInt("kind", DownloadOption.KIND_VIDEO),
                optString(json, "qualityLabel"), optString(json, "videoItag"), optString(json, "audioItag"),
                json.optLong("createdAt", 0));
        item.audioTrack = optString(json, "audioTrack");
        item.webm = json.optBoolean("webm", false);
        item.state = json.optInt("state", STATE_FAILED);
        item.bytesDone = json.optLong("bytesDone", 0);
        item.bytesTotal = json.optLong("bytesTotal", -1);
        item.outputUri = optString(json, "outputUri");
        item.fileName = optString(json, "fileName");
        item.thumbPath = optString(json, "thumbPath");
        item.durationMs = json.optLong("durationMs", 0);
        item.error = optString(json, "error");
        item.subtitleSpec = optString(json, "subtitleSpec");
        item.targetQuality = json.optInt("targetQuality", -1);
        item.playlistId = optString(json, "playlistId");
        item.playlistTitle = optString(json, "playlistTitle");
        item.batchId = optString(json, "batchId");
        item.generateLanguage = optString(json, "generateLanguage");
        item.relativePath = optString(json, "relativePath");
        item.dirDocument = optString(json, "dirDocument");
        item.subtitles = DownloadSubtitles.fromJson(json.optJSONArray("subtitles"));
        return item;
    }

    @Nullable
    private static String optString(JSONObject json, String key) {
        return json.isNull(key) ? null : json.optString(key, null);
    }
}
