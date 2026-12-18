package com.newtube.mobile.subgen;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One generated subtitle line, its SubRip form, and the helpers around it. */
public final class SubCue {
    /** Longest line shown at once; longer text is split across cues by time. */
    static final int MAX_CHARS = 84;

    public final long startMs;
    public final long endMs;
    public final String text;

    public SubCue(long startMs, long endMs, String text) {
        this.startMs = startMs;
        this.endMs = endMs;
        this.text = text;
    }

    // ---------------------------------------------------------------------------------------------
    // Splitting long text
    // ---------------------------------------------------------------------------------------------

    /**
     * Turns one recognized segment into cues of at most {@link #MAX_CHARS} characters, breaking
     * at spaces, each given a share of the time proportional to its length.
     */
    @NonNull
    static List<SubCue> fromSegment(long startMs, long endMs, @Nullable String rawText) {
        String text = rawText != null ? rawText.trim().replaceAll("\\s+", " ") : "";
        if (text.isEmpty() || endMs <= startMs) {
            return Collections.emptyList();
        }
        List<String> parts = new ArrayList<>();
        String rest = text;
        while (rest.length() > MAX_CHARS) {
            int cut = rest.lastIndexOf(' ', MAX_CHARS);
            if (cut <= 0) {
                cut = MAX_CHARS;
            }
            parts.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty()) {
            parts.add(rest);
        }

        int totalChars = 0;
        for (String part : parts) {
            totalChars += part.length();
        }
        List<SubCue> result = new ArrayList<>(parts.size());
        long duration = endMs - startMs;
        long cursor = startMs;
        int charsSoFar = 0;
        for (int i = 0; i < parts.size(); i++) {
            charsSoFar += parts.get(i).length();
            long end = i == parts.size() - 1 ? endMs : startMs + duration * charsSoFar / totalChars;
            result.add(new SubCue(cursor, end, parts.get(i)));
            cursor = end;
        }
        return result;
    }

    // ---------------------------------------------------------------------------------------------
    // SubRip
    // ---------------------------------------------------------------------------------------------

    private static final Pattern TIMING = Pattern.compile(
            "(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{3})");

    static String toSrt(List<SubCue> cues) {
        StringBuilder sb = new StringBuilder();
        int index = 1;
        for (SubCue cue : cues) {
            sb.append(index++).append('\n')
                    .append(time(cue.startMs)).append(" --> ").append(time(cue.endMs)).append('\n')
                    .append(cue.text.replace("\r", "")).append("\n\n");
        }
        return sb.toString();
    }

    @NonNull
    static List<SubCue> parseSrt(@Nullable String srt) {
        List<SubCue> cues = new ArrayList<>();
        if (srt == null) {
            return cues;
        }
        try (BufferedReader reader = new BufferedReader(new StringReader(srt))) {
            String line;
            long start = -1;
            long end = -1;
            StringBuilder text = new StringBuilder();
            while ((line = reader.readLine()) != null) {
                Matcher m = TIMING.matcher(line);
                if (m.find()) {
                    start = ms(m, 1);
                    end = ms(m, 5);
                    text.setLength(0);
                } else if (line.trim().isEmpty()) {
                    if (start >= 0 && text.length() > 0) {
                        cues.add(new SubCue(start, end, text.toString()));
                    }
                    start = -1;
                    text.setLength(0);
                } else if (start >= 0) {
                    if (text.length() > 0) {
                        text.append('\n');
                    }
                    text.append(line);
                }
            }
            if (start >= 0 && text.length() > 0) {
                cues.add(new SubCue(start, end, text.toString()));
            }
        } catch (IOException ignored) {
            // StringReader doesn't throw.
        }
        return cues;
    }

    static String time(long ms) {
        long h = ms / 3_600_000;
        long m = (ms / 60_000) % 60;
        long s = (ms / 1000) % 60;
        long milli = ms % 1000;
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, milli);
    }

    private static long ms(Matcher m, int group) {
        return Long.parseLong(m.group(group)) * 3_600_000
                + Long.parseLong(m.group(group + 1)) * 60_000
                + Long.parseLong(m.group(group + 2)) * 1000
                + Long.parseLong(m.group(group + 3));
    }

    /** The cue showing at {@code positionMs} in a start-ordered list, or null (binary search). */
    @Nullable
    static SubCue at(List<SubCue> cues, long positionMs) {
        int lo = 0;
        int hi = cues.size() - 1;
        int found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (cues.get(mid).startMs <= positionMs) {
                found = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        if (found < 0) {
            return null;
        }
        SubCue cue = cues.get(found);
        return positionMs < cue.endMs ? cue : null;
    }
}
