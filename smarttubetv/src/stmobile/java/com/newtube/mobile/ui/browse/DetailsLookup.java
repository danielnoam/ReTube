package com.newtube.mobile.ui.browse;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.common.helpers.PostDataHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import io.reactivex.rxjava3.core.Observable;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * One video's card details, for {@link MissingDetails}, from its TV watch-next response:
 * <ul>
 * <li>the replay item ({@code autoplay/autoplay/replayVideoRenderer/pivotVideoRenderer}):
 * {@code lengthText} "26:20", {@code shortBylineText} (channel name, and its browse id),
 * {@code viewCountText} "642K";</li>
 * <li>{@code videoMetadataRenderer.dateText} "1d ago", the short style Home's cards use.</li>
 * </ul>
 *
 * <p>Sent signed out on the base shared client (same pool, HTTP/2), not through
 * {@code MediaItemService.getMetadata}: that path also sets {@code ChannelGroupServiceImpl.cachedChannel}
 * (the playing video's channel, which a like is credited to) and syncs subscriptions, and a Home
 * lookup must not touch either while something plays. These details need no account.</p>
 */
final class DetailsLookup {
    private static final String URL = "https://www.youtube.com/youtubei/v1/next?prettyPrint=false";
    private static final MediaType JSON = MediaType.parse("application/json");

    private DetailsLookup() {
    }

    /** Emits the details, or nothing when the response has none. Runs off the main thread. */
    static Observable<MissingDetails.Details> detailsOf(@NonNull String videoId) {
        return RxHelper.fromCallable(() -> fetch(videoId));
    }

    @Nullable
    private static MissingDetails.Details fetch(String videoId) throws Exception {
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
            return parse(responseBody.string());
        }
    }

    /** The card details in a watch-next response, or null when it has none. */
    @Nullable
    static MissingDetails.Details parse(@NonNull String json) {
        try {
            JSONObject root = new JSONObject(json);
            JSONObject results = path(root, "contents", "singleColumnWatchNextResults");
            JSONObject pivot = path(results, "autoplay", "autoplay", "replayVideoRenderer", "pivotVideoRenderer");
            JSONObject byline = pivot != null ? pivot.optJSONObject("shortBylineText") : null;
            MissingDetails.Details details = new MissingDetails.Details(
                    pivot != null ? text(pivot.optJSONObject("lengthText")) : null,
                    text(byline),
                    browseId(byline),
                    pivot != null ? text(pivot.optJSONObject("viewCountText")) : null,
                    text(dateText(results)));
            return details.isEmpty() ? null : details;
        } catch (Exception e) {
            return null;
        }
    }

    /** {@code results/results/contents[]/itemSectionRenderer/contents[]/videoMetadataRenderer/dateText}. */
    @Nullable
    private static JSONObject dateText(@Nullable JSONObject results) {
        JSONObject inner = path(results, "results", "results");
        JSONArray sections = inner != null ? inner.optJSONArray("contents") : null;
        for (int i = 0; sections != null && i < sections.length(); i++) {
            JSONObject section = path(sections.optJSONObject(i), "itemSectionRenderer");
            JSONArray items = section != null ? section.optJSONArray("contents") : null;
            for (int j = 0; items != null && j < items.length(); j++) {
                JSONObject metadata = path(items.optJSONObject(j), "videoMetadataRenderer");
                if (metadata != null && metadata.optJSONObject("dateText") != null) {
                    return metadata.optJSONObject("dateText");
                }
            }
        }
        return null;
    }

    @Nullable
    private static String browseId(@Nullable JSONObject text) {
        JSONArray runs = text != null ? text.optJSONArray("runs") : null;
        for (int i = 0; runs != null && i < runs.length(); i++) {
            JSONObject browse = path(runs.optJSONObject(i), "navigationEndpoint", "browseEndpoint");
            String id = browse != null ? browse.optString("browseId", null) : null;
            if (id != null && !id.isEmpty()) {
                return id;
            }
        }
        return null;
    }

    /** {@code simpleText}, or the joined {@code runs}. */
    @Nullable
    private static String text(@Nullable JSONObject text) {
        if (text == null) {
            return null;
        }
        if (text.has("simpleText")) {
            return text.optString("simpleText", null);
        }
        JSONArray runs = text.optJSONArray("runs");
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
