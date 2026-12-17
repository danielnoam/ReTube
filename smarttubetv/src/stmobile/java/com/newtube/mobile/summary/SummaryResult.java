package com.newtube.mobile.summary;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A summary as the sheet shows it, read from the AI's JSON answer (shapes in {@link SummaryPrompt})
 * and stored in the same form in {@link SummaryCache}. Reading is lenient about the wrapping models
 * add (a code fence, a sentence before the object) and strict about the content: a key point needs
 * a time inside the video and some text, or it is left out.
 */
public final class SummaryResult {
    public static final class Point {
        public final long timeMs;
        public final String text;

        Point(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    public final int mode;
    /** Short: the summary. Full: the overview. */
    public final String summary;
    /** Short only: completes "Worth watching if...". */
    @Nullable public final String worth;
    /** Full only, in video order. */
    public final List<Point> points;
    /** Full only. */
    @Nullable public final String bottomLine;
    /** Who wrote it: the service's name, for the "Made by ..." line. */
    public final String madeBy;

    SummaryResult(int mode, String summary, @Nullable String worth, List<Point> points,
                  @Nullable String bottomLine, String madeBy) {
        this.mode = mode;
        this.summary = summary;
        this.worth = worth;
        this.points = points;
        this.bottomLine = bottomLine;
        this.madeBy = madeBy;
    }

    /**
     * @param lengthMs the video's length, to drop points past its end (0 = unknown)
     * @throws SummaryException BAD_ANSWER when there is no summary in it
     */
    public static SummaryResult parse(String answer, int mode, long lengthMs, String madeBy) throws SummaryException {
        JSONObject json = object(answer);
        if (json == null) {
            throw new SummaryException(SummaryException.Problem.BAD_ANSWER);
        }
        if (mode == SummaryPrompt.MODE_FULL) {
            String overview = text(json, "overview");
            List<Point> points = points(json.optJSONArray("points"), lengthMs);
            String bottomLine = text(json, "bottom_line");
            if (overview == null && points.isEmpty()) {
                throw new SummaryException(SummaryException.Problem.BAD_ANSWER);
            }
            return new SummaryResult(mode, overview != null ? overview : "", null, points, bottomLine, madeBy);
        }
        String summary = text(json, "summary");
        if (summary == null) {
            throw new SummaryException(SummaryException.Problem.BAD_ANSWER);
        }
        return new SummaryResult(mode, summary, text(json, "worth"), Collections.<Point>emptyList(), null, madeBy);
    }

    /** The JSON object in an answer: the whole text, or from its first '{' to its last '}'. */
    @Nullable
    static JSONObject object(@Nullable String answer) {
        if (answer == null) {
            return null;
        }
        int start = answer.indexOf('{');
        int end = answer.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return new JSONObject(answer.substring(start, end + 1));
        } catch (JSONException e) {
            return null;
        }
    }

    @Nullable
    private static String text(JSONObject json, String key) {
        Object value = json.opt(key);
        if (!(value instanceof String)) {
            return null;
        }
        String text = ((String) value).trim();
        return text.isEmpty() ? null : text;
    }

    private static List<Point> points(@Nullable JSONArray array, long lengthMs) {
        List<Point> result = new ArrayList<>();
        if (array == null) {
            return result;
        }
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String text = text(item, "text");
            long timeMs = parseTimeMs(item.opt("time"));
            if (text == null || timeMs < 0 || (lengthMs > 0 && timeMs > lengthMs)) {
                continue;
            }
            result.add(new Point(timeMs, text));
        }
        return result;
    }

    /** "12:05", "1:02:03", "[12:05]" or a number of seconds -> ms; -1 when it is none of those. */
    static long parseTimeMs(@Nullable Object value) {
        if (value instanceof Number) {
            double seconds = ((Number) value).doubleValue();
            return seconds >= 0 ? (long) (seconds * 1000) : -1;
        }
        if (!(value instanceof String)) {
            return -1;
        }
        String s = ((String) value).trim().replace("[", "").replace("]", "");
        if (!s.matches("\\d{1,2}(:\\d{1,2}){1,2}")) {
            return s.matches("\\d+") ? Long.parseLong(s) * 1000 : -1;
        }
        String[] parts = s.split(":");
        long seconds = 0;
        for (String part : parts) {
            seconds = seconds * 60 + Long.parseLong(part);
        }
        return seconds * 1000;
    }

    String toJson() {
        try {
            JSONObject json = new JSONObject().put("mode", mode).put("summary", summary)
                    .putOpt("worth", worth).putOpt("bottom_line", bottomLine).put("made_by", madeBy);
            JSONArray array = new JSONArray();
            for (Point point : points) {
                array.put(new JSONObject().put("time_ms", point.timeMs).put("text", point.text));
            }
            return json.put("points", array).toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    @Nullable
    static SummaryResult fromJson(@Nullable String stored) {
        if (stored == null) {
            return null;
        }
        try {
            JSONObject json = new JSONObject(stored);
            List<Point> points = new ArrayList<>();
            JSONArray array = json.optJSONArray("points");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.getJSONObject(i);
                    points.add(new Point(item.getLong("time_ms"), item.getString("text")));
                }
            }
            return new SummaryResult(json.getInt("mode"), json.getString("summary"),
                    json.isNull("worth") ? null : json.optString("worth", null), points,
                    json.isNull("bottom_line") ? null : json.optString("bottom_line", null),
                    json.optString("made_by", ""));
        } catch (JSONException e) {
            return null;
        }
    }
}
