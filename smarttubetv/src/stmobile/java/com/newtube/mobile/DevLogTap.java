package com.newtube.mobile;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * The log lines behind Settings › Other › Developer ({@link DevLogging}), under tag {@value #TAG}:
 * <ul>
 * <li>{@code net} ({@link DevLogging#NETWORK}) - one line per YouTube API request: method,
 * host and path (no query), status, time, size.</li>
 * <li>{@code feed} ({@link DevLogging#FEED}) - one line per video in every browse, search and
 * watch-next response: the duration and watch percent where MediaServiceCore's parser looks for
 * them, what the raw JSON holds anywhere in the item's overlays, and the overlay types. A
 * {@code MISS} item (the parser finds nothing, or less than the JSON holds) is followed by
 * {@code raw} lines with the item's JSON.</li>
 * <li>{@code card} ({@link DevLogging#CARDS}) - once per video per recording, and again when it
 * changes: what the card was bound with (badge, percent) and the app's own saved position.</li>
 * </ul>
 * Written for the Trello bugs "Video time doesnt always show" and "Sometimes doesn't show red bar
 * for partially watched videos". Nothing is logged unless a recording is on.
 */
public final class DevLogTap {
    static final String TAG = DevLogging.TAG;
    private static final long PEEK_LIMIT = 16L * 1024 * 1024;
    private static final int RAW_LIMIT = 12_000;
    /** DiagnosticLog keeps 2,000 characters of a line, logcat's prefix included. */
    private static final int CHUNK = 1_800;
    private static final Pattern TIME = Pattern.compile("^\\d{1,2}(:\\d{2}){1,2}$");
    private static final Set<String> sBoundCards = Collections.synchronizedSet(new HashSet<>());
    private static volatile long sCardsRecording;

    private DevLogTap() {
    }

    /**
     * Lets {@code OkHttpManager} build the shared client as usual, then swaps in a copy with the
     * tap as the OUTERMOST interceptor (so it sees the body after UnzippingInterceptor).
     * {@code newBuilder()} keeps the pool, protocols and everything else. Must run before anything
     * derives a client from it; it refuses otherwise. While nothing records, the tap costs one
     * volatile read per request.
     */
    static void install() {
        try {
            OkHttpManager manager = OkHttpManager.instance();
            Field field = OkHttpManager.class.getDeclaredField("mClient");
            field.setAccessible(true);
            synchronized (manager) {
                if (field.get(manager) != null) {
                    Log.w(TAG, "tap not installed: the shared client was already built");
                    return;
                }
                OkHttpClient.Builder builder = manager.getClient().newBuilder();
                builder.interceptors().add(0, new Tap());
                field.set(manager, builder.build());
            }
        } catch (Throwable e) {
            Log.w(TAG, "tap not installed", e);
        }
    }

    /** What a card was bound with: once per video per recording, and again when badge or percent change. */
    public static void onCardBound(Context context, @Nullable Video video) {
        if (!DevLogging.isOn(DevLogging.CARDS) || video == null || video.videoId == null) {
            return;
        }
        long recording = DevLogging.recordingId();
        if (sCardsRecording != recording) {
            sCardsRecording = recording;
            sBoundCards.clear();
        }
        if (!sBoundCards.add(video.videoId + "|" + video.badge + "|" + video.percentWatched)) {
            return;
        }
        try {
            String local = "none";
            VideoStateService stateService = VideoStateService.instance(context);
            VideoStateService.State state = stateService != null ? stateService.getByVideoId(video.videoId) : null;
            if (state != null) {
                local = state.positionMs + "/" + state.durationMs;
            }
            VideoGroup group = video.getGroup();
            Log.i(TAG, "card vid=" + video.videoId
                    + " badge=" + quote(video.badge)
                    + " pct=" + video.percentWatched
                    + " local=" + local
                    + " shorts=" + video.isShorts + " live=" + video.isLive + " upcoming=" + video.isUpcoming
                    + " group=" + (group != null ? group.getType() + ":" + quote(group.getTitle()) : "none")
                    + " title=" + quote(video.getTitle()));
        } catch (Throwable e) {
            Log.w(TAG, "card log failed", e);
        }
    }

    private static final class Tap implements Interceptor {
        @Override
        public Response intercept(Chain chain) throws IOException {
            boolean network = DevLogging.isOn(DevLogging.NETWORK);
            boolean feed = DevLogging.isOn(DevLogging.FEED);
            if (!network && !feed) {
                return chain.proceed(chain.request());
            }
            Request request = chain.request();
            String path = request.url().encodedPath();
            long started = SystemClock.elapsedRealtime();
            Response response;
            try {
                response = chain.proceed(request);
            } catch (IOException e) {
                if (network) {
                    Log.i(TAG, "net " + request.method() + " " + request.url().host() + path
                            + " failed ms=" + (SystemClock.elapsedRealtime() - started)
                            + " " + e.getClass().getSimpleName());
                }
                throw e;
            }
            if (network) {
                Log.i(TAG, "net " + request.method() + " " + request.url().host() + path
                        + " code=" + response.code() + " " + response.protocol()
                        + " ms=" + (SystemClock.elapsedRealtime() - started)
                        + " bytes=" + response.header("Content-Length", "?"));
            }
            if (feed && response.isSuccessful() && isFeedPath(path)) {
                try {
                    String encoding = response.header("Content-Encoding");
                    if (encoding != null && !"identity".equalsIgnoreCase(encoding)) {
                        Log.w(TAG, "feed body still encoded (" + encoding + "), not logged");
                    } else {
                        logFeed(path, response.peekBody(PEEK_LIMIT).string());
                    }
                } catch (Throwable e) {
                    Log.w(TAG, "feed log failed", e);
                }
            }
            return response;
        }
    }

    private static boolean isFeedPath(String path) {
        return path.endsWith("/youtubei/v1/browse") || path.endsWith("/youtubei/v1/search")
                || path.endsWith("/youtubei/v1/next");
    }

    private static void logFeed(String path, String body) throws Exception {
        JSONObject root = new JSONObject(body);
        List<Item> items = new ArrayList<>();
        collect(root, items);
        Log.i(TAG, "feed " + path.substring(path.lastIndexOf('/') + 1) + " items=" + items.size() + " bytes=" + body.length());
        for (Item item : items) {
            logItem(item.kind, item.node);
        }
    }

    private static final class Item {
        final String kind;
        final JSONObject node;

        Item(String kind, JSONObject node) {
            this.kind = kind;
            this.node = node;
        }
    }

    private static void collect(Object node, List<Item> out) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = object.opt(key);
                if (isVideoRenderer(key) && value instanceof JSONObject) {
                    out.add(new Item(key, (JSONObject) value));
                } else {
                    collect(value, out);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                collect(array.opt(i), out);
            }
        }
    }

    private static boolean isVideoRenderer(String key) {
        switch (key) {
            case "tileRenderer":
            case "lockupViewModel":
            case "videoRenderer":
            case "gridVideoRenderer":
            case "compactVideoRenderer":
            case "playlistVideoRenderer":
            case "pivotVideoRenderer":
            case "reelItemRenderer":
                return true;
            default:
                return false;
        }
    }

    private static void logItem(String kind, JSONObject item) {
        JSONArray overlays;
        String contentType;
        String parserDur;
        Integer parserPct;

        if ("tileRenderer".equals(kind)) {
            contentType = item.optString("contentType", "?");
            JSONObject header = item.optJSONObject("header");
            JSONObject tileHeader = header != null ? header.optJSONObject("tileHeaderRenderer") : null;
            overlays = tileHeader != null ? tileHeader.optJSONArray("thumbnailOverlays") : null;
            parserDur = firstText(overlays, "thumbnailOverlayTimeStatusRenderer", "text");
            if (parserDur == null && header != null && header.optJSONObject("trackTileHeaderRenderer") != null) {
                parserDur = text(header.optJSONObject("trackTileHeaderRenderer").opt("duration"));
            }
            parserPct = firstInt(overlays, "thumbnailOverlayResumePlaybackRenderer", "percentDurationWatched");
        } else if ("lockupViewModel".equals(kind)) {
            contentType = item.optString("contentType", "?");
            JSONObject thumb = path(item, "contentImage", "thumbnailViewModel");
            if (thumb == null) {
                thumb = path(item, "contentImage", "collectionThumbnailViewModel", "primaryThumbnail", "thumbnailViewModel");
            }
            overlays = thumb != null ? thumb.optJSONArray("overlays") : null;
            parserDur = lockupBadge(overlays);
            parserPct = null;
            for (int i = 0; overlays != null && i < overlays.length() && parserPct == null; i++) {
                JSONObject bar = path(overlays.optJSONObject(i), "thumbnailBottomOverlayViewModel", "progressBar",
                        "thumbnailOverlayProgressBarViewModel");
                if (bar != null && bar.has("startPercent")) {
                    parserPct = bar.optInt("startPercent");
                }
            }
        } else {
            contentType = kind;
            overlays = item.optJSONArray("thumbnailOverlays");
            // MediaItemImpl prefers lengthText, then VideoItem.getBadgeText (time status, live badge)
            parserDur = text(item.opt("lengthText"));
            if (parserDur == null) {
                parserDur = firstText(overlays, "thumbnailOverlayTimeStatusRenderer", "text");
            }
            parserPct = firstInt(overlays, "thumbnailOverlayResumePlaybackRenderer", "percentDurationWatched");
        }

        Object scope = overlays != null ? overlays : item;
        String rawDur = findTime(scope);
        Integer rawPct = findPercent(scope);
        boolean video = !contentType.contains("SHORT") && !contentType.contains("PLAYLIST")
                && !contentType.contains("CHANNEL") && !"reelItemRenderer".equals(kind);
        // MISS: the card will have no time, or the JSON holds a watch percent the parser skips.
        boolean miss = video && (parserDur == null || (rawPct != null && parserPct == null));

        Log.i(TAG, "feed " + (miss ? "MISS " : "") + kind + " ct=" + contentType
                + " vid=" + quote(findString(item, "videoId"))
                + " dur=" + quote(parserDur) + " pct=" + parserPct
                + " rawDur=" + quote(rawDur) + " rawPct=" + rawPct
                + " overlays=" + overlayKeys(overlays));
        if (miss) {
            String raw = item.toString();
            if (raw.length() > RAW_LIMIT) {
                raw = raw.substring(0, RAW_LIMIT) + "...[cut " + (raw.length() - RAW_LIMIT) + "]";
            }
            for (int start = 0, part = 1; start < raw.length(); start += CHUNK, part++) {
                Log.i(TAG, "raw " + part + " " + raw.substring(start, Math.min(raw.length(), start + CHUNK)));
            }
        }
    }

    /** CommonHelper's LockupItem.getBadge(): the first overlay with a badge LIST wins, even an empty one. */
    @Nullable
    private static String lockupBadge(@Nullable JSONArray overlays) {
        for (int i = 0; overlays != null && i < overlays.length(); i++) {
            JSONObject overlay = overlays.optJSONObject(i);
            if (overlay == null) {
                continue;
            }
            JSONArray badges = null;
            JSONObject badgeOverlay = overlay.optJSONObject("thumbnailOverlayBadgeViewModel");
            if (badgeOverlay != null) {
                badges = badgeOverlay.optJSONArray("thumbnailBadges");
            }
            JSONObject bottom = overlay.optJSONObject("thumbnailBottomOverlayViewModel");
            if (badges == null && bottom != null) {
                badges = bottom.optJSONArray("badges");
            }
            if (badges != null) {
                for (int j = 0; j < badges.length(); j++) {
                    JSONObject badge = path(badges.optJSONObject(j), "thumbnailBadgeViewModel");
                    if (badge != null) {
                        return badge.optString("text", null);
                    }
                }
                return null;
            }
        }
        return null;
    }

    @Nullable
    private static String firstText(@Nullable JSONArray overlays, String renderer, String field) {
        for (int i = 0; overlays != null && i < overlays.length(); i++) {
            JSONObject r = path(overlays.optJSONObject(i), renderer);
            String t = r != null ? text(r.opt(field)) : null;
            if (t != null) {
                return t;
            }
        }
        return null;
    }

    @Nullable
    private static Integer firstInt(@Nullable JSONArray overlays, String renderer, String field) {
        for (int i = 0; overlays != null && i < overlays.length(); i++) {
            JSONObject r = path(overlays.optJSONObject(i), renderer);
            if (r != null && r.has(field)) {
                return r.optInt(field);
            }
        }
        return null;
    }

    @Nullable
    private static JSONObject path(@Nullable JSONObject node, String... keys) {
        for (String key : keys) {
            if (node == null) {
                return null;
            }
            node = node.optJSONObject(key);
        }
        return node;
    }

    @Nullable
    private static String text(@Nullable Object value) {
        if (value instanceof String) {
            return (String) value;
        }
        if (!(value instanceof JSONObject)) {
            return null;
        }
        JSONObject object = (JSONObject) value;
        if (object.has("simpleText")) {
            return object.optString("simpleText");
        }
        if (object.has("content")) {
            return object.optString("content");
        }
        JSONArray runs = object.optJSONArray("runs");
        if (runs == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) {
                sb.append(run.optString("text"));
            }
        }
        return sb.toString();
    }

    /** Any string anywhere below {@code node} that looks like a duration ("4:05", "1:02:03"). */
    @Nullable
    private static String findTime(Object node) {
        if (node instanceof String) {
            String s = ((String) node).trim();
            return TIME.matcher(s).matches() ? s : null;
        }
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String found = findTime(object.opt(keys.next()));
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                String found = findTime(array.opt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Any watch-percent field anywhere below {@code node}. */
    @Nullable
    private static Integer findPercent(Object node) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = object.opt(key);
                if (("percentDurationWatched".equals(key) || "startPercent".equals(key)) && value instanceof Number) {
                    return ((Number) value).intValue();
                }
                Integer found = findPercent(value);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                Integer found = findPercent(array.opt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Nullable
    private static String findString(Object node, String wanted) {
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            Object direct = object.opt(wanted);
            if (direct instanceof String) {
                return (String) direct;
            }
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String found = findString(object.opt(keys.next()), wanted);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) {
                String found = findString(array.opt(i), wanted);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String overlayKeys(@Nullable JSONArray overlays) {
        if (overlays == null) {
            return "none";
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < overlays.length(); i++) {
            JSONObject overlay = overlays.optJSONObject(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append(overlay != null && overlay.names() != null ? overlay.names().toString() : "?");
        }
        return sb.append(']').toString();
    }

    private static String quote(@Nullable Object value) {
        return value == null ? "null" : "\"" + value + "\"";
    }
}
