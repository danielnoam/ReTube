package com.newtube.mobile.ui.browse;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.common.helpers.PostDataHelper;

import org.json.JSONObject;

import io.reactivex.rxjava3.core.Observable;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * One video's length, for {@link MissingDurations}: the TV watch-next response's replay item
 * ({@code autoplay/autoplay/replayVideoRenderer/pivotVideoRenderer/lengthText}, "26:20").
 *
 * <p>Sent signed out on the base shared client (same pool, HTTP/2), not through
 * {@code MediaItemService.getMetadata}: that path also sets {@code ChannelGroupServiceImpl.cachedChannel}
 * (the playing video's channel, which a like is credited to) and syncs subscriptions, and a Home
 * lookup must not touch either while something plays. A length needs no account.</p>
 */
final class DurationLookup {
    private static final String URL = "https://www.youtube.com/youtubei/v1/next?prettyPrint=false";
    private static final MediaType JSON = MediaType.parse("application/json");

    private DurationLookup() {
    }

    /** Emits the time text, or nothing when the response has none. Runs off the main thread. */
    static Observable<String> lengthOf(@NonNull String videoId) {
        return RxHelper.fromCallable(() -> fetch(videoId));
    }

    @Nullable
    private static String fetch(String videoId) throws Exception {
        String body = PostDataHelper.createQueryTV("\"videoId\":\"" + videoId + "\"");
        Request request = new Request.Builder()
                .url(URL)
                .post(RequestBody.create(body, JSON))
                .build();
        try (Response response = OkHttpManager.instance().getClient().newCall(request).execute()) {
            ResponseBody responseBody = response.body();
            if (!response.isSuccessful() || responseBody == null) {
                return null;
            }
            return lengthText(responseBody.string());
        }
    }

    /** The replay item's length in a watch-next response, or null. */
    @Nullable
    static String lengthText(@NonNull String json) {
        try {
            JSONObject renderer = path(new JSONObject(json), "contents", "singleColumnWatchNextResults",
                    "autoplay", "autoplay", "replayVideoRenderer", "pivotVideoRenderer");
            JSONObject length = renderer != null ? renderer.optJSONObject("lengthText") : null;
            if (length == null) {
                return null;
            }
            String text = length.optString("simpleText", null);
            return MissingDurations.isTime(text) ? text : null;
        } catch (Exception e) {
            return null;
        }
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
}
